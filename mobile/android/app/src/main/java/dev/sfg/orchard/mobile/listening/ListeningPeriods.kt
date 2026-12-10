package dev.sfg.orchard.mobile.listening

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.time.DayOfWeek
import java.util.Locale

enum class ListeningPeriod(val label: String) { WEEK("Week"), MONTH("Month"), YEAR("Year"), ALL("All time") }

data class ListeningRange(val from: Long, val until: Long) {
    operator fun contains(timestamp: Long) = timestamp >= from && timestamp < until
}
data class ListeningBucket(val label: String, val range: ListeningRange)
data class ListeningChartPoint(val label: String, val listenedMs: Long)
data class ListeningArtist(val name: String, val listenedMs: Long, val plays: Int)
data class ListeningStats(
    val summary: ListeningSummary = ListeningSummary(),
    val songs: Int = 0,
    val chart: List<ListeningChartPoint> = emptyList(),
    val topSongs: List<ListeningTopSong> = emptyList(),
    val artists: List<ListeningArtist> = emptyList(),
)
data class ListeningChange(val revision: Long, val startedAt: Long)

data class ListeningSelection(val period: ListeningPeriod, val anchor: LocalDate) {
    val start: LocalDate get() = when (period) {
        ListeningPeriod.WEEK -> anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        ListeningPeriod.MONTH -> anchor.withDayOfMonth(1)
        ListeningPeriod.YEAR -> anchor.withDayOfYear(1)
        ListeningPeriod.ALL -> LocalDate.of(1970, 1, 1)
    }
    val end: LocalDate get() = when (period) {
        ListeningPeriod.WEEK -> start.plusWeeks(1)
        ListeningPeriod.MONTH -> start.plusMonths(1)
        ListeningPeriod.YEAR -> start.plusYears(1)
        ListeningPeriod.ALL -> LocalDate.now().plusDays(1)
    }
    fun range(zone: ZoneId = ZoneId.systemDefault()) = ListeningRange(
        if (period == ListeningPeriod.ALL) 0 else start.atStartOfDay(zone).toInstant().toEpochMilli(),
        if (period == ListeningPeriod.ALL) Long.MAX_VALUE else end.atStartOfDay(zone).toInstant().toEpochMilli(),
    )
    fun move(amount: Long) = copy(anchor = when (period) {
        ListeningPeriod.WEEK -> start.plusWeeks(amount)
        ListeningPeriod.MONTH -> start.plusMonths(amount)
        ListeningPeriod.YEAR -> start.plusYears(amount)
        ListeningPeriod.ALL -> anchor
    })
    fun title(locale: Locale = Locale.getDefault()): String = when (period) {
        ListeningPeriod.WEEK -> "${start.format(DateTimeFormatter.ofPattern("d MMM", locale))} – ${end.minusDays(1).format(DateTimeFormatter.ofPattern("d MMM yyyy", locale))}"
        ListeningPeriod.MONTH -> start.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale))
        ListeningPeriod.YEAR -> start.year.toString()
        ListeningPeriod.ALL -> "Your listening journey"
    }
    fun buckets(zone: ZoneId = ZoneId.systemDefault(), earliest: LocalDate = LocalDate.now()): List<ListeningBucket> {
        val first = if (period == ListeningPeriod.ALL) earliest.withDayOfYear(1) else start
        val points = when (period) {
            ListeningPeriod.WEEK -> (0L..6L).map { first.plusDays(it) }
            ListeningPeriod.MONTH -> (0L until first.lengthOfMonth().toLong()).map { first.plusDays(it) }
            ListeningPeriod.YEAR -> (0L..11L).map { first.plusMonths(it) }
            ListeningPeriod.ALL -> (first.year..LocalDate.now().year).map { LocalDate.of(it, 1, 1) }
        }
        return points.map { date ->
            val next = when (period) {
                ListeningPeriod.YEAR -> date.plusMonths(1)
                ListeningPeriod.ALL -> date.plusYears(1)
                else -> date.plusDays(1)
            }
            val pattern = when (period) {
                ListeningPeriod.WEEK -> "EEEEE"
                ListeningPeriod.YEAR -> "MMM"
                ListeningPeriod.ALL -> "yyyy"
                else -> "d"
            }
            ListeningBucket(date.format(DateTimeFormatter.ofPattern(pattern)), ListeningRange(
                date.atStartOfDay(zone).toInstant().toEpochMilli(), next.atStartOfDay(zone).toInstant().toEpochMilli(),
            ))
        }
    }
}
