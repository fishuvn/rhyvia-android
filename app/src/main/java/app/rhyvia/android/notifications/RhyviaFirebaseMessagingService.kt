package app.rhyvia.android.notifications

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.rhyvia.android.BuildConfig
import app.rhyvia.android.MainActivity
import app.rhyvia.android.R
import app.rhyvia.android.core.auth.SessionStorage
import app.rhyvia.android.core.model.DeepLinkValidator
import app.rhyvia.android.core.model.NotificationChannel
import app.rhyvia.android.core.model.NotificationEventType
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Receives FCM token refreshes and privacy-safe push notifications when Firebase is configured.
 * Never logs raw push tokens or trusts unvalidated deep-link URLs.
 */
@AndroidEntryPoint
class RhyviaFirebaseMessagingService : FirebaseMessagingService() {
    @Inject
    lateinit var pushLifecycleManager: PushTokenLifecycleManager

    @Inject
    lateinit var sessionStorage: SessionStorage

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        serviceScope.launch {
            val session = sessionStorage.readSession()
            pushLifecycleManager.syncTokenForSession(session = session, explicitToken = token)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        pushLifecycleManager.onPushMessageReceived()

        if (!hasPostNotificationsPermission()) return

        val title = message.notification?.title?.takeIf { it.isNotBlank() } ?: "RHYVIA update"
        val body = message.notification?.body?.takeIf { it.isNotBlank() } ?: "Open RHYVIA for details."
        val rawPath = message.data[FCM_DEEP_LINK_PATH_KEY]
        val validDeepLink = DeepLinkValidator.parse(rawPath)
        val channelId = resolveChannelId(message.data["notification_type"])

        val intent =
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (validDeepLink != null && !rawPath.isNullOrBlank()) {
                    val trimmedPath = rawPath.trim()
                    putExtra(EXTRA_DEEP_LINK_PATH, trimmedPath)
                    data = Uri.parse("${BuildConfig.RHYVIA_WEB_ORIGIN.trimEnd('/')}$trimmedPath")
                }
            }

        val pendingIntent =
            PendingIntent.getActivity(
                this,
                (rawPath ?: title).hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val notification =
            NotificationCompat
                .Builder(this, channelId)
                .setSmallIcon(R.drawable.ic_stat_rhyvia)
                .setContentTitle(title.take(100))
                .setContentText(body.take(180))
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

        try {
            NotificationManagerCompat.from(this).notify((message.messageId ?: title).hashCode(), notification)
        } catch (_: SecurityException) {
            return
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private fun hasPostNotificationsPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun resolveChannelId(rawType: String?): String {
        val matched = NotificationEventType.entries.firstOrNull { it.wireValue == rawType }
        return (matched?.channel() ?: NotificationChannel.VENUES).id
    }

    companion object {
        const val EXTRA_DEEP_LINK_PATH = "app.rhyvia.extra.DEEP_LINK_PATH"
        const val FCM_DEEP_LINK_PATH_KEY = "deep_link_path"
    }
}
