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

package dev.sfg.orchard.mobile.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.media3.common.Player
import dev.sfg.orchard.mobile.OrchardGraph
import dev.sfg.orchard.mobile.playback.MediaItemMapper
import dev.sfg.orchard.mobile.playback.sourceDurationMs
import dev.sfg.orchard.mobile.playback.sourcePositionMs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** One conflated writer prevents stale artwork renders from queuing behind player events. */
object OrchardWidgetUpdater {
    private data class Request(val context: Context, val state: OrchardWidgetState?)
    private val requests = Channel<Request>(Channel.CONFLATED)
    private var worker: Job? = null
    private var lastState: OrchardWidgetState? = null
    private var presenceCheckedAt = 0L
    private var widgetsPresent = false

    fun onPlayerChanged(context: Context, player: Player, forcePaused: Boolean = false) {
        val app = context.applicationContext
        if (!hasWidgets(app)) return
        val graph = OrchardGraph.from(app)
        val current = player.currentMediaItem?.let(MediaItemMapper::toTrack)
        val state = OrchardWidgetState(
            currentTrack = current,
            recentlyPlayed = graph.library.library.value.recentlyPlayed.take(4),
            isPlaying = player.isPlaying && !forcePaused,
            positionMs = player.sourcePositionMs(),
            durationMs = player.sourceDurationMs(),
        )
        val previous = lastState
        if (previous != null && previous.copy(positionMs = state.positionMs) == state &&
            previous.positionMs / 5_000 == state.positionMs / 5_000) return
        lastState = state
        submit(Request(app, state))
    }

    fun requestRender(context: Context) {
        presenceCheckedAt = 0
        submit(Request(context.applicationContext, lastState))
    }

    @Synchronized
    private fun submit(request: Request) {
        if (worker?.isActive != true) {
            worker = OrchardGraph.from(request.context).applicationScope.launch(Dispatchers.IO) {
                for (next in requests) {
                    try {
                        val store = OrchardWidgetStateStore(next.context)
                        val state = next.state ?: store.load()
                        if (next.state != null) store.save(state)
                        OrchardWidgetRenderer.updateAll(next.context, state, OrchardGraph.from(next.context).http)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (error: Exception) { android.util.Log.w("OrchardWidgets", "Could not render widget", error) }
                }
            }
        }
        requests.trySend(request)
    }

    private fun hasWidgets(context: Context): Boolean {
        val time = android.os.SystemClock.elapsedRealtime()
        if (presenceCheckedAt != 0L && time - presenceCheckedAt < 30_000) return widgetsPresent
        val manager = AppWidgetManager.getInstance(context)
        widgetsPresent = listOf(OrchardPlayerWidgetProvider::class.java, OrchardRecentWidgetProvider::class.java).any {
            manager.getAppWidgetIds(ComponentName(context, it)).isNotEmpty()
        }
        presenceCheckedAt = time
        return widgetsPresent
    }
}
