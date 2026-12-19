/*
 * Copyright (C) 2026 SFG545
 *
 * This file is part of Orchard.
 *
 * Orchard is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Affero General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option) any
 * later version.
 *
 * Orchard is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU Affero General Public License for more
 * details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Orchard. If not, see <https://www.gnu.org/licenses/>.
 */

package dev.sfg.orchard.mobile.app

import android.os.SystemClock
import dev.sfg.orchard.mobile.catalog.PlaylistActions
import dev.sfg.orchard.mobile.catalog.PlaylistTarget
import dev.sfg.orchard.mobile.model.BrowseDetail
import dev.sfg.orchard.mobile.model.CatalogKind
import dev.sfg.orchard.mobile.model.Track

internal class PlaylistMembershipOverrides(
    private val ttlMs: Long = 60_000L,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
) {
    data class Entry(val containsTrack: Boolean, val updatedAtMs: Long, val track: Track? = null)

    private val entries = mutableMapOf<Pair<String, String>, Entry>()

    private fun normalize(playlistId: String): String =
        if (PlaylistActions.isLikedMusicPlaylist(playlistId)) "LM" else playlistId.removePrefix("VL")

    private fun prune(now: Long = nowMs()) {
        val cutoff = now - ttlMs
        entries.entries.removeAll { it.value.updatedAtMs < cutoff }
    }

    fun record(
        playlistId: String,
        videoIds: Collection<String>,
        containsTrack: Boolean,
        track: Track? = null,
    ): Map<Pair<String, String>, Entry?> {
        val now = nowMs()
        prune(now)
        val norm = normalize(playlistId)
        if (norm.isBlank()) return emptyMap()
        val previous = linkedMapOf<Pair<String, String>, Entry?>()
        for (vid in videoIds) {
            if (vid.isBlank()) continue
            val entryKey = norm to vid
            previous[entryKey] = entries[entryKey]
            entries[entryKey] = Entry(containsTrack, now, if (containsTrack) track else null)
        }
        return previous
    }

    fun rollback(previous: Map<Pair<String, String>, Entry?>) {
        for ((entryKey, prior) in previous) {
            if (prior == null) entries.remove(entryKey) else entries[entryKey] = prior
        }
    }

    fun hasRecentRemoval(playlistId: String, videoIds: Collection<String>): Boolean {
        prune()
        val norm = normalize(playlistId)
        return videoIds.any { vid ->
            vid.isNotBlank() && entries[norm to vid]?.containsTrack == false
        }
    }

    fun overrideFor(playlistId: String, videoIds: Collection<String>): Boolean? {
        prune()
        val norm = normalize(playlistId)
        var best: Entry? = null
        for (vid in videoIds) {
            if (vid.isBlank()) continue
            val candidate = entries[norm to vid] ?: continue
            if (best == null || candidate.updatedAtMs > best.updatedAtMs) best = candidate
        }
        return best?.containsTrack
    }

    fun apply(targets: List<PlaylistTarget>, fallbackTrackId: String): List<PlaylistTarget> {
        prune()
        if (entries.isEmpty()) return targets
        return targets.map { target ->
            val override = overrideFor(target.id, listOf(target.videoId, fallbackTrackId))
            if (override == null || override == target.containsTrack) target else target.copy(containsTrack = override)
        }
    }

    fun applyToDetail(detail: BrowseDetail): BrowseDetail {
        if (detail.kind != CatalogKind.PLAYLIST) return detail
        prune()
        val norm = normalize(detail.id)
        if (norm.isBlank() || entries.isEmpty()) return detail
        val removed = entries.filter { (k, v) -> k.first == norm && !v.containsTrack }.keys.mapTo(mutableSetOf()) { it.second }
        val added = entries.filter { (k, v) -> k.first == norm && v.containsTrack && v.track != null }.values
            .mapNotNull { it.track }.distinctBy { it.id }
        if (removed.isEmpty() && added.isEmpty()) return detail
        val filtered = detail.tracks.filterNot { it.id in removed }
        val existingIds = filtered.mapTo(mutableSetOf()) { it.id }
        val extras = added.filter { it.id !in existingIds }
        return if (filtered.size == detail.tracks.size && extras.isEmpty()) detail else detail.copy(tracks = filtered + extras)
    }

    fun clear() = entries.clear()
}
