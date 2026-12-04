package app.quod.games.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** QuodCore `PixelFont`: a 5×7 bitmap face for the Pixel style. The 2 and 5 cannot be read as Z or S. */
object PixelFont {
    const val HEIGHT = 7

    private val glyphs: Map<Char, List<String>> = mapOf(
        '0' to listOf(".###.", "#...#", "#..##", "#.#.#", "##..#", "#...#", ".###."),
        '1' to listOf("..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."),
        '2' to listOf(".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"),
        '3' to listOf("#####", "...#.", "..#..", "...#.", "....#", "#...#", ".###."),
        '4' to listOf("...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."),
        '5' to listOf("#####", "#....", "####.", "....#", "....#", "#...#", ".###."),
        '6' to listOf("..##.", ".#...", "#....", "####.", "#...#", "#...#", ".###."),
        '7' to listOf("#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."),
        '8' to listOf(".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."),
        '9' to listOf(".###.", "#...#", "#...#", ".####", "....#", "...#.", ".##.."),
        'A' to listOf(".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
        'B' to listOf("####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."),
        'C' to listOf(".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."),
        'D' to listOf("###..", "#..#.", "#...#", "#...#", "#...#", "#..#.", "###.."),
        'E' to listOf("#####", "#....", "#....", "####.", "#....", "#....", "#####"),
        'F' to listOf("#####", "#....", "#....", "####.", "#....", "#....", "#...."),
        'G' to listOf(".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".####"),
        'H' to listOf("#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
        'I' to listOf(".###.", "..#..", "..#..", "..#..", "..#..", "..#..", ".###."),
        'J' to listOf("..###", "...#.", "...#.", "...#.", "...#.", "#..#.", ".##.."),
        'K' to listOf("#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"),
        'L' to listOf("#....", "#....", "#....", "#....", "#....", "#....", "#####"),
        'M' to listOf("#...#", "##.##", "#.#.#", "#.#.#", "#...#", "#...#", "#...#"),
        'N' to listOf("#...#", "#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#"),
        'O' to listOf(".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
        'P' to listOf("####.", "#...#", "#...#", "####.", "#....", "#....", "#...."),
        'Q' to listOf(".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"),
        'R' to listOf("####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#"),
        'S' to listOf(".####", "#....", "#....", ".###.", "....#", "....#", "####."),
        'T' to listOf("#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."),
        'U' to listOf("#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
        'V' to listOf("#...#", "#...#", "#...#", "#...#", "#...#", ".#.#.", "..#.."),
        'W' to listOf("#...#", "#...#", "#...#", "#.#.#", "#.#.#", "#.#.#", ".#.#."),
        'X' to listOf("#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#"),
        'Y' to listOf("#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#.."),
        'Z' to listOf("#####", "....#", "...#.", "..#..", ".#...", "#....", "#####"),
        ':' to listOf("..", "##", "##", "..", "##", "##", ".."),
        '.' to listOf("..", "..", "..", "..", "..", "##", "##"),
        ',' to listOf("..", "..", "..", "..", "##", ".#", "#."),
        '\'' to listOf("#", "#", ".", ".", ".", ".", "."),
        '!' to listOf("#", "#", "#", "#", "#", ".", "#"),
        '?' to listOf(".###.", "#...#", "....#", "...#.", "..#..", ".....", "..#.."),
        '-' to listOf(".....", ".....", ".....", ".###.", ".....", ".....", "....."),
        '/' to listOf("....#", "...#.", "...#.", "..#..", ".#...", ".#...", "#...."),
        '#' to listOf(".#.#.", "#####", ".#.#.", ".#.#.", ".#.#.", "#####", ".#.#."),
        ' ' to listOf("...", "...", "...", "...", "...", "...", "..."),
    )

    private fun glyph(ch: Char): List<String> = glyphs[ch.uppercaseChar()] ?: glyphs.getValue('?')

    /** Width of `text` in pixel units, with one unit between glyphs. */
    fun width(text: String): Int {
        val widths = text.map { glyph(it)[0].length }
        return widths.sum() + maxOf(0, widths.size - 1)
    }

    /** Paint `text` with its top-left at `origin`, one unit = `pixel` px. */
    fun draw(scope: DrawScope, text: String, origin: Offset, pixel: Float, color: Color) {
        val path = Path()
        var x = origin.x
        for (ch in text) {
            val rows = glyph(ch)
            rows.forEachIndexed { r, row ->
                row.forEachIndexed { c, bit ->
                    if (bit == '#') path.addRect(androidx.compose.ui.geometry.Rect(Offset(x + c * pixel, origin.y + r * pixel), Size(pixel, pixel)))
                }
            }
            x += (rows[0].length + 1) * pixel
        }
        scope.drawPath(path, color)
    }
}

/** Bitmap text for the Pixel style; sizes itself from the pixel unit. */
@Composable
fun PixelText(text: String, pixel: Dp, color: Color, modifier: Modifier = Modifier) {
    val px = with(LocalDensity.current) { pixel.toPx() }
    Canvas(
        modifier
            .size(pixel * PixelFont.width(text), pixel * PixelFont.HEIGHT)
            .semantics { contentDescription = text },
    ) {
        PixelFont.draw(this, text, Offset.Zero, px, color)
    }
}
