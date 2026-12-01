package dev.sfg.orchard.mobile.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sfg.orchard.mobile.app.LibraryToolsController
import dev.sfg.orchard.mobile.model.Playlist

@Composable
internal fun LibraryListeningTools(controller: LibraryToolsController, playlists: List<Playlist>) {
    var mixer by remember { mutableStateOf(false) }
    val busy by controller.busy.collectAsStateWithLifecycle()
    OutlinedButton(
        onClick = { mixer = true },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    ) {
        Text(if (busy) "Loading…" else "Mix playlists")
    }
    TextButton(onClick = controller::personalMix, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        Text(if (busy) "Preparing music…" else "For you · Mix from your listening")
    }
    if (mixer) PlaylistMixDialog(playlists, onDismiss = { mixer = false }) { selected, append, dedupe ->
        mixer = false
        controller.collections(selected, append, dedupe)
    }
}

@Composable
private fun PlaylistMixDialog(playlists: List<Playlist>, onDismiss: () -> Unit, onApply: (List<Playlist>, Boolean, Boolean) -> Unit) {
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var dedupe by remember { mutableStateOf(true) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(0.85f).padding(16.dp), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp)) {
                Text("Mix playlists", style = MaterialTheme.typography.headlineSmall)
                Text("Choose several playlists to mix, or add them to the current queue.")
                LazyColumn(Modifier.weight(1f)) {
                    items(playlists.distinctBy { it.id }, key = { it.id }) { playlist ->
                        Row(Modifier.fillMaxWidth().clickable {
                            selected = if (playlist.id in selected) selected - playlist.id else selected + playlist.id
                        }.padding(vertical = 8.dp)) {
                            Checkbox(checked = playlist.id in selected, onCheckedChange = null)
                            Text(playlist.title, Modifier.padding(start = 12.dp))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    Checkbox(checked = dedupe, onCheckedChange = { dedupe = it })
                    Text("Remove duplicate songs", Modifier.padding(top = 12.dp))
                }
                val chosen = playlists.filter { it.id in selected }.distinctBy { it.id }
                Button(onClick = { onApply(chosen, false, dedupe) }, enabled = chosen.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Play mixed playlists (${chosen.size})") }
                OutlinedButton(onClick = { onApply(chosen, true, dedupe) }, enabled = chosen.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Add to queue") }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
        }
    }
}
