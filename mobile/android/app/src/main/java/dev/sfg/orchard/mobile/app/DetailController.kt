/*
 * Copyright (C) 2026 SFG545
 *
 * This file is part of Orchard.
 *
 * Orchard is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Affero General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option) any
 * later version.
 *
 * Orchard is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU Affero General Public License for more
 * details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Orchard. If not, see <https://www.gnu.org/licenses/>.
 */

package dev.sfg.orchard.mobile.app

import dev.sfg.orchard.mobile.OrchardGraph
import dev.sfg.orchard.mobile.artwork.ArtistImages
import dev.sfg.orchard.mobile.artwork.TrackArtwork
import dev.sfg.orchard.mobile.auth.AuthState
import dev.sfg.orchard.mobile.catalog.CatalogRepository
import dev.sfg.orchard.mobile.catalog.PlaylistActions
import dev.sfg.orchard.mobile.catalog.PlaylistTarget
import dev.sfg.orchard.mobile.catalog.isAppleMusicId
import dev.sfg.orchard.mobile.download.OfflineDetailSynthesizer
import dev.sfg.orchard.mobile.library.asSavedAlbum
import dev.sfg.orchard.mobile.library.asSavedPlaylist
import dev.sfg.orchard.mobile.local.isLocalAlbumId
import dev.sfg.orchard.mobile.local.isLocalCollectionId
import dev.sfg.orchard.mobile.local.isLocalPlaylistId
import dev.sfg.orchard.mobile.model.Artist
import dev.sfg.orchard.mobile.model.BrowseDetail
import dev.sfg.orchard.mobile.model.CatalogItem
import dev.sfg.orchard.mobile.model.CatalogKind
import dev.sfg.orchard.mobile.model.LoadState
import dev.sfg.orchard.mobile.model.Playlist
import dev.sfg.orchard.mobile.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The open collection: paged loading, offline fallback, artwork, saving and playlist edits. */
internal class DetailController(
    private val graph: OrchardGraph,
    private val scope: CoroutineScope,
    private val showWarning: (String) -> Unit,
) {
    private val mutableDetail = MutableStateFlow<LoadState<BrowseDetail>>(LoadState.Idle)
    val detail: StateFlow<LoadState<BrowseDetail>> = mutableDetail.asStateFlow()
    private val mutableRefreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = mutableRefreshing.asStateFlow()
    private val mutableArtwork = MutableStateFlow<TrackArtwork?>(null)
    val artwork: StateFlow<TrackArtwork?> = mutableArtwork.asStateFlow()
    private val mutableArtistImages = MutableStateFlow<ArtistImages?>(null)
    val artistImages: StateFlow<ArtistImages?> = mutableArtistImages.asStateFlow()
    private var job: Job? = null
    private var loadGeneration = 0
    private var requestedId = ""
    private var requestedSeed: CatalogItem? = null
    private val membershipOverrides = PlaylistMembershipOverrides()

    private val active: BrowseDetail? get() = (mutableDetail.value as? LoadState.Content)?.value
    val activeId: String get() = active?.id.orEmpty()

    /** A playlist or album on this phone: no network, and it follows every edit as it happens. */
    private fun loadLocal(id: String) {
        job?.cancel()
        loadGeneration++
        mutableRefreshing.value = false
        job = scope.launch {
            graph.localLibrary.detailFlow(id).collect { local ->
                mutableDetail.value = local?.let { LoadState.Content(it) }
                    ?: LoadState.Error(if (isLocalAlbumId(id)) "This album no longer exists." else "This playlist no longer exists.")
            }
        }
    }

    fun load(id: String, seed: CatalogItem?, preserveContent: Boolean) {
        requestedId = id
        requestedSeed = seed
        if (isLocalCollectionId(id)) {
            loadLocal(id)
            return
        }
        // A collection publishes several times as its pages land, so a load left running after
        // the listener moved on would keep writing its pages over the collection they opened next.
        job?.cancel()
        val generation = ++loadGeneration
        job = scope.launch {
            if (preserveContent) {
                mutableRefreshing.value = true
            } else {
                mutableRefreshing.value = false
                mutableDetail.value = LoadState.Loading
            }

            // When offline, synthesize from downloaded tracks straight away.
            if (!graph.networkMonitor.checkIsOnline()) {
                val offlineDetail = offlineDetail(id, seed)
                if (offlineDetail != null) {
                    mutableDetail.value = LoadState.Content(offlineDetail)
                    mutableRefreshing.value = false
                    return@launch
                }
            }

            // A cached playlist shows at once and stays until its refresh completes or differs.
            val cacheKey = playlistCacheKey(id)
            val cached = if (cacheKey != null && !preserveContent) {
                withContext(Dispatchers.IO) { graph.playlistCache.read(cacheKey) }
                    ?.withSeed(seed)
                    ?.let(membershipOverrides::applyToDetail)
            } else null
            if (cached != null) mutableDetail.value = LoadState.Content(cached)

            // Each page replaces the last, so the collection appears as soon as its first page
            // lands and grows underneath the listener instead of holding a spinner until an
            // endless mix exhausts its continuation budget.
            try {
                var holding = cached != null
                var latest: BrowseDetail? = null
                graph.catalogRouter.pages(id, seed).collect { page ->
                    val resolved = membershipOverrides.applyToDetail(page.withSeed(seed))
                    latest = resolved
                    if (holding && cached!!.tracks.startsWith(resolved.tracks)) return@collect
                    holding = false
                    mutableDetail.value = LoadState.Content(resolved)
                    graph.library.cacheDetail(resolved)
                }
                latest?.let { rawComplete ->
                    val complete = membershipOverrides.applyToDetail(rawComplete)
                    if (holding) {
                        mutableDetail.value = LoadState.Content(complete)
                        graph.library.cacheDetail(complete)
                    }
                    if (cacheKey != null) withContext(Dispatchers.IO) { graph.playlistCache.write(cacheKey, complete) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                // A failed refresh keeps the cached copy on screen.
                if (cached != null) return@launch
                // Continuation failures are absorbed by the repository, so reaching here means
                // the first page never arrived and there is nothing on screen to keep.
                mutableDetail.value = offlineDetail(id, seed)?.takeIf { !graph.networkMonitor.isOnline.value }?.let { LoadState.Content(it) }
                    ?: LoadState.Error(error.message ?: "This collection could not be loaded.")
            } finally {
                if (loadGeneration == generation) mutableRefreshing.value = false
            }
        }
    }

    /** Account-scoped cache name for playlists that load from the network; null for anything else. */
    private fun playlistCacheKey(id: String): String? {
        if (isAppleMusicId(id)) return if (id.startsWith("am.playlists.")) "apple|$id" else null
        if (id.contains(':') || CatalogRepository.kindOf(id) != CatalogKind.PLAYLIST) return null
        val session = graph.auth.session() ?: return null
        return "${session.displayName}#${session.accountIndex}#${session.dataSyncId}#${dev.sfg.orchard.mobile.youtube.effectiveYouTubeLanguage(graph.settings.settings.value.youtubeLanguage)}|$id"
    }

    private fun List<Track>.startsWith(prefix: List<Track>): Boolean =
        prefix.size <= size && prefix.indices.all { this[it].id == prefix[it].id }

    private fun offlineDetail(id: String, seed: CatalogItem?): BrowseDetail? =
        OfflineDetailSynthesizer.synthesize(
            id = id,
            seed = seed,
            downloadedItems = graph.downloads.downloads.value.values.toList(),
            library = graph.library.library.value,
        )

    fun observeArtwork() {
        scope.launch {
            combine(
                graph.settings.loadedSettings.map { it.homeSource to it.youtubeLanguage }.distinctUntilChanged(),
                graph.appleMusic.connection.map { it.connected }.distinctUntilChanged(),
            ) { source, connected -> source to connected }.drop(1).collect {
                if (requestedId.isNotBlank() && !isLocalCollectionId(requestedId))
                    load(requestedId, requestedSeed, preserveContent = false)
            }
        }
        scope.launch {
            detail.collectLatest { state ->
                mutableArtwork.value = null
                mutableArtistImages.value = null
                if (state is LoadState.Content) {
                    val detailVal = state.value
                    when (detailVal.kind) {
                        // The user's own cover and loop; nothing is looked up for a playlist on this phone.
                        CatalogKind.PLAYLIST -> if (isLocalPlaylistId(detailVal.id)) {
                            mutableArtwork.value = TrackArtwork(
                                detailVal.id, detailVal.artworkUrl, graph.localLibrary.animatedCoverOf(detailVal.id),
                            )
                        } else {
                            val performer = detailVal.artist
                                .ifBlank { detailVal.tracks.firstOrNull { it.artist.isNotBlank() }?.artist.orEmpty() }
                            if (performer.isNotBlank()) {
                                mutableArtistImages.value = graph.artistImages.images(performer)
                            }
                        }
                        // Tag-built albums show their files' art; nothing is looked up online.
                        CatalogKind.ALBUM -> if (isLocalAlbumId(detailVal.id)) {
                            mutableArtwork.value = TrackArtwork(detailVal.id, detailVal.artworkUrl, "")
                        } else {
                            mutableArtwork.value = graph.artwork.artwork(detailVal) { mutableArtwork.value = it }
                            val performer = detailVal.artist
                                .ifBlank { detailVal.tracks.firstOrNull { it.artist.isNotBlank() }?.artist.orEmpty() }
                            if (performer.isNotBlank() && !performer.trim().equals("Various Artists", ignoreCase = true)) {
                                mutableArtistImages.value = graph.artistImages.images(performer)
                            }
                        }
                        // Channel avatars are often a logo; TheAudioDB has a real photograph. Apple's artwork already is one.
                        CatalogKind.ARTIST -> if (detailVal.source != "apple_music") {
                            mutableArtistImages.value = graph.artistImages.images(detailVal.title)
                        }
                        else -> Unit
                    }
                }
            }
        }
    }

    fun save(detail: BrowseDetail) {
        when (detail.kind) {
            CatalogKind.ALBUM, CatalogKind.PLAYLIST -> saveCollection(detail)
            CatalogKind.ARTIST -> setArtistSubscription(detail)
            CatalogKind.TRACK -> Unit
        }
    }

    // Collections save to the signed-in account (YouTube Music or Apple Music), so library refreshes keep them.
    private fun saveCollection(detail: BrowseDetail) {
        val album = detail.kind == CatalogKind.ALBUM
        // Collections on this phone are already stored; they have no online library to join.
        if (isLocalCollectionId(detail.id)) return
        val library = graph.library
        val saved = !(detail.saved ?: if (album) library.library.value.savedAlbums.any { it.id == detail.id }
        else library.library.value.savedPlaylists.any { it.id.removePrefix("VL") == detail.id.removePrefix("VL") })
        if (isAppleMusicId(detail.id)) return saveAppleCollection(detail, saved)
        val setLocal = { member: Boolean ->
            if (album) library.setAlbumSaved(detail.asSavedAlbum(), member)
            else library.setPlaylistSaved(detail.asSavedPlaylist(), member)
            updateOpenDetail(detail.id) { it.copy(saved = member) }
        }
        if (graph.auth.state.value !is AuthState.SignedIn) {
            setLocal(saved)
            return
        }
        val target = if (album) detail.audioPlaylistId else detail.id.removePrefix("VL")
        if (target.isBlank() || target.startsWith("MPRE")) {
            showWarning("This album cannot be saved to your YouTube Music library.")
            return
        }
        setLocal(saved)
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { graph.catalog.setCollectionSaved(target, saved) } }
                .onFailure { error ->
                    setLocal(!saved)
                    showWarning(error.message ?: if (saved) "Could not save to your library." else "Could not remove from your library.")
                }
        }
    }

    // Apple ids its library copies separately (l./p.), so the page's own flag drives the button.
    private fun saveAppleCollection(detail: BrowseDetail, saved: Boolean) {
        if (!graph.appleMusic.signedIn()) {
            showWarning("Connect Apple Music in Settings to save to your library.")
            return
        }
        updateOpenDetail(detail.id) { it.copy(saved = saved) }
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { graph.appleMusic.setCollectionSaved(detail.id, saved) } }
                .onSuccess { graph.appleLibrary.refresh() }
                .onFailure { error ->
                    updateOpenDetail(detail.id) { it.copy(saved = !saved) }
                    showWarning(error.message ?: if (saved) "Could not save to your library." else "Could not remove from your library.")
                }
        }
    }

    private fun updateOpenDetail(id: String, change: (BrowseDetail) -> BrowseDetail) {
        val open = (mutableDetail.value as? LoadState.Content)?.value?.takeIf { it.id == id } ?: return
        mutableDetail.value = LoadState.Content(change(open))
    }

    private fun setArtistSubscription(detail: BrowseDetail) {
        if (detail.id.startsWith("am.")) {
            val artist = Artist(detail.id, detail.title, detail.artworkUrl, detail.subtitle)
            graph.library.setArtistSaved(artist, graph.library.library.value.savedArtists.none { it.id == artist.id })
            return
        }
        if (graph.auth.state.value !is AuthState.SignedIn) {
            showWarning("Sign in to YouTube Music to follow artists.")
            return
        }
        val artist = Artist(detail.id, detail.title, detail.artworkUrl, detail.subtitle)
        val wasSubscribed = graph.library.library.value.savedArtists.any { it.id == artist.id }
        val subscribe = !wasSubscribed
        graph.library.setArtistSaved(artist, subscribe)
        scope.launch {
            runCatching { graph.catalog.setArtistSubscription(artist.id, subscribe) }
                .onFailure { error ->
                    graph.library.setArtistSaved(artist, wasSubscribed)
                    showWarning(
                        error.message ?: if (subscribe) "Could not follow this artist."
                        else "Could not unfollow this artist.",
                    )
                }
        }
    }

    fun toggleLiked(track: Track) {
        scope.launch {
            runCatching { graph.likes.toggle(track) }
                .onFailure { graph.postWarning(it.message ?: graph.likes.failureMessage()) }
        }
    }

    fun createPlaylist(title: String, track: Track?, onCreated: (String) -> Unit) = scope.launch {
        if (graph.appleLibrary.active) {
            runCatching { withContext(Dispatchers.IO) { graph.appleLibrary.createPlaylist(title, track) } }
                .onSuccess(onCreated)
                .onFailure { graph.postWarning(it.message ?: "Could not create the Apple Music playlist.") }
            return@launch
        }
        runCatching {
            withContext(Dispatchers.IO) { graph.playlistActions.create(title, track) }
        }
            .onSuccess { id ->
                // Shows up in the library at once; the next sign-in refresh fills in the rest.
                graph.library.savePlaylist(Playlist(id, title.trim(), author = "You"))
                onCreated(id)
            }
            .onFailure { graph.postWarning(it.message ?: "Could not create playlist.") }
    }

    fun addTrackToPlaylist(playlistId: String, track: Track) = scope.launch {
        if (isLocalPlaylistId(playlistId)) {
            graph.localLibrary.addToPlaylist(playlistId, track.id)
            return@launch
        }
        if (isAppleMusicId(playlistId)) {
            runCatching { withContext(Dispatchers.IO) { graph.appleLibrary.addToPlaylist(playlistId, track) } }
                .onSuccess {
                    val open = active?.takeIf { it.id == playlistId } ?: return@onSuccess
                    mutableDetail.value = LoadState.Content(open.copy(tracks = open.tracks + track))
                }
                .onFailure { graph.postWarning(it.message ?: "Could not add the song to the Apple Music playlist.") }
            return@launch
        }
        val likedMusic = PlaylistActions.isLikedMusicPlaylist(playlistId)
        val skipDuplicateCheck = membershipOverrides.hasRecentRemoval(playlistId, listOf(track.id))
        val prior = membershipOverrides.record(playlistId, listOf(track.id), true, track)
        applyAddedPlaylistTrack(playlistId, track)
        graph.library.addTrackToPlaylist(playlistId, track)
        runCatching {
            withContext(Dispatchers.IO) { graph.playlistActions.add(playlistId, track, skipDuplicateCheck) }
        }.onSuccess { resolvedId ->
            if (likedMusic) graph.library.setLiked(track, true)
            membershipOverrides.record(playlistId, listOf(track.id, resolvedId), true, track)
            persistActivePlaylistCache(playlistId)
        }.onFailure {
            membershipOverrides.rollback(prior)
            applyRemovedPlaylistTrack(playlistId, track.id)
            graph.library.removeTrackFromPlaylist(playlistId, track.id)
            graph.postWarning(it.message ?: "Could not add track to playlist.")
        }
    }

    fun playlistOverride(playlistId: String, trackId: String): Boolean? =
        membershipOverrides.overrideFor(playlistId, listOf(trackId))

    suspend fun loadPlaylistTargets(track: Track): List<PlaylistTarget> {
        if (track.isLocal || graph.appleLibrary.active || graph.auth.session() == null || !graph.networkMonitor.isOnline.value) {
            return emptyList()
        }
        val fetched = withContext(Dispatchers.IO) {
            runCatching { graph.playlistActions.targets(track) }.getOrDefault(emptyList())
        }
        return membershipOverrides.apply(fetched, track.id)
    }

    fun removeTrackFromPlaylist(playlistId: String, track: Track, aliasTrackId: String = "") = scope.launch {
        if (isLocalPlaylistId(playlistId)) {
            graph.localLibrary.removeFromPlaylist(playlistId, track.id)
            return@launch
        }
        if (isAppleMusicId(playlistId)) {
            graph.postWarning("Removing songs from Apple Music playlists is not supported yet.")
            return@launch
        }
        val likedMusic = PlaylistActions.isLikedMusicPlaylist(playlistId)
        val ids = listOf(track.id, aliasTrackId).filter { it.isNotBlank() }.distinct()
        val prior = membershipOverrides.record(playlistId, ids, false)
        ids.forEach { applyRemovedPlaylistTrack(playlistId, it) }
        graph.library.removeTrackFromPlaylist(playlistId, ids)
        runCatching { withContext(Dispatchers.IO) { graph.playlistActions.remove(playlistId, track) } }
            .onSuccess { resolvedId ->
                if (likedMusic) graph.library.setLiked(track, false)
                if (resolvedId.isNotBlank() && resolvedId !in ids) {
                    applyRemovedPlaylistTrack(playlistId, resolvedId)
                    graph.library.removeTrackFromPlaylist(playlistId, resolvedId)
                }
                membershipOverrides.record(playlistId, ids + resolvedId, false)
                persistActivePlaylistCache(playlistId)
            }
            .onFailure {
                membershipOverrides.rollback(prior)
                applyAddedPlaylistTrack(playlistId, track)
                graph.library.addTrackToPlaylist(playlistId, track)
                graph.postWarning(it.message ?: "Could not remove track from playlist.")
            }
    }

    fun deletePlaylist(playlistId: String) = scope.launch {
        if (isLocalPlaylistId(playlistId)) {
            graph.localLibrary.deletePlaylist(playlistId)
            return@launch
        }
        runCatching {
            withContext(Dispatchers.IO) { graph.playlistActions.delete(playlistId) }
            graph.library.removePlaylist(playlistId)
        }.onFailure { graph.postWarning(it.message ?: "Could not delete playlist.") }
    }

    fun moveTrackInActivePlaylist(fromIndex: Int, toIndex: Int) {
        val moving = active ?: return
        if (moving.kind != CatalogKind.PLAYLIST || !moving.editable) return
        if (isLocalPlaylistId(moving.id)) {
            // The repository publishes the new order, and the open detail follows it.
            graph.localLibrary.moveInPlaylist(moving.id, fromIndex, toIndex)
            return
        }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { graph.playlistActions.move(moving.id, fromIndex, toIndex) }
            }.onSuccess {
                val current = active ?: return@onSuccess
                if (current.id.removePrefix("VL") != moving.id.removePrefix("VL")) return@onSuccess
                val updated = current.withPlaylistTrackMoved(fromIndex, toIndex)
                mutableDetail.value = LoadState.Content(updated)
                graph.library.refreshPlaylist(updated.asSavedPlaylist())
            }.onFailure { graph.postWarning(it.message ?: "Could not reorder the playlist.") }
        }
    }

    /**
     * Reflect a confirmed removal without immediately re-reading YouTube's eventually consistent
     * playlist page. Removing by index matters because playlists may contain the same song twice.
     */
    private fun samePlaylist(a: String, b: String): Boolean =
        a.removePrefix("VL") == b.removePrefix("VL") ||
            (PlaylistActions.isLikedMusicPlaylist(a) && PlaylistActions.isLikedMusicPlaylist(b))

    private fun applyRemovedPlaylistTrack(playlistId: String, videoId: String) {
        val current = active ?: return
        if (!samePlaylist(current.id, playlistId)) return
        val updated = current.withPlaylistTrackRemoved(videoId)
        if (updated === current) return
        mutableDetail.value = LoadState.Content(updated)
        graph.library.refreshPlaylist(updated.asSavedPlaylist())
    }

    private fun applyAddedPlaylistTrack(playlistId: String, track: Track) {
        val current = active ?: return
        if (!samePlaylist(current.id, playlistId)) return
        val updated = current.withPlaylistTrackAdded(track)
        if (updated === current) return
        mutableDetail.value = LoadState.Content(updated)
        graph.library.refreshPlaylist(updated.asSavedPlaylist())
    }

    private fun persistActivePlaylistCache(playlistId: String) {
        val current = active ?: return
        if (!samePlaylist(current.id, playlistId)) return
        val cacheKey = playlistCacheKey(current.id) ?: return
        scope.launch(Dispatchers.IO) { graph.playlistCache.write(cacheKey, current) }
    }
}
