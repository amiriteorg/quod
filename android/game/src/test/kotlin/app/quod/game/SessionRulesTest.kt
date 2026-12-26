package app.quod.game

import app.quod.engine.Board
import app.quod.engine.Difficulty
import app.quod.engine.Generator
import app.quod.engine.Grader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A session on a fixed easy puzzle with isolated preferences and a recorder for feedback events. */
private class Harness(seed: String = "rules", checkMistakes: Boolean = true) {
    val clock = TestClock()
    val prefs = SudokuPreferences(InMemoryKeyValueStore()).apply { this.checkMistakes = checkMistakes }
    val recorder = Recorder()
    val session = GameSession(
        SavedGame(PuzzleKind.Practice(1), Generator.generate(seed, Difficulty.Easy)), prefs,
        feedback = { recorder.events.add(it) }, persist = { recorder.saved = it }, clock = clock,
    )

    val game: SavedGame get() = session.game
    val openCells: List<Int> get() = (0 until 81).filter { game.givens[it] == 0 }

    /** An open cell with an open peer, for tests about notes on neighbours. */
    fun openPair(): Pair<Int, Int>? {
        for (cell in openCells) {
            val peer = Board.peers[cell].firstOrNull { game.givens[it] == 0 }
            if (peer != null) return cell to peer
        }
        return null
    }

    fun write(digit: Int, cell: Int) {
        session.select(cell)
        session.enter(digit)
    }

    fun wrongDigit(cell: Int): Int = (1..9).first { it != game.solution[cell] }
}

/** Port of `SessionRulesTests.swift`. */
class SessionRulesTest {
    @Test fun theSameDigitTwiceIsANoOp() {
        val h = Harness()
        val cell = h.openCells.first()
        val digit = h.game.solution[cell]
        h.write(digit, cell)
        val history = h.game.history.size
        val events = h.recorder.events.size
        h.session.enter(digit)
        assertEquals("A second tap must not erase the digit", digit, h.game.values[cell])
        assertEquals(history, h.game.history.size)
        assertEquals(events, h.recorder.events.size)
    }

    @Test fun aMarkedMistakeKeepsPeerNotes() {
        val h = Harness(checkMistakes = true)
        val (cell, peer) = requireNotNull(h.openPair())
        val wrong = h.wrongDigit(cell)
        h.session.mode = InputMode.Pencil
        h.write(wrong, peer)
        h.session.mode = InputMode.Pen
        h.write(wrong, cell)
        assertTrue(h.game.isWrong(cell))
        assertNotEquals("A digit shown as wrong must not clean notes", 0, h.game.notes[peer] and bit(wrong))
        assertEquals(Haptics.Event.Mistake, h.recorder.events.last())
    }

    @Test fun anUnmarkedMistakeStillTidiesPeerNotes() {
        val h = Harness(checkMistakes = false)
        val (cell, peer) = requireNotNull(h.openPair())
        val wrong = h.wrongDigit(cell)
        h.session.mode = InputMode.Pencil
        h.write(wrong, peer)
        h.session.mode = InputMode.Pen
        h.write(wrong, cell)
        assertEquals(0, h.game.notes[peer] and bit(wrong))
        assertEquals("Mistakes are counted with marks off too", 1, h.game.mistakes)
        assertNotEquals("Nothing gives the mistake away", Haptics.Event.Mistake, h.recorder.events.last())
    }

    @Test fun restartKeepsTheClockMistakesAndHints() {
        val h = Harness()
        val cell = h.openCells.first()
        h.write(h.wrongDigit(cell), cell)
        h.session.requestHint()
        h.session.mode = InputMode.Pencil
        h.clock.advance(0.02)
        val before = h.session.elapsed()

        h.session.restart()
        assertTrue(h.session.elapsed() >= before)
        assertEquals(1, h.game.mistakes)
        assertEquals(1, h.game.hintsUsed)
        assertTrue(h.game.values.all { it == 0 })
        assertTrue(h.game.notes.all { it == 0 })
        assertTrue(h.game.history.isEmpty())
        assertNull(h.session.hint)
        assertEquals(InputMode.Pen, h.session.mode)
        assertTrue(h.session.isClockRunning)
        assertTrue((h.recorder.saved?.elapsed ?: 0.0) >= before)
    }

    @Test fun eraseIsDeniedOnGivensAndEmptyCells() {
        val h = Harness()
        val given = (0 until 81).first { h.game.givens[it] != 0 }
        h.session.select(given)
        h.session.erase()
        assertEquals(Haptics.Event.Deny, h.recorder.events.last())
        assertEquals(h.game.givens[given], h.game.digit(given))

        val cell = h.openCells.first()
        h.session.select(cell)
        h.session.erase()
        assertEquals(Haptics.Event.Deny, h.recorder.events.last())
        assertTrue(h.game.history.isEmpty())

        h.session.enter(h.game.solution[cell])
        h.session.erase()
        assertEquals(0, h.game.values[cell])
        assertEquals(Haptics.Event.Erase, h.recorder.events.last())
    }

    @Test fun aNoteTwiceIsGone() {
        val h = Harness()
        val cell = h.openCells.first()
        h.session.mode = InputMode.Pencil
        h.write(4, cell)
        assertEquals(bit(4), h.game.notes[cell])
        h.session.enter(4)
        assertEquals(0, h.game.notes[cell])
        assertTrue(h.game.usedNotes)
        assertEquals(0, h.game.values[cell])
    }

    @Test fun undoHistoryIsCapped() {
        val h = Harness()
        val cell = h.openCells.first()
        h.session.mode = InputMode.Pencil
        h.session.select(cell)
        repeat(450) { h.session.enter(2) }
        assertEquals(400, h.game.history.size)
        // The oldest moves fell off; the newest still undo.
        h.session.undo()
        assertEquals(bit(2), h.game.notes[cell])
        assertEquals(399, h.game.history.size)
    }

    private fun Harness.fewestGapsRow(): List<Int> =
        Board.rows.filter { row -> row.any { game.givens[it] == 0 } }.minBy { row -> row.count { game.givens[it] == 0 } }

    @Test fun closingARowPulsesIt() {
        val h = Harness()
        // The row with the fewest gaps that still leaves the grid unsolved.
        val row = h.fewestGapsRow()
        val gaps = row.filter { h.game.givens[it] == 0 }
        val pulseBefore = h.session.pulse.id
        for (cell in gaps) h.write(h.game.solution[cell], cell)
        assertFalse(h.session.isSolved)
        assertEquals(Haptics.Event.UnitComplete, h.recorder.events.last())
        assertTrue(h.session.pulse.id > pulseBefore)
        assertTrue(h.session.pulse.delays.keys.containsAll(row))
        assertEquals("The wave starts at the last digit", 0.0, h.session.pulse.delays[gaps.last()])
    }

    @Test fun theNinthCopyOfADigitIsCelebrated() {
        val h = Harness()
        // Choose a digit and a last cell whose row, column and box each keep another gap, so the
        // finishing move closes no unit and only the digit can be celebrated.
        fun keepsAGap(cell: Int, digit: Int): Boolean {
            val units = listOf(Board.rows[Board.row(cell)], Board.cols[Board.col(cell)], Board.boxes[Board.box(cell)])
            return units.all { unit -> unit.any { h.game.givens[it] == 0 && h.game.solution[it] != digit } }
        }
        var choice: Triple<Int, List<Int>, Int>? = null
        for (digit in 1..9) {
            val cells = h.openCells.filter { h.game.solution[it] == digit }
            val last = cells.firstOrNull { keepsAGap(it, digit) }
            if (last != null) {
                choice = Triple(digit, cells, last)
                break
            }
        }
        val (digit, cells, last) = requireNotNull(choice)
        for (cell in cells) if (cell != last) h.write(digit, cell)
        assertFalse(digit in h.session.finishedDigits)
        h.write(digit, last)
        assertEquals(Haptics.Event.DigitComplete, h.recorder.events.last())
        assertTrue(digit in h.session.finishedDigits)
        assertEquals((0 until 81).filter { h.game.solution[it] == digit }.toSet(), h.session.pulse.delays.keys)
    }

    @Test fun aFullWrongGridSaysNotQuite() {
        val h = Harness(checkMistakes = false)
        val open = h.openCells
        for (cell in open.dropLast(1)) h.write(h.game.solution[cell], cell)
        h.write(h.wrongDigit(open.last()), open.last())
        assertEquals(81, h.game.filledCount)
        assertFalse(h.session.isSolved)
        assertEquals(1, h.session.notQuite)
        assertEquals(Haptics.Event.Mistake, h.recorder.events.last())
    }

    @Test fun pausingBlocksInput() {
        val h = Harness()
        val cell = h.openCells.first()
        h.session.select(cell)
        h.session.togglePause()
        h.session.enter(h.game.solution[cell])
        h.session.erase()
        h.session.requestHint()
        assertEquals(0, h.game.values[cell])
        assertNull(h.session.hint)
        assertEquals(0, h.game.hintsUsed)
        h.session.togglePause()
        h.session.enter(h.game.solution[cell])
        assertEquals(h.game.solution[cell], h.game.values[cell])
    }

    @Test fun aSecondHintTapClosesTheBannerForFree() {
        val h = Harness()
        h.session.requestHint()
        assertNotNull(h.session.hint)
        assertEquals(1, h.game.hintsUsed)
        h.session.requestHint()
        assertNull(h.session.hint)
        assertEquals(1, h.game.hintsUsed)
    }

    @Test fun theSameHintAgainIsFree() {
        val h = Harness()
        h.session.requestHint()
        val first = h.session.hint
        assertNotNull(first)
        h.session.dismissHint()
        h.session.requestHint()
        assertEquals(first, h.session.hint)
        assertEquals("Reading a hint again after closing it is not a second hint", 1, h.game.hintsUsed)

        // A hint about something else is.
        h.session.advanceHint()
        h.session.advanceHint()
        assertNull("The digit is placed", h.session.hint)
        h.session.requestHint()
        assertEquals(2, h.game.hintsUsed)
    }

    @Test fun aHintElsewhereOnTheSameBoardCosts() {
        val h = Harness()
        val board = h.game.board
        val singles = h.openCells.filter { Grader.hintSteps(board, preferredCell = it).firstOrNull()?.placement?.cell == it }
        assertTrue(singles.size >= 2)
        h.session.select(singles[0])
        h.session.requestHint()
        h.session.dismissHint()
        h.session.select(singles[1])
        h.session.requestHint()
        assertEquals("Selecting another cell must not make every hint free", 2, h.game.hintsUsed)
    }

    @Test fun aHintSkipsWhatTheNotesAlreadyRuleOut() {
        // A hard grid whose next hint opens with an elimination.
        val start = SavedGame(PuzzleKind.Practice(1), Generator.generate("crossed", Difficulty.Hard))
        val values = start.values.toMutableList()
        fun board() = List(81) { if (start.givens[it] != 0) start.givens[it] else values[it] }
        var chain = Grader.hintSteps(board())
        while (true) {
            val place = chain.firstOrNull()?.placement ?: break
            values[place.cell] = place.digit
            chain = Grader.hintSteps(board())
        }
        val first = chain.first()
        val session = GameSession(start.copy(values = values, selected = null), SudokuPreferences(InMemoryKeyValueStore()), clock = TestClock())
        session.setAutoNotes(true)
        for (elimination in first.eliminations) {
            session.select(elimination.cell)
            session.note(elimination.digit)
        }
        session.select(null)
        session.requestHint()
        assertEquals("The player has already done the first step", chain[1], session.hint?.step)
        assertEquals(1, session.game.hintsUsed)
    }

    @Test fun aFinishedDigitIsDeniedNotCountedAsAMistake() {
        val h = Harness()
        val digit = 5
        for (cell in h.openCells) if (h.game.solution[cell] == digit) h.write(digit, cell)
        assertTrue(digit in h.session.finishedDigits)
        val open = h.openCells.first { h.game.values[it] == 0 }
        h.write(digit, open)
        assertEquals("All nine are placed: a tenth can only be a slip", 0, h.game.values[open])
        assertEquals(0, h.game.mistakes)
        assertEquals(Haptics.Event.Deny, h.recorder.events.last())

        // With marks off nothing is judged as it is written.
        h.prefs.checkMistakes = false
        h.write(digit, open)
        assertEquals(digit, h.game.values[open])
    }

    @Test fun aClashingNinthCopyLeavesTheDigitPlayable() {
        val h = Harness()
        val digit = 5
        val spots = h.openCells.filter { h.game.solution[it] == digit }
        for (cell in spots.dropLast(1)) h.write(digit, cell)
        // The ninth copy goes somewhere wrong, so the player can still put one in the right place.
        h.write(digit, h.openCells.first { h.game.values[it] == 0 && h.game.solution[it] != digit })
        h.write(digit, spots.last())
        assertEquals(digit, h.game.values[spots.last()])
    }

    @Test fun aClockThatJumpsBackNeverTakesTimeAway() {
        val h = Harness()
        h.clock.advance(90.0)
        h.session.setActive(false)
        h.session.setActive(true)
        h.clock.advance(-3600.0)
        assertEquals(90.0, h.session.elapsed(), 0.0)
        assertEquals(90.0, h.session.state.value.elapsed(h.clock.now()), 0.0)
        h.session.setActive(false)
        assertEquals(90.0, h.game.elapsed, 0.0)
    }

    @Test fun selectionWrapsAroundTheEdges() {
        val h = Harness()
        h.session.select(0)
        h.session.moveSelection(rows = -1, cols = 0)
        assertEquals(72, h.session.selected)
        h.session.moveSelection(rows = 0, cols = -1)
        assertEquals(80, h.session.selected)
        h.session.moveSelection(rows = 1, cols = 1)
        assertEquals(0, h.session.selected)
    }

    @Test fun theClockStopsInTheBackground() {
        val h = Harness()
        h.session.setActive(false)
        assertFalse(h.session.isClockRunning)
        val frozen = h.session.elapsed()
        h.clock.advance(0.02)
        assertEquals(frozen, h.session.elapsed(), 0.0)
        h.session.setActive(true)
        assertTrue(h.session.isClockRunning)
    }

    @Test fun keyCountPreferenceDefaultsAndPersists() {
        val defaults = InMemoryKeyValueStore()
        val prefs = SudokuPreferences(defaults)
        assertEquals(KeyCount.Remaining, prefs.keyCount)
        prefs.keyCount = KeyCount.Placed
        assertEquals(KeyCount.Placed, SudokuPreferences(defaults).keyCount)
        prefs.keyCount = KeyCount.Off
        assertEquals(KeyCount.Off, SudokuPreferences(defaults).keyCount)
        assertEquals("off", defaults.getString("sudoku.keyCount"))
    }

    @Test fun animationTriggersAreScopedPerCell() {
        val h = Harness()
        val row = h.fewestGapsRow()
        val gaps = row.filter { h.game.givens[it] == 0 }
        val first = gaps.first()
        val other = h.openCells.first { it !in row }

        // A wrong digit shakes only its own cell; another mistake does not reset the first.
        h.write(h.wrongDigit(first), first)
        assertEquals(1, h.session.cellShake[first])
        assertEquals(1, h.session.cellEntry[first])
        h.write(h.wrongDigit(other), other)
        assertEquals(1, h.session.cellShake[first])
        assertEquals(1, h.session.cellShake[other])

        // Erase and undo do not pop the cell.
        val entryBefore = h.session.cellEntry[other]
        h.session.erase()
        assertEquals(entryBefore, h.session.cellEntry[other])
        h.session.undo()
        h.session.undo()
        assertEquals(entryBefore, h.session.cellEntry[other])

        // Closing a row pulses only the pulsing cells and skips cellEntry on the closing cell.
        for (cell in gaps.dropLast(1)) h.write(h.game.solution[cell], cell)
        val last = gaps.last()
        val lastEntryBefore = h.session.cellEntry[last]
        val outsidePulseBefore = h.session.cellPulse[other]
        h.write(h.game.solution[last], last)
        assertTrue(h.session.cellPulse[last] > 0)
        assertEquals("Completion pulse owns scale on the closing cell", lastEntryBefore, h.session.cellEntry[last])
        if (other !in h.session.pulse.delays.keys) assertEquals(outsidePulseBefore, h.session.cellPulse[other])
    }
}
