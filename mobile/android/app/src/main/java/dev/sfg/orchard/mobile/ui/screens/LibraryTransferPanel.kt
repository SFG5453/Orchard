package dev.sfg.orchard.mobile.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.sfg.orchard.mobile.app.LibraryTransfer
import dev.sfg.orchard.mobile.app.TransferKind
import dev.sfg.orchard.mobile.model.Playlist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun LibraryTransferPanel(transfer: LibraryTransfer, playlists: List<Playlist>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var choosingPlaylist by rememberSaveable { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var exportKind by rememberSaveable { mutableStateOf<TransferKind?>(null) }
    val playlist = playlists.firstOrNull { it.id == selected }

    fun runTransfer(action: suspend () -> String) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try {
                message = action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = error.message ?: "The Orchard file could not be processed."
            } finally {
                busy = false
            }
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val kind = exportKind
        exportKind = null
        if (uri != null && kind != null) runTransfer {
            transfer.save(context, uri, kind, playlist)
            "File saved."
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runTransfer { transfer.load(context, uri) }
    }
    fun exportData(kind: TransferKind, filename: String = kind.filename) {
        exportKind = kind
        export.launch(filename)
    }
    fun shareData(kind: TransferKind) {
        runTransfer {
            context.startActivity(transfer.share(context, kind, playlist))
            ""
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = { import.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) },
            enabled = !busy,
        ) { Text("Import Orchard file") }

        SectionLabel("Playlists", 0)
        SettingsPanel(index = 1) {
            OutlinedButton(onClick = { choosingPlaylist = true }, enabled = !busy && playlists.isNotEmpty()) {
                Text(playlist?.title ?: "Choose playlist")
            }
            if (playlist != null) TransferActions(
                busy,
                onExport = { exportData(TransferKind.PLAYLIST, "${playlist.title.replace('/', '_')}.json") },
                onShare = { shareData(TransferKind.PLAYLIST) },
            )
        }

        SectionLabel("Listening stats", 2)
        SettingsPanel(index = 3) {
            TransferActions(busy, { exportData(TransferKind.LISTENING) }, { shareData(TransferKind.LISTENING) })
        }

        SectionLabel("Full backup", 4)
        SettingsPanel(index = 5) {
            SettingsRow("Orchard backup", "Library metadata, settings and listening history")
            TransferActions(busy, { exportData(TransferKind.BACKUP) }, { shareData(TransferKind.BACKUP) })
        }
        if (busy) Text("Working…")
        if (message.isNotBlank()) Text(message)
    }

    if (choosingPlaylist) AlertDialog(
        onDismissRequest = { choosingPlaylist = false },
        title = { Text("Choose playlist", style = MaterialTheme.typography.titleLarge) },
        text = {
            LazyColumn(Modifier.heightIn(max = 260.dp)) {
                items(playlists.distinctBy(Playlist::id), key = Playlist::id) { item ->
                    TextButton(
                        onClick = { selected = item.id; choosingPlaylist = false },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(item.title) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosingPlaylist = false }) { Text("Cancel") } },
    )
}

@Composable
private fun TransferActions(busy: Boolean, onExport: () -> Unit, onShare: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(enabled = !busy, onClick = onExport) { Text("Export") }
        TextButton(enabled = !busy, onClick = onShare) { Text("Share") }
    }
}
