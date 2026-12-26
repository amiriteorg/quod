package app.quod.games.ui.play

import androidx.compose.animation.Animatable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.quod.engine.Board
import app.quod.game.Hint
import app.quod.games.ui.state.cellPlace
import app.quod.games.ui.theme.QuodTheme
import app.quod.games.ui.theme.overlayed
import app.quod.games.ui.theme.theme
import kotlinx.coroutines.launch

/**
 * A board to look at rather than play on, drawn with the same strokes as [SudokuBoard]: a lesson
 * position, or a solve being replayed. Its owner says what stands out. SudokuGame `BoardFigure`.
 */
@Composable
fun BoardFigure(
    digits: List<Int>,
    modifier: Modifier = Modifier,
    /** Which of the digits were given. */
    isGiven: (Int) -> Boolean = { true },
    /** Pencil marks by cell, as masks; empty for none. */
    notes: List<Int> = emptyList(),
    /** Cells filled with the accent: the player's picks, or the cell a replay is on. */
    picks: Set<Int> = emptySet(),
    wrong: Set<Int> = emptySet(),
    /** A digit that stands out, in cells and in notes. */
    lens: Int? = null,
    hint: Hint? = null,
    /** Per-cell counters: bumping one pops or shakes its cell. */
    entries: Map<Int, Int> = emptyMap(),
    shakes: Map<Int, Int> = emptyMap(),
    onTap: ((Int) -> Unit)? = null,
) {
    val t = theme
    val p = t.palette
    val reduceMotion = rememberReduceMotion()
    val scope = rememberCoroutineScope()
    val motion = remember { FigureMotion(entries, shakes) }
    LaunchedEffect(entries, shakes) {
        for ((cell, count) in entries) if (motion.seenEntries.put(cell, count) != count && !reduceMotion) scope.launch { motion.entry[cell].pop() }
        for ((cell, count) in shakes) if (motion.seenShakes.put(cell, count) != count && !reduceMotion) scope.launch { motion.shake[cell].shake() }
    }
    val fills = List(81) { index -> fill(index, digits, isGiven, wrong, lens, hint, t) }
    val animatedFills = List(81) { index ->
        val a = remember { Animatable(fills[index]) }
        LaunchedEffect(fills[index]) { if (a.targetValue != fills[index]) a.animateTo(fills[index], tween(120)) }
        a
    }
    val tap by rememberUpdatedState(onTap)
    val measurer = rememberTextMeasurer(cacheSize = 48)
    val shape = boardShape(t)

    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, maxHeight)
        val density = LocalDensity.current
        val cell = with(density) { side.toPx() } / 9f
        val glyphs = remember(cell, t) { Glyphs(measurer, t, cell, density.density) }
        Box(
            Modifier
                .size(side)
                .clip(shape)
                .border(t.boxRuleWidth, p.boxRule, shape)
                .then(
                    if (onTap == null) Modifier
                    else Modifier.pointerInput(cell) { detectTapGestures { at -> cellAt(at, cell)?.let { tap?.invoke(it) } } },
                ),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                for (i in 0 until 81) {
                    drawRect(animatedFills[i].value, Offset(Board.col(i) * cell, Board.row(i) * cell), Size(cell + 0.5f, cell + 0.5f))
                }
                val inset = if (t.isPixel) 0f else 1.5.dp.toPx()
                for (i in picks) drawRoundRect(
                    if (i in wrong) p.error else p.accent,
                    Offset(Board.col(i) * cell + inset, Board.row(i) * cell + inset),
                    Size(cell - inset * 2, cell - inset * 2),
                    CornerRadius(if (t.isPixel) 0f else 5.dp.toPx()),
                )
                drawGridLines(t, cell)
                hint?.let { drawHint(it, digits::get, t, cell) }
                for (i in 0 until 81) drawCell(
                    i, digit = digits[i], notes = notes.getOrElse(i) { 0 }, isGiven = isGiven(i), isSelected = i in picks,
                    isWrong = i in wrong, isConflict = false, focus = lens, hint = hint, g = glyphs, t = t, cell = cell,
                    scale = motion.entry[i].value, shift = motion.shake[i].value * density.density,
                )
            }
            // One node per cell, where it is drawn, as on the board in play.
            Column(Modifier.fillMaxSize()) {
                for (r in 0 until 9) Row {
                    for (c in 0 until 9) {
                        val index = r * 9 + c
                        val label = figureLabel(index, digits[index], isGiven(index), notes.getOrElse(index) { 0 }, index in wrong)
                        Box(
                            Modifier
                                .size(side / 9)
                                .semantics {
                                    contentDescription = label
                                    if (onTap != null) {
                                        selected = index in picks
                                        onClick(label = "Pick") { onTap(index); true }
                                    }
                                },
                        )
                    }
                }
            }
        }
    }
}

private class FigureMotion(entries: Map<Int, Int>, shakes: Map<Int, Int>) {
    val entry = Array(81) { Animatable(1f) }
    val shake = Array(81) { Animatable(0f) }
    val seenEntries = HashMap(entries)
    val seenShakes = HashMap(shakes)
}

private fun figureLabel(index: Int, digit: Int, given: Boolean, notes: Int, wrong: Boolean): String {
    val place = cellPlace(index)
    return when {
        digit != 0 -> "$place, $digit" + (if (given) ", given" else "") + (if (wrong) ", wrong" else "")
        notes != 0 -> "$place, notes ${Board.digits(notes).joinToString(" ")}"
        else -> "$place, empty"
    }
}

private fun fill(index: Int, digits: List<Int>, isGiven: (Int) -> Boolean, wrong: Set<Int>, lens: Int?, hint: Hint?, t: QuodTheme): Color {
    val p = t.palette
    val base = if (digits[index] != 0 && isGiven(index)) p.givenFill else p.cellFill
    return when {
        index in wrong -> base.overlayed(p.errorWash)
        hint != null && index in hint.patternCells -> base.overlayed(p.sameWash)
        hint != null && index in hint.affectedCells -> base.overlayed(p.errorWash)
        hint != null && index in hint.unitCells -> base.overlayed(p.houseWash)
        lens != null && digits[index] == lens -> base.overlayed(p.sameWash)
        else -> base
    }
}
