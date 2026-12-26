package app.quod.game

import app.quod.engine.Difficulty
import app.quod.engine.Generator
import app.quod.engine.Grader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Port of `SolveLogTests.swift`: SolveLogTests. (That sync leaves the log out is `:online`'s test.) */
class SolveLogTest {
    private val clock = TestClock()

    private fun newGame(difficulty: Difficulty = Difficulty.Easy) = SavedGame(PuzzleKind.Practice(1), Generator.generate("log", difficulty))

    private fun session(game: SavedGame, persist: (SavedGame) -> Unit = {}) = GameSession(game, persist = persist, clock = clock)

    @Test fun eventsSurvivePacking() {
        for (event in listOf(
            SolveLog.Event(seconds = 0, cell = 0, digit = 0),
            SolveLog.Event(seconds = 7261, cell = 80, digit = 9, byHint = true),
            SolveLog.Event(seconds = 59, cell = 41, digit = 0),
            SolveLog.Event(seconds = 1, cell = 80, digit = 9),
        )) assertEquals(event, SolveLog.Event.unpack(event.packed))
        // The iPhone app's numbers: seconds, then cell, hint and digit.
        assertEquals(7261 * 2000 + 80 * 20 + 10 + 9, SolveLog.Event(7261, 80, 9, byHint = true).packed)
        assertNull(SolveLog.Event.unpack(-5))
        assertNull("No such cell", SolveLog.Event.unpack(81 * 20))
    }

    @Test fun aSolveIsToldBackMoveByMove() {
        val storage = InMemoryStorage()
        val store = SudokuStore(storage, clock = clock)
        val session = session(newGame(), store::save)
        val open = (0 until 81).filter { session.game.givens[it] == 0 }
        val solution = session.game.solution

        // A wrong digit, undone; then a hint; then the rest.
        val wrong = (1..9).first { it != solution[open[0]] && it !in session.finishedDigits }
        session.select(open[0])
        session.enter(wrong)
        session.undo()
        session.requestHint()
        while (session.hint != null) session.advanceHint()
        clock.advance(75.0)
        for (cell in open) if (session.game.values[cell] == 0) {
            session.select(cell)
            session.enter(solution[cell])
        }
        assertTrue(session.isSolved)
        store.finish(session.snapshot, BoardStyle.Clean, Appearance.Light)

        assertTrue("One small file per solve, named as on iOS", storage.exists("sudoku/solves/practice-easy-1.json"))
        val story = requireNotNull(SolveStory.of(requireNotNull(store.solveLog(session.game.id))))
        assertEquals(SolveLog.Event(seconds = 0, cell = open[0], digit = wrong), story.events[0])
        assertEquals("The undo cleared it", 0, story.events[1].digit)
        assertTrue(story.events[2].byHint)
        assertFalse(story.events[3].byHint)
        assertEquals("On the game's clock", 75, story.events[3].seconds)
        assertEquals(session.game.givens, story.board(after = 0))
        assertEquals(wrong, story.board(after = 1)[open[0]])
        assertEquals(solution, story.board(after = story.events.size))
        assertEquals("Every open cell has its place in the order", open.size, story.order.count { it != null })
        assertEquals(1.0, story.order[story.events.last().cell]!!, 0.0)

        store.resetProgress()
        assertNull("Starting over takes the logs too", store.solveLog(session.game.id))
        assertTrue(storage.list("sudoku/solves").isEmpty())
    }

    @Test fun aGameBegunBeforeLogsStillEndsSolved() {
        val fresh = newGame()
        val open = (0 until 81).filter { fresh.givens[it] == 0 }
        val game = fresh.copy(values = List(81) { if (it in open.dropLast(5)) fresh.solution[it] else 0 })
        val session = session(game)
        for (cell in open.takeLast(5)) {
            session.select(cell)
            session.enter(game.solution[cell])
        }
        val story = requireNotNull(SolveLog.of(session.snapshot)?.let(SolveStory::of))
        assertEquals(5, story.events.size)
        assertEquals("What came before the log is there from the start", game.solution[open[0]], story.board(after = 0)[open[0]])
        assertEquals(game.solution, story.board(after = 5))
    }

    @Test fun restartingStartsTheLogOver() {
        val session = session(newGame())
        val cell = session.game.givens.indexOf(0)
        session.select(cell)
        session.enter(session.game.solution[cell])
        assertEquals(1, session.game.log?.size)
        session.restart()
        assertNull(session.game.log)
        session.select(cell)
        session.enter(session.game.solution[cell])
        assertEquals("The cleared grid is not itself an event", 1, session.game.log?.size)
    }

    @Test fun theLongestPauseIsFoundAndNamed() {
        val game = newGame(Difficulty.Medium)
        val board = game.givens.toMutableList()
        val events = ArrayList<SolveLog.Event>()
        var seconds = 0
        var slow: Int? = null
        // Place each digit the way the grader would, and dawdle at the first that needs more than singles.
        while (true) {
            val steps = Grader.hintSteps(board)
            val place = steps.lastOrNull()?.placement ?: break
            val hard = steps.size > 1 && slow == null
            seconds += if (hard) 90 else 4
            if (hard) slow = events.size
            events += SolveLog.Event(seconds, place.cell, place.digit)
            board[place.cell] = place.digit
        }
        assertEquals(game.solution, board)
        val story = requireNotNull(SolveStory.of(SolveLog(game.id, game.givens, game.solution, events)))
        val pause = requireNotNull(story.longestPause)
        assertEquals(90, pause.seconds)
        assertEquals(slow, pause.after)
        assertEquals(Difficulty.Medium, pause.technique?.difficulty)
    }

    @Test fun aSaveWithoutALogIsWrittenAsBefore() {
        val game = newGame()
        val text = SwiftJson.encode(SwiftJson.storage, SavedGame.serializer(), game)
        assertFalse("Nothing new in a save without one", text.contains("\"log\""))
        val logged = game.copy(log = listOf(SolveLog.Event(3, 4, 5).packed))
        val back = SwiftJson.storage.decodeFromString(SavedGame.serializer(), SwiftJson.encode(SwiftJson.storage, SavedGame.serializer(), logged))
        assertEquals(listOf(6085), back.log)
        assertNotNull(SolveLog.of(back))
    }

    @Test fun aDamagedLogTellsNoStory() {
        val game = newGame()
        val cell = game.givens.indexOf(0)
        assertNull(SolveStory.of(SolveLog(game.id, emptyList(), emptyList(), listOf(SolveLog.Event(1, cell, 1)))))
        assertNull("It never reached the solution", SolveStory.of(SolveLog(game.id, game.givens, game.solution, listOf(SolveLog.Event(1, cell, 0)))))
    }
}
