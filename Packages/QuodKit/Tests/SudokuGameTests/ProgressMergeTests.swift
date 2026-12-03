import Foundation
import Testing
import QuodCore
import QuodOnline
import SudokuEngine
@testable import SudokuGame

private let day = Day(year: 2026, month: 12, day: 2)
private let solutionDigits = (0..<81).map { ($0 % 9 + $0 / 9 * 3 + $0 / 27) % 9 + 1 }

/// A game with `filled` cells written, last saved at `at` seconds past 1 Dec 2026 12:00 UTC.
func syncTestGame(_ kind: PuzzleKind = .daily(day), _ difficulty: Difficulty = .medium,
                  filled: Int = 0, at seconds: TimeInterval = 0) -> SavedGame {
    let givens = solutionDigits.enumerated().map { $0.offset % 3 == 0 ? $0.element : 0 }
    var game = SavedGame(kind: kind, puzzle: Puzzle(givens: givens, solution: solutionDigits, difficulty: difficulty,
                                                    hardest: nil, seed: ""))
    let open = (0..<81).filter { givens[$0] == 0 }
    for cell in open.prefix(filled) { game.values[cell] = solutionDigits[cell] }
    game.history = open.prefix(filled).map { Move(cells: [CellSnapshot(index: $0, value: 0, notes: 0)]) }
    game.updatedAt = syncTestDate(seconds)
    return game
}

/// 1 Dec 2026 12:00 UTC plus `seconds`.
func syncTestDate(_ seconds: TimeInterval) -> Date { Date(timeIntervalSince1970: 1_764_590_400 + seconds) }

/// The server stamp (milliseconds) of `syncTestDate(seconds)`.
func syncTestStamp(_ seconds: TimeInterval) -> Int64 { syncTestDate(seconds).syncMilliseconds }

func syncTestRecord(_ kind: PuzzleKind = .daily(day), _ difficulty: Difficulty = .medium, seconds: TimeInterval = 300,
                    finished: TimeInterval = 0, hints: Int = 0, mistakes: Int = 0, solvedOn: Day? = nil) -> SolveRecord {
    SolveRecord(id: PuzzleSeed.id(kind, difficulty), kind: kind, difficulty: difficulty, seconds: seconds,
                mistakes: mistakes, hints: hints, usedNotes: true, solvedOn: solvedOn ?? kind.day ?? day,
                finishedAt: syncTestDate(finished), style: .clean, appearance: .dark)
}

private func live(_ game: SavedGame, _ stamp: Int64) -> SyncGame<SavedGame> {
    SyncGame(id: game.id, state: game, deleted: false, updatedAt: stamp)
}

private func tombstone(_ id: String, _ stamp: Int64) -> SyncGame<SavedGame> {
    SyncGame(id: id, state: nil, deleted: true, updatedAt: stamp)
}

private func page(_ games: [SyncGame<SavedGame>] = [], records: [SolveRecord] = [], cursor: Int64 = 9_000,
                  full: Bool = false) -> SyncPage<SavedGame> {
    SyncPage(cursor: cursor, full: full, games: games, records: records.map(\.syncRecord))
}

private func ledger(synced: [String: Int64] = [:], dirty: Set<String> = [], removed: [String: Date] = [:],
                    unsent: Set<String> = []) -> SyncLedger {
    var ledger = SyncLedger(account: "ada")
    ledger.cursor = 10
    ledger.synced = synced
    ledger.dirty = dirty
    ledger.removed = removed
    ledger.unsent = unsent
    return ledger
}

private func merge(_ page: SyncPage<SavedGame>, games: [SavedGame] = [], records: [SolveRecord] = [],
                   ledger: SyncLedger = ledger(), open: Set<String> = []) -> ProgressMerge.Outcome {
    ProgressMerge.apply(page, to: .init(games: Dictionary(uniqueKeysWithValues: games.map { ($0.id, $0) }),
                                        records: records, ledger: ledger, open: open))
}

@Suite struct ProgressMergeRecordTests {
    @Test func unionAddsSolvesFromElsewhere() {
        let mine = syncTestRecord(.practice(1), .easy, finished: 10)
        let theirs = syncTestRecord(.daily(day), .hard, finished: 20)
        let out = merge(page(records: [theirs]), records: [mine], ledger: ledger(unsent: [mine.id]))
        #expect(out.records.map(\.id) == [mine.id, theirs.id])
        #expect(out.recordsChanged)
        #expect(out.ledger.unsent == [mine.id], "Ours still has to go up")
        #expect(out.ledger.cursor == 9_000)
    }

    @Test func theEarliestFinishOfAPuzzleWins() {
        let mine = syncTestRecord(seconds: 500, finished: 100)
        let earlier = syncTestRecord(seconds: 700, finished: 50)
        let out = merge(page(records: [earlier]), records: [mine], ledger: ledger(unsent: [mine.id]))
        #expect(out.records.map(\.seconds) == [700], "The first solve, not the faster one")
        #expect(out.ledger.unsent.isEmpty, "The server already holds the earliest")

        let later = syncTestRecord(seconds: 100, finished: 900)
        let kept = merge(page(records: [later]), records: [mine])
        #expect(kept.records.map(\.seconds) == [500])
        #expect(!kept.recordsChanged)
        #expect(kept.ledger.unsent == [mine.id], "The server holds a later one: send ours, which it keeps")
    }

    @Test func anEchoOfOurOwnSolveChangesNothing() {
        var mine = syncTestRecord(finished: 0)
        mine.finishedAt = mine.finishedAt.addingTimeInterval(0.0004)
        let echo = merge(page(records: [mine]), records: [mine])
        #expect(!echo.recordsChanged)
        #expect(echo.ledger.unsent.isEmpty)
    }

    @Test func aSolveThatDoesNotParseIsIgnored() {
        var bad = syncTestRecord().syncRecord
        bad.id = "daily:2026-12-02:extreme"
        let out = ProgressMerge.apply(SyncPage(cursor: 1, full: false, games: [], records: [bad]),
                                      to: .init(games: [:], records: [], ledger: ledger()))
        #expect(out.records.isEmpty)
        #expect(!out.recordsChanged)
    }

    @Test func solvesRoundTripTheWireInWholeMilliseconds() throws {
        var record = syncTestRecord(.practice(14), .hard, seconds: 1234, finished: 12.3456, hints: 2, mistakes: 3)
        record.style = .pixel
        record.appearance = .night
        let wire = record.syncRecord
        #expect(wire == SyncRecord(id: "practice:hard:14", seconds: 1234, mistakes: 3, hints: 2, usedNotes: true,
                                   solvedOn: "2026-12-02", finishedAt: syncTestStamp(12.3456), style: "pixel",
                                   appearance: "night"))
        let back = try #require(SolveRecord(wire))
        #expect(back.kind == .practice(14))
        #expect(back.difficulty == .hard)
        #expect(back.solvedOn == day)
        #expect(back.finishedAt.syncMilliseconds == wire.finishedAt)

        var unknownLook = wire
        unknownLook.style = "holo"
        unknownLook.appearance = "sepia"
        #expect(SolveRecord(unknownLook)?.style == .clean)
        #expect(SolveRecord(unknownLook)?.appearance == .system)
    }

    @Test func puzzleIdsParseOnlyInTheirOwnSpelling() {
        #expect(PuzzleSeed.parse("daily:2026-12-02:medium")?.kind == .daily(day))
        #expect(PuzzleSeed.parse("practice:easy:7")?.kind == .practice(7))
        for bad in ["practice:easy:07", "practice:easy:0", "daily:2026-12-02", "daily:2026-13-02:easy", "weekly:x:easy", ""] {
            #expect(PuzzleSeed.parse(bad) == nil, "\(bad)")
        }
    }
}

@Suite struct ProgressMergeGameTests {
    @Test func aGameOnlyTheServerHasIsAddedWithoutItsHistory() throws {
        let remote = syncTestGame(filled: 6)
        let out = merge(page([live(remote, 500)]))
        let added = try #require(out.games[remote.id])
        #expect(added.values == remote.values)
        #expect(added.history.isEmpty, "Undo history stays on the device that made it")
        #expect(out.ledger.synced[remote.id] == 500)
        #expect(out.gamesChanged)
    }

    @Test func aNewerServerCopyReplacesACleanOne() {
        let mine = syncTestGame(filled: 2)
        let theirs = syncTestGame(filled: 9)
        let out = merge(page([live(theirs, 600)]), games: [mine], ledger: ledger(synced: [mine.id: 500]))
        #expect(out.games[mine.id]?.values == theirs.values)
        #expect(out.ledger.synced[mine.id] == 600)
    }

    @Test func aNewerServerCopyWinsOverUnsyncedChangesToAClosedGame() {
        let mine = syncTestGame(filled: 2)
        let theirs = syncTestGame(filled: 9)
        let out = merge(page([live(theirs, 600)]), games: [mine], ledger: ledger(synced: [mine.id: 500], dirty: [mine.id]))
        #expect(out.games[mine.id]?.values == theirs.values)
        #expect(!out.ledger.dirty.contains(mine.id))
    }

    @Test func aServerCopyNoNewerThanOursLeavesOursToBePushed() {
        let mine = syncTestGame(filled: 7)
        let echo = syncTestGame(filled: 3)
        let out = merge(page([live(echo, 500)]), games: [mine], ledger: ledger(synced: [mine.id: 500], dirty: [mine.id]))
        #expect(out.games[mine.id]?.values == mine.values)
        #expect(out.games[mine.id]?.history.count == 7, "Untouched, history and all")
        #expect(out.ledger.dirty == [mine.id])
        #expect(!out.gamesChanged)
    }

    @Test func aNeverSyncedCopyIsMergedWithTheAccountsCellByCell() {
        // Played as a guest here, and on another device signed in: nothing shared, so each cell
        // filled on one side only is kept, and both copies' moves survive.
        let guest = syncTestGame(filled: 20, at: 9_999)
        var account = syncTestGame(filled: 0)
        let last = (0..<81).last { account.givens[$0] == 0 }!
        account.values[last] = solutionDigits[last]
        let out = merge(page([live(account, 100)], full: true), games: [guest], ledger: ledger(dirty: [guest.id]))
        let merged = out.games[guest.id]
        #expect(merged?.values[last] == solutionDigits[last])
        #expect((0..<81).filter { guest.values[$0] != 0 }.allSatisfy { merged?.values[$0] == guest.values[$0] })
        #expect(out.ledger.dirty == [guest.id], "The merge goes up")
        #expect(out.ledger.synced[guest.id] == 100, "on the account's copy")
    }

    @Test func anOpenGameTakesMovesMadeElsewhereAndKeepsItsOwn() {
        let shared = syncTestGame(filled: 2)
        let theirs = syncTestGame(filled: 9)
        let base = ledger(synced: [shared.id: 500])
        var withBase = base
        withBase.boards[shared.id] = SyncedBoard(shared)

        // Untouched here: the open board takes the other device's moves.
        let clean = merge(page([live(theirs, 600)]), games: [shared], ledger: withBase, open: [shared.id])
        #expect(clean.adopted == [shared.id])
        #expect(clean.games[shared.id]?.values == theirs.values)
        #expect(clean.ledger.dirty.isEmpty)

        // A clock that moved here, and nothing else, does not outweigh them.
        var idle = shared
        idle.elapsed += 600
        var dirty = withBase
        dirty.dirty = [shared.id]
        let ticked = merge(page([live(theirs, 600)]), games: [idle], ledger: dirty, open: [shared.id])
        #expect(ticked.games[shared.id]?.values == theirs.values)
        #expect(ticked.games[shared.id]?.elapsed == idle.elapsed, "The longer clock is kept")
        #expect(ticked.ledger.dirty.isEmpty, "Same board as the server's: nothing to send")

        // Moves on both sides: both kept, and where both wrote one cell, the open board's digit.
        var mine = shared
        let open = (0..<81).filter { shared.givens[$0] == 0 && shared.values[$0] == 0 }
        mine.values[open.last!] = solutionDigits[open.last!]
        mine.values[open[2]] = solutionDigits[open[2]] % 9 + 1
        let busy = merge(page([live(theirs, 600)]), games: [mine], ledger: dirty, open: [shared.id])
        let merged = busy.games[shared.id]
        #expect(merged?.values[open.last!] == solutionDigits[open.last!], "Its own move stays")
        #expect(merged?.values[open[3]] == theirs.values[open[3]], "and takes the other device's")
        #expect(merged?.values[open[2]] == mine.values[open[2]], "The open board wins a cell both changed")
        #expect(busy.adopted == [shared.id])
        #expect(busy.ledger.dirty == [shared.id], "The merge goes up")
        #expect(busy.ledger.synced[shared.id] == 600, "on the remote copy's stamp")
        #expect(busy.ledger.boards[shared.id] == SyncedBoard(theirs))
    }

    @Test func aClosedGameMovedOnBothSidesKeepsTheBoardFurtherAlongWhereBothWroteACell() {
        let shared = syncTestGame(filled: 2)
        let open = (0..<81).filter { shared.givens[$0] == 0 && shared.values[$0] == 0 }
        var mine = shared, theirs = shared
        mine.values[open[0]] = 1
        theirs.values[open[0]] = 2
        theirs.values[open[1]] = solutionDigits[open[1]]
        var known = ledger(synced: [shared.id: 500], dirty: [shared.id])
        known.boards[shared.id] = SyncedBoard(shared)
        let out = merge(page([live(theirs, 600)]), games: [mine], ledger: known)
        #expect(out.games[shared.id]?.values == theirs.values)
        #expect(out.ledger.dirty.isEmpty)
    }

    @Test func aTombstoneRemovesTheLocalGame() {
        let mine = syncTestGame(filled: 2)
        let out = merge(page([tombstone(mine.id, 700)]), games: [mine], ledger: ledger(synced: [mine.id: 500]))
        #expect(out.games[mine.id] == nil)
        #expect(out.ledger.synced[mine.id] == 700, "A game started here again names the tombstone")
        #expect(out.gamesChanged)
    }

    @Test func aTombstoneSparesAGameChangedHereAfterIt() {
        let changedAfter = syncTestGame(filled: 5, at: 60)
        let out = merge(page([tombstone(changedAfter.id, syncTestStamp(30))]), games: [changedAfter],
                        ledger: ledger(synced: [changedAfter.id: syncTestStamp(0)], dirty: [changedAfter.id]))
        #expect(out.games[changedAfter.id] != nil)
        #expect(out.ledger.dirty == [changedAfter.id], "Pushed, bringing it back on the server")
        #expect(out.ledger.synced[changedAfter.id] == syncTestStamp(30), "over the tombstone it has seen")

        let changedBefore = syncTestGame(filled: 5, at: 10)
        let gone = merge(page([tombstone(changedBefore.id, syncTestStamp(30))]), games: [changedBefore],
                         ledger: ledger(synced: [changedBefore.id: syncTestStamp(0)], dirty: [changedBefore.id]))
        #expect(gone.games[changedBefore.id] == nil)
        #expect(gone.ledger.dirty.isEmpty)
    }

    @Test func aTombstoneNeverYanksAnOpenGame() {
        let mine = syncTestGame(filled: 2)
        let out = merge(page([tombstone(mine.id, 700)]), games: [mine], ledger: ledger(synced: [mine.id: 500]), open: [mine.id])
        #expect(out.games[mine.id] != nil)
        #expect(out.adopted.isEmpty)
    }

    @Test func aTombstoneSettlesOurOwnPendingRemoval() {
        let id = syncTestGame().id
        let out = merge(page([tombstone(id, 700)]), ledger: ledger(removed: [id: syncTestDate(0)]))
        #expect(out.ledger.removed.isEmpty)
    }

    @Test func aGameAbandonedHereComesBackOnlyIfChangedElsewhereSince() {
        let theirs = syncTestGame(filled: 9)
        let stale = merge(page([live(theirs, 500)]), ledger: ledger(synced: [theirs.id: 500], removed: [theirs.id: syncTestDate(0)]))
        #expect(stale.games[theirs.id] == nil)
        #expect(stale.ledger.removed[theirs.id] != nil, "The tombstone still goes up")

        let newer = merge(page([live(theirs, 600)]), ledger: ledger(synced: [theirs.id: 500], removed: [theirs.id: syncTestDate(0)]))
        #expect(newer.games[theirs.id]?.values == theirs.values)
        #expect(newer.ledger.removed.isEmpty)
    }

    @Test func anUnreadableOrMismatchedCopyLeavesOursAlone() {
        let mine = syncTestGame(filled: 2)
        var wrongID = syncTestGame(.practice(3), .easy, filled: 9)
        wrongID.id = mine.id
        var short = syncTestGame(filled: 9)
        short.values = [1, 2, 3]
        for entry in [SyncGame<SavedGame>(id: mine.id, state: nil, deleted: false, updatedAt: 900),
                      live(wrongID, 900), live(short, 900)] {
            let out = merge(page([entry]), games: [mine], ledger: ledger(synced: [mine.id: 500]))
            #expect(out.games[mine.id]?.values == mine.values)
            #expect(out.ledger.synced[mine.id] == 500)
        }
    }
}

@Suite struct ProgressMergeFinishedTests {
    @Test func aGameSolvedElsewhereIsDroppedAndItsSolveKept() {
        let mine = syncTestGame(filled: 30)
        let solve = syncTestRecord(finished: 50)
        let out = merge(page([tombstone(mine.id, 800)], records: [solve]), games: [mine],
                        ledger: ledger(synced: [mine.id: 500], dirty: [mine.id]))
        #expect(out.games[mine.id] == nil)
        #expect(out.records.map(\.id) == [mine.id])
        #expect(out.ledger.dirty.isEmpty)
        #expect(out.ledger.removed.isEmpty, "The server already has the tombstone")
    }

    @Test func aSolveWithoutWordOfTheGameStillDropsIt() {
        let synced = syncTestGame(filled: 30)
        let local = syncTestGame(.practice(2), .easy, filled: 1)
        let out = merge(page(records: [syncTestRecord(), syncTestRecord(.practice(2), .easy)]), games: [synced, local],
                        ledger: ledger(synced: [synced.id: 500], dirty: [local.id]))
        #expect(out.games.isEmpty)
        #expect(Set(out.ledger.removed.keys) == [synced.id], "Only a copy the server may hold needs a tombstone")
    }

    @Test func aLiveServerCopyOfASolvedPuzzleGetsATombstone() {
        let stale = syncTestGame(filled: 30)
        let out = merge(page([live(stale, 900)]), records: [syncTestRecord()])
        #expect(out.games.isEmpty, "Not taken in")
        #expect(out.ledger.removed[stale.id] != nil)
    }

    @Test func aReplayStaysOnThisDeviceAndIsNeverPushed() {
        let replay = syncTestGame(filled: 3)
        let solved = syncTestRecord()
        let out = merge(page([], records: [solved]), games: [replay], records: [solved], ledger: ledger(dirty: [replay.id]))
        #expect(out.games[replay.id] != nil)
        #expect(out.ledger.dirty.isEmpty)
    }

    @Test func anOpenGameSolvedElsewhereStaysOnScreen() {
        let mine = syncTestGame(filled: 30)
        let out = merge(page([tombstone(mine.id, 800)], records: [syncTestRecord()]), games: [mine],
                        ledger: ledger(synced: [mine.id: 500], dirty: [mine.id]), open: [mine.id])
        #expect(out.games[mine.id] != nil)
        #expect(out.ledger.dirty.isEmpty, "Now a replay: kept here, not pushed")
    }
}

@Suite struct ProgressMergeFullTests {
    @Test func aFullAnswerUploadsWhateverTheServerLacks() {
        let shared = syncTestGame(filled: 1)
        let onlyHere = syncTestGame(.practice(5), .hard, filled: 2)
        let sharedSolve = syncTestRecord(.practice(1), .easy)
        let onlyHereSolve = syncTestRecord(.practice(2), .easy)
        let out = merge(page([live(shared, 400)], records: [sharedSolve], full: true),
                        games: [shared, onlyHere], records: [sharedSolve, onlyHereSolve],
                        ledger: ledger(synced: [shared.id: 400, onlyHere.id: 300]))
        #expect(out.ledger.dirty == [onlyHere.id])
        #expect(out.ledger.unsent == [onlyHereSolve.id])
    }

    @Test func anIncrementalAnswerDoesNot() {
        let onlyHere = syncTestGame(.practice(5), .hard, filled: 2)
        let out = merge(page(), games: [onlyHere], records: [syncTestRecord()], ledger: ledger(synced: [onlyHere.id: 300]))
        #expect(out.ledger.dirty.isEmpty)
        #expect(out.ledger.unsent.isEmpty)
    }
}

@Suite struct TrophyReplayTests {
    @Test func replayAwardsWhatEachSolveEarnedInOrder() throws {
        let yesterday = day.adding(days: -1)
        let records = [
            syncTestRecord(.daily(day.adding(days: -2)), .easy, seconds: 500, finished: 0),
            syncTestRecord(.daily(yesterday), .easy, seconds: 400, finished: 10),
            syncTestRecord(.daily(day), .easy, seconds: 170, finished: 20),
            syncTestRecord(.daily(day), .medium, finished: 30),
            syncTestRecord(.daily(day), .hard, finished: 40, hints: 1),
        ]
        let owned = Trophies.replay(records.reversed())
        #expect(owned["first"] == syncTestDate(0))
        #expect(owned["streak3"] == syncTestDate(20))
        #expect(owned["best"] == syncTestDate(10), "Beat the first easy time")
        #expect(owned["quick"] == syncTestDate(20))
        #expect(owned["trio"] == syncTestDate(40))
        #expect(owned["alone"] == nil, "The hard one used a hint")
        #expect(owned["archive"] == nil)
    }
}
