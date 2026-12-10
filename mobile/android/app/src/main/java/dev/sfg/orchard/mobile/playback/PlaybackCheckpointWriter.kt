package dev.sfg.orchard.mobile.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/** Coalesce position checkpoints and prevent a queued save from overwriting final state. */
internal class PlaybackCheckpointWriter(scope: CoroutineScope, private val store: PlaybackStateStore) {
    private data class Checkpoint(val sequence: Long, val state: RestoredPlayback)
    private val queue = Channel<Checkpoint>(Channel.CONFLATED)
    private val sequence = AtomicLong()
    private val lock = Any()
    private var written = 0L

    init { scope.launch(Dispatchers.IO) { for (checkpoint in queue) write(checkpoint) } }

    fun save(state: RestoredPlayback) { queue.trySend(Checkpoint(sequence.incrementAndGet(), state)) }
    fun saveNow(state: RestoredPlayback) { write(Checkpoint(sequence.incrementAndGet(), state)) }

    private fun write(checkpoint: Checkpoint) = synchronized(lock) {
        if (checkpoint.sequence > written) {
            store.save(checkpoint.state)
            written = checkpoint.sequence
        }
    }
}
