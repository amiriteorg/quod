package app.quod.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.stream.Collectors

/**
 * Puzzles shared by the property tests below, composed once per level and in parallel.
 *
 * Port of `GeneratorPropertyTests.swift`.
 */
private object Corpus {
    const val size = 20
    val easy: List<Puzzle> by lazy { make(Difficulty.Easy) }
    val medium: List<Puzzle> by lazy { make(Difficulty.Medium) }
    val hard: List<Puzzle> by lazy { make(Difficulty.Hard) }

    fun puzzles(difficulty: Difficulty): List<Puzzle> = when (difficulty) {
        Difficulty.Easy -> easy
        Difficulty.Medium -> medium
        Difficulty.Hard -> hard
    }

    private fun make(difficulty: Difficulty): List<Puzzle> =
        (0 until size).toList().parallelStream()
            .map { Generator.generate("property-${difficulty.rawValue}-$it", difficulty) }
            .collect(Collectors.toList())
}

class GeneratorPropertyTest {
    @Test fun fifteenSeedsAreUniqueConsistentAndAtTheirLevel() {
        for (difficulty in Difficulty.entries) {
            val maxClues = mapOf(Difficulty.Easy to 50, Difficulty.Medium to 38, Difficulty.Hard to 32).getValue(difficulty)
            for ((index, puzzle) in Corpus.puzzles(difficulty).take(15).withIndex()) {
                val label = "$difficulty #$index"
                assertEquals(label, difficulty, puzzle.difficulty)
                assertEquals(label, "property-${difficulty.rawValue}-$index", puzzle.seed)
                assertEquals("$label is not unique", 1, Solver.countSolutions(puzzle.givens, limit = 2))
                assertTrue("$label has a broken solution", Board.isCompleteAndValid(puzzle.solution))
                assertTrue(
                    "$label has a given that disagrees with its solution",
                    (0 until 81).all { puzzle.givens[it] == 0 || puzzle.givens[it] == puzzle.solution[it] },
                )
                assertTrue("$label has ${puzzle.clueCount} clues", puzzle.clueCount in 22..maxClues)

                val graded = Grader.grade(puzzle.givens)
                assertTrue("$label does not fall to the techniques", graded.solved)
                assertEquals("$label grades as ${graded.difficulty}", difficulty, graded.difficulty)
                assertEquals(label, puzzle.hardest, graded.hardest)
                assertEquals(label, puzzle.solution, graded.values)
            }
        }
    }

    @Test fun seedsGiveDifferentGrids() {
        for (difficulty in Difficulty.entries) {
            val grids = Corpus.puzzles(difficulty).map { Board.string(it.givens) }.toSet()
            assertEquals(Corpus.size, grids.size)
        }
    }
}

class HintChainTest {
    /** The hint banner shows at most this many steps; a longer chain falls back to revealing a cell. */
    private val cap = 12

    /**
     * From the givens to the full grid, every hint chain ends in a placement that matches the
     * solution, and only its last step places a digit. Chains over the cap come back empty.
     */
    @Test fun everyChainEndsInACorrectPlacement() {
        for (difficulty in Difficulty.entries) {
            var overCap = 0
            for ((index, puzzle) in Corpus.puzzles(difficulty).withIndex()) {
                val board = puzzle.givens.toMutableList()
                var chains = 0
                while (Board.clueCount(board) < 81) {
                    val chain = Grader.stepsToNextPlacement(board, limit = 81)
                    val placement = requireNotNull(chain.lastOrNull()?.placement) {
                        "$difficulty #$index: techniques stall at ${Board.string(board)}"
                    }
                    assertTrue(chain.dropLast(1).all { it.placement == null })
                    assertEquals(0, board[placement.cell])
                    assertEquals(
                        "$difficulty #$index: ${chain.last().technique} placed a wrong digit",
                        puzzle.solution[placement.cell], placement.digit,
                    )

                    val capped = Grader.stepsToNextPlacement(board)
                    if (chain.size <= cap) {
                        assertEquals(chain, capped)
                    } else {
                        assertTrue("A chain over the cap must not be cut short", capped.isEmpty())
                        overCap += 1
                    }
                    board[placement.cell] = placement.digit
                    chains += 1
                }
                assertEquals(puzzle.solution, board)
                assertEquals(81 - puzzle.clueCount, chains)
            }
            if (difficulty != Difficulty.Hard) assertEquals("$difficulty needed a chain over $cap steps", 0, overCap)
        }
    }

    @Test fun aBrokenBoardHasNoChain() {
        val board = List(81) { 0 }.with(0, 3).with(80, 3).with(8, 3) // 8 is in the same row as cell 0
        assertTrue(Grader.stepsToNextPlacement(board).isEmpty())
        assertTrue(Grader.stepsToNextPlacement(listOf(1, 2, 3)).isEmpty())
        assertTrue(Grader.hintSteps(board).isEmpty())
    }

    @Test fun prunedHintChainsAreShorterSoundAndComplete() {
        for (difficulty in Difficulty.entries) {
            var rawElimCount = 0
            var prunedElimCount = 0
            for ((index, puzzle) in Corpus.puzzles(difficulty).take(10).withIndex()) {
                val board = puzzle.givens.toMutableList()
                while (Board.clueCount(board) < 81) {
                    val raw = Grader.stepsToNextPlacement(board, limit = 81)
                    val pruned = Grader.hintSteps(board, limit = 81)
                    val placement = requireNotNull(pruned.lastOrNull()?.placement) {
                        "$difficulty #$index: hintSteps stalled at ${Board.string(board)}"
                    }
                    assertTrue(pruned.size <= raw.size)
                    assertEquals(puzzle.solution[placement.cell], placement.digit)
                    assertTrue(pruned.dropLast(1).all { step ->
                        step.placement == null && step.eliminations.isNotEmpty() && step.patternCells.isNotEmpty() &&
                            step.eliminationSummary != null
                    })
                    assertFalse(pruned.last().nudge.isEmpty())
                    assertFalse(pruned.last().digits.isEmpty())
                    if (pruned.last().technique == Technique.HiddenSingle) assertFalse(pruned.last().unit.isEmpty())
                    rawElimCount += maxOf(0, raw.size - 1)
                    prunedElimCount += maxOf(0, pruned.size - 1)
                    board[placement.cell] = placement.digit
                }
                assertEquals(puzzle.solution, board)
            }
            if (difficulty == Difficulty.Hard) {
                assertTrue("Dependency pruning should trim unrelated eliminations on Hard puzzles", prunedElimCount < rawElimCount)
            }
        }
    }
}
