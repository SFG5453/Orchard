package dev.sfg.orchard.mobile.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sfg.orchard.mobile.listening.*
import dev.sfg.orchard.mobile.model.Track
import dev.sfg.orchard.mobile.ui.components.ArtworkTile
import dev.sfg.orchard.mobile.ui.theme.CanopyColors
import dev.sfg.orchard.mobile.ui.theme.LocalAccent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun listeningTime(ms: Long): String {
    val minutes = ms / 60_000
    return when { minutes >= 60 -> "${minutes / 60} h ${minutes % 60} min"; minutes > 0 -> "$minutes min"; else -> "${ms / 1_000} s" }
}

@Composable
internal fun StatsSectionTitle(title: String, subtitle: String) {
    Column { Text(title, style = MaterialTheme.typography.titleLarge); Text(subtitle, style = MaterialTheme.typography.bodySmall, color = CanopyColors.Muted) }
}

@Composable
internal fun ListeningOverview(stats: ListeningStats) {
    Surface(shape = RoundedCornerShape(24.dp), color = CanopyColors.Surface) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("TIME WELL SPENT", style = MaterialTheme.typography.labelMedium, color = LocalAccent.current)
            Text(listeningTime(stats.summary.listenedMs), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                StatsMetric(stats.summary.plays.toString(), "Listens")
                StatsMetric(stats.songs.toString(), "Songs")
                StatsMetric(if (stats.summary.plays > 0) "${stats.summary.completions * 100L / stats.summary.plays}%" else "—", "Completed")
            }
        }
    }
}

@Composable
private fun StatsMetric(value: String, label: String) {
    Column { Text(value, style = MaterialTheme.typography.titleLarge); Text(label, style = MaterialTheme.typography.bodySmall, color = CanopyColors.Muted) }
}

@Composable
internal fun StatsSongRow(song: ListeningTopSong, rank: Int, onPlay: (Track) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onPlay(song.track) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(rank.toString(), Modifier.width(20.dp), style = MaterialTheme.typography.labelLarge, color = CanopyColors.Muted)
        ArtworkTile(song.track.artworkUrl, song.track.title, Modifier.size(52.dp), radius = 12)
        Column(Modifier.weight(1f)) {
            Text(song.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text(song.track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = CanopyColors.Muted)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(listeningTime(song.listenedMs), style = MaterialTheme.typography.labelMedium, color = LocalAccent.current)
            Text("${song.plays} listens", style = MaterialTheme.typography.bodySmall, color = CanopyColors.Muted)
        }
    }
}

@Composable
internal fun ListeningArtistCard(artists: List<ListeningArtist>) {
    Surface(shape = RoundedCornerShape(20.dp), color = CanopyColors.Surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            artists.forEachIndexed { index, artist ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${index + 1}. ${artist.name}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text(listeningTime(artist.listenedMs), style = MaterialTheme.typography.labelMedium, color = CanopyColors.Muted)
                    }
                    LinearProgressIndicator(progress = { (artist.listenedMs.toFloat() / artists.first().listenedMs.coerceAtLeast(1)).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = LocalAccent.current, trackColor = CanopyColors.Rule)
                }
            }
        }
    }
}

@Composable
internal fun StatsHistoryRow(session: ListeningSession, onPlay: (Track) -> Unit) {
    val time = Instant.ofEpochMilli(session.startedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
    Row(Modifier.fillMaxWidth().clickable { onPlay(session.track) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ArtworkTile(session.track.artworkUrl, session.track.title, Modifier.size(44.dp), radius = 10)
        Column(Modifier.weight(1f)) {
            Text(session.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text(session.track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = CanopyColors.Muted)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(listeningTime(session.listenedMs), style = MaterialTheme.typography.labelMedium)
            Text(time, style = MaterialTheme.typography.bodySmall, color = CanopyColors.Muted)
        }
    }
}

@Composable
internal fun StatsEmptyCard(title: String, message: String) {
    Surface(shape = RoundedCornerShape(20.dp), color = CanopyColors.Surface) {
        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(message, style = MaterialTheme.typography.bodyMedium, color = CanopyColors.Muted)
        }
    }
}
