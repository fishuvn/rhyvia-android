package app.rhyvia.android.notifications

import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.NotificationItem
import app.rhyvia.android.core.model.NotificationPreferences
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.NotificationRemoteDataSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant

data class NotificationsUiState(
    val activeUserId: String? = null,
    val items: List<NotificationItem> = emptyList(),
    val unreadOnlyFilter: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val isMarkingAllRead: Boolean = false,
    val error: AppError? = null,
    val preferences: NotificationPreferences? = null,
    val isLoadingPreferences: Boolean = false,
    val isSavingPreferences: Boolean = false,
    val preferencesError: AppError? = null,
    val staleBanner: String? = null,
) {
    val unreadCount: Int
        get() = items.count { it.isUnread }
}

/**
 * Pure coroutine controller for the M4 in-app notification inbox and preferences experience.
 * Enforces strict user-session scoping, optimistic-update rollback on preference failures,
 * pagination, per-item mark-read, mark-all-read, and invalidation on incoming push messages.
 */
class NotificationsController(
    private val remote: NotificationRemoteDataSource,
    private val pageSize: Int = DEFAULT_PAGE_SIZE,
    private val nowIso: () -> String = { Instant.now().toString() },
    private val clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    private val _state = MutableStateFlow(NotificationsUiState())
    val state: StateFlow<NotificationsUiState> = _state.asStateFlow()
    private var sessionGeneration: Long = 0L

    fun syncSession(session: StoredAuthSession?) {
        val nextUid = session?.takeIf { !it.isExpired(clockEpochSec()) }?.userId
        if (nextUid != _state.value.activeUserId) {
            sessionGeneration += 1L
            _state.value = NotificationsUiState(activeUserId = nextUid)
        }
    }

    suspend fun loadInitial(
        session: StoredAuthSession?,
        unreadOnly: Boolean = _state.value.unreadOnlyFilter,
    ) {
        syncSession(session)
        val valid = requireValidSession(session) ?: return
        val generation = sessionGeneration
        _state.update {
            it.copy(
                unreadOnlyFilter = unreadOnly,
                isLoading = true,
                error = null,
                staleBanner = null,
            )
        }
        val result = remote.fetchNotifications(valid.accessToken, pageSize, 0, unreadOnly)
        if (sessionGeneration != generation) return
        when (result) {
            is ApiOutcome.Success ->
                _state.update {
                    it.copy(
                        items = result.data,
                        isLoading = false,
                        hasMore = result.data.size >= pageSize,
                        error = null,
                        staleBanner = null,
                    )
                }
            is ApiOutcome.Failure ->
                _state.update { current ->
                    val offlineWithCache =
                        result.error.code == CanonicalErrorCode.UNAVAILABLE && current.items.isNotEmpty()
                    current.copy(
                        isLoading = false,
                        error = if (offlineWithCache) null else result.error,
                        staleBanner = if (offlineWithCache) "Offline — showing last loaded notifications." else null,
                    )
                }
        }
    }

    suspend fun loadNextPage(session: StoredAuthSession?) {
        val current = _state.value
        if (current.isLoading || current.isLoadingMore || !current.hasMore) return
        val valid = requireValidSession(session) ?: return
        val generation = sessionGeneration
        _state.update { it.copy(isLoadingMore = true, error = null) }
        val offset = current.items.size
        val result = remote.fetchNotifications(valid.accessToken, pageSize, offset, current.unreadOnlyFilter)
        if (sessionGeneration != generation) return
        when (result) {
            is ApiOutcome.Success ->
                _state.update { state ->
                    val existingIds = state.items.mapTo(hashSetOf()) { it.id }
                    val merged = state.items + result.data.filter { it.id !in existingIds }
                    state.copy(
                        items = merged,
                        isLoadingMore = false,
                        hasMore = result.data.size >= pageSize,
                    )
                }
            is ApiOutcome.Failure ->
                _state.update { it.copy(isLoadingMore = false, error = result.error) }
        }
    }

    suspend fun markItemRead(
        session: StoredAuthSession?,
        notificationId: String,
    ): ApiOutcome<Unit> {
        val valid = requireValidSession(session) ?: return unauthenticatedOutcome()
        val item = _state.value.items.firstOrNull { it.id == notificationId } ?: return ApiOutcome.Success(Unit)
        if (!item.isUnread) return ApiOutcome.Success(Unit)
        val readAt = nowIso()
        return when (val res = remote.markNotificationRead(valid.accessToken, notificationId, readAt)) {
            is ApiOutcome.Success -> {
                _state.update { state ->
                    val updated =
                        state.items.map { existing ->
                            if (existing.id == notificationId) existing.copy(readAt = readAt) else existing
                        }
                    state.copy(
                        items = if (state.unreadOnlyFilter) updated.filter { it.isUnread } else updated,
                        error = null,
                    )
                }
                ApiOutcome.Success(Unit)
            }
            is ApiOutcome.Failure -> {
                _state.update { it.copy(error = res.error) }
                res
            }
        }
    }

    suspend fun markAllRead(session: StoredAuthSession?): ApiOutcome<Int> {
        val valid = requireValidSession(session) ?: return unauthenticatedOutcome()
        if (_state.value.isMarkingAllRead) return ApiOutcome.Success(0)
        _state.update { it.copy(isMarkingAllRead = true, error = null) }
        return when (val res = remote.markAllNotificationsRead(valid.accessToken)) {
            is ApiOutcome.Success -> {
                val readAt = nowIso()
                _state.update { state ->
                    val updated = state.items.map { if (it.isUnread) it.copy(readAt = readAt) else it }
                    state.copy(
                        items = if (state.unreadOnlyFilter) emptyList() else updated,
                        isMarkingAllRead = false,
                        error = null,
                    )
                }
                res
            }
            is ApiOutcome.Failure -> {
                _state.update { it.copy(isMarkingAllRead = false, error = res.error) }
                res
            }
        }
    }

    suspend fun loadPreferences(session: StoredAuthSession?) {
        syncSession(session)
        val valid = requireValidSession(session) ?: return
        val generation = sessionGeneration
        _state.update { it.copy(isLoadingPreferences = true, preferencesError = null) }
        val res = remote.fetchNotificationPreferences(valid.accessToken, valid.userId)
        if (sessionGeneration != generation) return
        when (res) {
            is ApiOutcome.Success ->
                _state.update {
                    it.copy(
                        preferences = res.data,
                        isLoadingPreferences = false,
                        preferencesError = null,
                    )
                }
            is ApiOutcome.Failure ->
                _state.update {
                    it.copy(
                        isLoadingPreferences = false,
                        preferencesError = res.error,
                    )
                }
        }
    }

    /**
     * Updates preferences with optimistic UI state and automatic rollback if the server call fails.
     */
    suspend fun updatePreferences(
        session: StoredAuthSession?,
        transform: (NotificationPreferences) -> NotificationPreferences,
    ): ApiOutcome<NotificationPreferences> {
        val valid = requireValidSession(session) ?: return unauthenticatedOutcome()
        val previous = _state.value.preferences ?: NotificationPreferences(userId = valid.userId)
        val next = transform(previous).copy(userId = valid.userId)
        _state.update {
            it.copy(
                preferences = next,
                isSavingPreferences = true,
                preferencesError = null,
            )
        }
        return when (val res = remote.upsertNotificationPreferences(valid.accessToken, next)) {
            is ApiOutcome.Success -> {
                _state.update {
                    it.copy(
                        preferences = res.data,
                        isSavingPreferences = false,
                        preferencesError = null,
                    )
                }
                res
            }
            is ApiOutcome.Failure -> {
                _state.update {
                    it.copy(
                        preferences = previous,
                        isSavingPreferences = false,
                        preferencesError = res.error,
                    )
                }
                res
            }
        }
    }

    private fun requireValidSession(session: StoredAuthSession?): StoredAuthSession? {
        if (session == null || session.isExpired(clockEpochSec())) {
            _state.update {
                it.copy(
                    isLoading = false,
                    isLoadingMore = false,
                    error = AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to view notifications.", false),
                )
            }
            return null
        }
        return session
    }

    private fun unauthenticatedOutcome(): ApiOutcome.Failure =
        ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to continue.", false))

    companion object {
        const val DEFAULT_PAGE_SIZE = 25
    }
}
