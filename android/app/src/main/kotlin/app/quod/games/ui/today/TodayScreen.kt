package app.quod.games.ui.today

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.quod.games.ui.components.DifficultyDots
import app.quod.games.ui.components.Hairline
import app.quod.games.ui.components.ProgressRing
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.QuodWordmark
import app.quod.games.ui.components.SectionLabel
import app.quod.games.ui.components.ThemedTitle
import app.quod.games.ui.components.card
import app.quod.games.ui.components.group
import app.quod.games.ui.components.pressable
import app.quod.games.ui.components.currentLocale
import app.quod.game.Clock
import app.quod.games.ui.state.Days
import app.quod.engine.Difficulty
import app.quod.game.LearnProgress
import app.quod.game.SavedGame
import app.quod.games.ui.learn.LearnCard
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.game.PuzzleKind
import app.quod.game.SolveRecord
import app.quod.game.SolveStory
import app.quod.game.SudokuStore
import app.quod.games.ui.review.Fingerprint
import app.quod.games.ui.state.StoreView
import app.quod.games.ui.state.level
import app.quod.games.ui.state.spokenTime
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.theme
import kotlin.math.roundToInt

/** Where a puzzle zooms out of: the shared-element keys Today, Archive and Play agree on. */
object ZoomKeys {
    const val DAILY = "daily"
    const val CONTINUE = "continue"
    fun practice(d: Difficulty) = "practice-${d.rawValue}"
    fun day(key: String) = "day-$key"
}

/**
 * Today: the three dailies with their status, a continue card, and practice by level.
 * SudokuGame `TodayView`.
 */
@Composable
fun TodayScreen(
    store: StoreView,
    /** Today's grids, by level, once composed. */
    previews: Map<Difficulty, List<Int>>,
    /** How today's solved dailies were filled in, by level. */
    stories: Map<Difficulty, SolveStory>,
    zoomSource: @Composable (key: String) -> Modifier,
    /** Looks back on a solved daily. */
    onReview: (SolveRecord) -> Unit,
    onPlayDaily: (Difficulty) -> Unit,
    onContinue: (SavedGame) -> Unit,
    onPractice: (Difficulty) -> Unit,
    /** Lessons found so far, and the way to them. */
    learn: LearnProgress,
    onLearn: () -> Unit,
    onStreak: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val today = store.today
    var selected by rememberSaveable(today.key) {
        mutableStateOf(Difficulty.entries.firstOrNull { it !in store.dailiesSolved(today) } ?: Difficulty.Medium)
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(28.dp)) {
        Header(store, onStreak, onSettings)
        DailyCard(store, previews, stories, selected, { selected = it }, zoomSource, onReview, onPlayDaily)
        store.continued?.let { open -> ContinueCard(open, zoomSource(ZoomKeys.CONTINUE)) { onContinue(open) } }
        Practice(store, zoomSource, onPractice)
        LearnCard(learn, onLearn)
    }
}

@Composable
private fun Header(store: StoreView, onStreak: () -> Unit, onSettings: () -> Unit) {
    val t = theme
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            QuodWordmark(16.dp, Modifier.padding(bottom = 4.dp))
            Text(
                Days.longTitle(store.today, currentLocale).uppercase(currentLocale),
                style = t.ui(13f, FontWeight.SemiBold).copy(letterSpacing = 0.077.em),
                color = t.palette.inkSoft,
            )
            ThemedTitle("Today", 40f)
        }
        Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            StreakBadge(store.currentStreak, store.dailiesSolved(store.today).isNotEmpty(), Modifier.pressable(scale = 0.94f, onClickLabel = "Open Me", onClick = onStreak))
            Box(
                Modifier
                    .size(48.dp)
                    .pressable(scale = 0.9f, onClickLabel = null, onClick = onSettings)
                    .semantics { contentDescription = "Settings" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(40.dp).background(t.palette.surface, CircleShape).border(0.5.dp, t.palette.hairline, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { QIcon(QuodIcons.Settings, t.palette.ink, 21.dp) }
            }
        }
    }
}

/** QuodCore-adjacent `StreakBadge`: the flame and the count. */
@Composable
fun StreakBadge(count: Int, doneToday: Boolean, modifier: Modifier = Modifier) {
    val t = theme
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clearAndSetSemantics { contentDescription = "$count-day streak" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .background(t.palette.surface, CircleShape)
                .border(0.5.dp, t.palette.hairline, CircleShape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QIcon(if (doneToday) QuodIcons.FlameFill else QuodIcons.Flame, if (count > 0) t.palette.accent else t.palette.inkFaint, 19.dp)
            AnimatedContent(count, transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.8f)) togetherWith fadeOut() }, label = "streak") {
                Text("$it", style = t.clock(17f), color = t.palette.ink)
            }
        }
    }
}

@Composable
private fun DailyCard(
    store: StoreView,
    previews: Map<Difficulty, List<Int>>,
    stories: Map<Difficulty, SolveStory>,
    selected: Difficulty,
    onSelect: (Difficulty) -> Unit,
    zoomSource: @Composable (String) -> Modifier,
    onReview: (SolveRecord) -> Unit,
    onPlay: (Difficulty) -> Unit,
) {
    val t = theme
    val today = store.today
    val kind = PuzzleKind.Daily(today)
    Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Daily puzzles", Modifier.weight(1f))
            Text("Same grids for everyone", style = t.ui(12f), color = t.palette.inkSoft, maxLines = 1)
        }
        DifficultyPicker(selected, onSelect) { store.status(kind, it) }
        AnimatedContent(
            selected,
            transitionSpec = {
                (fadeIn(tween(220)) + scaleIn(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.92f)) togetherWith fadeOut(tween(120))
            },
            label = "daily",
        ) { level ->
            val levelStatus = store.status(kind, level)
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                val picture = Modifier.size(128.dp).then(if (level == selected) zoomSource(ZoomKeys.DAILY) else Modifier)
                val solved = levelStatus is SudokuStore.Status.Solved
                val story = stories[level]
                if (solved && story != null) Fingerprint(story.givens, story.order, picture)
                else MiniGrid(givens = previews[level], values = store.game(kind, level)?.values, solved = solved, modifier = picture)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(level.title, style = t.ui(22f, FontWeight.SemiBold), color = t.palette.ink)
                    Text(level.summary, style = t.ui(14f), color = t.palette.inkSoft)
                    store.best(level, dailyOnly = true)?.let {
                        Text("Daily best ${Clock.format(it)}", style = t.clock(13f, FontWeight.Medium), color = t.palette.inkSoft)
                    }
                    Spacer(Modifier.height(6.dp))
                    PlayButton(levelStatus, onReview = { store.record(kind, level)?.let(onReview) }) { onPlay(level) }
                }
            }
        }
    }
}

/** Three levels with a small status mark each; the selection slides. */
@Composable
fun DifficultyPicker(selected: Difficulty, onSelect: (Difficulty) -> Unit, status: (Difficulty) -> SudokuStore.Status) {
    val t = theme
    val feedback = LocalHaptics.current
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .background(t.palette.background.copy(alpha = if (t.isDark) 0.8f else 0.7f), CircleShape)
            .padding(3.dp),
    ) {
        val segment = (maxWidth - 8.dp) / 3
        val offset by androidx.compose.animation.core.animateDpAsState(
            (segment + 4.dp) * selected.ordinal,
            spring(dampingRatio = 0.82f, stiffness = 380f),
            label = "thumb",
        )
        Box(Modifier.offset { IntOffset(offset.roundToPx(), 0) }.width(segment).height(44.dp).background(t.palette.accent, if (t.isPixel) RoundedCornerShape(2.dp) else CircleShape))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (d in Difficulty.entries) {
                val on = d == selected
                Row(
                    Modifier
                        .width(segment)
                        .height(44.dp)
                        .pressable(scale = 0.96f, haptic = null, role = Role.Tab) {
                            if (!on) {
                                feedback.play(HapticEvent.Tick)
                                onSelect(d)
                            }
                        }
                        .semantics {
                            this.selected = on
                            spokenStatus(status(d))?.let { stateDescription = it }
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusMark(status(d), onAccent = on)
                    if (status(d) !is SudokuStore.Status.Fresh) Spacer(Modifier.width(5.dp))
                    Text(d.title, style = t.ui(14f, FontWeight.SemiBold), color = if (on) t.palette.accentInk else t.palette.ink, maxLines = 1)
                }
            }
        }
    }
}

/** How far a level is, in words: its mark says it to those who see it. */
internal fun spokenStatus(status: SudokuStore.Status): String? = when (status) {
    SudokuStore.Status.Fresh -> null
    is SudokuStore.Status.Playing -> "${(status.progress * 100).roundToInt()} percent done"
    is SudokuStore.Status.Solved -> "Solved in ${spokenTime(status.seconds)}"
}

@Composable
fun StatusMark(status: SudokuStore.Status, onAccent: Boolean = false) {
    val t = theme
    val color = if (onAccent) t.palette.accentInk else t.palette.accent
    when (status) {
        is SudokuStore.Status.Solved -> QIcon(QuodIcons.CheckCircle, color, 14.dp)
        is SudokuStore.Status.Playing -> ProgressRing(status.progress, Modifier.size(12.dp), lineWidth = 2.dp, tint = color)
        SudokuStore.Status.Fresh -> Unit
    }
}

@Composable
fun PlayButton(status: SudokuStore.Status, onReview: () -> Unit, onPlay: () -> Unit) {
    val t = theme
    when (status) {
        is SudokuStore.Status.Solved -> Row(
            Modifier
                .heightIn(min = 48.dp)
                .pressable(scale = 0.97f, onClickLabel = "Look back on the solve", onClick = onReview)
                .semantics(mergeDescendants = true) { contentDescription = "Solved in ${spokenTime(status.seconds)}" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            QIcon(QuodIcons.Check, t.palette.accent, 18.dp)
            val style = t.ui(15f, FontWeight.SemiBold).copy(color = t.palette.accent)
            BasicText(
                "Solved in ${Clock.format(status.seconds)}", Modifier.weight(1f, fill = false).clearAndSetSemantics { }, style = style, maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.7f, maxFontSize = style.fontSize),
            )
            QIcon(QuodIcons.ChevronRight, t.palette.accent.copy(alpha = 0.6f), 18.dp)
        }
        else -> {
            val title = if (status is SudokuStore.Status.Playing) "Resume · ${Clock.format(status.elapsed)}" else "Play"
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .pressable(scale = 0.94f, onClick = onPlay)
                    .background(t.palette.accent, if (t.isPixel) RoundedCornerShape(2.dp) else CircleShape)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                QIcon(QuodIcons.Play, t.palette.accentInk, 18.dp)
                // "Resume · 12:34" is wider than the column beside the preview at large text sizes:
                // keep it to one line and let it shrink a little rather than wrap (iOS minimumScaleFactor 0.7).
                val style = t.ui(16f, FontWeight.SemiBold).copy(color = t.palette.accentInk)
                BasicText(
                    title, style = style, maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.7f, maxFontSize = style.fontSize),
                )
            }
        }
    }
}

@Composable
private fun ContinueCard(game: SavedGame, zoom: Modifier, onOpen: () -> Unit) {
    val t = theme
    val place = when (val k = game.kind) {
        is PuzzleKind.Daily -> "Daily ${Days.shortTitle(k.day)}"
        is PuzzleKind.Practice -> "Practice #${k.number}"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(scale = 0.98f, onClick = onOpen)
            .then(zoom)
            .card(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ProgressRing(game.progress, Modifier.size(36.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Continue ${game.difficulty.title.lowercase(currentLocale)}", style = t.ui(16f, FontWeight.SemiBold), color = t.palette.ink)
            Text("$place · ${Clock.format(game.elapsed)}", style = t.clock(13f, FontWeight.Normal), color = t.palette.inkSoft)
        }
        QIcon(QuodIcons.ChevronRight, t.palette.inkFaint, 20.dp)
    }
}

@Composable
private fun Practice(store: StoreView, zoomSource: @Composable (String) -> Modifier, onPractice: (Difficulty) -> Unit) {
    val t = theme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel("Practice")
        Column(Modifier.fillMaxWidth().group()) {
            for (d in Difficulty.entries) {
                PracticeRow(d, store, zoomSource(ZoomKeys.practice(d))) { onPractice(d) }
                if (d != Difficulty.Hard) Hairline(start = 16.dp)
            }
        }
        Text("Unlimited puzzles, graded by the techniques they need.", style = t.ui(12f), color = t.palette.inkSoft, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun PracticeRow(difficulty: Difficulty, store: StoreView, zoom: Modifier, onOpen: () -> Unit) {
    val t = theme
    val open = store.practiceInProgress(difficulty)
    Row(
        Modifier
            .fillMaxWidth()
            .then(zoom)
            .pressable(scale = 0.98f, onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DifficultyDots(difficulty.level)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(difficulty.title, style = t.ui(17f, FontWeight.SemiBold), color = t.palette.ink)
            Text(
                open?.let { "In progress · ${Clock.format(it.elapsed)}" } ?: difficulty.summary,
                style = t.ui(13f),
                color = if (open == null) t.palette.inkSoft else t.palette.accent,
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(store.best(difficulty)?.let(Clock::format) ?: "—", style = t.clock(17f), color = t.palette.ink)
            Text("Best", style = t.ui(11f), color = t.palette.inkFaint)
        }
        QIcon(QuodIcons.ChevronRight, t.palette.inkFaint, 20.dp)
    }
}

/**
 * A thumbnail of a puzzle in the wordmark's pixel language: one square per cell, clues in soft
 * ink, progress in the accent, empty cells barely there; boxes set apart by space, not lines.
 */
@Composable
fun MiniGrid(givens: List<Int>?, values: List<Int>?, solved: Boolean, modifier: Modifier = Modifier) {
    val t = theme
    val p = t.palette
    Canvas(modifier.alpha(if (givens == null) 0.3f else 1f).clearAndSetSemantics { }) {
        val boxGap = size.width * 0.035f
        val cell = (size.width - 2 * boxGap) / 9
        val dot = cell * 0.74f
        val ink = Path()
        val progress = Path()
        val empty = Path()
        for (index in 0 until 81) {
            val row = index / 9
            val col = index % 9
            val x = col * cell + (col / 3) * boxGap + (cell - dot) / 2
            val y = row * cell + (row / 3) * boxGap + (cell - dot) / 2
            val rect = androidx.compose.ui.geometry.Rect(Offset(x, y), Size(dot, dot))
            when {
                (givens?.get(index) ?: 0) != 0 -> ink.addRect(rect)
                solved || (values?.get(index) ?: 0) != 0 -> progress.addRect(rect)
                else -> empty.addRect(rect)
            }
        }
        drawPath(empty, p.ink.copy(alpha = if (t.isDark) 0.07f else 0.06f))
        drawPath(ink, p.ink.copy(alpha = 0.62f))
        drawPath(progress, p.accent)
    }
}
