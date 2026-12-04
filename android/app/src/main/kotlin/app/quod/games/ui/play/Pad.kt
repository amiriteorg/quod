package app.quod.games.ui.play

import app.quod.games.ui.state.cellPlace
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.quod.games.ui.components.PixelText
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.pressable
import app.quod.game.GameSession
import app.quod.game.Hint
import app.quod.game.InputMode
import app.quod.game.KeyCount
import app.quod.game.SudokuPreferences
import app.quod.engine.Step
import app.quod.engine.Technique
import app.quod.games.ui.theme.theme
import app.quod.engine.Board

/**
 * Tools above, then two rows of keys like a phone keypad: 1–5, then 6–9 and erase; Auto notes below.
 * Every numeral stays centered in its key; in pencil mode it steps down to note scale.
 * SudokuGame `PadView`.
 */
@Composable
fun Pad(
    state: GameSession.State,
    prefs: SudokuPreferences.State,
    game: GameSession,
    keyHeight: Dp = 58.dp,
    modifier: Modifier = Modifier,
    /** Short windows (a phone on its side): tighter spacing, and Auto notes gives way to an open hint. */
    compact: Boolean = false,
) {
    val enabled = !state.isPaused && !state.isSolved
    val alpha by animateFloatAsState(if (state.isPaused) 0.35f else if (state.isSolved) 0.4f else 1f, tween(200), label = "pad")
    Column(modifier.alpha(alpha), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 12.dp)) {
        Row(Modifier.fillMaxWidth()) {
            ToolButton(QuodIcons.Undo, "Undo", enabled = enabled && state.canUndo, active = enabled, compact = compact, modifier = Modifier.weight(1f)) { game.undo() }
            ToolButton(
                QuodIcons.Pencil, if (state.mode == InputMode.Pencil) "Notes on" else "Notes", isOn = state.mode == InputMode.Pencil,
                ringed = true, active = enabled, compact = compact, modifier = Modifier.weight(1f),
            ) { game.toggleMode() }
            ToolButton(
                if (state.hint == null) QuodIcons.Lightbulb else QuodIcons.LightbulbFill, "Hint", isOn = state.hint != null,
                active = enabled, compact = compact, modifier = Modifier.weight(1f),
            ) { game.requestHint() }
        }
        val counts = state.game.digitCounts
        val finished = if (prefs.dimFinishedDigits) state.finishedDigits else emptySet()
        val pencil = state.mode == InputMode.Pencil
        @Composable
        fun key(digit: Int, modifier: Modifier) = NumberKey(
            digit = digit, placed = counts[digit], countMode = prefs.keyCount, isPencil = pencil,
            isFinished = digit in finished, isFocus = !state.isPaused && state.focusDigit == digit, enabled = enabled,
            onNote = { game.toggleNote(digit) }, onEnter = { game.enter(digit) }, modifier = modifier,
            numeralSize = (keyHeight.value * 0.47f).coerceAtMost(27f),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.height(keyHeight), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (d in 1..5) key(d, Modifier.weight(1f).fillMaxHeight())
            }
            Row(Modifier.height(keyHeight), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (d in 6..9) key(d, Modifier.weight(1f).fillMaxHeight())
                EraseKey(enabled, Modifier.weight(1f).fillMaxHeight()) { game.erase() }
            }
        }
        if (!compact || state.hint == null) {
            AutoNotesToggle(state.game.autoNotes, enabled, Modifier.align(Alignment.CenterHorizontally)) { game.setAutoNotes(!state.game.autoNotes) }
        }
    }
}

@Composable
private fun ToolButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    isOn: Boolean = false,
    enabled: Boolean = true,
    active: Boolean = true,
    ringed: Boolean = false,
    compact: Boolean = false,
    action: () -> Unit,
) {
    val t = theme
    val color by animateColorAsState(
        if (isOn) t.palette.accent else t.palette.ink.copy(alpha = if (enabled) 0.9f else 0.35f), tween(150), label = "tool",
    )
    Column(
        modifier
            .heightIn(min = if (compact) 44.dp else 56.dp)
            .pressable(enabled = enabled && active, scale = 0.9f, haptic = null, onClick = action)
            .semantics { selected = isOn },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 5.dp, Alignment.CenterVertically),
    ) {
        Box(Modifier.height(26.dp), contentAlignment = Alignment.Center) {
            if (ringed) {
                // "pencil.circle": a ring that fills when notes are on.
                Box(
                    Modifier
                        .size(24.dp)
                        .then(if (isOn) Modifier.background(color, CircleShape) else Modifier.border(1.5.dp, color, CircleShape)),
                    contentAlignment = Alignment.Center,
                ) { QIcon(QuodIcons.Pencil, if (isOn) t.palette.surface else color, 13.dp) }
            } else {
                QIcon(icon, color, 24.dp)
            }
        }
        Text(title, style = t.ui(12f, FontWeight.Medium), color = color)
    }
}

@Composable
private fun EraseKey(enabled: Boolean, modifier: Modifier, action: () -> Unit) {
    val t = theme
    val shape = RoundedCornerShape(if (t.isPixel) 2.dp else 12.dp)
    Box(
        modifier
            .pressable(enabled = enabled, scale = 0.94f, haptic = null, onClick = action)
            .background(t.palette.surface, shape)
            .border(if (t.isPixel) 2.dp else 0.5.dp, t.palette.hairline, shape)
            .semantics { contentDescription = "Erase" },
        contentAlignment = Alignment.Center,
    ) { QIcon(QuodIcons.Backspace, t.palette.ink, 24.dp) }
}

@Composable
private fun NumberKey(
    digit: Int, placed: Int, countMode: KeyCount, isPencil: Boolean, isFinished: Boolean, isFocus: Boolean,
    enabled: Boolean, onNote: () -> Unit, onEnter: () -> Unit, modifier: Modifier, numeralSize: Float = 27f,
) {
    val t = theme
    val shape = RoundedCornerShape(if (t.isPixel) 2.dp else 12.dp)
    val remaining = maxOf(0, 9 - placed)
    val countText: String? = if (isPencil) null else when (countMode) {
        KeyCount.Remaining -> if (remaining == 0) null else "$remaining"
        KeyCount.Placed -> "$placed"
        KeyCount.Off -> null
    }
    val reservesCount = !isPencil && countMode != KeyCount.Off
    val hintText = when {
        isPencil -> "Toggles a pencil mark"
        countMode == KeyCount.Remaining -> "$remaining left. Hold for a pencil mark"
        countMode == KeyCount.Placed -> "$placed placed. Hold for a pencil mark"
        else -> "Hold for a pencil mark"
    }
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, if (pressed) spring(0.9f, 1540f) else spring(0.72f, 500f), label = "key")
    val fade by animateFloatAsState(if (isFinished) 0.28f else 1f, tween(250), label = "finished")
    val numeralScale by animateFloatAsState(if (isPencil) 0.68f else 1f, spring(0.84f, 500f), label = "pencil")
    val lift by androidx.compose.animation.core.animateDpAsState(if (reservesCount) (-5).dp else 0.dp, spring(0.84f, 500f), label = "lift")
    val note by rememberUpdatedState(onNote)
    val enter by rememberUpdatedState(onEnter)
    val on by rememberUpdatedState(enabled)
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = fade }
            .background(t.palette.surface, shape)
            .border(if (isFocus) 1.5.dp else if (t.isPixel) 2.dp else 0.5.dp, if (isFocus) t.palette.accent else t.palette.hairline, shape)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        if (on) pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = { if (on) enter() },
                    onLongPress = { if (on) note() },
                )
            }
            .clearAndSetSemantics {
                contentDescription = "$digit"
                stateDescription = hintText
                role = Role.Button
                onClick { enter(); true }
                customActions = listOf(CustomAccessibilityAction("Pencil mark $digit") { note(); true })
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.offset { IntOffset(0, lift.roundToPx()) }.graphicsLayer { scaleX = numeralScale; scaleY = numeralScale }) {
            if (t.isPixel) {
                PixelText("$digit", if (isPencil) 2.dp else 3.dp, if (isPencil) t.palette.noteInk else t.palette.ink)
            } else {
                Text("$digit", style = t.key(numeralSize), color = if (isPencil) t.palette.noteInk else t.palette.ink)
            }
        }
        Text(
            countText ?: " ",
            style = t.clock(10f, FontWeight.Medium).copy(fontSize = t.fixed(10f)),
            color = t.palette.inkSoft,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp).alpha(if (countText == null) 0f else 1f),
        )
    }
}

@Composable
private fun AutoNotesToggle(on: Boolean, enabled: Boolean, modifier: Modifier, toggle: () -> Unit) {
    val t = theme
    Row(
        modifier
            .heightIn(min = 48.dp)
            .pressable(enabled = enabled, scale = 0.96f, haptic = null, role = Role.Switch, onClick = toggle)
            .semantics { stateDescription = if (on) "On" else "Off" }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AnimatedContent(on, transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.6f)) togetherWith fadeOut() }, label = "auto") { isOn ->
            QIcon(if (isOn) QuodIcons.CheckCircle else QuodIcons.Circle, if (isOn) t.palette.accent else t.palette.inkFaint, 18.dp)
        }
        Text("Auto notes", style = t.ui(14f), color = t.palette.inkSoft)
    }
}

/** Explains the next step in plain words, one tap at a time. SudokuGame `HintBanner`. */
@Composable
fun HintBanner(hint: Hint, game: GameSession, modifier: Modifier = Modifier) {
    val t = theme
    val p = t.palette
    val shape = RoundedCornerShape(if (t.isPixel) 3.dp else 18.dp)
    val mistake = hint.kind is Hint.Kind.Mistake
    val affectsNotes = hint.step?.let { game.hintAffectsNotes(it) } ?: false
    val progress = (hint.kind as? Hint.Kind.Steps)?.takeIf { it.steps.size > 1 }?.let { it.index to it.steps.size }
    Column(
        modifier
            .fillMaxWidth()
            .background(p.surface, shape)
            .border(if (mistake) 1.dp else 0.5.dp, if (mistake) p.error.copy(alpha = 0.35f) else p.hairline, shape)
            .padding(start = 14.dp, end = 8.dp, top = 2.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            QIcon(if (mistake) QuodIcons.ErrorCircle else QuodIcons.LightbulbFill, if (mistake) p.error else p.accent, 16.dp)
            Text(title(hint), style = t.ui(14f, FontWeight.SemiBold), color = p.ink)
            progress?.let { (current, total) -> StepDots(current, total) }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .size(44.dp)
                    .pressable(haptic = null, onClick = { game.dismissHint() })
                    .semantics { contentDescription = "Close hint" },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(26.dp).background(p.surfaceHigh, CircleShape), contentAlignment = Alignment.Center) {
                    QIcon(QuodIcons.Close, p.inkSoft, 14.dp)
                }
            }
        }
        Row(Modifier.padding(end = 6.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(message(hint), style = t.ui(14f, FontWeight.Normal), color = p.inkSoft)
                hint.step?.takeIf { it.placement == null }?.eliminationSummary?.let {
                    Text(it, style = t.ui(12f, FontWeight.Medium), color = p.error)
                }
            }
            Row(Modifier.align(Alignment.Bottom), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (hint.canGoBack) {
                    Box(
                        Modifier
                            .size(48.dp)
                            .pressable(scale = 0.92f, haptic = null) { game.retreatHint() }
                            .semantics { contentDescription = "Previous hint step" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(36.dp).background(p.surfaceHigh, CircleShape), contentAlignment = Alignment.Center) {
                            QIcon(QuodIcons.ChevronLeft, p.ink, 20.dp)
                        }
                    }
                }
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .pressable(scale = 0.94f, haptic = null) { game.advanceHint() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        actionTitle(hint, affectsNotes),
                        style = t.ui(14f, FontWeight.SemiBold),
                        color = if (mistake) p.errorInk else p.accentInk,
                        modifier = Modifier
                            .background(if (mistake) p.error else p.accent, if (t.isPixel) RoundedCornerShape(2.dp) else CircleShape)
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StepDots(current: Int, total: Int) {
    val t = theme
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (total <= 5) for (i in 0 until total) {
            val size = if (i == current) 6.dp else 4.5.dp
            Box(Modifier.size(size).background(if (i == current) t.palette.accent else t.palette.inkFaint.copy(alpha = 0.35f), CircleShape))
        }
        Text("${current + 1}/$total", style = t.clock(11f, FontWeight.Medium), color = t.palette.inkSoft)
    }
}

private fun title(hint: Hint): String = when (hint.kind) {
    is Hint.Kind.Mistake -> "Something’s off"
    is Hint.Kind.Reveal -> "A nudge"
    is Hint.Kind.Steps -> hint.step?.technique?.title ?: "Hint"
}

private fun message(hint: Hint): String = when (val k = hint.kind) {
    is Hint.Kind.Mistake -> {
        val first = k.cells.firstOrNull()
        if (first == null) "One or more digits don’t belong."
        else {
            val place = "row ${Board.row(first) + 1}, column ${Board.col(first) + 1}"
            if (k.cells.size == 1) "The digit in $place doesn’t belong." else "${k.cells.size} digits don’t belong, starting with $place."
        }
    }
    is Hint.Kind.Reveal -> if (k.stage == Hint.Stage.Nudge) "${cellPlace(k.cell)} can be filled in." else "${cellPlace(k.cell)} is ${k.digit}."
    is Hint.Kind.Steps -> k.steps[k.index].let { if (k.stage == Hint.Stage.Nudge) it.nudge else it.text }
}

private fun actionTitle(hint: Hint, affectsNotes: Boolean): String = when (val k = hint.kind) {
    is Hint.Kind.Mistake -> if (k.cells.size == 1) "Clear it" else "Clear ${k.cells.size}"
    is Hint.Kind.Reveal -> if (k.stage == Hint.Stage.Nudge) "Reveal" else "Place ${k.digit}"
    is Hint.Kind.Steps -> {
        val step: Step = k.steps[k.index]
        val placement = step.placement
        when {
            placement == null -> if (k.index + 1 < k.steps.size) (if (affectsNotes) "Apply & next" else "Next") else "Done"
            k.stage == Hint.Stage.Nudge -> if (step.technique == Technique.HiddenSingle) "Show cell" else "Reveal"
            else -> "Place ${placement.digit}"
        }
    }
}
