package app.quod.engine

/**
 * Grid geometry and candidate bitmasks shared by the solver, grader and generator.
 *
 * Cells are indexed 0..80, row-major. A candidate mask uses bit `d - 1` for digit `d`
 * (Swift's `UInt16`; here an `Int` holding 9 bits).
 *
 * Port of `Packages/QuodKit/Sources/SudokuEngine/Board.swift`.
 */
object Board {
    const val all: Int = 0x1FF

    fun row(index: Int): Int = index / 9
    fun col(index: Int): Int = index % 9
    fun box(index: Int): Int = (index / 27) * 3 + (index % 9) / 3

    fun bit(digit: Int): Int = 1 shl (digit - 1)

    fun sees(a: Int, b: Int): Boolean =
        a != b && (row(a) == row(b) || col(a) == col(b) || box(a) == box(b))

    val rows: List<List<Int>> = (0 until 9).map { r -> (0 until 9).map { r * 9 + it } }
    val cols: List<List<Int>> = (0 until 9).map { c -> (0 until 9).map { it * 9 + c } }
    val boxes: List<List<Int>> = (0 until 9).map { b ->
        val br = (b / 3) * 3
        val bc = (b % 3) * 3
        (0 until 3).flatMap { r -> (0 until 3).map { c -> (br + r) * 9 + bc + c } }
    }

    /** Rows, then columns, then boxes: the order the grader searches in. */
    val units: List<List<Int>> = rows + cols + boxes

    /** The 20 cells that share a row, column or box with each cell, in ascending order. */
    val peers: List<List<Int>> = (0 until 81).map { i -> (0 until 81).filter { sees(i, it) } }

    fun digits(mask: Int): List<Int> = (1..9).filter { mask and bit(it) != 0 }

    fun count(mask: Int): Int = Integer.bitCount(mask)

    /** The digit for a single-bit mask. */
    fun digitOfSingle(mask: Int): Int = Integer.numberOfTrailingZeros(mask) + 1

    fun clueCount(values: List<Int>): Int = values.count { it != 0 }

    fun isCompleteAndValid(values: List<Int>): Boolean {
        if (values.size != 81) return false
        for (unit in units) {
            var mask = 0
            for (index in unit) {
                val value = values[index]
                if (value !in 1..9) return false
                val b = bit(value)
                if (mask and b != 0) return false
                mask = mask or b
            }
        }
        return true
    }

    fun unitName(unit: List<Int>): String {
        val first = unit[0]
        if (unit.all { row(it) == row(first) }) return "row ${row(first) + 1}"
        if (unit.all { col(it) == col(first) }) return "column ${col(first) + 1}"
        return "box ${box(first) + 1}"
    }

    /** k-combinations in lexicographic order of the input. */
    fun <T> combinations(items: List<T>, k: Int): List<List<T>> {
        val out = ArrayList<List<T>>()
        val current = ArrayList<T>(k)
        fun walk(start: Int) {
            if (current.size == k) {
                out.add(ArrayList(current))
                return
            }
            if (start >= items.size) return
            for (i in start until items.size) {
                current.add(items[i])
                walk(i + 1)
                current.removeAt(current.size - 1)
            }
        }
        walk(0)
        return out
    }

    /**
     * Parse an 81-character string of digits, `0` or `.` for an empty cell. Like Swift's
     * `compactMap(wholeNumberValue)`, characters that are not digits are skipped.
     */
    fun parse(text: String): List<Int>? {
        val values = ArrayList<Int>(81)
        for (ch in text) {
            when {
                ch == '.' -> values.add(0)
                ch in '0'..'9' -> values.add(ch - '0')
            }
        }
        return if (values.size == 81) values else null
    }

    fun string(values: List<Int>): String = values.joinToString("")
}
