package app.quod.games.ui.me

import app.quod.games.ui.state.spokenTime
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.quod.games.ui.components.Hairline
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.SectionLabel
import app.quod.games.ui.components.card
import app.quod.games.ui.components.pressable
import app.quod.games.ui.components.currentLocale
import app.quod.game.Clock
import app.quod.games.ui.state.Days
import app.quod.engine.Difficulty
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.HistorySource
import app.quod.game.PuzzleKind
import app.quod.game.SudokuStore
import app.quod.game.SolveHistory
import app.quod.game.SolveRecord
import app.quod.games.ui.state.StoreView
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.theme
import app.quod.games.ui.today.DifficultyPicker
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Every finished puzzle of a level: the numbers, a small trend, then the list. SudokuGame `HistoryView`. */
@Composable
fun HistoryScreen(store: StoreView, onReview: (SolveRecord) -> Unit, modifier: Modifier = Modifier) {
    var level by rememberSaveable { mutableStateOf(Difficulty.Easy) }
    var source by rememberSaveable { mutableStateOf(HistorySource.All) }
    val solves = store.history(level, source)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        DifficultyPicker(level, { level = it }) { SudokuStore.Status.Fresh }
        SourcePicker(source) { source = it }
        if (solves.isEmpty()) {
            Empty(level, source)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile("Best", store.best(level, source)?.let(Clock::format) ?: "—", Modifier.weight(1f))
                Tile("Average", store.average(level, source)?.let(Clock::format) ?: "—", Modifier.weight(1f))
                Tile("Solved", "${solves.size}", Modifier.weight(1f))
            }
            Trend(store.trend(level, source), store.average(level, source))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionLabel("Solves", Modifier.padding(start = 4.dp))
                Column(Modifier.fillMaxWidth().card(4.dp)) {
                    solves.forEachIndexed { i, r ->
                        HistoryRow(r) { onReview(r) }
                        if (i != solves.lastIndex) Hairline(start = 16.dp)
                    }
                }
            }
        }
    }
}

/** A segmented control in the app's own look. */
@Composable
private fun SourcePicker(selected: HistorySource, onSelect: (HistorySource) -> Unit) {
    val t = theme
    val feedback = LocalHaptics.current
    Row(
        Modifier.fillMaxWidth().background(t.palette.surfaceHigh, RoundedCornerShape(10.dp)).padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (s in HistorySource.entries) {
            val on = s == selected
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .background(if (on) t.palette.surface else t.palette.surfaceHigh, RoundedCornerShape(8.dp))
                    .pressable(scale = 0.97f, haptic = null, role = Role.Tab) { if (!on) { feedback.play(HapticEvent.Toggle); onSelect(s) } }
                    .semantics { this.selected = on },
                contentAlignment = Alignment.Center,
            ) { Text(s.title, style = t.ui(14f, if (on) FontWeight.SemiBold else FontWeight.Medium), color = t.palette.ink) }
        }
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier) {
    val t = theme
    Column(modifier.card(14.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label.uppercase(currentLocale), style = t.ui(10f, FontWeight.SemiBold).copy(letterSpacing = 0.1.em), color = t.palette.inkSoft)
        Text(value, style = t.clock(22f), color = t.palette.ink, maxLines = 1)
    }
}

/** The last 30 solves, oldest on the left; hollow points used hints and sit out the dashed average. */
@Composable
private fun Trend(points: List<SolveHistory.TrendPoint>, average: Double?) {
    val t = theme
    val p = t.palette
    if (points.size < 2) return
    val measurer = rememberTextMeasurer()
    val labelStyle = t.clock(10f, FontWeight.Medium).copy(color = p.inkFaint)
    val summary = buildString {
        append("${points.size} solves, from ${spokenTime(points.first().seconds)} to ${spokenTime(points.last().seconds)}")
        average?.let { append(". Unassisted average ${spokenTime(it)}") }
    }
    Column(Modifier.fillMaxWidth().card(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel("Last ${points.size} solves")
        Canvas(Modifier.fillMaxWidth().height(150.dp).clearAndSetSemantics { contentDescription = summary }) {
            val times = points.map { it.seconds }
            val lo = times.min()
            val hi = times.max()
            val pad = maxOf(15.0, (hi - lo) * 0.12)
            val yMin = maxOf(0.0, lo - pad)
            val yMax = hi + pad
            val axis = 40.dp.toPx()
            val w = size.width - axis
            val h = size.height
            fun x(i: Int) = axis + w * (i + 0.5f) / points.size
            fun y(s: Double) = (h - (s - yMin) / (yMax - yMin) * h).toFloat()
            for (k in 0..2) {
                val v = yMin + (yMax - yMin) * (0.15 + k * 0.35)
                val yy = y(v)
                drawLine(p.hairline, Offset(axis, yy), Offset(size.width, yy), 0.5.dp.toPx())
                val layout = measurer.measure(Clock.format(v), labelStyle)
                drawText(layout, topLeft = Offset(0f, yy - layout.size.height / 2f))
            }
            average?.let {
                val yy = y(it)
                drawLine(p.inkFaint, Offset(axis, yy), Offset(size.width, yy), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
            }
            val unassisted = points.withIndex().filter { !it.value.assisted }
            if (unassisted.size >= 2) {
                val path = Path()
                unassisted.forEachIndexed { n, (i, r) -> if (n == 0) path.moveTo(x(i), y(r.seconds)) else path.lineTo(x(i), y(r.seconds)) }
                drawPath(path, p.accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            points.forEachIndexed { i, r ->
                val c = Offset(x(i), y(r.seconds))
                if (!r.assisted) drawCircle(p.accent, 3.5.dp.toPx(), c)
                else drawCircle(p.inkSoft, 3.25.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
            }
        }
        Text("Oldest on the left. Hollow points used hints and sit out the average, the dashed line.", style = t.ui(12f), color = p.inkFaint)
    }
}

@Composable
private fun HistoryRow(r: SolveRecord, onReview: () -> Unit) {
    val t = theme
    val p = t.palette
    val title = when (val k = r.kind) {
        is PuzzleKind.Daily -> "Daily · ${Days.shortTitle(k.day)}"
        is PuzzleKind.Practice -> "Practice #${k.number}"
    }
    val detail = buildList {
        if (r.mistakes > 0) add("${r.mistakes} ${if (r.mistakes == 1) "mistake" else "mistakes"}")
        if (r.hints > 0) add("${r.hints} ${if (r.hints == 1) "hint" else "hints"}")
    }.joinToString(" · ").ifEmpty { "clean" }
    val finished = r.finishedAt.atZone(ZoneId.systemDefault())
    val stamp = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(currentLocale).format(finished)
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(scale = 0.98f, onClick = onReview)
            .clearAndSetSemantics {
                contentDescription = "$title, $stamp, ${spokenTime(r.seconds)}, $detail"
                role = Role.Button
                onClick(label = "Look back on the solve") { onReview(); true }
            }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                QIcon(if (r.kind.isDaily) QuodIcons.SunHorizon else QuodIcons.Grid, if (r.kind.isDaily) p.accent else p.inkSoft, 15.dp)
                Text(title, style = t.ui(15f, FontWeight.SemiBold), color = p.ink, maxLines = 1)
            }
            Text(stamp, style = t.ui(12f), color = p.inkSoft)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(Clock.format(r.seconds), style = t.clock(16f), color = p.ink)
            Text(detail, style = t.ui(11f), color = if (r.hints > 0) p.inkSoft else p.inkFaint)
        }
        Spacer(Modifier.width(6.dp))
        QIcon(QuodIcons.ChevronRight, p.inkFaint, 18.dp)
    }
}

@Composable
private fun Empty(level: Difficulty, source: HistorySource) {
    val t = theme
    Column(
        Modifier.fillMaxWidth().card(20.dp).heightIn(min = 140.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        QIcon(QuodIcons.History, t.palette.inkFaint, 30.dp)
        Text(
            if (source == HistorySource.All) "No ${level.title} solves yet." else "No ${source.title.lowercase(currentLocale)} ${level.title} solves yet.",
            style = t.ui(15f, FontWeight.SemiBold), color = t.palette.ink,
        )
        Text("Each finished puzzle lands here with its time, mistakes and hints.", style = t.ui(13f), color = t.palette.inkSoft, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
