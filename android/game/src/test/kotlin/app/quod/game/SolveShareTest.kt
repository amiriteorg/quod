package app.quod.game

import app.quod.engine.Difficulty
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.Instant

/** Port of `SolveLogTests.swift`: SolveShareTests. */
class SolveShareTest {
    private val day = Day(2026, 12, 2)

    private fun record(kind: PuzzleKind, mistakes: Int = 0, hints: Int = 0) = SolveRecord(
        id = "x", kind = kind, difficulty = Difficulty.Medium, seconds = 504.0, mistakes = mistakes, hints = hints, usedNotes = false,
        solvedOn = day, finishedAt = Instant.EPOCH, style = BoardStyle.Clean, appearance = Appearance.Light,
    )

    private fun text(record: SolveRecord, streak: Int?) = SolveShare.text(record, streak, shortTitle = Day::key)

    @Test fun theTextSaysOnlyWhatIsTrue() {
        val daily = record(PuzzleKind.Daily(day))
        assertEquals("Quod · Sudoku\nDaily · 2026-12-02 · Medium\n⏱ 8:24 · no mistakes, no hints\n🔥 5-day streak", text(daily, streak = 5))
        assertEquals("One day is not a streak yet", 3, text(daily, streak = 1).lines().size)
        assertEquals("Quod · Sudoku\nPractice #7 · Medium\n⏱ 8:24", text(record(PuzzleKind.Practice(7), mistakes = 1, hints = 2), streak = 5))
        val archive = record(PuzzleKind.Daily(Day(2026, 11, 1)))
        assertFalse("An archive solve is no part of the streak", text(archive, streak = 5).contains("streak"))
    }
}
