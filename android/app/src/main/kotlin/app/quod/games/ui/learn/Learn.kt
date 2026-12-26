package app.quod.games.ui.learn

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.quod.engine.Difficulty
import app.quod.engine.Lesson
import app.quod.engine.Lessons
import app.quod.engine.Technique
import app.quod.engine.explanation
import app.quod.engine.task
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.Hint
import app.quod.game.LearnProgress
import app.quod.game.LearnStore
import app.quod.game.LessonSession
import app.quod.games.ui.components.FirstThatFits
import app.quod.games.ui.components.Hairline
import app.quod.games.ui.components.Pill
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.SectionLabel
import app.quod.games.ui.components.SheetBar
import app.quod.games.ui.components.card
import app.quod.games.ui.components.group
import app.quod.games.ui.components.pressable
import app.quod.games.ui.play.BoardFigure
import app.quod.games.ui.theme.theme

/** The way into the lessons from Today: how far along, and what comes next. SudokuGame `LearnCard`. */
@Composable
fun LearnCard(progress: LearnProgress, onOpen: () -> Unit) {
    val t = theme
    val next = progress.suggested
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(scale = 0.98f, onClick = onOpen)
            .card(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PatternThumb(next ?: Technique.Swordfish, Modifier.size(44.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Techniques", style = t.ui(17f, FontWeight.SemiBold), color = t.palette.ink)
            Text(
                when {
                    next == null -> "All of them. Even the swordfish"
                    progress.totalFound == 0 -> "Learn all eleven, up to the swordfish"
                    else -> "Next up: ${next.title}"
                },
                style = t.ui(13f), color = t.palette.inkSoft,
            )
        }
        Text(
            "${progress.totalFound}/${LearnProgress.total}", style = t.clock(13f, FontWeight.Medium), color = t.palette.inkSoft,
            modifier = Modifier.semantics { contentDescription = "${progress.totalFound} of ${LearnProgress.total} found" },
        )
        QIcon(QuodIcons.ChevronRight, t.palette.inkFaint, 20.dp)
    }
}

/** Every technique by level, with how many of its positions are found. SudokuGame `LearnView`. */
@Composable
fun TechniquesScreen(progress: LearnProgress, onOpen: (Technique) -> Unit, modifier: Modifier = Modifier) {
    val t = theme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(28.dp)) {
        Text(
            "Each has six positions from real puzzles. Find the pattern, then see why it works. A house is any row, column or box.",
            style = t.ui(15f), color = t.palette.inkSoft,
        )
        for (level in Difficulty.entries) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionLabel("${level.title} puzzles")
            val techniques = Technique.entries.filter { it.difficulty == level }
            Column(Modifier.fillMaxWidth().group()) {
                for (technique in techniques) {
                    TechniqueRow(technique, progress) { onOpen(technique) }
                    if (technique != techniques.last()) Hairline(start = 70.dp)
                }
            }
        }
    }
}

@Composable
private fun TechniqueRow(technique: Technique, progress: LearnProgress, onOpen: () -> Unit) {
    val t = theme
    val count = progress.foundCount(technique)
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(scale = 0.98f, onClick = onOpen)
            .clearAndSetSemantics {
                contentDescription = technique.title
                stateDescription = "$count of ${Lessons.perTechnique} found"
                role = Role.Button
                onClick { onOpen(); true }
            }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PatternThumb(technique, Modifier.size(40.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(technique.title, style = t.ui(16f, FontWeight.SemiBold), color = t.palette.ink)
            Pips(count, Lessons.perTechnique)
        }
        if (progress.isLearned(technique)) QIcon(QuodIcons.CheckCircle, t.palette.accent, 20.dp)
        else QIcon(QuodIcons.ChevronRight, t.palette.inkFaint, 20.dp)
    }
}

/** Small squares that fill in, like the wordmark's pixels. */
@Composable
private fun Pips(count: Int, total: Int) {
    val t = theme
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (i in 0 until total) Box(Modifier.size(7.dp).background(if (i < count) t.palette.accent else t.palette.ink.copy(alpha = 0.12f)))
    }
}

private val firstLessons: Map<Technique, Lesson> by lazy { Technique.entries.associateWith { Lessons.lessons(it).first() } }

/**
 * A technique's shape in the pixel language of the daily previews: the pattern in the accent, the
 * cells it clears in soft ink, everything else barely there.
 */
@Composable
fun PatternThumb(technique: Technique, modifier: Modifier = Modifier) {
    val t = theme
    val p = t.palette
    val lesson = firstLessons.getValue(technique)
    Canvas(modifier.clearAndSetSemantics { }) {
        val gap = size.width * 0.04f
        val cell = (size.width - 2 * gap) / 9
        val dot = cell * 0.78f
        for (index in 0 until 81) {
            val row = index / 9
            val col = index % 9
            val color = when {
                index in lesson.answer -> p.accent
                index in lesson.step.affectedCells || (lesson.step.placement != null && index in lesson.step.patternCells) -> p.ink.copy(alpha = 0.55f)
                else -> p.ink.copy(alpha = if (t.isDark) 0.1f else 0.08f)
            }
            drawRect(color, Offset(col * cell + (col / 3) * gap, row * cell + (row / 3) * gap), Size(dot, dot))
        }
    }
}

/** One technique: why it works, then its positions to find it in. SudokuGame `LessonView`. */
@Composable
fun LessonScreen(session: LessonSession, learn: LearnStore, onDone: () -> Unit) {
    val state by session.state.collectAsState()
    val progress by learn.state.collectAsState()
    // On a short phone the explanation folds away behind a button, so the board and its buttons fit.
    var showsExplanation by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        SheetBar(session.technique.title, "Done", onDone)
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            if (maxWidth > maxHeight * 1.2f) {
                // A phone on its side: the board on the left, everything else scrolling beside it.
                Row(Modifier.fillMaxSize().padding(horizontal = 20.dp).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally)) {
                    LessonBoard(session, state, Modifier.fillMaxHeight())
                    Column(Modifier.widthIn(max = 380.dp).weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Explanation(session.technique)
                        Positions(session, state, progress)
                        Footer(session, state, progress, onDone)
                    }
                }
            } else {
                @Composable
                fun Content(folds: Boolean, board: @Composable ColumnScope.() -> Unit = { LessonBoard(session, state, Modifier.fillMaxWidth()) }) = Column(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 10.dp).padding(top = 4.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(if (folds) 8.dp else 14.dp),
                ) {
                    if (!folds) Explanation(session.technique)
                    else AnimatedVisibility(showsExplanation) { Explanation(session.technique) }
                    Box(Modifier.fillMaxWidth()) {
                        Positions(session, state, progress, Modifier.align(Alignment.Center))
                        if (folds) WhyButton(showsExplanation, Modifier.align(Alignment.CenterEnd)) { showsExplanation = !showsExplanation }
                    }
                    board()
                    Footer(session, state, progress, onDone)
                }
                // Too short even so: the board gives up some of its size, as it does in play. With the
                // explanation open, or very large text, that would leave little of it, so the page scrolls.
                val shrinks = !showsExplanation && maxHeight >= 360.dp * theme.textScale
                FirstThatFits(
                    Modifier.fillMaxSize(),
                    { Content(folds = false) },
                    { Content(folds = true) },
                    {
                        if (shrinks) Content(folds = true) {
                            LessonBoard(session, state, Modifier.weight(1f, fill = false).align(Alignment.CenterHorizontally))
                        } else {
                            Box(Modifier.verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) { Content(folds = true) }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun Explanation(technique: Technique) {
    val t = theme
    Text(technique.explanation, style = t.ui(14f), color = t.palette.inkSoft, modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp))
}

@Composable
private fun WhyButton(shown: Boolean, modifier: Modifier, toggle: () -> Unit) {
    Box(
        modifier
            .size(48.dp)
            .pressable(haptic = HapticEvent.Tick, onClick = toggle)
            .semantics {
                contentDescription = "Why it works"
                stateDescription = if (shown) "Shown" else "Hidden"
            },
        contentAlignment = Alignment.Center,
    ) { QIcon(QuodIcons.Help, theme.palette.accent, 22.dp) }
}

/** The six positions: a filled square is found, the ringed one is on the board. */
@Composable
private fun Positions(session: LessonSession, state: LessonSession.State, progress: LearnProgress, modifier: Modifier = Modifier) {
    val t = theme
    Row(modifier) {
        for (lesson in session.lessons) {
            val current = lesson.index == state.index
            val found = progress.isFound(lesson)
            Box(
                Modifier
                    .size(40.dp, 48.dp)
                    .pressable(scale = 0.9f, haptic = null, role = Role.Tab) { session.go(lesson.index) }
                    .semantics {
                        contentDescription = "Position ${lesson.index + 1}"
                        stateDescription = if (found) "Found" else "Not found"
                        selected = current
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(20.dp)
                        .then(if (current) Modifier.border(1.5.dp, t.palette.ink.copy(alpha = 0.7f)) else Modifier),
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.size(12.dp).background(if (found) t.palette.accent else t.palette.ink.copy(alpha = 0.12f))) }
            }
        }
    }
}

@Composable
private fun LessonBoard(session: LessonSession, state: LessonSession.State, modifier: Modifier) {
    val lesson = state.lesson
    val revealed = state.phase != LessonSession.Phase.Looking
    // A new position starts still: nothing of the last one fades or shakes into it.
    key(lesson.id) {
        BoardFigure(
            digits = lesson.board,
            modifier = modifier,
            notes = if (session.showsNotes) lesson.candidates else emptyList(),
            picks = if (revealed) emptySet() else state.picks,
            lens = state.lens,
            hint = if (revealed) Hint(Hint.Kind.Steps(listOf(lesson.step), index = 0, stage = Hint.Stage.Detail)) else null,
            shakes = state.misses,
            onTap = { session.tap(it) },
        )
    }
}

/** Under the board: what to look for and some help, then what was found and where to go next. */
@Composable
private fun Footer(session: LessonSession, state: LessonSession.State, progress: LearnProgress, onDone: () -> Unit) {
    val t = theme
    val p = t.palette
    AnimatedContent(
        state,
        contentKey = { it.phase to it.lesson.id },
        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
        label = "footer",
    ) { now ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (now.phase == LessonSession.Phase.Looking) {
                Box(Modifier.fillMaxWidth().heightIn(min = 40.dp), contentAlignment = Alignment.Center) {
                    Text(
                        now.remark ?: session.technique.task(now.lesson.answer.size),
                        style = t.ui(15f).copy(textAlign = TextAlign.Center), color = p.ink,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (session.showsNotes) LensRow(now.lens) { session.toggleLens(it) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pill("Nudge", Modifier.weight(1f), fill = p.surface, ink = p.ink) { session.nudge() }
                    Pill("Show me", Modifier.weight(1f), fill = p.surface, ink = p.ink) { session.show() }
                }
            } else {
                val found = now.phase == LessonSession.Phase.Found
                val next = session.nextIndex
                Column(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val title = when {
                        !found -> "Here it is"
                        next == null && progress.isLearned(session.technique) -> "${session.technique.title}, learned"
                        else -> "That’s it"
                    }
                    Text(title, style = t.ui(17f, FontWeight.SemiBold), color = p.ink)
                    Text(now.lesson.step.text, style = t.ui(14f).copy(textAlign = TextAlign.Center), color = p.inkSoft)
                    now.lesson.step.eliminationSummary?.let {
                        Text(it, style = t.ui(13f).copy(textAlign = TextAlign.Center), color = p.error)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!found) Pill("Try again", Modifier.weight(1f), fill = p.surface, ink = p.ink) { session.retry() }
                    if (next != null) Pill("Next position", Modifier.weight(1f)) { session.go(next) }
                    else Pill("Done", Modifier.weight(1f), onClick = onDone)
                }
            }
        }
    }
}

/** Nine digits; one held up lights its notes everywhere, which is how these are found on paper. */
@Composable
private fun LensRow(lens: Int?, toggle: (Int) -> Unit) {
    val t = theme
    val shape = RoundedCornerShape(if (t.isPixel) 2.dp else 9.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (digit in 1..9) {
            val on = lens == digit
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .pressable(scale = 0.92f, haptic = null) { toggle(digit) }
                    .background(if (on) t.palette.accent else t.palette.surface, shape)
                    .clearAndSetSemantics {
                        contentDescription = "Highlight $digit"
                        selected = on
                        role = Role.Button
                        onClick { toggle(digit); true }
                    },
                contentAlignment = Alignment.Center,
            ) { Text("$digit", style = t.key(17f), color = if (on) t.palette.accentInk else t.palette.ink) }
        }
    }
}
