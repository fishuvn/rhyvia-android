package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.AbuseReportDraft
import app.rhyvia.android.core.model.AbuseReportSubmissionResult
import app.rhyvia.android.core.model.AbuseReportTargetType
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CabinetCondition
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ContentFlagStatus
import app.rhyvia.android.core.model.ForumPostModerationResult
import app.rhyvia.android.core.model.ForumThreadModerationPatch
import app.rhyvia.android.core.model.ForumThreadModerationResult
import app.rhyvia.android.core.model.ModerationAuditEntry
import app.rhyvia.android.core.model.ModerationAuditSource
import app.rhyvia.android.core.model.ModerationContentFlagItem
import app.rhyvia.android.core.model.ModerationProblemReportItem
import app.rhyvia.android.core.model.ModerationTransitionValidator
import app.rhyvia.android.core.model.ModerationVenueRequestItem
import app.rhyvia.android.core.model.ProblemReportCategory
import app.rhyvia.android.core.model.ProblemReportSeverity
import app.rhyvia.android.core.model.ProblemReportStatus
import app.rhyvia.android.core.model.UuidValidator
import app.rhyvia.android.core.model.VenueChangeRequestStatus
import app.rhyvia.android.core.model.VenueChangeRequestType
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

data class ProblemReportModerationUpdate(
    val reportId: String,
    val status: ProblemReportStatus,
    val resolutionNote: String = "",
    val cabinetCondition: CabinetCondition? = null,
    val cabinetConditionNote: String? = null,
    val autoRestoreCabinet: Boolean = false,
)

interface ModerationRemoteDataSource {
    suspend fun submitAbuseReport(
        accessToken: String,
        reporterId: String,
        draft: AbuseReportDraft,
    ): ApiOutcome<AbuseReportSubmissionResult>

    suspend fun fetchOpenVenueRequests(
        accessToken: String,
        limit: Int = 50,
    ): ApiOutcome<List<ModerationVenueRequestItem>>

    suspend fun approveVenueRequest(
        accessToken: String,
        requestId: String,
        reviewNote: String = "",
        markVerified: Boolean = false,
        forceApply: Boolean = false,
    ): ApiOutcome<String>

    suspend fun rejectVenueRequest(
        accessToken: String,
        requestId: String,
        reviewNote: String,
    ): ApiOutcome<Unit>

    suspend fun fetchOpenProblemReports(
        accessToken: String,
        limit: Int = 50,
    ): ApiOutcome<List<ModerationProblemReportItem>>

    suspend fun updateProblemReport(
        accessToken: String,
        update: ProblemReportModerationUpdate,
    ): ApiOutcome<Unit>

    suspend fun fetchOpenContentFlags(
        accessToken: String,
        limit: Int = 50,
    ): ApiOutcome<List<ModerationContentFlagItem>>

    suspend fun resolveContentFlag(
        accessToken: String,
        flagId: String,
        status: ContentFlagStatus,
        hideTarget: Boolean = false,
    ): ApiOutcome<Unit>

    suspend fun moderateForumThread(
        accessToken: String,
        threadId: String,
        patch: ForumThreadModerationPatch,
    ): ApiOutcome<ForumThreadModerationResult>

    suspend fun moderateForumPost(
        accessToken: String,
        postId: String,
        isHidden: Boolean,
    ): ApiOutcome<ForumPostModerationResult>

    suspend fun fetchModerationAuditHistory(
        accessToken: String,
        limit: Int = 25,
    ): ApiOutcome<List<ModerationAuditEntry>>
}

class ModerationApiClient(
    private val httpClient: HttpClient,
    private val environment: RhyviaEnvironment,
    private val appVersionName: String,
    private val json: Json = MetaApiClient.DefaultJson,
) : ModerationRemoteDataSource {
    override suspend fun submitAbuseReport(
        accessToken: String,
        reporterId: String,
        draft: AbuseReportDraft,
    ): ApiOutcome<AbuseReportSubmissionResult> {
        draft.validate()?.let { msg ->
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, msg, false))
        }
        if (!UuidValidator.isValid(reporterId)) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to report.", false))
        }
        if (!environment.isSupabaseConfigured) return unconfiguredOutcome()
        val endpoint = environment.supabaseRestTableUrl("content_flags")
        val body =
            ContentFlagInsertPayload(
                reporterId = reporterId,
                targetType = draft.targetType.apiValue,
                targetId = draft.targetId,
                reason = draft.buildReasonText(),
                status = ContentFlagStatus.OPEN.apiValue,
            )
        return executeSafe("submit abuse report") {
            val response =
                httpClient.post(endpoint) {
                    applyAuthHeaders(accessToken)
                    header("Prefer", "return=representation")
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(ContentFlagInsertPayload.serializer(), body))
                }
            val text = response.bodyAsText()
            if (response.status.isSuccess()) {
                val created = json.decodeFromString(ListSerializer(IdOnlyDto.serializer()), text).firstOrNull()
                ApiOutcome.Success(AbuseReportSubmissionResult(flagId = created?.id, alreadyReported = false))
            } else {
                val mapped = SupabaseErrorMapper.mapError(response.status.value, text, "abuse report")
                if (mapped.code == CanonicalErrorCode.CONFLICT) {
                    ApiOutcome.Failure(
                        AppError(
                            code = CanonicalErrorCode.CONFLICT,
                            message = "You already have an open report on this item.",
                            retryable = false,
                        ),
                    )
                } else {
                    ApiOutcome.Failure(mapped)
                }
            }
        }
    }

    override suspend fun fetchOpenVenueRequests(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationVenueRequestItem>> {
        if (!environment.isSupabaseConfigured) return unconfiguredOutcome()
        val endpoint = environment.supabaseRestTableUrl("venue_change_requests")
        return executeSafe("venue change requests") {
            val response =
                httpClient.get(endpoint) {
                    applyAuthHeaders(accessToken)
                    parameter("select", VENUE_REQUEST_SELECT)
                    parameter("status", "eq.pending")
                    parameter("order", "created_at.asc")
                    parameter("limit", limit.coerceIn(1, 50).toString())
                }
            val text = response.bodyAsText()
            if (!response.status.isSuccess()) {
                return@executeSafe ApiOutcome.Failure(
                    SupabaseErrorMapper.mapError(response.status.value, text, "venue requests"),
                )
            }
            val rows = json.decodeFromString(ListSerializer(ModVenueRequestDto.serializer()), text)
            ApiOutcome.Success(rows.map { it.toDomain() })
        }
    }

    override suspend fun approveVenueRequest(
        accessToken: String,
        requestId: String,
        reviewNote: String,
        markVerified: Boolean,
        forceApply: Boolean,
    ): ApiOutcome<String> {
        if (!UuidValidator.isValid(requestId)) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, "Invalid request ID.", false))
        }
        if (!environment.isSupabaseConfigured) return unconfiguredOutcome()
        val endpoint = environment.supabaseRpcUrl("approve_venue_change_request")
        val payload =
            ApproveVenueRequestRpcPayload(
                requestId = requestId,
                reviewNote = reviewNote.trim().ifEmpty { null },
                markVerified = markVerified,
                forceApply = forceApply,
            )
        return executeSafe("approve venue request") {
            val response =
                httpClient.post(endpoint) {
                    applyAuthHeaders(accessToken)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(ApproveVenueRequestRpcPayload.serializer(), payload))
                }
            val text = response.bodyAsText()
            if (!response.status.isSuccess()) {
                return@executeSafe ApiOutcome.Failure(
                    SupabaseErrorMapper.mapError(response.status.value, text, "approve venue request"),
                )
            }
            val venueId = text.trim().trim('"')
            ApiOutcome.Success(venueId)
        }
    }

    override suspend fun rejectVenueRequest(
        accessToken: String,
        requestId: String,
        reviewNote: String,
    ): ApiOutcome<Unit> {
        if (!UuidValidator.isValid(requestId)) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, "Invalid request ID.", false))
        }
        ModerationTransitionValidator.validateVenueRequestTransition("pending", "reject", reviewNote)?.let { msg ->
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, msg, false))
        }
        if (!environment.isSupabaseConfigured) return unconfiguredOutcome()
        val endpoint = environment.supabaseRpcUrl("reject_venue_change_request")
        val payload = RejectVenueRequestRpcPayload(requestId = requestId, reviewNote = reviewNote.trim())
        return executeSafe("reject venue request") {
            val response =
                httpClient.post(endpoint) {
                    applyAuthHeaders(accessToken)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(RejectVenueRequestRpcPayload.serializer(), payload))
                }
            val text = response.bodyAsText()
            if (!response.status.isSuccess()) {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(response.status.value, text, "reject venue request"))
            } else {
                ApiOutcome.Success(Unit)
            }
        }
    }

    override suspend fun fetchOpenProblemReports(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationProblemReportItem>> {
        if (!environment.isSupabaseConfigured) return unconfiguredOutcome()
        val endpoint = environment.supabaseRestTableUrl("problem_reports")
        return executeSafe("problem reports") {
            val response =
                httpClient.get(endpoint) {
                    applyAuthHeaders(accessToken)
                    parameter("select", PROBLEM_REPORT_SELECT)
                    parameter("status", "in.(open,acknowledged)")
                    parameter("order", "created_at.desc")
                    parameter("limit", limit.coerceIn(1, 50).toString())
                }
            val text = response.bodyAsText()
            if (!response.status.isSuccess()) {
                return@executeSafe ApiOutcome.Failure(
                    SupabaseErrorMapper.mapError(response.status.value, text, "problem reports"),
                )
            }
            val rows = json.decodeFromString(ListSerializer(ModProblemReportDto.serializer()), text)
            ApiOutcome.Success(rows.map { it.toDomain() })
        }
    }

    override suspend fun updateProblemReport(
        accessToken: String,
        update: ProblemReportModerationUpdate,
    ): ApiOutcome<Unit> {
        if (!UuidValidator.isValid(update.reportId)) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, "Invalid report ID.", false))
        }
        ModerationTransitionValidator
            .validateProblemReportTransition(update.status.wireValue, update.resolutionNote)
            ?.let { msg ->
                return ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, msg, false))
            }
        if (!environment.isSupabaseConfigured) return unconfiguredOutcome()
        val endpoint = environment.supabaseRpcUrl("mod_update_problem_report")
        val payload =
            ModUpdateProblemReportRpcPayload(
                reportId = update.reportId,
                status = update.status.wireValue,
                resolutionNote = update.resolutionNote.trim().ifEmpty { null },
                cabinetCondition = update.cabinetCondition?.wireValue,
                cabinetConditionNote = update.cabinetConditionNote?.trim()?.ifEmpty { null },
                autoRestoreCabinet = update.autoRestoreCabinet,
            )
        return executeSafe("update problem report") {
            val response =
                httpClient.post(endpoint) {
                    applyAuthHeaders(accessToken)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(ModUpdateProblemReportRpcPayload.serializer(), payload))
                }
            val text = response.bodyAsText()
            if (!response.status.isSuccess()) {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(response.status.value, text, "update problem report"))
            } else {
                ApiOutcome.Success(Unit)
            }
        }
    }

    override suspend fun fetchOpenContentFlags(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationContentFlagItem>> {
        if (!environment.isSupabaseConfigured) return unconfiguredOutcome()
        val endpoint = environment.supabaseRestTableUrl("content_flags")
        return executeSafe("content flags") {
            val response =
                httpClient.get(endpoint) {
                    applyAuthHeaders(accessToken)
                    parameter("select", CONTENT_FLAG_SELECT)
                    parameter("status", "eq.open")
                    parameter("order", "created_at.asc")
                    parameter("limit", limit.coerceIn(1, 50).toString())
                }
            val text = response.bodyAsText()
            if (!response.status.isSuccess()) {
                return@executeSafe ApiOutcome.Failure(
                    SupabaseErrorMapper.mapError(response.status.value, text, "content flags"),
                )
            }
            val rows = json.decodeFromString(ListSerializer(ModContentFlagDto.serializer()), text)
            ApiOutcome.Success(rows.map { it.toDomain() })
        }
    }

    override suspend fun resolveContentFlag(
        accessToken: String,
        flagId: String,
        status: ContentFlagStatus,
        hideTarget: Boolean,
    ): ApiOutcome<Unit> {
        if (!UuidValidator.isValid(flagId)) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, "Invalid flag ID.", false))
        }
        ModerationTransitionValidator.validateContentFlagTransition("open", status.apiValue)?.let { msg ->
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, msg, false))
        }
        if (!environment.isSupabaseConfigured) return unconfiguredOutcome()
        val endpoint = environment.supabaseRpcUrl("mod_resolve_content_flag")
        val payload =
            ModResolveContentFlagRpcPayload(
                flagId = flagId,
                status = status.apiValue,
                hideTarget = hideTarget,
            )
        return executeSafe("resolve content flag") {
            val response =
                httpClient.post(endpoint) {
                    applyAuthHeaders(accessToken)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(ModResolveContentFlagRpcPayload.serializer(), payload))
                }
            val text = response.bodyAsText()
            if (!response.status.isSuccess()) {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(response.status.value, text, "resolve abuse report"))
            } else {
                ApiOutcome.Success(Unit)
            }
        }
    }

    override suspend fun moderateForumThread(
        accessToken: String,
        threadId: String,
        patch: ForumThreadModerationPatch,
    ): ApiOutcome<ForumThreadModerationResult> {
        if (!UuidValidator.isValid(threadId) || !patch.hasChanges()) {
            return ApiOutcome.Failure(
                AppError(CanonicalErrorCode.VALIDATION_ERROR, "Invalid thread moderation patch.", false),
            )
        }
        if (!environment.isSupabaseConfigured) return unconfiguredOutcome()
        val endpoint = environment.supabaseRestTableUrl("forum_threads")
        val body: JsonObject =
            buildJsonObject {
                patch.isPinned?.let { put("is_pinned", JsonPrimitive(it)) }
                patch.isLocked?.let { put("is_locked", JsonPrimitive(it)) }
                patch.isHidden?.let { put("is_hidden", JsonPrimitive(it)) }
            }
        return executeSafe("moderate thread") {
            val response =
                httpClient.patch(endpoint) {
                    applyAuthHeaders(accessToken)
                    header("Prefer", "return=representation")
                    parameter("id", "eq.$threadId")
                    parameter("select", "id,is_pinned,is_locked,is_hidden")
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(JsonObject.serializer(), body))
                }
            val text = response.bodyAsText()
            if (!response.status.isSuccess()) {
                return@executeSafe ApiOutcome.Failure(
                    SupabaseErrorMapper.mapError(response.status.value, text, "moderate thread"),
                )
            }
            val updated =
                json.decodeFromString(ListSerializer(ForumThreadStateDto.serializer()), text).firstOrNull()
                    ?: return@executeSafe ApiOutcome.Failure(
                        AppError(CanonicalErrorCode.FORBIDDEN, "Moderator permissions are required.", false),
                    )
            ApiOutcome.Success(
                ForumThreadModerationResult(
                    id = updated.id,
                    isPinned = updated.isPinned,
                    isLocked = updated.isLocked,
                    isHidden = updated.isHidden,
                ),
            )
        }
    }

    override suspend fun moderateForumPost(
        accessToken: String,
        postId: String,
        isHidden: Boolean,
    ): ApiOutcome<ForumPostModerationResult> {
        if (!UuidValidator.isValid(postId)) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, "Invalid post ID.", false))
        }
        if (!environment.isSupabaseConfigured) return unconfiguredOutcome()
        val endpoint = environment.supabaseRestTableUrl("forum_posts")
        val body = buildJsonObject { put("is_hidden", JsonPrimitive(isHidden)) }
        return executeSafe("moderate reply") {
            val response =
                httpClient.patch(endpoint) {
                    applyAuthHeaders(accessToken)
                    header("Prefer", "return=representation")
                    parameter("id", "eq.$postId")
                    parameter("select", "id,is_hidden")
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(JsonObject.serializer(), body))
                }
            val text = response.bodyAsText()
            if (!response.status.isSuccess()) {
                return@executeSafe ApiOutcome.Failure(
                    SupabaseErrorMapper.mapError(response.status.value, text, "moderate reply"),
                )
            }
            val updated =
                json.decodeFromString(ListSerializer(ForumPostStateDto.serializer()), text).firstOrNull()
                    ?: return@executeSafe ApiOutcome.Failure(
                        AppError(CanonicalErrorCode.FORBIDDEN, "Moderator permissions are required.", false),
                    )
            ApiOutcome.Success(ForumPostModerationResult(id = updated.id, isHidden = updated.isHidden))
        }
    }

    override suspend fun fetchModerationAuditHistory(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationAuditEntry>> {
        if (!environment.isSupabaseConfigured) return unconfiguredOutcome()
        val revUrl = environment.supabaseRestTableUrl("venue_revisions")
        val flagUrl = environment.supabaseRestTableUrl("content_flags")
        val clamped = limit.coerceIn(1, 30)
        return executeSafe("moderation audit history") {
            val entries = mutableListOf<ModerationAuditEntry>()
            val revResp =
                httpClient.get(revUrl) {
                    applyAuthHeaders(accessToken)
                    parameter(
                        "select",
                        "id,action,summary,created_at," +
                            "approver:profiles!venue_revisions_approved_by_fkey(username)",
                    )
                    parameter("order", "created_at.desc")
                    parameter("limit", clamped.toString())
                }
            if (!revResp.status.isSuccess()) {
                return@executeSafe ApiOutcome.Failure(
                    SupabaseErrorMapper.mapError(revResp.status.value, revResp.bodyAsText(), "audit history"),
                )
            }
            val revs = json.decodeFromString(ListSerializer(AuditVenueRevisionDto.serializer()), revResp.bodyAsText())
            entries += revs.map { it.toAuditEntry() }

            val flagResp =
                httpClient.get(flagUrl) {
                    applyAuthHeaders(accessToken)
                    parameter(
                        "select",
                        "id,target_type,status,resolved_at,created_at," +
                            "resolver:profiles!content_flags_resolved_by_fkey(username)",
                    )
                    parameter("status", "in.(resolved,dismissed)")
                    parameter("order", "resolved_at.desc.nullslast")
                    parameter("limit", clamped.toString())
                }
            if (!flagResp.status.isSuccess()) {
                return@executeSafe ApiOutcome.Failure(
                    SupabaseErrorMapper.mapError(flagResp.status.value, flagResp.bodyAsText(), "audit history"),
                )
            }
            val flags =
                json.decodeFromString(ListSerializer(AuditFlagResolutionDto.serializer()), flagResp.bodyAsText())
            entries += flags.map { it.toAuditEntry() }

            ApiOutcome.Success(entries.sortedByDescending { it.occurredAt }.take(clamped))
        }
    }

    private fun io.ktor.client.request.HttpRequestBuilder.applyAuthHeaders(accessToken: String) {
        header("apikey", environment.supabaseAnonKey)
        header(HttpHeaders.Authorization, "Bearer $accessToken")
        header(HttpHeaders.Accept, "application/json")
        header("X-Rhyvia-Platform", "android")
        header("X-Rhyvia-App-Version", appVersionName)
    }

    private fun <T> unconfiguredOutcome(): ApiOutcome<T> =
        ApiOutcome.Failure(
            AppError(CanonicalErrorCode.UNAVAILABLE, "Supabase backend is not configured.", false),
        )

    private suspend fun <T> executeSafe(
        label: String,
        block: suspend () -> ApiOutcome<T>,
    ): ApiOutcome<T> =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Could not reach RHYVIA servers for $label.",
                    retryable = true,
                ),
            )
        }

    companion object {
        private const val VENUE_REQUEST_SELECT =
            "id,request_type,venue_id,reason,status,review_note,created_at,reviewed_at," +
                "submitter:profiles!venue_change_requests_submitted_by_fkey(username)," +
                "venues(name,city)"
        private const val PROBLEM_REPORT_SELECT =
            "id,venue_id,cabinet_id,category,severity,title,description,status," +
                "resolution_note,created_at,resolved_at," +
                "reporter:profiles!problem_reports_reporter_id_fkey(username)," +
                "venues(name),venue_cabinets(label,condition)"
        private const val CONTENT_FLAG_SELECT =
            "id,target_type,target_id,reason,status,created_at,resolved_at," +
                "reporter:profiles!content_flags_reporter_id_fkey(username)"
    }
}

@Serializable
private data class ContentFlagInsertPayload(
    @SerialName("reporter_id") val reporterId: String,
    @SerialName("target_type") val targetType: String,
    @SerialName("target_id") val targetId: String,
    val reason: String,
    val status: String,
)

@Serializable
private data class ApproveVenueRequestRpcPayload(
    @SerialName("p_request_id") val requestId: String,
    @SerialName("p_review_note") val reviewNote: String?,
    @SerialName("p_mark_verified") val markVerified: Boolean,
    @SerialName("p_force_apply") val forceApply: Boolean,
)

@Serializable
private data class RejectVenueRequestRpcPayload(
    @SerialName("p_request_id") val requestId: String,
    @SerialName("p_review_note") val reviewNote: String,
)

@Serializable
private data class ModUpdateProblemReportRpcPayload(
    @SerialName("p_report_id") val reportId: String,
    @SerialName("p_status") val status: String,
    @SerialName("p_resolution_note") val resolutionNote: String?,
    @SerialName("p_cabinet_condition") val cabinetCondition: String?,
    @SerialName("p_cabinet_condition_note") val cabinetConditionNote: String?,
    @SerialName("p_auto_restore_cabinet") val autoRestoreCabinet: Boolean,
)

@Serializable
private data class ModResolveContentFlagRpcPayload(
    @SerialName("p_flag_id") val flagId: String,
    @SerialName("p_status") val status: String,
    @SerialName("p_hide_target") val hideTarget: Boolean,
)

@Serializable
private data class IdOnlyDto(
    val id: String,
)

@Serializable
private data class UsernameJoinDto(
    val username: String? = null,
)

@Serializable
private data class VenueSummaryJoinDto(
    val name: String? = null,
    val city: String? = null,
)

@Serializable
private data class CabinetSummaryJoinDto(
    val label: String? = null,
    val condition: String? = null,
)

@Serializable
private data class ModVenueRequestDto(
    val id: String,
    @SerialName("request_type") val requestType: VenueChangeRequestType,
    @SerialName("venue_id") val venueId: String? = null,
    val reason: String,
    val status: VenueChangeRequestStatus,
    @SerialName("review_note") val reviewNote: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("reviewed_at") val reviewedAt: String? = null,
    val submitter: UsernameJoinDto? = null,
    val venues: VenueSummaryJoinDto? = null,
) {
    fun toDomain(): ModerationVenueRequestItem =
        ModerationVenueRequestItem(
            id = id,
            requestType = requestType,
            venueId = venueId,
            venueName = venues?.name,
            venueCity = venues?.city,
            submitterUsername = submitter?.username,
            reason = reason,
            status = status,
            reviewNote = reviewNote,
            createdAt = createdAt,
            reviewedAt = reviewedAt,
        )
}

@Serializable
private data class ModProblemReportDto(
    val id: String,
    @SerialName("venue_id") val venueId: String,
    @SerialName("cabinet_id") val cabinetId: String? = null,
    val category: ProblemReportCategory,
    val severity: ProblemReportSeverity,
    val title: String,
    val description: String,
    val status: ProblemReportStatus,
    @SerialName("resolution_note") val resolutionNote: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("resolved_at") val resolvedAt: String? = null,
    val reporter: UsernameJoinDto? = null,
    val venues: VenueSummaryJoinDto? = null,
    @SerialName("venue_cabinets") val venueCabinets: CabinetSummaryJoinDto? = null,
) {
    fun toDomain(): ModerationProblemReportItem =
        ModerationProblemReportItem(
            id = id,
            venueId = venueId,
            venueName = venues?.name,
            cabinetId = cabinetId,
            cabinetLabel = venueCabinets?.label,
            cabinetCondition = venueCabinets?.condition,
            reporterUsername = reporter?.username,
            category = category,
            severity = severity,
            title = title,
            description = description,
            status = status,
            resolutionNote = resolutionNote,
            createdAt = createdAt,
            resolvedAt = resolvedAt,
        )
}

@Serializable
private data class ModContentFlagDto(
    val id: String,
    @SerialName("target_type") val targetType: AbuseReportTargetType,
    @SerialName("target_id") val targetId: String,
    val reason: String,
    val status: ContentFlagStatus,
    @SerialName("created_at") val createdAt: String,
    @SerialName("resolved_at") val resolvedAt: String? = null,
    val reporter: UsernameJoinDto? = null,
) {
    fun toDomain(): ModerationContentFlagItem =
        ModerationContentFlagItem(
            id = id,
            targetType = targetType,
            targetId = targetId,
            reporterUsername = reporter?.username,
            reason = reason,
            status = status,
            createdAt = createdAt,
            resolvedAt = resolvedAt,
        )
}

@Serializable
private data class ForumThreadStateDto(
    val id: String,
    @SerialName("is_pinned") val isPinned: Boolean,
    @SerialName("is_locked") val isLocked: Boolean,
    @SerialName("is_hidden") val isHidden: Boolean,
)

@Serializable
private data class ForumPostStateDto(
    val id: String,
    @SerialName("is_hidden") val isHidden: Boolean,
)

@Serializable
private data class AuditVenueRevisionDto(
    val id: String,
    val action: String,
    val summary: String,
    @SerialName("created_at") val createdAt: String,
    val approver: UsernameJoinDto? = null,
) {
    fun toAuditEntry(): ModerationAuditEntry =
        ModerationAuditEntry(
            id = "rev-$id",
            source = ModerationAuditSource.VENUE_REVISION,
            actionLabel = action.replace('_', ' '),
            summary = summary,
            actorLabel = approver?.username?.let { "@$it" } ?: "System",
            occurredAt = createdAt,
        )
}

@Serializable
private data class AuditFlagResolutionDto(
    val id: String,
    @SerialName("target_type") val targetType: String,
    val status: String,
    @SerialName("resolved_at") val resolvedAt: String? = null,
    @SerialName("created_at") val createdAt: String,
    val resolver: UsernameJoinDto? = null,
) {
    fun toAuditEntry(): ModerationAuditEntry =
        ModerationAuditEntry(
            id = "flag-$id",
            source = ModerationAuditSource.CONTENT_FLAG_RESOLUTION,
            actionLabel = "flag $status",
            summary = "Resolved abuse flag on $targetType",
            actorLabel = resolver?.username?.let { "@$it" } ?: "Moderator",
            occurredAt = resolvedAt ?: createdAt,
        )
}
