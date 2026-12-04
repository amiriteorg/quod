package app.quod.games.ui.profile

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import app.quod.game.Sticker
import app.quod.games.ui.components.QIcon
import app.quod.games.ui.components.QuodIcons
import app.quod.games.ui.play.rememberReduceMotion
import app.quod.games.ui.theme.hex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A die-cut sticker: white edge, gradient face, glyph, a soft gloss and a slight tilt. Holo
 * stickers carry a rainbow foil that drifts (still, when animations are off). QuodCore `StickerView`;
 * Android has no tilt source here, so the foil drifts as iOS's does without motion data.
 */
@Composable
fun StickerView(sticker: Sticker, size: Dp, modifier: Modifier = Modifier, locked: Boolean = false, tilted: Boolean = true) {
    val shape = remember(sticker.shape) { StickerOutline(sticker.shape) }
    val angle = if (tilted) stickerAngle(sticker.id) else 0f
    val reduceMotion = rememberReduceMotion()
    val holo = sticker.rarity == Sticker.Rarity.Holo && !locked
    val drift = if (holo && !reduceMotion) {
        val transition = rememberInfiniteTransition(label = "foil")
        val value by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(8000, easing = LinearEasing), RepeatMode.Restart), label = "foil")
        value
    } else 35f
    Box(
        modifier
            .size(size)
            .graphicsLayer { rotationZ = angle }
            .shadow(if (locked) size * 0f else size * 0.06f, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.18f), spotColor = Color.Black.copy(alpha = 0.18f))
            .clearAndSetSemantics { contentDescription = if (locked) "Locked sticker" else "${sticker.name} sticker" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size)) {
            val edge = this.size.width * 0.07f
            val outer = stickerPath(sticker.shape, Rect(Offset.Zero, this.size))
            val inner = stickerPath(sticker.shape, Rect(Offset(edge, edge), Size(this.size.width - 2 * edge, this.size.height - 2 * edge)))
            drawPath(outer, if (locked) Color.Gray.copy(alpha = 0.18f) else Color.White)
            if (locked) {
                drawPath(inner, Color.Gray.copy(alpha = 0.28f))
            } else {
                val colors = sticker.colors.map { hex(it.toLong()) }
                drawPath(inner, Brush.linearGradient(colors, start = Offset.Zero, end = Offset(this.size.width, this.size.height)))
            }
            if (holo) {
                clipPath(inner) {
                    rotate(drift) {
                        drawCircle(Brush.sweepGradient(FOIL, center), radius = this.size.maxDimension, center = center, blendMode = BlendMode.Overlay)
                    }
                }
            }
            if (!locked) {
                drawPath(inner, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f), Color.Transparent), startY = 0f, endY = this.size.height / 2))
            }
        }
        if (locked) QIcon(QuodIcons.Lock, Color.Gray.copy(alpha = 0.55f), size * 0.26f)
        else QIcon(QuodIcons.symbol(sticker.symbol), Color.White, size * 0.42f)
    }
}

private val FOIL = listOf(0xFF3B30, 0xFF9500, 0xFFCC00, 0x34C759, 0x32ADE6, 0x007AFF, 0xAF52DE, 0xFF3B30).map { hex(it.toLong(), 0.55f) }

/** A stable small tilt from the id, so a sticker always sits the same way (−6° to 6°). */
fun stickerAngle(id: String): Float {
    var hash = 0
    for (scalar in id.codePoints().toArray()) hash = (hash * 31 + scalar) and 0xFFFF
    return (hash % 13 - 6).toFloat()
}

/** QuodCore `StickerShape`: circle, squircle, hexagon, or a scalloped seal. */
fun stickerPath(shape: Sticker.Shape, r: Rect): Path = Path().apply {
    when (shape) {
        Sticker.Shape.Circle -> addOval(r)
        Sticker.Shape.Squircle -> addRoundRect(RoundRect(r, CornerRadius(r.width * 0.3f)))
        Sticker.Shape.Hexagon -> {
            val radius = r.width / 2
            for (i in 0 until 6) {
                val a = i * PI / 3 - PI / 2
                val x = (r.center.x + radius * cos(a)).toFloat()
                val y = (r.center.y + radius * sin(a)).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        Sticker.Shape.Seal -> {
            val radius = r.width / 2
            val steps = 144
            for (i in 0..steps) {
                val a = i.toDouble() / steps * 2 * PI
                val rr = radius * (0.93 + 0.07 * cos(a * 12))
                val x = (r.center.x + rr * cos(a)).toFloat()
                val y = (r.center.y + rr * sin(a)).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
    }
}

/** The sticker's outline as a [Shape], for its shadow. */
private class StickerOutline(private val kind: Sticker.Shape) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(stickerPath(kind, Rect(Offset.Zero, size)))
}
