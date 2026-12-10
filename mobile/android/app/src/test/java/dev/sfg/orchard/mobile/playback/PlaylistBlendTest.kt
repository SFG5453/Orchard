package dev.sfg.orchard.mobile.playback

import dev.sfg.orchard.mobile.model.Track
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class PlaylistBlendTest {
    private fun track(id: String) = Track(id, id, "Artist")

    @Test fun mixInterleavesPlaylistsAndIncludesEverySong() {
        val a = (1..10).map { track("a$it") }
        val b = (1..3).map { track("b$it") }
        val mix = QueueEditor.blendPlaylists(listOf(a, b), random = Random(7))
        assertEquals(13, mix.size)
        assertEquals((a + b).toSet(), mix.toSet())
        assertTrue(mix.take(6).filterIndexed { i, _ -> i % 2 == 1 }.all { it.id.startsWith("b") })
    }

    @Test fun deduplicationIsOptionalAndInvalidRowsNeverPlay() {
        val a = track("a")
        val sources = listOf(listOf(a, track("")), listOf(a, track("b")))
        assertEquals(2, QueueEditor.blendPlaylists(sources, true, Random(3)).size)
        assertEquals(3, QueueEditor.blendPlaylists(sources, false, Random(3)).size)
    }

    @Test fun movingAnotherRowKeepsTheExactRepeatedOccurrenceCurrent() {
        val a = track("a")
        val selected = a.copy(title = "Selected occurrence")
        val result = QueueEditor.move(listOf(a, track("b"), selected, track("c")), 2, 1, 3)
        assertEquals(1, result.currentIndex)
        assertEquals(selected, result.tracks[result.currentIndex])
    }

    @Test fun shuffleKeepsTheExactRepeatedOccurrenceCurrent() {
        val selected = track("a").copy(title = "Selected occurrence")
        val result = QueueEditor.shuffleQueue(listOf(track("a"), track("b"), selected), 2, Random(2))
        assertEquals(selected, result.tracks[result.currentIndex])
    }

    @Test fun replacingQueueKeepsSelectedDuplicateAndInvalidRowsDoNotShiftIt() {
        val a = track("a")
        val selected = a.copy(title = "Selected occurrence")
        val result = QueueEditor.replaceAndPlay(listOf(a, track(""), selected, track("b")), 2)
        assertEquals(1, result.currentIndex)
        assertEquals(selected, result.tracks[result.currentIndex])
    }

    @Test fun shuffleUpcomingPreservesHistoryPositionAndSong() {
        val queue = (1..100).map { track("$it") }
        val result = QueueEditor.shuffleUpcoming(queue, 50, Random(4))
        assertEquals(queue.take(51), result.tracks.take(51))
        assertEquals(queue.drop(51).toSet(), result.tracks.drop(51).toSet())
        assertEquals(50, result.currentIndex)
    }
}
