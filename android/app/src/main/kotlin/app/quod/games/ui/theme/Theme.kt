package app.quod.games.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.quod.game.Appearance
import app.quod.game.BoardStyle
import app.quod.game.Tint

/** Every color a screen needs, by role. QuodCore `Palette`. */
@Immutable
data class Palette(
    val background: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val ink: Color,
    val inkSoft: Color,
    val inkFaint: Color,
    val hairline: Color,
    /** Thin lines between cells. */
    val rule: Color,
    /** Heavy lines around the boxes and the board. */
    val boxRule: Color,
    val accent: Color,
    /** Text on an accent fill. */
    val accentInk: Color,
    val givenInk: Color,
    /** Digits the player wrote. */
    val userInk: Color,
    val noteInk: Color,
    val givenFill: Color,
    val cellFill: Color,
    /** Row, column and box of the selection. */
    val houseWash: Color,
    /** Cells holding the selected digit. */
    val sameWash: Color,
    val error: Color,
    val errorWash: Color,
    /** Text on a filled error color. */
    val errorInk: Color,
)

enum class Tone { Light, Dark, Night }

/** A tint's colors (QuodCore `Tint.swatch` and `Tint.voxel`): accent and pen for light and dark, and the voxel faces. */
class Swatch(
    val accentLight: Long, val accentDark: Long, val penLight: Long, val penDark: Long,
    val voxelFront: Long, val voxelTop: Long, val voxelSide: Long,
)

val Tint.swatch: Swatch
    get() = when (this) {
        Tint.Tangerine -> Swatch(0xF0782A, 0xFF9B48, 0x2465C9, 0x76AEFF, 0xF58A35, 0xFFC089, 0xB8520F)
        Tint.Amber -> Swatch(0xD99400, 0xF5BE38, 0x2465C9, 0x76AEFF, 0xE8A817, 0xFFE082, 0x9E6B00)
        Tint.Coral -> Swatch(0xE04F3E, 0xFF7B6B, 0x9C2F3A, 0xFFA29A, 0xEA5B4A, 0xFFA397, 0xA62D21)
        Tint.Rose -> Swatch(0xE0457B, 0xFF6F9F, 0x9C2F66, 0xFF9FC4, 0xF0588C, 0xFFB0CB, 0x9C2F66)
        Tint.Iris -> Swatch(0x6A55D6, 0x9D8BFF, 0x4E3BB0, 0xB9ACFF, 0x7F6AF0, 0xC2B7FF, 0x4A37A8)
        Tint.Ocean -> Swatch(0x1F7AE0, 0x4AA3FF, 0x1A56A8, 0x8CC4FF, 0x3B8EF0, 0x9CCBFF, 0x1A56A8)
        Tint.Mint -> Swatch(0x0E9C78, 0x33D3A5, 0x0B6F78, 0x6FE0D0, 0x1DB88E, 0x8FEBD0, 0x0B6F5A)
        Tint.Graphite -> Swatch(0x55555C, 0xB4B4BC, 0x2465C9, 0x76AEFF, 0x8E8E96, 0xD0D0D6, 0x4A4A52)
    }

enum class Texture { None, Paper, Graph }

fun hex(value: Long, alpha: Float = 1f): Color = Color(
    red = ((value shr 16) and 0xFF) / 255f,
    green = ((value shr 8) and 0xFF) / 255f,
    blue = (value and 0xFF) / 255f,
    alpha = alpha,
)

/** Linear blend toward `other`, in sRGB like the Swift `mix(with:by:)`. */
fun Color.mix(other: Color, amount: Float): Color {
    if (amount <= 0f) return this
    return Color(
        red = red + (other.red - red) * amount,
        green = green + (other.green - green) * amount,
        blue = blue + (other.blue - blue) * amount,
        alpha = alpha + (other.alpha - alpha) * amount,
    )
}

/** `self` with a translucent wash composited on top, as one opaque color. */
fun Color.overlayed(wash: Color): Color {
    val a = wash.alpha
    return Color(red * (1 - a) + wash.red * a, green * (1 - a) + wash.green * a, blue * (1 - a) + wash.blue * a, 1f)
}

private fun contrast(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
}

/** White when it reads at AA (4.5:1), else whichever of white and `dark` reads better. */
private fun Color.legibleInk(dark: Color): Color {
    val white = contrast(this, Color.White)
    return if (white >= 4.5f || white >= contrast(this, dark)) Color.White else dark
}

/**
 * A resolved look: palette, type and texture. QuodCore `Theme`, including its Dynamic Type rule:
 * labels follow the reader's text size, titles and clocks by half, board digits not at all; capped
 * at 1.4 so one-handed screens still hold.
 */
@Immutable
class QuodTheme(
    val style: BoardStyle,
    val tone: Tone,
    val tint: Tint,
    /** The system font scale this theme was resolved at (to undo it where type must not grow). */
    val fontScale: Float = 1f,
) {
    val isDark: Boolean get() = tone != Tone.Light
    val isPixel: Boolean get() = style == BoardStyle.Pixel

    val textScale: Float = fontScale.coerceIn(0.88f, 1.4f)
    private val displayScale: Float = 1 + (textScale - 1) / 2

    val texture: Texture = when (style) {
        BoardStyle.Clean -> Texture.None
        BoardStyle.Book -> Texture.Paper
        BoardStyle.Pixel -> Texture.Graph
    }
    val cornerRadius: Dp = when (style) {
        BoardStyle.Clean -> 12.dp
        BoardStyle.Book -> 8.dp
        BoardStyle.Pixel -> 2.dp
    }
    val ruleWidth: Dp = if (style == BoardStyle.Pixel) 1.dp else 0.75.dp
    val boxRuleWidth: Dp = if (style == BoardStyle.Pixel) 3.dp else 2.dp

    /** Card corners: `cornerRadius + 8`, square-ish in Pixel. */
    val cardRadius: Dp = if (isPixel) 4.dp else cornerRadius + 8.dp

    /** Hairline edge on cards: 0.5pt, 2pt in Pixel. */
    val cardStroke: Dp = if (isPixel) 2.dp else 0.5.dp

    val palette: Palette = makePalette(style, tone, tint)

    /** `size` points as text that follows the reader's size by `scale`, independent of fontScale. */
    private fun scaled(size: Float, scale: Float): TextUnit = (size * scale / fontScale).sp

    /** A size that never follows the reader's text size (board digits, keypad numerals). */
    fun fixed(size: Float): TextUnit = (size / fontScale).sp

    /** Interface labels. Inter Display; monospaced in Pixel. */
    fun ui(size: Float, weight: FontWeight = FontWeight.Medium): TextStyle = when (style) {
        BoardStyle.Pixel -> TextStyle(fontFamily = FontFamily.Monospace, fontWeight = weight, fontSize = scaled(size * 0.92f, textScale))
        else -> TextStyle(fontFamily = QuodFonts.interDisplay, fontWeight = weight, fontSize = scaled(size, textScale))
    }

    /** Editorial titles such as "Today". */
    fun title(size: Float): TextStyle = when (style) {
        BoardStyle.Clean -> TextStyle(fontFamily = QuodFonts.interDisplay, fontWeight = FontWeight.Bold, fontSize = scaled(size, displayScale), letterSpacing = (-0.02).em)
        BoardStyle.Book -> TextStyle(fontFamily = QuodFonts.baskerville(700), fontWeight = FontWeight.Bold, fontSize = scaled(size * 0.86f, displayScale))
        BoardStyle.Pixel -> TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Black, fontSize = scaled(size * 0.82f, displayScale))
    }

    /** Timers and records, with tabular figures. */
    fun clock(size: Float, weight: FontWeight = FontWeight.SemiBold): TextStyle = when (style) {
        BoardStyle.Book -> TextStyle(
            fontFamily = QuodFonts.baskerville(if (weight == FontWeight.Normal) 400 else 600),
            fontSize = scaled(size * 0.92f, displayScale), fontFeatureSettings = "tnum, lnum",
        )
        else -> TextStyle(fontFamily = QuodFonts.interDisplay, fontWeight = weight, fontSize = scaled(size, displayScale), fontFeatureSettings = "tnum")
    }

    /** A numeral on the board, `size` in dp (sized to its cell, never scaled). */
    fun digit(size: Float, given: Boolean): TextStyle = when (style) {
        BoardStyle.Book -> TextStyle(fontFamily = QuodFonts.baskerville(if (given) 700 else 400), fontSize = fixed(size * 0.92f), fontFeatureSettings = "lnum")
        else -> TextStyle(fontFamily = QuodFonts.interDisplay, fontWeight = if (given) FontWeight.SemiBold else FontWeight.Normal, fontSize = fixed(size))
    }

    /** A number on the keypad. */
    fun key(size: Float): TextStyle = when (style) {
        BoardStyle.Book -> TextStyle(fontFamily = QuodFonts.baskerville(500), fontSize = fixed(size * 0.92f), fontFeatureSettings = "lnum")
        else -> TextStyle(fontFamily = QuodFonts.interDisplay, fontWeight = FontWeight.Medium, fontSize = fixed(size))
    }

    /** A pencil mark. */
    fun note(size: Float): TextStyle = when (style) {
        BoardStyle.Book -> TextStyle(fontFamily = QuodFonts.baskerville(400), fontSize = fixed(size * 0.95f), fontFeatureSettings = "lnum")
        else -> TextStyle(fontFamily = QuodFonts.interText, fontWeight = FontWeight.Medium, fontSize = fixed(size), fontFeatureSettings = "tnum")
    }

    fun withFontScale(scale: Float) = QuodTheme(style, tone, tint, scale)

    companion object {
        fun resolve(style: BoardStyle, appearance: Appearance, tint: Tint, systemDark: Boolean, fontScale: Float): QuodTheme {
            val tone = when (appearance) {
                Appearance.System -> if (systemDark) Tone.Dark else Tone.Light
                Appearance.Light -> Tone.Light
                Appearance.Dark -> Tone.Dark
                Appearance.Night -> Tone.Night
            }
            return QuodTheme(style, tone, tint, fontScale)
        }
    }
}

val LocalQuodTheme = staticCompositionLocalOf { QuodTheme(BoardStyle.Clean, Tone.Dark, Tint.Tangerine) }

/** The theme in effect. */
val theme: QuodTheme
    @Composable get() = LocalQuodTheme.current

private class Neutrals(
    val background: Long, val surface: Long, val surfaceHigh: Long,
    val ink: Long, val inkSoft: Long, val inkFaint: Long,
    val hairline: Long, val rule: Long, val boxRule: Long,
    val givenFill: Long, val cellFill: Long,
)

// Clean and Book give givens no fill of their own; Pixel keeps a graph-paper fill.
private fun neutrals(style: BoardStyle, tone: Tone): Neutrals = when (style) {
    BoardStyle.Clean -> when (tone) {
        Tone.Light -> Neutrals(0xF2F2F6, 0xFFFFFF, 0xE8E8ED, 0x111114, 0x6C6C72, 0xAEAEB4, 0xDDDDE2, 0xD6D6DC, 0x2A2A2E, 0xFFFFFF, 0xFFFFFF)
        Tone.Dark -> Neutrals(0x000000, 0x161618, 0x232326, 0xF4F4F6, 0x97979E, 0x56565C, 0x2A2A2E, 0x262629, 0xC9C9CF, 0x0C0C0D, 0x0C0C0D)
        Tone.Night -> Neutrals(0x000000, 0x0C0C0B, 0x141413, 0x9E978D, 0x5F5A54, 0x3A3734, 0x191817, 0x161514, 0x56524D, 0x050505, 0x050505)
    }
    BoardStyle.Book -> when (tone) {
        Tone.Light -> Neutrals(0xEDE6D9, 0xF7F2E8, 0xE4DBCB, 0x26221E, 0x786F64, 0xB1A797, 0xDAD1C2, 0xCEC4B4, 0x26221E, 0xF6F1E6, 0xF6F1E6)
        Tone.Dark -> Neutrals(0x15120E, 0x201B16, 0x2A241D, 0xE2D7C3, 0x938774, 0x5C5446, 0x342D25, 0x302A22, 0xC7BAA2, 0x1C1813, 0x1C1813)
        Tone.Night -> Neutrals(0x0B0906, 0x12100C, 0x1A1712, 0x9C9282, 0x5E574C, 0x3B362F, 0x1D1A15, 0x1B1813, 0x5E574C, 0x100E0B, 0x100E0B)
    }
    BoardStyle.Pixel -> when (tone) {
        Tone.Light -> Neutrals(0xE9E6F1, 0xF6F4FA, 0xDCD8E8, 0x1F1B2E, 0x6A6480, 0xA9A3BC, 0xCFCADD, 0xC9C3DA, 0x1F1B2E, 0xE4E0EE, 0xF6F4FA)
        Tone.Dark -> Neutrals(0x15131E, 0x1F1C2D, 0x2A2640, 0xEDE6F2, 0x9B93AB, 0x5D5771, 0x363149, 0x2D2940, 0xC9BED8, 0x231F35, 0x181628)
        Tone.Night -> Neutrals(0x08070C, 0x100E17, 0x17141F, 0x9A93A6, 0x5C566B, 0x38334A, 0x1C1928, 0x1A1725, 0x5C566B, 0x110F1A, 0x0B0A12)
    }
}

private fun makePalette(style: BoardStyle, tone: Tone, tint: Tint): Palette {
    val n = neutrals(style, tone)
    val light = tone == Tone.Light
    val sw = tint.swatch
    var accent = hex(if (light) sw.accentLight else sw.accentDark)
    var pen = hex(if (light) sw.penLight else sw.penDark)
    if (style == BoardStyle.Book) {
        // A book is written in with a fountain pen, whatever the accent.
        pen = hex(if (light) 0x24468A else 0x93AEDB)
    }
    if (tone == Tone.Night) {
        accent = accent.mix(Color.Black, 0.32f)
        pen = pen.mix(Color.Black, 0.38f)
    }
    val darkInk = hex(0x0B0B0C)
    val errorBase = hex(if (light) 0xD63C35 else 0xFF6A5C)
    val error = errorBase.mix(Color.Black, if (tone == Tone.Night) 0.35f else 0f)
    return Palette(
        background = hex(n.background), surface = hex(n.surface), surfaceHigh = hex(n.surfaceHigh),
        ink = hex(n.ink), inkSoft = hex(n.inkSoft), inkFaint = hex(n.inkFaint),
        hairline = hex(n.hairline), rule = hex(n.rule), boxRule = hex(n.boxRule),
        accent = accent,
        accentInk = accent.legibleInk(darkInk),
        givenInk = hex(n.ink), userInk = pen, noteInk = hex(n.inkSoft),
        givenFill = hex(n.givenFill), cellFill = hex(n.cellFill),
        houseWash = accent.copy(alpha = if (light) 0.075f else 0.10f),
        sameWash = accent.copy(alpha = if (light) 0.20f else 0.26f),
        error = error,
        errorWash = errorBase.copy(alpha = if (light) 0.12f else 0.18f),
        errorInk = error.legibleInk(darkInk),
    )
}
