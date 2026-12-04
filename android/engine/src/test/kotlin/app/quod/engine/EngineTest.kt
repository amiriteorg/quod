package app.quod.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Port of `EngineTests.swift`: the same fixtures, which the Swift engine and the TS engine also produce. */
private data class Fixture(val seed: String, val difficulty: Difficulty, val puzzle: String, val solution: String, val hardest: Technique)

private val fixtures = listOf(
    Fixture(
        "daily:2026-12-01", Difficulty.Medium,
        "548000003000000005000000690000300956000102000483000002032000000900000000700200549",
        "548961273169723485327845691271384956695172834483596712832459167954617328716238549", Technique.NakedPair,
    ),
    Fixture(
        "daily:2026-12-02", Difficulty.Medium,
        "000003008000007010070100630920300070000019000060008021058001040092600000300870000",
        "219463758634587219875192634921346875587219463463758921758921346192634587346875192", Technique.NakedPair,
    ),
    Fixture(
        "suite-easy-0", Difficulty.Easy,
        "000490300201007000040001500850040000069102750010050064008900010000800406000013000",
        "785496321231587649946321587857649132469132758312758964578964213123875496694213875", Technique.HiddenSingle,
    ),
    Fixture(
        "suite-hard-0", Difficulty.Hard,
        "000800904000040020005207083000305200900000001004018000030904600060050000200000010",
        "672831954318549726495267183186395247953472861724618539531924678867153492249786315", Technique.YWing,
    ),
    Fixture(
        "suite-medium-1", Difficulty.Medium,
        "800000520000070019601400000010200480000700000078003050000000200150040030084000005",
        "837916524542378619691425873316259487925784361478163952763591248159842736284637195", Technique.Pointing,
    ),
)

class GeneratorTest {
    @Test fun baseGridIsValid() {
        assertTrue(Generator.baseIsValid)
    }

    @Test fun randomStreamMatchesReference() {
        // FNV-1a("a") is a published test vector.
        assertEquals(0xE40C292Cu, SeededRandom.fnv1a("a"))
        val first = SeededRandom(state = 1u).next()
        assertTrue(first >= 0 && first < 1)
    }

    @Test fun matchesTheWebBuild() {
        for (fixture in fixtures) {
            val puzzle = Generator.generate(fixture.seed, fixture.difficulty)
            assertEquals(fixture.seed, fixture.puzzle, Board.string(puzzle.givens))
            assertEquals(fixture.seed, fixture.solution, Board.string(puzzle.solution))
            assertEquals(fixture.seed, fixture.hardest, puzzle.hardest)
        }
    }

    @Test fun isDeterministic() {
        val a = Generator.generate("daily:2027-01-01", Difficulty.Hard)
        val b = Generator.generate("daily:2027-01-01", Difficulty.Hard)
        assertEquals(a, b)
        val c = Generator.generate("daily:2027-01-02", Difficulty.Hard)
        assertNotEquals(a.givens, c.givens)
    }

    @Test fun everyPuzzleIsUniqueAndGradesAtItsLevel() {
        for (difficulty in Difficulty.entries) {
            val puzzles = (0 until 6).map { Generator.generate("suite-${difficulty.rawValue}-$it", difficulty) }
            for (puzzle in puzzles) {
                assertEquals(1, Solver.countSolutions(puzzle.givens, limit = 2))
                assertTrue(Board.isCompleteAndValid(puzzle.solution))
                val graded = Grader.grade(puzzle.givens)
                assertTrue(graded.solved)
                assertEquals(difficulty, graded.difficulty)
                assertEquals(puzzle.solution, graded.values)
                for (index in 0 until 81) {
                    if (puzzle.givens[index] != 0) assertEquals(puzzle.solution[index], puzzle.givens[index])
                }
            }
        }
    }

    @Test fun levelsAreRealCeilings() {
        val easy = Generator.generate("ceiling-easy", Difficulty.Easy)
        val medium = Generator.generate("ceiling-medium", Difficulty.Medium)
        val hard = Generator.generate("ceiling-hard", Difficulty.Hard)
        // Easy falls to singles alone.
        assertTrue(Grader.grade(easy.givens, upTo = Technique.HiddenSingle).solved)
        // Medium cannot be finished with singles, but can with pairs and pointing.
        assertFalse(Grader.grade(medium.givens, upTo = Technique.HiddenSingle).solved)
        assertTrue(Grader.grade(medium.givens, upTo = Technique.Claiming).solved)
        // Hard cannot be finished without the harder techniques.
        assertFalse(Grader.grade(hard.givens, upTo = Technique.Claiming).solved)
        assertTrue(Grader.grade(hard.givens).solved)
    }
}

class GraderTest {
    @Test fun nextStepNamesASingleOnAnEasyGrid() {
        val puzzle = Generator.generate("hint", Difficulty.Easy)
        val step = requireNotNull(Grader.nextStep(puzzle.givens))
        assertTrue(step.technique <= Technique.HiddenSingle)
        val placement = requireNotNull(step.placement)
        assertEquals(placement.digit, puzzle.solution[placement.cell])
    }

    @Test fun nextStepRefusesABrokenBoard() {
        val board = List(81) { 0 }.with(0, 5).with(1, 5)
        assertNull(Grader.nextStep(board))
    }

    @Test fun solverCountsMultipleSolutions() {
        assertEquals(2, Solver.countSolutions(List(81) { 0 }, limit = 2))
    }

    @Test fun xWingEliminates() {
        // In rows 1 and 9, digit 1 can only sit in columns 1 and 9, so it leaves those columns elsewhere.
        // Row 5 has a third spot, so it is not part of the wing.
        val values = IntArray(81)
        val cand = IntArray(81) { Board.all and Board.bit(1).inv() }
        for (cell in listOf(0, 8, 72, 80, 36, 40, 44)) cand[cell] = Board.all
        val step = requireNotNull(Grader.apply(Technique.XWing, values, cand))
        assertEquals(Technique.XWing, step.technique)
        assertEquals(0, cand[36] and Board.bit(1))
        assertEquals(0, cand[44] and Board.bit(1))
        assertNotEquals(0, cand[0] and Board.bit(1))
    }
}
