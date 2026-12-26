package app.quod.games.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.quod.games.ui.theme.QuodTheme
import app.quod.games.ui.theme.theme

/**
 * A solve as one picture, with no digits to spoil: clues in ink, and every other cell in the accent,
 * from faint for the first one filled to full for the last. SudokuGame `Fingerprint`.
 */
@Composable
fun Fingerprint(
    givens: List<Int>,
    /** `SolveStory.order`: when each cell was filled, 0 to 1, and null for a given. */
    order: List<Double?>,
    modifier: Modifier = Modifier,
    /** How much of the solve to show, 0 to 1. Read as it is drawn, so it can animate. */
    progress: () -> Float = { 1f },
) {
    val t = theme
    Canvas(modifier.clearAndSetSemantics { }) { drawFingerprint(givens, order, progress(), t) }
}

/** [Fingerprint], filling the width there is. The shared picture draws it too. */
internal fun DrawScope.drawFingerprint(givens: List<Int>, order: List<Double?>, progress: Float, t: QuodTheme) {
    val p = t.palette
    val gap = size.width * 0.035f
    val cell = (size.width - 2 * gap) / 9
    val dot = cell * 0.78f
    for (index in 0 until 81) {
        val row = index / 9
        val col = index % 9
        val place = order[index]
        val color = when {
            givens[index] != 0 -> p.ink.copy(alpha = 0.62f)
            place != null && place <= progress -> p.accent.copy(alpha = (0.28 + 0.72 * place).toFloat())
            else -> p.ink.copy(alpha = if (t.isDark) 0.07f else 0.06f)
        }
        val inset = (cell - dot) / 2
        drawRect(color, Offset(col * cell + (col / 3) * gap + inset, row * cell + (row / 3) * gap + inset), Size(dot, dot))
    }
}
