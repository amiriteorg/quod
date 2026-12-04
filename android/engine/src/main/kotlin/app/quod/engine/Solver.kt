package app.quod.engine

/**
 * Backtracking solution counter with a most-constrained-cell heuristic.
 *
 * Port of `Packages/QuodKit/Sources/SudokuEngine/Solver.swift`.
 */
object Solver {
    /**
     * Count solutions, stopping once [limit] is reached.
     * 0 means unsolvable, 1 unique, and [limit] means "at least this many".
     */
    fun countSolutions(input: List<Int>, limit: Int = 2): Int {
        val rowUsed = IntArray(9)
        val colUsed = IntArray(9)
        val boxUsed = IntArray(9)
        val empty = IntArray(81)
        var total = 0

        for (index in 0 until 81) {
            val value = input[index]
            if (value != 0) {
                if (value !in 1..9) return 0
                val b = Board.bit(value)
                val r = Board.row(index)
                val c = Board.col(index)
                val x = Board.box(index)
                if (rowUsed[r] and b != 0 || colUsed[c] and b != 0 || boxUsed[x] and b != 0) return 0
                rowUsed[r] = rowUsed[r] or b
                colUsed[c] = colUsed[c] or b
                boxUsed[x] = boxUsed[x] or b
            } else {
                empty[total++] = index
            }
        }

        // `budget` is what is still wanted, so a branch never counts past the overall limit.
        fun search(filled: Int, budget: Int): Int {
            if (filled == total) return 1
            var bestAt = filled
            var bestMask = 0
            var bestCount = 10
            for (i in filled until total) {
                val cell = empty[i]
                val used = rowUsed[Board.row(cell)] or colUsed[Board.col(cell)] or boxUsed[Board.box(cell)]
                val candidates = Board.all and used.inv()
                val count = Integer.bitCount(candidates)
                if (count < bestCount) {
                    bestCount = count
                    bestMask = candidates
                    bestAt = i
                    if (count < 2) break
                }
            }
            if (bestCount == 0) return 0

            empty.swap(filled, bestAt)
            val cell = empty[filled]
            val r = Board.row(cell)
            val c = Board.col(cell)
            val x = Board.box(cell)
            var found = 0
            var mask = bestMask
            while (mask != 0) {
                val b = mask and -mask
                mask = mask xor b
                rowUsed[r] = rowUsed[r] or b
                colUsed[c] = colUsed[c] or b
                boxUsed[x] = boxUsed[x] or b
                found += search(filled + 1, budget - found)
                rowUsed[r] = rowUsed[r] xor b
                colUsed[c] = colUsed[c] xor b
                boxUsed[x] = boxUsed[x] xor b
                if (found >= budget) break
            }
            empty.swap(filled, bestAt)
            return found
        }

        return search(0, limit)
    }

    /** The unique solution, or null when there are none or several. */
    fun solve(input: List<Int>): List<Int>? {
        if (countSolutions(input, limit = 2) != 1) return null
        val values = input.toIntArray()
        fun fill(index: Int): Boolean {
            if (index == 81) return true
            if (values[index] != 0) return fill(index + 1)
            var used = 0
            for (peer in Board.peers[index]) if (values[peer] != 0) used = used or Board.bit(values[peer])
            for (digit in 1..9) {
                if (used and Board.bit(digit) != 0) continue
                values[index] = digit
                if (fill(index + 1)) return true
            }
            values[index] = 0
            return false
        }
        return if (fill(0)) values.toList() else null
    }

    private fun IntArray.swap(a: Int, b: Int) {
        val t = this[a]
        this[a] = this[b]
        this[b] = t
    }
}
