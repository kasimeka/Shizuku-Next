package moe.shizuku.manager.utils

import android.app.NotificationChannel
import android.app.NotificationManager

/**
 * Creates a notification channel, when there is a notification manager to create it with.
 *
 * A channel's own settings are frozen once it exists, so this only has an effect the first time a given [id] is created
 * on a device.
 */
fun NotificationManager?.createChannelCompat(
    id: String,
    name: String,
    importance: Int,
    showBadge: Boolean = true,
) {
    if (this == null) return
    val channel = NotificationChannel(id, name, importance)
    channel.setShowBadge(showBadge)
    createNotificationChannel(channel)
}
