package app.quod.games.ui.play

import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.ThemedBackground
import app.quod.games.ui.components.pressable
import app.quod.games.ui.state.Clock
import app.quod.games.ui.state.Days
import app.quod.games.ui.state.GameClock
import app.quod.games.ui.state.GameController
import app.quod.games.ui.state.GameUiState
import app.quod.games.ui.state.PlayPreferences
import app.quod.games.ui.state.PuzzleKind
import app.quod.games.ui.state.SolveResult
import app.quod.games.ui.theme.theme
import kotlinx.coroutines.delay

/**
 * A puzzle on screen: board above the keypad on a phone; board beside the keypad in a wide window.
 * SudokuGame `PlayView`.
 */
@Composable
fun PlayScreen(
    game: GameController,
    state: GameUiState,
    prefs: PlayPreferences,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onNext: () -> Unit,
    /** What the solve earned, once [finish] has recorded it. Kept by the caller, so it survives rotation. */
    result: SolveResult?,
    /** Record the solve (`SudokuStore.finish`); called once, when the last digit goes in. */
    finish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = theme
    val reduceMotion = rememberReduceMotion()
    var cardVisible by rememberSaveable(state.id) { mutableStateOf(false) }
    var confirmRestart by rememberSaveable { mutableStateOf(false) }
    var notQuite by remember { mutableStateOf(false) }

    // The clock runs only while the screen is in front: leaving the app pauses the game.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activity = LocalActivity.current
    DisposableEffect(lifecycle, game) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> game.setActive(true)
                Lifecycle.Event.ON_PAUSE -> game.setActive(false)
                // Leaving the app pauses; turning the phone (the activity is recreated) does not.
                Lifecycle.Event.ON_STOP -> if (activity?.isChangingConfigurations != true) game.pause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        game.setActive(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        onDispose {
            lifecycle.removeObserver(observer)
            game.setActive(false)
        }
    }
    val finishNow by rememberUpdatedState(finish)
    val wasSolvedAtOpen = remember(state.id) { state.isSolved }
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
    // A hardware keyboard drives the board (SudokuGame `PlayKeys`). Keys arrive from the activity,
    // so no focusable wrapper has to sit over the screen and swallow its accessibility labels.
    val latest by rememberUpdatedState(state)
    val keys = LocalPlayKeys.current
    DisposableEffect(keys, game) {
        keys.handler = { event -> event.type == KeyEventType.KeyDown && handleKey(event, game, latest) }
        onDispose { keys.handler = null }
    }

    Box(modifier.fillMaxSize()) {
        ThemedBackground()
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val wide = maxWidth > maxHeight * 1.1f && maxWidth >= 600.dp
            if (wide) {
                WideLayout(game, state, prefs, onBack, onSettings, onNext, { confirmRestart = true }, maxWidth, maxHeight)
            } else {
                TallLayout(game, state, prefs, onBack, onSettings, onNext, { confirmRestart = true }, regular = maxWidth >= 600.dp)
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
            result?.let { SolvedCard(it, onNext = onNext, onDone = onBack, reduceMotion = reduceMotion) }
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

/** Where the activity sends hardware key presses while a puzzle is on screen. */
class PlayKeys {
    var handler: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean)? = null
}

val LocalPlayKeys = androidx.compose.runtime.staticCompositionLocalOf { PlayKeys() }

/** The hardware-keyboard map (SudokuGame `PlayKeys`), with Ctrl in place of ⌘. */
private fun handleKey(event: androidx.compose.ui.input.key.KeyEvent, game: GameController, s: GameUiState): Boolean {
    val digitKeys = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)
    val padKeys = listOf(Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4, Key.NumPad5, Key.NumPad6, Key.NumPad7, Key.NumPad8, Key.NumPad9)
    val digit = digitKeys.indexOf(event.key).takeIf { it >= 0 } ?: padKeys.indexOf(event.key).takeIf { it >= 0 }
    if (event.isCtrlPressed) {
        return when (event.key) {
            Key.Z -> { if (event.isShiftPressed) game.redo() else game.undo(); true }
            Key.Y -> { game.redo(); true }
            else -> false
        }
    }
    if (digit != null) {
        if (event.isShiftPressed) game.toggleNote(digit + 1) else game.enter(digit + 1)
        return true
    }
    fun nextEmpty(forward: Boolean) {
        val start = s.selected ?: if (forward) -1 else 81
        for (step in 1..81) {
            val i = ((start + if (forward) step else -step) % 81 + 81) % 81
            if (s.digit(i) == 0) { game.select(i); return }
        }
    }
    when (event.key) {
        Key.DirectionUp -> game.moveSelection(-1, 0)
        Key.DirectionDown -> game.moveSelection(1, 0)
        Key.DirectionLeft -> game.moveSelection(0, -1)
        Key.DirectionRight -> game.moveSelection(0, 1)
        Key.Backspace, Key.Delete -> game.erase()
        Key.Tab -> nextEmpty(!event.isShiftPressed)
        Key.Spacebar -> game.togglePause()
        Key.Enter, Key.NumPadEnter -> if (s.hint != null) game.advanceHint() else return false
        Key.Escape -> if (s.hint != null) game.dismissHint() else return false
        Key.N -> game.toggleMode()
        Key.U, Key.Z -> game.undo()
        Key.H -> game.requestHint()
        else -> return false
    }
    return true
}

@Composable
private fun TallLayout(
    game: GameController, state: GameUiState, prefs: PlayPreferences,
    onBack: () -> Unit, onSettings: () -> Unit, onNext: () -> Unit, onRestart: () -> Unit, regular: Boolean,
) {
    Column(
        Modifier.fillMaxSize().then(if (regular) Modifier.widthIn(max = 600.dp) else Modifier).padding(horizontal = if (regular) 0.dp else 0.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TopBar(game, state, prefs, onBack, onSettings, onNext, onRestart)
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp)) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(12.dp))
                Subtitle(state, prefs, Modifier.padding(bottom = 12.dp))
                PlayBoard(game, state, prefs, Modifier.weight(1f, fill = false))
            }
        }
        Spacer(Modifier.height(10.dp))
        AnimatedVisibility(
            state.hint != null,
            enter = slideInVertically(spring(dampingRatio = 0.86f, stiffness = 270f)) { it / 2 } + fadeIn(),
            exit = slideOutVertically { it / 2 } + fadeOut(),
        ) {
            val hint = remember(state.hint) { state.hint }
            hint?.let { HintBanner(it, state.hintAffectsNotes, game, Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp)) }
        }
        Pad(state, prefs, game, modifier = Modifier.padding(horizontal = 10.dp).padding(bottom = 6.dp))
    }
}

@Composable
private fun WideLayout(
    game: GameController, state: GameUiState, prefs: PlayPreferences,
    onBack: () -> Unit, onSettings: () -> Unit, onNext: () -> Unit, onRestart: () -> Unit, width: Dp, height: Dp,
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
                Text(state.difficulty.title, style = t.ui(24f, FontWeight.SemiBold), color = t.palette.ink)
                Subtitle(state, prefs)
                if (prefs.showTimer) ClockText(state.clock, t.clock(40f, FontWeight.Medium), t.palette.ink, Modifier.padding(top = 10.dp))
            }
            Spacer(Modifier.weight(1f))
            state.hint?.let { HintBanner(it, state.hintAffectsNotes, game) }
            Pad(state, prefs, game, keyHeight = if (!compact) 54.dp else if (state.hint != null) 42.dp else 46.dp, compact = compact)
        }
    }
}

@Composable
private fun PlayBoard(game: GameController, state: GameUiState, prefs: PlayPreferences, modifier: Modifier) {
    val t = theme
    Box(modifier, contentAlignment = Alignment.Center) {
        Board(state, prefs, hidden = state.isPaused, onSelect = { game.select(it) })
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
                if (prefs.showTimer) Text(Clock.format(state.clock.elapsed(SystemClock.elapsedRealtime())), style = t.clock(15f), color = t.palette.inkSoft)
            }
        }
    }
}

@Composable
private fun Subtitle(state: GameUiState, prefs: PlayPreferences, modifier: Modifier = Modifier) {
    val t = theme
    val parts = buildList {
        add(
            when (val k = state.kind) {
                is PuzzleKind.Daily -> "Daily · ${Days.shortTitle(k.date)}"
                is PuzzleKind.Practice -> "Practice #${k.number}"
            },
        )
        if (state.mistakes > 0 && prefs.checkMistakes) add(if (state.mistakes == 1) "1 mistake" else "${state.mistakes} mistakes")
    }
    Text(parts.joinToString("  ·  "), style = t.ui(13f), color = t.palette.inkSoft, modifier = modifier)
}

/** The running clock, redrawn each second while it runs. */
@Composable
fun ClockText(clock: GameClock, style: androidx.compose.ui.text.TextStyle, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(clock) {
        now = SystemClock.elapsedRealtime()
        while (clock.isRunning) {
            val elapsedMs = ((clock.elapsed(SystemClock.elapsedRealtime())) * 1000).toLong()
            delay(1000 - elapsedMs % 1000 + 5)
            now = SystemClock.elapsedRealtime()
        }
    }
    val seconds = clock.elapsed(now)
    Text(
        Clock.format(seconds), style = style, color = color,
        modifier = modifier.semantics { contentDescription = "Time ${Clock.spoken(seconds)}" },
    )
}

@Composable
private fun TopBar(
    game: GameController, state: GameUiState, prefs: PlayPreferences,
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
                Text(state.difficulty.title, style = t.ui(17f, FontWeight.SemiBold), color = p.ink)
                if (prefs.showTimer) ClockText(state.clock, t.clock(17f, FontWeight.Medium), p.inkSoft)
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
                    MenuItem(if (state.autoNotes) QuodIcons.CheckCircle else QuodIcons.Circle, "Auto notes", accent = state.autoNotes) {
                        menu = false; game.setAutoNotes(!state.autoNotes)
                    }
                    MenuItem(QuodIcons.Redo, "Redo", enabled = state.canRedo) { menu = false; game.redo() }
                    MenuItem(QuodIcons.Restart, "Restart") { menu = false; onRestart() }
                    if (!state.kind.isDaily) MenuItem(QuodIcons.Add, "New puzzle") { menu = false; onNext() }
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
