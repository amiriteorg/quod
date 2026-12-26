package app.quod.games.ui.me

import app.quod.game.Day
import app.quod.game.PlayYear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek

class YearCardTest {
    /** A Saturday. */
    private val today = Day(2026, 12, 26)
    private val year = PlayYear(emptyList(), today, DayOfWeek.SUNDAY)

    @Test fun aTapFindsItsDay() {
        assertEquals("the last square is today", today, year.dayAt(52, 6))
        assertEquals(today.adding(-7), year.dayAt(51, 6))
        assertNull("the month names are above the first row", year.dayAt(52, -1))
        assertNull(year.dayAt(53, 0))
        assertNull("the rest of this week is still to come", PlayYear(emptyList(), today, DayOfWeek.MONDAY).dayAt(52, 6))
    }

    @Test fun everyMonthIsNamedOverTheWeekItBeginsIn() {
        val months = year.monthStarts()
        assertEquals((1..12).toList(), months.map { it.second.month })
        for ((week, first) in months) assertEquals(1, year.weeks[week].count { it == first })
    }

    @Test fun aMonthThatBeginsAtTheEdgeHasNoRoomForItsName() {
        // The first of December is in the last column.
        val months = PlayYear(emptyList(), Day(2026, 12, 2), DayOfWeek.SUNDAY).monthStarts()
        assertEquals(Day(2026, 11, 1), months.last().second)
    }
}
