package app.quod.games.ui.play

import app.quod.games.ui.state.cellPlace
import android.provider.Settings
import androidx.compose.animation.Animatable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.quod.games.ui.components.PixelFont
import app.quod.game.BoardStyle
import app.quod.engine.Board
import app.quod.game.GameSession
import app.quod.game.Hint
import app.quod.game.SudokuPreferences
import app.quod.games.ui.theme.QuodTheme
import app.quod.games.ui.theme.overlayed
import app.quod.games.ui.theme.theme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** True when the system asks for less motion (animations off). Mirrors iOS Reduce Motion. */
@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

/** Per-cell animation state: the pop when a digit is written, the pulse glow and swell, the shake. */
private class CellAnimations(initial: GameSession.State) {
    val entry = Array(81) { Animatable(1f) }
    val glow = Array(81) { Animatable(0f) }
    val swell = Array(81) { Animatable(1f) }
    val shake = Array(81) { Animatable(0f) }
    val seenEntry = initial.cellEntry.toIntArray()
    val seenPulse = initial.cellPulse.toIntArray()
    val seenShake = initial.cellShake.toIntArray()
}

/** The board's corners in each style. */
internal fun boardShape(t: QuodTheme) = RoundedCornerShape(
    when (t.style) {
        BoardStyle.Clean -> 10.dp
        BoardStyle.Pixel -> 0.dp
        BoardStyle.Book -> 2.dp
    },
)

/** The pop when a digit is written. */
internal suspend fun Animatable<Float, *>.pop() {
    snapTo(0.84f)
    animateTo(1f, spring(dampingRatio = 0.86f, stiffness = 987f))
}

/** The shake of a wrong cell, in dp from its place. */
internal suspend fun Animatable<Float, *>.shake() {
    animateTo(0f, keyframes {
        durationMillis = 360
        -2.5f at 50 using LinearEasing
        2.5f at 120 using LinearEasing
        -1.2f at 180 using LinearEasing
        0f at 360
    })
}

/**
 * The 9×9 grid. Drag across it to move the selection, with a tick per cell; with a number picked up
 * (number first), it goes in the cell the finger lifts from. SudokuGame `BoardView`:
 * same fills, highlights, hint outlines, notes and motion, drawn on one canvas, with a semantic
 * cell grid on top so TalkBack reads and selects each cell where it is drawn.
 */
@Composable
fun SudokuBoard(
    state: GameSession.State,
    prefs: SudokuPreferences.State,
    hidden: Boolean,
    onSelect: (Int) -> Unit,
    /** A finished tap or drag, by the cell the finger left (`GameSession.tap`). */
    onTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = theme
    val p = t.palette
    val reduceMotion = rememberReduceMotion()
    val scope = rememberCoroutineScope()
    val anims = remember(state.game.id) { CellAnimations(state) }
    val select by rememberUpdatedState(onSelect)
    val tap by rememberUpdatedState(onTap)
    val armed by rememberUpdatedState(state.armedDigit != null)

    // Fire each cell's animation when its trigger moves. The coroutines live in the screen's scope,
    // so a fast run of entries never cancels the pop already playing on another cell.
    LaunchedEffect(state.cellEntry, state.cellPulse, state.cellShake) {
        for (i in 0 until 81) {
            if (state.cellEntry[i] != anims.seenEntry[i]) {
                anims.seenEntry[i] = state.cellEntry[i]
                if (!reduceMotion && state.game.digit(i) != 0) scope.launch { anims.entry[i].pop() }
            }
            if (state.cellPulse[i] != anims.seenPulse[i]) {
                anims.seenPulse[i] = state.cellPulse[i]
                val delaySeconds = state.pulse.delays[i] ?: 0.0
                val strength = state.pulse.strength.toFloat()
                if (!reduceMotion && strength > 0f) {
                    scope.launch {
                        delay((delaySeconds * 1000).toLong())
                        anims.glow[i].animateTo(strength, tween(140, easing = FastOutSlowInEasing))
                        anims.glow[i].animateTo(0f, tween(500, easing = FastOutSlowInEasing))
                    }
                    if (state.game.digit(i) != 0) scope.launch {
                        if (delaySeconds <= 0) anims.swell[i].snapTo(0.88f) else delay((delaySeconds * 1000).toLong())
                        anims.swell[i].animateTo(1.06f, tween(160, easing = FastOutSlowInEasing))
                        anims.swell[i].animateTo(1f, spring(dampingRatio = 0.9f, stiffness = 440f))
                    }
                }
            }
            if (state.cellShake[i] != anims.seenShake[i]) {
                anims.seenShake[i] = state.cellShake[i]
                if (!reduceMotion) scope.launch { anims.shake[i].shake() }
            }
        }
    }

    // Cell fills fade between states in 0.12s, like the Swift `.animation(.easeOut(duration: 0.12))`.
    val focus = if (prefs.highlightSame) state.focusDigit else null
    val fills = List(81) { index -> background(index, state, prefs, focus, hidden, t) }
    val animatedFills = List(81) { index ->
        val a = remember(state.game.id, index) { Animatable(fills[index]) }
        LaunchedEffect(fills[index]) { if (a.targetValue != fills[index]) a.animateTo(fills[index], tween(120)) }
        a
    }

    // The selection is one shape that glides between cells.
    val selection = state.selected?.takeIf { !hidden }
    val selectionOffset = remember(state.game.id) {
        Animatable(Offset(Board.col(selection ?: 40).toFloat(), Board.row(selection ?: 40).toFloat()), Offset.VectorConverter)
    }
    LaunchedEffect(selection) {
        if (selection != null) {
            val target = Offset(Board.col(selection).toFloat(), Board.row(selection).toFloat())
            if (reduceMotion) selectionOffset.snapTo(target) else selectionOffset.animateTo(target, spring(dampingRatio = 0.92f, stiffness = 815f))
        }
    }
    val selectionWrong = selection != null && ((prefs.checkMistakes && state.game.isWrong(selection)) || selection in (state.hint?.mistakeCells ?: emptySet()))
    val selectionColor = remember(state.game.id) { Animatable(p.accent) }
    LaunchedEffect(selectionWrong, p.accent, p.error) { selectionColor.animateTo(if (selectionWrong) p.error else p.accent, tween(150)) }

    val measurer = rememberTextMeasurer(cacheSize = 48)
    val conflicts = if (prefs.highlightConflicts) state.game.conflictingCells else emptySet()
    val shape = boardShape(t)

    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        val side = min(maxWidth.value, maxHeight.value).dp
        val density = LocalDensity.current
        val cellPx = with(density) { side.toPx() } / 9f
        val cellDp = side / 9
        val glyphs = remember(cellPx, t) { Glyphs(measurer, t, cellPx, density.density) }

        Box(
            Modifier
                .size(side)
                .clip(shape)
                .border(t.boxRuleWidth, p.boxRule, shape)
                .pointerInput(cellPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        var last = cellAt(down.position, cellPx)
                        last?.let(select)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                // The digit goes in where the finger lifts, not at each cell a drag crosses.
                                if (armed && !change.isConsumed) last?.let(tap)
                                break
                            }
                            val now = cellAt(change.position, cellPx)
                            if (now != null && now != last) {
                                last = now
                                select(now)
                            }
                            change.consume()
                        }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val cell = cellPx
                // Fills and the pulse glow.
                for (i in 0 until 81) {
                    val x = Board.col(i) * cell
                    val y = Board.row(i) * cell
                    drawRect(animatedFills[i].value, Offset(x, y), Size(cell + 0.5f, cell + 0.5f))
                    val g = anims.glow[i].value
                    if (g > 0f) drawRect(p.accent.copy(alpha = g), Offset(x, y), Size(cell, cell))
                }
                // Selection.
                if (selection != null) {
                    val inset = if (t.isPixel) 0f else 1.5.dp.toPx()
                    val o = selectionOffset.value
                    drawRoundRect(
                        selectionColor.value,
                        Offset(o.x * cell + inset, o.y * cell + inset),
                        Size(cell - inset * 2, cell - inset * 2),
                        CornerRadius(if (t.isPixel) 0f else 5.dp.toPx()),
                    )
                }
                drawGridLines(t, cell)
                if (!hidden) state.hint?.let { drawHint(it, state.game::digit, t, cell) }
                if (!hidden) for (i in 0 until 81) {
                    drawCell(
                        i, digit = state.game.digit(i), notes = state.game.displayedNotes(i), isGiven = state.game.isGiven(i),
                        isSelected = i == selection,
                        isWrong = (prefs.checkMistakes && state.game.isWrong(i)) || i in (state.hint?.mistakeCells ?: emptySet()),
                        isConflict = i in conflicts, focus = focus, hint = state.hint, g = glyphs, t = t, cell = cell,
                        scale = anims.entry[i].value * anims.swell[i].value, shift = anims.shake[i].value * density.density,
                    )
                }
            }
            // Semantics: one node per cell, where it is drawn.
            Column(Modifier.fillMaxSize()) {
                for (r in 0 until 9) Row {
                    for (c in 0 until 9) {
                        val index = r * 9 + c
                        val label = cellLabel(index, state, prefs, conflicts, hidden)
                        Box(
                            Modifier
                                .size(cellDp)
                                .semantics {
                                    contentDescription = label
                                    selected = index == state.selected
                                    onClick(label = state.armedDigit?.let { "Put $it here" } ?: "Select") { tap(index); true }
                                },
                        )
                    }
                }
            }
        }
    }
}

internal fun cellAt(position: Offset, cell: Float): Int? {
    val col = floor(position.x / cell).toInt()
    val row = floor(position.y / cell).toInt()
    return if (col in 0..8 && row in 0..8) row * 9 + col else null
}

/** "Row 3, column 5, 7, given" — the iOS VoiceOver labels. */
private fun cellLabel(index: Int, s: GameSession.State, prefs: SudokuPreferences.State, conflicts: Set<Int>, hidden: Boolean): String {
    val place = cellPlace(index)
    if (hidden) return "$place, hidden while paused"
    val digit = s.game.digit(index)
    if (digit != 0) {
        val wrong = (prefs.checkMistakes && s.game.isWrong(index)) || index in (s.hint?.mistakeCells ?: emptySet())
        return buildString {
            append("$place, $digit")
            if (s.game.isGiven(index)) append(", given")
            if (wrong) append(", wrong")
            if (index in conflicts) append(", repeats in its row, column or box")
        }
    }
    val notes = s.game.displayedNotes(index)
    if (notes != 0) return "$place, notes ${Board.digits(notes).joinToString(" ")}"
    return "$place, empty"
}

private fun background(index: Int, s: GameSession.State, prefs: SudokuPreferences.State, focus: Int?, hidden: Boolean, t: QuodTheme): Color {
    val p = t.palette
    val base = if (s.game.isGiven(index)) p.givenFill else p.cellFill
    if (hidden) return base
    s.hint?.let { hint ->
        if (index in hint.mistakeCells) return base.overlayed(p.errorWash)
        if (index in hint.patternCells) return base.overlayed(p.sameWash)
        if (index in hint.affectedCells) return base.overlayed(p.errorWash)
        if (index in hint.unitCells) return base.overlayed(p.houseWash)
    }
    if (prefs.checkMistakes && s.game.isWrong(index)) return base.overlayed(p.errorWash)
    if (focus != null && s.game.digit(index) == focus) return base.overlayed(p.sameWash)
    val sel = s.selected
    if (prefs.highlightHouse && sel != null && Board.sees(sel, index)) return base.overlayed(p.houseWash)
    return base
}

/** Numerals measured once per cell size and look; color is applied at draw time. */
internal class Glyphs(measurer: androidx.compose.ui.text.TextMeasurer, t: QuodTheme, cell: Float, density: Float) {
    private val digitSize = cell * (if (t.style == BoardStyle.Book) 0.6f else 0.62f) / density
    private val noteSize = cell * 0.24f / density
    val given: List<TextLayoutResult> = (1..9).map { measurer.measure("$it", t.digit(digitSize, given = true)) }
    val user: List<TextLayoutResult> = (1..9).map { measurer.measure("$it", t.digit(digitSize, given = false)) }
    val note: List<TextLayoutResult> = (1..9).map { measurer.measure("$it", t.note(noteSize)) }
    /** Digit height as a share of the font size, for optical centering on the baseline. */
    val digitPx = digitSize * density * (if (t.style == BoardStyle.Book) 0.92f else 1f)
    val notePx = noteSize * density * (if (t.style == BoardStyle.Book) 0.95f else 1f)
    val bookNudge = if (t.style == BoardStyle.Book) cell * 0.02f else 0f
}

private fun DrawScope.drawGlyph(layout: TextLayoutResult, fontPx: Float, centerX: Float, centerY: Float, color: Color) {
    val figureHeight = fontPx * 0.72f
    val top = centerY + figureHeight / 2 - layout.firstBaseline
    drawText(layout, color, Offset(centerX - layout.size.width / 2f, top))
}

internal fun DrawScope.drawGridLines(t: QuodTheme, cell: Float) {
    val thin = Path()
    val thick = Path()
    val sizePx = cell * 9
    for (i in 1 until 9) {
        val pos = i * cell
        val target = if (i % 3 == 0) thick else thin
        target.moveTo(pos, 0f); target.lineTo(pos, sizePx)
        target.moveTo(0f, pos); target.lineTo(sizePx, pos)
    }
    drawPath(thin, t.palette.rule, style = Stroke(t.ruleWidth.toPx()))
    drawPath(thick, t.palette.boxRule, style = Stroke(t.boxRuleWidth.toPx()))
}

private fun DrawScope.outline(index: Int, cell: Float, color: Color, width: Float, inset: Float, corner: Float, dashed: Boolean = false) {
    val x = Board.col(index) * cell + inset
    val y = Board.row(index) * cell + inset
    val stroke = Stroke(width, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null)
    drawRoundRect(color, Offset(x + width / 2, y + width / 2), Size(cell - inset * 2 - width, cell - inset * 2 - width), CornerRadius(corner), style = stroke)
}

internal fun DrawScope.drawHint(hint: Hint, digit: (Int) -> Int, t: QuodTheme, cell: Float) {
    val p = t.palette
    val corner = if (t.isPixel) 0f else 6.dp.toPx()
    // The framing row, column or box as one crisp rectangle.
    if (hint.unitCells.isNotEmpty()) {
        val rows = hint.unitCells.map { Board.row(it) }
        val cols = hint.unitCells.map { Board.col(it) }
        val inset = 1.dp.toPx()
        val w = 2.dp.toPx()
        drawRoundRect(
            p.accent.copy(alpha = 0.55f),
            Offset(cols.min() * cell + inset + w / 2, rows.min() * cell + inset + w / 2),
            Size((cols.max() - cols.min() + 1) * cell - inset * 2 - w, (rows.max() - rows.min() + 1) * cell - inset * 2 - w),
            CornerRadius(corner),
            style = Stroke(w),
        )
    }
    for (i in hint.mistakeCells) outline(i, cell, p.error, 2.2.dp.toPx(), 1.5.dp.toPx(), corner)
    for (i in hint.patternCells) {
        val filled = digit(i) != 0
        outline(i, cell, p.accent.copy(alpha = if (filled) 0.65f else 1f), (if (filled) 1.5 else 2.0).dp.toPx(), 1.5.dp.toPx(), corner)
    }
    for (i in hint.affectedCells - hint.patternCells) outline(i, cell, p.error.copy(alpha = 0.75f), 1.75.dp.toPx(), 1.5.dp.toPx(), corner, dashed = true)
    hint.targetCell?.let { outline(it, cell, p.accent, 2.5.dp.toPx(), 1.25.dp.toPx(), corner) }
}

/**
 * What one cell holds: a digit, a hint's preview, or notes with the hint's marks on them. [scale]
 * and [shift] are its motion. The board in play and [BoardFigure] draw their cells with it.
 */
internal fun DrawScope.drawCell(
    i: Int, digit: Int, notes: Int, isGiven: Boolean, isSelected: Boolean, isWrong: Boolean, isConflict: Boolean,
    focus: Int?, hint: Hint?, g: Glyphs, t: QuodTheme, cell: Float, scale: Float, shift: Float,
) {
    val p = t.palette
    translate(left = Board.col(i) * cell + shift, top = Board.row(i) * cell) {
        scale(scale, pivot = Offset(cell / 2, cell / 2)) {
            if (digit != 0) {
                val ink = when {
                    isSelected -> p.accentInk
                    isWrong || isConflict -> p.error
                    isGiven -> p.givenInk
                    else -> p.userInk
                }
                drawDigit(digit, isGiven, ink, g, t, cell)
                if (isConflict) {
                    val w = cell * 0.36f
                    val h = max(1.5.dp.toPx(), cell * 0.05f)
                    drawRoundRect(
                        if (isSelected) p.accentInk else p.error,
                        Offset((cell - w) / 2, cell - cell * 0.1f - h), Size(w, h),
                        CornerRadius(if (t.isPixel) 0f else 1.dp.toPx()),
                    )
                }
            } else {
                val preview = hint?.previewDigit?.takeIf { it.cell == i }
                if (preview != null) {
                    drawDigit(preview.digit, false, (if (isSelected) p.accentInk else p.accent).copy(alpha = 0.72f), g, t, cell)
                } else {
                    val patternMask = hint?.patternMask(i) ?: 0
                    val eliminatedMask = hint?.eliminatedMask(i) ?: 0
                    val marks = notes or patternMask or eliminatedMask
                    if (marks != 0) drawNotes(marks, patternMask, eliminatedMask, focus, isSelected, g, t, cell)
                }
            }
        }
    }
}

private fun DrawScope.drawDigit(digit: Int, given: Boolean, color: Color, g: Glyphs, t: QuodTheme, cell: Float) {
    if (t.isPixel) {
        val pixel = max(1f, floor(cell * 0.62f / 7f))
        val w = PixelFont.width("$digit") * pixel
        val h = PixelFont.HEIGHT * pixel
        PixelFont.draw(this, "$digit", Offset(floor((cell - w) / 2), floor((cell - h) / 2)), pixel, color)
    } else {
        val layout = if (given) g.given[digit - 1] else g.user[digit - 1]
        drawGlyph(layout, g.digitPx, cell / 2, cell / 2 + g.bookNudge, color)
    }
}

/** Pencil marks parked in their keypad positions, 1 top-left to 9 bottom-right. */
private fun DrawScope.drawNotes(notes: Int, patternMask: Int, eliminatedMask: Int, focus: Int?, isSelected: Boolean, g: Glyphs, t: QuodTheme, cell: Float) {
    val p = t.palette
    val third = (cell - 2.dp.toPx()) / 3
    val origin = 1.dp.toPx()
    for (digit in Board.digits(notes)) {
        val bit = Board.bit(digit)
        val eliminated = eliminatedMask and bit != 0
        val pattern = !eliminated && patternMask and bit != 0
        val isFocus = !eliminated && !pattern && digit == focus
        val cx = origin + ((digit - 1) % 3) * third + third / 2
        val cy = origin + ((digit - 1) / 3) * third + third / 2
        val radius = third * 0.41f
        when {
            eliminated -> drawCircle(p.error.copy(alpha = if (isSelected) 0.28f else 0.18f), radius, Offset(cx, cy))
            pattern -> drawCircle(if (isSelected) p.accentInk.copy(alpha = 0.22f) else p.accent, radius, Offset(cx, cy))
            isFocus && !isSelected -> drawCircle(p.accent, radius, Offset(cx, cy))
        }
        val color = when {
            eliminated -> if (isSelected) p.accentInk else p.error
            pattern -> p.accentInk
            isSelected || isFocus -> p.accentInk
            else -> p.noteInk
        }
        if (t.isPixel) {
            val pixel = max(1f, floor(third * 0.62f / 7f))
            val w = PixelFont.width("$digit") * pixel
            PixelFont.draw(this, "$digit", Offset(cx - w / 2, cy - PixelFont.HEIGHT * pixel / 2), pixel, color)
        } else {
            drawGlyph(g.note[digit - 1], g.notePx, cx, cy, color)
        }
        if (eliminated) {
            rotate(-45f, Offset(cx, cy)) {
                val w = third * 0.72f
                val h = max(1.1.dp.toPx(), cell * 0.032f)
                drawRoundRect(p.error, Offset(cx - w / 2, cy - h / 2), Size(w, h), CornerRadius(h / 2))
            }
        }
    }
}
