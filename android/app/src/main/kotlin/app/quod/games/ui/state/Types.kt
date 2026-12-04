package app.quod.games.ui.state

import android.text.format.DateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Presentation types the screens are built against. Each mirrors a Swift type in
 * Packages/QuodKit (named in its doc), so the real game model in `:game` maps onto them one to one.
 */

/** SudokuEngine `Difficulty`: a level is the hardest human technique a puzzle needs. */
enum class Difficulty(val title: String, val summary: String) {
    Easy("Easy", "Singles only"),
    Medium("Medium", "Pairs and pointing"),
    Hard("Hard", "Triples, wings and fish");

    /** The raw value used in ids and keys ("easy"). */
    val key: String get() = name.lowercase(Locale.ROOT)

    /** 1, 2 or 3: how many bars `DifficultyDots` fills. */
    val level: Int get() = ordinal + 1
}

/** SudokuEngine `Technique`, in the order the grader tries them. */
enum class Technique(val title: String) {
    NakedSingle("Naked single"),
    HiddenSingle("Hidden single"),
    NakedPair("Naked pair"),
    HiddenPair("Hidden pair"),
    Pointing("Pointing"),
    Claiming("Box claim"),
    NakedTriple("Naked triple"),
    HiddenTriple("Hidden triple"),
    XWing("X-Wing"),
    YWing("Y-Wing"),
    Swordfish("Swordfish"),
}

/** SudokuGame `PuzzleKind`: one of a day's three dailies, or the nth practice puzzle of a level. */
sealed interface PuzzleKind {
    data class Daily(val date: LocalDate) : PuzzleKind
    data class Practice(val number: Int) : PuzzleKind

    val day: LocalDate? get() = (this as? Daily)?.date
    val isDaily: Boolean get() = this is Daily
}

/** SudokuGame `InputMode`: write digits, or toggle pencil marks. */
enum class InputMode { Pen, Pencil }

/** SudokuGame `KeyCount`: what the small counter under each number key shows. */
enum class KeyCount(val title: String) { Remaining("Remaining"), Placed("Placed"), Off("Off") }

/** QuodCore `Clock`. */
object Clock {
    /** `8:24` or `1:02:09`. */
    fun format(seconds: Double): String {
        val total = seconds.toLong().coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.ROOT, "%d:%02d", m, s)
    }

    /** "8 minutes, 24 seconds" for TalkBack. */
    fun spoken(seconds: Double): String {
        val total = seconds.toLong().coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        val parts = buildList {
            if (h > 0) add(if (h == 1L) "1 hour" else "$h hours")
            if (m > 0) add(if (m == 1L) "1 minute" else "$m minutes")
            if (s > 0 || isEmpty()) add(if (s == 1L) "1 second" else "$s seconds")
        }
        return parts.joinToString(", ")
    }
}

/** QuodCore `Day` titles, in the reader's locale. */
object Days {
    private fun pattern(skeleton: String): DateTimeFormatter =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton), Locale.getDefault())

    /** "Friday, 4 December". */
    fun longTitle(day: LocalDate): String = pattern("EEEEMMMMd").format(day)

    /** "4 Dec". */
    fun shortTitle(day: LocalDate): String = pattern("MMMd").format(day)

    /** "December 2026". */
    fun monthTitle(day: LocalDate): String = pattern("MMMMyyyy").format(day)

    /** "M", "T", "W" ... */
    fun narrowWeekday(day: LocalDate): String = DateTimeFormatter.ofPattern("EEEEE", Locale.getDefault()).format(day)
}

/** SudokuEngine `Board`: grid geometry and candidate masks (bit `d - 1` for digit `d`). */
object Cells {
    fun row(index: Int) = index / 9
    fun col(index: Int) = index % 9
    fun box(index: Int) = (index / 27) * 3 + (index % 9) / 3

    fun bit(digit: Int): Int = 1 shl (digit - 1)

    fun sees(a: Int, b: Int): Boolean =
        a != b && (row(a) == row(b) || col(a) == col(b) || box(a) == box(b))

    val rows: List<List<Int>> = List(9) { r -> List(9) { r * 9 + it } }
    val cols: List<List<Int>> = List(9) { c -> List(9) { it * 9 + c } }
    val boxes: List<List<Int>> = List(9) { b ->
        val br = (b / 3) * 3
        val bc = (b % 3) * 3
        List(9) { (br + it / 3) * 9 + bc + it % 3 }
    }
    val units: List<List<Int>> = rows + cols + boxes
    val peers: List<List<Int>> = List(81) { i -> (0 until 81).filter { sees(i, it) } }

    fun digits(mask: Int): List<Int> = (1..9).filter { mask and bit(it) != 0 }

    /** "Row 3, column 5": how TalkBack and the hint banner name a cell. */
    fun place(index: Int) = "Row ${row(index) + 1}, column ${col(index) + 1}"
}
