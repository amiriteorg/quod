package app.quod.online

import app.quod.engine.Difficulty
import app.quod.engine.Puzzle
import app.quod.game.Appearance
import app.quod.game.BoardStyle
import app.quod.game.CellSnapshot
import app.quod.game.Day
import app.quod.game.Move
import app.quod.game.PuzzleKind
import app.quod.game.PuzzleSeed
import app.quod.game.SavedGame
import app.quod.game.SolveRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

internal val mergeDay = Day(2026, 12, 2)
internal val solutionDigits = List(81) { (it % 9 + it / 9 * 3 + it / 27) % 9 + 1 }

/** 1 Dec 2026 12:00 UTC plus [seconds]. */
internal fun syncTestDate(seconds: Double): Instant = Instant.ofEpochSecond(1_764_590_400L).plusNanos(Math.round(seconds * 1e9))

/** The server stamp (milliseconds) of `syncTestDate(seconds)`. */
internal fun syncTestStamp(seconds: Double): Long = syncTestDate(seconds).syncMilliseconds

/** A game with [filled] cells written, last saved at [at] seconds past 1 Dec 2026 12:00 UTC. */
internal fun syncTestGame(
    kind: PuzzleKind = PuzzleKind.Daily(mergeDay),
    difficulty: Difficulty = Difficulty.Medium,
    filled: Int = 0,
    at: Double = 0.0,
): SavedGame {
    val givens = solutionDigits.mapIndexed { index, digit -> if (index % 3 == 0) digit else 0 }
    val game = SavedGame(kind, Puzzle(givens, solutionDigits, difficulty, hardest = null, seed = ""), updatedAt = syncTestDate(at))
    val open = (0 until 81).filter { givens[it] == 0 }
    val values = game.values.toMutableList()
    for (cell in open.take(filled)) values[cell] = solutionDigits[cell]
    return game.copy(
        values = values,
        history = open.take(filled).map { Move(listOf(CellSnapshot(index = it, value = 0, notes = 0))) },
        updatedAt = syncTestDate(at),
    )
}

internal fun syncTestRecord(
    kind: PuzzleKind = PuzzleKind.Daily(mergeDay),
    difficulty: Difficulty = Difficulty.Medium,
    seconds: Double = 300.0,
    finished: Double = 0.0,
    hints: Int = 0,
    mistakes: Int = 0,
    solvedOn: Day? = null,
) = SolveRecord(
    id = PuzzleSeed.id(kind, difficulty), kind = kind, difficulty = difficulty, seconds = seconds,
    mistakes = mistakes, hints = hints, usedNotes = true, solvedOn = solvedOn ?: kind.day ?: mergeDay,
    finishedAt = syncTestDate(finished), style = BoardStyle.Clean, appearance = Appearance.Dark,
)

private fun live(game: SavedGame, stamp: Long) = SyncGame(game.id, game, deleted = false, updatedAt = stamp)

private fun tombstone(id: String, stamp: Long) = SyncGame<SavedGame>(id, null, deleted = true, updatedAt = stamp)

private fun page(games: List<SyncGame<SavedGame>> = emptyList(), records: List<SolveRecord> = emptyList(), cursor: Long = 9_000, full: Boolean = false) =
    SyncPage(cursor, full, games, records.map { it.syncRecord })

private fun ledger(
    synced: Map<String, Long> = emptyMap(),
    dirty: Set<String> = emptySet(),
    removed: Map<String, Instant> = emptyMap(),
    unsent: Set<String> = emptySet(),
) = SyncLedger(
    account = "ada", cursor = 10, synced = LinkedHashMap(synced), dirty = LinkedHashSet(dirty),
    removed = LinkedHashMap(removed), unsent = LinkedHashSet(unsent),
)

private fun merge(
    page: SyncPage<SavedGame>,
    games: List<SavedGame> = emptyList(),
    records: List<SolveRecord> = emptyList(),
    ledger: SyncLedger = ledger(),
    open: Set<String> = emptySet(),
) = ProgressMerge.apply(page, ProgressMerge.Local(games.associateBy { it.id }, records, ledger, open))

private fun SavedGame.withValue(cell: Int, value: Int) = copy(values = values.toMutableList().also { it[cell] = value })

class ProgressMergeRecordTest {
    @Test fun unionAddsSolvesFromElsewhere() {
        val mine = syncTestRecord(PuzzleKind.Practice(1), Difficulty.Easy, finished = 10.0)
        val theirs = syncTestRecord(PuzzleKind.Daily(mergeDay), Difficulty.Hard, finished = 20.0)
        val out = merge(page(records = listOf(theirs)), records = listOf(mine), ledger = ledger(unsent = setOf(mine.id)))
        assertEquals(listOf(mine.id, theirs.id), out.records.map { it.id })
        assertTrue(out.recordsChanged)
        assertEquals("Ours still has to go up", setOf(mine.id), out.ledger.unsent)
        assertEquals(9_000L, out.ledger.cursor)
    }

    @Test fun theEarliestFinishOfAPuzzleWins() {
        val mine = syncTestRecord(seconds = 500.0, finished = 100.0)
        val earlier = syncTestRecord(seconds = 700.0, finished = 50.0)
        val out = merge(page(records = listOf(earlier)), records = listOf(mine), ledger = ledger(unsent = setOf(mine.id)))
        assertEquals("The first solve, not the faster one", listOf(700.0), out.records.map { it.seconds })
        assertTrue("The server already holds the earliest", out.ledger.unsent.isEmpty())

        val later = syncTestRecord(seconds = 100.0, finished = 900.0)
        val kept = merge(page(records = listOf(later)), records = listOf(mine))
        assertEquals(listOf(500.0), kept.records.map { it.seconds })
        assertFalse(kept.recordsChanged)
        assertEquals("The server holds a later one: send ours, which it keeps", setOf(mine.id), kept.ledger.unsent)
    }

    @Test fun anEchoOfOurOwnSolveChangesNothing() {
        val base = syncTestRecord(finished = 0.0)
        val mine = base.copy(finishedAt = base.finishedAt.plusNanos(400_000))
        val echo = merge(page(records = listOf(mine)), records = listOf(mine))
        assertFalse(echo.recordsChanged)
        assertTrue(echo.ledger.unsent.isEmpty())
    }

    @Test fun aSolveThatDoesNotParseIsIgnored() {
        val bad = syncTestRecord().syncRecord.copy(id = "daily:2026-12-02:extreme")
        val out = ProgressMerge.apply(SyncPage(1, false, emptyList(), listOf(bad)), ProgressMerge.Local(emptyMap(), emptyList(), ledger()))
        assertTrue(out.records.isEmpty())
        assertFalse(out.recordsChanged)
    }

    @Test fun solvesRoundTripTheWireInWholeMilliseconds() {
        val record = syncTestRecord(PuzzleKind.Practice(14), Difficulty.Hard, seconds = 1234.0, finished = 12.3456, hints = 2, mistakes = 3)
            .copy(style = BoardStyle.Pixel, appearance = Appearance.Night)
        val wire = record.syncRecord
        assertEquals(
            SyncRecord("practice:hard:14", 1234.0, 3, 2, true, "2026-12-02", syncTestStamp(12.3456), "pixel", "night"),
            wire,
        )
        val back = wire.solveRecord!!
        assertEquals(PuzzleKind.Practice(14), back.kind)
        assertEquals(Difficulty.Hard, back.difficulty)
        assertEquals(mergeDay, back.solvedOn)
        assertEquals(wire.finishedAt, back.finishedAt.syncMilliseconds)

        val unknownLook = wire.copy(style = "holo", appearance = "sepia")
        assertEquals(BoardStyle.Clean, unknownLook.solveRecord?.style)
        assertEquals(Appearance.System, unknownLook.solveRecord?.appearance)
    }

    @Test fun puzzleIdsParseOnlyInTheirOwnSpelling() {
        assertEquals(PuzzleKind.Daily(mergeDay), PuzzleSeed.parse("daily:2026-12-02:medium")?.first)
        assertEquals(PuzzleKind.Practice(7), PuzzleSeed.parse("practice:easy:7")?.first)
        for (bad in listOf("practice:easy:07", "practice:easy:0", "daily:2026-12-02", "daily:2026-13-02:easy", "weekly:x:easy", "",
            "daily:2026-02-30:easy", "practice:easy:+7")) {
            assertNull(bad, PuzzleSeed.parse(bad))
        }
    }
}

class ProgressMergeGameTest {
    @Test fun aGameOnlyTheServerHasIsAddedWithoutItsHistory() {
        val remote = syncTestGame(filled = 6)
        val out = merge(page(listOf(live(remote, 500))))
        val added = out.games[remote.id]!!
        assertEquals(remote.values, added.values)
        assertTrue("Undo history stays on the device that made it", added.history.isEmpty())
        assertEquals(500L, out.ledger.synced[remote.id])
        assertTrue(out.gamesChanged)
    }

    @Test fun aNewerServerCopyReplacesACleanOne() {
        val mine = syncTestGame(filled = 2)
        val theirs = syncTestGame(filled = 9)
        val out = merge(page(listOf(live(theirs, 600))), games = listOf(mine), ledger = ledger(synced = mapOf(mine.id to 500L)))
        assertEquals(theirs.values, out.games[mine.id]?.values)
        assertEquals(600L, out.ledger.synced[mine.id])
    }

    @Test fun aNewerServerCopyWinsOverUnsyncedChangesToAClosedGame() {
        val mine = syncTestGame(filled = 2)
        val theirs = syncTestGame(filled = 9)
        val out = merge(page(listOf(live(theirs, 600))), games = listOf(mine), ledger = ledger(synced = mapOf(mine.id to 500L), dirty = setOf(mine.id)))
        assertEquals(theirs.values, out.games[mine.id]?.values)
        assertFalse(mine.id in out.ledger.dirty)
    }

    @Test fun aServerCopyNoNewerThanOursLeavesOursToBePushed() {
        val mine = syncTestGame(filled = 7)
        val echo = syncTestGame(filled = 3)
        val out = merge(page(listOf(live(echo, 500))), games = listOf(mine), ledger = ledger(synced = mapOf(mine.id to 500L), dirty = setOf(mine.id)))
        assertEquals(mine.values, out.games[mine.id]?.values)
        assertEquals("Untouched, history and all", 7, out.games[mine.id]?.history?.size)
        assertEquals(setOf(mine.id), out.ledger.dirty)
        assertFalse(out.gamesChanged)
    }

    @Test fun aNeverSyncedCopyIsMergedWithTheAccountsCellByCell() {
        // Played as a guest here, and on another device signed in: nothing shared, so each cell
        // filled on one side only is kept, and both copies' moves survive.
        val guest = syncTestGame(filled = 20, at = 9_999.0)
        val blank = syncTestGame(filled = 0)
        val last = (0 until 81).last { blank.givens[it] == 0 }
        val account = blank.withValue(last, solutionDigits[last])
        val out = merge(page(listOf(live(account, 100)), full = true), games = listOf(guest), ledger = ledger(dirty = setOf(guest.id)))
        val merged = out.games[guest.id]!!
        assertEquals(solutionDigits[last], merged.values[last])
        assertTrue((0 until 81).filter { guest.values[it] != 0 }.all { merged.values[it] == guest.values[it] })
        assertEquals("The merge goes up", setOf(guest.id), out.ledger.dirty)
        assertEquals("on the account's copy", 100L, out.ledger.synced[guest.id])
    }

    @Test fun anOpenGameTakesMovesMadeElsewhereAndKeepsItsOwn() {
        val shared = syncTestGame(filled = 2)
        val theirs = syncTestGame(filled = 9)
        val withBase = ledger(synced = mapOf(shared.id to 500L)).also { it.boards[shared.id] = SyncedBoard(shared) }

        // Untouched here: the open board takes the other device's moves.
        val clean = merge(page(listOf(live(theirs, 600))), games = listOf(shared), ledger = withBase, open = setOf(shared.id))
        assertEquals(listOf(shared.id), clean.adopted)
        assertEquals(theirs.values, clean.games[shared.id]?.values)
        assertTrue(clean.ledger.dirty.isEmpty())

        // A clock that moved here, and nothing else, does not outweigh them.
        val idle = shared.copy(elapsed = shared.elapsed + 600)
        val dirty = withBase.deepCopy().also { it.dirty = linkedSetOf(shared.id) }
        val ticked = merge(page(listOf(live(theirs, 600))), games = listOf(idle), ledger = dirty, open = setOf(shared.id))
        assertEquals(theirs.values, ticked.games[shared.id]?.values)
        assertEquals("The longer clock is kept", idle.elapsed, ticked.games[shared.id]!!.elapsed, 0.0)
        assertTrue("Same board as the server's: nothing to send", ticked.ledger.dirty.isEmpty())

        // Moves on both sides: both kept, and where both wrote one cell, the open board's digit.
        val open = (0 until 81).filter { shared.givens[it] == 0 && shared.values[it] == 0 }
        val mine = shared.withValue(open.last(), solutionDigits[open.last()]).withValue(open[2], solutionDigits[open[2]] % 9 + 1)
        val busy = merge(page(listOf(live(theirs, 600))), games = listOf(mine), ledger = dirty, open = setOf(shared.id))
        val merged = busy.games[shared.id]!!
        assertEquals("Its own move stays", solutionDigits[open.last()], merged.values[open.last()])
        assertEquals("and takes the other device's", theirs.values[open[3]], merged.values[open[3]])
        assertEquals("The open board wins a cell both changed", mine.values[open[2]], merged.values[open[2]])
        assertEquals(listOf(shared.id), busy.adopted)
        assertEquals("The merge goes up", setOf(shared.id), busy.ledger.dirty)
        assertEquals("on the remote copy's stamp", 600L, busy.ledger.synced[shared.id])
        assertEquals(SyncedBoard(theirs), busy.ledger.boards[shared.id])
    }

    @Test fun aClosedGameMovedOnBothSidesKeepsTheBoardFurtherAlongWhereBothWroteACell() {
        val shared = syncTestGame(filled = 2)
        val open = (0 until 81).filter { shared.givens[it] == 0 && shared.values[it] == 0 }
        val mine = shared.withValue(open[0], 1)
        val theirs = shared.withValue(open[0], 2).withValue(open[1], solutionDigits[open[1]])
        val known = ledger(synced = mapOf(shared.id to 500L), dirty = setOf(shared.id)).also { it.boards[shared.id] = SyncedBoard(shared) }
        val out = merge(page(listOf(live(theirs, 600))), games = listOf(mine), ledger = known)
        assertEquals(theirs.values, out.games[shared.id]?.values)
        assertTrue(out.ledger.dirty.isEmpty())
    }

    @Test fun aTombstoneRemovesTheLocalGame() {
        val mine = syncTestGame(filled = 2)
        val out = merge(page(listOf(tombstone(mine.id, 700))), games = listOf(mine), ledger = ledger(synced = mapOf(mine.id to 500L)))
        assertNull(out.games[mine.id])
        assertEquals("A game started here again names the tombstone", 700L, out.ledger.synced[mine.id])
        assertTrue(out.gamesChanged)
    }

    @Test fun aTombstoneSparesAGameChangedHereAfterIt() {
        val changedAfter = syncTestGame(filled = 5, at = 60.0)
        val out = merge(page(listOf(tombstone(changedAfter.id, syncTestStamp(30.0)))), games = listOf(changedAfter),
            ledger = ledger(synced = mapOf(changedAfter.id to syncTestStamp(0.0)), dirty = setOf(changedAfter.id)))
        assertNotNull(out.games[changedAfter.id])
        assertEquals("Pushed, bringing it back on the server", setOf(changedAfter.id), out.ledger.dirty)
        assertEquals("over the tombstone it has seen", syncTestStamp(30.0), out.ledger.synced[changedAfter.id])

        val changedBefore = syncTestGame(filled = 5, at = 10.0)
        val gone = merge(page(listOf(tombstone(changedBefore.id, syncTestStamp(30.0)))), games = listOf(changedBefore),
            ledger = ledger(synced = mapOf(changedBefore.id to syncTestStamp(0.0)), dirty = setOf(changedBefore.id)))
        assertNull(gone.games[changedBefore.id])
        assertTrue(gone.ledger.dirty.isEmpty())
    }

    @Test fun aTombstoneNeverYanksAnOpenGame() {
        val mine = syncTestGame(filled = 2)
        val out = merge(page(listOf(tombstone(mine.id, 700))), games = listOf(mine), ledger = ledger(synced = mapOf(mine.id to 500L)), open = setOf(mine.id))
        assertNotNull(out.games[mine.id])
        assertTrue(out.adopted.isEmpty())
    }

    @Test fun aTombstoneSettlesOurOwnPendingRemoval() {
        val id = syncTestGame().id
        val out = merge(page(listOf(tombstone(id, 700))), ledger = ledger(removed = mapOf(id to syncTestDate(0.0))))
        assertTrue(out.ledger.removed.isEmpty())
    }

    @Test fun aGameAbandonedHereComesBackOnlyIfChangedElsewhereSince() {
        val theirs = syncTestGame(filled = 9)
        val stale = merge(page(listOf(live(theirs, 500))), ledger = ledger(synced = mapOf(theirs.id to 500L), removed = mapOf(theirs.id to syncTestDate(0.0))))
        assertNull(stale.games[theirs.id])
        assertNotNull("The tombstone still goes up", stale.ledger.removed[theirs.id])

        val newer = merge(page(listOf(live(theirs, 600))), ledger = ledger(synced = mapOf(theirs.id to 500L), removed = mapOf(theirs.id to syncTestDate(0.0))))
        assertEquals(theirs.values, newer.games[theirs.id]?.values)
        assertTrue(newer.ledger.removed.isEmpty())
    }

    @Test fun anUnreadableOrMismatchedCopyLeavesOursAlone() {
        val mine = syncTestGame(filled = 2)
        val wrongID = syncTestGame(PuzzleKind.Practice(3), Difficulty.Easy, filled = 9).copy(id = mine.id)
        val short = syncTestGame(filled = 9).copy(values = listOf(1, 2, 3))
        for (entry in listOf(SyncGame<SavedGame>(mine.id, null, deleted = false, updatedAt = 900), live(wrongID, 900), live(short, 900))) {
            val out = merge(page(listOf(entry)), games = listOf(mine), ledger = ledger(synced = mapOf(mine.id to 500L)))
            assertEquals(mine.values, out.games[mine.id]?.values)
            assertEquals(500L, out.ledger.synced[mine.id])
        }
    }
}

class ProgressMergeFinishedTest {
    @Test fun aGameSolvedElsewhereIsDroppedAndItsSolveKept() {
        val mine = syncTestGame(filled = 30)
        val solve = syncTestRecord(finished = 50.0)
        val out = merge(page(listOf(tombstone(mine.id, 800)), records = listOf(solve)), games = listOf(mine),
            ledger = ledger(synced = mapOf(mine.id to 500L), dirty = setOf(mine.id)))
        assertNull(out.games[mine.id])
        assertEquals(listOf(mine.id), out.records.map { it.id })
        assertTrue(out.ledger.dirty.isEmpty())
        assertTrue("The server already has the tombstone", out.ledger.removed.isEmpty())
    }

    @Test fun aSolveWithoutWordOfTheGameStillDropsIt() {
        val synced = syncTestGame(filled = 30)
        val local = syncTestGame(PuzzleKind.Practice(2), Difficulty.Easy, filled = 1)
        val out = merge(page(records = listOf(syncTestRecord(), syncTestRecord(PuzzleKind.Practice(2), Difficulty.Easy))), games = listOf(synced, local),
            ledger = ledger(synced = mapOf(synced.id to 500L), dirty = setOf(local.id)))
        assertTrue(out.games.isEmpty())
        assertEquals("Only a copy the server may hold needs a tombstone", setOf(synced.id), out.ledger.removed.keys)
    }

    @Test fun aLiveServerCopyOfASolvedPuzzleGetsATombstone() {
        val stale = syncTestGame(filled = 30)
        val out = merge(page(listOf(live(stale, 900))), records = listOf(syncTestRecord()))
        assertTrue("Not taken in", out.games.isEmpty())
        assertNotNull(out.ledger.removed[stale.id])
    }

    @Test fun aReplayStaysOnThisDeviceAndIsNeverPushed() {
        val replay = syncTestGame(filled = 3)
        val solved = syncTestRecord()
        val out = merge(page(emptyList(), records = listOf(solved)), games = listOf(replay), records = listOf(solved), ledger = ledger(dirty = setOf(replay.id)))
        assertNotNull(out.games[replay.id])
        assertTrue(out.ledger.dirty.isEmpty())
    }

    @Test fun anOpenGameSolvedElsewhereStaysOnScreen() {
        val mine = syncTestGame(filled = 30)
        val out = merge(page(listOf(tombstone(mine.id, 800)), records = listOf(syncTestRecord())), games = listOf(mine),
            ledger = ledger(synced = mapOf(mine.id to 500L), dirty = setOf(mine.id)), open = setOf(mine.id))
        assertNotNull(out.games[mine.id])
        assertTrue("Now a replay: kept here, not pushed", out.ledger.dirty.isEmpty())
    }
}

class ProgressMergeFullTest {
    @Test fun aFullAnswerUploadsWhateverTheServerLacks() {
        val shared = syncTestGame(filled = 1)
        val onlyHere = syncTestGame(PuzzleKind.Practice(5), Difficulty.Hard, filled = 2)
        val sharedSolve = syncTestRecord(PuzzleKind.Practice(1), Difficulty.Easy)
        val onlyHereSolve = syncTestRecord(PuzzleKind.Practice(2), Difficulty.Easy)
        val out = merge(page(listOf(live(shared, 400)), records = listOf(sharedSolve), full = true),
            games = listOf(shared, onlyHere), records = listOf(sharedSolve, onlyHereSolve),
            ledger = ledger(synced = mapOf(shared.id to 400L, onlyHere.id to 300L)))
        assertEquals(setOf(onlyHere.id), out.ledger.dirty)
        assertEquals(setOf(onlyHereSolve.id), out.ledger.unsent)
    }

    @Test fun anIncrementalAnswerDoesNot() {
        val onlyHere = syncTestGame(PuzzleKind.Practice(5), Difficulty.Hard, filled = 2)
        val out = merge(page(), games = listOf(onlyHere), records = listOf(syncTestRecord()), ledger = ledger(synced = mapOf(onlyHere.id to 300L)))
        assertTrue(out.ledger.dirty.isEmpty())
        assertTrue(out.ledger.unsent.isEmpty())
    }

    @Test fun theMergeNeverTouchesTheLedgerItWasGiven() {
        val given = ledger(dirty = setOf("practice:easy:9"))
        merge(page(full = true), games = listOf(syncTestGame(filled = 1)), ledger = given)
        assertEquals(setOf("practice:easy:9"), given.dirty)
        assertEquals(10L, given.cursor)
    }
}

/** The ledger file reads back, and one from an earlier version (fields missing) still loads. */
class SyncLedgerTest {
    @Test fun theLedgerRoundTripsAndToleratesMissingFields() {
        val ledger = SyncLedger(account = "ada", cursor = 42).also {
            it.synced["practice:easy:1"] = 7
            it.boards["practice:easy:1"] = SyncedBoard(List(81) { 0 }, List(81) { 0 })
            it.dirty.add("practice:easy:1")
            it.removed["daily:2026-12-02:easy"] = syncTestDate(1.5)
            it.unsent.add("practice:hard:2")
        }
        val text = app.quod.game.SwiftJson.encode(app.quod.game.SwiftJson.storage, SyncLedger.serializer(), ledger)
        assertEquals(ledger, app.quod.game.SwiftJson.storage.decodeFromString(SyncLedger.serializer(), text))
        assertEquals(SyncLedger(account = "ada"), app.quod.game.SwiftJson.storage.decodeFromString(SyncLedger.serializer(), """{"account":"ada"}"""))
        assertTrue("Dates as seconds since 2001, as Swift writes them", text.contains(""""removed":{"daily:2026-12-02:easy":786283201.5}"""))
    }
}
