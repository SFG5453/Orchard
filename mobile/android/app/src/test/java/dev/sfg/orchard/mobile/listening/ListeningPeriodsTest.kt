package dev.sfg.orchard.mobile.listening

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ListeningPeriodsTest {
    private val madrid = ZoneId.of("Europe/Madrid")

    @Test fun weekStartsOnMondayAndCanCrossYears() {
        val selected = ListeningSelection(ListeningPeriod.WEEK, LocalDate.of(2026, 1, 1))
        assertEquals(LocalDate.of(2025, 12, 29), selected.start)
        assertEquals(LocalDate.of(2026, 1, 5), selected.end)
        assertEquals(7, selected.buckets(madrid).size)
    }

    @Test fun monthNavigationDoesNotSkipFebruaryFromDayThirtyOne() {
        val selected = ListeningSelection(ListeningPeriod.MONTH, LocalDate.of(2024, 1, 31)).move(1)
        assertEquals(LocalDate.of(2024, 2, 1), selected.start)
        assertEquals(29, selected.buckets(madrid).size)
        assertEquals(LocalDate.of(2024, 3, 1), selected.move(1).start)
    }

    @Test fun springClockChangeUsesCalendarDaysRatherThanFixedHours() {
        val selected = ListeningSelection(ListeningPeriod.WEEK, LocalDate.of(2026, 3, 29))
        val range = selected.range(madrid)
        assertEquals(167L * 3_600_000, range.until - range.from)
        assertEquals(23L * 3_600_000, selected.buckets(madrid).last().range.let { it.until - it.from })
    }

    @Test fun autumnClockChangeIncludesTheRepeatedHour() {
        val range = ListeningSelection(ListeningPeriod.WEEK, LocalDate.of(2026, 10, 25)).range(madrid)
        assertEquals(169L * 3_600_000, range.until - range.from)
    }

    @Test fun periodBoundariesNeverCountAMidnightTwice() {
        val january = ListeningSelection(ListeningPeriod.MONTH, LocalDate.of(2025, 1, 10))
        val first = january.range(madrid)
        val second = january.move(1).range(madrid)
        assertEquals(first.until, second.from)
        assertFalse(first.until in first)
        assertTrue(first.until in second)
    }

    @Test fun everyMonthHasItsOwnYearBucket() {
        val buckets = ListeningSelection(ListeningPeriod.YEAR, LocalDate.of(2024, 8, 31)).buckets(madrid)
        assertEquals(12, buckets.size)
        assertEquals(366L * 86_400_000, buckets.last().range.until - buckets.first().range.from)
        buckets.zipWithNext().forEach { (a, b) -> assertEquals(a.range.until, b.range.from) }
    }

    @Test fun allTimeHasNoArbitraryHistoryCutoff() {
        val selection = ListeningSelection(ListeningPeriod.ALL, LocalDate.now())
        assertEquals(ListeningRange(0, Long.MAX_VALUE), selection.range(madrid))
        val buckets = selection.buckets(madrid, LocalDate.of(2020, 6, 12))
        assertEquals("2020", buckets.first().label)
        assertEquals(LocalDate.now().year - 2020 + 1, buckets.size)
    }
}
