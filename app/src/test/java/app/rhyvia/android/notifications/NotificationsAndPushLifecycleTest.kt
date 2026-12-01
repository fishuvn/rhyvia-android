package app.rhyvia.android.notifications

import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.NotificationEventType
import app.rhyvia.android.core.model.NotificationItem
import app.rhyvia.android.core.model.NotificationPreferences
import app.rhyvia.android.core.model.PushEnvironment
import app.rhyvia.android.core.model.PushPermissionStatus
import app.rhyvia.android.core.model.PushProvider
import app.rhyvia.android.core.model.PushTokenRegistrationRequest
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.NotificationRemoteDataSource
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class NotificationsAndPushLifecycleTest {
    private val userA =
        StoredAuthSession(
            userId = "11111111-1111-4111-8111-111111111111",
            accessToken = "jwt-a",
            refreshToken = "ref-a",
            expiresAtEpochSec = 2_000_000_000L,
        )
    private val userB = userA.copy(userId = "22222222-2222-4222-8222-222222222222", accessToken = "jwt-b")
    private val expiredUser = userA.copy(expiresAtEpochSec = 100L)
    private val fcmToken1 = "fcm_token_one_0123456789abcdef0123456789"
    private val fcmToken2 = "fcm_token_two_0123456789abcdef0123456789"

    private class FakeNotificationRemote : NotificationRemoteDataSource {
        val registeredRequests = mutableListOf<Pair<String, PushTokenRegistrationRequest>>()
        val unregisteredTokens = mutableListOf<String>()
        var unregisterShouldFail = false
        var notificationsPages = mutableMapOf<Int, List<NotificationItem>>()
        var fetchShouldFailOffline = false
        var prefsSaveShouldFail = false
        var storedPrefs = NotificationPreferences(userId = "11111111-1111-4111-8111-111111111111")

        override suspend fun registerPushToken(
            accessToken: String,
            request: PushTokenRegistrationRequest,
        ): ApiOutcome<String> {
            registeredRequests += accessToken to request
            return ApiOutcome.Success("99999999-9999-4999-8999-999999999999")
        }

        override suspend fun unregisterPushToken(
            accessToken: String,
            provider: PushProvider,
            token: String,
        ): ApiOutcome<Unit> {
            if (unregisterShouldFail) {
                return ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "Offline", true))
            }
            unregisteredTokens += token
            return ApiOutcome.Success(Unit)
        }

        override suspend fun fetchNotifications(
            accessToken: String,
            limit: Int,
            offset: Int,
            unreadOnly: Boolean,
        ): ApiOutcome<List<NotificationItem>> {
            if (fetchShouldFailOffline) {
                return ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "Offline", true))
            }
            val list = notificationsPages[offset].orEmpty()
            return ApiOutcome.Success(if (unreadOnly) list.filter { it.isUnread } else list)
        }

        override suspend fun markNotificationRead(
            accessToken: String,
            notificationId: String,
            readAtIso: String,
        ): ApiOutcome<Unit> = ApiOutcome.Success(Unit)

        override suspend fun markAllNotificationsRead(accessToken: String): ApiOutcome<Int> = ApiOutcome.Success(2)

        override suspend fun fetchNotificationPreferences(
            accessToken: String,
            userId: String,
        ): ApiOutcome<NotificationPreferences> = ApiOutcome.Success(storedPrefs.copy(userId = userId))

        override suspend fun upsertNotificationPreferences(
            accessToken: String,
            preferences: NotificationPreferences,
        ): ApiOutcome<NotificationPreferences> {
            if (prefsSaveShouldFail) {
                return ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "Save failed", true))
            }
            storedPrefs = preferences
            return ApiOutcome.Success(preferences)
        }
    }

    private class InMemoryPushMetadataStore(
        private var data: PersistedPushMetadata = PersistedPushMetadata("install-uuid-1234"),
    ) : PushMetadataStore {
        override suspend fun read(): PersistedPushMetadata = data

        override suspend fun update(
            transform: (PersistedPushMetadata) -> PersistedPushMetadata,
        ): PersistedPushMetadata {
            data = transform(data)
            return data
        }
    }

    @Test
    fun `push lifecycle enforces permission, dedupe, refresh, account transfer, and retryable sign-out cleanup`() =
        runTest {
            val remote = FakeNotificationRemote()
            var configured = true
            var permStatus = PushPermissionStatus.NOT_DETERMINED
            var currentToken: String? = fcmToken1
            val metaStore = InMemoryPushMetadataStore()
            val manager =
                PushTokenLifecycleManager(
                    remote = remote,
                    tokenProvider =
                        object : PushTokenProvider {
                            override fun isConfigured(): Boolean = configured

                            override suspend fun currentToken(): String? = currentToken
                        },
                    permissionInspector =
                        object : PushPermissionInspector {
                            override fun currentStatus(): PushPermissionStatus = permStatus
                        },
                    metadataStore = metaStore,
                    config = PushClientConfig(appVersionName = "0.4.0", pushEnvironment = PushEnvironment.SANDBOX),
                    clockEpochSec = { 1_000_000L },
                )

            // Prompt allowed initially; after denial never re-prompts
            assertThat(manager.refreshPermissionState()).isEqualTo(PushPermissionStatus.NOT_DETERMINED)
            assertThat(manager.state.value.shouldPromptPermission).isTrue()

            manager.onPermissionResult(granted = false, session = userA)
            assertThat(manager.refreshPermissionState()).isEqualTo(PushPermissionStatus.DENIED)
            assertThat(manager.state.value.shouldPromptPermission).isFalse()
            assertThat(remote.registeredRequests).isEmpty()

            // Grant permission: never registers expired session, registers valid session once (deduped)
            permStatus = PushPermissionStatus.GRANTED
            manager.syncTokenForSession(expiredUser)
            assertThat(remote.registeredRequests).isEmpty()

            manager.syncTokenForSession(userA)
            manager.syncTokenForSession(userA)
            assertThat(remote.registeredRequests).hasSize(1)
            assertThat(remote.registeredRequests.first().second.deviceIdHash).hasLength(64)

            // Token refresh re-registers new token; user switch transfers device to userB
            currentToken = fcmToken2
            manager.syncTokenForSession(userA, explicitToken = fcmToken2)
            assertThat(remote.registeredRequests).hasSize(2)
            manager.syncTokenForSession(userB)
            assertThat(remote.registeredRequests).hasSize(3)

            // Offline cleanup queues pendingCleanupToken; retry succeeds and clears it
            remote.unregisterShouldFail = true
            manager.cleanupBeforeSignOut(userB)
            assertThat(manager.state.value.hasPendingCleanup).isTrue()

            remote.unregisterShouldFail = false
            manager.cleanupBeforeSignOut(userB)
            assertThat(manager.state.value.hasPendingCleanup).isFalse()
            assertThat(remote.unregisteredTokens).containsExactly(fcmToken2)

            // Unconfigured FCM degrades gracefully to UNAVAILABLE
            configured = false
            assertThat(manager.refreshPermissionState()).isEqualTo(PushPermissionStatus.UNAVAILABLE)
        }

    @Test
    fun `inbox handles pagination, mark read, mark all read, stale offline, prefs rollback, and switch`() =
        runTest {
            val remote = FakeNotificationRemote()
            val n1 =
                NotificationItem(
                    id = "n1",
                    recipientId = userA.userId,
                    type = NotificationEventType.FORUM_REPLY,
                    title = "New reply",
                    body = "Someone replied.",
                    deepLinkPath = "/forum/11111111-1111-4111-8111-111111111111",
                    readAt = null,
                    createdAt = "2026-12-01T15:00:00Z",
                )
            val n2 = n1.copy(id = "n2", type = NotificationEventType.VENUE_REQUEST_APPROVED)
            val n3 = n1.copy(id = "n3", type = NotificationEventType.ACCOUNT_SECURITY)
            remote.notificationsPages[0] = listOf(n1, n2)
            remote.notificationsPages[2] = listOf(n3)

            val controller =
                NotificationsController(
                    remote = remote,
                    pageSize = 2,
                    nowIso = { "2026-12-01T16:00:00Z" },
                    clockEpochSec = { 1_000_000L },
                )

            controller.loadInitial(userA)
            assertThat(controller.state.value.items).hasSize(2)
            assertThat(controller.state.value.unreadCount).isEqualTo(2)
            assertThat(controller.state.value.hasMore).isTrue()

            controller.loadNextPage(userA)
            assertThat(controller.state.value.items).hasSize(3)
            assertThat(controller.state.value.hasMore).isFalse()

            controller.markItemRead(userA, "n1")
            assertThat(controller.state.value.unreadCount).isEqualTo(2)

            controller.markAllRead(userA)
            assertThat(controller.state.value.unreadCount).isEqualTo(0)

            // Offline refresh preserves loaded items with stale banner
            remote.fetchShouldFailOffline = true
            controller.loadInitial(userA)
            assertThat(controller.state.value.items).hasSize(3)
            assertThat(controller.state.value.staleBanner).isNotNull()

            // Preferences optimistic rollback on failure
            controller.loadPreferences(userA)
            assertThat(controller.state.value.preferences?.forumReplies).isTrue()
            remote.prefsSaveShouldFail = true
            controller.updatePreferences(userA) { it.copy(forumReplies = false) }
            assertThat(controller.state.value.preferences?.forumReplies).isTrue()
            assertThat(controller.state.value.preferencesError).isNotNull()

            // User switch wipes inbox and preferences
            controller.syncSession(userB)
            assertThat(controller.state.value.items).isEmpty()
            assertThat(controller.state.value.preferences).isNull()
        }
}
