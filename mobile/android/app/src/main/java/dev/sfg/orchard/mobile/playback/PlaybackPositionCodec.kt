package dev.sfg.orchard.mobile.playback

import org.json.JSONObject

internal object PlaybackPositionCodec {
    fun encode(generation: String, positionMs: Long) = JSONObject()
        .put("generation", generation).put("positionMs", positionMs.coerceAtLeast(0))

    fun restore(state: RestoredPlayback, generation: String, saved: JSONObject?): RestoredPlayback {
        if (generation.isBlank() || saved?.optString("generation") != generation) return state
        return state.copy(positionMs = saved.optLong("positionMs", state.positionMs).coerceAtLeast(0))
    }
}
