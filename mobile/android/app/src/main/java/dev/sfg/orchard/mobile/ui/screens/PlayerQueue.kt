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

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import dev.sfg.orchard.mobile.ui.motion.riseIn
import dev.sfg.orchard.mobile.ui.scroll.OrchardLazyColumn as LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.sfg.orchard.mobile.model.PlaybackSnapshot
import dev.sfg.orchard.mobile.model.RepeatMode

/**
 * The queue as a mode of the player rather than a destination: the transport below stays put and
 * the list takes the space the artwork was using, so reordering never loses sight of what is
 * playing. Styled for the artwork backdrop, so everything here is white-on-translucent.
 */
@Composable
fun PlayerQueuePanel(
    playback: PlaybackSnapshot,
    editable: Boolean,
    onPlayIndex: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onClearUpcoming: () -> Unit,
    modifier: Modifier = Modifier,
    onShuffleUpcoming: (() -> Unit)? = null,
    onShuffle: (() -> Unit)? = null,
    onRepeat: (() -> Unit)? = null,
    autoplayEnabled: Boolean = true,
    autoplayLoading: Boolean = false,
    autoplayError: String = "",
    onAutoplayEnabled: ((Boolean) -> Unit)? = null,
    smartCrossfade: Boolean = false,
    onBestMixUpcoming: ((onProgress: (String) -> Unit, onComplete: () -> Unit) -> Unit)? = null,
    sleepTimerRemainingSeconds: Long = 0L,
    sleepTimerEndOfTrack: Boolean = false,
    onSleepTimer: () -> Unit = {},
    /** Off where a separate control surface already carries shuffle, repeat, sleep and autoplay. */
    showModes: Boolean = true,
) {
    val history = playback.history.takeLast(4)
    val historyStart = playback.currentIndex - history.size
    val upcomingStart = if (playback.currentIndex in playback.queue.indices) playback.currentIndex + 1 else 0
    val upcomingFirstListIndex =
        (if (showModes) 1 else 0) +
        (if (history.isNotEmpty()) 1 + history.size else 0) +
        1
    val upcomingKeys = remember(playback.upcoming) { upcomingItemKeys(playback.upcoming) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = remember { 0 },
    )
    val dragState = rememberQueueDragState(
        listState = listState,
        enabled = editable,
        upcomingFirstListIndex = upcomingFirstListIndex,
        upcomingStart = upcomingStart,
        upcomingCount = playback.upcoming.size,
        onMove = onMove,
    )
    LaunchedEffect(playback.currentIndex, playback.upcoming) {
        dragState.cancel()
    }
    if (playback.queue.isEmpty()) {
        Box(modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                if (showModes) {
                    QueueTopControls(
                        shuffle = playback.shuffle,
                        repeatMode = playback.repeatMode,
                        onShuffle = onShuffle?.takeIf { editable },
                        onRepeat = onRepeat?.takeIf { editable },
                        autoplayEnabled = autoplayEnabled,
                        autoplayLoading = autoplayLoading,
                        autoplayError = autoplayError,
                        onAutoplayEnabled = onAutoplayEnabled,
                        sleepTimerRemainingSeconds = sleepTimerRemainingSeconds,
                        sleepTimerEndOfTrack = sleepTimerEndOfTrack,
                        onSleepTimer = onSleepTimer,
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    QueueNotice("Queue is empty", "Play an album, playlist, or song to get started.")
                }
            }
        }
        return
    }
    Box(modifier.fillMaxSize().queueDragReorder(dragState)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            userScrollEnabled = !dragState.isDragging,
        ) {
            if (showModes) {
                item {
                    QueueTopControls(
                        shuffle = playback.shuffle,
                        repeatMode = playback.repeatMode,
                        onShuffle = onShuffle?.takeIf { editable },
                        onRepeat = onRepeat?.takeIf { editable },
                        autoplayEnabled = autoplayEnabled,
                        autoplayLoading = autoplayLoading,
                        autoplayError = autoplayError,
                        onAutoplayEnabled = onAutoplayEnabled,
                        sleepTimerRemainingSeconds = sleepTimerRemainingSeconds,
                        sleepTimerEndOfTrack = sleepTimerEndOfTrack,
                        onSleepTimer = onSleepTimer,
                    )
                }
            }
            if (history.isNotEmpty()) {
                item { QueueSectionHeader("Played") }
                itemsIndexed(history, key = { index, track -> "history:$index:${track.id}" }) { offset, track ->
                    val index = historyStart + offset
                    QueueTrackRow(
                        track = track, index = index, upcomingOffset = -1, upcomingCount = 0,
                        editable = false, isHistory = true,
                        onPlay = { onPlayIndex(index) }, onRemove = onRemove, onMove = onMove,
                        modifier = Modifier.riseIn(offset, cascadeOnScroll = true),
                    )
                }
            }
            item {
                QueueSectionHeader(
                    title = "Playing next",
                    trailing = if (playback.upcoming.isNotEmpty() && editable) {
                        {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (smartCrossfade && playback.upcoming.size > 1 && onBestMixUpcoming != null) {
                                    QueueBestMixButton(onBestMixUpcoming)
                                    Spacer(Modifier.width(4.dp))
                                }
                                if (playback.upcoming.size > 1 && onShuffleUpcoming != null && onShuffle == null) {
                                    QueueShuffleButton(onShuffleUpcoming)
                                    Spacer(Modifier.width(4.dp))
                                }
                                QueueClearButton(onClearUpcoming)
                            }
                        }
                    } else {
                        null
                    },
                )
            }
            if (playback.upcoming.isEmpty()) {
                item { QueueNotice("End of the queue", "Add more music from Search or Library.") }
            }
            itemsIndexed(playback.upcoming, key = { index, _ -> upcomingKeys[index] }) { offset, track ->
                val index = upcomingStart + offset
                val isDragged = dragState.draggedOffset == offset
                val animatedDisplacement by animateFloatAsState(
                    targetValue = rowDisplacementPx(
                        upcomingOffset = offset,
                        fromOffset = dragState.draggedOffset,
                        targetOffset = dragState.targetOffset,
                        draggedHeightPx = dragState.draggedHeightPx,
                    ),
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "queueRowShift",
                )
                QueueTrackRow(
                    track = track, index = index,
                    upcomingOffset = offset, upcomingCount = playback.upcoming.size,
                    editable = editable, isHistory = false,
                    onPlay = { onPlayIndex(index) }, onRemove = onRemove, onMove = onMove,
                    modifier = Modifier
                        .riseIn(offset, cascadeOnScroll = true)
                        .graphicsLayer {
                            translationY = if (dragState.isDragging) animatedDisplacement else 0f
                            alpha = if (isDragged) 0f else 1f
                        },
                )
            }
        }
        if (dragState.isDragging) {
            val draggedTrack = playback.upcoming.getOrNull(dragState.draggedOffset)
            if (draggedTrack != null) {
                QueueFloatingRow(
                    track = draggedTrack,
                    canRemove = editable,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .zIndex(10f)
                        .graphicsLayer {
                            translationY = dragState.floatingTopPx
                            scaleX = 1.02f
                            scaleY = 1.02f
                        },
                )
            }
        }
    }
}

/** Tiles for the queue's standing modes: shuffle and repeat, then sleep timer and autoplay. */
@Composable
fun QueueTopControls(
    shuffle: Boolean,
    repeatMode: RepeatMode,
    onShuffle: (() -> Unit)?,
    onRepeat: (() -> Unit)?,
    autoplayEnabled: Boolean,
    autoplayLoading: Boolean,
    autoplayError: String,
    onAutoplayEnabled: ((Boolean) -> Unit)?,
    sleepTimerRemainingSeconds: Long,
    sleepTimerEndOfTrack: Boolean,
    onSleepTimer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sleepActive = sleepTimerRemainingSeconds > 0 || sleepTimerEndOfTrack
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (onShuffle != null && onRepeat != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QueueModeTile(
                    icon = Icons.Rounded.Shuffle,
                    title = "Shuffle",
                    status = if (shuffle) "On" else "Off",
                    active = shuffle,
                    tint = ShuffleTint,
                    onClick = onShuffle,
                    modifier = Modifier.weight(1f),
                )
                QueueModeTile(
                    icon = if (repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    title = "Repeat",
                    status = when (repeatMode) {
                        RepeatMode.OFF -> "Off"
                        RepeatMode.ALL -> "All"
                        RepeatMode.ONE -> "One"
                    },
                    active = repeatMode != RepeatMode.OFF,
                    tint = RepeatTint,
                    onClick = onRepeat,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QueueModeTile(
                icon = Icons.Rounded.Bedtime,
                title = "Sleep timer",
                status = when {
                    sleepTimerEndOfTrack -> "End of track"
                    sleepTimerRemainingSeconds > 0 -> "${(sleepTimerRemainingSeconds + 59) / 60} min left"
                    else -> "Off"
                },
                active = sleepActive,
                tint = SleepTint,
                onClick = onSleepTimer,
                modifier = Modifier.weight(1f),
            )
            if (onAutoplayEnabled != null) {
                QueueModeTile(
                    icon = Icons.Rounded.AllInclusive,
                    title = "Autoplay",
                    status = when {
                        !autoplayEnabled -> "Off"
                        autoplayLoading -> "Finding songs…"
                        autoplayError.isNotBlank() -> autoplayError
                        else -> "On"
                    },
                    active = autoplayEnabled,
                    tint = AutoplayTint,
                    onClick = { onAutoplayEnabled(!autoplayEnabled) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun QueueModeTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    status: String,
    active: Boolean,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        color = Color.White.copy(alpha = if (active) 0.16f else 0.07f),
        shape = RoundedCornerShape(20.dp),
        modifier = modifier.height(76.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(if (active) tint.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.10f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (active) tint else Color.White.copy(alpha = 0.6f),
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                )
                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (active) tint else Color.White.copy(alpha = 0.55f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val SleepTint = Color(0xFFCE93D8)
private val AutoplayTint = Color(0xFF80DEEA)
private val ShuffleTint = Color(0xFFA5D6A7)
private val RepeatTint = Color(0xFFFFCC80)
