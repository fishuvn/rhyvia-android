package app.rhyvia.android.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CatalogModelsTest {
    @Test
    fun `normalizes query bounds, swaps inverted levels, and rejects invalid slugs`() {
        val raw =
            SongSearchQuery(
                gameSlug = "  MAIMAI-DX  ",
                query = "  Altale  ",
                genre = "  GAME & VARIETY  ",
                difficulty = "  master  ",
                minLevel = 14.84,
                maxLevel = 12.16,
                version = "  PRiSM  ",
                sort = SongSortOption.LEVEL_DESC,
                page = -5,
                limit = 500,
                includeFacets = true,
            )
        val normalized = raw.normalized()

        assertThat(normalized.gameSlug).isEqualTo("maimai-dx")
        assertThat(normalized.query).isEqualTo("Altale")
        assertThat(normalized.genre).isEqualTo("GAME & VARIETY")
        assertThat(normalized.difficulty).isEqualTo("MASTER")
        assertThat(normalized.minLevel).isEqualTo(12.2)
        assertThat(normalized.maxLevel).isEqualTo(14.8)
        assertThat(normalized.version).isEqualTo("PRiSM")
        assertThat(normalized.page).isEqualTo(1)
        assertThat(normalized.limit).isEqualTo(SongSearchQuery.MAX_LIMIT)
        assertThat(normalized.includeFacets).isTrue()

        val invalidSlug = SongSearchQuery(gameSlug = "../etc/passwd").normalized()
        assertThat(invalidSlug.gameSlug).isNull()
    }

    @Test
    fun `falls back gracefully on unknown sort wire values`() {
        assertThat(SongSortOption.fromWireValue("level_asc")).isEqualTo(SongSortOption.LEVEL_ASC)
        assertThat(SongSortOption.fromWireValue("future_sort_v2")).isEqualTo(SongSortOption.RELEASE_DATE_DESC)
        assertThat(SongSortOption.fromWireValue(null)).isEqualTo(SongSortOption.RELEASE_DATE_DESC)
    }

    @Test
    fun `exposes canonical 14 games and per-game difficulty presets`() {
        assertThat(CanonicalGamesCatalog.defaultGames).hasSize(14)
        assertThat(CanonicalGamesCatalog.presetFor("maimai-dx").difficulties).contains("RE:MASTER")
        assertThat(CanonicalGamesCatalog.presetFor("sound-voltex").levelScale).isEqualTo("1–20")
        assertThat(CanonicalGamesCatalog.presetFor("unknown-game").chartTypes).containsExactly("STD")
    }
}
