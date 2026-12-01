package app.rhyvia.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.rhyvia.android.core.auth.AuthCallbackParser
import app.rhyvia.android.core.auth.AuthCallbackResult
import app.rhyvia.android.core.designsystem.theme.RhyviaTheme
import app.rhyvia.android.core.model.DeepLinkValidator
import app.rhyvia.android.core.model.RhyviaDeepLink
import app.rhyvia.android.navigation.RhyviaAdaptiveShell
import app.rhyvia.android.notifications.RhyviaFirebaseMessagingService
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private var pendingDeepLink by mutableStateOf<RhyviaDeepLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initialCallback = intent?.dataString?.let(AuthCallbackParser::parse)
        pendingDeepLink = extractValidatedDeepLink(intent)
        setContent {
            RhyviaTheme {
                RhyviaAdaptiveShell(
                    environmentName = BuildConfig.RHYVIA_ENV_NAME,
                    webOrigin = BuildConfig.RHYVIA_WEB_ORIGIN,
                    lastAuthCallback = initialCallback ?: AuthCallbackResult.Ignored,
                    incomingDeepLink = pendingDeepLink,
                    onDeepLinkConsumed = { pendingDeepLink = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractValidatedDeepLink(intent)?.let { pendingDeepLink = it }
    }

    private fun extractValidatedDeepLink(intent: Intent?): RhyviaDeepLink? {
        val extraPath = intent?.getStringExtra(RhyviaFirebaseMessagingService.EXTRA_DEEP_LINK_PATH)
        return DeepLinkValidator.parse(extraPath)
    }
}
