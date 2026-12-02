package app.rhyvia.android.media

import app.rhyvia.android.core.model.MediaImageVariant
import app.rhyvia.android.core.model.MediaPolicyConstants
import app.rhyvia.android.core.model.MediaVisibility

data class MediaCacheKey(
    val cacheKey: String,
    val variant: MediaImageVariant,
)

class CachedMediaEntry(
    val bytes: ByteArray,
    val contentType: String,
    val cachedAtEpochMs: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CachedMediaEntry) return false
        return bytes.contentEquals(other.bytes) &&
            contentType == other.contentType &&
            cachedAtEpochMs == other.cachedAtEpochMs
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + contentType.hashCode()
        result = 31 * result + cachedAtEpochMs.hashCode()
        return result
    }
}

/**
 * Bounded, thread-safe in-memory LRU cache keyed by `(cacheKey, variant)`.
 *
 * Security & privacy invariants:
 * - Strictly refuses caching private media (`MediaVisibility.PRIVATE`) or signed URLs
 *   containing `X-Amz-Signature`, `X-Amz-Credential`, `X-Amz-Algorithm`, or `token=`.
 * - Bounded by both maximum byte capacity and maximum entry count.
 * - Cleared on sign-out and account switching via `clearAll()`.
 */
class MediaImageCache(
    private val maxBytes: Int = DEFAULT_MAX_BYTES,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val entries = LinkedHashMap<MediaCacheKey, CachedMediaEntry>(16, 0.75f, true)
    private var currentBytes: Int = 0

    fun isCacheable(
        visibility: MediaVisibility,
        sourceUrl: String,
    ): Boolean = visibility == MediaVisibility.PUBLIC && !MediaPolicyConstants.isSignedOrPrivateUrl(sourceUrl)

    @Suppress("LongParameterList")
    fun put(
        cacheKey: String,
        variant: MediaImageVariant,
        visibility: MediaVisibility,
        sourceUrl: String,
        bytes: ByteArray,
        contentType: String = "image/jpeg",
    ): Boolean {
        val normalizedKey = cacheKey.trim()
        if (normalizedKey.isEmpty() || !isCacheable(visibility, sourceUrl)) {
            return false
        }
        if (bytes.isEmpty() || bytes.size > maxBytes) {
            return false
        }
        val key = MediaCacheKey(cacheKey = normalizedKey, variant = variant)
        val entry =
            CachedMediaEntry(
                bytes = bytes.copyOf(),
                contentType = contentType,
                cachedAtEpochMs = clockEpochMs(),
            )
        synchronized(lock) {
            val previous = entries.put(key, entry)
            if (previous != null) {
                currentBytes -= previous.bytes.size
            }
            currentBytes += entry.bytes.size
            evictToBoundsLocked()
        }
        return true
    }

    fun get(
        cacheKey: String,
        variant: MediaImageVariant,
    ): CachedMediaEntry? {
        val normalizedKey = cacheKey.trim()
        if (normalizedKey.isEmpty()) return null
        return synchronized(lock) {
            val found = entries[MediaCacheKey(normalizedKey, variant)] ?: return@synchronized null
            CachedMediaEntry(
                bytes = found.bytes.copyOf(),
                contentType = found.contentType,
                cachedAtEpochMs = found.cachedAtEpochMs,
            )
        }
    }

    fun invalidate(cacheKey: String) {
        val normalizedKey = cacheKey.trim()
        if (normalizedKey.isEmpty()) return
        synchronized(lock) {
            val iterator = entries.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.key.cacheKey == normalizedKey) {
                    currentBytes -= entry.value.bytes.size
                    iterator.remove()
                }
            }
            if (currentBytes < 0) currentBytes = 0
        }
    }

    fun invalidate(
        cacheKey: String,
        variant: MediaImageVariant,
    ) {
        val normalizedKey = cacheKey.trim()
        if (normalizedKey.isEmpty()) return
        synchronized(lock) {
            val removed = entries.remove(MediaCacheKey(normalizedKey, variant))
            if (removed != null) {
                currentBytes = (currentBytes - removed.bytes.size).coerceAtLeast(0)
            }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            entries.clear()
            currentBytes = 0
        }
    }

    fun entryCount(): Int = synchronized(lock) { entries.size }

    fun currentByteSize(): Int = synchronized(lock) { currentBytes }

    private fun evictToBoundsLocked() {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext() && (currentBytes > maxBytes || entries.size > maxEntries)) {
            val eldest = iterator.next()
            currentBytes = (currentBytes - eldest.value.bytes.size).coerceAtLeast(0)
            iterator.remove()
        }
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 16 * 1024 * 1024
        const val DEFAULT_MAX_ENTRIES = 128
    }
}
