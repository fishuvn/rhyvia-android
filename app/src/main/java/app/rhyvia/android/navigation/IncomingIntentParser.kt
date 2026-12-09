package app.rhyvia.android.navigation

import android.content.Intent
import app.rhyvia.android.core.auth.AuthCallbackParser
import app.rhyvia.android.core.auth.AuthCallbackResult
import app.rhyvia.android.core.model.DeepLinkValidator
import app.rhyvia.android.core.model.RhyviaDeepLink
import app.rhyvia.android.notifications.RhyviaFirebaseMessagingService

data class IncomingAuthCallback(
    val result: AuthCallbackResult,
    val rawUri: String,
)

/**
 * Validates incoming launch and `onNewIntent` intents for both OAuth callbacks and deep links.
 * Every source is strictly checked by [AuthCallbackParser] or [DeepLinkValidator].
 */
object IncomingIntentParser {
    fun extractValidatedDeepLink(intent: Intent?): RhyviaDeepLink? {
        if (intent == null) return null
        val inAppExtra = intent.getStringExtra(RhyviaFirebaseMessagingService.EXTRA_DEEP_LINK_PATH)
        val rawFcmExtra = intent.getStringExtra(RhyviaFirebaseMessagingService.FCM_DEEP_LINK_PATH_KEY)
        return DeepLinkValidator.parse(inAppExtra)
            ?: DeepLinkValidator.parse(rawFcmExtra)
            ?: DeepLinkValidator.parseAppLinkUri(intent.data?.toString())
    }

    fun extractAuthCallback(intent: Intent?): AuthCallbackResult? = extractIncomingAuthCallback(intent)?.result

    fun extractIncomingAuthCallback(intent: Intent?): IncomingAuthCallback? {
        val rawUri = intent?.dataString ?: return null
        val parsed = AuthCallbackParser.parse(rawUri).takeIf { it != AuthCallbackResult.Ignored } ?: return null
        return IncomingAuthCallback(result = parsed, rawUri = rawUri)
    }
}
