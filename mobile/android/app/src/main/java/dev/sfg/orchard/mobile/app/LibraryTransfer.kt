package dev.sfg.orchard.mobile.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import dev.sfg.orchard.mobile.OrchardGraph
import dev.sfg.orchard.mobile.listening.ListeningSession
import dev.sfg.orchard.mobile.local.isLocalPlaylistId
import dev.sfg.orchard.mobile.local.toPlaylist
import dev.sfg.orchard.mobile.model.CatalogItem
import dev.sfg.orchard.mobile.model.CatalogJson
import dev.sfg.orchard.mobile.model.LibrarySnapshot
import dev.sfg.orchard.mobile.model.Playlist
import dev.sfg.orchard.mobile.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal enum class TransferKind(val filename: String) {
    PLAYLIST("Orchard-playlist.json"),
    LISTENING("Orchard-listening-stats.json"),
    BACKUP("Orchard-backup.json"),
}

internal class LibraryTransfer(private val graph: OrchardGraph) {
    suspend fun save(context: Context, uri: Uri, kind: TransferKind, playlist: Playlist?) = withContext(Dispatchers.IO) {
        val contents = transferDocument(kind, playlist).serialized()
        val output = requireNotNull(context.contentResolver.openOutputStream(uri, "wt"))
        output.bufferedWriter().use { it.write(contents) }
    }

    suspend fun share(context: Context, kind: TransferKind, playlist: Playlist? = null): Intent = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "playlist-shares").apply { mkdirs() }
        folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000 }?.forEach(File::delete)
        val contents = transferDocument(kind, playlist).serialized()
        val prefix = kind.filename.substringBeforeLast('.') + "-"
        val file = File.createTempFile(prefix, ".json", folder)
        file.writeText(contents)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("Orchard", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, null)
    }

    suspend fun load(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val input = requireNotNull(context.contentResolver.openInputStream(uri))
        val content = input.bufferedReader().use { reader ->
            buildString {
                val chunk = CharArray(8192)
                while (true) {
                    val count = reader.read(chunk)
                    if (count < 0) break
                    require(length + count <= MAX_DOCUMENT_CHARS) { "This Orchard file is too large." }
                    append(chunk, 0, count)
                }
            }
        }
        val root = JSONObject(content)
        require(root.optInt("version") == 1) { "Unsupported Orchard file version." }
        when (root.optString("format")) {
            "orchard-playlists" -> {
                val count = graph.localLibrary.importPlaylists(readPlaylists(root), merge = false)
                "Imported $count playlist(s) to this phone."
            }
            "orchard-listening" -> {
                val sessions = root.getJSONArray("listens").objects().map(::decodeSession)
                graph.listening.importHistory(sessions.asReversed())
                "Listening stats imported."
            }
            "orchard-backup" -> {
                val playlists = readPlaylists(root)
                val history = root.getJSONArray("listens").objects().map(::decodeSession)
                val library = decodeLibrary(root.getJSONObject("library"))
                graph.settings.importPreferences(root.getJSONObject("settings"))
                graph.listening.importHistory(history.asReversed())
                graph.library.mergeBackup(library)
                val count = graph.localLibrary.importPlaylists(playlists, merge = true)
                "Restored settings and listening history. Imported $count playlist(s)."
            }
            else -> error("Choose an Orchard playlist, listening stats or backup file.")
        }
    }

    private fun readPlaylists(root: JSONObject) =
        root.getJSONArray("playlists").objects().map { CatalogJson.playlist(it).portable() }

    private suspend fun transferDocument(kind: TransferKind, playlist: Playlist?) = when (kind) {
        TransferKind.PLAYLIST -> playlistDocument(checkNotNull(playlist) { "The selected playlist is unavailable." })
        TransferKind.LISTENING -> JSONObject().put("format", "orchard-listening").put("version", 1)
            .put("listens", listeningHistory())
        TransferKind.BACKUP -> backup()
    }

    private suspend fun playlistDocument(playlist: Playlist): JSONObject {
        val tracks = when {
            isLocalPlaylistId(playlist.id) -> graph.localLibrary.detailFlow(playlist.id).first()?.tracks.orEmpty()
            graph.networkMonitor.isOnline.value ->
                graph.catalogRouter.pages(playlist.id, CatalogItem.Collection(playlist)).last().tracks
            else -> playlist.tracks
        }
        require(tracks.isNotEmpty() || playlist.trackCount == 0) { "Open the playlist online to load its songs first." }
        return document("orchard-playlists", listOf(playlist.copy(tracks = tracks)))
    }

    private suspend fun listeningHistory(): JSONArray {
        val sessions = JSONArray()
        var cursor = Long.MAX_VALUE
        while (true) {
            val batch = graph.listening.history(cursor, 200)
            if (batch.isEmpty()) break
            batch.forEach { sessions.put(encodeSession(it.session)) }
            cursor = batch.last().rowId
        }
        return sessions
    }

    private suspend fun backup(): JSONObject {
        val snapshot = graph.localLibrary.library.value
        return document("orchard-backup", snapshot.playlists.map { it.toPlaylist(snapshot) })
            .put("settings", graph.settings.exportPreferences())
            .put("library", encodeLibrary(graph.library.library.value))
            .put("listens", listeningHistory())
    }

    private fun document(format: String, playlists: List<Playlist>) = JSONObject()
        .put("format", format).put("version", 1)
        .put("playlists", JSONArray(playlists.map { CatalogJson.playlist(it.portable()) }))

    private fun encodeLibrary(snapshot: LibrarySnapshot) = JSONObject()
        .put("liked", CatalogJson.tracks(snapshot.likedTracks.map(Track::portableTrack)))
        .put("recent", CatalogJson.tracks(snapshot.recentlyPlayed.map(Track::portableTrack)))
        .put("albums", JSONArray(snapshot.savedAlbums.map(CatalogJson::album)))
        .put("artists", CatalogJson.artists(snapshot.savedArtists))
        .put("playlists", JSONArray(snapshot.savedPlaylists.map { CatalogJson.playlist(it.portable()) }))
        .put("counts", JSONObject(snapshot.playCounts))

    private fun decodeLibrary(data: JSONObject): LibrarySnapshot {
        val counts = data.getJSONObject("counts")
        return LibrarySnapshot(
            likedTracks = CatalogJson.tracks(data.getJSONArray("liked")).map(Track::portableTrack),
            recentlyPlayed = CatalogJson.tracks(data.getJSONArray("recent")).map(Track::portableTrack),
            savedAlbums = data.getJSONArray("albums").objects().map(CatalogJson::album),
            savedArtists = CatalogJson.artists(data.getJSONArray("artists")),
            savedPlaylists = data.getJSONArray("playlists").objects().map { CatalogJson.playlist(it).portable() },
            playCounts = counts.keys().asSequence().associateWith { counts.getInt(it).coerceAtLeast(0) },
        )
    }

    private fun encodeSession(session: ListeningSession) = JSONObject()
        .put("id", session.id).put("track", CatalogJson.track(session.track.portableTrack()))
        .put("startedAt", session.startedAt).put("listenedMs", session.listenedMs)
        .put("durationMs", session.durationMs).put("finished", session.finished)

    private fun decodeSession(data: JSONObject) = ListeningSession(
        id = data.getString("id"), track = CatalogJson.track(data.getJSONObject("track")).portableTrack(),
        startedAt = data.getLong("startedAt").coerceAtLeast(0),
        listenedMs = data.getLong("listenedMs").coerceAtLeast(0),
        durationMs = data.getLong("durationMs").coerceAtLeast(0), finished = data.getBoolean("finished"),
    )

    private fun JSONObject.serialized(): String = toString().also {
        require(it.length <= MAX_DOCUMENT_CHARS) { "This Orchard file is too large." }
    }

    private companion object {
        const val MAX_DOCUMENT_CHARS = 32 * 1024 * 1024
    }
}

private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

private fun Playlist.portable() = copy(
    artworkUrl = artworkUrl.publicArtwork(),
    tracks = tracks.map(Track::portableTrack),
)

private fun Track.portableTrack() = copy(
    localUri = "",
    artworkUrl = artworkUrl.publicArtwork(),
    animatedArtworkUrl = animatedArtworkUrl.publicArtwork(),
    animatedArtworkVerticalUrl = animatedArtworkVerticalUrl.publicArtwork(),
)

private fun String.publicArtwork() = takeIf { it.startsWith("https://") }.orEmpty()
