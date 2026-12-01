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

package dev.sfg.orchard.mobile.ui.screens

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.sfg.orchard.mobile.model.Track
import kotlinx.coroutines.isActive

private val DragHandleZoneWidth = 58.dp
private val DeleteZoneEndWidth = 94.dp
private val AutoScrollEdgeZone = 64.dp
private val AutoScrollMaxStep = 18.dp

internal data class VisibleQueueSlot(
    val upcomingOffset: Int,
    val topPx: Float,
    val heightPx: Float,
) {
    val centerPx: Float get() = topPx + heightPx / 2f
}

/** Unique, occurrence-stable keys for upcoming rows so duplicate tracks stay distinct on reorder. */
internal fun upcomingItemKeys(tracks: List<Track>): List<String> {
    val seen = HashMap<String, Int>(tracks.size)
    return tracks.map { track ->
        val count = seen[track.id] ?: 0
        seen[track.id] = count + 1
        "upcoming:${track.id}:$count"
    }
}

internal fun computeTargetOffset(
    fromOffset: Int,
    dragCenterY: Float,
    visibleSlots: List<VisibleQueueSlot>,
    itemCount: Int,
    fallbackTarget: Int,
): Int {
    if (itemCount <= 1 || visibleSlots.isEmpty()) {
        return fallbackTarget.coerceIn(0, (itemCount - 1).coerceAtLeast(0))
    }
    val first = visibleSlots.first()
    val last = visibleSlots.last()
    if (dragCenterY <= first.centerPx) return first.upcomingOffset.coerceIn(0, itemCount - 1)
    if (dragCenterY >= last.centerPx) return last.upcomingOffset.coerceIn(0, itemCount - 1)
    var target = fromOffset.coerceIn(first.upcomingOffset, last.upcomingOffset)
    for (slot in visibleSlots) {
        if (slot.upcomingOffset == fromOffset) continue
        if (slot.upcomingOffset > fromOffset && dragCenterY >= slot.centerPx) {
            target = maxOf(target, slot.upcomingOffset)
        } else if (slot.upcomingOffset < fromOffset && dragCenterY <= slot.centerPx) {
            target = minOf(target, slot.upcomingOffset)
        }
    }
    return target.coerceIn(0, itemCount - 1)
}

internal fun rowDisplacementPx(
    upcomingOffset: Int,
    fromOffset: Int,
    targetOffset: Int,
    draggedHeightPx: Float,
): Float = when {
    fromOffset < 0 || targetOffset < 0 || upcomingOffset == fromOffset -> 0f
    fromOffset < targetOffset && upcomingOffset in (fromOffset + 1)..targetOffset -> -draggedHeightPx
    targetOffset < fromOffset && upcomingOffset in targetOffset until fromOffset -> draggedHeightPx
    else -> 0f
}

internal fun autoScrollDeltaPx(
    pointerY: Float,
    viewportHeightPx: Float,
    edgeZonePx: Float,
    maxStepPx: Float,
): Float {
    if (viewportHeightPx <= 0f || edgeZonePx <= 0f) return 0f
    return when {
        pointerY < edgeZonePx -> {
            val factor = ((edgeZonePx - pointerY) / edgeZonePx).coerceIn(0f, 1f)
            -maxStepPx * factor
        }
        pointerY > viewportHeightPx - edgeZonePx -> {
            val factor = ((pointerY - (viewportHeightPx - edgeZonePx)) / edgeZonePx).coerceIn(0f, 1f)
            maxStepPx * factor
        }
        else -> 0f
    }
}

@Stable
internal class QueueDragState(
    private val listState: LazyListState,
    private val haptic: HapticFeedback,
) {
    var enabled: Boolean = false
    var upcomingFirstListIndex: Int = 0
    var upcomingStart: Int = 0
    var upcomingCount: Int = 0
    var onMove: (Int, Int) -> Unit = { _, _ -> }

    var draggedOffset by mutableIntStateOf(-1)
        private set
    var targetOffset by mutableIntStateOf(-1)
        private set
    var draggedHeightPx by mutableFloatStateOf(0f)
        private set
    var floatingTopPx by mutableFloatStateOf(0f)
        private set
    var pointerY by mutableFloatStateOf(0f)
        private set
    var viewportHeightPx by mutableFloatStateOf(0f)
        private set

    private var grabOffsetInRowPx: Float = 0f

    val isDragging: Boolean get() = draggedOffset >= 0
    val canDrag: Boolean get() = enabled && upcomingCount > 1

    fun visibleUpcomingSlots(): List<VisibleQueueSlot> {
        if (upcomingCount <= 0) return emptyList()
        val layout = listState.layoutInfo
        val viewportStart = layout.viewportStartOffset
        return layout.visibleItemsInfo.mapNotNull { info ->
            val offset = info.index - upcomingFirstListIndex
            if (offset !in 0 until upcomingCount) return@mapNotNull null
            VisibleQueueSlot(
                upcomingOffset = offset,
                topPx = (info.offset - viewportStart).toFloat(),
                heightPx = info.size.toFloat(),
            )
        }
    }

    fun findSlotAt(yPx: Float): VisibleQueueSlot? =
        visibleUpcomingSlots().firstOrNull { yPx >= it.topPx && yPx <= it.topPx + it.heightPx }

    fun startDrag(slot: VisibleQueueSlot, startY: Float, viewportHeight: Float) {
        draggedOffset = slot.upcomingOffset
        targetOffset = slot.upcomingOffset
        draggedHeightPx = slot.heightPx
        grabOffsetInRowPx = (startY - slot.topPx).coerceIn(0f, slot.heightPx)
        viewportHeightPx = viewportHeight
        pointerY = startY
        updateFloatingPosition(startY, viewportHeight)
    }

    fun updateDrag(currentY: Float, viewportHeight: Float) {
        if (!isDragging) return
        pointerY = currentY
        viewportHeightPx = viewportHeight
        updateFloatingPosition(currentY, viewportHeight)
        refreshTarget()
    }

    fun refreshTarget() {
        if (!isDragging) return
        val next = computeTargetOffset(
            fromOffset = draggedOffset,
            dragCenterY = floatingTopPx + draggedHeightPx / 2f,
            visibleSlots = visibleUpcomingSlots(),
            itemCount = upcomingCount,
            fallbackTarget = targetOffset,
        )
        if (next != targetOffset) {
            targetOffset = next
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun canAutoScrollUp(edgeZonePx: Float): Boolean {
        val first = visibleUpcomingSlots().firstOrNull() ?: return true
        return !(first.upcomingOffset == 0 && first.topPx >= edgeZonePx)
    }

    fun finishDrag() {
        val from = draggedOffset
        val to = targetOffset
        cancel()
        if (from in 0 until upcomingCount && to in 0 until upcomingCount && from != to) {
            onMove(upcomingStart + from, upcomingStart + to)
        }
    }

    fun cancel() {
        draggedOffset = -1
        targetOffset = -1
        draggedHeightPx = 0f
        floatingTopPx = 0f
    }

    private fun updateFloatingPosition(currentY: Float, viewportHeight: Float) {
        val maxTop = (viewportHeight - draggedHeightPx).coerceAtLeast(0f)
        floatingTopPx = (currentY - grabOffsetInRowPx).coerceIn(0f, maxTop)
    }
}

@Composable
internal fun rememberQueueDragState(
    listState: LazyListState,
    enabled: Boolean,
    upcomingFirstListIndex: Int,
    upcomingStart: Int,
    upcomingCount: Int,
    onMove: (Int, Int) -> Unit,
): QueueDragState {
    val haptic = LocalHapticFeedback.current
    val state = remember(listState, haptic) { QueueDragState(listState, haptic) }
    state.enabled = enabled
    state.upcomingFirstListIndex = upcomingFirstListIndex
    state.upcomingStart = upcomingStart
    state.upcomingCount = upcomingCount
    state.onMove = onMove

    val density = LocalDensity.current
    LaunchedEffect(state.isDragging) {
        if (!state.isDragging) return@LaunchedEffect
        val edgeZonePx = with(density) { AutoScrollEdgeZone.toPx() }
        val maxStepPx = with(density) { AutoScrollMaxStep.toPx() }
        while (isActive && state.isDragging) {
            withFrameMillis { }
            if (!state.isDragging) break
            val delta = autoScrollDeltaPx(
                pointerY = state.pointerY,
                viewportHeightPx = state.viewportHeightPx,
                edgeZonePx = edgeZonePx,
                maxStepPx = maxStepPx,
            )
            if (delta < 0f && !state.canAutoScrollUp(edgeZonePx)) continue
            if (delta != 0f) {
                val scrolled = listState.scrollBy(delta)
                if (scrolled != 0f) state.refreshTarget()
            }
        }
    }
    return state
}

@Composable
internal fun Modifier.queueDragReorder(state: QueueDragState): Modifier {
    val haptic = LocalHapticFeedback.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return pointerInput(state, isRtl) {
        val handleZonePx = DragHandleZoneWidth.toPx()
        val deleteZoneEndPx = DeleteZoneEndWidth.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!state.canDrag) return@awaitEachGesture
            val initialSlot = state.findSlotAt(down.position.y) ?: return@awaitEachGesture
            val distanceFromEnd = if (isRtl) down.position.x else size.width - down.position.x
            if (distanceFromEnd in 0f..handleZonePx) {
                down.consume()
                state.startDrag(initialSlot, down.position.y, size.height.toFloat())
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                trackActiveDrag(down.id, state)
                return@awaitEachGesture
            }
            if (distanceFromEnd <= deleteZoneEndPx) return@awaitEachGesture
            val slop = viewConfiguration.touchSlop
            val aborted = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                        ?: return@withTimeoutOrNull true
                    if (change.changedToUp() || !change.pressed || change.isConsumed || event.changes.size > 1 ||
                        (change.position - down.position).getDistance() > slop
                    ) return@withTimeoutOrNull true
                }
                @Suppress("UNREACHABLE_CODE")
                false
            }
            if (aborted == null && state.canDrag) {
                val activeSlot = state.findSlotAt(down.position.y) ?: return@awaitEachGesture
                state.startDrag(activeSlot, down.position.y, size.height.toFloat())
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                trackActiveDrag(down.id, state)
            }
        }
    }
}

private suspend fun AwaitPointerEventScope.trackActiveDrag(
    pointerId: PointerId,
    state: QueueDragState,
) {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.firstOrNull { it.id == pointerId }
        if (change == null) {
            state.cancel()
            return
        }
        change.consume()
        if (!change.pressed || change.changedToUp()) {
            state.finishDrag()
            return
        }
        if (state.isDragging) {
            state.updateDrag(change.position.y, size.height.toFloat())
        }
    }
}
