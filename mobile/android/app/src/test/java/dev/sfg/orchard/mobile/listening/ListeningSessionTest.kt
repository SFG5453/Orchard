package dev.sfg.orchard.mobile.listening

import dev.sfg.orchard.mobile.model.Track
import org.junit.Assert.*
import org.junit.Test

class ListeningSessionTest {
    private fun session(listened: Long, duration: Long = 180_000, finished: Boolean = true) =
        ListeningSession("session", Track("song", "Song", "Artist"), 0, listened, duration, finished)

    @Test fun completionRequiresEightyPercentOfActualListening() {
        assertFalse(session(143_999).completed)
        assertTrue(session(144_000).completed)
    }

    @Test fun unknownDurationDoesNotFabricateCompletion() {
        assertFalse(session(1_000_000, duration = 0).completed)
    }

    @Test fun pauseIsNotAnEarlySkip() {
        assertFalse(session(1_000, finished = false).skipped)
        assertTrue(session(1_000, finished = true).skipped)
    }

    @Test fun shortSongsUseProportionalSkipThreshold() {
        assertTrue(session(2_999, duration = 12_000).skipped)
        assertFalse(session(3_000, duration = 12_000).skipped)
    }

    @Test fun completedSongIsNeverASkip() {
        val completed = session(8_000, duration = 10_000)
        assertTrue(completed.completed)
        assertFalse(completed.skipped)
    }

    @Test fun longPartialListenIsNeitherCompletedNorEarlySkip() {
        val partial = session(90_000)
        assertFalse(partial.completed)
        assertFalse(partial.skipped)
    }
}
