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
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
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
import app.quod.game.Clock
import app.quod.games.ui.state.Days
import app.quod.engine.Difficulty
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.PuzzleKind
import app.quod.game.SudokuStore
import app.quod.games.ui.state.StoreView
import app.quod.games.ui.state.level
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.theme
import app.quod.games.ui.today.ZoomKeys
import app.quod.game.Day
import app.quod.game.Month
import app.quod.game.SolveRecord
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/** The first archived day: dailies go back to January 2024. */
val ArchiveStart: Day = Day(2024, 1, 1)

/** Time travel: every earlier daily, by month. SudokuGame `ArchiveView`. */
@Composable
fun ArchiveScreen(
    store: StoreView,
    zoomSource: @Composable (String) -> Modifier,
    onDay: (Day) -> Unit,
    modifier: Modifier = Modifier,
) {
    val today = store.today
    // Saved as the first day's key, so the page survives rotation and process death.
    var monthKey by rememberSaveable { mutableStateOf(Month(today).first.key) }
    val month = Month(Day.parse(monthKey) ?: today)
    val first = Month(ArchiveStart)
    val last = Month(today)
    val feedback = LocalHaptics.current
    var direction by remember { mutableIntStateOf(1) }
    fun step(delta: Int) {
        val next = month.adding(delta)
        if (next < first || next > last) return
        direction = delta
        feedback.play(HapticEvent.Tick)
        monthKey = next.first.key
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
                Text(Days.monthTitle(month.first, currentLocale), style = t.ui(20f, FontWeight.SemiBold), color = t.palette.ink, modifier = Modifier.weight(1f))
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
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (week in m.weeks(firstDay)) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in 0 until 7) {
                            val day = week.getOrNull(i)
                            if (day == null) Spacer(Modifier.weight(1f).height(52.dp))
                            else DayCell(
                                day, today, store.dailiesSolved(day), store.dailiesStarted(day),
                                enabled = day <= today && day >= ArchiveStart,
                                modifier = Modifier.weight(1f).then(zoomSource(ZoomKeys.day(day.key))),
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
    day: Day, today: Day, solved: Set<Difficulty>, started: Set<Difficulty>, enabled: Boolean,
    modifier: Modifier, action: () -> Unit,
) {
    val t = theme
    val p = t.palette
    val shape = RoundedCornerShape(if (t.isPixel) 1.dp else 10.dp)
    val full = solved.size == 3
    val label = "${Days.longTitle(day, currentLocale)}, ${solved.size} of 3 solved"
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
            .clearAndSetSemantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        Text(
            "${day.day}",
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
private fun Summary(store: StoreView, month: Month) {
    val t = theme
    val days = month.weeks(java.time.DayOfWeek.MONDAY).flatten().filterNotNull().filter { it <= store.today && it >= ArchiveStart }
    val complete = days.count { store.dailiesSolved(it).size == 3 }
    val any = days.count { store.dailiesSolved(it).isNotEmpty() }
    Row(Modifier.fillMaxWidth().card(14.dp)) {
        @Composable
        fun stat(value: String, label: String) = Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value, style = t.clock(22f), color = t.palette.ink)
            val style = t.ui(12f).copy(color = t.palette.inkSoft)
            BasicText(label, style = style, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.75f, maxFontSize = style.fontSize))
        }
        stat("$any", "days played")
        stat("$complete", "full sets")
        stat("${store.longestStreak}", "best ever streak")
    }
}

/** The three dailies of one day. SudokuGame `DaySheet`. */
@Composable
fun DaySheet(store: StoreView, day: Day, onReview: (SolveRecord) -> Unit, onPlay: (Difficulty) -> Unit) {
    val t = theme
    val p = t.palette
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(Days.longTitle(day, currentLocale), style = t.ui(22f, FontWeight.SemiBold), color = p.ink)
            Text(if (day == store.today) "Today’s dailies" else "Archive solves don’t extend your streak", style = t.ui(13f), color = p.inkSoft)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (d in Difficulty.entries) {
                val status = store.status(PuzzleKind.Daily(day), d)
                val record = store.record(PuzzleKind.Daily(day), d)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .pressable(scale = 0.97f, onClickLabel = if (record != null) "Look back on the solve" else null) {
                            if (record != null) onReview(record) else onPlay(d)
                        }
                        .background(p.surface, RoundedCornerShape(if (t.isPixel) 2.dp else 14.dp))
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    DifficultyDots(d.level)
                    Text(d.title, style = t.ui(17f, FontWeight.SemiBold), color = p.ink, modifier = Modifier.weight(1f))
                    when (status) {
                        is SudokuStore.Status.Solved -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            QIcon(QuodIcons.CheckCircle, p.accent, 17.dp)
                            Text(Clock.format(status.seconds), style = t.clock(15f), color = p.accent)
                            QIcon(QuodIcons.ChevronRight, p.inkFaint, 18.dp)
                        }
                        is SudokuStore.Status.Playing -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(Clock.format(status.elapsed), style = t.clock(15f, FontWeight.Normal), color = p.inkSoft)
                            ProgressRing(status.progress, Modifier.size(18.dp), lineWidth = 2.5.dp)
                        }
                        SudokuStore.Status.Fresh -> Text("Play", style = t.ui(15f, FontWeight.SemiBold), color = p.accent)
                    }
                }
            }
        }
    }
}
