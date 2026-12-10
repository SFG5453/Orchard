package dev.sfg.orchard.mobile.listening

import dev.sfg.orchard.mobile.model.Track

data class ListeningSession(
    val id: String,
    val track: Track,
    val startedAt: Long,
    val listenedMs: Long,
    val durationMs: Long,
    val finished: Boolean,
) {
    val completed: Boolean get() = durationMs > 0 && listenedMs >= durationMs * 0.8
    val skipped: Boolean get() = finished && !completed && listenedMs < minOf(30_000L, durationMs.takeIf { it > 0 }?.div(4) ?: 30_000L)
}

data class ListeningSummary(val listenedMs: Long = 0, val plays: Int = 0, val completions: Int = 0)
data class ListeningHistoryRow(val rowId: Long, val session: ListeningSession)
data class ListeningTopSong(val track: Track, val listenedMs: Long, val plays: Int)
