package app.rhyvia.android

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

class ReleaseAssetAndSecurityConfigTest {
    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        val prefixed = File("app/$relativePath")
        assertThat(prefixed.exists()).isTrue()
        return prefixed
    }

    @Test
    fun `main network security config forbids cleartext while debug config allows only local loopback`() {
        val mainConfig = resolveAppFile("src/main/res/xml/network_security_config.xml").readText()
        assertThat(mainConfig).contains("cleartextTrafficPermitted=\"false\"")
        assertThat(mainConfig).doesNotContain("cleartextTrafficPermitted=\"true\"")
        assertThat(mainConfig).doesNotContain("10.0.2.2")

        val debugConfig = resolveAppFile("src/debug/res/xml/network_security_config.xml").readText()
        assertThat(debugConfig).contains("<base-config cleartextTrafficPermitted=\"false\">")
        assertThat(debugConfig).contains("<domain-config cleartextTrafficPermitted=\"true\">")
        assertThat(debugConfig).contains(">10.0.2.2</domain>")
        assertThat(debugConfig).contains(">localhost</domain>")
    }

    @Test
    fun `manifest declares adaptive launcher icons and profile app link while resources exist`() {
        val manifest = resolveAppFile("src/main/AndroidManifest.xml").readText()
        assertThat(manifest).contains("android:icon=\"@mipmap/ic_launcher\"")
        assertThat(manifest).contains("android:roundIcon=\"@mipmap/ic_launcher_round\"")
        assertThat(manifest).contains("android:pathPrefix=\"/profile\"")
        assertThat(manifest).contains("android:pathPrefix=\"/map\"")
        assertThat(manifest).contains("android:pathPrefix=\"/venues/\"")
        assertThat(manifest).contains("android:pathPrefix=\"/songs\"")
        assertThat(manifest).contains("android:pathPrefix=\"/forum/\"")
        assertThat(manifest).contains("android:pathPrefix=\"/auth/callback\"")

        val requiredResources =
            listOf(
                "src/main/res/mipmap-anydpi-v26/ic_launcher.xml",
                "src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml",
                "src/main/res/drawable/ic_launcher_background.xml",
                "src/main/res/drawable/ic_launcher_foreground.xml",
                "src/main/res/drawable/ic_launcher_monochrome.xml",
                "src/main/res/drawable/ic_stat_rhyvia.xml",
            )
        requiredResources.forEach { path ->
            val file = resolveAppFile(path)
            assertThat(file.readText()).contains("xmlns:android=\"http://schemas.android.com/apk/res/android\"")
        }

        assertThat(manifest).contains("android:theme=\"@style/Theme.Rhyvia\"")
        val lightTheme = resolveAppFile("src/main/res/values/themes.xml").readText()
        assertThat(lightTheme).contains("Theme.Material.Light.NoActionBar")
        assertThat(lightTheme).contains("<item name=\"android:windowNoTitle\">true</item>")
        val nightTheme = resolveAppFile("src/main/res/values-night/themes.xml").readText()
        assertThat(nightTheme).contains("Theme.Material.NoActionBar")
        assertThat(nightTheme).contains("<item name=\"android:windowNoTitle\">true</item>")
    }

    @Test
    fun `prod flavor restricts ABI filters to ARM while dev retains emulator ABIs`() {
        val gradleText = resolveAppFile("build.gradle.kts").readText()
        val devBlock = gradleText.substringAfter("create(\"dev\")").substringBefore("create(\"staging\")")
        val prodBlock = gradleText.substringAfter("create(\"prod\")").substringBefore("buildTypes")

        assertThat(devBlock).contains("arm64-v8a")
        assertThat(devBlock).contains("armeabi-v7a")
        assertThat(devBlock).contains("x86_64")
        assertThat(devBlock).contains("\"x86\"")

        assertThat(prodBlock).contains("arm64-v8a")
        assertThat(prodBlock).contains("armeabi-v7a")
        assertThat(prodBlock).doesNotContain("x86")
    }

    @Test
    fun `firebase messaging service uses BuildConfig origin and monochrome notification icon`() {
        val fcmService =
            resolveAppFile("src/main/java/app/rhyvia/android/notifications/RhyviaFirebaseMessagingService.kt")
                .readText()
        assertThat(fcmService).doesNotContain("https://rhyvia.app")
        assertThat(fcmService).doesNotContain("ic_dialog_info")
        assertThat(fcmService).contains("BuildConfig.RHYVIA_WEB_ORIGIN")
        assertThat(fcmService).contains("R.drawable.ic_stat_rhyvia")
    }
}
