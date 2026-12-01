package dev.sfg.orchard.mobile.listening

import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import dev.sfg.orchard.mobile.playback.MediaItemMapper
import dev.sfg.orchard.mobile.playback.sourceDurationMs
import java.util.UUID

@UnstableApi
internal class ListeningTracker(
    private val repository: ListeningRepository,
    private val handler: Handler,
    private val source: () -> Player?,
) : AutoCloseable {
    private var session: ListeningSession? = null
    private var clock = ListeningAccumulator()
    private var observed: Player? = null
    private var savedAt = 0L
    private var savedMs = -1L
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { sample() }
        override fun onMediaItemTransition(item: androidx.media3.common.MediaItem?, reason: Int) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT || reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) {
                finish()
            }
            sample()
        }
    }
    private val ticker = object : Runnable {
        override fun run() { sample() }
    }

    fun start() { sample() }
    fun refresh() { sample() }

    private fun sample() {
        val now = SystemClock.elapsedRealtime()
        val player = source()
        handler.removeCallbacks(ticker)
        if (player?.isPlaying == true) handler.postDelayed(ticker, 1_000)
        if (observed !== player) {
            observed?.removeListener(listener)
            observed = player
            player?.addListener(listener)
        }
        val item = player?.currentMediaItem
        if (session?.track?.id != item?.mediaId) finish()
        if (session == null && item != null && player.isPlaying) {
            session = ListeningSession(UUID.randomUUID().toString(), MediaItemMapper.toTrack(item), System.currentTimeMillis(), 0, player.sourceDurationMs(), false)
            clock = ListeningAccumulator()
            savedAt = now
            savedMs = -1
        }
        val value = session ?: return
        val elapsed = clock.sample(now, player?.isPlaying == true)
        session = value.copy(listenedMs = elapsed, durationMs = player?.sourceDurationMs()?.takeIf { it > 0 } ?: value.durationMs)
        if ((now - savedAt >= 15_000 || player?.isPlaying != true) && elapsed != savedMs) {
            repository.checkpoint(session!!)
            savedAt = now
            savedMs = elapsed
        }
    }

    private fun finish() {
        val value = session ?: return
        repository.checkpoint(value.copy(listenedMs = clock.sample(SystemClock.elapsedRealtime(), false), finished = true))
        session = null
        clock = ListeningAccumulator()
    }

    override fun close() {
        handler.removeCallbacks(ticker)
        observed?.removeListener(listener)
        finish()
    }
}
