package app.rhyvia.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.rhyvia.android.core.auth.AuthCallbackParser
import app.rhyvia.android.core.auth.AuthCallbackResult
import app.rhyvia.android.core.designsystem.theme.RhyviaTheme
import app.rhyvia.android.navigation.RhyviaAdaptiveShell
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initialCallback = intent?.dataString?.let(AuthCallbackParser::parse)
        setContent {
            RhyviaTheme {
                RhyviaAdaptiveShell(
                    environmentName = BuildConfig.RHYVIA_ENV_NAME,
                    webOrigin = BuildConfig.RHYVIA_WEB_ORIGIN,
                    lastAuthCallback = initialCallback ?: AuthCallbackResult.Ignored,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}
