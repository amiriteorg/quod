package app.quod.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A known puzzle with one solution (the `suite-easy-0` fixture). */
internal const val PUZZLE_TEXT = "000490300201007000040001500850040000069102750010050064008900010000800406000013000"
internal const val SOLUTION_TEXT = "785496321231587649946321587857649132469132758312758964578964213123875496694213875"

/** Port of `BoardSolverTests.swift`: BoardTests. */
class BoardTest {
    @Test fun everyCellHasTwentyPeers() {
        for (cell in 0 until 81) {
            val peers = Board.peers[cell]
            assertEquals(20, peers.size)
            assertFalse(cell in peers)
            assertEquals(20, peers.toSet().size)
            assertTrue(peers.all { Board.sees(cell, it) })
        }
        assertFalse(Board.sees(0, 0))
    }

    @Test fun twentySevenUnitsCoverTheGridThreeTimes() {
        assertEquals(27, Board.units.size)
        assertTrue(Board.units.all { it.size == 9 && it.toSet().size == 9 })
        val hits = IntArray(81)
        for (unit in Board.units) for (cell in unit) hits[cell] += 1
        assertTrue(hits.all { it == 3 })
        // Rows, then columns, then boxes.
        assertEquals((0 until 9).toList(), Board.units[0])
        assertEquals((0 until 81 step 9).toList(), Board.units[9])
        assertEquals(listOf(0, 1, 2, 9, 10, 11, 18, 19, 20), Board.units[18])
        assertEquals("row 5", Board.unitName(Board.units[4]))
        assertEquals("column 3", Board.unitName(Board.units[9 + 2]))
        assertEquals("box 9", Board.unitName(Board.units[18 + 8]))
    }

    @Test fun geometryOfOneCell() {
        // Row 5, column 8 sits in box 6 (0-based: row 4, col 7, box 5).
        val cell = 4 * 9 + 7
        assertEquals(4, Board.row(cell))
        assertEquals(7, Board.col(cell))
        assertEquals(5, Board.box(cell))
        assertTrue(cell in Board.boxes[5])
    }

    @Test fun masksAndDigits() {
        val mask = Board.bit(1) or Board.bit(5) or Board.bit(9)
        assertEquals(listOf(1, 5, 9), Board.digits(mask))
        assertEquals(3, Board.count(mask))
        assertEquals(7, Board.digitOfSingle(Board.bit(7)))
        assertEquals((1..9).toList(), Board.digits(Board.all))
        assertTrue(Board.digits(0).isEmpty())
    }

    @Test fun combinationsAreLexicographic() {
        val pairs = Board.combinations(listOf(1, 2, 3, 4), 2)
        assertEquals(listOf(listOf(1, 2), listOf(1, 3), listOf(1, 4), listOf(2, 3), listOf(2, 4), listOf(3, 4)), pairs)
        assertEquals(84, Board.combinations((0 until 9).toList(), 3).size)
        assertTrue(Board.combinations(listOf(1, 2), 3).isEmpty())
    }

    @Test fun parseAndStringRoundTrip() {
        val values = requireNotNull(Board.parse(PUZZLE_TEXT))
        assertEquals(81, values.size)
        assertEquals(PUZZLE_TEXT, Board.string(values))
        // Dots read as empty cells and come back as zeros.
        val dotted = PUZZLE_TEXT.replace("0", ".")
        assertEquals(values, Board.parse(dotted))
        assertEquals(PUZZLE_TEXT.count { it != '0' }, Board.clueCount(values))
    }

    @Test fun parseRejectsTheWrongLength() {
        assertNull(Board.parse(PUZZLE_TEXT.dropLast(1)))
        assertNull(Board.parse(PUZZLE_TEXT + "1"))
        assertNull(Board.parse(""))
    }

    @Test fun completeAndValidAcceptsOnlyAFinishedGrid() {
        val solution = requireNotNull(Board.parse(SOLUTION_TEXT))
        assertTrue(Board.isCompleteAndValid(solution))

        assertFalse(Board.isCompleteAndValid(solution.with(40, 0)))
        assertFalse(Board.isCompleteAndValid(solution.with(1, solution[0])))

        // Swapping two cells keeps the row legal but breaks their columns.
        val swapped = solution.toMutableList().apply { this[0] = solution[1]; this[1] = solution[0] }
        assertFalse(Board.isCompleteAndValid(swapped))

        assertFalse(Board.isCompleteAndValid(solution.with(0, 10)))
        assertFalse(Board.isCompleteAndValid(solution.dropLast(1)))
    }
}

/** Port of `BoardSolverTests.swift`: SolverTests. */
class SolverTest {
    /** "`limit` means at least this many": the count stops at the limit instead of overshooting it. */
    @Test fun limitIsRespectedOnAnOpenBoard() {
        for (limit in 1..6) {
            val empty = List(81) { 0 }
            assertEquals("limit $limit", limit, Solver.countSolutions(empty, limit = limit))
            val sparse = empty.with(0, 1).with(40, 5).with(80, 9)
            assertEquals("limit $limit", limit, Solver.countSolutions(sparse, limit = limit))
        }
    }

    @Test fun aUniquePuzzleHasOneSolution() {
        val puzzle = requireNotNull(Board.parse(PUZZLE_TEXT))
        assertEquals(1, Solver.countSolutions(puzzle, limit = 2))
        assertEquals(SOLUTION_TEXT, Solver.solve(puzzle)?.let(Board::string))
        val solution = requireNotNull(Board.parse(SOLUTION_TEXT))
        assertEquals(solution, Solver.solve(solution))
    }

    @Test fun duplicateGivensHaveNoSolution() {
        val board = List(81) { 0 }.with(0, 5).with(8, 5)
        assertEquals(0, Solver.countSolutions(board))
        assertNull(Solver.solve(board))
    }

    @Test fun aCellWithNoCandidatesHasNoSolution() {
        // Row 1 holds 1–8 in columns 2–9 and the 9 sits just below the first cell, so the first
        // cell has nothing left although no given repeats.
        val board = MutableList(81) { 0 }
        for (col in 1 until 9) board[col] = col
        board[9] = 9
        assertEquals(0, Solver.countSolutions(board))
    }

    @Test fun outOfRangeValuesHaveNoSolution() {
        assertEquals(0, Solver.countSolutions(List(81) { 0 }.with(3, 12)))
    }

    @Test fun severalSolutionsSolveToNil() {
        assertNull(Solver.solve(List(81) { 0 }))
    }
}

/** Port of `BoardSolverTests.swift`: TechniqueOrderTests. */
class TechniqueOrderTest {
    @Test fun levelsFollowTheTechniqueOrder() {
        assertEquals((1..Technique.entries.size).toList(), Technique.entries.map { it.rank })
        assertTrue(Technique.NakedSingle < Technique.HiddenSingle)
        assertTrue(Technique.Claiming < Technique.NakedTriple)
        assertEquals(listOf(Technique.NakedSingle, Technique.HiddenSingle), Technique.entries.filter { it.difficulty == Difficulty.Easy })
        assertEquals(
            listOf(Technique.NakedPair, Technique.HiddenPair, Technique.Pointing, Technique.Claiming),
            Technique.entries.filter { it.difficulty == Difficulty.Medium },
        )
        assertEquals(
            listOf(Technique.NakedTriple, Technique.HiddenTriple, Technique.XWing, Technique.YWing, Technique.Swordfish),
            Technique.entries.filter { it.difficulty == Difficulty.Hard },
        )
    }

    @Test fun rawValuesMatchSwiftAndTheServer() {
        assertEquals(
            listOf("naked-single", "hidden-single", "naked-pair", "hidden-pair", "pointing", "claiming",
                "naked-triple", "hidden-triple", "x-wing", "y-wing", "swordfish"),
            Technique.entries.map { it.rawValue },
        )
        assertEquals(listOf("easy", "medium", "hard"), Difficulty.entries.map { it.rawValue })
        assertEquals(Technique.YWing, Technique.of("y-wing"))
        assertEquals(Difficulty.Hard, Difficulty.of("hard"))
        assertNull(Difficulty.of("Hard"))
    }

    @Test fun candidatesReflectTheGivens() {
        val puzzle = requireNotNull(Board.parse(PUZZLE_TEXT))
        val cand = requireNotNull(Grader.candidates(puzzle))
        val solution = requireNotNull(Board.parse(SOLUTION_TEXT))
        for (cell in 0 until 81) {
            if (puzzle[cell] != 0) {
                assertEquals(0, cand[cell])
            } else {
                assertNotEquals(0, cand[cell] and Board.bit(solution[cell]))
                for (peer in Board.peers[cell]) {
                    if (puzzle[peer] != 0) assertEquals(0, cand[cell] and Board.bit(puzzle[peer]))
                }
            }
        }
        val broken = puzzle.with(0, 4) // already in row 1
        assertNull(Grader.candidates(broken))
    }
}

internal fun List<Int>.with(index: Int, value: Int): List<Int> = toMutableList().also { it[index] = value }
