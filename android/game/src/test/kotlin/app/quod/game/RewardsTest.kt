package app.quod.game

import app.quod.engine.Board
import app.quod.engine.Difficulty
import app.quod.engine.Generator
import app.quod.engine.Puzzle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

private val rewardsToday = Day(2026, 12, 2)

private fun record(
    difficulty: Difficulty = Difficulty.Easy,
    kind: PuzzleKind = PuzzleKind.Practice(1),
    seconds: Double = 400.0,
    mistakes: Int = 0,
    hints: Int = 0,
    usedNotes: Boolean = true,
    solvedOn: Day = rewardsToday,
    style: BoardStyle = BoardStyle.Clean,
    appearance: Appearance = Appearance.System,
) = SolveRecord(
    id = PuzzleSeed.id(kind, difficulty), kind = kind, difficulty = difficulty, seconds = seconds,
    mistakes = mistakes, hints = hints, usedNotes = usedNotes, solvedOn = solvedOn, finishedAt = Instant.now(),
    style = style, appearance = appearance,
)

private fun accomplishment(id: String) = Accomplishments.all.first { it.id == id }

private fun ups(list: List<Accomplishments.LevelUp>) = list.map { "${it.accomplishment.id}${it.tier}" }

/** Port of `RewardsTests.swift`: AccomplishmentTests. */
class AccomplishmentTest {
    @Test fun countTiers() {
        val solver = accomplishment("solver") // 10, 50, 250
        assertEquals(0, solver.tier(null))
        assertEquals(0, solver.tier(0))
        assertEquals(0, solver.tier(9))
        assertEquals(1, solver.tier(10))
        assertEquals(1, solver.tier(49))
        assertEquals(2, solver.tier(50))
        assertEquals(3, solver.tier(250))
        assertEquals(3, solver.tier(10_000))
    }

    @Test fun fastestTiers() {
        val quick = accomplishment("quick") // under 300, 180, 90 seconds
        assertEquals(Accomplishment.Measure.Fastest, quick.measure)
        assertEquals("No easy solve yet is not a fast one", 0, quick.tier(null))
        assertEquals(0, quick.tier(301))
        assertEquals(1, quick.tier(300))
        assertEquals(1, quick.tier(181))
        assertEquals(2, quick.tier(180))
        assertEquals(3, quick.tier(90))
        assertEquals(3, quick.tier(12))
        assertEquals("Easy in under 3:00", quick.detail(180))
    }

    @Test fun rewardsByTier() {
        val owl = accomplishment("owl")
        assertEquals(Rewards(listOf("owl"), emptyList()), owl.rewards(1))
        assertEquals(Rewards(emptyList(), listOf("owl")), owl.rewards(2))
        assertEquals(Rewards(listOf("owl-holo"), emptyList()), owl.rewards(3))
        assertEquals(Rewards(emptyList(), emptyList()), owl.rewards(0))
        assertEquals(Rewards(emptyList(), emptyList()), owl.rewards(4))
    }

    @Test fun everyRewardExistsInTheCatalogs() {
        for (a in Accomplishments.all) {
            assertEquals(a.id, 3, a.tiers.size)
            assertEquals(a.id, if (a.measure == Accomplishment.Measure.Count) a.tiers.sorted() else a.tiers.sortedDescending(), a.tiers)
            for (tier in 1..3) {
                val r = a.rewards(tier)
                for (id in r.stickers) assertNotNull("${a.id} tier $tier gives unknown sticker $id", StickerCatalog.sticker(id))
                for (id in r.titles) assertNotNull("${a.id} tier $tier gives unknown title $id", TitleCatalog.name(id))
            }
        }
        for ((trophy, sticker) in StickerCatalog.trophyStickers) {
            assertNotNull("sticker $sticker is tied to unknown trophy $trophy", Trophies.trophy(trophy))
        }
    }

    @Test fun everyAccomplishmentHasAMeasure() {
        val s = SolveSummary(records = emptyList(), longestStreak = 0).copy(bestEasy = 100)
        for (a in Accomplishments.all) assertNotNull(a.id, Accomplishments.value(a, s))
    }

    @Test fun levelUpsBetweenSummaries() {
        val before = SolveSummary(records = emptyList(), longestStreak = 0).copy(total = 9)
        var after = before.copy(total = 10)
        assertEquals(listOf("solver1"), ups(Accomplishments.levelUps(before, after)))

        // A jump over two thresholds reports both tiers, in order.
        after = after.copy(total = 60, longestStreak = 3)
        assertEquals(listOf("solver1", "solver2", "habit1"), ups(Accomplishments.levelUps(before, after)))

        // A faster easy solve levels up the fastest measure.
        val slow = before.copy(bestEasy = 250)
        val fast = slow.copy(bestEasy = 85)
        assertEquals(listOf("quick2", "quick3"), ups(Accomplishments.levelUps(slow, fast)))

        assertTrue(Accomplishments.levelUps(after, after).isEmpty())
    }

    @Test fun rewardsOwedForASummary() {
        val s = SolveSummary(records = emptyList(), longestStreak = 0).copy(total = 50, hard = 1)
        val owed = Accomplishments.rewards(s)
        assertEquals(listOf("solver", "deep"), owed.stickers)
        assertEquals(listOf("solver"), owed.titles)
    }
}

/** Port of `RewardsTests.swift`: SolveSummaryTests. */
class SolveSummaryTest {
    @Test fun countsEachMeasure() {
        val yesterday = rewardsToday.adding(-1)
        val records = listOf(
            record(Difficulty.Easy, kind = PuzzleKind.Daily(yesterday), seconds = 200.0, solvedOn = rewardsToday), // archive
            record(Difficulty.Easy, kind = PuzzleKind.Daily(rewardsToday), seconds = 150.0, hints = 1), // hinted
            record(Difficulty.Medium, kind = PuzzleKind.Daily(rewardsToday), seconds = 500.0, mistakes = 2, usedNotes = false), // ink
            record(Difficulty.Hard, kind = PuzzleKind.Daily(rewardsToday), seconds = 900.0, usedNotes = false, appearance = Appearance.Night), // ink, night
            record(Difficulty.Hard, kind = PuzzleKind.Practice(3), seconds = 800.0, hints = 2, usedNotes = false), // hinted: not ink
            record(Difficulty.Medium, kind = PuzzleKind.Daily(yesterday), seconds = 300.0, solvedOn = yesterday), // two levels only
            record(Difficulty.Easy, kind = PuzzleKind.Practice(9), seconds = 120.0, appearance = Appearance.Night),
        )
        val s = SolveSummary(records, longestStreak = 4)
        assertEquals(7, s.total)
        assertEquals(5, s.unassisted)
        assertEquals(4, s.perfect)
        assertEquals(2, s.hard)
        assertEquals("Fastest unassisted easy; the hinted 150 does not count", 120, s.bestEasy)
        assertEquals(1, s.archive)
        assertEquals("Today has all three levels, yesterday only two", 1, s.fullDays)
        assertEquals(2, s.night)
        assertEquals(2, s.inkOnly)
        assertEquals(4, s.longestStreak)
    }

    @Test fun aRepeatedLevelIsNotAFullDay() {
        val records = listOf(
            record(kind = PuzzleKind.Daily(rewardsToday)), record(kind = PuzzleKind.Daily(rewardsToday)),
            record(Difficulty.Medium, kind = PuzzleKind.Daily(rewardsToday)),
        )
        assertEquals(0, SolveSummary(records, longestStreak = 1).fullDays)
    }
}

/** Port of `RewardsTests.swift`: TrophyRuleTests. */
class TrophyRuleTest {
    private fun earned(r: SolveRecord, solveCount: Int = 1, streak: Int = 0, dailies: Int = 0, isNewBest: Boolean = false, owned: Set<String> = emptySet()) =
        Trophies.earned(Trophies.Context(r, solveCount, streak, dailies, isNewBest), owned).map { it.id }.toSet()

    @Test fun idsAreUnique() {
        assertEquals(Trophies.all.size, Trophies.all.map { it.id }.toSet().size)
    }

    @Test fun cleanNeedsNoMistakesAndNoHints() {
        assertTrue("clean" in earned(record()))
        assertFalse("clean" in earned(record(hints = 1)))
        assertFalse("clean" in earned(record(mistakes = 1)))
    }

    @Test fun archiveIsAnEarlierDaily() {
        assertTrue("archive" in earned(record(kind = PuzzleKind.Daily(rewardsToday.adding(-3)))))
        assertFalse("archive" in earned(record(kind = PuzzleKind.Daily(rewardsToday))))
        assertFalse("archive" in earned(record(kind = PuzzleKind.Practice(4))))
    }

    @Test fun trioNeedsAllThreeDailies() {
        assertTrue("trio" in earned(record(kind = PuzzleKind.Daily(rewardsToday)), dailies = 3))
        assertFalse("trio" in earned(record(kind = PuzzleKind.Daily(rewardsToday)), dailies = 2))
    }

    @Test fun inkIsMediumOrHardWithoutNotesOrHints() {
        assertTrue("ink" in earned(record(Difficulty.Medium, usedNotes = false)))
        assertTrue("ink" in earned(record(Difficulty.Hard, usedNotes = false)))
        assertFalse("ink" in earned(record(Difficulty.Easy, usedNotes = false)))
        assertFalse("ink" in earned(record(Difficulty.Hard, usedNotes = true)))
        assertFalse("ink" in earned(record(Difficulty.Hard, hints = 1, usedNotes = false)))
    }

    @Test fun ownedTrophiesAreNotEarnedAgainAndOrderIsKept() {
        val r = record(Difficulty.Easy, seconds = 100.0, style = BoardStyle.Book, appearance = Appearance.Night)
        val first = Trophies.earned(Trophies.Context(r, 1, 0, 0, false), emptySet())
        assertEquals(listOf("first", "easy", "clean", "quick", "book", "night"), first.map { it.id })
        assertEquals(setOf("clean", "quick", "night"), earned(r, owned = setOf("first", "easy", "book")))
    }

    @Test fun speedTrophiesNeedAnUnassistedSolve() {
        assertTrue("quick" in earned(record(Difficulty.Easy, seconds = 100.0)))
        assertFalse("quick" in earned(record(Difficulty.Easy, seconds = 100.0, hints = 1)))
        assertFalse("swift" in earned(record(Difficulty.Medium, seconds = 100.0, hints = 1)))
        assertFalse("Hints fill the grid in seconds", "lightning" in earned(record(Difficulty.Hard, seconds = 100.0, hints = 40)))
    }

    @Test fun thresholds() {
        assertTrue("quick" in earned(record(Difficulty.Easy, seconds = 179.0)))
        assertFalse("quick" in earned(record(Difficulty.Easy, seconds = 180.0)))
        assertTrue("lightning" in earned(record(Difficulty.Hard, seconds = 599.0)))
        assertTrue(earned(record(), streak = 7).containsAll(listOf("streak3", "streak7")))
        assertFalse("streak30" in earned(record(), streak = 7))
        assertTrue(earned(record(), solveCount = 50).containsAll(listOf("ten", "fifty")))
        assertTrue("best" in earned(record(), isNewBest = true))
    }
}

/** Port of `RewardsTests.swift`: StoreRewardTests. */
class StoreRewardTest {
    /** A finished game without composing a puzzle: `finish` only reads its bookkeeping. */
    private fun finished(difficulty: Difficulty, kind: PuzzleKind, seconds: Double, hints: Int = 0, usedNotes: Boolean = true): SavedGame {
        val solution = List(81) { 1 }
        val game = SavedGame(kind, Puzzle(givens = List(81) { 0 }, solution = solution, difficulty = difficulty, hardest = null, seed = "fake"))
        return game.copy(values = solution, elapsed = seconds, hintsUsed = hints, usedNotes = usedNotes, completed = true)
    }

    private fun stores(): Triple<QuodStorage, QuodStorage, TestClock> = Triple(InMemoryStorage(), InMemoryStorage(), TestClock())

    @Test fun finishUnlocksTrophyStickersAndAccomplishmentRewards() {
        val (storeRoot, profileRoot, clock) = stores()
        val profile = ProfileStore(profileRoot, clock)
        val store = SudokuStore(storeRoot, profile, clock, today = { rewardsToday })

        val result = store.finish(finished(Difficulty.Easy, PuzzleKind.Practice(1), 200.0), BoardStyle.Book, Appearance.System)
        // Trophies "first" → star and "book" → book; Quickdraw tier 1 (easy under 5:00) → quick.
        assertTrue(result.earned.map { it.id }.containsAll(listOf("first", "book")))
        assertEquals(setOf("star", "book", "quick"), result.stickers.map { it.id }.toSet())
        assertEquals(listOf("quick1"), ups(result.levelUps))
        assertTrue(result.titles.isEmpty())
        for (id in listOf("star", "book", "quick")) assertTrue(profile.hasSticker(id))
        assertEquals(setOf("star", "book", "quick"), profile.unseen)

        // Nothing is granted twice.
        val again = store.finish(finished(Difficulty.Easy, PuzzleKind.Practice(2), 250.0), BoardStyle.Book, Appearance.System)
        assertTrue(again.stickers.isEmpty())
        assertFalse(again.earned.any { it.id == "first" || it.id == "book" })
    }

    @Test fun continueOffersTheLatestGameThatIsNotTodays() {
        val (storage, profileStorage, clock) = stores()
        val store = SudokuStore(storage, ProfileStore(profileStorage), clock, today = { rewardsToday })
        fun playing(kind: PuzzleKind): SavedGame {
            clock.advance(60.0)
            val game = finished(Difficulty.Medium, kind, seconds = 30.0)
            return game.copy(completed = false, values = game.values.toMutableList().also { it[80] = 0 })
        }
        store.save(playing(PuzzleKind.Daily(rewardsToday.adding(-2))))
        store.save(playing(PuzzleKind.Daily(rewardsToday)))
        assertEquals(PuzzleKind.Daily(rewardsToday), store.latestInProgress?.kind)
        assertEquals(
            "Today's puzzle has its own card; it must not hide the older one",
            PuzzleKind.Daily(rewardsToday.adding(-2)), store.latestInProgress(besides = rewardsToday)?.kind,
        )
    }

    @Test fun aNewPracticePuzzleIsAlwaysAnotherOne() = runBlocking<Unit> {
        val (storage, profileStorage, clock) = stores()
        val store = SudokuStore(storage, ProfileStore(profileStorage), clock, today = { rewardsToday })
        val first = store.practice(Difficulty.Easy)
        // Asked for from the untouched puzzle itself, "New puzzle" must not hand the same one back.
        val second = store.nextPractice(after = first)
        assertTrue(second.id != first.id)
        assertNull("An untouched puzzle is not left behind as in progress", store.games[first.id])

        // A started one waits, even with only a note in it.
        val open = second.givens.indexOf(0)
        val started = second.copy(notes = second.notes.toMutableList().also { it[open] = Board.bit(1) })
        store.save(started)
        val third = store.nextPractice(after = started)
        assertTrue(third.id != started.id)
        assertNotNull(store.games[started.id])
    }

    @Test fun aSecondTierGivesATitle() {
        val (storeRoot, profileRoot, clock) = stores()
        val profile = ProfileStore(profileRoot, clock)
        val store = SudokuStore(storeRoot, profile, clock, today = { rewardsToday })
        var last: SudokuStore.Result? = null
        for (n in 1..10) {
            last = store.finish(finished(Difficulty.Hard, PuzzleKind.Practice(n), 1200.0, usedNotes = true), BoardStyle.Clean, Appearance.System)
        }
        val result = requireNotNull(last)
        assertTrue(result.levelUps.any { it.accomplishment.id == "deep" && it.tier == 2 })
        assertTrue("deep" in result.titles)
        assertNotNull(profile.titles["deep"])
        assertTrue("Tier 1 came with the first hard solve", profile.hasSticker("deep"))
        assertEquals(10, store.records.size)
    }

    @Test fun theSolveIsRecordedAsTheClockShowedIt() {
        val (storeRoot, profileRoot, clock) = stores()
        val store = SudokuStore(storeRoot, ProfileStore(profileRoot, clock), clock, today = { rewardsToday })
        val result = store.finish(finished(Difficulty.Easy, PuzzleKind.Practice(1), 219.7), BoardStyle.Clean, Appearance.System)
        assertEquals("The card must agree with the clock on the board", Clock.format(219.7), Clock.format(result.record.seconds))
        assertEquals(219.0, result.record.seconds, 0.0)
    }

    @Test fun finishingTheSameGameTwiceKeepsOneRecord() {
        val (storeRoot, profileRoot, clock) = stores()
        val store = SudokuStore(storeRoot, ProfileStore(profileRoot, clock), clock, today = { rewardsToday })
        val game = finished(Difficulty.Medium, PuzzleKind.Daily(rewardsToday), 300.0)
        store.finish(game, BoardStyle.Clean, Appearance.System)
        store.finish(game, BoardStyle.Clean, Appearance.System)
        assertEquals(1, store.records.size)
        assertNull(store.games[game.id])
    }

    /**
     * A daily solved, then reopened and solved faster, must not count again: no new best, no speed
     * trophy, and the first time stays the record.
     */
    @Test fun aReplayOfASolvedDailyEarnsNothing() {
        val (storeRoot, profileRoot, clock) = stores()
        val store = SudokuStore(storeRoot, ProfileStore(profileRoot, clock), clock, today = { rewardsToday })
        val first = store.finish(finished(Difficulty.Easy, PuzzleKind.Daily(rewardsToday), 250.0), BoardStyle.Clean, Appearance.System)
        assertFalse(first.isReplay)

        val replay = store.finish(finished(Difficulty.Easy, PuzzleKind.Daily(rewardsToday), 90.0), BoardStyle.Clean, Appearance.System)
        assertTrue(replay.isReplay)
        assertEquals(250.0, replay.record.seconds, 0.0)
        assertFalse(replay.isNewBest)
        assertTrue(replay.earned.isEmpty() && replay.stickers.isEmpty() && replay.levelUps.isEmpty())
        assertFalse("Easy under 3:00 must not come from a replay", "quick" in store.trophies.keys)
        assertEquals(1, store.records.size)
        assertEquals(250.0, store.best(Difficulty.Easy))
    }

    /** Losing meta.json must not hand out practice numbers that already have solves. */
    @Test fun lostMetaDoesNotReusePracticeNumbers() {
        val (storeRoot, profileRoot, clock) = stores()
        val first = SudokuStore(storeRoot, ProfileStore(profileRoot, clock), clock, today = { rewardsToday })
        for (n in 1..3) first.finish(finished(Difficulty.Easy, PuzzleKind.Practice(n), 200.0), BoardStyle.Clean, Appearance.System)
        storeRoot.delete("sudoku/meta.json")
        val after = SudokuStore(storeRoot, ProfileStore(profileRoot, clock), clock, today = { rewardsToday })
        assertEquals(4, after.practiceNumber(Difficulty.Easy))
        assertEquals(1, after.practiceNumber(Difficulty.Hard))
    }

    @Test fun reconcileBackfillsRewardsForEarlierSolves() {
        val (storeRoot, profileRoot, clock) = stores()
        val before = SudokuStore(storeRoot, ProfileStore(profileRoot, clock), clock, today = { rewardsToday })
        for (n in 1..10) {
            before.finish(finished(Difficulty.Medium, PuzzleKind.Practice(n), 600.0, usedNotes = false), BoardStyle.Pixel, Appearance.Night)
        }
        // A profile that never saw those solves, as when stickers were added after them.
        val fresh = ProfileStore(InMemoryStorage(), clock)
        assertEquals(StickerCatalog.starters.size, fresh.stickers.size)
        val after = SudokuStore(storeRoot, fresh, clock, today = { rewardsToday })
        assertEquals(10, after.records.size)

        val owed = Accomplishments.rewards(after.summary)
        val trophyStickers = after.trophies.keys.mapNotNull { StickerCatalog.trophyStickers[it] }
        assertTrue(fresh.stickers.keys.containsAll(owed.stickers + trophyStickers))
        assertTrue(fresh.titles.keys.containsAll(owed.titles))
        // Spot checks: ten solves, ten night solves, ten ink solves, the pixel trophy, the first trophy.
        for (id in listOf("solver", "owl", "ink", "controller", "star", "purist", "clean")) assertTrue(id, fresh.hasSticker(id))
        for (id in listOf("owl", "ink")) assertNotNull(id, fresh.titles[id])

        // Running it again grants nothing new.
        val unseen = fresh.unseen
        after.reconcileRewards()
        assertEquals(unseen, fresh.unseen)
    }
}

/** Port of `RewardsTests.swift`: SavedGameCodingTests. */
class SavedGameCodingTest {
    @Test fun roundTripsThroughJSON() {
        val puzzle = Generator.generate("coding", Difficulty.Easy)
        val start = SavedGame(PuzzleKind.Daily(rewardsToday), puzzle)
        val open = (0 until 81).first { puzzle.givens[it] == 0 }
        val other = (0 until 81).last { puzzle.givens[it] == 0 }
        val game = start.copy(
            values = start.values.toMutableList().also { it[open] = 7 },
            notes = start.notes.toMutableList().also { it[other] = Board.bit(2) or Board.bit(9) },
            elapsed = 123.5, mistakes = 2, hintsUsed = 1, usedNotes = true, autoNotes = true,
            history = listOf(Move(listOf(CellSnapshot(index = open, value = 0, notes = Board.bit(7))))),
            selected = null,
        )

        val data = SwiftJson.encode(SwiftJson.storage, SavedGame.serializer(), game)
        val decoded = SwiftJson.storage.decodeFromString(SavedGame.serializer(), data)
        assertEquals(data, SwiftJson.encode(SwiftJson.storage, SavedGame.serializer(), decoded))
        assertEquals("daily:2026-12-02:easy", decoded.id)
        assertEquals(PuzzleKind.Daily(rewardsToday), decoded.kind)
        assertTrue(decoded.values == game.values && decoded.notes == game.notes)
        assertTrue(decoded.givens == puzzle.givens && decoded.solution == puzzle.solution)
        assertEquals(game.history.first().cells, decoded.history.first().cells)
        assertNull(decoded.selected)
        assertEquals(game.updatedAt, decoded.updatedAt)

        val practice = SavedGame(PuzzleKind.Practice(14), puzzle)
        val back = SwiftJson.storage.decodeFromString(SavedGame.serializer(), SwiftJson.encode(SwiftJson.storage, SavedGame.serializer(), practice))
        assertEquals(PuzzleKind.Practice(14), back.kind)
        assertEquals("practice:easy:14", back.id)
    }

    @Test fun seedsKeepTheWebBuildsMediumDaily() {
        assertEquals("daily:2026-12-02", PuzzleSeed.seed(PuzzleKind.Daily(rewardsToday), Difficulty.Medium))
        assertEquals("daily:2026-12-02:hard", PuzzleSeed.seed(PuzzleKind.Daily(rewardsToday), Difficulty.Hard))
        assertEquals("practice:easy:3", PuzzleSeed.seed(PuzzleKind.Practice(3), Difficulty.Easy))
        assertEquals("daily:2026-12-02:medium", PuzzleSeed.id(PuzzleKind.Daily(rewardsToday), Difficulty.Medium))
    }
}
