package app.quod.games.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.quod.game.Tint
import app.quod.games.ui.theme.QuodTheme
import app.quod.games.ui.theme.hex
import app.quod.games.ui.theme.swatch
import app.quod.games.ui.theme.theme
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val glyph = listOf(".###.", "#...#", "#...#", "#.#.#", "#..#.", ".##.#")
private val tailCells = setOf(3 to 2, 4 to 3, 5 to 4)

/**
 * The Quod mark: the flat pixel Q from the 5×7 face with only its diagonal tail built from voxel
 * cubes in the accent. QuodCore `VoxelQ`; matches the launcher icon and scripts/make-icon.swift.
 */
@Composable
fun VoxelQ(size: Dp, modifier: Modifier = Modifier, onDark: Boolean = true, tint: Tint? = null) {
    val t = tint ?: theme.tint
    val body = if (onDark) hex(0xF7F1E6) else hex(0x26262B)
    Canvas(modifier.size(size, size * 6f / 5.315f).clearAndSetSemantics { }) {
        val rows = glyph.size
        val cols = glyph[0].length
        val depth = 0.42f * 0.75f
        val s = min(this.size.width / (cols + depth), this.size.height / rows)
        val dx = depth * s
        val dy = -depth * s
        val ox = (this.size.width - (cols * s + dx * 0.35f)) / 2
        val oy = (this.size.height - rows * s) / 2
        val top = Path()
        val right = Path()
        val flat = Path()
        val front = Path()
        for (r in 0 until rows) for (c in 0 until cols) {
            if (glyph[r][c] != '#') continue
            val x = ox + c * s
            val y = oy + r * s
            if ((r to c) in tailCells) {
                if ((r - 1 to c) !in tailCells) {
                    top.moveTo(x, y); top.lineTo(x + s, y); top.lineTo(x + s + dx, y + dy); top.lineTo(x + dx, y + dy); top.close()
                }
                if ((r to c + 1) !in tailCells) {
                    right.moveTo(x + s, y); right.lineTo(x + s + dx, y + dy); right.lineTo(x + s + dx, y + s + dy); right.lineTo(x + s, y + s); right.close()
                }
                front.addRect(Rect(Offset(x - 0.25f, y - 0.25f), Size(s + 0.5f, s + 0.5f)))
            } else {
                flat.addRect(Rect(Offset(x - 0.25f, y - 0.25f), Size(s + 0.5f, s + 0.5f)))
            }
        }
        drawPath(top, hex(t.swatch.voxelTop))
        drawPath(right, hex(t.swatch.voxelSide))
        drawPath(flat, body)
        drawPath(front, hex(t.swatch.voxelFront))
    }
}

/** `#` ink, `*` tail cube, `.` paper. Letters are separated by one empty column. QuodCore `QuodWordmark`. */
private val wordmarkRows: List<String> = run {
    val letters = listOf(
        listOf(".###.", "#...#", "#...#", "#.*.#", "#..*.", ".##.*"),
        listOf("....", "....", "#..#", "#..#", "#..#", ".###"),
        listOf("....", "....", ".##.", "#..#", "#..#", ".##."),
        listOf("...#", "...#", ".###", "#..#", "#..#", ".###"),
    )
    (0 until 6).map { r -> letters.joinToString(".") { it[r] } }
}

/** "Quod" in flat pixels; the Q's tail is the one voxel in it, three cubes in the accent. */
@Composable
fun QuodWordmark(height: Dp, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val cellPx = max(1f, floor(with(density) { height.toPx() } / 6f))
    val columns = wordmarkRows[0].length
    val t = theme
    val widthDp = with(density) { (cellPx * columns).toDp() }
    val heightDp = with(density) { (cellPx * 6).toDp() }
    Canvas(
        modifier
            .size(widthDp, heightDp)
            .semantics { contentDescription = "Quod"; heading() },
    ) { drawWordmark(cellPx, t) }
}

/** The wordmark with [cell] pixels to a square, from the top left. */
internal fun DrawScope.drawWordmark(cell: Float, t: QuodTheme) {
    val depth = (cell * 0.315f).roundToInt().toFloat()
    fun at(r: Int, c: Int): Char = wordmarkRows.getOrNull(r)?.getOrNull(c) ?: '.'
    val inkPath = Path()
    val front = Path()
    val top = Path()
    val side = Path()
    for (r in wordmarkRows.indices) for (c in wordmarkRows[r].indices) {
        val x = c * cell
        val y = r * cell
        when (at(r, c)) {
            '#' -> inkPath.addRect(Rect(Offset(x, y), Size(cell, cell)))
            '*' -> {
                front.addRect(Rect(Offset(x, y), Size(cell, cell)))
                if (at(r - 1, c) != '*') {
                    top.moveTo(x, y); top.lineTo(x + cell, y); top.lineTo(x + cell + depth, y - depth); top.lineTo(x + depth, y - depth); top.close()
                }
                if (at(r, c + 1) != '*') {
                    side.moveTo(x + cell, y); side.lineTo(x + cell + depth, y - depth); side.lineTo(x + cell + depth, y + cell - depth); side.lineTo(x + cell, y + cell); side.close()
                }
            }
        }
    }
    drawPath(top, hex(t.tint.swatch.voxelTop))
    drawPath(side, hex(t.tint.swatch.voxelSide))
    drawPath(inkPath, t.palette.ink)
    drawPath(front, hex(t.tint.swatch.voxelFront))
}

/** The launcher icon for a tint, drawn live: the voxel Q on the icon's near-black ground. */
@Composable
fun AppIconTile(tint: Tint, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .background(
                Brush.linearGradient(listOf(hex(0x26272C), hex(0x0B0B0D)), start = Offset.Zero, end = Offset.Infinite),
                RoundedCornerShape(size * 0.225f),
            ),
        contentAlignment = Alignment.Center,
    ) {
        VoxelQ(size * 0.5f, Modifier.offset(y = size * 0.01f), onDark = true, tint = tint)
    }
}
