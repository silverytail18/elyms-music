package my.elyms.music

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import my.elyms.music.playback.PlaybackNotifications

object PlaybackNotificationConfig {
    val CHANNEL_ID: String
        get() = PlaybackNotifications.CHANNEL_ID
    const val CHANNEL_NAME = "音乐播放"
    const val CHANNEL_DESCRIPTION = "后台播放控制与当前曲目状态"
}

/**
 * Idempotently registers the low-importance silent notification channel for media playback.
 */
fun ensurePlaybackNotificationChannel(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    if (manager.getNotificationChannel(PlaybackNotificationConfig.CHANNEL_ID) != null) return
    val channel = NotificationChannel(
        PlaybackNotificationConfig.CHANNEL_ID,
        PlaybackNotificationConfig.CHANNEL_NAME,
        NotificationManager.IMPORTANCE_LOW,
    ).apply {
        description = PlaybackNotificationConfig.CHANNEL_DESCRIPTION
        setSound(null, null)
        enableVibration(false)
        enableLights(false)
        setShowBadge(false)
    }
    manager.createNotificationChannel(channel)
}
