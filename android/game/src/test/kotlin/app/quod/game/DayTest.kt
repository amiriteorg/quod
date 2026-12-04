package app.quod.game

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

/** Port of `DayTests.swift` (the font test is UI and stays on iOS). */
class DayTest {
    @Test fun roundTripsAndAdds() {
        val day = Day(2024, 2, 28)
        assertEquals("2024-02-28", day.key)
        assertEquals(day, Day.parse("2024-02-28"))
        assertEquals("2024-02-29", day.adding(1).key)
        assertEquals("2024-03-01", day.adding(2).key)
        assertEquals("2027-01-01", Day(2026, 12, 31).adding(1).key)
    }

    @Test fun streaks() {
        val today = Day(2026, 12, 2)
        val days = setOf(today.adding(-1), today.adding(-2), today.adding(-5))
        // Today not done yet: the run through yesterday still stands.
        assertEquals(2, Streak.current(days, today))
        assertEquals(3, Streak.current(days + today, today))
        assertEquals(0, Streak.current(setOf(today.adding(-2)), today))
        assertEquals(2, Streak.longest(days))
    }

    @Test fun monthGridIsPadded() {
        val weeks = Month(2026, 12).weeks(DayOfWeek.MONDAY)
        // 1 December 2026 is a Tuesday: one blank before it with Monday first.
        assertNull(weeks[0][0])
        assertEquals(Day(2026, 12, 1), weeks[0][1])
        assertTrue(weeks.all { it.size == 7 })
    }

    @Test fun clock() {
        assertEquals("8:24", Clock.format(504.0))
        assertEquals("1:02:09", Clock.format(3729.0))
    }
}

/** Port of `CalendarTests.swift`: DayEdgeTests. Day arithmetic is calendar-date arithmetic, so time zones only matter at the edges. */
class DayEdgeTest {
    private val zones = listOf("America/New_York", "Europe/London", "Australia/Sydney", "America/Santiago", "UTC").map(ZoneId::of)
    private val starts = listOf(Day(2026, 3, 1), Day(2026, 3, 25), Day(2026, 4, 1), Day(2026, 9, 1), Day(2026, 10, 1), Day(2026, 10, 25))

    @Test fun addingWalksAcrossDaylightSaving() {
        for (zone in zones) {
            // Spring and autumn changes for both hemispheres fall inside these ranges.
            for (start in starts) {
                var day = start
                repeat(14) {
                    val next = day.adding(1)
                    assertEquals("$zone: $next back one is not $day", day, next.adding(-1))
                    assertTrue(next > day)
                    // The day's noon in the zone belongs to the same day there, across every clock change.
                    assertEquals("$zone: $next", next, Day.of(next.date(zone), zone))
                    day = next
                }
                assertEquals("$zone: 14 single steps differ from one jump", start.adding(14), day)
            }
        }
    }

    @Test fun knownDaylightSavingDates() {
        // Clocks go forward on 8 March 2026 and back on 1 November 2026 in New York.
        assertEquals("2026-03-08", Day(2026, 3, 7).adding(1).key)
        assertEquals("2026-03-09", Day(2026, 3, 7).adding(2).key)
        assertEquals("2026-11-01", Day(2026, 10, 31).adding(1).key)
        assertEquals("2026-10-31", Day(2026, 11, 2).adding(-2).key)
        // Santiago moves its clocks at midnight, so the day itself starts at 01:00.
        val santiago = ZoneId.of("America/Santiago")
        assertEquals("2026-09-06", Day(2026, 9, 5).adding(1).key)
        assertEquals("2026-09-06", Day(2026, 9, 7).adding(-1).key)
        assertEquals(Day(2026, 9, 6), Day.of(Day(2026, 9, 6).date(santiago), santiago))
        assertEquals(1, Day(2026, 9, 5).days(Day(2026, 9, 6)))
    }

    @Test fun monthAndYearEdges() {
        assertEquals("2025-01-01", Day(2024, 12, 31).adding(1).key)
        assertEquals("2024-12-31", Day(2025, 1, 1).adding(-1).key)
        assertEquals("2026-02-28", Day(2026, 3, 1).adding(-1).key)
        assertEquals("2024-02-29", Day(2024, 3, 1).adding(-1).key)
        assertEquals("2000-02-29", Day(2000, 2, 28).adding(1).key)
        assertEquals("2100-03-01", Day(2100, 2, 28).adding(1).key)
        assertEquals("2024-12-31", Day(2024, 1, 1).adding(365).key)
        assertEquals("2026-02-01", Day(2026, 1, 31).adding(1).key)
        assertEquals(-365, Day(2025, 1, 1).days(Day(2024, 1, 2)))
    }

    @Test fun aDateBelongsToTheLocalDay() {
        // 04:30 UTC on 1 January 2027 is still New Year's Eve in New York.
        val instant = Instant.parse("2027-01-01T04:30:00Z")
        assertEquals("2026-12-31", Day.of(instant, ZoneId.of("America/New_York")).key)
        assertEquals("2027-01-01", Day.of(instant, ZoneOffset.UTC).key)
        assertEquals("2027-01-01", Day.of(instant, ZoneId.of("Asia/Tokyo")).key)
        // And the injected clock decides "today".
        val clock = TestClock(instant, ZoneId.of("America/New_York"))
        assertEquals(Day(2026, 12, 31), clock.today())
        clock.zoneId = ZoneId.of("Asia/Tokyo")
        assertEquals(Day(2027, 1, 1), clock.today())
    }

    @Test fun keysParseOrderAndEncode() {
        assertEquals(Day(2026, 12, 2), Day.parse("2026-12-02"))
        assertNull(Day.parse("2026-12"))
        assertNull(Day.parse("yesterday"))
        assertTrue(Day(2026, 9, 30) < Day(2026, 10, 1))
        assertTrue(Day(2025, 12, 31) < Day(2026, 1, 1))
        assertEquals("0007-01-02", Day(7, 1, 2).key)

        val day = Day(2026, 12, 2)
        val data = SwiftJson.storage.encodeToString(Day.serializer(), day)
        assertEquals("\"2026-12-02\"", data)
        assertEquals(day, SwiftJson.storage.decodeFromString(Day.serializer(), data))
        assertThrows(SerializationException::class.java) { SwiftJson.storage.decodeFromString(Day.serializer(), "\"soon\"") }
    }

    @Test fun anImpossibleDayRollsOverInsteadOfThrowing() {
        // `Day("2026-13-02")` parses on iOS too; arithmetic on it rolls over as Foundation's calendar does.
        val odd = requireNotNull(Day.parse("2026-13-02"))
        assertEquals(Day(2027, 1, 3), odd.adding(1))
    }
}

/** Port of `CalendarTests.swift`: MonthTests. */
class MonthTest {
    /** (year, month, days in month, weekday of the 1st with Sunday = 1). */
    private val months = listOf(
        listOf(2026, 12, 31, 3), // Tuesday
        listOf(2026, 2, 28, 1), // Sunday: four exact weeks with Sunday first
        listOf(2024, 2, 29, 5), // Thursday, leap year
        listOf(2026, 8, 31, 7), // Saturday: six rows with Sunday first
        listOf(2027, 1, 31, 6), // Friday
    )

    /** Foundation's weekday numbering: Sunday = 1 ... Saturday = 7. */
    private fun DayOfWeek.swiftWeekday(): Int = value % 7 + 1

    @Test fun weeksArePaddedToTheFirstWeekday() {
        for (firstDayOfWeek in listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY)) {
            val firstWeekday = firstDayOfWeek.swiftWeekday()
            for ((year, month, count, weekdayOfFirst) in months) {
                val weeks = Month(year, month).weeks(firstDayOfWeek)
                val cells = weeks.flatten()
                val label = "$year-$month, first weekday $firstWeekday"
                assertTrue(label, weeks.all { it.size == 7 })
                assertEquals(label, (1..count).map { Day(year, month, it) }, cells.filterNotNull())
                val offset = (weekdayOfFirst - firstWeekday + 7) % 7
                assertEquals(label, offset, cells.indexOfFirst { it != null })
                // Only the last row may end in blanks, and never a whole row of them.
                assertTrue(label, cells.size - (offset + count) < 7)
                // Every day sits in its own weekday's column.
                for ((index, day) in cells.withIndex()) {
                    if (day == null) continue
                    val weekday = day.toLocalDate().dayOfWeek.swiftWeekday()
                    assertEquals("$label: $day", (index % 7 + firstWeekday - 1) % 7 + 1, weekday)
                }
            }
        }
    }

    @Test fun exactFitsHaveNoBlankRow() {
        assertEquals(4, Month(2026, 2).weeks(DayOfWeek.SUNDAY).size)
        assertEquals(6, Month(2026, 8).weeks(DayOfWeek.SUNDAY).size)
        assertEquals(5, Month(2026, 2).weeks(DayOfWeek.MONDAY).size)
    }

    @Test fun weekdaySymbolsFollowTheFirstWeekday() {
        assertEquals(listOf("M", "T", "W", "T", "F", "S", "S"), Month.weekdaySymbols(Locale.US, DayOfWeek.MONDAY))
        assertEquals(listOf("S", "M", "T", "W", "T", "F", "S"), Month.weekdaySymbols(Locale.US, DayOfWeek.SUNDAY))
    }

    @Test fun addingMonthsCrossesYears() {
        assertEquals(Month(2027, 1), Month(2026, 12).adding(1))
        assertEquals(Month(2025, 12), Month(2026, 1).adding(-1))
        assertEquals(Month(2024, 12), Month(2026, 3).adding(-15))
        assertEquals(Month(2026, 6), Month(2026, 6).adding(0))
        assertTrue(Month(2025, 12) < Month(2026, 1))
        assertEquals(Day(2026, 12, 1), Month(Day(2026, 12, 2)).first)
    }
}

/** Port of `CalendarTests.swift`: StreakEdgeTests and ClockTests (`Clock.spoken` is localized UI and stays on iOS). */
class StreakEdgeTest {
    private val today = Day(2026, 12, 2)

    @Test fun emptyHistory() {
        assertEquals(0, Streak.current(emptySet(), today))
        assertEquals(0, Streak.longest(emptySet()))
    }

    @Test fun todayOnly() {
        assertEquals(1, Streak.current(setOf(today), today))
        assertEquals(1, Streak.longest(setOf(today)))
    }

    @Test fun yesterdayStillCountsUntilTodayEnds() {
        assertEquals(1, Streak.current(setOf(today.adding(-1)), today))
    }

    @Test fun aGapEndsTheRun() {
        val days = setOf(today, today.adding(-1), today.adding(-3), today.adding(-4), today.adding(-5))
        assertEquals(2, Streak.current(days, today))
        assertEquals(3, Streak.longest(days))
    }

    @Test fun runsCrossMonthAndYearEnds() {
        val days = setOf(
            Day(2026, 12, 30), Day(2026, 12, 31), Day(2027, 1, 1), Day(2027, 1, 2),
            Day(2027, 2, 28), Day(2027, 3, 1),
        )
        assertEquals(4, Streak.longest(days))
        assertEquals(4, Streak.current(days, Day(2027, 1, 3)))
        assertEquals(2, Streak.current(days, Day(2027, 3, 1)))
    }

    @Test fun clockFormat() {
        assertEquals("0:00", Clock.format(0.0))
        assertEquals("0:59", Clock.format(59.9))
        assertEquals("1:00", Clock.format(60.0))
        assertEquals("59:59", Clock.format(3599.0))
        assertEquals("1:00:00", Clock.format(3600.0))
        assertEquals("10:01:01", Clock.format(36_000.0 + 61))
        assertEquals("0:00", Clock.format(-5.0))
    }
}
