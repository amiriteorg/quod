package app.quod.game

import app.quod.engine.Difficulty
import app.quod.engine.Generator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun keyboardSession(seed: String = "keyboard"): GameSession =
    GameSession(SavedGame(PuzzleKind.Practice(1), Generator.generate(seed, Difficulty.Easy)), SudokuPreferences(InMemoryKeyValueStore()), clock = TestClock())

private fun key(c: Char) = KeyEquivalent(c)

private fun map(key: KeyEquivalent, characters: String? = null, modifiers: EventModifiers = EventModifiers.none): PlayAction? =
    PlayKeys.action(key, characters ?: key.character.toString(), modifiers)

private fun map(key: String, characters: String? = null, modifiers: EventModifiers = EventModifiers.none): PlayAction? =
    map(KeyEquivalent(key.single()), characters, modifiers)

/** Port of `KeyboardPlayTests.swift`: PlayKeysTests. */
class PlayKeysTest {
    @Test fun digitsFromTheMainRowAndTheKeypad() {
        for (digit in 1..9) {
            assertEquals(PlayAction.Enter(digit), map(key('0' + digit)))
            assertEquals(PlayAction.Enter(digit), map(key('0' + digit), null, EventModifiers.numericPad))
        }
        assertNull(map("0"))
    }

    @Test fun shiftOrOptionWithADigitIsANote() {
        assertEquals(PlayAction.Note(4), map("4", "4", EventModifiers.shift))
        assertEquals(PlayAction.Note(4), map("4", "4", EventModifiers.option))
        // The key carries the digit even when the characters are the shifted or optioned symbol.
        assertEquals(PlayAction.Note(4), map("4", "$", EventModifiers.shift))
        assertEquals(PlayAction.Note(4), map("4", "¢", EventModifiers.option))
        assertEquals(PlayAction.Note(7), map("7", "7", EventModifiers.shift + EventModifiers.numericPad))
    }

    @Test fun aLayoutThatShiftsForDigitsStillWritesThem() {
        // AZERTY: the top-row key is "&" and Shift types "1". That is a digit, not a note.
        assertEquals(PlayAction.Enter(1), map("&", "1", EventModifiers.shift))
        assertEquals(PlayAction.Enter(2), map("é", "2", EventModifiers.shift))
        // Unshifted, the same key types its symbol, which is not a digit.
        assertNull(map("&", "&"))
    }

    @Test fun arrowsMove() {
        assertEquals(PlayAction.Move(rows = -1, cols = 0), map(KeyEquivalent.upArrow, null, EventModifiers.numericPad))
        assertEquals(PlayAction.Move(rows = 1, cols = 0), map(KeyEquivalent.downArrow))
        assertEquals(PlayAction.Move(rows = 0, cols = -1), map(KeyEquivalent.leftArrow))
        assertEquals(PlayAction.Move(rows = 0, cols = 1), map(KeyEquivalent.rightArrow, null, EventModifiers.function))
    }

    @Test fun editingKeys() {
        assertEquals(PlayAction.Erase, map(KeyEquivalent.delete))
        assertEquals(PlayAction.Erase, map(KeyEquivalent.deleteForward))
        // UIKit delivers Forward Delete as U+007F, not SwiftUI's U+F728.
        assertEquals(PlayAction.Erase, map("\u007F"))
        assertEquals(PlayAction.Undo, map("z", "z", EventModifiers.command))
        assertEquals(PlayAction.Redo, map("z", "Z", EventModifiers.command + EventModifiers.shift))
        assertEquals(PlayAction.Undo, map("u"))
        assertEquals(PlayAction.Undo, map("z"))
    }

    @Test fun tabWalksEmptyCells() {
        assertEquals(PlayAction.NextEmpty, map(KeyEquivalent.tab))
        assertEquals(PlayAction.PreviousEmpty, map(KeyEquivalent.tab, null, EventModifiers.shift))
        assertEquals(PlayAction.PreviousEmpty, map("\u0019"))
    }

    @Test fun modesHintsAndPause() {
        assertEquals(PlayAction.ToggleNotesMode, map("n"))
        assertEquals(PlayAction.ToggleNotesMode, map("N", "N", EventModifiers.shift))
        assertEquals(PlayAction.Hint, map("h"))
        assertEquals(PlayAction.TogglePause, map(KeyEquivalent.space))
        assertEquals(PlayAction.AdvanceHint, map(KeyEquivalent.`return`))
        assertEquals(PlayAction.AdvanceHint, map("\u0003", null, EventModifiers.numericPad))
        assertEquals(PlayAction.DismissHint, map(KeyEquivalent.escape))
    }

    @Test fun leavesSystemShortcutsAlone() {
        assertNull(map("n", "n", EventModifiers.command))
        assertNull(map("h", "h", EventModifiers.command))
        assertNull(map("1", "1", EventModifiers.command))
        assertNull(map("z", "z", EventModifiers.control))
        assertNull(map("5", "5", EventModifiers.control))
        assertNull(map("q"))
    }
}

/** Port of `KeyboardPlayTests.swift`: KeyboardSessionTests. */
class KeyboardSessionTest {
    @Test fun tabFindsTheNextAndPreviousEmptyCell() {
        val session = keyboardSession()
        val empties = (0 until 81).filter { session.game.digit(it) == 0 }
        assertTrue(empties.size > 2)
        // From no selection: the first empty cell, or the last going back.
        session.select(null)
        assertEquals(empties.first(), session.emptyCell(forward = true))
        assertEquals(empties.last(), session.emptyCell(forward = false))
        session.select(empties[0])
        session.perform(PlayAction.NextEmpty)
        assertEquals(empties[1], session.selected)
        session.perform(PlayAction.PreviousEmpty)
        assertEquals(empties[0], session.selected)
        // Wraps around both ends.
        session.perform(PlayAction.PreviousEmpty)
        assertEquals(empties.last(), session.selected)
        session.perform(PlayAction.NextEmpty)
        assertEquals(empties[0], session.selected)
    }

    @Test fun tabSkipsFilledCellsAndGivens() {
        val session = keyboardSession()
        val empties = (0 until 81).filter { session.game.digit(it) == 0 }
        session.select(empties[1])
        session.enter(session.game.solution[empties[1]])
        session.select(empties[0])
        session.perform(PlayAction.NextEmpty)
        assertEquals(empties[2], session.selected)
        assertEquals(0, session.emptyCell(forward = true)?.let { session.game.digit(it) })
    }

    @Test fun noEmptyCellLeavesTheSelection() {
        val session = keyboardSession()
        val empties = (0 until 81).filter { session.game.digit(it) == 0 }
        // Fill all but one, then that one is its own next and previous.
        for (cell in empties.dropLast(1)) {
            session.select(cell)
            session.enter(session.game.solution[cell])
        }
        val last = empties.last()
        session.select(last)
        assertEquals(last, session.emptyCell(forward = true))
        assertEquals(last, session.emptyCell(forward = false))
    }

    @Test fun noteTogglesWithoutChangingMode() {
        val session = keyboardSession()
        val cell = (0 until 81).first { session.game.digit(it) == 0 }
        session.select(cell)
        session.perform(PlayAction.Note(3))
        assertEquals(InputMode.Pen, session.mode)
        assertNotEquals(0, session.game.notes[cell] and bit(3))
        session.perform(PlayAction.Note(3))
        assertEquals(0, session.game.notes[cell] and bit(3))
        // In notes mode a plain digit is a note too.
        session.perform(PlayAction.ToggleNotesMode)
        session.perform(PlayAction.Enter(5))
        assertNotEquals(0, session.game.notes[cell] and bit(5))
        assertEquals(0, session.game.values[cell])
    }

    @Test fun redoPutsBackWhatUndoTookAway() {
        val session = keyboardSession()
        val empties = (0 until 81).filter { session.game.digit(it) == 0 }
        val a = empties[0]
        val b = empties[1]
        session.select(a)
        session.enter(session.game.solution[a])
        session.select(b)
        session.perform(PlayAction.Note(2))
        assertFalse(session.canRedo)

        session.perform(PlayAction.Undo)
        session.perform(PlayAction.Undo)
        assertTrue(session.game.values[a] == 0 && session.game.notes[b] == 0)
        assertTrue(session.canRedo)

        session.perform(PlayAction.Redo)
        assertEquals(session.game.solution[a], session.game.values[a])
        assertEquals(a, session.selected)
        session.perform(PlayAction.Redo)
        assertNotEquals(0, session.game.notes[b] and bit(2))
        assertFalse(session.canRedo)

        // And undo works again after a redo.
        session.perform(PlayAction.Undo)
        assertEquals(0, session.game.notes[b])
    }

    @Test fun aNewMoveClearsRedo() {
        val session = keyboardSession()
        val empties = (0 until 81).filter { session.game.digit(it) == 0 }
        session.select(empties[0])
        session.enter(session.game.solution[empties[0]])
        session.undo()
        assertTrue(session.canRedo)
        session.select(empties[1])
        session.enter(session.game.solution[empties[1]])
        assertFalse(session.canRedo)
        session.redo()
        assertEquals(0, session.game.values[empties[0]])
    }

    @Test fun restartClearsRedo() {
        val session = keyboardSession()
        val cell = (0 until 81).first { session.game.digit(it) == 0 }
        session.select(cell)
        session.enter(session.game.solution[cell])
        session.undo()
        session.restart()
        assertFalse(session.canRedo)
    }

    @Test fun hintKeysPassThroughWithoutAHint() {
        val session = keyboardSession()
        assertNull(session.hint)
        assertFalse(session.perform(PlayAction.AdvanceHint))
        assertFalse(session.perform(PlayAction.DismissHint))
        assertTrue(session.perform(PlayAction.Hint))
        assertNotNull(session.hint)
        assertTrue(session.perform(PlayAction.DismissHint))
        assertNull(session.hint)
    }

    @Test fun pausedBoardIgnoresInput() {
        val session = keyboardSession()
        val cell = (0 until 81).first { session.game.digit(it) == 0 }
        session.select(cell)
        session.perform(PlayAction.TogglePause)
        assertTrue(session.isPaused)
        session.perform(PlayAction.Enter(session.game.solution[cell]))
        session.perform(PlayAction.NextEmpty)
        assertEquals(0, session.game.values[cell])
        assertEquals(cell, session.selected)
        session.perform(PlayAction.TogglePause)
        assertFalse(session.isPaused)
    }
}

/** Port of `NoteShortcutTests.swift`: a long press on a number key toggles that pencil mark without leaving pen mode. */
class NoteShortcutTest {
    private fun session(): Pair<GameSession, Recorder> = makeSession(seed = "note-shortcut")

    @Test fun togglesTheNoteAndKeepsPenMode() {
        val (session, haptic) = session()
        val cell = (0 until 81).first { session.game.givens[it] == 0 }
        session.select(cell)
        assertEquals(InputMode.Pen, session.mode)

        session.toggleNote(4)
        assertEquals(bit(4), session.game.notes[cell])
        assertEquals("A note, not a digit", 0, session.game.values[cell])
        assertEquals(InputMode.Pen, session.mode)
        assertTrue(session.game.usedNotes)
        assertEquals(Haptics.Event.Note, haptic.events.last())

        session.toggleNote(7)
        assertEquals(bit(4) or bit(7), session.game.notes[cell])
        session.toggleNote(4)
        assertEquals(bit(7), session.game.notes[cell])
        assertEquals(InputMode.Pen, session.mode)
    }

    @Test fun undoTakesTheNoteBack() {
        val (session, _) = session()
        val cell = (0 until 81).first { session.game.givens[it] == 0 }
        session.select(cell)
        session.toggleNote(2)
        session.undo()
        assertEquals(0, session.game.notes[cell])
    }

    @Test fun refusesGivensAndFilledCells() {
        val (session, haptic) = session()
        val given = (0 until 81).first { session.game.givens[it] != 0 }
        session.select(given)
        haptic.events.clear()
        session.toggleNote(1)
        assertEquals(0, session.game.notes[given])
        assertEquals(listOf(Haptics.Event.Deny), haptic.events)

        val open = (0 until 81).first { session.game.givens[it] == 0 }
        session.select(open)
        session.enter(session.game.solution[open])
        haptic.events.clear()
        session.toggleNote(1)
        assertEquals(0, session.game.notes[open])
        assertEquals(listOf(Haptics.Event.Deny), haptic.events)
    }

    @Test fun doesNothingWithoutASelectionOrWhilePaused() {
        val (session, haptic) = session()
        session.select(null)
        haptic.events.clear()
        session.toggleNote(5)
        assertTrue(session.game.notes.all { it == 0 })
        assertTrue(haptic.events.isEmpty())

        val cell = (0 until 81).first { session.game.givens[it] == 0 }
        session.select(cell)
        session.togglePause()
        haptic.events.clear()
        session.toggleNote(5)
        assertEquals(0, session.game.notes[cell])
        assertTrue(haptic.events.isEmpty())
    }

    @Test fun ignoresDigitsOffThePad() {
        val (session, _) = session()
        val cell = (0 until 81).first { session.game.givens[it] == 0 }
        session.select(cell)
        session.toggleNote(0)
        session.toggleNote(10)
        assertEquals(0, session.game.notes[cell])
    }

    @Test fun inPencilModeItMatchesATap() {
        val (session, _) = session()
        val cell = (0 until 81).first { session.game.givens[it] == 0 }
        session.select(cell)
        session.mode = InputMode.Pencil
        session.toggleNote(3)
        assertEquals(bit(3), session.game.notes[cell])
        session.enter(3)
        assertEquals(0, session.game.notes[cell])
        assertEquals(InputMode.Pencil, session.mode)
    }
}
