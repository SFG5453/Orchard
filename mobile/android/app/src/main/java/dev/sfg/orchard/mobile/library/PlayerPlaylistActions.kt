package dev.sfg.orchard.mobile.library

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.sfg.orchard.connect.app.MainActivity
import dev.sfg.orchard.mobile.OrchardGraph
import dev.sfg.orchard.mobile.catalog.isAppleMusicId
import dev.sfg.orchard.mobile.local.isLocalPlaylistId
import dev.sfg.orchard.mobile.model.CatalogJson
import dev.sfg.orchard.mobile.model.Playlist
import dev.sfg.orchard.mobile.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A song is saved only after the listener selects its destination. */
class PlayerPlaylistActions(private val context: Context, private val graph: OrchardGraph) {
    val requestedTrack = MutableStateFlow<Track?>(null)
    private val mutex = Mutex()

    fun saveTo(playlist: Playlist, track: Track) = graph.applicationScope.launch {
        perform {
            withContext(Dispatchers.IO) { add(playlist.id, track) }
            graph.postWarning("Added to ${playlist.title}")
        }
    }

    fun requestPicker(track: Track) {
        requestedTrack.value = track
        PlaylistPickerLauncher.open(context, track)
    }

    private suspend fun add(id: String, track: Track) {
        when {
            isLocalPlaylistId(id) -> graph.localLibrary.addToPlaylist(id, track.id)
            isAppleMusicId(id) -> graph.appleLibrary.addToPlaylist(id, track)
            else -> graph.playlistActions.add(id, track)
        }
    }

    private suspend fun perform(action: suspend () -> Unit) {
        mutex.withLock {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { graph.postWarning(error.message ?: "Could not save to playlist") }
        }
    }

    companion object {
        const val ACTION_CHOOSE_PLAYLIST = "dev.sfg.orchard.CHOOSE_PLAYLIST"
        const val EXTRA_TRACK = "playlist_track"

        fun pickerIntent(context: Context, track: Track): PendingIntent = PendingIntent.getActivity(
            context, 940,
            Intent(context, MainActivity::class.java).setAction(ACTION_CHOOSE_PLAYLIST)
                .setData(android.net.Uri.parse("orchard-playlist://song/${android.net.Uri.encode(track.id)}"))
                .putExtra(EXTRA_TRACK, CatalogJson.track(track).toString())
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
