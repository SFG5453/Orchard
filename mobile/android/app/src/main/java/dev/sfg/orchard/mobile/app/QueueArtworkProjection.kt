package dev.sfg.orchard.mobile.app

import dev.sfg.orchard.mobile.artwork.TrackArtwork
import dev.sfg.orchard.mobile.model.Track

/** Reuse the artwork-enriched queue across progress-only emissions. */
internal class QueueArtworkProjection {
    private var input: List<Track>? = null
    private var artwork: TrackArtwork? = null
    private var result: List<Track> = emptyList()

    fun project(queue: List<Track>, next: TrackArtwork?): List<Track> {
        if (input === queue && artwork == next) return result
        input = queue
        artwork = next
        result = queue.withArtwork(next)
        return result
    }
}
