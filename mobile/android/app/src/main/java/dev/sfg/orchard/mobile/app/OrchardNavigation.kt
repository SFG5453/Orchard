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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import dev.sfg.orchard.mobile.OrchardGraph
import dev.sfg.orchard.mobile.local.toPlaylist
import dev.sfg.orchard.mobile.model.LocalMaxActive
import dev.sfg.orchard.mobile.model.APPLE_MUSIC_SOURCE
import dev.sfg.orchard.mobile.model.CatalogKind
import dev.sfg.orchard.mobile.model.LoadState
import dev.sfg.orchard.mobile.model.PlaybackTarget
import dev.sfg.orchard.mobile.ui.components.PlaylistPickerSheet
import dev.sfg.orchard.mobile.ui.motion.NavMotion
import dev.sfg.orchard.mobile.ui.navigation.Routes
import dev.sfg.orchard.mobile.ui.screens.DetailScreen
import dev.sfg.orchard.mobile.ui.screens.HeroArt
import dev.sfg.orchard.mobile.ui.screens.HomeActions
import dev.sfg.orchard.mobile.ui.screens.HomeScreen
import dev.sfg.orchard.mobile.ui.screens.rememberHomeData
import dev.sfg.orchard.mobile.ui.screens.LibraryScreen
import dev.sfg.orchard.mobile.ui.screens.NativeLoginScreen
import dev.sfg.orchard.mobile.ui.screens.SettingsScreen
import dev.sfg.orchard.mobile.ui.screens.SettingsHomeLayout
import dev.sfg.orchard.mobile.ui.screens.WelcomeScreen

@Composable
internal fun OrchardNavigation(
    nav: NavHostController,
    viewModel: OrchardViewModel,
    playback: dev.sfg.orchard.mobile.model.PlaybackSnapshot,
    targets: dev.sfg.orchard.mobile.model.PlaybackTargetState,
    library: dev.sfg.orchard.mobile.model.LibrarySnapshot,
    settings: dev.sfg.orchard.mobile.model.OrchardSettings,
    onOpenSearch: () -> Unit,
) {
    val home by viewModel.home.collectAsStateWithLifecycle()
    val detail by viewModel.detail.collectAsStateWithLifecycle()
    val detailRefreshing by viewModel.detailRefreshing.collectAsStateWithLifecycle()
    val detailArtwork by viewModel.detailArtwork.collectAsStateWithLifecycle()
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    val artistImages by viewModel.artistImages.collectAsStateWithLifecycle()
    val auth by viewModel.auth.collectAsStateWithLifecycle()
    val discordStatus by viewModel.discordStatus.collectAsStateWithLifecycle()
    val lastfmState by viewModel.lastfmState.collectAsStateWithLifecycle()
    val listenBrainzState by viewModel.listenBrainzState.collectAsStateWithLifecycle()
    val libraryFilter by viewModel.libraryFilter.collectAsStateWithLifecycle()
    val appleLibraryActive by viewModel.appleLibraryActive.collectAsStateWithLifecycle()
    val localSnapshot by viewModel.localSnapshot.collectAsStateWithLifecycle()
    val localBusy by viewModel.localLibrary.busy.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val downloadsList = androidx.compose.runtime.remember(downloads) { downloads.values.toList() }
    val downloadedTrackIds by viewModel.downloadedTrackIds.collectAsStateWithLifecycle()
    val downloadingTrackIds by viewModel.downloadingTrackIds.collectAsStateWithLifecycle()
    val totalBytesUsed by viewModel.totalBytesUsed.collectAsStateWithLifecycle()
    val cacheSizeBytes by viewModel.cacheSizeBytes.collectAsStateWithLifecycle()
    val isClearingCache by viewModel.isClearingCache.collectAsStateWithLifecycle()
    val qobuzStatus by viewModel.qobuzStatus.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val connectRemoteVolume by viewModel.connectRemoteVolume.collectAsStateWithLifecycle()
    // Connect targets accept every queue command.
    val canControlQueue = true
    val canShuffle = true
    val context = androidx.compose.ui.platform.LocalContext.current
    val startDestination = if (settings.onboardingCompleted) Routes.HOME else Routes.WELCOME
    var playlistPickerTrack by remember { mutableStateOf<dev.sfg.orchard.mobile.model.Track?>(null) }

    // Without this a track the resolver refuses shows up only as the spinner stopping,
    // which is indistinguishable from the play button having died. Keyed on the message
    // so a repeated attempt on the same track says so again rather than staying silent.
    LaunchedEffect(playback.errorMessage) {
        if (playback.errorMessage.isNotBlank()) {
            android.widget.Toast
                .makeText(context, playback.errorMessage, android.widget.Toast.LENGTH_LONG)
                .show()
        }
    }

    NavHost(
        navController = nav,
        startDestination = startDestination,
        enterTransition = NavMotion.enter,
        exitTransition = NavMotion.exit,
        popEnterTransition = NavMotion.popEnter,
        popExitTransition = NavMotion.popExit,
    ) {
        composable(Routes.WELCOME) {
            WelcomeScreen(
                settings = settings,
                auth = auth,
                onUpdateSettings = viewModel::updateSettings,
                onSignIn = { nav.navigate(Routes.LOGIN) },
                onSignOut = viewModel::signOut,
                onFinish = {
                    viewModel.updateSettings(settings.copy(onboardingCompleted = true))
                    nav.navigate(Routes.HOME) {
                        popUpTo(Routes.WELCOME) { inclusive = true }
                    }
                },
            )
        }
        composable(Routes.HOME) {
            HomeScreen(
                rememberHomeData(
                    settings = settings,
                    state = home,
                    library = library,
                    auth = auth,
                    downloads = downloadsList,
                    downloadedTrackIds = downloadedTrackIds,
                    isOffline = !isOnline,
                    actions = HomeActions(
                        refresh = viewModel::refreshHome,
                        search = onOpenSearch,
                        play = { viewModel.play(it, "Home") },
                        openDetail = { id -> viewModel.openDetail(id); nav.navigate(Routes.detail(id)) },
                        editLayout = { nav.navigate(Routes.SETTINGS_HOME_LAYOUT) },
                        toggleLike = viewModel::toggleLiked,
                        playNext = if (canControlQueue) viewModel::playNext else null,
                        addToQueue = if (canControlQueue) viewModel::addToQueue else null,
                        addToPlaylist = { playlistPickerTrack = it },
                        share = viewModel::shareTrack,
                        openProfile = { nav.openTopLevel(Routes.SETTINGS) },
                        fetchSectionItems = viewModel::fetchHomeSectionItems,
                        playItem = viewModel::playItem,
                        playCollection = { id, title -> viewModel.playCollection(id, title) },
                        startMix = viewModel::startMix,
                    ),
                )
            )
        }
        composable(Routes.LIBRARY) {
            val playlists = library.savedPlaylists + localSnapshot.playlists.map { it.toPlaylist(localSnapshot) }
            LibraryScreen(
                library = library,
                filter = libraryFilter,
                onFilterChange = viewModel::selectLibraryFilter,
                downloads = downloadsList,
                downloadedTrackIds = downloadedTrackIds,
                downloadingTrackIds = downloadingTrackIds,
                totalBytesUsed = totalBytesUsed,
                onPlay = { viewModel.play(it, libraryFilter.sourceTitle()) },
                onPlayAll = { tracks, shuffle ->
                    if (shuffle) viewModel.shuffleAll(tracks, libraryFilter.sourceTitle())
                    else viewModel.playAll(tracks, contextTitle = libraryFilter.sourceTitle())
                },
                onPlayNext = if (canControlQueue) viewModel::playNext else null,
                onAddToQueue = if (canControlQueue) viewModel::addToQueue else null,
                onOpenDetail = { id -> viewModel.openDetail(id); nav.navigate(Routes.detail(id)) },
                onDownloadTrack = viewModel::downloadTrack.takeUnless { settings.homeSource == APPLE_MUSIC_SOURCE },
                onRemoveDownloadTrack = viewModel::removeDownload,
                onShare = viewModel::shareTrack,
                localLibrary = viewModel.localLibrary,
                localSnapshot = localSnapshot,
                localBusy = localBusy,
                onlineService = when {
                    appleLibraryActive -> "Apple Music"
                    auth is dev.sfg.orchard.mobile.auth.AuthState.SignedIn -> "YouTube Music"
                    else -> null
                },
                onCreateOnlinePlaylist = { title -> viewModel.createPlaylist(title, null) },
                tools = {
                    dev.sfg.orchard.mobile.ui.screens.LibraryListeningTools(
                        controller = viewModel.libraryTools,
                        playlists = playlists,
                    )
                },
            )
        }
        composable(Routes.LISTENING) {
            dev.sfg.orchard.mobile.ui.screens.ListeningStatsScreen(
                repository = viewModel.libraryTools.listening,
                onPlay = { viewModel.play(it, "Listening history") },
                onBack = { nav.popBackStack() },
            )
        }
        composable(Routes.DOWNLOADS) {
            dev.sfg.orchard.mobile.ui.screens.DownloadsScreen(
                downloads = downloadsList,
                totalBytesUsed = totalBytesUsed,
                onPlay = { viewModel.play(it, "Downloads") },
                onRemoveDownload = viewModel::removeDownload,
            )
        }
        composable(Routes.SETTINGS) {
            val playlists = library.savedPlaylists + localSnapshot.playlists.map { it.toPlaylist(localSnapshot) }
            SettingsScreen(
                onOpenStats = { nav.navigate(Routes.LISTENING) { launchSingleTop = true } },
                dataTools = { dev.sfg.orchard.mobile.ui.screens.LibraryTransferPanel(viewModel.libraryTools.transfer, playlists) },
                settings = settings,
                auth = auth,
                discordStatus = discordStatus,
                lastfmState = lastfmState,
                listenBrainzState = listenBrainzState,
                updateState = updateState,
                cacheSizeBytes = cacheSizeBytes,
                isClearingCache = isClearingCache,
                onClearCache = {
                    viewModel.clearCache { bytesCleared ->
                        val formatted = dev.sfg.orchard.mobile.settings.CacheManager.formatStorageSize(bytesCleared)
                        android.widget.Toast.makeText(context, "Cache cleared ($formatted freed)", android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
                downloadedBytes = totalBytesUsed,
                onDeleteAllDownloads = {
                    viewModel.removeAllDownloads()
                    android.widget.Toast.makeText(context, "Downloads deleted", android.widget.Toast.LENGTH_SHORT).show()
                },
                onRefreshCacheSize = viewModel::refreshCacheSize,
                onSettings = viewModel::updateSettings,
                onAutoplayEnabled = viewModel::setAutoplayEnabled,
                onSignIn = { nav.navigate(Routes.LOGIN) },
                onSwitchAccount = { nav.navigate(Routes.ACCOUNT_SWITCH) },
                onSignOut = viewModel::signOut,
                onConnectLastfm = { viewModel.connectLastfm(context) },
                onCompleteLastfm = viewModel::completeLastfmConnection,
                onDisconnectLastfm = viewModel::disconnectLastfm,
                onConnectListenBrainz = viewModel::connectListenBrainz,
                onDisconnectListenBrainz = viewModel::disconnectListenBrainz,
                onConnectSpotify = { nav.navigate(Routes.SPOTIFY_LOGIN) },
                qobuzStatus = qobuzStatus,
                onConnectQobuz = { nav.navigate(Routes.QOBUZ_TOKEN_LOGIN) },
                onConnectAppleMusic = { nav.navigate(Routes.APPLE_MUSIC_LOGIN) },
                onDisconnectQobuz = viewModel::disconnectQobuz,
                onQobuzEnabledChange = viewModel::setQobuzEnabled,
                onQobuzQualityChange = viewModel::setQobuzQuality,
                onWelcome = { nav.navigate(Routes.WELCOME) },
                onCheckForUpdates = viewModel::checkForUpdates,
                onInstallUpdate = viewModel::installUpdate,
                onHomeLayout = { nav.navigate(Routes.SETTINGS_HOME_LAYOUT) },
            )
        }
        composable(Routes.SETTINGS_HOME_LAYOUT) {
            SettingsHomeLayout(
                settings = settings,
                auth = auth,
                onSettings = viewModel::updateSettings,
                onBack = { nav.popBackStack() },
            )
        }
        composable(Routes.LOGIN) {
            NativeLoginScreen(
                auth = auth,
                onBegin = viewModel::beginSignIn,
                onSession = { cookie, visitorData, dataSyncId, accountIndex, avatarUrl ->
                    viewModel.completeSignIn(cookie, visitorData, dataSyncId, accountIndex, pageAvatarUrl = avatarUrl)
                },
                onCancel = viewModel::cancelSignIn,
                // Scoped to this entry so a repeated call cannot pop whatever
                // sent the user here. From Welcome that would be the whole back
                // stack, leaving an empty NavHost and a black screen.
                onComplete = { nav.popBackStack(Routes.LOGIN, inclusive = true) },
            )
        }
        composable(Routes.ACCOUNT_SWITCH) {
            NativeLoginScreen(
                auth = auth,
                onBegin = viewModel::beginSignIn,
                onSession = { cookie, visitorData, dataSyncId, accountIndex, avatarUrl ->
                    viewModel.completeSignIn(cookie, visitorData, dataSyncId, accountIndex, switchingAccount = true, pageAvatarUrl = avatarUrl)
                },
                onCancel = viewModel::cancelSignIn,
                onComplete = { nav.popBackStack(Routes.ACCOUNT_SWITCH, inclusive = true) },
                switchingAccount = true,
                initialSession = viewModel.youtubeSession(),
            )
        }
        composable(Routes.SPOTIFY_LOGIN) {
            dev.sfg.orchard.mobile.ui.screens.SpotifyLoginScreen(
                onSpdcCaptured = { spdc ->
                    viewModel.updateSettings(settings.copy(spotifySpdc = spdc))
                    nav.popBackStack()
                },
                onCancel = { nav.popBackStack() },
            )
        }
        composable(Routes.APPLE_MUSIC_LOGIN) {
            dev.sfg.orchard.mobile.ui.screens.AppleMusicLoginScreen(onDone = { nav.popBackStack() })
        }
        composable(Routes.QOBUZ_TOKEN_LOGIN) {
            dev.sfg.orchard.mobile.ui.screens.QobuzTokenLoginScreen(
                qobuz = OrchardGraph.from(context).qobuzResolver,
                onSuccess = { session ->
                    viewModel.connectQobuz(session.token, session.userId, session.appId, session.appSecret)
                    nav.popBackStack()
                },
                onCancel = { nav.popBackStack() },
            )
        }
        composable(
            route = Routes.DETAIL,
            arguments = listOf(navArgument("id") { type = androidx.navigation.NavType.StringType }),
        ) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            // A restored navigation stack may recreate this screen after the
            // process state holder has been lost; reload its actual route id.
            androidx.compose.runtime.LaunchedEffect(id) {
                val current = (detail as? LoadState.Content)?.value?.id
                if (id.isNotBlank() && current != id) viewModel.openDetail(id)
            }
            val isSaved = (detail as? LoadState.Content)?.value?.let { detailVal ->
                when (detailVal.kind) {
                    CatalogKind.ALBUM -> detailVal.saved ?: library.savedAlbums.any { it.id == detailVal.id }
                    CatalogKind.PLAYLIST -> detailVal.saved
                        ?: library.savedPlaylists.any { it.id.removePrefix("VL") == detailVal.id.removePrefix("VL") }
                    CatalogKind.ARTIST -> library.savedArtists.any { it.id == detailVal.id }
                    CatalogKind.TRACK -> false
                }
            } ?: false

            // The hero is square, so the wide asset crops far better than the 9:16 one the
            // full player wants; vertical is only a fallback when there is nothing else.
            val animatedArtworkUrl = if (settings.animatedArtwork) {
                detailArtwork?.let { it.videoUrl.ifBlank { it.videoUrlVertical } }.orEmpty()
            } else ""
            val heroArt = HeroArt(animatedUrl = animatedArtworkUrl)

            // Only artist pages swap in TheAudioDB's photograph; albums keep their cover, which
            // also drives the page palette.
            val portrait = artistImages?.portraitUrl.orEmpty()
            val shownDetail = (detail as? LoadState.Content)
                ?.takeIf { portrait.isNotBlank() && it.value.kind == CatalogKind.ARTIST }
                ?.let { LoadState.Content(it.value.copy(artworkUrl = portrait)) }
                ?: detail

            // A playlist on this phone also edits its songs, cover and name from the detail page.
            val localDetail = (detail as? LoadState.Content)?.value?.takeIf { dev.sfg.orchard.mobile.local.isLocalPlaylistId(it.id) }
            val localEdit = localDetail?.let { current ->
                dev.sfg.orchard.mobile.ui.screens.rememberLocalPlaylistEdit(
                    repository = viewModel.localLibrary,
                    playlistId = current.id,
                    hasCustomCover = localSnapshot.playlists.firstOrNull { it.id == current.id }?.coverPath?.isNotBlank() == true,
                    onDeleted = nav::popBackStack,
                )
            }

            // A station page holds its first songs; the queue keeps drawing from the station.
            val stationId = (shownDetail as? LoadState.Content)?.value?.id
                ?.takeIf { it.startsWith(QueueLauncher.APPLE_STATION_PREFIX) }.orEmpty()
            DetailScreen(
                state = shownDetail,
                localEdit = localEdit,
                onBack = nav::popBackStack,
                onPlayAll = { tracks, source -> viewModel.playAll(tracks, contextTitle = source, stationId = stationId) },
                onShuffle = { tracks, source -> viewModel.shuffleAll(tracks, source, stationId) },
                shuffleAvailable = canShuffle,
                onPlay = { track, source -> viewModel.play(track, source) },
                onPlayTrack = { tracks, index, source ->
                    viewModel.playAll(tracks, startIndex = index, contextTitle = source, stationId = stationId)
                },
                onPlayNext = if (canControlQueue) viewModel::playNext else null,
                onAddToQueue = if (canControlQueue) viewModel::addToQueue else null,
                onAddToPlaylist = { playlistPickerTrack = it },
                onRemoveFromPlaylist = viewModel::removeTrackFromCurrentPlaylist,
                onMovePlaylistTrack = viewModel::moveTrackInCurrentPlaylist,
                onSave = viewModel::saveDetail,
                onOpenDetail = { next -> viewModel.openDetail(next); nav.navigate(Routes.detail(next)) },
                isSaved = isSaved,
                downloadedTrackIds = downloadedTrackIds,
                downloadingTrackIds = downloadingTrackIds,
                onDownloadTrack = viewModel::downloadTrack.takeUnless { settings.homeSource == APPLE_MUSIC_SOURCE },
                onDownloadTracks = viewModel::downloadTracks.takeUnless { settings.homeSource == APPLE_MUSIC_SOURCE },
                onRemoveDownloadTrack = viewModel::removeDownload,
                onRemoveDownloadTracks = viewModel::removeDownloads,
                heroArt = heroArt,
                artistPortraitUrl = artistImages?.portraitUrl.orEmpty(),
                onShareTrack = viewModel::shareTrack,
                onShareCollection = viewModel::shareCollection,
                onFetchSectionItems = viewModel::fetchSectionItems,
                smartCrossfadeEnabled = settings.adaptiveMixEnabled && !LocalMaxActive.current,
                appleMusicMode = settings.homeSource == APPLE_MUSIC_SOURCE,
                onPlayBestMix = viewModel::playBestMix,
                isRefreshing = detailRefreshing,
                onRefresh = viewModel::refreshDetail,
            )
        }
    }

    playlistPickerTrack?.let { track ->
        PlaylistPickerSheet(
            track = track,
            playlists = viewModel.playlistChoices(track, library.savedPlaylists),
            onDismiss = { playlistPickerTrack = null },
            onSelect = { playlist ->
                playlistPickerTrack = null
                viewModel.addTrackToPlaylist(playlist.id, track)
            },
        )
    }
}
