package dev.sfg.orchard.mobile.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.sfg.orchard.mobile.listening.ListeningChartPoint
import dev.sfg.orchard.mobile.listening.ListeningPeriod
import dev.sfg.orchard.mobile.ui.theme.CanopyColors
import dev.sfg.orchard.mobile.ui.theme.LocalAccent

@Composable
internal fun ListeningChart(points: List<ListeningChartPoint>, period: ListeningPeriod) {
    var selected by remember(points) { mutableStateOf<Int?>(null) }
    val accent = LocalAccent.current
    val muted = CanopyColors.RuleStrong
    val maximum = remember(points) { points.maxOfOrNull { it.listenedMs }?.coerceAtLeast(1) ?: 1 }
    Surface(shape = RoundedCornerShape(24.dp), color = CanopyColors.Surface) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Listening rhythm", style = MaterialTheme.typography.titleMedium)
            Text(selected?.let { points.getOrNull(it) }?.let { "${it.label} · ${listeningTime(it.listenedMs)}" } ?: "Peak: ${listeningTime(maximum.takeIf { it > 1 } ?: 0)} · Tap a bar",
                style = MaterialTheme.typography.bodySmall, color = CanopyColors.Muted)
            Canvas(Modifier.fillMaxWidth().height(112.dp)
                .semantics { contentDescription = points.joinToString { "${it.label}: ${listeningTime(it.listenedMs)}" } }
                .pointerInput(points) { detectTapGestures { if (points.isNotEmpty()) selected = (it.x / (size.width.toFloat() / points.size)).toInt().coerceIn(points.indices) } }) {
                if (points.isNotEmpty()) {
                    val step = size.width / points.size
                    points.forEachIndexed { index, point ->
                        val height = (point.listenedMs.toDouble() / maximum * size.height).toFloat().coerceAtLeast(2.dp.toPx())
                        drawRoundRect(if (selected == null || selected == index) accent else muted,
                            topLeft = Offset(index * step + step * 0.15f, size.height - height),
                            size = Size(step * 0.7f, height), cornerRadius = CornerRadius(3.dp.toPx()))
                    }
                }
            }
            Row(Modifier.fillMaxWidth()) {
                points.forEachIndexed { index, point ->
                    val show = when (period) {
                        ListeningPeriod.MONTH -> index % 7 == 0 || index == points.lastIndex
                        ListeningPeriod.YEAR -> index % 3 == 0
                        ListeningPeriod.ALL -> index % maxOf(1, points.size / 5) == 0 || index == points.lastIndex
                        else -> true
                    }
                    Text(if (show) point.label else "", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = CanopyColors.Muted, maxLines = 1)
                }
            }
        }
    }
}
