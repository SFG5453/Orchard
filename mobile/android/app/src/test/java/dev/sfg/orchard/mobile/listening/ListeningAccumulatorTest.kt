package dev.sfg.orchard.mobile.listening

import org.junit.Assert.*
import org.junit.Test

class ListeningAccumulatorTest {
    @Test fun pausesAndBufferingDoNotCount() {
        val clock = ListeningAccumulator()
        clock.sample(0, true)
        clock.sample(12_000, false)
        clock.sample(100_000, false)
        clock.sample(200_000, true)
        assertEquals(17_000L, clock.sample(205_000, false))
    }

    @Test fun repeatedCallbacksDoNotDoubleCount() {
        val clock = ListeningAccumulator()
        clock.sample(1_000, true)
        repeat(20) { clock.sample(2_000, true) }
        assertEquals(2_000L, clock.sample(3_000, false))
    }

    @Test fun elapsedListeningIsIndependentOfSeekPosition() {
        val clock = ListeningAccumulator()
        clock.sample(0, true)
        // The source can seek from 0 to 180 seconds; only three elapsed seconds count.
        assertEquals(3_000L, clock.sample(3_000, true))
    }

    @Test fun clockCannotAccumulateNegativeTime() {
        val clock = ListeningAccumulator()
        clock.sample(10_000, true)
        assertEquals(0L, clock.sample(9_000, false))
    }

    @Test fun repeatedSkipsRankBelowCompletedSongs() {
        val skipped = SongListeningStats("skip", 30_000, 10, 0, 10, 0)
        val completed = SongListeningStats("complete", 1_800_000, 10, 10, 0, 0)
        assertTrue(ListeningPreference.score(completed, 86_400_000) > ListeningPreference.score(skipped, 86_400_000))
        assertTrue(ListeningPreference.score(null, 86_400_000) > ListeningPreference.score(skipped, 86_400_000))
    }

    @Test fun recentlyPlayedSongsGetCooldown() {
        val song = SongListeningStats("a", 1_800_000, 10, 10, 0, 86_400_000)
        assertTrue(ListeningPreference.score(song, 86_400_000) < ListeningPreference.score(song, 172_800_000))
    }
}
