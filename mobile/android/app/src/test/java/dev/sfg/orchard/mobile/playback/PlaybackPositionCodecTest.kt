package dev.sfg.orchard.mobile.playback

import org.junit.Assert.*
import org.junit.Test

class PlaybackPositionCodecTest {
    @Test fun smallPositionCheckpointRestoresOnlyItsOwnQueueGeneration() {
        val state = RestoredPlayback(positionMs = 100)
        val checkpoint = PlaybackPositionCodec.encode("queue-b", 24_000)
        assertEquals(24_000L, PlaybackPositionCodec.restore(state, "queue-b", checkpoint).positionMs)
        assertEquals(100L, PlaybackPositionCodec.restore(state, "queue-c", checkpoint).positionMs)
    }

    @Test fun legacySnapshotsAndMissingCheckpointsKeepTheirSavedPosition() {
        val state = RestoredPlayback(positionMs = 200)
        assertEquals(state, PlaybackPositionCodec.restore(state, "", PlaybackPositionCodec.encode("", 1)))
        assertEquals(state, PlaybackPositionCodec.restore(state, "b", null))
    }

    @Test fun negativePositionCannotBeRestored() {
        val checkpoint = PlaybackPositionCodec.encode("queue", -500)
        assertEquals(0L, PlaybackPositionCodec.restore(RestoredPlayback(), "queue", checkpoint).positionMs)
    }
}
