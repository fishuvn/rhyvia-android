package app.rhyvia.android.forum

import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.database.ForumCacheStore
import app.rhyvia.android.core.model.AbuseReportTargetType
import app.rhyvia.android.core.model.AccountSafetyCapabilities
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.CanonicalForumCategories
import app.rhyvia.android.core.model.ForumCategory
import app.rhyvia.android.core.model.ForumPostItem
import app.rhyvia.android.core.model.ForumReplyDraft
import app.rhyvia.android.core.model.ForumSortOption
import app.rhyvia.android.core.model.ForumThreadDraft
import app.rhyvia.android.core.model.ForumThreadModerationPatch
import app.rhyvia.android.core.model.ForumThreadSummary
import app.rhyvia.android.core.model.UuidValidator
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.ForumRemoteDataSource
import app.rhyvia.android.core.network.ForumThreadQuery
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

sealed interface ForumWriteState<out T> {
    data object Idle : ForumWriteState<Nothing>

    data object Submitting : ForumWriteState<Nothing>

    data class Succeeded<T>(
        val record: T?,
        val idempotentDuplicate: Boolean = false,
    ) : ForumWriteState<T>

    data class Failed(
        val error: AppError,
    ) : ForumWriteState<Nothing>
}

data class ForumThreadDetailUiState(
    val threadId: String,
    val thread: ForumThreadSummary? = null,
    val posts: List<ForumPostItem> = emptyList(),
    val isLoading: Boolean = false,
    val isLoadingMorePosts: Boolean = false,
    val hasMorePosts: Boolean = false,
    val staleBanner: String? = null,
    val error: AppError? = null,
    val targetPostId: String? = null,
    val highlightedPostId: String? = null,
    val targetPostUnavailableBanner: String? = null,
)

data class ForumUiState(
    val activeUserId: String? = null,
    val categories: List<ForumCategory> = CanonicalForumCategories.defaultCategories,
    val selectedCategoryId: String? = null,
    val searchQuery: String = "",
    val sort: ForumSortOption = ForumSortOption.LATEST,
    val threads: List<ForumThreadSummary> = emptyList(),
    val isLoadingThreads: Boolean = false,
    val isLoadingMoreThreads: Boolean = false,
    val hasMoreThreads: Boolean = false,
    val staleBanner: String? = null,
    val error: AppError? = null,
    val activeDetail: ForumThreadDetailUiState? = null,
    val threadDraft: ForumThreadDraft? = null,
    val threadWriteState: ForumWriteState<ForumThreadSummary> = ForumWriteState.Idle,
    val replyDraft: ForumReplyDraft? = null,
    val replyWriteState: ForumWriteState<ForumPostItem> = ForumWriteState.Idle,
)

data class ForumCallbacks(
    val onRefresh: () -> Unit,
    val onSelectCategory: (String?) -> Unit,
    val onSearchQueryChange: (String) -> Unit,
    val onSelectSort: (ForumSortOption) -> Unit,
    val onLoadMoreThreads: () -> Unit,
    val onOpenThread: (String) -> Unit,
    val onCloseThread: () -> Unit,
    val onLoadMorePosts: () -> Unit,
    val onClearHighlight: () -> Unit,
    val onStartThreadDraft: (String) -> Unit,
    val onUpdateThreadDraft: ((ForumThreadDraft) -> ForumThreadDraft) -> Unit,
    val onSubmitThread: () -> Unit,
    val onUpdateReplyDraft: ((ForumReplyDraft) -> ForumReplyDraft) -> Unit,
    val onSubmitReply: () -> Unit,
    val accountSafety: AccountSafetyCapabilities = AccountSafetyCapabilities(),
    val onReportTarget: (AbuseReportTargetType, String, Boolean) -> Unit = { _, _, _ -> },
    val onModerateThread: (String, ForumThreadModerationPatch) -> Unit = { _, _ -> },
    val onModeratePost: (String, Boolean) -> Unit = { _, _ -> },
)

class ForumController(
    private val remote: ForumRemoteDataSource,
    private val cache: ForumCacheStore?,
    private val pageSize: Int = 20,
    private val postPageSize: Int = 50,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    private val _state = MutableStateFlow(ForumUiState())
    val state: StateFlow<ForumUiState> = _state.asStateFlow()

    fun syncSession(session: StoredAuthSession?) {
        val nextUid = session?.takeIf { !it.isExpired(clockEpochMs() / 1000L) }?.userId
        val prevUid = _state.value.activeUserId
        when {
            prevUid != null && nextUid != prevUid ->
                _state.update {
                    it.copy(
                        activeUserId = nextUid,
                        threadDraft = null,
                        threadWriteState = ForumWriteState.Idle,
                        replyDraft = null,
                        replyWriteState = ForumWriteState.Idle,
                    )
                }
            prevUid == null && nextUid != null ->
                _state.update { it.copy(activeUserId = nextUid) }
        }
    }

    suspend fun loadCategories() {
        val res = remote.fetchCategories()
        if (res is ApiOutcome.Success) {
            _state.update { it.copy(categories = res.data) }
        }
    }

    suspend fun loadThreads(
        session: StoredAuthSession? = null,
        categoryId: String? = _state.value.selectedCategoryId,
        searchQuery: String = _state.value.searchQuery,
        sort: ForumSortOption = _state.value.sort,
    ) {
        syncSession(session)
        _state.update {
            it.copy(
                selectedCategoryId = categoryId,
                searchQuery = searchQuery,
                sort = sort,
                isLoadingThreads = true,
                error = null,
            )
        }
        val query = ForumThreadQuery(categoryId, searchQuery, sort, limit = pageSize, offset = 0)
        val token = validSession(session)?.accessToken
        when (val res = remote.fetchThreads(query, accessToken = token)) {
            is ApiOutcome.Success -> {
                cache?.saveThreads(res.data, fetchedAtEpochMs = clockEpochMs())
                _state.update {
                    it.copy(
                        threads = res.data,
                        isLoadingThreads = false,
                        hasMoreThreads = res.data.size >= pageSize,
                        staleBanner = null,
                        error = null,
                    )
                }
            }
            is ApiOutcome.Failure -> handleThreadsFailure(categoryId, searchQuery, res.error)
        }
    }

    private suspend fun handleThreadsFailure(
        categoryId: String?,
        searchQuery: String,
        error: AppError,
    ) {
        val cached = cache?.readCachedThreads(categoryId, searchQuery, nowEpochMs = clockEpochMs())
        val fallback = cached?.threads.orEmpty().ifEmpty { _state.value.threads }
        _state.update {
            it.copy(
                threads = fallback,
                isLoadingThreads = false,
                hasMoreThreads = false,
                staleBanner = if (fallback.isNotEmpty()) "Offline · showing cached discussions" else null,
                error = if (fallback.isEmpty()) error else null,
            )
        }
    }

    suspend fun loadMoreThreads(session: StoredAuthSession? = null) {
        val cur = _state.value
        if (cur.isLoadingThreads || cur.isLoadingMoreThreads || !cur.hasMoreThreads) return
        _state.update { it.copy(isLoadingMoreThreads = true, error = null) }
        val query = ForumThreadQuery(cur.selectedCategoryId, cur.searchQuery, cur.sort, pageSize, cur.threads.size)
        when (val res = remote.fetchThreads(query, accessToken = validSession(session)?.accessToken)) {
            is ApiOutcome.Success ->
                _state.update { state ->
                    val existingIds = state.threads.mapTo(hashSetOf()) { it.id }
                    val merged = state.threads + res.data.filter { it.id !in existingIds }
                    state.copy(
                        threads = merged,
                        isLoadingMoreThreads = false,
                        hasMoreThreads = res.data.size >= pageSize,
                    )
                }
            is ApiOutcome.Failure ->
                _state.update { it.copy(isLoadingMoreThreads = false, error = res.error) }
        }
    }

    suspend fun openThread(
        threadId: String,
        targetPostId: String? = null,
        session: StoredAuthSession? = null,
    ) {
        syncSession(session)
        if (!UuidValidator.isValid(threadId)) {
            _state.update {
                it.copy(
                    activeDetail =
                        ForumThreadDetailUiState(
                            threadId = threadId,
                            error = AppError(CanonicalErrorCode.VALIDATION_ERROR, "Invalid forum link.", false),
                        ),
                )
            }
            return
        }
        val cleanTarget = targetPostId?.takeIf { UuidValidator.isValid(it) }
        _state.update {
            it.copy(
                activeDetail =
                    ForumThreadDetailUiState(
                        threadId = threadId,
                        isLoading = true,
                        targetPostId = cleanTarget,
                    ),
                replyDraft = ForumReplyDraft(threadId = threadId),
                replyWriteState = ForumWriteState.Idle,
            )
        }
        val token = validSession(session)?.accessToken
        val threadRes = remote.fetchThreadById(threadId, accessToken = token)
        if (threadRes is ApiOutcome.Failure) {
            applyCachedThreadDetailFallback(threadId, cleanTarget, threadRes.error)
            return
        }
        val thread = (threadRes as ApiOutcome.Success).data
        val postsRes = remote.fetchThreadPosts(threadId, limit = postPageSize, offset = 0, accessToken = token)
        val posts = (postsRes as? ApiOutcome.Success)?.data.orEmpty()
        cache?.saveThreadDetail(thread, posts, fetchedAtEpochMs = clockEpochMs())
        val resolvedTarget = resolveTargetPostState(posts, cleanTarget, hasMore = posts.size >= postPageSize)
        _state.update {
            it.copy(
                activeDetail =
                    ForumThreadDetailUiState(
                        threadId = threadId,
                        thread = thread,
                        posts = posts,
                        isLoading = false,
                        hasMorePosts = posts.size >= postPageSize,
                        targetPostId = cleanTarget,
                        highlightedPostId = resolvedTarget.first,
                        targetPostUnavailableBanner = resolvedTarget.second,
                        error = (postsRes as? ApiOutcome.Failure)?.error,
                    ),
            )
        }
    }

    private suspend fun applyCachedThreadDetailFallback(
        threadId: String,
        targetPostId: String?,
        error: AppError,
    ) {
        val cached = cache?.readThreadDetail(threadId, nowEpochMs = clockEpochMs())
        if (cached != null && error.code != CanonicalErrorCode.NOT_FOUND) {
            val resolved = resolveTargetPostState(cached.posts, targetPostId, hasMore = false)
            _state.update {
                it.copy(
                    activeDetail =
                        ForumThreadDetailUiState(
                            threadId = threadId,
                            thread = cached.thread,
                            posts = cached.posts,
                            isLoading = false,
                            staleBanner = "Offline · showing cached thread",
                            targetPostId = targetPostId,
                            highlightedPostId = resolved.first,
                            targetPostUnavailableBanner = resolved.second,
                        ),
                )
            }
        } else {
            _state.update {
                it.copy(
                    activeDetail =
                        ForumThreadDetailUiState(
                            threadId = threadId,
                            isLoading = false,
                            error = error,
                            targetPostId = targetPostId,
                        ),
                )
            }
        }
    }

    suspend fun loadMorePosts(session: StoredAuthSession? = null) {
        val detail = _state.value.activeDetail ?: return
        if (detail.isLoading || detail.isLoadingMorePosts || !detail.hasMorePosts) return
        _state.update { it.copy(activeDetail = detail.copy(isLoadingMorePosts = true, error = null)) }
        val res =
            remote.fetchThreadPosts(
                threadId = detail.threadId,
                limit = postPageSize,
                offset = detail.posts.size,
                accessToken = validSession(session)?.accessToken,
            )
        when (res) {
            is ApiOutcome.Success -> {
                val existingIds = detail.posts.mapTo(hashSetOf()) { it.id }
                val merged = detail.posts + res.data.filter { it.id !in existingIds }
                val hasMore = res.data.size >= postPageSize
                val resolved = resolveTargetPostState(merged, detail.targetPostId, hasMore)
                detail.thread?.let { cache?.saveThreadDetail(it, merged, clockEpochMs()) }
                _state.update {
                    it.copy(
                        activeDetail =
                            detail.copy(
                                posts = merged,
                                isLoadingMorePosts = false,
                                hasMorePosts = hasMore,
                                highlightedPostId = resolved.first,
                                targetPostUnavailableBanner = resolved.second,
                            ),
                    )
                }
            }
            is ApiOutcome.Failure ->
                _state.update { it.copy(activeDetail = detail.copy(isLoadingMorePosts = false, error = res.error)) }
        }
    }

    fun clearTargetPostHighlight() {
        _state.update { state ->
            val detail = state.activeDetail ?: return@update state
            state.copy(activeDetail = detail.copy(highlightedPostId = null))
        }
    }

    fun closeThreadDetail() {
        _state.update {
            it.copy(activeDetail = null, replyDraft = null, replyWriteState = ForumWriteState.Idle)
        }
    }

    fun startThreadDraft(categoryId: String) {
        _state.update {
            it.copy(
                threadDraft = ForumThreadDraft(categoryId = categoryId),
                threadWriteState = ForumWriteState.Idle,
            )
        }
    }

    fun updateThreadDraft(transform: (ForumThreadDraft) -> ForumThreadDraft) {
        _state.update { state ->
            val current = state.threadDraft ?: return@update state
            state.copy(threadDraft = transform(current))
        }
    }

    /**
     * Submits a new forum thread using its persistent `clientRequestId`.
     * Never claims success optimistically before server confirmation.
     */
    suspend fun submitThread(session: StoredAuthSession?): ApiOutcome<ForumThreadSummary?> {
        syncSession(session)
        val draft = _state.value.threadDraft
        val valid = validSession(session)
        val preflight =
            when {
                draft == null -> AppError(CanonicalErrorCode.VALIDATION_ERROR, "No thread draft active.", false)
                valid == null -> AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to start a discussion.", false)
                draft.validate() != null ->
                    AppError(CanonicalErrorCode.VALIDATION_ERROR, draft.validate().orEmpty(), false)
                else -> null
            }
        if (preflight != null) return failThreadWrite(preflight)
        if (_state.value.threadWriteState is ForumWriteState.Submitting) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.CONFLICT, "Thread submission in progress.", false))
        }
        val activeDraft = requireNotNull(draft)
        val activeSession = requireNotNull(valid)
        _state.update { it.copy(threadWriteState = ForumWriteState.Submitting) }
        return when (val res = remote.createThread(activeSession.accessToken, activeSession.userId, activeDraft)) {
            is ApiOutcome.Success -> {
                _state.update { state ->
                    val updated = listOf(res.data) + state.threads.filterNot { it.id == res.data.id }
                    state.copy(
                        threads = updated,
                        threadWriteState = ForumWriteState.Succeeded(res.data, idempotentDuplicate = false),
                    )
                }
                ApiOutcome.Success(res.data)
            }
            is ApiOutcome.Failure -> handleThreadWriteFailure(res.error)
        }
    }

    private fun handleThreadWriteFailure(error: AppError): ApiOutcome<ForumThreadSummary?> =
        if (error.code == CanonicalErrorCode.CONFLICT) {
            val dup = ForumWriteState.Succeeded<ForumThreadSummary>(record = null, idempotentDuplicate = true)
            _state.update { it.copy(threadWriteState = dup) }
            ApiOutcome.Success(null)
        } else {
            failThreadWrite(error)
        }

    fun updateReplyDraft(transform: (ForumReplyDraft) -> ForumReplyDraft) {
        _state.update { state ->
            val current = state.replyDraft ?: return@update state
            state.copy(replyDraft = transform(current))
        }
    }

    /**
     * Submits a reply to the active thread using its persistent `clientRequestId`.
     * Blocks replies to locked or hidden threads and never claims success optimistically.
     */
    suspend fun submitReply(session: StoredAuthSession?): ApiOutcome<ForumPostItem?> {
        syncSession(session)
        val detail = _state.value.activeDetail
        val draft = _state.value.replyDraft
        val valid = validSession(session)
        val preflight = validateReplyPreflight(detail, draft, valid)
        if (preflight != null) return failReplyWrite(preflight)
        if (_state.value.replyWriteState is ForumWriteState.Submitting) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.CONFLICT, "Reply submission in progress.", false))
        }
        val activeDraft = requireNotNull(draft)
        val activeSession = requireNotNull(valid)
        _state.update { it.copy(replyWriteState = ForumWriteState.Submitting) }
        return when (val res = remote.createReply(activeSession.accessToken, activeSession.userId, activeDraft)) {
            is ApiOutcome.Success -> {
                _state.update { state ->
                    val curDetail = state.activeDetail
                    val updatedDetail =
                        curDetail?.copy(
                            posts = curDetail.posts + res.data,
                            thread = curDetail.thread?.copy(replyCount = curDetail.thread.replyCount + 1),
                        )
                    state.copy(
                        activeDetail = updatedDetail,
                        replyDraft = ForumReplyDraft(threadId = activeDraft.threadId),
                        replyWriteState = ForumWriteState.Succeeded(res.data, idempotentDuplicate = false),
                    )
                }
                ApiOutcome.Success(res.data)
            }
            is ApiOutcome.Failure -> handleReplyWriteFailure(res.error)
        }
    }

    private fun validateReplyPreflight(
        detail: ForumThreadDetailUiState?,
        draft: ForumReplyDraft?,
        valid: StoredAuthSession?,
    ): AppError? =
        when {
            draft == null || detail == null ->
                AppError(CanonicalErrorCode.VALIDATION_ERROR, "Open a thread before replying.", false)
            detail.thread?.isHidden == true ->
                AppError(CanonicalErrorCode.FORBIDDEN, "Replies cannot be posted to a hidden thread.", false)
            detail.thread?.isLocked == true ->
                AppError(CanonicalErrorCode.FORBIDDEN, "This thread is locked and no longer accepts replies.", false)
            valid == null ->
                AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to reply.", false)
            draft.validate() != null ->
                AppError(CanonicalErrorCode.VALIDATION_ERROR, draft.validate().orEmpty(), false)
            else -> null
        }

    private fun handleReplyWriteFailure(error: AppError): ApiOutcome<ForumPostItem?> =
        if (error.code == CanonicalErrorCode.CONFLICT) {
            val dup = ForumWriteState.Succeeded<ForumPostItem>(record = null, idempotentDuplicate = true)
            _state.update { it.copy(replyWriteState = dup) }
            ApiOutcome.Success(null)
        } else {
            failReplyWrite(error)
        }

    private fun resolveTargetPostState(
        posts: List<ForumPostItem>,
        targetPostId: String?,
        hasMore: Boolean,
    ): Pair<String?, String?> {
        if (targetPostId == null) return null to null
        val matched = posts.firstOrNull { it.id == targetPostId }
        return when {
            matched != null && !matched.isHidden -> targetPostId to null
            matched != null && matched.isHidden -> null to "The referenced reply is hidden or unavailable."
            !hasMore -> null to "The referenced reply could not be found (it may have been removed)."
            else -> null to "Referenced reply is on a later page. Tap Load more replies."
        }
    }

    private fun failThreadWrite(error: AppError): ApiOutcome.Failure {
        _state.update { it.copy(threadWriteState = ForumWriteState.Failed(error)) }
        return ApiOutcome.Failure(error)
    }

    private fun failReplyWrite(error: AppError): ApiOutcome.Failure {
        _state.update { it.copy(replyWriteState = ForumWriteState.Failed(error)) }
        return ApiOutcome.Failure(error)
    }

    private fun validSession(session: StoredAuthSession?): StoredAuthSession? =
        session?.takeIf { !it.isExpired(clockEpochMs() / 1000L) }
}
