package app.rhyvia.android.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LegalNoticesCatalogTest {
    @Test
    fun `catalog includes RHYVIA Apache-2_0 NOTICE and verified runtime dependencies`() {
        val ids = OpenSourceNoticesCatalog.entries.map { it.id }
        assertThat(ids).containsAtLeast(
            "rhyvia-android",
            "maplibre-native-android",
            "maplibre-native-cpp-third-party",
            "supabase-kt",
            "androidx-jetpack",
            "dagger-hilt",
            "google-tink",
            "ktor-client",
            "okhttp",
            "firebase-messaging",
            "osm-openfreemap",
        )
        assertThat(OpenSourceNoticesCatalog.RHYVIA_NOTICE_TEXT).contains("Apache License")
        assertThat(OpenSourceNoticesCatalog.RHYVIA_NOTICE_TEXT).contains("Trademark & Brand Exclusion")
    }

    @Test
    fun `catalog excludes test-only EPL junit dependency from runtime notices`() {
        val coordinates = OpenSourceNoticesCatalog.entries.map { it.coordinate.lowercase() }
        assertThat(coordinates.none { it.contains("junit") }).isTrue()
    }

    @Test
    fun `search filters notices case-insensitively and returns full license texts`() {
        val maplibre = OpenSourceNoticesCatalog.search("maplibre")
        assertThat(maplibre.map { it.id })
            .containsExactly("maplibre-native-android", "maplibre-native-cpp-third-party")
        val sdkEntry = maplibre.first { it.id == "maplibre-native-android" }
        assertThat(sdkEntry.spdxLicense).isEqualTo("BSD-2-Clause")
        assertThat(OpenSourceNoticesCatalog.licenseFullText("BSD-2-Clause")).contains("BSD 2-Clause")
        assertThat(OpenSourceNoticesCatalog.licenseFullText("MapLibre-Third-Party"))
            .contains("libmaplibre.so")
        assertThat(OpenSourceNoticesCatalog.licenseFullText("MapLibre-Third-Party"))
            .contains("earcut.hpp")

        val apache = OpenSourceNoticesCatalog.licenseFullText("Apache-2.0")
        assertThat(apache).contains("Apache License\nVersion 2.0, January 2004")
        assertThat(apache).contains("1. Definitions.")
        assertThat(apache).contains("4. Redistribution.")
        assertThat(apache).contains("6. Trademarks.")
        assertThat(apache).contains("9. Accepting Warranty or Additional Liability.")
        assertThat(apache).contains("END OF TERMS AND CONDITIONS")

        assertThat(OpenSourceNoticesCatalog.licenseFullText("MIT")).contains("MIT License")
        assertThat(OpenSourceNoticesCatalog.licenseFullText("ODbL-1.0")).contains("OpenStreetMap")
    }
}
