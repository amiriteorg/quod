package app.quod.game

import app.quod.engine.Difficulty
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

private val historyToday = Day(2026, 12, 3)
private val start = Instant.ofEpochSecond(1_800_000_000)

/** A finished puzzle; a larger [order] finished later. */
private fun solve(difficulty: Difficulty, kind: PuzzleKind, seconds: Double, hints: Int = 0, mistakes: Int = 0, order: Int) = SolveRecord(
    id = PuzzleSeed.id(kind, difficulty), kind = kind, difficulty = difficulty, seconds = seconds,
    mistakes = mistakes, hints = hints, usedNotes = false, solvedOn = kind.day ?: historyToday,
    finishedAt = start.plusSeconds(order * 3600L), style = BoardStyle.Clean, appearance = Appearance.System,
)

private val records = listOf(
    solve(Difficulty.Easy, PuzzleKind.Daily(historyToday.adding(-2)), seconds = 300.0, order = 1),
    solve(Difficulty.Easy, PuzzleKind.Practice(1), seconds = 200.0, hints = 2, order = 2),
    solve(Difficulty.Medium, PuzzleKind.Daily(historyToday.adding(-1)), seconds = 900.0, order = 3),
    solve(Difficulty.Easy, PuzzleKind.Practice(2), seconds = 240.0, mistakes = 1, order = 4),
    solve(Difficulty.Easy, PuzzleKind.Daily(historyToday), seconds = 180.0, order = 5),
)

/** Port of `HistoryTests.swift`. */
class HistoryTest {
    @Test fun aLevelsSolvesNewestFirst() {
        assertEquals(listOf(180.0, 240.0, 200.0, 300.0), SolveHistory.solves(records, Difficulty.Easy).map { it.seconds })
        assertEquals(listOf(900.0), SolveHistory.solves(records, Difficulty.Medium).map { it.seconds })
        assertTrue(SolveHistory.solves(records, Difficulty.Hard).isEmpty())
    }

    @Test fun filtersByDailyOrPractice() {
        assertEquals(listOf(180.0, 300.0), SolveHistory.solves(records, Difficulty.Easy, HistorySource.Daily).map { it.seconds })
        assertEquals(listOf(240.0, 200.0), SolveHistory.solves(records, Difficulty.Easy, HistorySource.Practice).map { it.seconds })
    }

    @Test fun averagesLeaveOutHintedSolvesLikeBests() {
        // 300, 240 and 180 count; the 200 with hints does not.
        assertEquals(240.0, SolveHistory.average(records, Difficulty.Easy))
        assertEquals("The faster hinted 200 is not a best either", 180.0, SolveHistory.best(records, Difficulty.Easy))
        assertEquals(240.0, SolveHistory.average(records, Difficulty.Easy, HistorySource.Practice))
        assertEquals(240.0, SolveHistory.average(records, Difficulty.Easy, HistorySource.Daily))
        assertNull(SolveHistory.average(records, Difficulty.Hard))
    }

    @Test fun onlyHintedSolvesHaveNoAverage() {
        val hinted = listOf(solve(Difficulty.Hard, PuzzleKind.Practice(1), seconds = 1000.0, hints = 1, order = 1))
        assertNull(SolveHistory.average(hinted, Difficulty.Hard))
        assertNull(SolveHistory.best(hinted, Difficulty.Hard))
        assertEquals("It still shows in the history", 1, SolveHistory.solves(hinted, Difficulty.Hard).size)
    }

    @Test fun trendRunsOldestToNewestAndMarksHints() {
        val points = SolveHistory.trend(records, Difficulty.Easy)
        assertEquals(listOf(300.0, 200.0, 240.0, 180.0), points.map { it.seconds })
        assertEquals(listOf(1, 2, 3, 4), points.map { it.ordinal })
        assertEquals(listOf(false, true, false, false), points.map { it.assisted })
    }

    @Test fun trendKeepsTheMostRecent() {
        val many = (1..40).map { solve(Difficulty.Medium, PuzzleKind.Practice(it), seconds = 600.0 + it, order = it) }
        val points = SolveHistory.trend(many, Difficulty.Medium, limit = 30)
        assertEquals(30, points.size)
        assertEquals("Solves 11 to 40", 611.0, points.first().seconds, 0.0)
        assertEquals(640.0, points.last().seconds, 0.0)
        assertTrue(SolveHistory.trend(many, Difficulty.Medium, limit = 0).isEmpty())
    }

    @Test fun theStoreAndMeUseTheSameUnassistedAverage() {
        val storage = InMemoryStorage()
        listStore(storage, "sudoku", "records", SolveRecord.serializer()).save(records)
        val store = SudokuStore(storage, ProfileStore(InMemoryStorage()), TestClock(), today = { historyToday })

        assertEquals(240.0, store.average(Difficulty.Easy))
        assertEquals(180.0, store.best(Difficulty.Easy))
        assertEquals("Solved counts every solve, hinted or not", 4, store.solvedCount(Difficulty.Easy))
        assertEquals(listOf(240.0, 200.0), store.history(Difficulty.Easy, HistorySource.Practice).map { it.seconds })
    }
}

/** Port of `ReviewMilestoneTests.swift`: when Quod may ask for a rating. */
class ReviewMilestoneTest {
    private val first = Day(2026, 12, 1)

    private fun daily(day: Day, level: Difficulty, hints: Int = 0) = SolveRecord(
        id = PuzzleSeed.id(PuzzleKind.Daily(day), level), kind = PuzzleKind.Daily(day), difficulty = level, seconds = 300.0,
        mistakes = 2, hints = hints, usedNotes = true, solvedOn = day, finishedAt = Instant.now(),
        style = BoardStyle.Clean, appearance = Appearance.System,
    )

    private fun fullSet(day: Day, hintOn: Difficulty? = null) = Difficulty.entries.map { daily(day, it, hints = if (it == hintOn) 1 else 0) }

    @Test fun countsDaysWithAllThreeSolvedWithoutHints() {
        var records = fullSet(first) + fullSet(first.adding(1))
        assertEquals(2, ReviewMilestone.cleanFullSets(records))

        records = records + fullSet(first.adding(2), hintOn = Difficulty.Hard)
        assertEquals("One hint spoils the set", 2, ReviewMilestone.cleanFullSets(records))

        records = records + listOf(daily(first.adding(3), Difficulty.Easy), daily(first.adding(3), Difficulty.Medium))
        assertEquals("Two of three is not a set", 2, ReviewMilestone.cleanFullSets(records))

        records = records + SolveRecord(
            id = "practice:hard:1", kind = PuzzleKind.Practice(1), difficulty = Difficulty.Hard, seconds = 900.0, mistakes = 0,
            hints = 0, usedNotes = true, solvedOn = first.adding(3), finishedAt = Instant.now(),
            style = BoardStyle.Clean, appearance = Appearance.System,
        )
        assertEquals("Practice does not complete a daily set", 2, ReviewMilestone.cleanFullSets(records))

        records = records + daily(first.adding(3), Difficulty.Hard)
        assertEquals(3, ReviewMilestone.cleanFullSets(records))
    }

    @Test fun asksOnTheThirdCleanSet() {
        assertTrue(ReviewMilestone.shouldAsk(setsBefore = 2, setsAfter = 3, askedVersion = null, currentVersion = "1.1.0"))
    }

    @Test fun neverBeforeTheThird() {
        assertTrue(!ReviewMilestone.shouldAsk(setsBefore = 0, setsAfter = 1, askedVersion = null, currentVersion = "1.1.0"))
        assertTrue(!ReviewMilestone.shouldAsk(setsBefore = 1, setsAfter = 2, askedVersion = null, currentVersion = "1.1.0"))
    }

    @Test fun onlyRightAfterASetIsCompleted() {
        assertTrue("A solve that finished no set (or a hinted one) asks nothing",
            !ReviewMilestone.shouldAsk(setsBefore = 3, setsAfter = 3, askedVersion = null, currentVersion = "1.1.0"))
        assertTrue("Resetting progress asks nothing",
            !ReviewMilestone.shouldAsk(setsBefore = 5, setsAfter = 0, askedVersion = null, currentVersion = "1.1.0"))
    }

    @Test fun atMostOncePerVersion() {
        assertTrue(!ReviewMilestone.shouldAsk(setsBefore = 2, setsAfter = 3, askedVersion = "1.1.0", currentVersion = "1.1.0"))
        assertTrue(!ReviewMilestone.shouldAsk(setsBefore = 6, setsAfter = 7, askedVersion = "1.1.0", currentVersion = "1.1.0"))
        assertTrue("A new version may ask once, at the next clean set",
            ReviewMilestone.shouldAsk(setsBefore = 6, setsAfter = 7, askedVersion = "1.1.0", currentVersion = "1.2.0"))
    }
}
