package app.quod.games.ui.state

import androidx.compose.runtime.Immutable

/** QuodCore `BoardStyle`: how the board and its numerals are drawn. */
enum class BoardStyle(val title: String) {
    /** Crisp, native, the default. Inter Display numerals. */
    Clean("Clean"),
    /** A printed puzzle book: warm paper, Libre Baskerville numerals, fountain-pen entries. */
    Book("Book"),
    /** Block numerals on graph paper. */
    Pixel("Pixel"),
}

/** QuodCore `Appearance`. Night is a low-luminance warm dark for playing in bed. */
enum class Appearance(val title: String) {
    System("Auto"), Light("Light"), Dark("Dark"), Night("Night"),
}

/**
 * QuodCore `Tint`, limited to `Tint.selectable` (no green, by the owner's rule).
 * Hex values are the Swift swatches: accent and pen for light and dark, and the voxel faces.
 */
enum class Tint(
    val title: String,
    val accentLight: Long, val accentDark: Long,
    val penLight: Long, val penDark: Long,
    val voxelFront: Long, val voxelTop: Long, val voxelSide: Long,
) {
    Tangerine("Tangerine", 0xF0782A, 0xFF9B48, 0x2465C9, 0x76AEFF, 0xF58A35, 0xFFC089, 0xB8520F),
    Ocean("Ocean", 0x1F7AE0, 0x4AA3FF, 0x1A56A8, 0x8CC4FF, 0x3B8EF0, 0x9CCBFF, 0x1A56A8),
    Iris("Iris", 0x6A55D6, 0x9D8BFF, 0x4E3BB0, 0xB9ACFF, 0x7F6AF0, 0xC2B7FF, 0x4A37A8),
    Rose("Rose", 0xE0457B, 0xFF6F9F, 0x9C2F66, 0xFF9FC4, 0xF0588C, 0xFFB0CB, 0x9C2F66),
    Graphite("Graphite", 0x55555C, 0xB4B4BC, 0x2465C9, 0x76AEFF, 0x8E8E96, 0xD0D0D6, 0x4A4A52),
}

/** QuodCore `QuodSettings`: app-wide look and feel. */
@Immutable
data class LookSettings(
    val style: BoardStyle = BoardStyle.Clean,
    val appearance: Appearance = Appearance.System,
    val tint: Tint = Tint.Tangerine,
    val haptics: Boolean = true,
)

/** SudokuGame `SudokuPreferences`: Sudoku play settings, with the same defaults. */
@Immutable
data class PlayPreferences(
    val showTimer: Boolean = true,
    /** Mark a wrong digit the moment it is written. */
    val checkMistakes: Boolean = true,
    /** The player's choice for conflict marks; null follows "the opposite of Mark mistakes". */
    val conflictsChoice: Boolean? = null,
    val highlightHouse: Boolean = true,
    val highlightSame: Boolean = true,
    val autoCleanNotes: Boolean = true,
    val dimFinishedDigits: Boolean = true,
    val keyCount: KeyCount = KeyCount.Remaining,
) {
    /** Underline a digit that repeats in its row, column or box, by the rules alone. */
    val highlightConflicts: Boolean get() = conflictsChoice ?: !checkMistakes
}
