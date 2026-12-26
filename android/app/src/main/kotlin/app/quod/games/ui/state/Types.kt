package app.quod.games.ui.state

import android.text.format.DateFormat
import app.quod.engine.Board
import app.quod.engine.Difficulty
import app.quod.game.Day
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Presentation helpers only. The model (puzzles, games, solves, hints, settings, catalogs) is
 * `:game`'s and `:engine`'s; nothing here decides a rule.
 */

/** 1, 2 or 3: how many bars `DifficultyDots` fills. */
val Difficulty.level: Int get() = ordinal + 1

/** QuodCore `Clock.spoken`: "8 minutes, 24 seconds" for TalkBack. */
fun spokenTime(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    val parts = buildList {
        if (h > 0) add(if (h == 1L) "1 hour" else "$h hours")
        if (m > 0) add(if (m == 1L) "1 minute" else "$m minutes")
        if (s > 0 || isEmpty()) add(if (s == 1L) "1 second" else "$s seconds")
    }
    return parts.joinToString(", ")
}

/** QuodCore `Day` titles, in the reader's locale. */
object Days {
    private fun pattern(skeleton: String, locale: Locale): DateTimeFormatter =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)

    /** "Friday, 4 December". */
    fun longTitle(day: Day, locale: Locale = Locale.getDefault()): String = pattern("EEEEMMMMd", locale).format(day.toLocalDate())

    /** "4 Dec". */
    fun shortTitle(day: Day, locale: Locale = Locale.getDefault()): String = pattern("MMMd", locale).format(day.toLocalDate())

    /** "December 2026". */
    fun monthTitle(day: Day, locale: Locale = Locale.getDefault()): String = pattern("MMMMyyyy", locale).format(day.toLocalDate())

    /** "Dec". */
    fun monthName(day: Day, locale: Locale = Locale.getDefault()): String = pattern("LLL", locale).format(day.toLocalDate())

    /** "M", "T", "W"... */
    fun narrowWeekday(day: Day, locale: Locale = Locale.getDefault()): String =
        DateTimeFormatter.ofPattern("EEEEE", locale).format(day.toLocalDate())
}

/** "Row 3, column 5": how TalkBack and the hint banner name a cell. */
fun cellPlace(index: Int): String = "Row ${Board.row(index) + 1}, column ${Board.col(index) + 1}"
