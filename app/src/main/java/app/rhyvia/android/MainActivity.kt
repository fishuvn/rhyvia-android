package app.rhyvia.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.rhyvia.android.core.auth.AuthCallbackResult
import app.rhyvia.android.core.designsystem.theme.RhyviaTheme
import app.rhyvia.android.core.model.RhyviaDeepLink
import app.rhyvia.android.navigation.IncomingAuthCallback
import app.rhyvia.android.navigation.IncomingIntentParser
import app.rhyvia.android.navigation.RhyviaAdaptiveShell
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private var pendingDeepLink by mutableStateOf<RhyviaDeepLink?>(null)
    private var pendingAuthCallback by mutableStateOf<IncomingAuthCallback?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingAuthCallback = IncomingIntentParser.extractIncomingAuthCallback(intent)
        pendingDeepLink = IncomingIntentParser.extractValidatedDeepLink(intent)
        setContent {
            RhyviaTheme {
                RhyviaAdaptiveShell(
                    environmentName = BuildConfig.RHYVIA_ENV_NAME,
                    webOrigin = BuildConfig.RHYVIA_WEB_ORIGIN,
                    lastAuthCallback = pendingAuthCallback?.result ?: AuthCallbackResult.Ignored,
                    lastAuthCallbackUri = pendingAuthCallback?.rawUri,
                    onAuthCallbackConsumed = { pendingAuthCallback = null },
                    incomingDeepLink = pendingDeepLink,
                    onDeepLinkConsumed = { pendingDeepLink = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        IncomingIntentParser.extractIncomingAuthCallback(intent)?.let { pendingAuthCallback = it }
        IncomingIntentParser.extractValidatedDeepLink(intent)?.let { pendingDeepLink = it }
    }
}
