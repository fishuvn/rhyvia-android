package app.rhyvia.android.notifications

import android.app.NotificationManager
import android.content.Context
import app.rhyvia.android.core.model.NotificationChannel
import android.app.NotificationChannel as AndroidNotificationChannel

/**
 * Registers the three canonical RHYVIA notification channels (`forum`, `venues`, `security`)
 * matching `lib/mobile/push-dispatch.ts`. Safe to call repeatedly on API 26+.
 */
object RhyviaNotificationChannels {
    fun ensureCreated(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        NotificationChannel.entries.forEach { channel ->
            val importance =
                if (channel == NotificationChannel.SECURITY) {
                    NotificationManager.IMPORTANCE_HIGH
                } else {
                    NotificationManager.IMPORTANCE_DEFAULT
                }
            val androidChannel =
                AndroidNotificationChannel(channel.id, channel.displayName, importance).apply {
                    description = channel.description
                }
            manager.createNotificationChannel(androidChannel)
        }
    }
}
