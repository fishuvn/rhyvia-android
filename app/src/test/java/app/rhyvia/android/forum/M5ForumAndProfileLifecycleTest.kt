package app.rhyvia.android.forum

import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.database.CachedForumListSnapshot
import app.rhyvia.android.core.database.CachedForumThreadSnapshot
import app.rhyvia.android.core.database.ForumCacheStore
import app.rhyvia.android.core.model.AccountDeletionResult
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.CanonicalForumCategories
import app.rhyvia.android.core.model.ForumCategory
import app.rhyvia.android.core.model.ForumPostItem
import app.rhyvia.android.core.model.ForumReplyDraft
import app.rhyvia.android.core.model.ForumThreadDraft
import app.rhyvia.android.core.model.ForumThreadSummary
import app.rhyvia.android.core.model.ProfileEditDraft
import app.rhyvia.android.core.model.UserProfile
import app.rhyvia.android.core.network.AccountLifecycleRemoteDataSource
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.ForumRemoteDataSource
import app.rhyvia.android.core.network.ForumThreadQuery
import app.rhyvia.android.core.network.ProfileRemoteDataSource
import app.rhyvia.android.profile.AccountActionState
import app.rhyvia.android.profile.ProfileAndAccountController
import app.rhyvia.android.profile.ProfileSaveState
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

private class FakeForumRemote : ForumRemoteDataSource {
    var threadsByOffset: Map<Int, List<ForumThreadSummary>> = emptyMap()
    var detailById: Map<String, ForumThreadSummary> = emptyMap()
    var postsByThread: Map<String, List<ForumPostItem>> = emptyMap()
    var fetchShouldFail = false
    var nextThreadOutcome: ApiOutcome<ForumThreadSummary>? = null
    var nextReplyOutcome: ApiOutcome<ForumPostItem>? = null
    val capturedThreadKeys = mutableListOf<String>()
    val capturedReplyKeys = mutableListOf<String>()

    override suspend fun fetchCategories(): ApiOutcome<List<ForumCategory>> =
        ApiOutcome.Success(CanonicalForumCategories.defaultCategories)

    override suspend fun fetchThreads(
        query: ForumThreadQuery,
        accessToken: String?,
    ): ApiOutcome<List<ForumThreadSummary>> =
        if (fetchShouldFail) {
            ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "Offline", true))
        } else {
            ApiOutcome.Success(threadsByOffset[query.offset].orEmpty())
        }

    override suspend fun fetchThreadById(
        threadId: String,
        accessToken: String?,
    ): ApiOutcome<ForumThreadSummary> =
        detailById[threadId]?.let { ApiOutcome.Success(it) }
            ?: ApiOutcome.Failure(AppError(CanonicalErrorCode.NOT_FOUND, "Not found", false))

    override suspend fun fetchThreadPosts(
        threadId: String,
        limit: Int,
        offset: Int,
        accessToken: String?,
    ): ApiOutcome<List<ForumPostItem>> = ApiOutcome.Success(postsByThread[threadId].orEmpty().drop(offset).take(limit))

    override suspend fun createThread(
        accessToken: String,
        authorId: String,
        draft: ForumThreadDraft,
    ): ApiOutcome<ForumThreadSummary> {
        capturedThreadKeys += draft.clientRequestId
        return nextThreadOutcome
            ?: ApiOutcome.Success(
                ForumThreadSummary(
                    id = "99999999-9999-4999-8999-999999999999",
                    categoryId = draft.categoryId,
                    title = draft.title,
                    body = draft.body,
                    lastActivityAt = "2026-12-01T16:00:00Z",
                    createdAt = "2026-12-01T16:00:00Z",
                ),
            )
    }

    override suspend fun createReply(
        accessToken: String,
        authorId: String,
        draft: ForumReplyDraft,
    ): ApiOutcome<ForumPostItem> {
        capturedReplyKeys += draft.clientRequestId
        return nextReplyOutcome
            ?: ApiOutcome.Success(
                ForumPostItem(
                    id = "88888888-8888-4888-8888-888888888888",
                    threadId = draft.threadId,
                    body = draft.body,
                    createdAt = "2026-12-01T16:01:00Z",
                ),
            )
    }
}

private class InMemoryForumCache : ForumCacheStore {
    var cachedThreads: List<ForumThreadSummary> = emptyList()
    var cachedDetails: MutableMap<String, Pair<ForumThreadSummary, List<ForumPostItem>>> = mutableMapOf()
    var cachedProfile: UserProfile? = null
    var profileClearedCount = 0

    override suspend fun saveThreads(
        threads: List<ForumThreadSummary>,
        fetchedAtEpochMs: Long,
    ) {
        cachedThreads = threads
    }

    override suspend fun readCachedThreads(
        categoryId: String?,
        searchQuery: String,
        nowEpochMs: Long,
    ): CachedForumListSnapshot = CachedForumListSnapshot(cachedThreads, 1_000L, isStale = true)

    override suspend fun saveThreadDetail(
        thread: ForumThreadSummary,
        posts: List<ForumPostItem>,
        fetchedAtEpochMs: Long,
    ) {
        cachedDetails[thread.id] = thread to posts
    }

    override suspend fun readThreadDetail(
        threadId: String,
        nowEpochMs: Long,
    ): CachedForumThreadSnapshot? =
        cachedDetails[threadId]?.let { CachedForumThreadSnapshot(it.first, it.second, 1_000L, true) }

    override suspend fun saveAccountProfile(
        profile: UserProfile,
        cachedAtEpochMs: Long,
    ) {
        cachedProfile = profile
    }

    override suspend fun readAccountProfile(userId: String): UserProfile? =
        cachedProfile?.takeIf { it.id == userId }

    override suspend fun clearAccountScopedProfile() {
        cachedProfile = null
        profileClearedCount++
    }
}

private class FakeProfileAndAccountRemote :
    ProfileRemoteDataSource,
    AccountLifecycleRemoteDataSource {
    var profile = UserProfile("11111111-1111-4111-8111-111111111111", "fishu", "Fishu", bio = "Hi", homeCountry = "VN")
    var nextUpdateOutcome: ApiOutcome<UserProfile>? = null
    var nextDeleteOutcome: ApiOutcome<AccountDeletionResult> = ApiOutcome.Success(AccountDeletionResult(deleted = true))
    var deleteCalls = 0

    override suspend fun fetchMyProfile(
        accessToken: String,
        userId: String,
    ): ApiOutcome<UserProfile> = ApiOutcome.Success(profile)

    override suspend fun updateMyProfile(
        accessToken: String,
        userId: String,
        draft: ProfileEditDraft,
    ): ApiOutcome<UserProfile> {
        val outcome = nextUpdateOutcome
        if (outcome != null) return outcome
        val norm = draft.normalized()
        profile = profile.copy(username = norm.username, displayName = norm.displayName, bio = norm.bio)
        return ApiOutcome.Success(profile)
    }

    override suspend fun deleteAccount(
        accessToken: String,
        confirmation: String,
    ): ApiOutcome<AccountDeletionResult> {
        deleteCalls++
        return nextDeleteOutcome
    }
}

class M5ForumAndProfileLifecycleTest {
    private val userA =
        StoredAuthSession("11111111-1111-4111-8111-111111111111", "jwt-a", "ref-a", 2_000_000L, "a@rhyvia.app")
    private val userB =
        StoredAuthSession("22222222-2222-4222-8222-222222222222", "jwt-b", "ref-b", 2_000_000L, "b@rhyvia.app")
    private val threadId = "33333333-3333-4333-8333-333333333333"
    private val postId = "44444444-4444-4444-8444-444444444444"
    private val catId = "00000000-0000-4000-8000-000000000001"

    @Test
    fun `forum pagination, offline fallback, deep-link post highlight, locked thread, and idempotent retry work`() =
        runTest {
            val remote = FakeForumRemote()
            val cache = InMemoryForumCache()
            val t1 =
                ForumThreadSummary(
                    id = threadId,
                    categoryId = catId,
                    title = "Cab report",
                    body = "Body text",
                    lastActivityAt = "2026-12-01T15:00:00Z",
                    createdAt = "2026-12-01T14:00:00Z",
                )
            val locked = t1.copy(id = "55555555-5555-4555-8555-555555555555", isLocked = true)
            remote.threadsByOffset = mapOf(0 to listOf(t1, locked))
            remote.detailById = mapOf(t1.id to t1, locked.id to locked)
            val replyItem = ForumPostItem(postId, t1.id, body = "Reply 1", createdAt = "2026-12-01T15:01:00Z")
            remote.postsByThread = mapOf(t1.id to listOf(replyItem))

            val controller = ForumController(remote, cache, pageSize = 2, clockEpochMs = { 1_000_000_000L })
            controller.loadThreads(userA)
            assertThat(controller.state.value.threads).hasSize(2)

            remote.fetchShouldFail = true
            controller.loadThreads(userA)
            assertThat(controller.state.value.staleBanner).isNotNull()
            assertThat(controller.state.value.threads).hasSize(2)

            controller.openThread(t1.id, targetPostId = postId, session = userA)
            assertThat(controller.state.value.activeDetail?.highlightedPostId).isEqualTo(postId)
            controller.openThread(t1.id, targetPostId = "66666666-6666-4666-8666-666666666666", session = userA)
            assertThat(controller.state.value.activeDetail?.targetPostUnavailableBanner).isNotNull()

            controller.openThread(locked.id, session = userA)
            controller.updateReplyDraft { it.copy(body = "Blocked reply") }
            val lockedRes = controller.submitReply(userA) as ApiOutcome.Failure
            assertThat(lockedRes.error.code).isEqualTo(CanonicalErrorCode.FORBIDDEN)

            controller.startThreadDraft(catId)
            controller.updateThreadDraft { it.copy(title = "New thread", body = "Thread content here") }
            val key = controller.state.value.threadDraft!!.clientRequestId
            remote.nextThreadOutcome = ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "Timeout", true))
            controller.submitThread(userA)
            remote.nextThreadOutcome = ApiOutcome.Failure(AppError(CanonicalErrorCode.CONFLICT, "Duplicate", false))
            controller.submitThread(userA)
            assertThat(remote.capturedThreadKeys).containsExactly(key, key)
            val dup = controller.state.value.threadWriteState as ForumWriteState.Succeeded
            assertThat(dup.idempotentDuplicate).isTrue()

            controller.syncSession(userB)
            assertThat(controller.state.value.threadDraft).isNull()
        }

    @Test
    fun `profile update, sign-out cleanup, and confirmed account deletion behave safely`() =
        runTest {
            val remote = FakeProfileAndAccountRemote()
            val cache = InMemoryForumCache()
            var signOutCalls = 0
            val controller =
                ProfileAndAccountController(
                    profileRemote = remote,
                    accountRemote = remote,
                    cache = cache,
                    onPerformLocalSignOut = { signOutCalls++ },
                    clockEpochSec = { 1_000_000L },
                )

            controller.loadProfile(userA)
            assertThat(controller.state.value.profile?.username).isEqualTo("fishu")

            controller.updateDraft { it.copy(displayName = "Fishu Updated") }
            controller.saveProfile(userA)
            assertThat(controller.state.value.saveState).isEqualTo(ProfileSaveState.Saved)

            // Failed deletion (SOLE_ADMIN_BLOCKED) does NOT clear local session
            remote.nextDeleteOutcome = ApiOutcome.Failure(AppError(CanonicalErrorCode.CONFLICT, "Sole admin", false))
            controller.deleteAccount(userA, "DELETE")
            assertThat(signOutCalls).isEqualTo(0)
            assertThat(controller.state.value.accountActionState).isInstanceOf(AccountActionState.Failed::class.java)

            // Wrong confirmation string blocked client-side before network
            val callsBefore = remote.deleteCalls
            controller.deleteAccount(userA, "nope")
            assertThat(remote.deleteCalls).isEqualTo(callsBefore)

            // Confirmed deletion clears local session + profile cache
            remote.nextDeleteOutcome = ApiOutcome.Success(AccountDeletionResult(deleted = true))
            controller.deleteAccount(userA, "DELETE")
            assertThat(signOutCalls).isEqualTo(1)
            assertThat(cache.profileClearedCount).isAtLeast(1)
            assertThat(controller.state.value.accountActionState).isInstanceOf(AccountActionState.Deleted::class.java)

            // Sign-out clears local state without invoking deleteAccount
            val deleteCountBeforeSignOut = remote.deleteCalls
            controller.signOut(userB)
            assertThat(remote.deleteCalls).isEqualTo(deleteCountBeforeSignOut)
            assertThat(signOutCalls).isEqualTo(2)
            assertThat(controller.state.value.accountActionState).isEqualTo(AccountActionState.SignedOut)
        }
}
