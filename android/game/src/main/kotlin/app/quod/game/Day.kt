package app.quod.game

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * A calendar day in the player's local time, stored as `YYYY-MM-DD`.
 *
 * Dailies, streaks and the archive all key off this, so a puzzle "belongs" to the day the player
 * sees on their own clock. Encoded in JSON as the plain key string, like the iOS app.
 *
 * Port of `Day` in `Packages/QuodKit/Sources/QuodCore/Day.swift`. Day arithmetic is calendar-date
 * arithmetic, so unlike Swift it needs no calendar or time zone: only turning an instant into a day
 * (and back) does.
 */
@Serializable(with = DaySerializer::class)
data class Day(val year: Int, val month: Int, val day: Int) : Comparable<Day> {
    val key: String get() = String.format(Locale.ROOT, "%04d-%02d-%02d", year, month, day)
    val id: String get() = key
    override fun toString(): String = key

    /**
     * The date as a [LocalDate]. Out-of-range parts roll over the way Foundation's calendar does
     * (`2026-13-02` is `2027-01-02`), so a malformed day from an old file never throws.
     */
    fun toLocalDate(): LocalDate = LocalDate.of(year, 1, 1).plusMonths(month - 1L).plusDays(day - 1L)

    /** Noon of this day in [zone], as Swift's `Day.date(calendar:)`. */
    fun date(zone: ZoneId): Instant = toLocalDate().atTime(LocalTime.NOON).atZone(zone).toInstant()

    fun adding(days: Int): Day = of(toLocalDate().plusDays(days.toLong()))

    /** Signed whole calendar days from this day to [other] (yesterday.days(today) == 1). */
    fun days(until: Day): Int = ChronoUnit.DAYS.between(toLocalDate(), until.toLocalDate()).toInt()

    /** Compared by key, as Swift does. */
    override fun compareTo(other: Day): Int = key.compareTo(other.key)

    companion object {
        fun of(date: LocalDate): Day = Day(date.year, date.monthValue, date.dayOfMonth)

        /** The local day of [instant] in [zone]. */
        fun of(instant: Instant, zone: ZoneId): Day = of(instant.atZone(zone).toLocalDate())

        /** Swift's `Day(_ key:)`: three integers split on `-`, or null. */
        fun parse(key: String): Day? {
            val parts = key.split('-').filter { it.isNotEmpty() }.mapNotNull { it.toIntOrNull() }
            if (parts.size != 3) return null
            return Day(parts[0], parts[1], parts[2])
        }
    }
}

/** A month page for the archive calendar. */
data class Month(val year: Int, val month: Int) : Comparable<Month> {
    constructor(day: Day) : this(day.year, day.month)

    val first: Day get() = Day(year, month, 1)

    fun adding(months: Int): Month {
        val index = year * 12 + (month - 1) + months
        return Month(Math.floorDiv(index, 12), Math.floorMod(index, 12) + 1)
    }

    /** Weeks of optional days, padded so the first column is [firstDayOfWeek]. */
    fun weeks(firstDayOfWeek: DayOfWeek): List<List<Day?>> {
        val start = first.toLocalDate()
        val offset = Math.floorMod(start.dayOfWeek.value - firstDayOfWeek.value, 7)
        val count = start.lengthOfMonth()
        val cells = ArrayList<Day?>()
        repeat(offset) { cells.add(null) }
        for (d in 1..count) cells.add(Day(year, month, d))
        while (cells.size % 7 != 0) cells.add(null)
        return cells.chunked(7)
    }

    override fun compareTo(other: Month): Int = compareValuesBy(this, other, { it.year }, { it.month })

    companion object {
        /** Short weekday symbols ("M", "T", ...) in display order from [firstDayOfWeek]. */
        fun weekdaySymbols(locale: Locale, firstDayOfWeek: DayOfWeek): List<String> =
            (0 until 7).map { firstDayOfWeek.plus(it.toLong()).getDisplayName(TextStyle.NARROW, locale) }
    }
}

/** Streak arithmetic shared by every game with a daily. */
object Streak {
    /** Consecutive days ending today, or ending yesterday if today is not done yet. */
    fun current(days: Set<Day>, today: Day): Int {
        var cursor = if (today in days) today else today.adding(-1)
        var count = 0
        while (cursor in days) {
            count += 1
            cursor = cursor.adding(-1)
        }
        return count
    }

    fun longest(days: Set<Day>): Int {
        var best = 0
        var run = 0
        var previous: Day? = null
        for (day in days.sorted()) {
            run = if (previous?.adding(1) == day) run + 1 else 1
            previous = day
            best = maxOf(best, run)
        }
        return best
    }
}

object Clock {
    /** `8:24` or `1:02:09`. */
    fun format(seconds: Double): String {
        val total = maxOf(0, seconds.toInt())
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
    }

    /** "14h 20m", for a total too long for seconds to matter. */
    fun hours(seconds: Double): String {
        val minutes = maxOf(0L, seconds.toLong()) / 60
        val h = minutes / 60
        val m = minutes % 60
        return listOfNotNull(if (h > 0) "${h}h" else null, if (m > 0 || h == 0L) "${m}m" else null).joinToString(" ")
    }
}
