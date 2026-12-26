package app.quod.game

import app.quod.engine.Difficulty
import app.quod.engine.Generator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Number-first input: pick a digit up, then tap the cells it goes in. Port of `NumberFirstTests.swift`. */
class NumberFirstTest {
    private val prefs = SudokuPreferences(InMemoryKeyValueStore()).apply { numberFirst = true }
    private val puzzle = Generator.generate("number-first", Difficulty.Easy)
    private val session = GameSession(SavedGame(PuzzleKind.Practice(1), puzzle), prefs, clock = TestClock())
    private val open = (0 until 81).filter { puzzle.givens[it] == 0 }

    @Test fun aPickedUpDigitGoesInEachCellTapped() {
        val digit = 4
        val spots = open.filter { session.game.solution[it] == digit }
        assertTrue(spots.size >= 2)
        session.press(digit)
        assertEquals(digit, session.armedDigit)
        assertEquals("The screen sees it too", digit, session.state.value.armedDigit)
        assertTrue("Picking a digit up writes nothing", session.game.values.all { it == 0 })
        assertEquals("The board shows where it already is", digit, session.focusDigit)
        for (cell in spots) session.tap(cell)
        assertTrue(spots.all { session.game.values[it] == digit })
        assertNull("All nine are in: nothing left to place", session.armedDigit)
        session.press(digit)
        assertNull("A finished digit cannot be picked up", session.armedDigit)
    }

    @Test fun theSameKeyPutsItDown() {
        session.press(3)
        session.press(3)
        assertNull(session.armedDigit)
        session.tap(open[0])
        assertEquals(open[0], session.game.selected)
        assertEquals("With nothing picked up a tap only selects", 0, session.game.values[open[0]])
    }

    @Test fun aTapOnADigitPicksThatOneUp() {
        val given = (0 until 81).first { session.game.givens[it] != 0 && session.game.givens[it] !in session.finishedDigits }
        val digit = session.game.givens[given]
        session.press(digit % 9 + 1)
        session.tap(given)
        assertEquals(digit, session.armedDigit)
        assertEquals(0, session.game.mistakes)
    }

    @Test fun aRightDigitIsNeverWrittenOverButAWrongOneIs() {
        val cell = open[0]
        val right = session.game.solution[cell]
        val wrong = (1..9).first { it != right && it !in session.finishedDigits }
        session.press(wrong)
        session.tap(cell)
        assertEquals(wrong, session.game.values[cell])
        session.press(right)
        session.tap(cell)
        assertEquals(right, session.game.values[cell])
        session.press(wrong)
        session.tap(cell)
        assertEquals(right, session.game.values[cell])
        assertEquals(1, session.game.mistakes)
    }

    @Test fun notesModeMarksTheTappedCells() {
        session.hold(6)
        assertEquals(InputMode.Pencil, session.mode)
        session.tap(open[0])
        session.tap(open[1])
        assertEquals(listOf(bit(6), bit(6)), listOf(session.game.notes[open[0]], session.game.notes[open[1]]))
        session.tap(open[1])
        assertEquals("A second tap takes the mark back", 0, session.game.notes[open[1]])
    }

    @Test fun cellFirstIsUnchanged() {
        prefs.numberFirst = false
        val cell = open[0]
        session.tap(cell)
        assertNull(session.armedDigit)
        session.press(session.game.solution[cell])
        assertEquals(session.game.solution[cell], session.game.values[cell])
    }

    @Test fun turningItOffPutsTheDigitDown() {
        session.press(5)
        prefs.numberFirst = false
        session.refresh()
        assertNull(session.state.value.armedDigit)
        assertNull(session.state.value.focusDigit)
    }

    @Test fun aPauseOrAHintSetsItAside() {
        session.press(5)
        session.requestHint()
        assertEquals("Still picked up", 5, session.armedDigit)
        assertTrue("The hint has its own highlights", session.focusDigit != 5 || session.game.selected?.let(session.game::digit) == 5)
        session.dismissHint()
        assertEquals(5, session.focusDigit)
        session.pause()
        assertNull("Paused, the board is hidden", session.armedDigit)
    }
}
