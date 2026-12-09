package app.rhyvia.android.navigation

import android.content.Intent
import android.net.Uri
import app.rhyvia.android.core.auth.AuthCallbackOutcome
import app.rhyvia.android.core.auth.AuthCallbackResult
import app.rhyvia.android.core.auth.AuthCodeExchanger
import app.rhyvia.android.core.auth.AuthSessionCoordinator
import app.rhyvia.android.core.auth.AuthState
import app.rhyvia.android.core.auth.AuthTokenRefresher
import app.rhyvia.android.core.auth.LocalCacheWiper
import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.model.RhyviaDeepLink
import app.rhyvia.android.core.testing.InMemorySessionStorage
import app.rhyvia.android.notifications.ProfileHubTab
import app.rhyvia.android.notifications.RhyviaFirebaseMessagingService
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IncomingIntentAndRoutingTest {
    private val threadId = "11111111-1111-4111-8111-111111111111"
    private val postId = "22222222-2222-4222-8222-222222222222"

    @Test
    fun `extractValidatedDeepLink supports in-app extra, raw FCM extra, and HTTPS App Links`() {
        val inAppIntent =
            Intent().apply {
                putExtra(RhyviaFirebaseMessagingService.EXTRA_DEEP_LINK_PATH, "/venues/aeon-3f")
            }
        assertThat(IncomingIntentParser.extractValidatedDeepLink(inAppIntent))
            .isEqualTo(RhyviaDeepLink.VenueDetail("aeon-3f"))

        val fcmBackgroundIntent =
            Intent().apply {
                putExtra(RhyviaFirebaseMessagingService.FCM_DEEP_LINK_PATH_KEY, "/forum/$threadId?post=$postId")
            }
        assertThat(IncomingIntentParser.extractValidatedDeepLink(fcmBackgroundIntent))
            .isEqualTo(RhyviaDeepLink.ForumThread(threadId, postId))

        val venueAppLink = Intent(Intent.ACTION_VIEW, Uri.parse("https://rhyvia.fishu.io.vn/venues/round1-shibuya"))
        assertThat(IncomingIntentParser.extractValidatedDeepLink(venueAppLink))
            .isEqualTo(RhyviaDeepLink.VenueDetail("round1-shibuya"))

        val songsAppLink = Intent(Intent.ACTION_VIEW, Uri.parse("https://rhyvia-staging.vercel.app/songs"))
        assertThat(IncomingIntentParser.extractValidatedDeepLink(songsAppLink))
            .isEqualTo(RhyviaDeepLink.Songs)

        val profileAppLink =
            Intent(Intent.ACTION_VIEW, Uri.parse("https://rhyvia.fishu.io.vn/profile?tab=contributions"))
        assertThat(IncomingIntentParser.extractValidatedDeepLink(profileAppLink))
            .isEqualTo(RhyviaDeepLink.Profile("contributions"))
    }

    @Test
    fun `extractValidatedDeepLink rejects malformed, external, scheme-injected, and traversal intents`() {
        val invalidIntents =
            listOf(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://evil.example/venues/aeon-3f")),
                Intent(Intent.ACTION_VIEW, Uri.parse("http://rhyvia.fishu.io.vn/venues/aeon-3f")),
                Intent(Intent.ACTION_VIEW, Uri.parse("javascript:alert(1)")),
                Intent(Intent.ACTION_VIEW, Uri.parse("file:///etc/passwd")),
                Intent(Intent.ACTION_VIEW, Uri.parse("https://rhyvia.fishu.io.vn/venues/../admin")),
                Intent(Intent.ACTION_VIEW, Uri.parse("https://rhyvia.fishu.io.vn/venues/%2e%2e/admin")),
                Intent().apply {
                    putExtra(RhyviaFirebaseMessagingService.FCM_DEEP_LINK_PATH_KEY, "https://evil.example/songs")
                },
                Intent().apply {
                    putExtra(RhyviaFirebaseMessagingService.EXTRA_DEEP_LINK_PATH, "/venues/../secret")
                },
                Intent(Intent.ACTION_VIEW, Uri.parse("https://rhyvia.fishu.io.vn/auth/callback?code=abc&state=xyz")),
            )

        invalidIntents.forEach { intent ->
            assertThat(IncomingIntentParser.extractValidatedDeepLink(intent)).isNull()
        }
    }

    @Test
    fun `extractAuthCallback parses OAuth and recovery callbacks while rejecting untrusted hosts`() {
        val httpsCallback =
            Intent(Intent.ACTION_VIEW, Uri.parse("https://rhyvia.fishu.io.vn/auth/callback?code=oauth1&state=st1"))
        assertThat(IncomingIntentParser.extractAuthCallback(httpsCallback))
            .isEqualTo(AuthCallbackResult.AuthorizationCode(code = "oauth1", state = "st1"))

        val customCallback =
            Intent(Intent.ACTION_VIEW, Uri.parse("rhyvia://auth/callback?code=oauth2&state=st2"))
        assertThat(IncomingIntentParser.extractAuthCallback(customCallback))
            .isEqualTo(AuthCallbackResult.AuthorizationCode(code = "oauth2", state = "st2"))

        val recoveryCallback =
            Intent(Intent.ACTION_VIEW, Uri.parse("https://rhyvia.fishu.io.vn/auth/reset-password?code=rec99"))
        assertThat(IncomingIntentParser.extractAuthCallback(recoveryCallback))
            .isEqualTo(AuthCallbackResult.PasswordRecovery(code = "rec99"))

        val errorCallback =
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse(
                    "https://rhyvia.fishu.io.vn/auth/callback?error=access_denied&error_description=User+cancelled",
                ),
            )
        assertThat(IncomingIntentParser.extractAuthCallback(errorCallback))
            .isEqualTo(AuthCallbackResult.Error("access_denied", "User cancelled"))

        val untrusted = Intent(Intent.ACTION_VIEW, Uri.parse("https://evil.example/auth/callback?code=steal"))
        assertThat(IncomingIntentParser.extractAuthCallback(untrusted)).isNull()

        val nonAuthAppLink = Intent(Intent.ACTION_VIEW, Uri.parse("https://rhyvia.fishu.io.vn/venues/aeon-3f"))
        assertThat(IncomingIntentParser.extractAuthCallback(nonAuthAppLink)).isNull()
    }

    @Test
    fun `resolveDeepLinkTarget routes venue slug, forum thread, songs, and profile tabs accurately`() {
        val venueRoute = resolveDeepLinkTarget(RhyviaDeepLink.VenueDetail("aeon-3f"))
        assertThat(venueRoute.destination).isEqualTo(TopLevelDestination.MAP)
        assertThat(venueRoute.venueSlug).isEqualTo("aeon-3f")

        val forumRoute = resolveDeepLinkTarget(RhyviaDeepLink.ForumThread(threadId, postId))
        assertThat(forumRoute.destination).isEqualTo(TopLevelDestination.COMMUNITY)
        assertThat(forumRoute.forumThreadId).isEqualTo(threadId)
        assertThat(forumRoute.forumPostId).isEqualTo(postId)

        val songsRoute = resolveDeepLinkTarget(RhyviaDeepLink.Songs)
        assertThat(songsRoute.destination).isEqualTo(TopLevelDestination.SONGS)

        assertThat(resolveDeepLinkTarget(RhyviaDeepLink.Profile("contributions")).profileTab)
            .isEqualTo(ProfileHubTab.CONTRIBUTIONS)
        assertThat(resolveDeepLinkTarget(RhyviaDeepLink.Profile("security")).profileTab)
            .isEqualTo(ProfileHubTab.ACCOUNT)
        assertThat(resolveDeepLinkTarget(RhyviaDeepLink.Profile("notifications")).profileTab)
            .isEqualTo(ProfileHubTab.PREFERENCES)
        assertThat(resolveDeepLinkTarget(RhyviaDeepLink.Profile(null)).profileTab)
            .isEqualTo(ProfileHubTab.INBOX)
    }

    @Test
    fun `AuthSessionCoordinator processes callback intent from onCreate or onNewIntent cleanly`() =
        runTest {
            val storage = InMemorySessionStorage()
            val coordinator =
                AuthSessionCoordinator(
                    storage = storage,
                    refresher =
                        object : AuthTokenRefresher {
                            override suspend fun refresh(refreshToken: String): StoredAuthSession? = null
                        },
                    codeExchanger =
                        object : AuthCodeExchanger {
                            override suspend fun exchangeAuthorizationCode(
                                code: String,
                                codeVerifier: String,
                            ): StoredAuthSession =
                                StoredAuthSession(
                                    userId = "u-oauth",
                                    accessToken = "tok-$code",
                                    refreshToken = "ref-$code",
                                    expiresAtEpochSec = 9_999L,
                                )
                        },
                    cacheWiper =
                        object : LocalCacheWiper {
                            override suspend fun wipeAccountScopedCaches() = Unit
                        },
                    clockEpochSec = { 1_000L },
                )

            val pkce = coordinator.beginPkceFlow()
            val newIntent =
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("rhyvia://auth/callback?code=pkce_ok&state=${pkce.state}"),
                )
            val parsed = requireNotNull(IncomingIntentParser.extractAuthCallback(newIntent))
            val outcome = coordinator.handleAuthCallback(parsed)

            assertThat(outcome).isEqualTo(AuthCallbackOutcome.SignedIn("u-oauth"))
            val state = coordinator.state.value as AuthState.Authenticated
            assertThat(state.session.accessToken).isEqualTo("tok-pkce_ok")
        }
}
