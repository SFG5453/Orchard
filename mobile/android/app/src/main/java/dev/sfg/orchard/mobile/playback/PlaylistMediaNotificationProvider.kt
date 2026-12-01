package dev.sfg.orchard.mobile.playback

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import dev.sfg.orchard.connect.R
import dev.sfg.orchard.mobile.library.PlayerPlaylistActions

@UnstableApi
internal class PlaylistMediaNotificationProvider(private val context: Context) : DefaultMediaNotificationProvider(
    context, ConnectMediaSession::notificationId, DEFAULT_CHANNEL_ID, DEFAULT_CHANNEL_NAME_RESOURCE_ID,
) {
    init { setSmallIcon(R.drawable.ic_notification) }

    override fun addNotificationActions(session: MediaSession, buttons: ImmutableList<CommandButton>, builder: NotificationCompat.Builder, factory: MediaNotification.ActionFactory): IntArray {
        val mediaButtons = ImmutableList.copyOf(buttons.filter { it.sessionCommand?.customAction != OrchardSessionCallback.ACTION_CHOOSE_PLAYLIST })
        val compact = super.addNotificationActions(session, mediaButtons, builder, factory)
        session.player.currentMediaItem?.let(MediaItemMapper::toTrack)?.let { track ->
            builder.addAction(R.drawable.ic_widget_playlist_add, "Add to playlist", PlayerPlaylistActions.pickerIntent(context, track))
        }
        return compact
    }
}
