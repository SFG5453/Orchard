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

package dev.sfg.orchard.mobile.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.sfg.orchard.mobile.model.AnimatedArtworkQuality
import dev.sfg.orchard.mobile.model.storedAudioQuality
import dev.sfg.orchard.mobile.model.ArtworkSource
import dev.sfg.orchard.mobile.model.EqualizerConfig
import dev.sfg.orchard.mobile.model.LyricTranslationLanguage
import dev.sfg.orchard.mobile.model.LyricTranslationQuality
import dev.sfg.orchard.mobile.model.LyricTranslationProvider
import dev.sfg.orchard.mobile.model.NonMusicSkipMode
import dev.sfg.orchard.mobile.model.OrchardSettings
import dev.sfg.orchard.mobile.model.BuiltInHomeSection
import dev.sfg.orchard.mobile.model.HomeSectionConfig
import dev.sfg.orchard.mobile.model.YOUTUBE_SOURCE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray

private val Context.orchardDataStore: DataStore<Preferences> by preferencesDataStore(name = "orchard_settings")

/** Transactional settings and bounded search history backed by DataStore. */
class SettingsRepository(context: Context, private val scope: CoroutineScope) {
    private val store = context.applicationContext.orchardDataStore
    // Lyrics lookups wait for saved preferences rather than using the UI's initial defaults.
    internal val loadedSettings = store.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map { values ->
            OrchardSettings(
                animatedArtwork = values[ANIMATED_ARTWORK] ?: true,
                animatedArtworkQuality = AnimatedArtworkQuality.fromStoredValue(values[ANIMATED_ARTWORK_QUALITY]),
                cellularAnimatedArtworkQuality = AnimatedArtworkQuality.fromStoredValue(values[CELLULAR_ANIMATED_ARTWORK_QUALITY]),
                artworkSourceOrder = decodeArtworkOrder(values[ARTWORK_SOURCE_ORDER]),
                sendYouTubeHistory = values[SEND_YOUTUBE_HISTORY] ?: true,
                youtubeLanguage = values[YOUTUBE_LANGUAGE] ?: "system",
                sendAppleMusicHistory = values[SEND_APPLE_MUSIC_HISTORY] ?: true,
                downloadAnimatedArtwork = values[DOWNLOAD_ANIMATED_ARTWORK] ?: false,
                downloadToSdCard = values[DOWNLOAD_TO_SD_CARD] ?: false,
                audioQuality = storedAudioQuality(values[AUDIO_QUALITY], values[APPLE_MUSIC_ATMOS] == true),
                cellularAudioQuality = storedAudioQuality(values[CELLULAR_AUDIO_QUALITY], values[APPLE_MUSIC_ATMOS] == true),
                useSystemColors = values[SYSTEM_COLORS] ?: false,
                animatedBackground = values[ANIMATED_BACKGROUND] ?: false,
                backdropSpeed = values[BACKDROP_SPEED] ?: OrchardSettings.DEFAULT_BACKDROP_SPEED,
                backdropIntensity = values[BACKDROP_INTENSITY] ?: OrchardSettings.DEFAULT_BACKDROP_INTENSITY,
                backdropSaturation = values[BACKDROP_SATURATION] ?: OrchardSettings.DEFAULT_BACKDROP_SATURATION,
                backdropBrightness = values[BACKDROP_BRIGHTNESS] ?: OrchardSettings.DEFAULT_BACKDROP_BRIGHTNESS,
                crossfadeEnabled = values[CROSSFADE_ENABLED] ?: false,
                crossfadeSeconds = values[CROSSFADE_SECONDS] ?: OrchardSettings.DEFAULT_CROSSFADE_SECONDS,
                smartCrossfade = values[SMART_CROSSFADE] ?: false,
                cacheSizeMb = values[CACHE_SIZE_MB] ?: OrchardSettings.DEFAULT_CACHE_SIZE_MB,
                artworkCacheSizeMb = values[ARTWORK_CACHE_SIZE_MB] ?: OrchardSettings.DEFAULT_ARTWORK_CACHE_SIZE_MB,
                onboardingCompleted = values[ONBOARDING_COMPLETED] ?: false,
                discordPresenceEnabled = values[DISCORD_PRESENCE_ENABLED] ?: true,
                showBitrate = values[SHOW_BITRATE] ?: false,
                spotifySpdc = values[SPOTIFY_SPDC] ?: "",
                spotifyCanvasEnabled = values[SPOTIFY_CANVAS_ENABLED] ?: true,
                volumeNormalizationEnabled = values[VOLUME_NORMALIZATION_ENABLED] ?: false,
                exponentialVolumeEnabled = values[EXPONENTIAL_VOLUME_ENABLED] ?: false,
                autoplayEnabled = values[AUTOPLAY_ENABLED] ?: true,
                slopAction = dev.sfg.orchard.mobile.playback.slop.SlopAction.entries
                    .firstOrNull { it.name == values[SLOP_ACTION] } ?: dev.sfg.orchard.mobile.playback.slop.SlopAction.MARK,
                slopAudioScan = values[SLOP_AUDIO_SCAN] ?: false,
                nonMusicSkip = runCatching { NonMusicSkipMode.valueOf(values[NON_MUSIC_SKIP].orEmpty()) }
                    .getOrDefault(NonMusicSkipMode.BUTTON),
                equalizerConfig = EqualizerConfig(
                    enabled = values[EQUALIZER_ENABLED] ?: false,
                    presetId = values[EQUALIZER_PRESET] ?: "flat",
                    gains = decodeFloatList(values[EQUALIZER_GAINS].orEmpty(), 10),
                    preampDb = values[EQUALIZER_PREAMP] ?: 0f,
                    bassBoost = values[EQUALIZER_BASS_BOOST] ?: 0f,
                ),
                playerGesturesEnabled = values[PLAYER_GESTURES_ENABLED] ?: true,
                lyricsFocusBlur = values[LYRICS_FOCUS_BLUR] ?: true,
                lyricsDistanceFade = values[LYRICS_DISTANCE_FADE] ?: true,
                lyricsStaggeredScroll = values[LYRICS_STAGGERED_SCROLL] ?: true,
                lyricsUnderTitle = values[LYRICS_UNDER_TITLE] ?: true,
                showSettingsTab = values[SHOW_SETTINGS_TAB] ?: false,
                homeSource = values[HOME_SOURCE] ?: YOUTUBE_SOURCE,
                homeLayoutOnline = decodeHomeLayout(values[HOME_LAYOUT_ONLINE], true),
                homeLayoutOffline = decodeHomeLayout(values[HOME_LAYOUT_OFFLINE], false),
                customDeviceName = values[CUSTOM_DEVICE_NAME] ?: "",
                betaChannelEnabled = values[BETA_CHANNEL_ENABLED] ?: false,
                videoMaxHeight = values[VIDEO_MAX_HEIGHT] ?: OrchardSettings.DEFAULT_VIDEO_MAX_HEIGHT,
                translateLyrics = values[TRANSLATE_LYRICS] ?: false,
                preferAppleTranslation = values[PREFER_APPLE_TRANSLATION] ?: false,
                lyricsProviders = decodeLyricsProviders(values[LYRICS_PROVIDERS]),
                lyricTranslationLanguage = LyricTranslationLanguage.entries
                    .firstOrNull { it.key == values[LYRIC_TRANSLATION_LANGUAGE] } ?: LyricTranslationLanguage.ENGLISH,
                lyricTranslationQuality = LyricTranslationQuality.entries
                    .firstOrNull { it.key == values[LYRIC_TRANSLATION_QUALITY] } ?: LyricTranslationQuality.STANDARD,
                lyricTranslationProvider = LyricTranslationProvider.entries
                    .firstOrNull { it.key == values[LYRIC_TRANSLATION_PROVIDER] } ?: LyricTranslationProvider.LOCAL,
                lyricTranslationModels = runCatching {
                    val json = org.json.JSONObject(values[LYRIC_TRANSLATION_MODELS].orEmpty())
                    json.keys().asSequence().associateWith { json.optString(it) }
                }.getOrDefault(emptyMap()),
                lyricTranslationEndpoint = values[LYRIC_TRANSLATION_ENDPOINT] ?: "",
            )
        }
    val settings: StateFlow<OrchardSettings> = loadedSettings
        .stateIn(scope, SharingStarted.Eagerly, OrchardSettings())

    val searchHistory: StateFlow<List<String>> = store.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map { decodeHistory(it[SEARCH_HISTORY].orEmpty()) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val portableBooleanKeys = listOf(
        ANIMATED_ARTWORK, SEND_YOUTUBE_HISTORY, SEND_APPLE_MUSIC_HISTORY, DOWNLOAD_ANIMATED_ARTWORK,
        DOWNLOAD_TO_SD_CARD, TRANSLATE_LYRICS, PREFER_APPLE_TRANSLATION, APPLE_MUSIC_ATMOS,
        SYSTEM_COLORS, ANIMATED_BACKGROUND, CROSSFADE_ENABLED, SMART_CROSSFADE,
        DISCORD_PRESENCE_ENABLED, SHOW_BITRATE, SPOTIFY_CANVAS_ENABLED, VOLUME_NORMALIZATION_ENABLED,
        EXPONENTIAL_VOLUME_ENABLED, AUTOPLAY_ENABLED, SLOP_AUDIO_SCAN, EQUALIZER_ENABLED,
        PLAYER_GESTURES_ENABLED, LYRICS_FOCUS_BLUR, LYRICS_DISTANCE_FADE, LYRICS_STAGGERED_SCROLL,
        LYRICS_UNDER_TITLE, SHOW_SETTINGS_TAB, BETA_CHANNEL_ENABLED,
    )
    private val portableIntKeys = listOf(
        VIDEO_MAX_HEIGHT, CROSSFADE_SECONDS, CACHE_SIZE_MB, ARTWORK_CACHE_SIZE_MB,
    )
    private val portableStringKeys = listOf(
        ANIMATED_ARTWORK_QUALITY, CELLULAR_ANIMATED_ARTWORK_QUALITY, ARTWORK_SOURCE_ORDER, HOME_SOURCE,
        YOUTUBE_LANGUAGE, AUDIO_QUALITY, CELLULAR_AUDIO_QUALITY, LYRICS_PROVIDERS,
        LYRIC_TRANSLATION_LANGUAGE, LYRIC_TRANSLATION_QUALITY, LYRIC_TRANSLATION_PROVIDER, NON_MUSIC_SKIP,
        SLOP_ACTION, SEARCH_HISTORY, EQUALIZER_PRESET, EQUALIZER_GAINS,
        HOME_LAYOUT_ONLINE, HOME_LAYOUT_OFFLINE,
    )
    private val portableFloatKeys = listOf(
        BACKDROP_SPEED, BACKDROP_INTENSITY, BACKDROP_SATURATION, BACKDROP_BRIGHTNESS,
        EQUALIZER_PREAMP, EQUALIZER_BASS_BOOST,
    )

    internal suspend fun exportPreferences(): org.json.JSONObject {
        val values = store.data.first().asMap()
        val portableKeys = portableBooleanKeys + portableIntKeys + portableStringKeys + portableFloatKeys
        return org.json.JSONObject().apply {
            portableKeys.forEach { key -> values[key]?.let { put(key.name, it) } }
        }
    }

    internal suspend fun importPreferences(data: org.json.JSONObject) {
        val booleans = portableBooleanKeys.filter { data.has(it.name) }.associateWith { data.getBoolean(it.name) }
        val integers = portableIntKeys.filter { data.has(it.name) }.associateWith { data.getInt(it.name) }
        val strings = portableStringKeys.filter { data.has(it.name) }.associateWith { data.getString(it.name) }
        val floats = portableFloatKeys.filter { data.has(it.name) }.associateWith { data.getDouble(it.name).toFloat() }
        store.edit { prefs ->
            booleans.forEach { (key, value) -> prefs[key] = value }
            integers.forEach { (key, value) -> prefs[key] = value }
            strings.forEach { (key, value) -> prefs[key] = value }
            floats.forEach { (key, value) -> if (value.isFinite()) prefs[key] = value }
        }
    }

    fun updateSettings(value: OrchardSettings) {
        scope.launch {
            store.edit {
                it[ANIMATED_ARTWORK] = value.animatedArtwork
                it[ANIMATED_ARTWORK_QUALITY] = value.animatedArtworkQuality.name
                it[CELLULAR_ANIMATED_ARTWORK_QUALITY] = value.cellularAnimatedArtworkQuality.name
                it[ARTWORK_SOURCE_ORDER] = value.artworkSourceOrder.joinToString(",") { source -> source.name }
                it[SEND_YOUTUBE_HISTORY] = value.sendYouTubeHistory
                it[YOUTUBE_LANGUAGE] = value.youtubeLanguage
                it[SEND_APPLE_MUSIC_HISTORY] = value.sendAppleMusicHistory
                it[DOWNLOAD_ANIMATED_ARTWORK] = value.downloadAnimatedArtwork
                it[DOWNLOAD_TO_SD_CARD] = value.downloadToSdCard
                it[AUDIO_QUALITY] = value.audioQuality.name
                it[CELLULAR_AUDIO_QUALITY] = value.cellularAudioQuality.name
                it.remove(APPLE_MUSIC_ATMOS)
                it[SYSTEM_COLORS] = value.useSystemColors
                it[ANIMATED_BACKGROUND] = value.animatedBackground
                it[BACKDROP_SPEED] = value.backdropSpeed
                it[BACKDROP_INTENSITY] = value.backdropIntensity
                it[BACKDROP_SATURATION] = value.backdropSaturation
                it[BACKDROP_BRIGHTNESS] = value.backdropBrightness
                it[CROSSFADE_ENABLED] = value.crossfadeEnabled
                it[CROSSFADE_SECONDS] = value.crossfadeSeconds
                it[SMART_CROSSFADE] = value.smartCrossfade
                it[CACHE_SIZE_MB] = value.cacheSizeMb
                it[ARTWORK_CACHE_SIZE_MB] = value.artworkCacheSizeMb
                it[ONBOARDING_COMPLETED] = value.onboardingCompleted
                it[DISCORD_PRESENCE_ENABLED] = value.discordPresenceEnabled
                it[SHOW_BITRATE] = value.showBitrate
                it[SPOTIFY_SPDC] = value.spotifySpdc
                it[SPOTIFY_CANVAS_ENABLED] = value.spotifyCanvasEnabled
                it[VOLUME_NORMALIZATION_ENABLED] = value.volumeNormalizationEnabled
                it[EXPONENTIAL_VOLUME_ENABLED] = value.exponentialVolumeEnabled
                it[AUTOPLAY_ENABLED] = value.autoplayEnabled
                it[NON_MUSIC_SKIP] = value.nonMusicSkip.name
                it[SLOP_ACTION] = value.slopAction.name
                it[SLOP_AUDIO_SCAN] = value.slopAudioScan
                it[EQUALIZER_ENABLED] = value.equalizerConfig.enabled
                it[EQUALIZER_PRESET] = value.equalizerConfig.presetId
                it[EQUALIZER_GAINS] = value.equalizerConfig.gains.joinToString(",")
                it[EQUALIZER_PREAMP] = value.equalizerConfig.preampDb
                it[EQUALIZER_BASS_BOOST] = value.equalizerConfig.bassBoost
                it[PLAYER_GESTURES_ENABLED] = value.playerGesturesEnabled
                it[LYRICS_FOCUS_BLUR] = value.lyricsFocusBlur
                it[LYRICS_DISTANCE_FADE] = value.lyricsDistanceFade
                it[LYRICS_STAGGERED_SCROLL] = value.lyricsStaggeredScroll
                it[LYRICS_UNDER_TITLE] = value.lyricsUnderTitle
                it[SHOW_SETTINGS_TAB] = value.showSettingsTab
                it[HOME_SOURCE] = value.homeSource
                it[HOME_LAYOUT_ONLINE] = encodeHomeLayout(value.homeLayoutOnline)
                it[HOME_LAYOUT_OFFLINE] = encodeHomeLayout(value.homeLayoutOffline)
                it[CUSTOM_DEVICE_NAME] = value.customDeviceName
                it[BETA_CHANNEL_ENABLED] = value.betaChannelEnabled
                it[VIDEO_MAX_HEIGHT] = value.videoMaxHeight
                it[TRANSLATE_LYRICS] = value.translateLyrics
                it[PREFER_APPLE_TRANSLATION] = value.preferAppleTranslation
                it[LYRICS_PROVIDERS] = encodeLyricsProviders(value.lyricsProviders)
                it[LYRIC_TRANSLATION_LANGUAGE] = value.lyricTranslationLanguage.key
                it[LYRIC_TRANSLATION_QUALITY] = value.lyricTranslationQuality.key
                it[LYRIC_TRANSLATION_PROVIDER] = value.lyricTranslationProvider.key
                it[LYRIC_TRANSLATION_MODELS] = org.json.JSONObject(value.lyricTranslationModels).toString()
                it[LYRIC_TRANSLATION_ENDPOINT] = value.lyricTranslationEndpoint
            }
        }
    }

    fun recordSearch(query: String) {
        val normalized = query.trim()
        if (normalized.isEmpty()) return
        scope.launch {
            store.edit { values ->
                val next = listOf(normalized) + decodeHistory(values[SEARCH_HISTORY].orEmpty())
                    .filterNot { it.equals(normalized, ignoreCase = true) }
                    .take(9)
                values[SEARCH_HISTORY] = JSONArray(next).toString()
            }
        }
    }

    fun clearSearchHistory() {
        scope.launch { store.edit { it.remove(SEARCH_HISTORY) } }
    }

    fun removeSearchHistoryItem(query: String) {
        val normalized = query.trim()
        if (normalized.isEmpty()) return
        scope.launch {
            store.edit { values ->
                val next = decodeSearchHistory(values[SEARCH_HISTORY].orEmpty())
                    .filterNot { it.equals(normalized, ignoreCase = true) }
                values[SEARCH_HISTORY] = JSONArray(next).toString()
            }
        }
    }

    private fun decodeHistory(value: String): List<String> = decodeSearchHistory(value)

    private fun decodeArtworkOrder(value: String?): List<ArtworkSource> =
        value.orEmpty().split(',').mapNotNull { name ->
            ArtworkSource.entries.firstOrNull { it.name == name }
        }.distinct().let { saved -> saved + ArtworkSource.entries.filterNot(saved::contains) }

    private fun decodeFloatList(value: String, expectedSize: Int): List<Float> {
        if (value.isBlank()) return List(expectedSize) { 0f }
        val parts = value.split(",")
        return List(expectedSize) { i -> parts.getOrNull(i)?.toFloatOrNull() ?: 0f }
    }

    private fun decodeHomeLayout(value: String?, online: Boolean): List<HomeSectionConfig> {
        if (value.isNullOrBlank()) {
            return if (online) OrchardSettings().homeLayoutOnline else OrchardSettings().homeLayoutOffline
        }
        return runCatching {
            val arr = JSONArray(value)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val sectionStr = obj.optString("section")
                    val enabled = obj.optBoolean("enabled", true)
                    runCatching { BuiltInHomeSection.valueOf(sectionStr) }.getOrNull()?.let { section ->
                        add(HomeSectionConfig(section, enabled))
                    }
                }
            }
        }.getOrDefault(if (online) OrchardSettings().homeLayoutOnline else OrchardSettings().homeLayoutOffline)
    }

    private fun encodeHomeLayout(layout: List<HomeSectionConfig>): String {
        val arr = JSONArray()
        layout.forEach { config ->
            val obj = org.json.JSONObject()
            obj.put("section", config.section.name)
            obj.put("enabled", config.enabled)
            arr.put(obj)
        }
        return arr.toString()
    }


    private companion object {
        val ANIMATED_ARTWORK = booleanPreferencesKey("animated_artwork")
        val ANIMATED_ARTWORK_QUALITY = stringPreferencesKey("animated_artwork_quality")
        val CELLULAR_ANIMATED_ARTWORK_QUALITY = stringPreferencesKey("cellular_animated_artwork_quality")
        val ARTWORK_SOURCE_ORDER = stringPreferencesKey("artwork_source_order")
        val HOME_SOURCE = stringPreferencesKey("home_source")
        val SEND_YOUTUBE_HISTORY = booleanPreferencesKey("send_youtube_history")
        val YOUTUBE_LANGUAGE = stringPreferencesKey("youtube_language")
        val SEND_APPLE_MUSIC_HISTORY = booleanPreferencesKey("send_apple_music_history")
        val DOWNLOAD_ANIMATED_ARTWORK = booleanPreferencesKey("download_animated_artwork")
        val DOWNLOAD_TO_SD_CARD = booleanPreferencesKey("download_to_sd_card")
        val AUDIO_QUALITY = stringPreferencesKey("audio_quality")
        val CELLULAR_AUDIO_QUALITY = stringPreferencesKey("cellular_audio_quality")
        val VIDEO_MAX_HEIGHT = intPreferencesKey("video_max_height")
        val TRANSLATE_LYRICS = booleanPreferencesKey("translate_lyrics")
        val PREFER_APPLE_TRANSLATION = booleanPreferencesKey("prefer_apple_translation")
        val LYRICS_PROVIDERS = stringPreferencesKey("lyrics_providers")
        val LYRIC_TRANSLATION_LANGUAGE = stringPreferencesKey("lyric_translation_language")
        val LYRIC_TRANSLATION_QUALITY = stringPreferencesKey("lyric_translation_quality")
        val LYRIC_TRANSLATION_PROVIDER = stringPreferencesKey("lyric_translation_provider")
        val LYRIC_TRANSLATION_MODELS = stringPreferencesKey("lyric_translation_models")
        val LYRIC_TRANSLATION_ENDPOINT = stringPreferencesKey("lyric_translation_endpoint")
        val APPLE_MUSIC_ATMOS = booleanPreferencesKey("apple_music_atmos")
        val SYSTEM_COLORS = booleanPreferencesKey("system_colors")
        val ANIMATED_BACKGROUND = booleanPreferencesKey("animated_background")
        val BACKDROP_SPEED = floatPreferencesKey("backdrop_speed")
        val BACKDROP_INTENSITY = floatPreferencesKey("backdrop_intensity")
        val BACKDROP_SATURATION = floatPreferencesKey("backdrop_saturation")
        val BACKDROP_BRIGHTNESS = floatPreferencesKey("backdrop_brightness")
        val CROSSFADE_ENABLED = booleanPreferencesKey("crossfade_enabled")
        val CROSSFADE_SECONDS = intPreferencesKey("crossfade_seconds")
        val SMART_CROSSFADE = booleanPreferencesKey("smart_crossfade")
        val CACHE_SIZE_MB = intPreferencesKey("cache_size_mb")
        val ARTWORK_CACHE_SIZE_MB = intPreferencesKey("artwork_cache_size_mb")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val DISCORD_PRESENCE_ENABLED = booleanPreferencesKey("discord_presence_enabled")
        val SHOW_BITRATE = booleanPreferencesKey("show_bitrate")
        val SPOTIFY_SPDC = stringPreferencesKey("spotify_spdc")
        val SPOTIFY_CANVAS_ENABLED = booleanPreferencesKey("spotify_canvas_enabled")
        val VOLUME_NORMALIZATION_ENABLED = booleanPreferencesKey("volume_normalization_enabled")
        val EXPONENTIAL_VOLUME_ENABLED = booleanPreferencesKey("exponential_volume_enabled")
        val AUTOPLAY_ENABLED = booleanPreferencesKey("autoplay_enabled")
        val NON_MUSIC_SKIP = stringPreferencesKey("non_music_skip")
        val SLOP_ACTION = stringPreferencesKey("slop_action")
        val SLOP_AUDIO_SCAN = booleanPreferencesKey("slop_audio_scan")
        val SEARCH_HISTORY = stringPreferencesKey("search_history")
        val EQUALIZER_ENABLED = booleanPreferencesKey("equalizer_enabled")
        val EQUALIZER_PRESET = stringPreferencesKey("equalizer_preset")
        val EQUALIZER_GAINS = stringPreferencesKey("equalizer_gains")
        val EQUALIZER_PREAMP = floatPreferencesKey("equalizer_preamp")
        val EQUALIZER_BASS_BOOST = floatPreferencesKey("equalizer_bass_boost")
        val PLAYER_GESTURES_ENABLED = booleanPreferencesKey("player_gestures_enabled")
        val LYRICS_FOCUS_BLUR = booleanPreferencesKey("lyrics_focus_blur")
        val LYRICS_DISTANCE_FADE = booleanPreferencesKey("lyrics_distance_fade")
        val LYRICS_STAGGERED_SCROLL = booleanPreferencesKey("lyrics_staggered_scroll")
        val LYRICS_UNDER_TITLE = booleanPreferencesKey("lyrics_under_title")
        val SHOW_SETTINGS_TAB = booleanPreferencesKey("show_settings_tab")
        val HOME_LAYOUT_ONLINE = stringPreferencesKey("home_layout_online")
        val HOME_LAYOUT_OFFLINE = stringPreferencesKey("home_layout_offline")
        val CUSTOM_DEVICE_NAME = stringPreferencesKey("custom_device_name")
        val BETA_CHANNEL_ENABLED = booleanPreferencesKey("beta_channel_enabled")
    }
}

internal fun decodeSearchHistory(value: String): List<String> = runCatching {
    val values = JSONArray(value)
    buildList {
        for (index in 0 until values.length()) values.optString(index).takeIf(String::isNotBlank)?.let(::add)
    }
}.getOrDefault(emptyList())
