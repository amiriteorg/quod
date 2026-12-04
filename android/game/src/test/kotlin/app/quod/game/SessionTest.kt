package app.quod.game

import app.quod.engine.Board
import app.quod.engine.Difficulty
import app.quod.engine.Generator
import app.quod.engine.Grader
import app.quod.engine.Step
import app.quod.engine.Technique
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Port of `SessionTests.swift`: SessionTests. */
class SessionTest {
    @Test fun writesAndUndoes() {
        val (session, recorder) = makeSession()
        val cell = (0 until 81).first { session.game.givens[it] == 0 }
        session.select(cell)
        session.enter(session.game.solution[cell])
        assertEquals(session.game.solution[cell], session.game.values[cell])
        assertEquals(session.game.solution[cell], recorder.saved?.values?.get(cell))
        session.undo()
        assertEquals(0, session.game.values[cell])
    }

    @Test fun refusesGivens() {
        val (session, recorder) = makeSession()
        val given = (0 until 81).first { session.game.givens[it] != 0 }
        session.select(given)
        session.enter(1)
        assertEquals(0, session.game.values[given])
        assertEquals(Haptics.Event.Deny, recorder.events.last())
    }

    @Test fun countsAndMarksMistakes() {
        val (session, recorder) = makeSession()
        val cell = (0 until 81).first { session.game.givens[it] == 0 }
        val wrong = (1..9).first { it != session.game.solution[cell] }
        session.select(cell)
        session.enter(wrong)
        assertEquals(1, session.game.mistakes)
        assertTrue(session.game.isWrong(cell))
        assertEquals(Haptics.Event.Mistake, recorder.events.last())
        // Undo does not erase the count.
        session.undo()
        assertEquals(1, session.game.mistakes)
    }

    @Test fun pencilMarksToggleAndClearFromPeers() {
        val (session, _) = makeSession()
        val cell = (0 until 81).first { session.game.givens[it] == 0 }
        val digit = session.game.solution[cell]
        val peer = Board.peers[cell].first { session.game.givens[it] == 0 }
        session.mode = InputMode.Pencil
        session.select(peer)
        session.enter(digit)
        assertNotEquals(0, session.game.notes[peer] and bit(digit))
        assertTrue(session.game.usedNotes)
        session.mode = InputMode.Pen
        session.select(cell)
        session.enter(digit)
        assertEquals(0, session.game.notes[peer] and bit(digit))
        // One undo restores both the digit and the cleared mark.
        session.undo()
        assertNotEquals(0, session.game.notes[peer] and bit(digit))
    }

    @Test fun autoNotesToggleOnOffAndOnlyShowTwoOrMoreOptions() {
        val (session, _) = makeSession()
        // Place one manual note first to verify toggling auto-notes preserves it.
        val manualCell = (0 until 81).first { session.game.digit(it) == 0 && Integer.bitCount(session.game.candidates(it)) == 1 }
        val manualDigit = session.game.solution[manualCell]
        session.mode = InputMode.Pencil
        session.select(manualCell)
        session.enter(manualDigit)
        assertEquals(bit(manualDigit), session.game.displayedNotes(manualCell))

        // Turn Auto notes on: cells with 2+ candidates show them; 1-option cells do not get auto notes.
        session.setAutoNotes(true)
        var sawSingle = false
        var sawMulti = false
        for (index in 0 until 81) {
            if (session.game.digit(index) != 0) continue
            val candidates = session.game.candidates(index)
            if (Integer.bitCount(candidates) >= 2) {
                sawMulti = true
                assertEquals(candidates, session.game.autoCandidates(index))
                assertEquals(candidates or session.game.notes[index], session.game.displayedNotes(index))
            } else {
                sawSingle = true
                assertEquals(0, session.game.autoCandidates(index))
                assertEquals(session.game.notes[index], session.game.displayedNotes(index))
            }
        }
        assertTrue(sawSingle && sawMulti)

        // Manually toggling off one auto candidate hides it, and undo brings it back.
        val multiCell = (0 until 81).first { session.game.digit(it) == 0 && Integer.bitCount(session.game.candidates(it)) >= 2 }
        val cand = Board.digits(session.game.autoCandidates(multiCell)).first()
        session.select(multiCell)
        session.enter(cand)
        assertEquals(0, session.game.displayedNotes(multiCell) and bit(cand))
        session.undo()
        assertNotEquals(0, session.game.displayedNotes(multiCell) and bit(cand))

        // Turn Auto notes off: all auto notes vanish, manual note stays.
        session.setAutoNotes(false)
        for (index in 0 until 81) {
            if (session.game.digit(index) != 0) continue
            assertEquals(if (index == manualCell) bit(manualDigit) else 0, session.game.displayedNotes(index))
        }
    }

    @Test fun hintsAlwaysEndInTheRightDigit() {
        val (session, _) = makeSession(Difficulty.Medium, seed = "hint-chain")
        var guardCount = 0
        while (!session.isSolved && guardCount < 200) {
            session.requestHint()
            // Walk the chain to its placement.
            while (session.hint != null) session.advanceHint()
            guardCount += 1
        }
        assertTrue(session.isSolved)
        assertEquals(0, session.game.mistakes)
        assertEquals(guardCount, session.game.hintsUsed)
    }

    @Test fun hintFindsAMistakeFirst() {
        val (session, _) = makeSession()
        val cell = (0 until 81).first { session.game.givens[it] == 0 }
        session.select(cell)
        session.enter((1..9).first { it != session.game.solution[cell] })
        session.requestHint()
        assertEquals(Hint.Kind.Mistake(listOf(cell)), session.hint?.kind)
        session.advanceHint()
        assertEquals(0, session.game.values[cell])
    }

    @Test fun hintFindsAndClearsMultipleMistakesInOneUndoableMove() {
        val (session, _) = makeSession()
        val open = (0 until 81).filter { session.game.givens[it] == 0 }
        val a = open[0]
        val b = open[1]
        val wrongA = (1..9).first { it != session.game.solution[a] }
        val wrongB = (1..9).first { it != session.game.solution[b] }
        session.select(a); session.enter(wrongA)
        session.select(b); session.enter(wrongB)
        session.requestHint()
        // Selected cell b is prioritized first, and both wrong cells are flagged.
        assertEquals(Hint.Kind.Mistake(listOf(b, a)), session.hint?.kind)
        assertEquals(setOf(a, b), session.hint?.mistakeCells)
        session.advanceHint()
        assertNull(session.hint)
        assertTrue(session.game.values[a] == 0 && session.game.values[b] == 0)
        // One undo restores both cleared mistakes.
        session.undo()
        assertTrue(session.game.values[a] == wrongA && session.game.values[b] == wrongB)
    }

    @Test fun singleStepHintOpensAsNudgeThenExplainsThenPlaces() {
        val (session, _) = makeSession(Difficulty.Easy, seed = "nudge-flow")
        session.requestHint()
        val first = requireNotNull(session.hint)
        assertEquals(Hint.Stage.Nudge, first.stage)
        assertNull("Nudge must not spoil the digit yet", first.previewDigit)
        if (first.step?.technique == Technique.HiddenSingle) {
            assertNull("Hidden single nudge keeps the target cell hidden", first.targetCell)
            assertNull(session.selected)
            assertFalse(first.unitCells.isEmpty())
        }
        // Advance once: reveals full explanation, target cell, and preview digit.
        session.advanceHint()
        val detail = requireNotNull(session.hint)
        assertEquals(Hint.Stage.Detail, detail.stage)
        val preview = requireNotNull(detail.previewDigit)
        assertEquals(preview.cell, detail.targetCell)
        assertEquals(preview.cell, session.selected)
        assertEquals("Explain stage previews without placing yet", 0, session.game.values[preview.cell])
        // Advance again: places the digit and dismisses the hint.
        session.advanceHint()
        assertNull(session.hint)
        assertEquals(preview.digit, session.game.values[preview.cell])
    }

    @Test fun manualSolveDismissesHintWhileNotesKeepItOpen() {
        val (session, _) = makeSession(Difficulty.Easy, seed = "manual-dismiss")
        session.requestHint()
        val step = requireNotNull(session.hint?.step)
        val placement = requireNotNull(step.placement)

        // Jotting a pencil note while reading a hint keeps the hint banner open.
        session.mode = InputMode.Pencil
        session.select(placement.cell)
        session.enter(placement.digit)
        assertNotNull(session.hint)

        // Writing the digit in pen dismisses the hint automatically.
        session.mode = InputMode.Pen
        session.enter(placement.digit)
        assertNull(session.hint)
        assertEquals(placement.digit, session.game.values[placement.cell])
    }

    @Test fun hintPrioritizesSelectedCellWhenDirectlySolvable() {
        val (session, _) = makeSession(Difficulty.Easy, seed = "selected-cell")
        val candidates = requireNotNull(Grader.candidates(session.game.board))
        // Pick the last naked single on the board (not the first cell the default scanner would pick).
        val singles = (0 until 81).filter { session.game.digit(it) == 0 && Integer.bitCount(candidates[it]) == 1 }
        val chosen = if (singles.size >= 2) singles.last() else singles.first()
        session.select(chosen)
        session.requestHint()
        val placement = requireNotNull(session.hint?.step?.placement)
        assertEquals(chosen, placement.cell)
    }

    @Test fun multiStepHintAppliesEliminationsToNotesAndSupportsBack() {
        // Build a Hard puzzle state where an elimination step precedes a placement.
        val puzzle = Generator.generate("hard-chain-notes", Difficulty.Hard)
        val board = puzzle.givens.toMutableList()
        var chain: List<Step> = emptyList()
        while (Board.clueCount(board) < 81) {
            val steps = Grader.hintSteps(board)
            if (steps.size >= 2) {
                chain = steps
                break
            }
            val p = steps.lastOrNull()?.placement ?: break
            board[p.cell] = p.digit
        }
        val elimStep = chain.first()
        val elim = elimStep.eliminations.first()

        val start = SavedGame(PuzzleKind.Practice(1), puzzle)
        val game = start.copy(values = List(81) { if (start.givens[it] == 0 && board[it] != 0) board[it] else start.values[it] })
        val session = GameSession(game, SudokuPreferences(InMemoryKeyValueStore()), clock = TestClock())
        session.setAutoNotes(true)
        assertNotEquals(0, session.game.displayedNotes(elim.cell) and bit(elim.digit))

        // Open hint at step 0 (elimination step starts in detail with no selection).
        session.select(null, haptic = false)
        session.requestHint()
        assertEquals(Hint.Stage.Detail, session.hint?.stage)
        assertEquals(false, session.hint?.canGoBack)
        assertTrue(session.hintAffectsNotes(elimStep))

        // Advancing applies the elimination to auto-notes and moves to step 1.
        session.advanceHint()
        assertEquals(0, session.game.displayedNotes(elim.cell) and bit(elim.digit))
        assertEquals(true, session.hint?.canGoBack)

        // Stepping back returns to step 0 without crashing or losing the chain.
        session.retreatHint()
        assertEquals(false, session.hint?.canGoBack)

        // Undoing after dismissing restores the eliminated note.
        session.dismissHint()
        session.undo()
        assertNotEquals(0, session.game.displayedNotes(elim.cell) and bit(elim.digit))
    }

    @Test fun solvingPulsesTheWholeBoard() {
        val (session, recorder) = makeSession()
        val open = (0 until 81).filter { session.game.givens[it] == 0 }
        for (cell in open) {
            session.select(cell)
            session.enter(session.game.solution[cell])
        }
        assertTrue(session.isSolved)
        assertTrue(session.game.completed)
        assertEquals(81, session.pulse.delays.size)
        assertEquals(Haptics.Event.Solved, recorder.events.last())
        assertTrue(Haptics.Event.UnitComplete in recorder.events)
    }

    @Test fun pauseStopsTheClock() {
        val clock = TestClock()
        val (session, _) = makeSession(clock = clock)
        session.togglePause()
        val frozen = session.elapsed()
        clock.advance(0.03)
        assertEquals(frozen, session.elapsed(), 0.0)
        assertFalse(session.isClockRunning)
        session.togglePause()
        assertTrue(session.isClockRunning)
    }

    /** Leaving the app pauses; pausing twice does not unpause, and a solved game stays solved. */
    @Test fun pauseIsNotAToggle() {
        val (session, _) = makeSession()
        session.pause()
        session.pause()
        assertTrue(session.isPaused)
        assertFalse(session.isClockRunning)
    }

    @Test fun aSolvedGameCannotRestartOrPause() {
        val (session, _) = makeSession()
        for (cell in 0 until 81) {
            if (session.game.givens[cell] != 0) continue
            session.select(cell)
            session.enter(session.game.solution[cell])
        }
        assertTrue(session.isSolved)
        session.restart()
        session.pause()
        assertTrue("Restart must not reopen a solved game", session.isSolved)
        assertTrue(session.game.completed)
        assertFalse(session.isPaused)
    }

    // Beyond the Swift suite: what Compose collects.

    @Test fun theStateFlowFollowsEveryIntent() {
        val clock = TestClock()
        val (session, _) = makeSession(clock = clock)
        val cell = (0 until 81).first { session.game.givens[it] == 0 }
        session.select(cell)
        assertEquals(cell, session.state.value.selected)
        session.enter(session.game.solution[cell])
        val state = session.state.value
        assertEquals(session.game, state.game)
        assertTrue(state.canUndo)
        assertFalse(state.canRedo)
        assertEquals(1, state.cellEntry[cell])
        session.mode = InputMode.Pencil
        assertEquals(InputMode.Pencil, session.state.value.mode)
        session.undo()
        assertTrue(session.state.value.canRedo)
        // The clock ticks from the snapshot alone.
        clock.advance(12.0)
        assertEquals(12.0, session.state.value.elapsed(clock.now()), 1e-9)
        session.togglePause()
        assertTrue(session.state.value.isPaused)
        assertFalse(session.state.value.isClockRunning)
        assertEquals(12.0, session.state.value.game.elapsed, 1e-9)
    }

    @Test fun theSnapshotFoldsInTheClock() {
        val clock = TestClock()
        val (session, recorder) = makeSession(clock = clock)
        clock.advance(42.5)
        assertEquals(42.5, session.snapshot.elapsed, 1e-9)
        assertEquals(0.0, session.game.elapsed, 0.0)
        session.setActive(false)
        assertEquals(42.5, recorder.saved?.elapsed ?: 0.0, 1e-9)
    }
}

/** Port of `SessionTests.swift`: StoreTests (the offline parts; the guest score queue is online). */
class StoreTest {
    private fun solved(game: SavedGame, seconds: Double, hints: Int = 0): SavedGame = game.copy(
        values = List(81) { if (game.givens[it] == 0) game.solution[it] else 0 },
        elapsed = seconds,
        hintsUsed = hints,
        completed = true,
    )

    @Test fun streakCountsDailiesOnTheirOwnDay() = runBlocking<Unit> {
        val day = Day(2026, 12, 2)
        var today = day.adding(-2)
        val store = SudokuStore(InMemoryStorage(), today = { today }, clock = TestClock())
        for (offset in 0 until 3) {
            today = day.adding(offset - 2)
            val game = store.daily(today, Difficulty.Easy)
            val result = store.finish(solved(game, 200.0), BoardStyle.Clean, Appearance.System)
            assertEquals(offset + 1, result.streak)
        }
        assertEquals(3, store.currentStreak)
        // An archive solve today does not extend the streak.
        val old = store.daily(day.adding(-10), Difficulty.Easy)
        val result = store.finish(solved(old, 100.0), BoardStyle.Clean, Appearance.System)
        assertEquals(3, result.streak)
        assertTrue(result.earned.any { it.id == "archive" })
        assertNotNull(store.trophies["streak3"])
    }

    @Test fun personalBestsIgnoreHintedSolves() = runBlocking<Unit> {
        val store = SudokuStore(InMemoryStorage(), today = { Day(2026, 12, 2) }, clock = TestClock())
        val first = store.practice(Difficulty.Easy)
        store.finish(solved(first, 300.0), BoardStyle.Clean, Appearance.System)
        val second = store.practice(Difficulty.Easy)
        assertNotEquals(first.id, second.id)
        val hinted = store.finish(solved(second, 100.0, hints = 2), BoardStyle.Clean, Appearance.System)
        assertFalse(hinted.isNewBest)
        assertEquals(300.0, store.best(Difficulty.Easy))
        val third = store.practice(Difficulty.Easy)
        val fast = store.finish(solved(third, 200.0), BoardStyle.Book, Appearance.Night)
        assertTrue(fast.isNewBest)
        assertEquals(300.0, fast.previousBest)
        assertTrue(fast.earned.map { it.id }.containsAll(listOf("best", "book", "night")))
    }

    @Test fun persistsAcrossLaunches() = runBlocking<Unit> {
        val storage = InMemoryStorage()
        val day = Day(2026, 12, 2)
        val a = SudokuStore(storage, today = { day }, clock = TestClock())
        val game = a.daily(day, Difficulty.Medium)
        val edited = game.copy(values = game.values.toMutableList().also { it[game.givens.indexOf(0)] = 5 })
        a.save(edited)
        val b = SudokuStore(storage, today = { day }, clock = TestClock())
        assertEquals(edited.values, b.games[game.id]?.values)
        assertNotEquals(SudokuStore.Status.Fresh, b.status(PuzzleKind.Daily(day), Difficulty.Medium))
    }

    @Test fun refreshDayUpdatesStreakAcrossMidnight() = runBlocking<Unit> {
        var day = Day(2026, 12, 2)
        val store = SudokuStore(InMemoryStorage(), today = { day }, clock = TestClock())

        val easy = store.daily(day, Difficulty.Easy)
        store.finish(solved(easy, 165.0), BoardStyle.Clean, Appearance.System)
        assertEquals(1, store.currentStreak)
        assertEquals(1, store.solvedCount())
        assertEquals(1, store.longestStreak)
        assertEquals(165.0, store.best(Difficulty.Easy))

        // Same day: refreshDay is a no-op.
        assertFalse(store.refreshDay())
        assertEquals(0, store.dayRevision)

        // Next day: streak still alive at 1, revision increments.
        day = day.adding(1)
        assertTrue(store.refreshDay())
        assertEquals(1, store.dayRevision)
        assertEquals(1, store.state.value.dayRevision)
        assertEquals(1, store.currentStreak)
        assertTrue(store.dailiesSolved(day).isEmpty())

        // Two days after solve without playing: streak drops to 0, longestStreak and solved stay 1.
        day = day.adding(1)
        assertTrue(store.refreshDay())
        assertEquals(2, store.dayRevision)
        assertEquals(0, store.currentStreak)
        assertEquals(1, store.longestStreak)
        assertEquals(1, store.solvedCount())
    }

    // Beyond the Swift suite.

    @Test fun statusMovesFromFreshToPlayingToSolved() = runBlocking<Unit> {
        val day = Day(2026, 12, 2)
        val clock = TestClock()
        val store = SudokuStore(InMemoryStorage(), today = { day }, clock = clock)
        val kind = PuzzleKind.Daily(day)
        assertEquals(SudokuStore.Status.Fresh, store.status(kind, Difficulty.Hard))
        val game = store.daily(day, Difficulty.Hard)
        assertEquals("Opening a daily is not playing it", SudokuStore.Status.Fresh, store.status(kind, Difficulty.Hard))
        assertEquals(setOf(Difficulty.Hard), store.dailiesStarted(day))

        val session = store.session(game, SudokuPreferences(InMemoryKeyValueStore()))
        val cell = (0 until 81).first { game.givens[it] == 0 }
        session.select(cell)
        session.enter(game.solution[cell])
        clock.advance(30.0)
        session.setActive(false)
        val playing = store.status(kind, Difficulty.Hard) as SudokuStore.Status.Playing
        assertEquals(30.0, playing.elapsed, 1e-9)
        assertTrue(playing.progress > 0)
        assertEquals(game.id, store.latestInProgress?.id)

        val result = store.finish(solved(session.snapshot, 61.4), BoardStyle.Clean, Appearance.System)
        assertEquals(61.0, result.record.seconds, 0.0)
        assertEquals(SudokuStore.Status.Solved(61.0), store.status(kind, Difficulty.Hard))
        assertNull(store.games[game.id])
        assertEquals(store.records, store.state.value.records)
    }

    @Test fun practiceResumesTheOpenPuzzleAndSkipsOnlyATouchedOne() = runBlocking<Unit> {
        val store = SudokuStore(InMemoryStorage(), today = { Day(2026, 12, 2) }, clock = TestClock())
        val first = store.practice(Difficulty.Medium)
        assertEquals("practice:medium:1", first.id)
        assertEquals(first.id, store.practice(Difficulty.Medium).id)
        assertEquals("An untouched puzzle is not worth skipping past", first.id, store.practice(Difficulty.Medium, fresh = true).id)
        val cell = first.givens.indexOf(0)
        store.save(first.copy(values = first.values.toMutableList().also { it[cell] = first.solution[cell] }))
        val next = store.practice(Difficulty.Medium, fresh = true)
        assertEquals("practice:medium:2", next.id)
        assertEquals(3, store.practiceNumber(Difficulty.Medium))
    }

    @Test fun prefetchWarmsTheFactory() = runBlocking<Unit> {
        val factory = PuzzleFactory()
        val day = Day(2026, 12, 3)
        val store = SudokuStore(InMemoryStorage(), today = { day }, clock = TestClock(), factory = factory)
        store.prefetch(day)
        val game = store.daily(day, Difficulty.Medium)
        assertEquals(Generator.generate("daily:2026-12-03", Difficulty.Medium).givens, game.givens)
    }
}
