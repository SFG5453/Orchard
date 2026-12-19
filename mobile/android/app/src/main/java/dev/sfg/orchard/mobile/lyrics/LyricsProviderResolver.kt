/*
 * Copyright (C) 2026 SFG545
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package dev.sfg.orchard.mobile.lyrics

import dev.sfg.orchard.mobile.model.LyricLine
import dev.sfg.orchard.mobile.model.LyricsProvider
import dev.sfg.orchard.mobile.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class ProvidedLyrics(val lines: List<LyricLine>, val provider: LyricsProvider? = null)

internal class LyricsProviderResolver(
    private val fetch: suspend (Track, LyricsProvider) -> List<LyricLine>,
) {
    private data class Key(
        val id: String, val title: String, val artist: String, val album: String,
        val durationMs: Long, val provider: LyricsProvider,
    )
    private val cache = object : LinkedHashMap<Key, List<LyricLine>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, List<LyricLine>>?): Boolean = size > 160
    }

    suspend fun resolve(track: Track, providers: List<LyricsProvider>): ProvidedLyrics {
        val ordered = providers.distinct()
        var plainFallback: ProvidedLyrics? = null
        for (provider in ordered) {
            currentCoroutineContext().ensureActive()
            val key = Key(track.id, track.title, track.artist, track.album, track.durationMs, provider)
            val cached = synchronized(cache) { cache[key] }
            val lines = cached ?: try {
                fetch(track, provider)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            currentCoroutineContext().ensureActive()
            if (lines.isNotEmpty()) {
                if (cached == null) synchronized(cache) { cache[key] = lines }
                val synced = lines.any { it.startMs != null }
                if (synced || ordered.size == 1) return ProvidedLyrics(lines, provider)
                if (plainFallback == null) plainFallback = ProvidedLyrics(lines, provider)
            }
        }
        return plainFallback ?: ProvidedLyrics(emptyList())
    }
}
