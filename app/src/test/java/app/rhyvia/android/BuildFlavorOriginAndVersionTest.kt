package app.rhyvia.android

import app.rhyvia.android.core.auth.AuthCallbackParser
import app.rhyvia.android.core.auth.AuthCallbackResult
import app.rhyvia.android.core.network.RhyviaEnvironment
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

class BuildFlavorOriginAndVersionTest {
    private fun readAppGradle(): String {
        val candidates = listOf(File("build.gradle.kts"), File("app/build.gradle.kts"))
        return candidates.first { it.exists() }.readText()
    }

    @Test
    fun `staging flavor uses rhyvia-staging vercel origin and prod flavor stays strictly isolated`() {
        val gradleText = readAppGradle()
        val stagingBlock = gradleText.substringAfter("create(\"staging\")").substringBefore("create(\"prod\")")
        val prodBlock = gradleText.substringAfter("create(\"prod\")").substringBefore("buildTypes")

        assertThat(stagingBlock).contains("\\\"https://rhyvia-staging.vercel.app\\\"")
        assertThat(stagingBlock).contains("manifestPlaceholders[\"appLinksHost\"] = \"rhyvia-staging.vercel.app\"")
        assertThat(stagingBlock).contains("\\\"rhyvia-staging\\\"")
        assertThat(stagingBlock).doesNotContain("\\\"https://rhyvia.fishu.io.vn\\\"")
        assertThat(stagingBlock).doesNotContain("\\\"rhyvia\\\"")

        assertThat(prodBlock).contains("\\\"https://rhyvia.fishu.io.vn\\\"")
        assertThat(prodBlock).contains("manifestPlaceholders[\"appLinksHost\"] = \"rhyvia.fishu.io.vn\"")
        assertThat(prodBlock).contains("\\\"rhyvia\\\"")
        assertThat(prodBlock).doesNotContain("rhyvia-staging")
        assertThat(prodBlock).doesNotContain("vercel.app")
    }

    @Test
    fun `version metadata replaces stale m1 label while preserving monotonic versionCode`() {
        assertThat(BuildConfig.VERSION_CODE).isAtLeast(1)
        assertThat(BuildConfig.VERSION_NAME).doesNotContain("-m1")
        assertThat(BuildConfig.VERSION_NAME).isEqualTo("0.1.0-rc.1")
    }

    @Test
    fun `environment derives legal URLs from active origin and rejects fake support placeholders`() {
        val stagingEnv =
            RhyviaEnvironment(
                name = "staging",
                webOrigin = "https://rhyvia-staging.vercel.app",
                supabaseUrl = "https://dfngybicrsbgbdwcefin.supabase.co",
                supabaseAnonKey = "anon",
                oauthCallbackScheme = "rhyvia-staging",
                supportUrl = "http://insecure.example.com",
                supportEmail = "support@example.com",
            )
        assertThat(stagingEnv.privacyPolicyUrl).isEqualTo("https://rhyvia-staging.vercel.app/privacy")
        assertThat(stagingEnv.termsOfServiceUrl).isEqualTo("https://rhyvia-staging.vercel.app/terms")
        assertThat(stagingEnv.accountDeletionUrl).isEqualTo("https://rhyvia-staging.vercel.app/account/delete")
        assertThat(stagingEnv.oauthRedirectUri).isEqualTo("rhyvia-staging://auth/callback")
        assertThat(stagingEnv.hasConfiguredSupport).isFalse()

        val callback = AuthCallbackParser.parse("https://rhyvia-staging.vercel.app/auth/callback?code=stg123&state=s1")
        assertThat(callback).isEqualTo(AuthCallbackResult.AuthorizationCode(code = "stg123", state = "s1"))
    }
}
