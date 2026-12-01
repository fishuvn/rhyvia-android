package app.rhyvia.android.core.database

import androidx.room.withTransaction
import app.rhyvia.android.core.model.ForumPostItem
import app.rhyvia.android.core.model.ForumThreadSummary
import app.rhyvia.android.core.model.UserProfile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class CachedForumListSnapshot(
    val threads: List<ForumThreadSummary>,
    val fetchedAtEpochMs: Long?,
    val isStale: Boolean,
)

data class CachedForumThreadSnapshot(
    val thread: ForumThreadSummary,
    val posts: List<ForumPostItem>,
    val fetchedAtEpochMs: Long,
    val isStale: Boolean,
)

interface ForumCacheStore {
    suspend fun saveThreads(
        threads: List<ForumThreadSummary>,
        fetchedAtEpochMs: Long,
    )

    suspend fun readCachedThreads(
        categoryId: String? = null,
        searchQuery: String = "",
        nowEpochMs: Long = System.currentTimeMillis(),
    ): CachedForumListSnapshot

    suspend fun saveThreadDetail(
        thread: ForumThreadSummary,
        posts: List<ForumPostItem>,
        fetchedAtEpochMs: Long,
    )

    suspend fun readThreadDetail(
        threadId: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): CachedForumThreadSnapshot?

    suspend fun saveAccountProfile(
        profile: UserProfile,
        cachedAtEpochMs: Long = System.currentTimeMillis(),
    )

    suspend fun readAccountProfile(userId: String): UserProfile?

    suspend fun clearAccountScopedProfile()
}

class RoomForumCacheStore(
    private val database: RhyviaDatabase,
    private val json: Json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        },
) : ForumCacheStore {
    private val dao: CacheDao = database.cacheDao()

    override suspend fun saveThreads(
        threads: List<ForumThreadSummary>,
        fetchedAtEpochMs: Long,
    ) {
        if (threads.isEmpty()) return
        val entities =
            threads.map { thread ->
                CachedForumThreadEntity(
                    id = thread.id,
                    categoryId = thread.categoryId,
                    title = thread.title,
                    payloadJson = json.encodeToString(thread),
                    lastAccessedAtEpochMs = fetchedAtEpochMs,
                    fetchedAtEpochMs = fetchedAtEpochMs,
                )
            }
        database.withTransaction {
            dao.upsertForumThreads(entities)
            dao.pruneForumThreadsToCap(CacheBounds.MAX_CACHED_FORUM_THREADS)
        }
    }

    override suspend fun readCachedThreads(
        categoryId: String?,
        searchQuery: String,
        nowEpochMs: Long,
    ): CachedForumListSnapshot {
        val entities = dao.getRecentForumThreads(CacheBounds.MAX_CACHED_FORUM_THREADS)
        if (entities.isEmpty()) {
            return CachedForumListSnapshot(threads = emptyList(), fetchedAtEpochMs = null, isStale = true)
        }
        val query = searchQuery.trim().lowercase()
        val decoded =
            entities
                .mapNotNull { runCatching { json.decodeFromString<ForumThreadSummary>(it.payloadJson) }.getOrNull() }
                .filter { thread ->
                    val matchesCategory = categoryId == null || thread.categoryId == categoryId
                    val matchesQuery = query.isEmpty() || thread.title.lowercase().contains(query)
                    matchesCategory && matchesQuery
                }
        val oldestFetched = entities.minOfOrNull { it.fetchedAtEpochMs }
        val stale = oldestFetched == null || CacheBounds.isStale(oldestFetched, nowEpochMs, CacheBounds.FORUM_TTL_MS)
        return CachedForumListSnapshot(threads = decoded, fetchedAtEpochMs = oldestFetched, isStale = stale)
    }

    override suspend fun saveThreadDetail(
        thread: ForumThreadSummary,
        posts: List<ForumPostItem>,
        fetchedAtEpochMs: Long,
    ) {
        val threadEntity =
            CachedForumThreadEntity(
                id = thread.id,
                categoryId = thread.categoryId,
                title = thread.title,
                payloadJson = json.encodeToString(thread),
                lastAccessedAtEpochMs = fetchedAtEpochMs,
                fetchedAtEpochMs = fetchedAtEpochMs,
            )
        val postEntities =
            posts.map { post ->
                CachedForumPostEntity(
                    id = post.id,
                    threadId = post.threadId,
                    createdAt = post.createdAt,
                    payloadJson = json.encodeToString(post),
                )
            }
        database.withTransaction {
            dao.upsertForumThreads(listOf(threadEntity))
            if (postEntities.isNotEmpty()) {
                dao.upsertForumPosts(postEntities)
            }
            dao.pruneForumThreadsToCap(CacheBounds.MAX_CACHED_FORUM_THREADS)
        }
    }

    override suspend fun readThreadDetail(
        threadId: String,
        nowEpochMs: Long,
    ): CachedForumThreadSnapshot? {
        val entity = dao.getForumThreadById(threadId) ?: return null
        val thread =
            runCatching { json.decodeFromString<ForumThreadSummary>(entity.payloadJson) }.getOrNull()
                ?: return null
        val posts =
            dao.getForumPosts(threadId).mapNotNull { row ->
                runCatching { json.decodeFromString<ForumPostItem>(row.payloadJson) }.getOrNull()
            }
        val stale = CacheBounds.isStale(entity.fetchedAtEpochMs, nowEpochMs, CacheBounds.FORUM_TTL_MS)
        return CachedForumThreadSnapshot(
            thread = thread,
            posts = posts,
            fetchedAtEpochMs = entity.fetchedAtEpochMs,
            isStale = stale,
        )
    }

    override suspend fun saveAccountProfile(
        profile: UserProfile,
        cachedAtEpochMs: Long,
    ) {
        dao.upsertAccountProfile(
            CachedAccountProfileEntity(
                userId = profile.id,
                username = profile.username,
                displayName = profile.displayName,
                bio = profile.bio,
                homeCountry = profile.homeCountry,
                role = profile.role,
                isBanned = profile.isBanned,
                cachedAtEpochMs = cachedAtEpochMs,
            ),
        )
    }

    override suspend fun readAccountProfile(userId: String): UserProfile? {
        val row = dao.getAccountProfile(userId) ?: return null
        return UserProfile(
            id = row.userId,
            username = row.username,
            displayName = row.displayName,
            bio = row.bio,
            homeCountry = row.homeCountry,
            role = row.role,
            isBanned = row.isBanned,
        )
    }

    override suspend fun clearAccountScopedProfile() {
        dao.clearAccountScopedProfile()
    }
}
