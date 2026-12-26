package app.quod.games.ui.review

import androidx.compose.ui.geometry.Offset
import app.quod.engine.Board
import app.quod.engine.Difficulty
import app.quod.engine.Technique
import app.quod.game.Appearance
import app.quod.game.BoardStyle
import app.quod.game.Day
import app.quod.game.PuzzleKind
import app.quod.game.SolveLog
import app.quod.game.SolveRecord
import app.quod.game.SolveStory
import app.quod.games.data.SudokuRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ReviewTest {
    private val solution = Board.parse("534678912672195348198342567859761423426853791713924856961537284287419635345286179")!!

    /** A grid with only its first [empty] cells to fill. */
    private fun givens(empty: Int) = solution.mapIndexed { cell, digit -> if (cell < empty) 0 else digit }

    private fun story(empty: Int, vararg events: SolveLog.Event) =
        SolveStory.of(SolveLog("practice:easy:1", givens(empty), solution, events.asIterable()))!!

    private fun put(seconds: Int, cell: Int, digit: Int = solution[cell]) = SolveLog.Event(seconds, cell, digit)

    private fun state(story: SolveStory) = ReviewState(
        SolveRecord(
            "practice:easy:1", PuzzleKind.Practice(1), Difficulty.Easy, seconds = 40.0, mistakes = 0, hints = 0, usedNotes = false,
            solvedOn = Day(2026, 12, 1), finishedAt = Instant.EPOCH, style = BoardStyle.Clean, appearance = Appearance.Light,
        ),
    ).also { it.show(SudokuRepository.Review(story.givens, story.solution, story, story.longestPause, hardest = null)) }

    @Test fun aReplayStartsOverFromTheFinishedGridAndStopsAtTheEnd() {
        val state = state(story(3, put(1, 0), put(2, 1), put(3, 2)))
        assertEquals("opens on the finished grid", 3, state.position)
        state.togglePlay()
        assertEquals(0, state.position)
        assertFalse(state.step())
        assertFalse(state.step())
        assertTrue("the last digit ends it", state.step())
        assertEquals(3, state.position)
        assertFalse(state.isPlaying)
    }

    @Test fun aBeatAlreadyOnItsWayDoesNotMoveAStoppedReplay() {
        val state = state(story(3, put(1, 0), put(2, 1), put(3, 2)))
        state.togglePlay()
        state.step()
        state.seek(2)
        state.step()
        assertEquals("where the player went", 2, state.position)

        state.togglePlay()
        assertEquals("carries on from there", 2, state.position)
        state.togglePlay()
        state.step()
        assertEquals("paused is paused", 2, state.position)
    }

    @Test fun seekingStaysInsideTheSolve() {
        val state = state(story(2, put(1, 0), put(2, 1)))
        state.seek(-4)
        assertEquals(0, state.position)
        state.seek(99)
        assertEquals(2, state.position)
    }

    @Test fun thePaceClimbsWithEachDigitAndDipsWhenOneIsTakenBack() {
        val wrong = solution[1] % 9 + 1
        val line = pace(story(4, put(10, 0), put(20, 1, wrong), put(30, 1, 0), put(40, 1), put(50, 2), put(60, 3)), total = 100.0)
        assertEquals(
            listOf(Offset(0f, 0f), Offset(0.1f, 0.25f), Offset(0.2f, 0.5f), Offset(0.3f, 0.25f), Offset(0.4f, 0.5f), Offset(0.5f, 0.75f), Offset(0.6f, 1f)),
            line,
        )
    }

    @Test fun thePaceNeverRunsPastTheEndOfTheClock() {
        // Whole seconds in the log can round past the record's own time.
        assertEquals(Offset(1f, 1f), pace(story(1, put(41, 0)), total = 40.6).last())
    }

    @Test fun theLongestPauseSaysWhatWasThereToFind() {
        fun pause(technique: Technique?, byHint: Boolean = false) =
            SolveStory.Pause(seconds = 75, after = 1, event = SolveLog.Event(80, cell = 10, digit = 7, byHint = byHint), technique = technique)
        assertEquals("1:15 before the 7 in row 2, column 2. It was a single all along.", pauseText(pause(Technique.NakedSingle)))
        assertEquals("1:15 before the 7 in row 2, column 2. There was an X-Wing to find.", pauseText(pause(Technique.XWing)))
        assertEquals("1:15 before the 7 in row 2, column 2, with a hint.", pauseText(pause(null, byHint = true)))
    }
}
