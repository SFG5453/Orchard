package dev.sfg.orchard.mobile.app

import dev.sfg.orchard.mobile.OrchardGraph
import dev.sfg.orchard.mobile.local.isLocalPlaylistId
import dev.sfg.orchard.mobile.model.CatalogItem
import dev.sfg.orchard.mobile.model.PlaybackTarget
import dev.sfg.orchard.mobile.model.PlaybackTargetState
import dev.sfg.orchard.mobile.model.Playlist
import dev.sfg.orchard.mobile.model.Track
import dev.sfg.orchard.mobile.playback.LocalPlaybackController
import dev.sfg.orchard.mobile.playback.QueueEditor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch

internal class LibraryToolsController(
    private val graph: OrchardGraph,
    private val scope: CoroutineScope,
    private val local: LocalPlaybackController,
    private val targets: StateFlow<PlaybackTargetState>,
    private val play: (List<Track>, String) -> Unit,
) {
    val listening get() = graph.listening
    val transfer = LibraryTransfer(graph)
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()

    fun shuffleQueue() {
        if (targets.value.selected is PlaybackTarget.LocalPhone) local.shuffleUpcoming()
        else graph.postWarning("Select this phone to reshuffle its queue.")
    }

    fun enqueueCollection(detail: dev.sfg.orchard.mobile.model.BrowseDetail) {
        collections(listOf(Playlist(detail.id, detail.title, tracks = detail.tracks)), append = true, removeDuplicates = false)
    }

    fun personalMix() {
        if (!mutableBusy.compareAndSet(false, true)) return
        val target = targets.value.selected
        val source = graph.settings.settings.value.homeSource
        scope.launch {
            try {
                val apple = source == dev.sfg.orchard.mobile.model.APPLE_MUSIC_SOURCE
                val top = listening.topSongs().map { it.track }.filter {
                    it.isLocal || dev.sfg.orchard.mobile.catalog.isAppleMusicId(it.id) == apple
                }
                val liked = if (apple) graph.appleLibrary.library.value?.likedTracks.orEmpty() else graph.library.library.value.likedTracks
                val seeds = (top + liked).distinctBy(Track::id).take(3)
                val candidates = (top + liked).toMutableList()
                if (graph.networkMonitor.isOnline.value) {
                    for (track in seeds.filterNot { it.isLocal }) {
                        try {
                            candidates += if (apple) graph.appleMusic.upNext(track.id) else graph.catalog.upNext(track.id)
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { /* Other seeds and saved songs remain usable. */ }
                    }
                }
                check(source == graph.settings.settings.value.homeSource && target == targets.value.selected) { "Music source or device changed. Try again." }
                val mix = listening.rank(candidates).take(50)
                check(mix.isNotEmpty()) { "Listen to or like some songs to build your personal mix." }
                play(mix, "For you · Listening mix")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { graph.postWarning(error.message ?: "Could not create your mix") }
            finally { mutableBusy.value = false }
        }
    }

    fun collections(playlists: List<Playlist>, append: Boolean, removeDuplicates: Boolean) {
        if (playlists.isEmpty() || !mutableBusy.compareAndSet(false, true)) return
        val target = targets.value.selected
        scope.launch {
            try {
                val lists = playlists.map { playlist ->
                    when {
                        isLocalPlaylistId(playlist.id) -> graph.localLibrary.detailFlow(playlist.id).first()?.tracks.orEmpty()
                        !graph.networkMonitor.isOnline.value -> playlist.tracks
                        else -> graph.catalogRouter.pages(playlist.id, CatalogItem.Collection(playlist)).last().tracks
                    }.also { require(it.isNotEmpty()) { "${playlist.title}: no songs available" } }
                }
                check(targets.value.selected == target) { "Playback device changed. Try again." }
                val tracks = if (append) lists.flatten().let { if (removeDuplicates) it.distinctBy(Track::id) else it }
                    else QueueEditor.blendPlaylists(lists, removeDuplicates)
                if (append) {
                    check(target is PlaybackTarget.LocalPhone) { "Select this phone to add multiple playlists to its queue." }
                    local.addToQueue(tracks)
                    graph.postWarning("Added ${tracks.size} songs to the queue")
                } else play(tracks, playlists.joinToString(" + ") { it.title })
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { graph.postWarning(error.message ?: "Could not load playlists") }
            finally { mutableBusy.value = false }
        }
    }
}
