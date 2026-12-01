package dev.sfg.orchard.mobile.playback

import androidx.media3.common.Player
import androidx.media3.common.Timeline
import dev.sfg.orchard.mobile.model.Track

internal class PlaybackQueueCache {
    private var owner: Player? = null
    private var timeline: Timeline? = null
    private var tracks: List<Track> = emptyList()

    fun read(source: Player): List<Track> {
        val current = source.currentTimeline
        if (owner === source && timeline === current && tracks.size == source.mediaItemCount) return tracks
        owner = source
        timeline = current
        tracks = (0 until source.mediaItemCount).map { MediaItemMapper.toTrack(source.getMediaItemAt(it)) }
        return tracks
    }
}
