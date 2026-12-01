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

package dev.sfg.orchard.mobile

import android.content.Context
import dev.sfg.orchard.mobile.model.AudioQuality
import dev.sfg.orchard.mobile.model.atmosQualityAvailable
import dev.sfg.orchard.mobile.model.audioQualityForNetwork
import dev.sfg.orchard.mobile.playback.apple.AppleAtmosCapability
import kotlinx.coroutines.flow.stateIn
import dev.sfg.orchard.mobile.artwork.ArtistImageRepository
import dev.sfg.orchard.mobile.artwork.ArtworkRepository
import dev.sfg.orchard.mobile.auth.NativeYouTubeAuthRepository
import dev.sfg.orchard.mobile.auth.SecureYouTubeSessionStore
import dev.sfg.orchard.mobile.catalog.CatalogRepository
import dev.sfg.orchard.mobile.catalog.VideoVersionResolver
import dev.sfg.orchard.mobile.catalog.PlaylistActions
import dev.sfg.orchard.mobile.home.HomeFeeds
import dev.sfg.orchard.mobile.home.YouTubeHomeSource
import dev.sfg.orchard.mobile.connect.ConnectRepository
import dev.sfg.orchard.mobile.library.LibraryCache
import dev.sfg.orchard.mobile.library.LibraryRepository
import dev.sfg.orchard.mobile.lyrics.LyricsRepository
import dev.sfg.orchard.mobile.lastfm.LastfmRepository
import dev.sfg.orchard.mobile.listenbrainz.ListenBrainzRepository
import dev.sfg.orchard.mobile.settings.SettingsRepository
import dev.sfg.orchard.mobile.download.DownloadManager
import dev.sfg.orchard.mobile.playback.YouTubeStreamResolver
import dev.sfg.orchard.mobile.playback.smart.BestMixFeatureStore
import dev.sfg.orchard.mobile.songlinks.SongLinksRepository
import dev.sfg.orchard.mobile.youtube.YouTubeProvider
import dev.sfg.orchard.mobile.youtube.providerJson
import dev.sfg.orchard.mobile.youtube.text
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Explicit process graph; presentation code receives repositories, not Android
 * singletons or transport objects. The graph owns only application-lifetime work.
 */
class OrchardGraph(context: Context) {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val playerPlaylists by lazy { dev.sfg.orchard.mobile.library.PlayerPlaylistActions(context.applicationContext, this) }
    val listening = dev.sfg.orchard.mobile.listening.ListeningRepository(context, applicationScope)
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
    private val providerAsset = { name: String ->
        runCatching { context.assets.open("providers/$name").use { it.readBytes() } }.getOrNull()
    }
    val settings = SettingsRepository(context, applicationScope)
    /** The desktop YouTube provider in QuickJS: catalog, library, lyrics and stream URLs. */
    val youtube = YouTubeProvider(http, context.cacheDir, language = {
        dev.sfg.orchard.mobile.youtube.effectiveYouTubeLanguage(settings.loadedSettings.first().youtubeLanguage)
    }, bundle = providerAsset)
    val auth = NativeYouTubeAuthRepository(
        store = SecureYouTubeSessionStore(context),
        scope = applicationScope,
        profileLoader = { session ->
            val profile = youtube.invoke("account.profile", JSONObject().put("session", session.providerJson()))
            profile.text("name") to profile.text("avatarUrl")
        },
        switchValidator = { session ->
            youtube.invokeArray("catalog.playlists", JSONObject().put("session", session.providerJson()))
        },
    )
    init {
        applicationScope.launch(Dispatchers.IO) {
            settings.loadedSettings.collect { values ->
                dev.sfg.orchard.mobile.download.AnimatedArtworkCache.setLimit(context, values.artworkCacheSizeBytes)
            }
        }
    }
    val bestMixFeatures = BestMixFeatureStore(context)
    val mixEvidence by lazy { dev.sfg.orchard.mobile.playback.smart.MixEvidenceStore(context) }
    val slopVerdicts by lazy { dev.sfg.orchard.mobile.playback.slop.SlopVerdicts(context) }
    val networkMonitor = dev.sfg.orchard.mobile.network.NetworkMonitor(context)
    val spotifyCanvas = dev.sfg.orchard.mobile.spotify.SpotifyCanvasRepository(context, http, settings)
    val artwork = ArtworkRepository(
        http,
        spotifyCanvas,
        sourceOrder = { settings.settings.value.artworkSourceOrder },
        appleSignedIn = { appleMusic.signedIn() },
        appleArtwork = { track, album -> appleMusic.artwork(track, album) },
    )
    val downloads = DownloadManager(
        context = context,
        http = http,
        scope = applicationScope,
        streams = { streams },
        artworkResolver = artwork::artwork,
        downloadAnimatedArtworkProvider = { settings.settings.value.downloadAnimatedArtwork },
        useSdCardProvider = { settings.settings.value.downloadToSdCard },
    )
    val artistImages = ArtistImageRepository(http)
    /** Shared by playback and downloads, so both reuse one URL cache and one player. */
    val streams: YouTubeStreamResolver by lazy {
        YouTubeStreamResolver(youtube, auth, ::audioQuality, { downloads })
    }
    val catalog = CatalogRepository(youtube, auth)
    internal val appleMusic = dev.sfg.orchard.mobile.applemusic.AppleMusicCatalog(context, http, providerAsset)
    internal val catalogRouter = dev.sfg.orchard.mobile.catalog.CatalogRouter(catalog, appleMusic) {
        settings.settings.value.homeSource
    }
    val homeFeeds = HomeFeeds(listOf(YouTubeHomeSource(catalog),
        dev.sfg.orchard.mobile.home.AppleMusicHomeSource(appleMusic))) { settings.settings.value.homeSource }
    val playlistActions = PlaylistActions(youtube, auth)
    val videoVersions = VideoVersionResolver(catalog) { track ->
        val apple = settings.settings.value.homeSource == dev.sfg.orchard.mobile.model.APPLE_MUSIC_SOURCE
        if (!apple || !dev.sfg.orchard.mobile.catalog.isAppleMusicId(track.id) || !appleMusic.signedIn()) null
        else appleMusic.musicVideo(track.id).ifBlank { null }
    }
    val library = LibraryRepository(LibraryCache(context), catalog, applicationScope)
    val playlistCache = dev.sfg.orchard.mobile.catalog.PlaylistPageCache(context)
    val lyrics = LyricsRepository(http, appleLyrics = appleMusic::lyrics, appleTranslation = appleMusic::lyricsTranslation) { videoId ->
        youtube.invoke("lyrics.youtube", JSONObject().put("session", auth.session().providerJson()).put("videoId", videoId))
            .text("text")
    }
    /** Lyrics in English, courtesy of a 20 MB model that has never heard a song in its life. */
    val lyricTranslation = dev.sfg.orchard.mobile.lyrics.translation.LyricTranslator(
        context, http, settings.settings, applicationScope, lyrics::appleTranslation,
    )
    /** Songs and playlists kept on this phone; no account or network needed. */
    val localLibrary = dev.sfg.orchard.mobile.local.LocalLibraryRepository(context, applicationScope, notify = { postWarning(it) })
    val songLinks = SongLinksRepository()
    val lastfm = LastfmRepository(context, http, applicationScope)
    val rejectedTallArt = dev.sfg.orchard.mobile.artwork.RejectedTallArtwork(context)
    val listenBrainz = ListenBrainzRepository(context, http, applicationScope)

    /**
     * The transition the playback service has planned, or null when there is none.
     *
     * Held on the graph rather than sent through the media session because both live in this
     * process: the session carries what a remote controller needs, and a planned-but-not-started
     * transition is not that. A Connect target simply leaves this null, which is correct; the
     * marker describes local playback.
     */
    /**
     * Clear hook for the active playback service's [StreamCache].
     * Null before the playback service starts or after it is destroyed.
     */
    @Volatile
    var onClearStreamCache: (() -> Unit)? = null



    val transitionMarker = kotlinx.coroutines.flow.MutableStateFlow<dev.sfg.orchard.mobile.model.TransitionMarker?>(null)
    val warningEvent = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 16)
    val activeBitrate = kotlinx.coroutines.flow.MutableStateFlow(0)
    val activeTrackIsQobuz = kotlinx.coroutines.flow.MutableStateFlow(false)
    val activeStreamDetail = kotlinx.coroutines.flow.MutableStateFlow(dev.sfg.orchard.mobile.model.StreamDetail())
    val qobuzTiers = dev.sfg.orchard.mobile.qobuz.QobuzTierMemory(context)
    val qobuz = dev.sfg.orchard.mobile.qobuz.QobuzRepository(context, applicationScope)
    val qobuzResolver = dev.sfg.orchard.mobile.qobuz.QobuzResolver(qobuz, http, providerAsset)

    /** The tier for the current network: cellular on metered connections, otherwise the Wi-Fi tier. */
    fun audioQuality(s: dev.sfg.orchard.mobile.model.OrchardSettings = settings.settings.value): AudioQuality =
        s.audioQualityForNetwork(networkMonitor.isMetered.value)

    fun atmosEnabled(): Boolean = audioQuality() == AudioQuality.ATMOS &&
        atmosQualityAvailable(settings.settings.value.homeSource, appleMusic.signedIn(), AppleAtmosCapability.decoderAvailable)

    /** Active Qobuz playback leaves adaptive mix and the equalizer off. */
    val maxActive: kotlinx.coroutines.flow.StateFlow<Boolean> by lazy {
        kotlinx.coroutines.flow.combine(settings.settings, qobuz.status, connect.state, networkMonitor.isMetered) { s, _, _, _ ->
            audioQuality(s) == AudioQuality.MAX && qobuzResolver.isAvailable()
        }.stateIn(
            applicationScope,
            kotlinx.coroutines.flow.SharingStarted.Eagerly,
            audioQuality() == AudioQuality.MAX && qobuzResolver.isAvailable(),
        )
    }

    /** Names where MAX audio comes from; cached streams and bytes from another source must not be reused. */
    /** [streamVariant] for the song behind a stable stream URI. */
    fun streamVariant(uri: android.net.Uri): String =
        sourceCacheVariant(dev.sfg.orchard.mobile.playback.MediaItemMapper.sourceId(uri), appleMusicStandard(audioQuality()), ::streamVariant)

    fun streamVariant(): String {
        val quality = audioQuality()
        val qobuzEnabled = quality == AudioQuality.MAX && qobuzResolver.isAvailable()
        return audioCacheVariant(quality, qobuzEnabled, qobuz.status.value.quality.id)
    }

    val discordPresence = dev.sfg.orchard.mobile.discord.DiscordPresenceCoordinator(
        context = context,
        songLinks = songLinks,
        artistImages = artistImages,
        catalog = catalog,
        scope = applicationScope,
    )

    /** Replaces [library] on screen while Apple Music is the music source; after [warningEvent], which it posts to. */
    internal val appleLibrary = dev.sfg.orchard.mobile.library.AppleLibraryRepository(
        appleMusic,
        kotlinx.coroutines.flow.combine(settings.settings, appleMusic.connection) { values, apple ->
            values.homeSource == dev.sfg.orchard.mobile.model.APPLE_MUSIC_SOURCE && apple.connected
        },
        applicationScope,
    ) { postWarning(it) }
    internal val likes = dev.sfg.orchard.mobile.library.TrackLikes(library, appleLibrary, playlistActions)

    fun postWarning(message: String) {
        warningEvent.tryEmit(message)
    }

    val updates = UpdateManager(context) { settings.settings.value.betaChannelEnabled }
    val releaseNotes = ReleaseNotesPrompt(context, settings, applicationScope)

    /** Orchard Connect; declared last because it reads the player, providers and settings above. */
    val connect = ConnectRepository(context, applicationScope, this)

    init {
        applicationScope.launch { auth.restore() }
        updates.checkForUpdates()
    }

    companion object {
        fun from(context: Context): OrchardGraph =
            (context.applicationContext as OrchardApplication).graph
    }
}
