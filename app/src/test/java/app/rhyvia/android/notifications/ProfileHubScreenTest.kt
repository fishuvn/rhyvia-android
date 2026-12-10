package app.rhyvia.android.notifications

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.rhyvia.android.contributions.VenueContributionsUiState
import app.rhyvia.android.core.designsystem.theme.RhyviaTheme
import app.rhyvia.android.core.model.NotificationEventType
import app.rhyvia.android.core.model.NotificationItem
import app.rhyvia.android.core.model.UserProfile
import app.rhyvia.android.core.network.OAuthProvider
import app.rhyvia.android.core.network.RhyviaEnvironment
import app.rhyvia.android.legal.AboutAppMetadata
import app.rhyvia.android.profile.ProfileAndAccountUiState
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp")
class ProfileHubScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val aboutMeta =
        AboutAppMetadata(
            versionName = "0.1.0-rc.1",
            versionCode = 1,
            environment =
                RhyviaEnvironment(
                    name = "staging",
                    webOrigin = "https://rhyvia-staging.vercel.app",
                    supabaseUrl = "https://example.supabase.co",
                    supabaseAnonKey = "anon-key",
                    oauthCallbackScheme = "rhyvia-staging",
                ),
        )

    private fun noopCallbacks(onStartOAuth: (OAuthProvider) -> Unit = {}): ProfileHubCallbacks =
        ProfileHubCallbacks(
            onRefreshInbox = {},
            onLoadMoreInbox = {},
            onMarkItemRead = {},
            onMarkAllRead = {},
            onOpenDeepLink = {},
            onUpdatePreferences = {},
            onPermissionResult = {},
            onRefreshContributions = {},
            onStartOAuthSignIn = onStartOAuth,
        )

    @Test
    fun `guest opens Profile directly to sign-in and can open About`() {
        var launchedProvider: OAuthProvider? = null
        val state =
            ProfileHubState(
                notifications = NotificationsUiState(),
                push = PushLifecycleUiState(),
                contributions = VenueContributionsUiState(),
                about = aboutMeta,
                isAuthenticated = false,
                isAuthConfigured = true,
            )

        composeRule.setContent {
            RhyviaTheme {
                ProfileNotificationsAndContributionsScreen(
                    state = state,
                    callbacks = noopCallbacks(onStartOAuth = { launchedProvider = it }),
                )
            }
        }

        composeRule.onNodeWithText("Sign In").assertIsDisplayed()
        composeRule.onNodeWithText("Continue with Discord").performClick()
        assertThat(launchedProvider).isEqualTo(OAuthProvider.DISCORD)
        composeRule.onNodeWithText("About").assertIsDisplayed()
    }

    @Test
    fun `signed-in user sees readable rows for Inbox, Preferences, Contributions, and About`() {
        val unreadItem =
            NotificationItem(
                id = "n1",
                recipientId = "u1",
                type = NotificationEventType.FORUM_REPLY,
                title = "New reply",
                body = "Someone replied to your thread.",
                deepLinkPath = "/forum/11111111-1111-4111-8111-111111111111",
                createdAt = "2026-12-09T12:00:00Z",
            )
        val state =
            ProfileHubState(
                notifications = NotificationsUiState(items = listOf(unreadItem)),
                push = PushLifecycleUiState(),
                contributions = VenueContributionsUiState(),
                profile =
                    ProfileAndAccountUiState(
                        profile =
                            UserProfile(
                                id = "u1",
                                username = "fishu",
                                displayName = "Fishu",
                                role = "user",
                            ),
                    ),
                about = aboutMeta,
                isAuthenticated = true,
                isAuthConfigured = true,
            )

        composeRule.setContent {
            RhyviaTheme {
                ProfileNotificationsAndContributionsScreen(
                    state = state,
                    callbacks = noopCallbacks(),
                )
            }
        }

        composeRule.onNodeWithText("Fishu").assertIsDisplayed()
        composeRule.onNodeWithText("Inbox").assertIsDisplayed()
        composeRule.onNodeWithText("1 unread").assertIsDisplayed()
        composeRule.onNodeWithText("Preferences").assertIsDisplayed()
        composeRule.onNodeWithText("Contributions").assertIsDisplayed()
        composeRule.onNodeWithText("About").assertIsDisplayed()

        composeRule.onNodeWithText("Inbox").performClick()
        composeRule.onNodeWithText("Mark all read").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back to Profile").performClick()
        composeRule.onNodeWithText("Preferences").assertIsDisplayed()
    }
}
