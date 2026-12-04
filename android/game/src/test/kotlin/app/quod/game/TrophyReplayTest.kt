package app.quod.game

import app.quod.engine.Difficulty
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** Port of `ProgressMergeTests.swift` (TrophyReplayTests). */
class TrophyReplayTest {
    private val day = Day(2026, 12, 2)

    /** 1 Dec 2026 12:00 UTC plus [seconds]. */
    private fun date(seconds: Long): Instant = Instant.ofEpochSecond(1_764_590_400L + seconds)

    private fun record(kind: PuzzleKind, difficulty: Difficulty, seconds: Double = 300.0, finished: Long, hints: Int = 0) = SolveRecord(
        id = PuzzleSeed.id(kind, difficulty), kind = kind, difficulty = difficulty, seconds = seconds, mistakes = 0, hints = hints,
        usedNotes = true, solvedOn = kind.day ?: day, finishedAt = date(finished), style = BoardStyle.Clean, appearance = Appearance.Dark,
    )

    @Test fun replayAwardsWhatEachSolveEarnedInOrder() {
        val yesterday = day.adding(-1)
        val records = listOf(
            record(PuzzleKind.Daily(day.adding(-2)), Difficulty.Easy, seconds = 500.0, finished = 0),
            record(PuzzleKind.Daily(yesterday), Difficulty.Easy, seconds = 400.0, finished = 10),
            record(PuzzleKind.Daily(day), Difficulty.Easy, seconds = 170.0, finished = 20),
            record(PuzzleKind.Daily(day), Difficulty.Medium, finished = 30),
            record(PuzzleKind.Daily(day), Difficulty.Hard, finished = 40, hints = 1),
        )
        val owned = Trophies.replay(records.reversed())
        assertEquals(date(0), owned["first"])
        assertEquals(date(20), owned["streak3"])
        assertEquals("Beat the first easy time", date(10), owned["best"])
        assertEquals(date(20), owned["quick"])
        assertEquals(date(40), owned["trio"])
        assertNull("The hard one used a hint", owned["alone"])
        assertNull(owned["archive"])
    }

    @Test fun applySyncedAwardsTrophiesAndStickersForSolvesMadeElsewhere() {
        val storage = InMemoryStorage()
        val store = SudokuStore(storage, today = { day }, clock = TestClock())
        val solves = Difficulty.entries.mapIndexed { i, level -> record(PuzzleKind.Daily(day), level, finished = i.toLong()) } +
            record(PuzzleKind.Practice(4), Difficulty.Hard, finished = 9)
        store.applySynced(games = null, records = solves)
        assertEquals(4, store.records.size)
        assertEquals("Practice numbering never reuses a solved number", 5, store.practiceNumber(Difficulty.Hard))
        for (trophy in listOf("first", "daily", "trio", "hard")) assertEquals(trophy, true, store.trophies[trophy] != null)
        assertEquals(true, store.profile.stickers[StickerCatalog.trophyStickers.getValue("trio")] != null)
        assertEquals("Saved for the next launch", 4, SudokuStore(storage, today = { day }, clock = TestClock()).records.size)
    }
}
