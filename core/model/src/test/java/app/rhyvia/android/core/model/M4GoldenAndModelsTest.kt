package app.rhyvia.android.core.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Test

class M4GoldenAndModelsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class GoldenFixture(
        val version: Int,
        val deepLinks: List<DeepLinkCase>,
    )

    @Serializable
    private data class DeepLinkCase(
        val input: String,
        val valid: Boolean,
        val kind: String? = null,
        val slug: String? = null,
        val threadId: String? = null,
        val postId: String? = null,
        val tab: String? = null,
    )

    @Test
    fun `deep link validator matches all shared golden allow and reject vectors`() {
        val raw =
            requireNotNull(
                javaClass.classLoader?.getResourceAsStream("m4-deeplink-and-error-golden.v1.json"),
            ).bufferedReader().use { it.readText() }
        val fixture = json.decodeFromString(GoldenFixture.serializer(), raw)
        assertThat(fixture.deepLinks).isNotEmpty()

        for (case in fixture.deepLinks) {
            val parsed = DeepLinkValidator.parse(case.input)
            if (!case.valid) {
                assertThat(parsed).isNull()
            } else {
                assertThat(parsed).isNotNull()
                when (case.kind) {
                    "venue_detail" -> assertThat(parsed).isEqualTo(RhyviaDeepLink.VenueDetail(case.slug!!))
                    "map" -> assertThat(parsed).isEqualTo(RhyviaDeepLink.Map)
                    "songs" -> assertThat(parsed).isEqualTo(RhyviaDeepLink.Songs)
                    "forum_thread" ->
                        assertThat(parsed).isEqualTo(RhyviaDeepLink.ForumThread(case.threadId!!, case.postId))
                    "profile" -> assertThat(parsed).isEqualTo(RhyviaDeepLink.Profile(case.tab))
                }
            }
        }
    }

    @Test
    fun `problem report and venue change drafts validate backend constraints`() {
        val venueId = "11111111-1111-4111-8111-111111111111"
        val badReport = ProblemReportDraft(venueId = venueId, title = "ab", description = "1234")
        assertThat(badReport.validate()).isNotNull()

        val goodReport =
            ProblemReportDraft(
                venueId = venueId,
                category = ProblemReportCategory.HARDWARE_ISSUE,
                severity = ProblemReportSeverity.HIGH,
                title = "Button 3 stuck",
                description = "Button 3 sticks intermittently on cabinet 1.",
            )
        assertThat(goodReport.validate()).isNull()

        val badCreate =
            VenueChangeRequestDraft(
                requestType = VenueChangeRequestType.CREATE_VENUE,
                venueId = venueId,
                reason = "Adding new arcade",
                payload = VenueChangePayload(name = "Arcade"),
            )
        assertThat(badCreate.validate()).contains("must not specify")

        val goodUpdate =
            VenueChangeRequestDraft(
                requestType = VenueChangeRequestType.UPDATE_VENUE,
                venueId = venueId,
                reason = "Updated weekend hours",
                payload = VenueChangePayload(hoursText = "10:00-23:00"),
            )
        assertThat(goodUpdate.validate()).isNull()
    }

    @Test
    fun `push token security hashes device id and redacts raw tokens`() {
        val hash1 = PushTokenSecurity.sha256Hex("install-id-12345")
        val hash2 = PushTokenSecurity.sha256Hex("install-id-12345")
        assertThat(hash1).hasLength(64)
        assertThat(hash1).isEqualTo(hash2)
        assertThat(PushTokenSecurity.redactTokenForLogs("secret_fcm_token_value_1234567890123456"))
            .doesNotContain("secret_fcm_token")

        val invalidPairing =
            PushTokenRegistrationRequest(
                platform = PushPlatform.ANDROID,
                provider = PushProvider.APNS,
                environment = PushEnvironment.PRODUCTION,
                token = "t".repeat(40),
                deviceIdHash = hash1,
                appVersion = "0.4.0",
            )
        assertThat(invalidPairing.validate()).isNotNull()
    }

    @Test
    fun `parseAppLinkUri accepts trusted https app links and rejects untrusted or traversal URIs`() {
        val threadId = "11111111-1111-4111-8111-111111111111"
        val postId = "22222222-2222-4222-8222-222222222222"

        assertThat(DeepLinkValidator.parseAppLinkUri("https://rhyvia.fishu.io.vn/venues/aeon-3f"))
            .isEqualTo(RhyviaDeepLink.VenueDetail("aeon-3f"))
        assertThat(DeepLinkValidator.parseAppLinkUri("https://rhyvia-staging.vercel.app/songs"))
            .isEqualTo(RhyviaDeepLink.Songs)
        assertThat(DeepLinkValidator.parseAppLinkUri("https://rhyvia.fishu.io.vn/forum/$threadId?post=$postId"))
            .isEqualTo(RhyviaDeepLink.ForumThread(threadId, postId))
        assertThat(DeepLinkValidator.parseAppLinkUri("https://rhyvia.fishu.io.vn/profile?tab=contributions"))
            .isEqualTo(RhyviaDeepLink.Profile("contributions"))

        // Rejected external, cleartext, scheme-injection, userinfo, port, and traversal inputs
        assertThat(DeepLinkValidator.parseAppLinkUri("https://evil.example/venues/aeon-3f")).isNull()
        assertThat(DeepLinkValidator.parseAppLinkUri("https://rhyvia.app/songs")).isNull()
        assertThat(DeepLinkValidator.parseAppLinkUri("https://rhyvia.fishu.io.vn.evil.com/songs")).isNull()
        assertThat(DeepLinkValidator.parseAppLinkUri("http://rhyvia.fishu.io.vn/venues/aeon-3f")).isNull()
        assertThat(DeepLinkValidator.parseAppLinkUri("javascript:alert(1)")).isNull()
        assertThat(DeepLinkValidator.parseAppLinkUri("file:///etc/passwd")).isNull()
        assertThat(DeepLinkValidator.parseAppLinkUri("https://rhyvia.fishu.io.vn@evil.example/songs")).isNull()
        assertThat(DeepLinkValidator.parseAppLinkUri("https://rhyvia.fishu.io.vn:8443/songs")).isNull()
        assertThat(DeepLinkValidator.parseAppLinkUri("https://rhyvia.fishu.io.vn/venues/../admin")).isNull()
        assertThat(DeepLinkValidator.parseAppLinkUri("https://rhyvia.fishu.io.vn/venues/%2e%2e/admin")).isNull()
        assertThat(DeepLinkValidator.parseAppLinkUri("https://rhyvia.fishu.io.vn/auth/callback?code=abc")).isNull()
    }
}
