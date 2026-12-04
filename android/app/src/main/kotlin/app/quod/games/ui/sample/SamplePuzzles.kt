package app.quod.games.ui.sample

import app.quod.games.ui.state.Difficulty
import java.util.Random

/**
 * Sample grids for the presentation layer until `:game` composes real ones. Each is a relabelled,
 * reshuffled copy of one classic puzzle with a unique solution, so every sample is valid and solvable.
 */
internal object SamplePuzzles {
    private const val GIVENS = "530070000600195000098000060800060003400803001700020006060000280000419005000080079"
    private const val SOLUTION = "534678912672195348198342567859761423426853791713924856961537284287419635345286179"

    class Grid(val givens: List<Int>, val solution: List<Int>)

    fun grid(seed: Long): Grid {
        val random = Random(seed)
        val digits = (1..9).shuffled(random)
        fun order(): List<Int> {
            val bands = listOf(0, 1, 2).shuffled(random)
            return bands.flatMap { b -> listOf(0, 1, 2).shuffled(random).map { b * 3 + it } }
        }
        val rows = order()
        val cols = order()
        val transpose = random.nextBoolean()
        val g = GIVENS.map { it - '0' }
        val s = SOLUTION.map { it - '0' }
        fun remap(source: List<Int>): List<Int> = List(81) { index ->
            var r = rows[index / 9]
            var c = cols[index % 9]
            if (transpose) r = c.also { c = r }
            val v = source[r * 9 + c]
            if (v == 0) 0 else digits[v - 1]
        }
        return Grid(remap(g), remap(s))
    }

    fun daily(day: Long, difficulty: Difficulty): Grid = grid(day * 7 + difficulty.ordinal)

    fun practice(number: Int, difficulty: Difficulty): Grid = grid(10_000L + number * 13L + difficulty.ordinal)
}
