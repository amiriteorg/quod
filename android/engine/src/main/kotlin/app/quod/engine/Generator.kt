package app.quod.engine

/** A generated puzzle with its unique solution and the technique that sets its level. */
data class Puzzle(
    val givens: List<Int>,
    val solution: List<Int>,
    val difficulty: Difficulty,
    val hardest: Technique?,
    val seed: String,
) {
    val clueCount: Int get() = Board.clueCount(givens)
}

/**
 * Composes puzzles on the device from a seed string.
 *
 * A full grid is a band, stack, row, column and digit morph of one valid base grid. Clues are then
 * removed in symmetric pairs while the solution stays unique, and each candidate is graded by the
 * hardest technique a person needs. The same seed always gives the same puzzle, so a date can act
 * as a shared daily with no server.
 *
 * Port of `Packages/QuodKit/Sources/SudokuEngine/Generator.swift`. The output must equal the iOS
 * app's and the server's (`server/src/engine/generate.ts`); `GeneratorParityTest` holds it to fixtures.
 */
object Generator {
    /** Bumping this changes every puzzle. It is part of the seed, so keep it stable. */
    const val version = "sudoku-v1"

    private val base: List<Int> = listOf(
        1, 2, 3, 4, 5, 6, 7, 8, 9, 4, 5, 6, 7, 8, 9, 1, 2, 3, 7, 8, 9, 1, 2, 3, 4, 5, 6, 2, 3, 4, 5, 6, 7,
        8, 9, 1, 5, 6, 7, 8, 9, 1, 2, 3, 4, 8, 9, 1, 2, 3, 4, 5, 6, 7, 3, 4, 5, 6, 7, 8, 9, 1, 2, 6, 7, 8, 9,
        1, 2, 3, 4, 5, 9, 1, 2, 3, 4, 5, 6, 7, 8,
    )

    /** Reject puzzles that are still too full to feel like their level. */
    private fun maxClues(difficulty: Difficulty): Int = when (difficulty) {
        Difficulty.Easy -> 50
        Difficulty.Medium -> 38
        Difficulty.Hard -> 32
    }

    val baseIsValid: Boolean get() = Board.isCompleteAndValid(base)

    fun generate(seed: String, difficulty: Difficulty): Puzzle {
        val key = "$version|${difficulty.rawValue}|$seed"
        // The first 36 attempts match the original web build. Later ones are a safety net that,
        // in practice, is never reached.
        for (attempt in 0 until 400) {
            val rng = SeededRandom("$key|$attempt")
            val solution = morph(rng)
            val dug = dig(solution, rng, difficulty)
            if (dug != null) {
                return Puzzle(givens = dug.first, solution = solution, difficulty = difficulty, hardest = dug.second, seed = seed)
            }
        }
        error("Could not compose a $difficulty puzzle for $seed")
    }

    private fun morph(rng: SeededRandom): List<Int> {
        val map = listOf(0) + rng.shuffled(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9))
        val bands = rng.shuffled(listOf(0, 1, 2))
        val rowsInBand = (0 until 3).map { rng.shuffled(listOf(0, 1, 2)) }
        val rows = ArrayList<Int>(9)
        for (band in bands) for (row in rowsInBand[band]) rows.add(band * 3 + row)
        val stacks = rng.shuffled(listOf(0, 1, 2))
        val colsInStack = (0 until 3).map { rng.shuffled(listOf(0, 1, 2)) }
        val cols = ArrayList<Int>(9)
        for (stack in stacks) for (col in colsInStack[stack]) cols.add(stack * 3 + col)
        val transpose = rng.next() < 0.5
        val out = IntArray(81)
        for (row in 0 until 9) {
            for (col in 0 until 9) {
                val value = map[base[rows[row] * 9 + cols[col]]]
                out[if (transpose) col * 9 + row else row * 9 + col] = value
            }
        }
        return out.toList()
    }

    private fun removalOrder(rng: SeededRandom): List<Int> {
        val pairs: MutableList<List<Int>> = (0 until 40).map { listOf(it, 80 - it) }.toMutableList()
        pairs.add(listOf(40))
        rng.shuffle(pairs)
        return pairs.flatten()
    }

    private fun dig(solution: List<Int>, rng: SeededRandom, target: Difficulty): Pair<List<Int>, Technique?>? {
        val values = solution.toMutableList()
        var saved: Pair<List<Int>, Technique?>? = null
        var misses = 0

        for (cell in removalOrder(rng)) {
            if (values[cell] == 0) continue
            val previous = values[cell]
            values[cell] = 0
            if (Solver.countSolutions(values, limit = 2) != 1) {
                values[cell] = previous
                continue
            }
            val graded = Grader.grade(values)
            val level = graded.difficulty
            val gradedValues = graded.values
            if (!graded.solved || level == null || gradedValues == null) {
                values[cell] = previous
                misses += 1
                if (misses > 28) break
                continue
            }
            if (gradedValues != solution) {
                values[cell] = previous
                misses += 1
                continue
            }
            misses = 0
            val clues = Board.clueCount(values)
            if (level == target) {
                saved = values.toList() to graded.hardest
                // Easy keeps going until a hidden single is actually needed, then stops so the
                // grid stays approachable. Medium stops once pairs or pointing show up. Hard stops
                // at the first deeper technique.
                val easyReady = target == Difficulty.Easy &&
                    ((graded.hardest == Technique.HiddenSingle && clues <= 34) || clues <= 30)
                if (easyReady || (target == Difficulty.Medium && clues <= 32) || target == Difficulty.Hard) break
            } else if (saved != null && target == Difficulty.Easy && level != Difficulty.Easy) {
                break
            } else if (saved != null && target == Difficulty.Medium && level == Difficulty.Hard) {
                break
            }
            if (clues <= 22) break
        }

        val result = saved ?: return null
        val clues = Board.clueCount(result.first)
        if (clues > maxClues(target) || clues < 22) return null
        return result
    }
}
