package dev.sfg.orchard.mobile.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sfg.orchard.mobile.listening.*
import dev.sfg.orchard.mobile.model.Track
import dev.sfg.orchard.mobile.ui.components.OrchardChromeHeight
import dev.sfg.orchard.mobile.ui.theme.CanopyColors
import kotlinx.coroutines.CancellationException
import java.time.*
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListeningStatsScreen(repository: ListeningRepository, onPlay: (Track) -> Unit, onBack: () -> Unit) {
    var periodName by rememberSaveable { mutableStateOf(ListeningPeriod.WEEK.name) }
    var anchorDay by rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    var calendarOpen by remember { mutableStateOf(false) }
    var earliest by remember { mutableStateOf(LocalDate.now()) }
    var retry by remember { mutableIntStateOf(0) }
    val selection = remember(periodName, anchorDay) { ListeningSelection(ListeningPeriod.valueOf(periodName), LocalDate.ofEpochDay(anchorDay)) }
    val zone = remember { ZoneId.systemDefault() }
    val range = remember(selection, zone) { selection.range(zone) }
    val buckets = remember(selection, zone, earliest) { selection.buckets(zone, earliest) }
    val change by repository.changes.collectAsStateWithLifecycle()
    var relevantRevision by remember(range) { mutableLongStateOf(0) }
    LaunchedEffect(change, range) { change?.takeIf { it.startedAt in range }?.let { relevantRevision = it.revision } }
    LaunchedEffect(repository) {
        repository.earliestListen()?.let { earliest = Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
    }
    var stats by remember(range) { mutableStateOf<ListeningStats?>(null) }
    var error by remember(range) { mutableStateOf("") }
    LaunchedEffect(range, buckets, relevantRevision, retry) {
        try { stats = repository.stats(range, buckets); error = "" }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "Could not load statistics" }
    }
    var cursors by remember(range) { mutableStateOf(listOf(Long.MAX_VALUE)) }
    val cursor = cursors.last()
    var history by remember(range, cursor) { mutableStateOf(emptyList<ListeningHistoryRow>()) }
    var historyLoading by remember(range, cursor) { mutableStateOf(true) }
    val historyRevision = if (cursor == Long.MAX_VALUE) relevantRevision else 0L
    LaunchedEffect(range, cursor, historyRevision, retry) {
        try { history = repository.history(cursor, 26, range) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "Could not load history" }
        finally { historyLoading = false }
    }
    val shown = remember(history) { history.take(25) }
    val dateFormat = remember { DateTimeFormatter.ofPattern("EEE, d MMM yyyy") }
    val canGoBack = selection.period != ListeningPeriod.ALL && selection.start > earliest.withDayOfYear(1)
    val canGoForward = selection.period != ListeningPeriod.ALL && selection.end <= LocalDate.now()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = OrchardChromeHeight),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "title") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Column(Modifier.weight(1f)) {
                    Text("Your listening", style = MaterialTheme.typography.headlineLarge)
                    Text("Your music, over time", style = MaterialTheme.typography.bodyMedium, color = CanopyColors.Muted)
                }
                IconButton(onClick = { calendarOpen = true }) { Icon(Icons.Rounded.CalendarMonth, "Jump to a date") }
            }
        }
        item(key = "period") {
            Column {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ListeningPeriod.entries, key = { it.name }) { period ->
                        FilterChip(selected = selection.period == period, onClick = { periodName = period.name }, label = { Text(period.label) })
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = canGoBack, onClick = { anchorDay = selection.move(-1).anchor.toEpochDay() }) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous ${selection.period.label.lowercase()}")
                    }
                    TextButton(onClick = { calendarOpen = true }, modifier = Modifier.weight(1f)) { Text(selection.title()) }
                    IconButton(enabled = canGoForward, onClick = { anchorDay = selection.move(1).anchor.toEpochDay() }) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next ${selection.period.label.lowercase()}")
                    }
                }
                if (selection.anchor != LocalDate.now()) TextButton(onClick = { anchorDay = LocalDate.now().toEpochDay() }) { Text("Back to today") }
            }
        }
        if (stats == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (error.isNotBlank()) item {
            Column { Text(error, color = MaterialTheme.colorScheme.error); TextButton(onClick = { retry++ }) { Text("Retry") } }
        }
        stats?.let { value ->
            item(key = "overview") { ListeningOverview(value) }
            item(key = "chart") { ListeningChart(value.chart, selection.period) }
            if (value.topSongs.isEmpty()) item(key = "empty") {
                StatsEmptyCard("A little quiet here", "No listens recorded for this period. Choose another date or play some music.")
            }
            if (value.topSongs.isNotEmpty()) item { StatsSectionTitle("On repeat", "Your most listened songs") }
            itemsIndexed(value.topSongs, key = { _, it -> "top:${it.track.id}" }) { index, song -> StatsSongRow(song, index + 1, onPlay) }
            if (value.artists.isNotEmpty()) {
                item { StatsSectionTitle("Your artists", "The voices behind this period") }
                item { ListeningArtistCard(value.artists) }
            }
        }
        item(key = "history-title") { StatsSectionTitle("Listening history", "Every listen in this period") }
        if (historyLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        itemsIndexed(shown, key = { _, row -> "history:${row.session.id}" }) { index, row ->
            val day = Instant.ofEpochMilli(row.session.startedAt).atZone(zone).toLocalDate()
            val previousDay = shown.getOrNull(index - 1)?.session?.startedAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (day != previousDay) Text(day.format(dateFormat), style = MaterialTheme.typography.labelLarge, color = CanopyColors.Muted)
                StatsHistoryRow(row.session, onPlay)
            }
        }
        if (cursors.size > 1 || history.size > 25) item(key = "history-paging") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = cursors.size > 1 && !historyLoading, onClick = { cursors = cursors.dropLast(1) }) { Text("Newer") }
                Text("Page ${cursors.size}", style = MaterialTheme.typography.labelMedium, color = CanopyColors.Muted)
                TextButton(enabled = history.size > 25 && !historyLoading, onClick = { cursors = cursors + shown.last().rowId }) { Text("Older") }
            }
        }
        item { Text("Listening time is recorded on this phone.", style = MaterialTheme.typography.bodySmall, color = CanopyColors.Muted) }
    }
    if (calendarOpen) {
        val calendar = rememberDatePickerState(initialSelectedDateMillis = selection.anchor.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            yearRange = minOf(earliest.year, LocalDate.now().year)..LocalDate.now().year,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= LocalDate.now().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            })
        DatePickerDialog(onDismissRequest = { calendarOpen = false }, confirmButton = {
            TextButton(onClick = {
                calendar.selectedDateMillis?.let { anchorDay = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay() }
                calendarOpen = false
            }) { Text("Show period") }
        }, dismissButton = { TextButton(onClick = { calendarOpen = false }) { Text("Cancel") } }) { DatePicker(calendar) }
    }
}
