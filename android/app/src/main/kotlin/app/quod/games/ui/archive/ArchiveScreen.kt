package app.quod.games.ui.archive

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.quod.games.ui.components.DifficultyDots
import app.quod.games.ui.components.ProgressRing
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.ThemedTitle
import app.quod.games.ui.components.card
import app.quod.games.ui.components.pressable
import app.quod.games.ui.components.currentLocale
import app.quod.games.ui.state.Clock
import app.quod.games.ui.state.Days
import app.quod.games.ui.state.Difficulty
import app.quod.games.ui.state.HapticEvent
import app.quod.games.ui.state.PuzzleKind
import app.quod.games.ui.state.PuzzleStatus
import app.quod.games.ui.state.StoreState
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.theme
import app.quod.games.ui.today.ZoomKeys
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/** The first archived day: dailies go back to January 2024. */
val ArchiveStart: LocalDate = LocalDate.of(2024, 1, 1)

/** Time travel: every earlier daily, by month. SudokuGame `ArchiveView`. */
@Composable
fun ArchiveScreen(
    store: StoreState,
    zoomSource: @Composable (String) -> Modifier,
    onDay: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val today = store.today
    var monthKey by rememberSaveable { mutableStateOf(YearMonth.from(today).toString()) }
    val month = YearMonth.parse(monthKey)
    val first = YearMonth.from(ArchiveStart)
    val last = YearMonth.from(today)
    val feedback = LocalHaptics.current
    var direction by remember { mutableIntStateOf(1) }
    fun step(delta: Int) {
        val next = month.plusMonths(delta.toLong())
        if (next < first || next > last) return
        direction = delta
        feedback.play(HapticEvent.Tick)
        monthKey = next.toString()
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(24.dp)) {
        ThemedTitle("Archive", 40f, Modifier.padding(top = 16.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .card()
                .clipToBounds()
                .pointerInput(monthKey) {
                    var total = 0f
                    detectHorizontalDragGestures(onDragStart = { total = 0f }, onDragEnd = {
                        if (total < -40.dp.toPx()) step(1) else if (total > 40.dp.toPx()) step(-1)
                    }) { _, amount -> total += amount }
                },
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val t = theme
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Days.monthTitle(month.atDay(1)), style = t.ui(20f, FontWeight.SemiBold), color = t.palette.ink, modifier = Modifier.weight(1f))
                MonthButton(QuodIcons.ChevronLeft, "Previous month", month > first) { step(-1) }
                MonthButton(QuodIcons.ChevronRight, "Next month", month < last) { step(1) }
            }
            val firstDay = WeekFields.of(currentLocale).firstDayOfWeek
            Row {
                for (i in 0 until 7) {
                    Text(
                        firstDay.plus(i.toLong()).getDisplayName(TextStyle.SHORT, currentLocale),
                        style = t.ui(12f, FontWeight.SemiBold), color = t.palette.inkFaint,
                        modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
            AnimatedContent(
                month,
                transitionSpec = {
                    val d = direction
                    (slideInHorizontally(spring(dampingRatio = 0.88f, stiffness = 270f)) { it * d } + fadeIn()) togetherWith
                        (slideOutHorizontally(spring(dampingRatio = 0.88f, stiffness = 270f)) { -it * d } + fadeOut())
                },
                label = "month",
            ) { m ->
                val offset = (m.atDay(1).dayOfWeek.value - firstDay.value + 7) % 7
                val cells: List<LocalDate?> = List(offset) { null } + (1..m.lengthOfMonth()).map { m.atDay(it) }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (week in cells.chunked(7)) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in 0 until 7) {
                            val day = week.getOrNull(i)
                            if (day == null) Spacer(Modifier.weight(1f).height(52.dp))
                            else DayCell(
                                day, today, store.dailiesSolved(day), store.dailiesStarted(day),
                                enabled = day <= today && day >= ArchiveStart,
                                modifier = Modifier.weight(1f).then(zoomSource(ZoomKeys.day(day.toString()))),
                            ) { feedback.play(HapticEvent.Tick); onDay(day) }
                        }
                    }
                }
            }
        }
        Summary(store, month)
    }
}

@Composable
private fun MonthButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, action: () -> Unit) {
    val t = theme
    Box(
        Modifier.size(48.dp).pressable(enabled = enabled, haptic = null, onClick = action).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(36.dp).background(t.palette.background.copy(alpha = 0.7f), CircleShape), contentAlignment = Alignment.Center) {
            QIcon(icon, if (enabled) t.palette.ink else t.palette.inkFaint, 22.dp)
        }
    }
}

@Composable
private fun DayCell(
    day: LocalDate, today: LocalDate, solved: Set<Difficulty>, started: Set<Difficulty>, enabled: Boolean,
    modifier: Modifier, action: () -> Unit,
) {
    val t = theme
    val p = t.palette
    val shape = RoundedCornerShape(if (t.isPixel) 1.dp else 10.dp)
    val full = solved.size == 3
    Column(
        modifier
            .height(52.dp)
            .pressable(enabled = enabled, scale = 0.9f, haptic = null, onClick = action)
            .then(
                when {
                    full -> Modifier.background(p.accent, shape)
                    day == today -> Modifier.border(1.5.dp, p.accent, shape)
                    solved.isNotEmpty() -> Modifier.background(p.accent.copy(alpha = 0.14f), shape)
                    else -> Modifier
                },
            )
            .clearAndSetSemantics { contentDescription = "${Days.longTitle(day)}, ${solved.size} of 3 solved" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        Text(
            "${day.dayOfMonth}",
            style = t.clock(15f, if (day == today) FontWeight.SemiBold else FontWeight.Normal),
            color = if (full) p.accentInk else if (enabled) p.ink else p.inkFaint,
        )
        if (enabled) Row(horizontalArrangement = Arrangement.spacedBy(2.5.dp)) {
            for (d in Difficulty.entries) {
                val color = when {
                    full -> p.accentInk.copy(alpha = 0.85f)
                    d in solved -> p.accent
                    d in started -> p.accent.copy(alpha = 0.4f)
                    else -> p.hairline
                }
                Box(Modifier.size(4.5.dp).background(color, CircleShape))
            }
        } else Spacer(Modifier.height(4.5.dp))
    }
}

@Composable
private fun Summary(store: StoreState, month: YearMonth) {
    val t = theme
    val days = (1..month.lengthOfMonth()).map { month.atDay(it) }.filter { it <= store.today && it >= ArchiveStart }
    val complete = days.count { store.dailiesSolved(it).size == 3 }
    val any = days.count { store.dailiesSolved(it).isNotEmpty() }
    Row(Modifier.fillMaxWidth().card(14.dp)) {
        @Composable
        fun stat(value: String, label: String) = Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value, style = t.clock(22f), color = t.palette.ink)
            Text(label, style = t.ui(12f), color = t.palette.inkSoft)
        }
        stat("$any", "days played")
        stat("$complete", "full sets")
        stat("${store.longestStreak}", "longest streak")
    }
}

/** The three dailies of one day. SudokuGame `DaySheet`. */
@Composable
fun DaySheet(store: StoreState, day: LocalDate, onPlay: (Difficulty) -> Unit) {
    val t = theme
    val p = t.palette
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(Days.longTitle(day), style = t.ui(22f, FontWeight.SemiBold), color = p.ink)
            Text(if (day == store.today) "Today’s dailies" else "Archive solves don’t extend your streak", style = t.ui(13f), color = p.inkSoft)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (d in Difficulty.entries) {
                val status = store.status(PuzzleKind.Daily(day), d)
                val solved = status is PuzzleStatus.Solved
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .pressable(enabled = !solved, scale = 0.97f) { onPlay(d) }
                        .background(p.surface, RoundedCornerShape(if (t.isPixel) 2.dp else 14.dp))
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    DifficultyDots(d.level)
                    Text(d.title, style = t.ui(17f, FontWeight.SemiBold), color = p.ink, modifier = Modifier.weight(1f))
                    when (status) {
                        is PuzzleStatus.Solved -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            QIcon(QuodIcons.CheckCircle, p.accent, 17.dp)
                            Text(Clock.format(status.seconds), style = t.clock(15f), color = p.accent)
                        }
                        is PuzzleStatus.Playing -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(Clock.format(status.elapsed), style = t.clock(15f, FontWeight.Normal), color = p.inkSoft)
                            ProgressRing(status.progress, Modifier.size(18.dp), lineWidth = 2.5.dp)
                        }
                        PuzzleStatus.Fresh -> Text("Play", style = t.ui(15f, FontWeight.SemiBold), color = p.accent)
                    }
                }
            }
        }
    }
}
