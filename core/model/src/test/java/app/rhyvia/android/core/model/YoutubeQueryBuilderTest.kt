package app.rhyvia.android.core.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Test

@Serializable
private data class GoldenYoutubeVectors(
    val search: List<SearchVector>,
    val sanitize: List<SanitizeVector>,
    val level: List<LevelVector>,
)

@Serializable
private data class SearchVector(
    val name: String,
    val gameName: String,
    val title: String,
    val difficulty: String? = null,
    val chartType: String? = null,
    val expectedUrl: String,
)

@Serializable
private data class SanitizeVector(
    val raw: String,
    val expected: String? = null,
)

@Serializable
private data class LevelVector(
    val raw: String,
    val expected: Double? = null,
)

class YoutubeQueryBuilderTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun loadGoldenVectors(): GoldenYoutubeVectors {
        val text =
            requireNotNull(
                javaClass.classLoader?.getResource("youtube-golden-vectors.v1.json")?.readText(),
            )
        return json.decodeFromString(GoldenYoutubeVectors.serializer(), text)
    }

    @Test
    fun `matches backend lib youtube ts golden search URL vectors byte-for-byte`() {
        val vectors = loadGoldenVectors()
        assertThat(vectors.search).isNotEmpty()
        for (vector in vectors.search) {
            val actual =
                YoutubeQueryBuilder.buildGameplaySearchUrl(
                    gameName = vector.gameName,
                    title = vector.title,
                    difficulty = vector.difficulty,
                    chartType = vector.chartType,
                )
            assertThat(actual).isEqualTo(vector.expectedUrl)
        }
    }

    @Test
    fun `matches backend curated YouTube URL sanitization golden vectors`() {
        val vectors = loadGoldenVectors()
        assertThat(vectors.sanitize).isNotEmpty()
        for (vector in vectors.sanitize) {
            val actual = YoutubeQueryBuilder.sanitizeCuratedYoutubeUrl(vector.raw)
            assertThat(actual).isEqualTo(vector.expected)
        }
        assertThat(YoutubeQueryBuilder.sanitizeCuratedYoutubeUrl(null)).isNull()
    }

    @Test
    fun `matches backend chart level parser golden vectors`() {
        val vectors = loadGoldenVectors()
        assertThat(vectors.level).isNotEmpty()
        for (vector in vectors.level) {
            val actual = YoutubeQueryBuilder.parseLevelValue(vector.raw)
            assertThat(actual).isEqualTo(vector.expected)
        }
        assertThat(YoutubeQueryBuilder.parseLevelValue(null)).isNull()
    }
}
