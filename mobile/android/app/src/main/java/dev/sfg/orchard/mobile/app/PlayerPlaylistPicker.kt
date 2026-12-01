package dev.sfg.orchard.mobile.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sfg.orchard.mobile.OrchardGraph
import dev.sfg.orchard.mobile.ui.components.PlaylistPickerSheet

@Composable
internal fun PlayerPlaylistPicker(viewModel: OrchardViewModel) {
    val context = LocalContext.current
    val graph = OrchardGraph.from(context)
    val requested by graph.playerPlaylists.requestedTrack.collectAsStateWithLifecycle()
    val library by viewModel.library.collectAsStateWithLifecycle()
    requested?.let { track ->
        var choices by androidx.compose.runtime.remember(track.id, library.savedPlaylists) {
            androidx.compose.runtime.mutableStateOf(viewModel.playlistChoices(track, library.savedPlaylists))
        }
        androidx.compose.runtime.LaunchedEffect(track.id) {
            dev.sfg.orchard.mobile.library.PlaylistPickerLauncher.dismiss(context)
            if (!track.isLocal && !dev.sfg.orchard.mobile.catalog.isAppleMusicId(track.id)) {
                try {
                    val targets = graph.playlistActions.targets(track)
                    choices = targets.map { dev.sfg.orchard.mobile.model.Playlist(it.id, it.title, tracks = if (it.containsTrack) listOf(track) else emptyList()) }
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { /* Saved choices remain available offline. */ }
            }
        }
        PlaylistPickerSheet(
            track = track,
            playlists = choices,
            onDismiss = { graph.playerPlaylists.requestedTrack.value = null },
            onSelect = { playlist ->
                graph.playerPlaylists.requestedTrack.value = null
                graph.playerPlaylists.saveTo(playlist, track)
            },
        )
    }
}
