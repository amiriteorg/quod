package app.quod.games.ui.review

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.quod.game.Clock
import app.quod.game.SolveRecord
import app.quod.game.SolveShare
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.components.drawWordmark
import app.quod.games.ui.state.Days
import app.quod.games.ui.theme.QuodTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * The picture that is shared: the fingerprint, the time and what was good about it, in the player's
 * look. No digits. SudokuGame `ShareCard`: 360 by 540, at three pixels a point.
 */
object SharePicture {
    private const val SCALE = 3f
    private val width = (360 * SCALE).toInt()
    private val height = (540 * SCALE).toInt()

    /** Draws the card. Safe off the main thread: the text measurer is its own. */
    fun render(context: Context, record: SolveRecord, givens: List<Int>, order: List<Double?>, streak: Int?, look: QuodTheme): ImageBitmap {
        // The reader's text size is theirs, not the picture's.
        val t = look.withFontScale(1f)
        val density = Density(SCALE, fontScale = 1f)
        val measurer = TextMeasurer(createFontFamilyResolver(context), density, LayoutDirection.Ltr, cacheSize = 0)
        val image = ImageBitmap(width, height)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(image), Size(width.toFloat(), height.toFloat())) {
            drawRect(t.palette.background)
            inset(28.dp.toPx()) { card(record, givens, order, streak, t, measurer) }
        }
        return image
    }

    private fun DrawScope.card(record: SolveRecord, givens: List<Int>, order: List<Double?>, streak: Int?, t: QuodTheme, measurer: TextMeasurer) {
        val p = t.palette
        fun text(value: String, style: TextStyle) = measurer.measure(value, style, maxLines = 1, softWrap = false)

        val wordmark = 18.dp.toPx()
        drawWordmark(wordmark / 6, t)
        val site = text("quod.app", t.ui(13f))
        drawText(site, p.inkSoft, Offset(size.width - site.size.width, (wordmark - site.size.height) / 2))

        val merits = fitted((SolveShare.merits(record) + "filled faint to bold").joinToString(" · "), t.ui(13f), measurer, size.width)
        val meritsTop = size.height - merits.size.height
        drawText(merits, p.inkSoft, Offset(0f, meritsTop))

        val time = text(Clock.format(record.seconds), t.clock(52f))
        val timeTop = meritsTop - time.size.height
        drawText(time, p.ink, Offset(0f, timeTop))
        SolveShare.streak(record, streak)?.let { days ->
            val count = text("$days", t.clock(24f))
            val baseline = timeTop + time.firstBaseline
            val left = size.width - count.size.width
            drawText(count, p.ink, Offset(left, baseline - count.firstBaseline))
            // The flame stands on the number's baseline, as tall as its digits and a little more.
            val flame = 24.dp.toPx()
            translate(left - 5.dp.toPx() - flame, baseline - flame * 0.9f) {
                scale(flame / 24f, pivot = Offset.Zero) { for (path in flamePaths) drawPath(path, p.accent) }
            }
        }

        val title = text(SolveShare.title(record) { Days.shortTitle(it) }, t.ui(14f))
        val titleTop = timeTop - title.size.height
        drawText(title, p.inkSoft, Offset(0f, titleTop))

        // The picture itself, midway between the top line and the words.
        val top = wordmark + (titleTop - wordmark - size.width) / 2
        inset(0f, top, 0f, size.height - top - size.width) { drawFingerprint(givens, order, 1f, t) }
    }

    /** One line of text, a little smaller if that is what it takes to fit. */
    private fun fitted(text: String, style: TextStyle, measurer: TextMeasurer, room: Float): TextLayoutResult {
        val layout = measurer.measure(text, style, maxLines = 1, softWrap = false)
        if (layout.size.width <= room) return layout
        return measurer.measure(text, style.copy(fontSize = style.fontSize * maxOf(0.7f, room / layout.size.width * 0.99f)), maxLines = 1, softWrap = false)
    }

    private val flamePaths by lazy { QuodIcons.FLAME_FILL.map { PathParser().parsePathString(it).toPath() } }
}

/**
 * Share a solve: its picture and its line of text. Without a log there is no [order] to show, and
 * every cell counts as filled at the end. If the picture cannot be made, the text goes alone.
 */
suspend fun shareSolve(context: Context, record: SolveRecord, givens: List<Int>?, order: List<Double?>?, streak: Int?, look: QuodTheme) {
    val title = SolveShare.title(record) { Days.shortTitle(it) }
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, SolveShare.text(record, streak) { Days.shortTitle(it) })
        .putExtra(Intent.EXTRA_TITLE, title)
    val picture = givens?.let {
        withContext(Dispatchers.Default) {
            val image = SharePicture.render(context, record, it, order ?: it.map { digit -> if (digit == 0) 1.0 else null }, streak, look)
            save(context, image, record.id)
        }
    }
    if (picture != null) {
        send.setType("image/png").putExtra(Intent.EXTRA_STREAM, picture).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The share sheet shows its preview from the clip, and passes the permission on with it.
        send.clipData = ClipData.newUri(context.contentResolver, title, picture)
    }
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}

/** The picture as a file other apps may read, once told where it is; the cache is cleared by the system. */
private suspend fun save(context: Context, image: ImageBitmap, id: String): Uri? = withContext(Dispatchers.IO) {
    try {
        val folder = File(context.cacheDir, "share").apply { mkdirs() }
        val file = File(folder, "quod-${id.replace(':', '-')}.png")
        file.outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        FileProvider.getUriForFile(context, "${context.packageName}.share", file)
    } catch (_: IOException) {
        null
    }
}
