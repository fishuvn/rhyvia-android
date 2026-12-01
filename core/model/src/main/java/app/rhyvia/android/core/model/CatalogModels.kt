package app.rhyvia.android.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Game(
    val id: String,
    val slug: String,
    val name: String,
    @SerialName("short_name") val shortName: String,
    val publisher: String,
    @SerialName("accent_color") val accentColor: String? = null,
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("sort_order") val sortOrder: Int = 0,
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
data class SongChart(
    val id: String,
    @SerialName("chart_type") val chartType: String = "STD",
    val difficulty: String,
    @SerialName("level_display") val levelDisplay: String,
    @SerialName("level_value") val levelValue: Double? = null,
    @SerialName("note_designer") val noteDesigner: String? = null,
    @SerialName("total_notes") val totalNotes: Int? = null,
    @SerialName("youtube_url") val youtubeUrl: String? = null,
)

@Serializable
data class Song(
    val id: String,
    @SerialName("game_id") val gameId: String,
    @SerialName("game_slug") val gameSlug: String,
    @SerialName("game_name") val gameName: String,
    @SerialName("external_id") val externalId: String? = null,
    val title: String,
    val artist: String,
    val genre: String = "",
    @SerialName("bpm_text") val bpmText: String? = null,
    @SerialName("version_added") val versionAdded: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("jacket_url") val jacketUrl: String? = null,
    @SerialName("youtube_url") val youtubeUrl: String? = null,
    @SerialName("is_locked") val isLocked: Boolean = false,
    val charts: List<SongChart> = emptyList(),
    @SerialName("max_level") val maxLevel: Double? = null,
    @SerialName("min_level") val minLevel: Double? = null,
    @SerialName("total_count") val totalCount: Int = 0,
)

@Serializable
data class SongFacets(
    val genres: List<String> = emptyList(),
    val versions: List<String> = emptyList(),
)

@Serializable
data class SongSearchResponse(
    val songs: List<Song> = emptyList(),
    val totalCount: Int = 0,
    val page: Int = 1,
    val limit: Int = SongSearchQuery.DEFAULT_LIMIT,
    val totalPages: Int = 0,
    val configured: Boolean = true,
    val facets: SongFacets? = null,
    val error: String? = null,
)

@Serializable
data class ApiErrorEnvelope(
    val error: String? = null,
    val message: String? = null,
    val retryable: Boolean? = null,
)

enum class SongSortOption(
    val wireValue: String,
    val displayLabel: String,
) {
    RELEASE_DATE_DESC("release_date_desc", "Newest"),
    LEVEL_DESC("level_desc", "Level High–Low"),
    LEVEL_ASC("level_asc", "Level Low–High"),
    TITLE_ASC("title_asc", "Title A–Z"),
    ;

    companion object {
        fun fromWireValue(raw: String?): SongSortOption {
            val normalized = raw?.trim()?.lowercase()
            return entries.firstOrNull { it.wireValue == normalized } ?: RELEASE_DATE_DESC
        }
    }
}

data class SongSearchQuery(
    val gameSlug: String? = null,
    val query: String? = null,
    val genre: String? = null,
    val difficulty: String? = null,
    val minLevel: Double? = null,
    val maxLevel: Double? = null,
    val version: String? = null,
    val sort: SongSortOption = SongSortOption.RELEASE_DATE_DESC,
    val page: Int = 1,
    val limit: Int = DEFAULT_LIMIT,
    val includeFacets: Boolean = false,
) {
    /**
     * Produces a backend-safe, bounded query matching maimap/lib/data/songs.ts rules:
     * - Trims text inputs and enforces length limits
     * - Lowercases valid game slugs and uppercases difficulties
     * - Clamps levels to 0.0..50.0 (rounded to 1 decimal) and swaps inverted ranges
     * - Clamps page (1..10000) and limit (1..100)
     */
    fun normalized(): SongSearchQuery {
        val cleanSlug =
            gameSlug
                ?.trim()
                ?.lowercase()
                ?.takeIf { it.isNotEmpty() && it.length <= MAX_SLUG_LENGTH && SLUG_REGEX.matches(it) }
        val cleanQuery = query?.trim()?.take(MAX_QUERY_LENGTH)?.takeIf { it.isNotEmpty() }
        val cleanGenre = genre?.trim()?.take(MAX_FACET_LENGTH)?.takeIf { it.isNotEmpty() }
        val cleanDifficulty =
            difficulty
                ?.trim()
                ?.uppercase()
                ?.take(MAX_DIFFICULTY_LENGTH)
                ?.takeIf { it.isNotEmpty() }
        val cleanVersion = version?.trim()?.take(MAX_FACET_LENGTH)?.takeIf { it.isNotEmpty() }

        var cleanMin = minLevel?.takeIf { it.isFinite() }?.coerceIn(0.0, MAX_LEVEL)?.let { roundOneDecimal(it) }
        var cleanMax = maxLevel?.takeIf { it.isFinite() }?.coerceIn(0.0, MAX_LEVEL)?.let { roundOneDecimal(it) }
        if (cleanMin != null && cleanMax != null && cleanMin > cleanMax) {
            val tmp = cleanMin
            cleanMin = cleanMax
            cleanMax = tmp
        }

        return copy(
            gameSlug = cleanSlug,
            query = cleanQuery,
            genre = cleanGenre,
            difficulty = cleanDifficulty,
            minLevel = cleanMin,
            maxLevel = cleanMax,
            version = cleanVersion,
            page = page.coerceIn(1, MAX_PAGE),
            limit = limit.coerceIn(1, MAX_LIMIT),
        )
    }

    companion object {
        const val DEFAULT_LIMIT = 24
        const val MAX_LIMIT = 100
        const val MAX_PAGE = 10_000
        const val MAX_LEVEL = 50.0
        const val MAX_QUERY_LENGTH = 120
        const val MAX_FACET_LENGTH = 100
        const val MAX_DIFFICULTY_LENGTH = 32
        const val MAX_SLUG_LENGTH = 64
        private val SLUG_REGEX = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")

        private fun roundOneDecimal(value: Double): Double = kotlin.math.round(value * 10.0) / 10.0
    }
}

data class GamePresetMetadata(
    val slug: String,
    val levelScale: String,
    val chartTypes: List<String>,
    val difficulties: List<String>,
)

/**
 * Fallback canonical display catalog matching maimap/lib/data/games-catalog.ts & game-presets.ts.
 * Used strictly for unconfigured/offline display scaffolding; never fabricates songs or charts.
 */
object CanonicalGamesCatalog {
    val defaultGames: List<Game> =
        listOf(
            Game("canonical-maimai-dx", "maimai-dx", "maimai DX", "maimai DX", "SEGA", "#38BDF8", true, 1),
            Game("canonical-chunithm", "chunithm", "CHUNITHM", "CHUNITHM", "SEGA", "#FACC15", true, 2),
            Game("canonical-ongeki", "ongeki", "O.N.G.E.K.I.", "O.N.G.E.K.I.", "SEGA", "#F472B6", true, 3),
            Game("canonical-sound-voltex", "sound-voltex", "SOUND VOLTEX", "SDVX", "KONAMI", "#EC4899", true, 4),
            Game("canonical-ddr", "ddr", "DanceDanceRevolution", "DDR", "KONAMI", "#22C55E", true, 5),
            Game("canonical-beatmania-iidx", "beatmania-iidx", "beatmania IIDX", "IIDX", "KONAMI", "#6366F1", true, 6),
            Game(
                "canonical-taiko-no-tatsujin",
                "taiko-no-tatsujin",
                "Taiko no Tatsujin",
                "Taiko",
                "Bandai Namco",
                "#EF4444",
                true,
                7,
            ),
            Game("canonical-pump-it-up", "pump-it-up", "Pump It Up", "PIU", "Andamiro", "#F97316", true, 8),
            Game("canonical-wacca", "wacca", "WACCA", "WACCA", "Marvelous", "#A855F7", true, 9),
            Game("canonical-jubeat", "jubeat", "jubeat", "jubeat", "KONAMI", "#14B8A6", true, 10),
            Game("canonical-popn-music", "popn-music", "pop'n music", "pop'n", "KONAMI", "#F59E0B", true, 11),
            Game("canonical-gitadora", "gitadora", "GITADORA", "GITADORA", "KONAMI", "#8B5CF6", true, 12),
            Game(
                "canonical-groove-coaster",
                "groove-coaster",
                "GROOVE COASTER",
                "Groove Coaster",
                "TAITO",
                "#06B6D4",
                true,
                13,
            ),
            Game(
                "canonical-dancerush-stardom",
                "dancerush-stardom",
                "DANCERUSH STARDOM",
                "DANCERUSH",
                "KONAMI",
                "#EC4899",
                true,
                14,
            ),
        )

    private val defaultPreset =
        GamePresetMetadata(
            slug = "default",
            levelScale = "1–15",
            chartTypes = listOf("STD"),
            difficulties = listOf("EASY", "NORMAL", "HARD", "EXPERT", "MASTER"),
        )

    private val presetsBySlug: Map<String, GamePresetMetadata> =
        listOf(
            GamePresetMetadata(
                "maimai-dx",
                "1–15 (with +)",
                listOf("DX", "STD"),
                listOf("BASIC", "ADVANCED", "EXPERT", "MASTER", "RE:MASTER"),
            ),
            GamePresetMetadata(
                "chunithm",
                "1–15+",
                listOf("STD", "WE"),
                listOf("BASIC", "ADVANCED", "EXPERT", "MASTER", "ULTIMA"),
            ),
            GamePresetMetadata(
                "ongeki",
                "1–15+",
                listOf("STD"),
                listOf("BASIC", "ADVANCED", "EXPERT", "MASTER", "LUNATIC"),
            ),
            GamePresetMetadata(
                "sound-voltex",
                "1–20",
                listOf("STD"),
                listOf("NOV", "ADV", "EXH", "MXM", "INF", "GRV", "HVN", "VVD", "XCD", "ULT"),
            ),
            GamePresetMetadata(
                "ddr",
                "1–20",
                listOf("SP", "DP"),
                listOf("BEGINNER", "BASIC", "DIFFICULT", "EXPERT", "CHALLENGE"),
            ),
            GamePresetMetadata(
                "beatmania-iidx",
                "☆1–☆12",
                listOf("SP", "DP"),
                listOf("BEGINNER", "NORMAL", "HYPER", "ANOTHER", "LEGGENDARIA"),
            ),
            GamePresetMetadata(
                "taiko-no-tatsujin",
                "★1–★10",
                listOf("STD", "URA"),
                listOf("KANTAN", "FUTSUU", "MUZUKASHII", "ONI", "URA"),
            ),
            GamePresetMetadata(
                "pump-it-up",
                "1–28",
                listOf("SINGLE", "DOUBLE", "CO-OP"),
                listOf("S16", "S20", "D18", "D22", "CO-OP"),
            ),
            GamePresetMetadata("wacca", "1–15 (with +)", listOf("STD"), listOf("NORMAL", "HARD", "EXPERT", "INFERNO")),
            GamePresetMetadata("jubeat", "1–10.9", listOf("STD", "HARD"), listOf("BASIC", "ADVANCED", "EXTREME")),
            GamePresetMetadata("popn-music", "1–50", listOf("STD"), listOf("EASY", "NORMAL", "HYPER", "EX")),
            GamePresetMetadata(
                "gitadora",
                "1.00–9.99",
                listOf("GUITAR", "BASS", "DRUM"),
                listOf("BASIC", "ADVANCED", "EXTREME", "MASTER"),
            ),
            GamePresetMetadata("groove-coaster", "1–15", listOf("STD"), listOf("SIMPLE", "NORMAL", "HARD", "EXTRA")),
            GamePresetMetadata("dancerush-stardom", "1–10", listOf("STD"), listOf("SIMPLE", "NORMAL")),
        ).associateBy { it.slug }

    fun presetFor(slug: String?): GamePresetMetadata =
        slug?.trim()?.lowercase()?.let { presetsBySlug[it] } ?: defaultPreset
}
