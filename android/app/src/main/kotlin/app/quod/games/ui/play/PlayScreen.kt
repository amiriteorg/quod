package app.quod.games.ui.play

import app.quod.games.ui.state.spokenTime
import java.time.Instant
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.ThemedBackground
import app.quod.games.ui.components.pressable
import app.quod.engine.Technique
import app.quod.game.Clock
import app.quod.games.ui.state.Days
import app.quod.game.GameSession
import app.quod.game.SudokuPreferences
import app.quod.game.PuzzleKind
import app.quod.games.data.SudokuRepository
import app.quod.games.ui.theme.theme
import kotlinx.coroutines.delay

/**
 * A puzzle on screen: board above the keypad on a phone; board beside the keypad in a wide window.
 * SudokuGame `PlayView`.
 */
@Composable
fun PlayScreen(
    game: GameSession,
    state: GameSession.State,
    prefs: SudokuPreferences.State,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onNext: () -> Unit,
    /** Opens the lesson on the technique a hint uses. */
    onExplain: (Technique) -> Unit,
    /** Something is open over the puzzle that hides the board (a lesson): the clock stops for it. */
    covered: Boolean,
    /** What the solve earned, once [finish] has recorded it. Kept by the caller, so it survives rotation. */
    result: SudokuRepository.Solve?,
    /** Record the solve (`SudokuStore.finish`); called once, when the last digit goes in. */
    finish: () -> Unit,
    modifier: Modifier = Modifier,
    /** The daily's rank on the day's board, once the server has it. */
    rank: app.quod.online.ScoreResult? = null,
    /** Opens the day's board from the rank. */
    onShowBoard: (() -> Unit)? = null,
    /** Looks back on this solve, from its picture on the Solved card. */
    onReview: (SudokuRepository.Solve) -> Unit = {},
) {
    val t = theme
    val reduceMotion = rememberReduceMotion()
    var cardVisible by rememberSaveable(state.game.id) { mutableStateOf(false) }
    var confirmRestart by rememberSaveable { mutableStateOf(false) }
    var notQuite by remember { mutableStateOf(false) }

    // The clock runs only while the screen is in front: leaving the app pauses the game.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activity = LocalActivity.current
    val hidden by rememberUpdatedState(covered)
    LaunchedEffect(game, covered) { game.setActive(!covered && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle, game) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> game.setActive(!hidden)
                Lifecycle.Event.ON_PAUSE -> game.setActive(false)
                // Leaving the app pauses; turning the phone (the activity is recreated) does not.
                Lifecycle.Event.ON_STOP -> if (activity?.isChangingConfigurations != true) game.pause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            game.setActive(false)
        }
    }
    val finishNow by rememberUpdatedState(finish)
    val wasSolvedAtOpen = remember(state.game.id) { state.isSolved }
    // Record the solve at once; show the card after the board's own celebration has played.
    LaunchedEffect(state.isSolved, result) {
        if (result != null && !cardVisible) {
            delay(if (reduceMotion) 300 else 1150)
            cardVisible = true
        } else if (state.isSolved && result == null && !wasSolvedAtOpen) {
            finishNow()
        }
    }
    LaunchedEffect(state.notQuite) {
        if (state.notQuite > 0) {
            notQuite = true
            delay(2600)
            notQuite = false
        }
    }
    // Turning number first off (in Settings, over the board) puts the picked-up number down.
    LaunchedEffect(prefs.numberFirst) { game.refresh() }
    // A hardware keyboard drives the board through `:game`'s PlayKeys. Keys arrive from the activity,
    // so no focusable wrapper has to sit over the screen and swallow its accessibility labels.
    val keys = LocalKeyRouter.current
    DisposableEffect(keys, game) {
        keys.handler = { event ->
            playAction(event.keyCode, event.getUnicodeChar(0), event.getUnicodeChar(event.metaState), event.metaState)
                ?.let { game.perform(it) } ?: false
        }
        onDispose { keys.handler = null }
    }

    Box(modifier.fillMaxSize()) {
        ThemedBackground()
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val wide = maxWidth > maxHeight * 1.1f && maxWidth >= 600.dp
            if (wide) {
                WideLayout(game, state, prefs, onBack, onSettings, onNext, onExplain, { confirmRestart = true }, maxWidth, maxHeight)
            } else {
                TallLayout(game, state, prefs, onBack, onSettings, onNext, onExplain, { confirmRestart = true }, regular = maxWidth >= 600.dp)
            }
        }
        AnimatedVisibility(
            notQuite,
            Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 8.dp),
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(tween(300)),
        ) {
            Row(
                Modifier
                    .background(t.palette.surfaceHigh, CircleShape)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QIcon(QuodIcons.ErrorCircle, t.palette.ink, 18.dp)
                Text("Not quite — one or more digits are wrong", style = t.ui(14f, FontWeight.SemiBold), color = t.palette.ink)
            }
        }
        AnimatedVisibility(cardVisible && result != null, enter = fadeIn(tween(300)), exit = fadeOut()) {
            result?.let { SolvedCard(it, onNext = onNext, onDone = onBack, reduceMotion = reduceMotion, rank = rank, onShowBoard = onShowBoard, onReview = { onReview(it) }) }
        }
    }

    if (confirmRestart) {
        AlertDialog(
            onDismissRequest = { confirmRestart = false },
            containerColor = t.palette.surface,
            title = { Text("Start this puzzle again?", style = t.ui(18f, FontWeight.SemiBold), color = t.palette.ink) },
            text = { Text("Your digits and notes will be cleared. The clock keeps running.", style = t.ui(15f, FontWeight.Normal), color = t.palette.inkSoft) },
            confirmButton = {
                TextButton({ confirmRestart = false; game.restart() }) { Text("Restart", style = t.ui(15f, FontWeight.SemiBold), color = t.palette.error) }
            },
            dismissButton = {
                TextButton({ confirmRestart = false }) { Text("Cancel", style = t.ui(15f, FontWeight.SemiBold), color = t.palette.ink) }
            },
        )
    }
}

/**
 * A phone: the bar, the board as wide as the screen allows, and the pad at the bottom. A hint takes
 * the tools' place, so neither the board nor the keys move for it. When a long hint needs more room
 * than is spare, the keys give up a little of their height first, and only then the board.
 */
@Composable
private fun TallLayout(
    game: GameSession, state: GameSession.State, prefs: SudokuPreferences.State,
    onBack: () -> Unit, onSettings: () -> Unit, onNext: () -> Unit, onExplain: (Technique) -> Unit, onRestart: () -> Unit, regular: Boolean,
) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.fillMaxHeight().then(if (regular) Modifier.widthIn(max = 600.dp) else Modifier)) {
            TopBar(game, state, prefs, onBack, onSettings, onNext, onRestart)
            Layout(
                content = {
                    Box(contentAlignment = Alignment.Center) { Subtitle(state, prefs) }
                    PlayBoard(game, state, prefs, Modifier)
                    AnimatedContent(
                        state.hint,
                        contentKey = { it != null },
                        contentAlignment = Alignment.BottomCenter,
                        transitionSpec = {
                            val gentle = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.9f, stiffness = 380f)
                            if (targetState != null) {
                                (slideInVertically(gentle) { it / 2 } + fadeIn()) togetherWith fadeOut(tween(120)) using SizeTransform(clip = false)
                            } else {
                                fadeIn(tween(200, delayMillis = 60)) togetherWith (slideOutVertically { it / 2 } + fadeOut(tween(160))) using SizeTransform(clip = false)
                            }
                        },
                        label = "tools",
                    ) { hint ->
                        if (hint == null) PadTools(state, game, Modifier.resting(state))
                        else HintBanner(hint, game, onExplain, Modifier.resting(state).padding(horizontal = 4.dp), enabled = !state.isPaused)
                    }
                    PadKeys(state, prefs, game, Modifier.resting(state))
                },
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp).padding(top = 12.dp, bottom = 6.dp),
            ) { (subtitle, board, upper, keys), constraints ->
                val width = constraints.maxWidth
                val height = constraints.maxHeight
                val loose = constraints.copy(minWidth = 0, minHeight = 0)
                val gap = 12.dp.roundToPx()
                val under = subtitle.measure(loose.copy(minWidth = width))
                val tools = upper.measure(loose.copy(minWidth = width))
                val room = height - under.height - tools.height - gap * 3
                val keysHeight = (room - width).coerceIn(KEYS_MIN.roundToPx(), KEYS_MAX.roundToPx())
                val side = minOf(width, room - keysHeight).coerceAtLeast(0)
                // A tall phone has height to spare: a little of it goes above, by the tools' height
                // rather than the hint's, so the board stays where it is when a hint opens.
                val spare = height - under.height - TOOLS.roundToPx() - gap * 3 - KEYS_MAX.roundToPx() - width
                val top = (spare / 3).coerceIn(0, 24.dp.roundToPx()).coerceAtMost((room - keysHeight - side).coerceAtLeast(0))
                val grid = board.measure(Constraints.fixed(side, side))
                val pad = keys.measure(Constraints.fixed(width, keysHeight))
                layout(width, height) {
                    under.place(0, top)
                    grid.place((width - side) / 2, top + under.height + gap)
                    tools.place(0, height - keysHeight - gap - tools.height)
                    pad.place(0, height - keysHeight)
                }
            }
        }
    }
}

/** The two rows of keys and the gap between them: full size, and what they shrink to for a long hint. */
private val KEYS_MAX = 128.dp
private val KEYS_MIN = 104.dp

/** The tools' row, as tall as it is without a hint in its place. */
private val TOOLS = 56.dp

@Composable
private fun WideLayout(
    game: GameSession, state: GameSession.State, prefs: SudokuPreferences.State,
    onBack: () -> Unit, onSettings: () -> Unit, onNext: () -> Unit, onExplain: (Technique) -> Unit, onRestart: () -> Unit, width: Dp, height: Dp,
) {
    // A phone on its side has little height: the title and clock move into the bar and the keys shrink.
    val compact = height < 520.dp
    val margin = if (compact) 12.dp else 24.dp
    val gap = if (compact) 28.dp else 40.dp
    val column = 320.dp
    val side = minOf(height - margin * 2, width - margin * 2 - gap - column).coerceAtLeast(0.dp)
    val t = theme
    Row(Modifier.fillMaxSize().padding(margin), horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        PlayBoard(game, state, prefs, Modifier.size(side))
        Column(Modifier.width(column).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 14.dp)) {
            TopBar(game, state, prefs, onBack, onSettings, onNext, onRestart, showTitle = compact, minHeight = if (compact) 48.dp else 56.dp)
            if (!compact) Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(state.game.difficulty.title, style = t.ui(24f, FontWeight.SemiBold), color = t.palette.ink)
                Subtitle(state, prefs)
                if (prefs.showTimer) ClockText(state, t.clock(40f, FontWeight.Medium), t.palette.ink, Modifier.padding(top = 10.dp))
            }
            Spacer(Modifier.weight(1f))
            state.hint?.let { HintBanner(it, game, onExplain, enabled = !state.isPaused) }
            Pad(state, prefs, game, keyHeight = if (!compact) 54.dp else if (state.hint != null) 42.dp else 46.dp, compact = compact)
        }
    }
}

@Composable
private fun PlayBoard(game: GameSession, state: GameSession.State, prefs: SudokuPreferences.State, modifier: Modifier) {
    val t = theme
    Box(modifier, contentAlignment = Alignment.Center) {
        SudokuBoard(state, prefs, hidden = state.isPaused, onSelect = { game.select(it) }, onTap = { game.tap(it) })
        AnimatedVisibility(
            state.isPaused,
            enter = scaleIn(spring(dampingRatio = 0.85f, stiffness = 320f), initialScale = 0.9f) + fadeIn(),
            exit = scaleOut(targetScale = 0.9f) + fadeOut(),
        ) {
            Column(
                Modifier
                    .pressable(scale = 0.94f, onClickLabel = "Resume") { game.togglePause() }
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(68.dp).background(t.palette.accent, CircleShape), contentAlignment = Alignment.Center) {
                    QIcon(QuodIcons.Play, t.palette.accentInk, 32.dp)
                }
                Text("Paused", style = t.ui(17f, FontWeight.SemiBold), color = t.palette.ink)
                if (prefs.showTimer) Text(Clock.format(state.elapsed(Instant.now())), style = t.clock(15f), color = t.palette.inkSoft)
            }
        }
    }
}

@Composable
private fun Subtitle(state: GameSession.State, prefs: SudokuPreferences.State, modifier: Modifier = Modifier) {
    val t = theme
    val parts = buildList {
        add(
            when (val k = state.game.kind) {
                is PuzzleKind.Daily -> "Daily · ${Days.shortTitle(k.day)}"
                is PuzzleKind.Practice -> "Practice #${k.number}"
            },
        )
        if (state.game.mistakes > 0 && prefs.checkMistakes) add(if (state.game.mistakes == 1) "1 mistake" else "${state.game.mistakes} mistakes")
    }
    Text(parts.joinToString("  ·  "), style = t.ui(13f), color = t.palette.inkSoft, modifier = modifier)
}

/** The running clock, redrawn each second while it runs (`GameSession.State.elapsed(now)`). */
@Composable
fun ClockText(state: GameSession.State, style: androidx.compose.ui.text.TextStyle, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(state.resumedAt, state.game.elapsed) {
        now = Instant.now()
        while (state.isClockRunning) {
            val millis = (state.elapsed(Instant.now()) * 1000).toLong()
            delay(1000 - millis % 1000 + 5)
            now = Instant.now()
        }
    }
    val seconds = state.elapsed(now)
    Text(
        Clock.format(seconds), style = style, color = color,
        modifier = modifier.semantics { contentDescription = "Time ${spokenTime(seconds)}" },
    )
}

@Composable
private fun TopBar(
    game: GameSession, state: GameSession.State, prefs: SudokuPreferences.State,
    onBack: () -> Unit, onSettings: () -> Unit, onNext: () -> Unit, onRestart: () -> Unit,
    showTitle: Boolean = true,
    minHeight: Dp = 56.dp,
) {
    val t = theme
    val p = t.palette
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = minHeight).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassButton(Modifier.semantics { contentDescription = "Back" }, onClick = onBack) {
            QIcon(QuodIcons.ChevronLeft, p.accent, 28.dp)
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (showTitle) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(state.game.difficulty.title, style = t.ui(17f, FontWeight.SemiBold), color = p.ink)
                if (prefs.showTimer) ClockText(state, t.clock(17f, FontWeight.Medium), p.inkSoft)
            }
        }
        Row(
            Modifier
                .background(p.surface, CircleShape)
                .border(0.5.dp, p.hairline, CircleShape),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(52.dp, 48.dp)
                    .pressable(enabled = !state.isSolved, scale = 0.9f, haptic = null, onClick = { game.togglePause() })
                    .semantics { contentDescription = if (state.isPaused) "Resume" else "Pause" },
                contentAlignment = Alignment.Center,
            ) { QIcon(if (state.isPaused) QuodIcons.Play else QuodIcons.Pause, if (state.isSolved) p.inkFaint else p.accent, 24.dp) }
            Box {
                Box(
                    Modifier
                        .size(52.dp, 48.dp)
                        .pressable(enabled = !state.isSolved, scale = 0.9f, haptic = null, onClick = { menu = true })
                        .semantics { contentDescription = "More" },
                    contentAlignment = Alignment.Center,
                ) { QIcon(QuodIcons.More, if (state.isSolved) p.inkFaint else p.accent, 26.dp) }
                DropdownMenu(menu, { menu = false }, containerColor = p.surface) {
                    MenuItem(if (state.game.autoNotes) QuodIcons.CheckCircle else QuodIcons.Circle, "Auto notes", accent = state.game.autoNotes) {
                        menu = false; game.setAutoNotes(!state.game.autoNotes)
                    }
                    MenuItem(QuodIcons.Restart, "Restart") { menu = false; onRestart() }
                    if (!state.game.kind.isDaily) MenuItem(QuodIcons.Add, "New puzzle") { menu = false; onNext() }
                    MenuItem(QuodIcons.Settings, "Settings") { menu = false; onSettings() }
                }
            }
        }
    }
}

@Composable
private fun MenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, enabled: Boolean = true, accent: Boolean = false, onClick: () -> Unit) {
    val t = theme
    val color = if (enabled) t.palette.ink else t.palette.inkFaint
    DropdownMenuItem(
        text = { Text(title, style = t.ui(16f, FontWeight.Normal), color = color) },
        leadingIcon = { QIcon(icon, if (accent) t.palette.accent else color, 20.dp) },
        enabled = enabled,
        onClick = onClick,
    )
}

/** A round chrome button with a hairline edge, like the iPhone's toolbar buttons. */
@Composable
fun GlassButton(modifier: Modifier = Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    val t = theme
    Box(modifier.size(48.dp).pressable(scale = 0.9f, haptic = null, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(44.dp).background(t.palette.surface, CircleShape).border(0.5.dp, t.palette.hairline, CircleShape),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}
