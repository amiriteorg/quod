package app.quod.game

import app.quod.engine.Board
import app.quod.engine.Difficulty
import app.quod.engine.Generator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rule-based duplicate marks: what "Highlight conflicts" shows, and that it never uses the solution. Port of `ConflictTests.swift`. */
class ConflictTest {
    private val game = SavedGame(PuzzleKind.Practice(1), Generator.generate("conflicts", Difficulty.Easy))

    /** An empty cell in a unit and a given digit elsewhere in the same unit. */
    private fun openCellBesideAGiven(units: List<List<Int>>): Pair<Int, Int>? {
        for (unit in units) {
            val open = unit.firstOrNull { game.givens[it] == 0 }
            val given = unit.firstOrNull { game.givens[it] != 0 }
            if (open != null && given != null) return open to given
        }
        return null
    }

    private fun SavedGame.withValue(cell: Int, value: Int) = copy(values = values.toMutableList().also { it[cell] = value })

    @Test fun aFreshPuzzleHasNone() {
        assertTrue(game.conflictingCells.isEmpty())
    }

    @Test fun aRepeatMarksBothCells() {
        for ((house, units) in listOf("row" to Board.rows, "column" to Board.cols, "box" to Board.boxes)) {
            val (cell, given) = requireNotNull(openCellBesideAGiven(units)) { house }
            val game = game.withValue(cell, game.givens[given])
            assertTrue(house, cell in game.conflictingCells)
            assertTrue("The given it repeats is marked too; neither is called wrong", given in game.conflictingCells)
            assertTrue(house, game.conflicts(cell) && game.conflicts(given))
        }
    }

    @Test fun aWrongDigitThatRepeatsNothingIsNotMarked() {
        // Find an open cell and a wrong digit that appears nowhere among its peers.
        val pick = (0 until 81).asSequence().mapNotNull { cell ->
            if (game.givens[cell] != 0) return@mapNotNull null
            val seen = Board.peers[cell].map { game.digit(it) }.toSet()
            val digit = (1..9).firstOrNull { it != game.solution[cell] && it !in seen } ?: return@mapNotNull null
            cell to digit
        }.first()
        val (cell, digit) = pick
        val game = game.withValue(cell, digit)
        assertTrue("Mark mistakes would flag it", game.isWrong(cell))
        assertFalse("Conflicts never consult the solution", cell in game.conflictingCells)
    }

    @Test fun agreesWithTheSingleCellCheckEverywhere() {
        val (cell, given) = requireNotNull(openCellBesideAGiven(Board.rows))
        var game = game.withValue(cell, game.givens[given])
        val (other, otherGiven) = requireNotNull(openCellBesideAGiven(Board.cols.reversed()))
        game = game.withValue(other, game.givens[otherGiven])

        val marked = game.conflictingCells
        for (index in 0 until 81) assertEquals("Cell $index", game.conflicts(index), index in marked)
    }

    @Test fun aSolvedGridHasNone() {
        val game = game.copy(values = List(81) { if (game.givens[it] == 0) game.solution[it] else 0 })
        assertTrue(game.isSolved)
        assertTrue(game.conflictingCells.isEmpty())
    }
}

/** The setting: on by default only while "Mark mistakes" is off, until the player chooses. */
class ConflictPreferenceTest {
    @Test fun followsMarkMistakesUntilChosen() {
        val prefs = SudokuPreferences(InMemoryKeyValueStore())
        assertTrue(prefs.checkMistakes)
        assertFalse("Off while mistakes are marked", prefs.highlightConflicts)
        prefs.checkMistakes = false
        assertTrue("On for purists who turn mistakes off", prefs.highlightConflicts)
        prefs.checkMistakes = true
        assertFalse(prefs.highlightConflicts)
    }

    @Test fun aChoiceSticksAndPersists() {
        val store = InMemoryKeyValueStore()
        val prefs = SudokuPreferences(store)
        prefs.highlightConflicts = true
        assertTrue(prefs.highlightConflicts)
        prefs.checkMistakes = false
        prefs.checkMistakes = true
        assertTrue("An explicit choice no longer follows Mark mistakes", prefs.highlightConflicts)

        val reopened = SudokuPreferences(store)
        assertTrue(reopened.highlightConflicts)

        reopened.highlightConflicts = false
        reopened.checkMistakes = false
        assertFalse(SudokuPreferences(store).highlightConflicts)
        assertEquals(false, reopened.state.value.highlightConflicts)
    }
}
