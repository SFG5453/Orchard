package dev.sfg.orchard.mobile.app

import dev.sfg.orchard.mobile.artwork.TrackArtwork
import dev.sfg.orchard.mobile.model.Track
import org.junit.Assert.*
import org.junit.Test

class QueueArtworkProjectionTest {
    @Test fun progressTicksReuseTheSameEnrichedQueue() {
        val queue = (0..999).map { Track(it.toString(), "Song", "Artist") }
        val projection = QueueArtworkProjection()
        val artwork = TrackArtwork("5", "cover")
        val first = projection.project(queue, artwork)
        repeat(100) { assertSame(first, projection.project(queue, artwork.copy())) }
        assertEquals("cover", first[5].artworkUrl)
    }

    @Test fun queueAndArtworkChangesInvalidateTheProjection() {
        val queue = listOf(Track("a", "Song", "Artist"))
        val projection = QueueArtworkProjection()
        val first = projection.project(queue, TrackArtwork("a", "first"))
        val second = projection.project(queue, TrackArtwork("a", "second"))
        assertNotSame(first, second)
        assertEquals("second", second.single().artworkUrl)
        assertEquals("Song 2", projection.project(listOf(queue.single().copy(title = "Song 2")), null).single().title)
    }
}
