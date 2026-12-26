package app.quod.games.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.quod.engine.Board
import app.quod.engine.Technique
import app.quod.engine.inSentence
import app.quod.game.Clock
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.SolveRecord
import app.quod.game.SolveShare
import app.quod.game.SolveStory
import app.quod.games.data.SudokuRepository
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.SectionLabel
import app.quod.games.ui.components.SheetBar
import app.quod.games.ui.components.Stat
import app.quod.games.ui.components.StatRow
import app.quod.games.ui.components.card
import app.quod.games.ui.components.pressable
import app.quod.games.ui.play.BoardFigure
import app.quod.games.ui.state.Days
import app.quod.games.ui.state.spokenTime
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.theme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** A finished puzzle being looked back on, and where in its replay we are. Outlives the screen turning. */
class ReviewState(val record: SolveRecord) {
    /** Null while the puzzle is fetched and graded. */
    var review by mutableStateOf<SudokuRepository.Review?>(null)
        private set

    /** How many of the solve's events are on the board. */
    var position by mutableIntStateOf(0)
        private set
    var isPlaying by mutableStateOf(false)
        private set

    private val end: Int get() = review?.story?.events?.size ?: 0

    fun show(review: SudokuRepository.Review) {
        this.review = review
        position = end
    }

    fun togglePlay() {
        if (!isPlaying && position >= end) position = 0
        isPlaying = !isPlaying
    }

    /** Go to a moment, which stops the replay. */
    fun seek(to: Int) {
        isPlaying = false
        position = to.coerceIn(0, end)
    }

    /** A beat of the replay: one more event on the board, and true when it was the last. Nothing once stopped. */
    fun step(): Boolean {
        if (!isPlaying) return false
        position++
        if (position >= end) isPlaying = false
        return !isPlaying
    }
}

/** A finished puzzle, looked back on: the solve replayed, its pace, and where it slowed down. SudokuGame `ReviewView`. */
@Composable
fun ReviewScreen(state: ReviewState, onLesson: (Technique) -> Unit, onDone: () -> Unit) {
    val t = theme
    val feedback = LocalHaptics.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val record = state.record
    val review = state.review
    val story = review?.story

    // The whole solve in about twelve seconds, one digit at a time, whatever it took.
    LaunchedEffect(state.isPlaying, story) {
        if (!state.isPlaying || story == null) return@LaunchedEffect
        val beat = (12_000L / story.events.size).coerceIn(50, 350)
        while (state.isPlaying) {
            delay(beat)
            if (state.step()) feedback.play(HapticEvent.UnitComplete)
        }
    }

    @Composable
    fun Details() {
        if (story != null) {
            Player(state, story)
        } else if (review != null) {
            Text(
                "This one was solved on another device, or before Quod kept replays. The finished grid is all there is.",
                style = t.ui(13f), color = t.palette.inkSoft, modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            )
        }
        StatRow(
            listOf(
                Stat(Clock.format(record.seconds), "Time", spoken = spokenTime(record.seconds)),
                Stat("${record.mistakes}", if (record.mistakes == 1) "Mistake" else "Mistakes"),
                Stat("${record.hints}", if (record.hints == 1) "Hint" else "Hints"),
            ),
            // The hardest step is a way to its lesson.
            Stat(review?.hardest?.title ?: "—", "Hardest step", onClick = review?.hardest?.let { technique -> { onLesson(technique) } }),
            Modifier.fillMaxWidth().card(14.dp),
        )
        review?.pause?.let { Slowest(it, state, onLesson) }
    }

    Column(Modifier.fillMaxSize()) {
        SheetBar(SolveShare.title(record) { Days.shortTitle(it) }, "Done", onDone, leading = {
            Box(
                Modifier
                    .size(48.dp)
                    .pressable(enabled = review != null, scale = 0.9f, haptic = null) {
                        scope.launch { shareSolve(context, record, review?.givens, story?.order, streak = null, look = t) }
                    }
                    .semantics { contentDescription = "Share" },
                contentAlignment = Alignment.Center,
            ) { QIcon(QuodIcons.Share, if (review != null) t.palette.accent else t.palette.inkFaint, 22.dp) }
        })
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            if (maxWidth > maxHeight * 1.2f) {
                // A phone on its side: the board on the left, the rest scrolling beside it.
                Row(Modifier.fillMaxSize().padding(horizontal = 20.dp).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally)) {
                    ReviewBoard(state, Modifier.fillMaxHeight())
                    Column(Modifier.widthIn(max = 420.dp).weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) { Details() }
                }
            } else {
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .padding(top = 6.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    ReviewBoard(state, Modifier.fillMaxWidth())
                    Details()
                }
            }
        }
    }
}

@Composable
private fun ReviewBoard(state: ReviewState, modifier: Modifier) {
    val review = state.review
    val story = review?.story
    val position = state.position
    val digits = remember(story, review, position) { story?.board(position) ?: review?.solution ?: List(81) { 0 } }
    val running = story != null && position > 0 && position < story.events.size
    val current = if (running) story.events[position - 1] else null
    // Stopped at the longest pause, point at the cell it was waiting for.
    val waiting = review?.pause?.takeIf { running && !state.isPlaying && it.after == position }?.event?.cell
    BoardFigure(
        digits = digits,
        modifier = modifier.alpha(if (review == null) 0.4f else 1f),
        isGiven = { (review?.givens?.get(it) ?: 0) != 0 },
        picks = setOfNotNull(waiting ?: current?.cell),
        wrong = if (review == null) emptySet() else (0 until 81).filterTo(HashSet()) { digits[it] != 0 && digits[it] != review.solution[it] },
        entries = if (current != null) mapOf(current.cell to position) else emptyMap(),
    )
}

@Composable
private fun Player(state: ReviewState, story: SolveStory) {
    val t = theme
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier
                .size(48.dp)
                .pressable(scale = 0.92f, haptic = HapticEvent.Toggle) { state.togglePlay() }
                .background(t.palette.accent, if (t.isPixel) RoundedCornerShape(2.dp) else CircleShape)
                .semantics { contentDescription = if (state.isPlaying) "Pause the replay" else "Replay the solve" },
            contentAlignment = Alignment.Center,
        ) { QIcon(if (state.isPlaying) QuodIcons.Pause else QuodIcons.Play, t.palette.accentInk, 24.dp) }
        PaceTrack(story, total = maxOf(state.record.seconds, 1.0), state.position, { state.seek(it) }, Modifier.weight(1f).height(48.dp))
        val seconds = when (state.position) {
            0 -> 0.0
            story.events.size -> state.record.seconds
            else -> story.events[state.position - 1].seconds.toDouble()
        }
        // As wide as the longest it will say, so the line beside it keeps its length.
        Text(
            Clock.format(seconds), style = t.clock(14f, FontWeight.Medium).copy(textAlign = TextAlign.End), color = t.palette.inkSoft,
            modifier = Modifier.widthIn(min = 46.dp).semantics { contentDescription = "Time ${spokenTime(seconds)}" },
        )
    }
}

/** Digits placed over time, as a line to drag along: flat where the solve stood still. */
@Composable
private fun PaceTrack(story: SolveStory, total: Double, position: Int, onSeek: (Int) -> Unit, modifier: Modifier) {
    val t = theme
    val p = t.palette
    val feedback = LocalHaptics.current
    val points = remember(story, total) { pace(story, total) }
    val now by rememberUpdatedState(position)
    val seek by rememberUpdatedState(onSeek)
    val count = story.events.size
    Canvas(
        modifier
            .pointerInput(story, total) {
                fun go(x: Float) {
                    val seconds = x / maxOf(1, size.width) * total
                    val next = story.events.indexOfLast { it.seconds <= seconds } + 1
                    if (next != now) {
                        seek(next)
                        feedback.play(HapticEvent.Tick)
                    }
                }
                awaitEachGesture {
                    // Taken at once, so neither the page nor the sheet under it moves with the finger.
                    val down = awaitFirstDown().also { it.consume() }
                    go(down.position.x)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()
                        go(change.position.x)
                    }
                }
            }
            .clearAndSetSemantics {
                contentDescription = "Moment in the solve"
                stateDescription = "$position of $count moves"
                progressBarRangeInfo = ProgressBarRangeInfo(position.toFloat(), 0f..count.toFloat(), steps = 9)
                setProgress { to -> onSeek(to.roundToInt()); true }
            },
    ) {
        val inset = 6.dp.toPx()
        fun at(i: Int) = Offset(size.width * points[i].x, size.height - inset - (size.height - inset * 2) * points[i].y)
        // Steps, not slopes: nothing happens between two digits.
        fun line(upTo: Int) = Path().apply {
            var last = at(0)
            moveTo(last.x, last.y)
            for (i in 1..upTo) {
                val next = at(i)
                lineTo(next.x, last.y)
                lineTo(next.x, next.y)
                last = next
            }
        }
        val whole = line(count)
        drawPath(Path().apply { addPath(whole); lineTo(at(count).x, size.height); lineTo(at(0).x, size.height); close() }, p.accent.copy(alpha = 0.12f))
        drawPath(whole, p.accent.copy(alpha = 0.4f), style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
        drawPath(line(position), p.accent, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val knob = 10.dp.toPx()
        val cursor = at(position)
        drawRoundRect(p.accent, Offset(cursor.x - knob / 2, cursor.y - knob / 2), Size(knob, knob), CornerRadius(if (t.isPixel) 0f else knob / 2))
    }
}

/** One point per event, after the start: how far along the clock, and how much of the board is filled, both 0 to 1. */
internal fun pace(story: SolveStory, total: Double): List<Offset> {
    val board = story.opening.toMutableList()
    val start = board.count { it != 0 }
    val span = maxOf(1, 81 - start).toFloat()
    var filled = start
    return listOf(Offset(0f, 0f)) + story.events.map { event ->
        filled += (if (event.digit != 0) 1 else 0) - (if (board[event.cell] != 0) 1 else 0)
        board[event.cell] = event.digit
        Offset((event.seconds / total).toFloat().coerceAtMost(1f), (filled - start) / span)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Slowest(pause: SolveStory.Pause, state: ReviewState, onLesson: (Technique) -> Unit) {
    val t = theme
    Column(Modifier.fillMaxWidth().card(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Longest pause")
        Text(pauseText(pause), style = t.ui(15f), color = t.palette.ink)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SmallPill("See the board then") { state.seek(pause.after) }
            pause.technique?.let { technique -> SmallPill(technique.title, "Learn ${technique.title}") { onLesson(technique) } }
        }
    }
}

/** What the longest pause was before, and what there was to find. */
internal fun pauseText(pause: SolveStory.Pause): String {
    val place = "row ${Board.row(pause.event.cell) + 1}, column ${Board.col(pause.event.cell) + 1}"
    val helped = if (pause.event.byHint) ", with a hint" else ""
    val technique = pause.technique
    val found = when {
        technique == null -> ""
        technique > Technique.HiddenSingle -> " There was ${technique.inSentence} to find."
        else -> " It was a single all along."
    }
    return "${Clock.format(pause.seconds.toDouble())} before the ${pause.event.digit} in $place$helped.$found"
}

@Composable
private fun SmallPill(title: String, label: String = title, onClick: () -> Unit) {
    val t = theme
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .pressable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title, style = t.ui(14f, FontWeight.SemiBold), color = t.palette.ink,
            modifier = Modifier
                .clearAndSetSemantics { }
                .background(t.palette.surfaceHigh, if (t.isPixel) RoundedCornerShape(2.dp) else CircleShape)
                .padding(horizontal = 14.dp, vertical = 9.dp),
        )
    }
}
