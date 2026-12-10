package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.CanonicalForumCategories
import app.rhyvia.android.core.model.ForumAuthorSummary
import app.rhyvia.android.core.model.ForumCategory
import app.rhyvia.android.core.model.ForumPostItem
import app.rhyvia.android.core.model.ForumReplyDraft
import app.rhyvia.android.core.model.ForumSearchQuerySanitizer
import app.rhyvia.android.core.model.ForumSortOption
import app.rhyvia.android.core.model.ForumThreadDraft
import app.rhyvia.android.core.model.ForumThreadSummary
import app.rhyvia.android.core.model.UuidValidator
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.coroutines.cancellation.CancellationException

data class ForumThreadQuery(
    val categoryId: String? = null,
    val searchQuery: String = "",
    val sort: ForumSortOption = ForumSortOption.LATEST,
    val limit: Int = 20,
    val offset: Int = 0,
)

interface ForumRemoteDataSource {
    suspend fun fetchCategories(): ApiOutcome<List<ForumCategory>>

    suspend fun fetchThreads(
        query: ForumThreadQuery,
        accessToken: String? = null,
    ): ApiOutcome<List<ForumThreadSummary>>

    suspend fun fetchThreadById(
        threadId: String,
        accessToken: String? = null,
    ): ApiOutcome<ForumThreadSummary>

    suspend fun fetchThreadPosts(
        threadId: String,
        limit: Int = 50,
        offset: Int = 0,
        accessToken: String? = null,
    ): ApiOutcome<List<ForumPostItem>>

    suspend fun createThread(
        accessToken: String,
        authorId: String,
        draft: ForumThreadDraft,
    ): ApiOutcome<ForumThreadSummary>

    suspend fun createReply(
        accessToken: String,
        authorId: String,
        draft: ForumReplyDraft,
    ): ApiOutcome<ForumPostItem>
}

class ForumApiClient(
    private val httpClient: HttpClient,
    private val environment: RhyviaEnvironment,
    private val appVersion: String,
    private val json: Json = MetaApiClient.DefaultJson,
) : ForumRemoteDataSource {
    override suspend fun fetchCategories(): ApiOutcome<List<ForumCategory>> {
        if (!environment.isSupabaseConfigured) {
            return ApiOutcome.Success(CanonicalForumCategories.defaultCategories)
        }
        return runSafe("Could not load forum categories.") {
            val response =
                httpClient.get(environment.supabaseRestTableUrl("forum_categories")) {
                    applyPublicHeaders()
                    parameter("select", "id,slug,name,description,sort_order")
                    parameter("order", "sort_order.asc,name.asc")
                }
            val text = response.bodyAsText()
            if (response.status.value in 200..299) {
                val parsed = json.decodeFromString<List<ForumCategory>>(text)
                ApiOutcome.Success(parsed.ifEmpty { CanonicalForumCategories.defaultCategories })
            } else {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(response.status.value, text, "forum categories"))
            }
        }
    }

    override suspend fun fetchThreads(
        query: ForumThreadQuery,
        accessToken: String?,
    ): ApiOutcome<List<ForumThreadSummary>> {
        if (!environment.isSupabaseConfigured) return unconfigured()
        val safeLimit = query.limit.coerceIn(1, 50)
        val safeOffset = query.offset.coerceAtLeast(0)
        val escaped = ForumSearchQuerySanitizer.escapeIlike(query.searchQuery)
        return runSafe("Could not load forum discussions.") {
            val response =
                httpClient.get(environment.supabaseRestTableUrl("forum_threads")) {
                    applyOptionalAuthHeaders(accessToken)
                    parameter("select", THREAD_SELECT)
                    parameter("order", query.sort.orderClause)
                    parameter("limit", safeLimit.toString())
                    parameter("offset", safeOffset.toString())
                    if (UuidValidator.isValid(query.categoryId)) {
                        parameter("category_id", "eq.${query.categoryId}")
                    }
                    if (escaped.isNotEmpty()) {
                        parameter("title", "ilike.*$escaped*")
                    }
                }
            val text = response.bodyAsText()
            if (response.status.value in 200..299) {
                val rows = json.decodeFromString<List<ForumThreadRowDto>>(text)
                val profiles = fetchPublicProfiles(rows.mapNotNull { it.authorId }, accessToken)
                ApiOutcome.Success(rows.map { it.toDomain(profiles) })
            } else {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(response.status.value, text, "forum threads"))
            }
        }
    }

    override suspend fun fetchThreadById(
        threadId: String,
        accessToken: String?,
    ): ApiOutcome<ForumThreadSummary> {
        if (!UuidValidator.isValid(threadId)) return invalidId("Invalid thread ID.")
        if (!environment.isSupabaseConfigured) return unconfigured()
        return runSafe("Could not load discussion thread.") {
            val response =
                httpClient.get(environment.supabaseRestTableUrl("forum_threads")) {
                    applyOptionalAuthHeaders(accessToken)
                    parameter("select", THREAD_SELECT)
                    parameter("id", "eq.$threadId")
                    parameter("limit", "1")
                }
            val text = response.bodyAsText()
            if (response.status.value in 200..299) {
                val row = json.decodeFromString<List<ForumThreadRowDto>>(text).firstOrNull()
                if (row != null) {
                    val profiles = fetchPublicProfiles(listOfNotNull(row.authorId), accessToken)
                    ApiOutcome.Success(row.toDomain(profiles))
                } else {
                    ApiOutcome.Failure(
                        AppError(
                            code = CanonicalErrorCode.NOT_FOUND,
                            message = "This discussion thread is unavailable or was removed.",
                            retryable = false,
                        ),
                    )
                }
            } else {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(response.status.value, text, "forum thread"))
            }
        }
    }

    override suspend fun fetchThreadPosts(
        threadId: String,
        limit: Int,
        offset: Int,
        accessToken: String?,
    ): ApiOutcome<List<ForumPostItem>> {
        if (!UuidValidator.isValid(threadId)) return invalidId("Invalid thread ID.")
        if (!environment.isSupabaseConfigured) return unconfigured()
        return runSafe("Could not load thread replies.") {
            val response =
                httpClient.get(environment.supabaseRestTableUrl("forum_posts")) {
                    applyOptionalAuthHeaders(accessToken)
                    parameter("select", POST_SELECT)
                    parameter("thread_id", "eq.$threadId")
                    parameter("order", "created_at.asc")
                    parameter("limit", limit.coerceIn(1, 100).toString())
                    parameter("offset", offset.coerceAtLeast(0).toString())
                }
            val text = response.bodyAsText()
            if (response.status.value in 200..299) {
                val rows = json.decodeFromString<List<ForumPostRowDto>>(text)
                val profiles = fetchPublicProfiles(rows.mapNotNull { it.authorId }, accessToken)
                ApiOutcome.Success(rows.map { it.toDomain(profiles) })
            } else {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(response.status.value, text, "forum replies"))
            }
        }
    }

    override suspend fun createThread(
        accessToken: String,
        authorId: String,
        draft: ForumThreadDraft,
    ): ApiOutcome<ForumThreadSummary> {
        val preflight = validateWritePreflight(draft.validate(), authorId)
        if (preflight != null) return preflight
        val payload =
            CreateThreadPayload(
                categoryId = draft.categoryId,
                venueId = draft.venueId,
                gameId = draft.gameId,
                authorId = authorId,
                title = draft.title.trim(),
                body = draft.body.trim(),
                clientRequestId = draft.clientRequestId,
            )
        return runSafe("Could not publish thread.") {
            val response =
                httpClient.post(environment.supabaseRestTableUrl("forum_threads")) {
                    applyAuthHeaders(accessToken)
                    header("Prefer", "return=representation")
                    parameter("select", THREAD_SELECT)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(payload))
                }
            val text = response.bodyAsText()
            if (response.status.value in 200..299) {
                val created = json.decodeFromString<List<ForumThreadRowDto>>(text).firstOrNull()
                if (created != null) {
                    val profiles = fetchPublicProfiles(listOfNotNull(created.authorId), accessToken)
                    ApiOutcome.Success(created.toDomain(profiles))
                } else {
                    ApiOutcome.Failure(
                        AppError(CanonicalErrorCode.INTERNAL_ERROR, "Empty response creating thread.", true),
                    )
                }
            } else {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(response.status.value, text, "create thread"))
            }
        }
    }

    override suspend fun createReply(
        accessToken: String,
        authorId: String,
        draft: ForumReplyDraft,
    ): ApiOutcome<ForumPostItem> {
        val preflight = validateWritePreflight(draft.validate(), authorId)
        if (preflight != null) return preflight
        val payload =
            CreateReplyPayload(
                threadId = draft.threadId,
                parentId = draft.parentId,
                authorId = authorId,
                body = draft.body.trim(),
                clientRequestId = draft.clientRequestId,
            )
        return runSafe("Could not post reply.") {
            val response =
                httpClient.post(environment.supabaseRestTableUrl("forum_posts")) {
                    applyAuthHeaders(accessToken)
                    header("Prefer", "return=representation")
                    parameter("select", POST_SELECT)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(payload))
                }
            val text = response.bodyAsText()
            if (response.status.value in 200..299) {
                val created = json.decodeFromString<List<ForumPostRowDto>>(text).firstOrNull()
                if (created != null) {
                    val profiles = fetchPublicProfiles(listOfNotNull(created.authorId), accessToken)
                    ApiOutcome.Success(created.toDomain(profiles))
                } else {
                    ApiOutcome.Failure(
                        AppError(CanonicalErrorCode.INTERNAL_ERROR, "Empty response posting reply.", true),
                    )
                }
            } else {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(response.status.value, text, "create reply"))
            }
        }
    }

    private suspend fun fetchPublicProfiles(
        authorIds: List<String>,
        accessToken: String?,
    ): PublicProfileLookupResult {
        val uniqueIds =
            authorIds
                .asSequence()
                .map { it.trim().lowercase() }
                .filter { UuidValidator.isValid(it) }
                .distinct()
                .toList()
        if (uniqueIds.isEmpty()) {
            return PublicProfileLookupResult(profilesById = emptyMap(), succeeded = true)
        }
        val resolved = LinkedHashMap<String, ForumAuthorSummary>(uniqueIds.size)
        var allChunksSucceeded = true
        for (chunk in uniqueIds.chunked(PUBLIC_PROFILE_BATCH_LIMIT)) {
            val chunkRows = fetchPublicProfileChunk(chunk, accessToken)
            if (chunkRows == null) {
                allChunksSucceeded = false
            } else {
                for (row in chunkRows) {
                    resolved[row.id.lowercase()] = row.toAuthorSummary()
                }
            }
        }
        return PublicProfileLookupResult(profilesById = resolved, succeeded = allChunksSucceeded)
    }

    private suspend fun fetchPublicProfileChunk(
        userIds: List<String>,
        accessToken: String?,
    ): List<PublicProfileRowDto>? =
        try {
            val response =
                httpClient.post(environment.supabaseRpcUrl(PUBLIC_PROFILES_RPC)) {
                    applyOptionalAuthHeaders(accessToken)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(PublicProfilesRpcPayload(userIds = userIds)))
                }
            if (response.status.value in 200..299) {
                json.decodeFromString<List<PublicProfileRowDto>>(response.bodyAsText())
            } else {
                null
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }

    private fun validateWritePreflight(
        validationError: String?,
        authorId: String,
    ): ApiOutcome.Failure? =
        when {
            validationError != null -> invalidId(validationError)
            !UuidValidator.isValid(authorId) -> invalidId("Invalid author ID.")
            !environment.isSupabaseConfigured -> unconfigured()
            else -> null
        }

    private fun io.ktor.client.request.HttpRequestBuilder.applyPublicHeaders() {
        header("apikey", environment.supabaseAnonKey)
        header(HttpHeaders.Authorization, "Bearer ${environment.supabaseAnonKey}")
        header(HttpHeaders.Accept, "application/json")
        header("X-Rhyvia-Platform", "android")
        header("X-Rhyvia-App-Version", appVersion)
    }

    private fun io.ktor.client.request.HttpRequestBuilder.applyOptionalAuthHeaders(accessToken: String?) {
        if (!accessToken.isNullOrBlank()) {
            applyAuthHeaders(accessToken)
        } else {
            applyPublicHeaders()
        }
    }

    private fun io.ktor.client.request.HttpRequestBuilder.applyAuthHeaders(accessToken: String) {
        header("apikey", environment.supabaseAnonKey)
        header(HttpHeaders.Authorization, "Bearer $accessToken")
        header(HttpHeaders.Accept, "application/json")
        header("X-Rhyvia-Platform", "android")
        header("X-Rhyvia-App-Version", appVersion)
    }

    private fun unconfigured(): ApiOutcome.Failure =
        ApiOutcome.Failure(
            AppError(CanonicalErrorCode.UNAVAILABLE, "Supabase backend is not configured.", false),
        )

    private fun invalidId(message: String): ApiOutcome.Failure =
        ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, message, false))

    private suspend fun <T> runSafe(
        fallbackMessage: String,
        block: suspend () -> ApiOutcome<T>,
    ): ApiOutcome<T> =
        try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, fallbackMessage, true))
        }

    companion object {
        private const val PUBLIC_PROFILES_RPC = "get_public_profiles"
        private const val PUBLIC_PROFILE_BATCH_LIMIT = 100
        private const val THREAD_SELECT =
            "id,category_id,venue_id,game_id,author_id,title,body,is_pinned,is_locked,is_hidden," +
                "reply_count,last_activity_at,created_at,updated_at," +
                "forum_categories(id,slug,name)"
        private const val POST_SELECT =
            "id,thread_id,parent_id,author_id,body,is_hidden,created_at,updated_at"
    }
}

private data class PublicProfileLookupResult(
    val profilesById: Map<String, ForumAuthorSummary>,
    val succeeded: Boolean,
) {
    fun resolveAuthor(
        authorId: String?,
        embedded: ForumAuthorSummary?,
    ): ForumAuthorSummary {
        val normalizedId = authorId?.trim()?.lowercase()
        val resolved =
            when {
                normalizedId.isNullOrEmpty() -> embedded ?: ForumAuthorSummary.DELETED
                profilesById.containsKey(normalizedId) -> profilesById.getValue(normalizedId)
                embedded != null -> embedded
                succeeded -> ForumAuthorSummary.DELETED
                else ->
                    ForumAuthorSummary(
                        id = authorId,
                        username = "member",
                        displayName = "Community Member",
                        role = "user",
                    )
            }
        return resolved
    }
}

@Serializable
private data class PublicProfilesRpcPayload(
    @SerialName("p_user_ids") val userIds: List<String>,
)

@Serializable
private data class PublicProfileRowDto(
    val id: String,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
) {
    fun toAuthorSummary(): ForumAuthorSummary =
        ForumAuthorSummary(
            id = id,
            username = username,
            displayName = displayName,
            role = "user",
        )
}

@Serializable
private data class ForumCategoryRefDto(
    val id: String,
    val slug: String,
    val name: String,
)

@Serializable
private data class ForumThreadRowDto(
    val id: String,
    @SerialName("category_id") val categoryId: String,
    @SerialName("venue_id") val venueId: String? = null,
    @SerialName("game_id") val gameId: String? = null,
    @SerialName("author_id") val authorId: String? = null,
    val title: String,
    val body: String,
    @SerialName("is_pinned") val isPinned: Boolean = false,
    @SerialName("is_locked") val isLocked: Boolean = false,
    @SerialName("is_hidden") val isHidden: Boolean = false,
    @SerialName("reply_count") val replyCount: Int = 0,
    @SerialName("last_activity_at") val lastActivityAt: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String? = null,
    val profiles: ForumAuthorSummary? = null,
    @SerialName("forum_categories") val category: ForumCategoryRefDto? = null,
) {
    fun toDomain(lookup: PublicProfileLookupResult): ForumThreadSummary =
        ForumThreadSummary(
            id = id,
            categoryId = categoryId,
            venueId = venueId,
            gameId = gameId,
            authorId = authorId,
            title = title,
            body = body,
            isPinned = isPinned,
            isLocked = isLocked,
            isHidden = isHidden,
            replyCount = replyCount,
            lastActivityAt = lastActivityAt,
            createdAt = createdAt,
            updatedAt = updatedAt,
            author = lookup.resolveAuthor(authorId, profiles),
            categoryName = category?.name,
        )
}

@Serializable
private data class ForumPostRowDto(
    val id: String,
    @SerialName("thread_id") val threadId: String,
    @SerialName("parent_id") val parentId: String? = null,
    @SerialName("author_id") val authorId: String? = null,
    val body: String,
    @SerialName("is_hidden") val isHidden: Boolean = false,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String? = null,
    val profiles: ForumAuthorSummary? = null,
) {
    fun toDomain(lookup: PublicProfileLookupResult): ForumPostItem =
        ForumPostItem(
            id = id,
            threadId = threadId,
            parentId = parentId,
            authorId = authorId,
            body = body,
            isHidden = isHidden,
            createdAt = createdAt,
            updatedAt = updatedAt,
            author = lookup.resolveAuthor(authorId, profiles),
        )
}

@Serializable
private data class CreateThreadPayload(
    @SerialName("category_id") val categoryId: String,
    @SerialName("venue_id") val venueId: String? = null,
    @SerialName("game_id") val gameId: String? = null,
    @SerialName("author_id") val authorId: String,
    val title: String,
    val body: String,
    @SerialName("is_pinned") val isPinned: Boolean = false,
    @SerialName("is_locked") val isLocked: Boolean = false,
    @SerialName("is_hidden") val isHidden: Boolean = false,
    @SerialName("reply_count") val replyCount: Int = 0,
    @SerialName("client_request_id") val clientRequestId: String,
)

@Serializable
private data class CreateReplyPayload(
    @SerialName("thread_id") val threadId: String,
    @SerialName("parent_id") val parentId: String? = null,
    @SerialName("author_id") val authorId: String,
    val body: String,
    @SerialName("is_hidden") val isHidden: Boolean = false,
    @SerialName("client_request_id") val clientRequestId: String,
)
