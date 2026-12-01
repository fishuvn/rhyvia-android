package app.rhyvia.android.core.database

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CacheEvictionPolicyTest {
    @Test
    fun `respects documented LRU caps and TTL staleness checks`() {
        assertThat(CacheBounds.MAX_CACHED_SONGS).isEqualTo(500)
        assertThat(CacheBounds.MAX_CACHED_VENUES).isEqualTo(50)

        val now = 1_700_000_000_000L
        assertThat(CacheBounds.isStale(now - 1_000L, now, CacheBounds.GAMES_TTL_MS)).isFalse()
        assertThat(
            CacheBounds.isStale(now - CacheBounds.GAMES_TTL_MS - 1L, now, CacheBounds.GAMES_TTL_MS),
        ).isTrue()
    }
}
