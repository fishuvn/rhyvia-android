package app.rhyvia.android.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.rhyvia.android.core.model.ForumAuthorSummary
import app.rhyvia.android.core.model.ForumPostItem
import app.rhyvia.android.core.model.ForumThreadSummary
import app.rhyvia.android.core.model.UserProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomForumCacheStoreTest {
    private lateinit var database: RhyviaDatabase
    private lateinit var store: RoomForumCacheStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database =
            Room
                .inMemoryDatabaseBuilder(context, RhyviaDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        store = RoomForumCacheStore(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `caches forum threads with LRU cap, cascade posts, and clears account profile on wipe`() =
        runTest {
            val threads =
                (1..55).map { idx ->
                    ForumThreadSummary(
                        id = "11111111-1111-4111-8111-${idx.toString().padStart(12, '0')}",
                        categoryId = "00000000-0000-4000-8000-000000000001",
                        title = "Thread #$idx",
                        body = "Body content $idx",
                        lastActivityAt = "2026-12-01T15:00:00Z",
                        createdAt = "2026-12-01T14:00:00Z",
                        author = ForumAuthorSummary("u1", "player1", "Player 1"),
                    )
                }
            store.saveThreads(threads, fetchedAtEpochMs = 1_000_000L)
            assertThat(database.cacheDao().countForumThreads()).isEqualTo(CacheBounds.MAX_CACHED_FORUM_THREADS)

            val target = threads.first()
            val post =
                ForumPostItem(
                    id = "22222222-2222-4222-8222-222222222222",
                    threadId = target.id,
                    body = "Cached reply",
                    createdAt = "2026-12-01T15:05:00Z",
                )
            store.saveThreadDetail(target, listOf(post), fetchedAtEpochMs = 2_000_000L)
            val detail = store.readThreadDetail(target.id, nowEpochMs = 2_001_000L)
            assertThat(detail?.thread?.title).isEqualTo("Thread #1")
            assertThat(detail?.posts).hasSize(1)
            assertThat(detail?.isStale).isFalse()

            val profile = UserProfile(id = "u1", username = "player1", bio = "Hi", homeCountry = "JP")
            store.saveAccountProfile(profile, cachedAtEpochMs = 2_000_000L)
            assertThat(store.readAccountProfile("u1")?.homeCountry).isEqualTo("JP")
            store.clearAccountScopedProfile()
            assertThat(store.readAccountProfile("u1")).isNull()
        }
}
