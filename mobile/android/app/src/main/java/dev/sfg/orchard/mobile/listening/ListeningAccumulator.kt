package dev.sfg.orchard.mobile.listening

/** Measures elapsed playback time independently of seeks and playback speed. */
internal class ListeningAccumulator {
    var listenedMs: Long = 0
        private set
    private var sampledAt: Long? = null
    private var playing = false

    fun sample(nowMs: Long, isPlaying: Boolean): Long {
        sampledAt?.let { if (playing) listenedMs += (nowMs - it).coerceAtLeast(0) }
        sampledAt = nowMs
        playing = isPlaying
        return listenedMs
    }
}

data class SongListeningStats(
    val trackId: String,
    val listenedMs: Long,
    val plays: Int,
    val completions: Int,
    val skips: Int,
    val lastPlayedAt: Long,
)

internal object ListeningPreference {
    fun score(stats: SongListeningStats?, nowMs: Long): Double {
        if (stats == null || stats.plays == 0) return 0.25
        val confidence = stats.plays.toDouble() / (stats.plays + 4)
        val completion = stats.completions.toDouble() / stats.plays
        val skips = stats.skips.toDouble() / stats.plays
        val engagement = kotlin.math.ln(1.0 + stats.listenedMs / 60_000.0).coerceAtMost(5.0) / 5.0
        val hours = ((nowMs - stats.lastPlayedAt).coerceAtLeast(0)) / 3_600_000.0
        val recentPenalty = if (hours < 6) (1 - hours / 6) * 1.5 else 0.0
        return confidence * (completion + engagement - skips * 2) - recentPenalty
    }
}
