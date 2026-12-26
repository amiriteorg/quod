package app.quod.games.ui.me

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.quod.game.Clock
import app.quod.game.Day
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.PlayYear
import app.quod.games.ui.components.SectionLabel
import app.quod.games.ui.components.card
import app.quod.games.ui.components.currentLocale
import app.quod.games.ui.state.Days
import app.quod.games.ui.state.StoreView
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.theme
import java.time.temporal.WeekFields
import kotlin.math.floor

private val CELL = 11.dp
private val PITCH = 14.dp

/** The last year as pixels, a square a day: the more solved, the deeper the accent. SudokuGame `YearCard`. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun YearCard(store: StoreView) {
    val t = theme
    val p = t.palette
    val locale = currentLocale
    val feedback = LocalHaptics.current
    val today = store.today
    val year = remember(store.records, today, locale) { PlayYear(store.records, today, WeekFields.of(locale).firstDayOfWeek) }
    val months = remember(year) { year.monthStarts() }
    var chosen by remember(year) { mutableStateOf<Day?>(null) }
    val total = "${plural(year.solved, "puzzle")} · ${Clock.hours(year.seconds)}"

    Column(
        Modifier.fillMaxWidth().card().clearAndSetSemantics {
            contentDescription = "The last year"
            stateDescription = "${plural(year.solved, "puzzle")} on ${plural(year.days.size, "day")}, ${Clock.hours(year.seconds)} of play"
        },
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            SectionLabel("The last year", Modifier.padding(end = 12.dp))
            // The year's totals, or the day tapped.
            Text(
                chosen?.let { day ->
                    val tally = year.days[day]
                    "${Days.shortTitle(day, locale)} · " + if (tally == null) "none solved" else "${tally.solved} solved · ${Clock.format(tally.seconds)}"
                } ?: total,
                style = t.ui(13f, FontWeight.Medium), color = if (chosen == null) p.inkSoft else p.ink, maxLines = 1,
            )
        }

        val measurer = rememberTextMeasurer()
        val label = t.ui(10f, FontWeight.Medium).copy(color = p.ink.copy(alpha = 0.5f))
        val names = remember(months, label, locale) { months.map { (week, day) -> week to measurer.measure(Days.monthName(day, locale), label, maxLines = 1) } }
        val top = with(LocalDensity.current) { maxOf(16.dp, (names.maxOfOrNull { it.second.size.height } ?: 0).toDp() + 3.dp) }
        // Opens on today, the last column.
        Canvas(
            Modifier
                .horizontalScroll(rememberScrollState(initial = Int.MAX_VALUE))
                .size(PITCH * year.weeks.size - (PITCH - CELL), top + PITCH * 7 - (PITCH - CELL))
                .pointerInput(year, top) {
                    detectTapGestures { at ->
                        val pitch = PITCH.toPx()
                        val day = year.dayAt(floor(at.x / pitch).toInt(), floor((at.y - top.toPx()) / pitch).toInt()) ?: return@detectTapGestures
                        feedback.play(HapticEvent.Tick)
                        chosen = if (chosen == day) null else day
                    }
                },
        ) {
            val pitch = PITCH.toPx()
            val cell = Size(CELL.toPx(), CELL.toPx())
            val corner = CornerRadius(if (t.isPixel) 0f else 2.5.dp.toPx())
            val line = 1.5.dp.toPx()
            for ((week, name) in names) drawText(name, topLeft = Offset(week * pitch, 0f))
            year.weeks.forEachIndexed { column, week ->
                week.forEachIndexed { row, day ->
                    if (day == null) return@forEachIndexed
                    val at = Offset(column * pitch, top.toPx() + row * pitch)
                    val solved = year.days[day]?.solved ?: 0
                    drawRoundRect(
                        when (solved) {
                            0 -> p.ink.copy(alpha = if (t.isDark) 0.09f else 0.06f)
                            1 -> p.accent.copy(alpha = 0.4f)
                            2 -> p.accent.copy(alpha = 0.7f)
                            else -> p.accent
                        },
                        at, cell, corner,
                    )
                    if (day == chosen || (day == today && solved == 0)) {
                        drawRoundRect(
                            if (day == chosen) p.ink else p.accent,
                            at + Offset(line / 2, line / 2), Size(cell.width - line, cell.height - line), corner, style = Stroke(line),
                        )
                    }
                }
            }
        }
    }
}

/** The day in a square, by week and weekday, or null outside the year. */
internal fun PlayYear.dayAt(week: Int, weekday: Int): Day? = weeks.getOrNull(week)?.getOrNull(weekday)

/** Where each month is named: over the week its first day falls in, when there is room before the next and the edge. */
internal fun PlayYear.monthStarts(): List<Pair<Int, Day>> {
    var labelled = -4
    return weeks.mapIndexedNotNull { week, days ->
        val first = days.firstOrNull { it?.day == 1 }
        if (first == null || week - labelled < 3 || week >= weeks.size - 1) null
        else (week to first).also { labelled = week }
    }
}

private fun plural(count: Int, noun: String): String = "$count $noun${if (count == 1) "" else "s"}"
