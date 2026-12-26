package app.quod.games.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.quod.game.Haptics.Event as HapticEvent
import app.quod.games.ui.theme.LocalHaptics
import app.quod.games.ui.theme.LocalQuodTheme
import app.quod.games.ui.theme.Texture
import app.quod.games.ui.theme.hex
import app.quod.games.ui.theme.theme
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** The reader's locale, observed so text follows a language change without a restart. */
val currentLocale: Locale
    @Composable @ReadOnlyComposable get() = LocalConfiguration.current.locales[0]

// MARK: Press feel

/**
 * The shared touch feel (QuodCore `PressStyle`): a quick spring down on press with a light tap, a
 * softer spring back. Ripples are left out: the scale is the feedback, as on iOS.
 */
fun Modifier.pressable(
    enabled: Boolean = true,
    scale: Float = 0.95f,
    haptic: HapticEvent? = HapticEvent.Press,
    role: Role? = Role.Button,
    onClickLabel: String? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val feedback = LocalHaptics.current
    val target = if (pressed && enabled) scale else 1f
    val animated by animateFloatAsState(
        target,
        if (pressed) spring(dampingRatio = 0.9f, stiffness = 1540f) else spring(dampingRatio = 0.72f, stiffness = 500f),
        label = "press",
    )
    LaunchedEffect(pressed) { if (pressed && enabled && haptic != null) feedback.play(haptic) }
    this
        .graphicsLayer { scaleX = animated; scaleY = animated }
        .clickable(source, indication = null, enabled = enabled, onClickLabel = onClickLabel, role = role, onClick = onClick)
}

// MARK: Surfaces

/** A quiet card: surface fill, hairline edge, continuous corners. QuodCore `card(padding:)`. */
fun Modifier.card(padding: Dp = 18.dp): Modifier = composed {
    val t = theme
    val shape = RoundedCornerShape(t.cardRadius)
    this
        .then(if (!t.isDark && !t.isPixel) Modifier.shadow(10.dp, shape, ambientColor = Color.Black.copy(alpha = 0.04f), spotColor = Color.Black.copy(alpha = 0.06f)) else Modifier)
        .background(t.palette.surface, shape)
        .border(t.cardStroke, t.palette.hairline, shape)
        .padding(padding)
}

/** A grouped list surface without inner padding (practice rows, settings groups). */
fun Modifier.group(): Modifier = composed {
    val t = theme
    val shape = RoundedCornerShape(t.cardRadius)
    this
        .background(t.palette.surface, shape)
        .border(t.cardStroke, t.palette.hairline, shape)
}

/** Small caps label above a section. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    val t = theme
    Box(modifier.semantics { heading() }) {
        if (t.isPixel) {
            PixelText(text.uppercase(currentLocale), 1.6.dp, t.palette.inkSoft)
        } else {
            Text(
                text.uppercase(currentLocale),
                style = t.ui(12f, FontWeight.SemiBold).copy(letterSpacing = 0.1.em),
                color = t.palette.inkSoft,
            )
        }
    }
}

/** A large editorial title that turns to bitmap type in the Pixel style. */
@Composable
fun ThemedTitle(text: String, size: Float = 34f, modifier: Modifier = Modifier) {
    val t = theme
    if (t.isPixel) {
        PixelText(text.uppercase(currentLocale), Math.round(size / 9f).toFloat().dp, t.palette.ink, modifier.semantics { heading() })
    } else {
        Text(text, style = t.title(size), color = t.palette.ink, modifier = modifier.semantics { heading() })
    }
}

/** Page background with the style's texture: paper tooth for Book, graph paper for Pixel. */
@Composable
fun ThemedBackground(modifier: Modifier = Modifier) {
    val t = theme
    Box(modifier.fillMaxSize().background(t.palette.background)) {
        when (t.texture) {
            Texture.None -> Unit
            Texture.Paper -> PaperGrain(t.isDark)
            Texture.Graph -> GraphPaper(t.palette.hairline.copy(alpha = 0.45f))
        }
    }
}

/** Fine speckle and fibre, seeded so it never shimmers between frames. */
@Composable
private fun PaperGrain(dark: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        var seed = 0x9E3779B97F4A7C15uL
        fun next(): Float {
            seed = seed * 6364136223846793005uL + 1442695040888963407uL
            return ((seed shr 11).toDouble() / (1uL shl 53).toDouble()).toFloat()
        }
        val ink = if (dark) Color.White else hex(0x5A4A32)
        val count = (size.width * size.height / (90f * density * density)).toInt()
        for (i in 0 until count) {
            val x = next() * size.width
            val y = next() * size.height
            val r = (0.35f + next() * 0.9f) * density / 2
            val alpha = (if (dark) 0.025f else 0.05f) * (0.4f + next())
            drawCircle(ink.copy(alpha = alpha), r, Offset(x, y))
        }
        for (i in 0 until count / 60) {
            val x = next() * size.width
            val y = next() * size.height
            val angle = next() * Math.PI.toFloat()
            val length = (6 + next() * 18) * density
            drawLine(ink.copy(alpha = if (dark) 0.02f else 0.035f), Offset(x, y), Offset(x + cos(angle) * length, y + sin(angle) * length), 0.5f * density)
        }
    }
}

@Composable
private fun GraphPaper(color: Color) {
    Canvas(Modifier.fillMaxSize()) {
        val step = 8.dp.toPx()
        val path = Path()
        var x = 0f
        while (x <= size.width) { path.moveTo(x, 0f); path.lineTo(x, size.height); x += step }
        var y = 0f
        while (y <= size.height) { path.moveTo(0f, y); path.lineTo(size.width, y); y += step }
        drawPath(path, color, style = Stroke(0.5.dp.toPx()))
    }
}

/** A thin rule between rows. */
@Composable
fun Hairline(modifier: Modifier = Modifier, start: Dp = 0.dp) {
    Box(
        modifier
            .padding(start = start)
            .fillMaxWidth()
            .height(0.5.dp)
            .background(theme.palette.hairline),
    )
}

/** An icon in the theme's ink. */
@Composable
fun QIcon(icon: ImageVector, color: Color, size: Dp = 22.dp, modifier: Modifier = Modifier, contentDescription: String? = null) {
    Icon(icon, contentDescription, modifier.size(size), tint = color)
}

/** A settings row with a switch and a tick on change. QuodCore `SettingToggle`. */
@Composable
fun SettingToggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit, detail: String? = null) {
    val t = theme
    val feedback = LocalHaptics.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .toggleable(checked, role = Role.Switch) { feedback.play(HapticEvent.Toggle); onChange(it) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = t.ui(16f, FontWeight.Normal), color = t.palette.ink)
            if (detail != null) Text(detail, style = t.ui(13f, FontWeight.Normal), color = t.palette.inkSoft)
        }
        Switch(
            checked = checked,
            // The row is the one toggle TalkBack sees; the switch only shows its state.
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = t.palette.accent,
                checkedBorderColor = t.palette.accent,
                uncheckedThumbColor = t.palette.inkSoft,
                uncheckedTrackColor = t.palette.surfaceHigh,
                uncheckedBorderColor = t.palette.hairline,
            ),
        )
    }
}

/** QuodCore `ProgressRing`. */
@Composable
fun ProgressRing(progress: Double, modifier: Modifier = Modifier, lineWidth: Dp = 3.dp, tint: Color? = null) {
    val color = tint ?: LocalQuodTheme.current.palette.accent
    val animated by animateFloatAsState(progress.toFloat(), spring(stiffness = Spring.StiffnessLow), label = "ring")
    Canvas(modifier) {
        val w = lineWidth.toPx()
        val inset = w / 2
        val arcSize = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
        drawArc(color.copy(alpha = 0.22f), 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(w))
        drawArc(color, -90f, 360f * maxOf(0.02f, animated), false, Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round))
    }
}

/** One, two or three bars for the level. */
@Composable
fun DifficultyDots(level: Int, modifier: Modifier = Modifier) {
    val t = theme
    Row(modifier.size(24.dp, 20.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        for (i in 1..3) {
            Box(
                Modifier
                    .size(5.dp, (6 + i * 4).dp)
                    .background(if (i <= level) t.palette.accent else t.palette.hairline, RoundedCornerShape(if (t.isPixel) 0.dp else 2.dp)),
            )
        }
    }
}

/** A horizontal progress bar (accomplishments). */
@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    val t = theme
    val animated by animateFloatAsState(fraction, label = "bar")
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .drawBehind {
                drawRoundRect(t.palette.hairline, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
                if (animated > 0f) {
                    val w = (size.width * animated).coerceIn(6.dp.toPx(), size.width)
                    drawRoundRect(t.palette.accent, size = androidx.compose.ui.geometry.Size(w, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
                }
            },
    )
}

/** A wide rounded button. A long title shrinks a little before it is cut (iOS minimumScaleFactor). */
@Composable
fun Pill(
    title: String,
    modifier: Modifier = Modifier,
    fill: Color = theme.palette.accent,
    ink: Color = theme.palette.accentInk,
    minHeight: Dp = 48.dp,
    onClick: () -> Unit,
) {
    val t = theme
    val style = t.ui(16f, FontWeight.SemiBold).copy(color = ink, textAlign = TextAlign.Center)
    Box(
        modifier
            .heightIn(min = minHeight)
            .pressable(scale = 0.96f, onClick = onClick)
            .background(fill, if (t.isPixel) RoundedCornerShape(2.dp) else CircleShape)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(title, style = style, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.7f, maxFontSize = style.fontSize))
    }
}

/** The top of a full-height sheet: its title in the middle and the way out on the right. */
@Composable
fun SheetBar(title: String, action: String, onAction: () -> Unit, leading: (@Composable () -> Unit)? = null) {
    val t = theme
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        // The same width on both sides, so the title is centered on the sheet and never runs under the action.
        Box(Modifier.widthIn(min = 76.dp)) { leading?.invoke() }
        Box(Modifier.weight(1f).semantics { heading() }, contentAlignment = Alignment.Center) {
            Text(title, style = t.ui(17f, FontWeight.SemiBold).copy(textAlign = TextAlign.Center), color = t.palette.ink)
        }
        Box(
            Modifier.widthIn(min = 76.dp).heightIn(min = 48.dp).pressable(scale = 0.95f, haptic = null, onClick = onAction).padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterEnd,
        ) { Text(action, style = t.ui(17f, FontWeight.SemiBold), color = t.palette.accent, maxLines = 1) }
    }
}

/**
 * The first of [options] that is no taller than the room there is, or the last one, which should
 * scroll. SwiftUI's `ViewThatFits(in: .vertical)`.
 */
@Composable
fun FirstThatFits(modifier: Modifier = Modifier, vararg options: @Composable () -> Unit) {
    SubcomposeLayout(modifier) { constraints ->
        val open = constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity)
        var chosen: Placeable? = null
        for ((index, option) in options.withIndex()) {
            val last = index == options.lastIndex
            val measurable = subcompose(index, option).first()
            val placeable = measurable.measure(if (last) constraints.copy(minWidth = 0, minHeight = 0) else open)
            chosen = placeable
            if (last || placeable.height <= constraints.maxHeight) break
        }
        val it = chosen
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (it != null) it.place((constraints.maxWidth - it.width) / 2, 0)
        }
    }
}

/** A number and what it counts. With [onClick] it is a way somewhere, in the accent. */
class Stat(val value: String, val label: String, val spoken: String = value, val onClick: (() -> Unit)? = null)

/**
 * [counts] side by side, then [last], whose value is a name: as wide as it needs to be, or on a row
 * of its own when that leaves the counts no room (large text).
 */
@Composable
fun StatRow(counts: List<Stat>, last: Stat, modifier: Modifier = Modifier, dividers: Boolean = false) {
    val t = theme
    val measurer = rememberTextMeasurer()
    val value = t.ui(17f, FontWeight.SemiBold)
    val label = t.ui(12f)
    val side = 6.dp

    @Composable
    fun Item(stat: Stat, modifier: Modifier) = Column(
        modifier
            .then(if (stat.onClick != null) Modifier.heightIn(min = 48.dp).pressable(scale = 0.96f, onClick = stat.onClick) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = "${stat.label}: ${stat.spoken}" }
            .padding(horizontal = side),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        val style = value.copy(color = if (stat.onClick != null) t.palette.accent else t.palette.ink)
        BasicText(stat.value, Modifier.clearAndSetSemantics { }, style = style, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.6f, maxFontSize = style.fontSize))
        Text(stat.label, Modifier.clearAndSetSemantics { }, style = label, color = t.palette.inkSoft, maxLines = 1)
    }

    @Composable
    fun Divider() = Box(Modifier.size(0.5.dp, 30.dp).background(t.palette.hairline))

    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        fun width(stat: Stat): Dp = with(density) {
            maxOf(measurer.measure(stat.value, value, maxLines = 1).size.width, measurer.measure(stat.label, label, maxLines = 1).size.width).toDp()
        } + side * 2
        val fits = counts.maxOf(::width) * counts.size + width(last) + 2.dp <= maxWidth
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                counts.forEachIndexed { i, stat ->
                    if (dividers && i > 0) Divider()
                    Item(stat, Modifier.weight(1f))
                }
                if (fits) {
                    if (dividers) Divider()
                    Item(last, Modifier)
                }
            }
            if (!fits) Item(last, Modifier.fillMaxWidth())
        }
    }
}
