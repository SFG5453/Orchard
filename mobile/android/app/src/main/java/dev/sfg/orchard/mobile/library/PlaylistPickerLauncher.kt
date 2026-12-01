package dev.sfg.orchard.mobile.library

import android.app.ActivityOptions
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import dev.sfg.orchard.connect.R
import dev.sfg.orchard.mobile.model.Track

internal object PlaylistPickerLauncher {
    private const val CHANNEL = "playlist-picker"
    private const val NOTIFICATION = 1940

    @Suppress("DEPRECATION")
    fun open(context: Context, track: Track) {
        val pending = PlayerPlaylistActions.pickerIntent(context, track)
        // A direct activity PendingIntent remains available if background launch is restricted.
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Choose a playlist", NotificationManager.IMPORTANCE_HIGH))
        if (manager.areNotificationsEnabled()) {
            manager.notify(NOTIFICATION, NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_widget_playlist_add)
                .setContentTitle("Add to playlist")
                .setContentText("Choose a playlist for ${track.title}")
                .setContentIntent(pending).setAutoCancel(true).setTimeoutAfter(120_000)
                .addAction(R.drawable.ic_widget_playlist_add, "Choose playlist", pending).build())
        }
        val options = if (Build.VERSION.SDK_INT >= 34) ActivityOptions.makeBasic().apply {
            setPendingIntentBackgroundActivityStartMode(if (Build.VERSION.SDK_INT >= 36)
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }.toBundle() else null
        runCatching { pending.send(context, 0, null, null, null, null, options) }
    }

    fun dismiss(context: Context) { context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION) }
}
