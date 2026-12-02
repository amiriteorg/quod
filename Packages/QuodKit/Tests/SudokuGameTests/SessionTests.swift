import Foundation
import Testing
import QuodCore
import QuodOnline
import SudokuEngine
@testable import SudokuGame

@MainActor
private func makeSession(_ difficulty: Difficulty = .easy, seed: String = "session") -> (GameSession, Recorder) {
    let puzzle = Generator.generate(seed: seed, difficulty: difficulty)
    let game = SavedGame(kind: .practice(1), puzzle: puzzle)
    let recorder = Recorder()
    let prefs = SudokuPreferences(defaults: UserDefaults(suiteName: "test-\(UUID())")!)
    let session = GameSession(game: game, prefs: prefs, feedback: { recorder.events.append($0) }, persist: { recorder.saved = $0 })
    return (session, recorder)
}

@MainActor
final class Recorder {
    var events: [Haptics.Event] = []
    var saved: SavedGame?
}

@MainActor
@Suite struct SessionTests {
    @Test func writesAndUndoes() throws {
        let (session, recorder) = makeSession()
        let cell = try #require((0..<81).first { session.game.givens[$0] == 0 })
        session.select(cell)
        session.enter(session.game.solution[cell])
        #expect(session.game.values[cell] == session.game.solution[cell])
        #expect(recorder.saved?.values[cell] == session.game.solution[cell])
        session.undo()
        #expect(session.game.values[cell] == 0)
    }

    @Test func refusesGivens() throws {
        let (session, recorder) = makeSession()
        let given = try #require((0..<81).first { session.game.givens[$0] != 0 })
        session.select(given)
        session.enter(1)
        #expect(session.game.values[given] == 0)
        #expect(recorder.events.last == .deny)
    }

    @Test func countsAndMarksMistakes() throws {
        let (session, recorder) = makeSession()
        let cell = try #require((0..<81).first { session.game.givens[$0] == 0 })
        let wrong = (1...9).first { $0 != session.game.solution[cell] }!
        session.select(cell)
        session.enter(wrong)
        #expect(session.game.mistakes == 1)
        #expect(session.game.isWrong(cell))
        #expect(recorder.events.last == .mistake)
        // Undo does not erase the count.
        session.undo()
        #expect(session.game.mistakes == 1)
    }

    @Test func pencilMarksToggleAndClearFromPeers() throws {
        let (session, _) = makeSession()
        let cell = try #require((0..<81).first { session.game.givens[$0] == 0 })
        let digit = session.game.solution[cell]
        let peer = try #require(Board.peers[cell].first { session.game.givens[$0] == 0 })
        session.mode = .pencil
        session.select(peer)
        session.enter(digit)
        #expect(session.game.notes[peer] & Board.bit(digit) != 0)
        #expect(session.game.usedNotes)
        session.mode = .pen
        session.select(cell)
        session.enter(digit)
        #expect(session.game.notes[peer] & Board.bit(digit) == 0)
        // One undo restores both the digit and the cleared mark.
        session.undo()
        #expect(session.game.notes[peer] & Board.bit(digit) != 0)
    }

    @Test func autoNotesToggleOnOffAndOnlyShowTwoOrMoreOptions() throws {
        let (session, _) = makeSession()
        // Place one manual note first to verify toggling auto-notes preserves it.
        let manualCell = try #require((0..<81).first { session.game.digit(at: $0) == 0 && session.game.candidates(at: $0).nonzeroBitCount == 1 })
        let manualDigit = session.game.solution[manualCell]
        session.mode = .pencil
        session.select(manualCell)
        session.enter(manualDigit)
        #expect(session.game.displayedNotes(at: manualCell) == Board.bit(manualDigit))

        // Turn Auto notes ON: cells with 2+ candidates show them; 1-option cells do not get auto notes.
        session.setAutoNotes(true)
        var sawSingle = false
        var sawMulti = false
        for index in 0..<81 where session.game.digit(at: index) == 0 {
            let candidates = session.game.candidates(at: index)
            if candidates.nonzeroBitCount >= 2 {
                sawMulti = true
                #expect(session.game.autoCandidates(at: index) == candidates)
                #expect(session.game.displayedNotes(at: index) == (candidates | session.game.notes[index]))
            } else {
                sawSingle = true
                #expect(session.game.autoCandidates(at: index) == 0)
                #expect(session.game.displayedNotes(at: index) == session.game.notes[index])
            }
        }
        #expect(sawSingle && sawMulti)

        // Manually toggling off one auto candidate hides it, and undo brings it back.
        let multiCell = try #require((0..<81).first { session.game.digit(at: $0) == 0 && session.game.candidates(at: $0).nonzeroBitCount >= 2 })
        let cand = try #require(Board.digits(in: session.game.autoCandidates(at: multiCell)).first)
        session.select(multiCell)
        session.enter(cand)
        #expect(session.game.displayedNotes(at: multiCell) & Board.bit(cand) == 0)
        session.undo()
        #expect(session.game.displayedNotes(at: multiCell) & Board.bit(cand) != 0)

        // Turn Auto notes OFF: all auto notes vanish, manual note stays.
        session.setAutoNotes(false)
        for index in 0..<81 where session.game.digit(at: index) == 0 {
            #expect(session.game.displayedNotes(at: index) == (index == manualCell ? Board.bit(manualDigit) : 0))
        }
    }

    @Test func hintsAlwaysEndInTheRightDigit() {
        let (session, _) = makeSession(.medium, seed: "hint-chain")
        var guardCount = 0
        while !session.isSolved && guardCount < 200 {
            session.requestHint()
            // Walk the chain to its placement.
            while session.hint != nil { session.advanceHint() }
            guardCount += 1
        }
        #expect(session.isSolved)
        #expect(session.game.mistakes == 0)
        #expect(session.game.hintsUsed == guardCount)
    }

    @Test func hintFindsAMistakeFirst() throws {
        let (session, _) = makeSession()
        let cell = try #require((0..<81).first { session.game.givens[$0] == 0 })
        session.select(cell)
        session.enter((1...9).first { $0 != session.game.solution[cell] }!)
        session.requestHint()
        #expect(session.hint?.kind == .mistake(cell: cell))
        session.advanceHint()
        #expect(session.game.values[cell] == 0)
    }

    @Test func solvingPulsesTheWholeBoard() {
        let (session, recorder) = makeSession()
        let open = (0..<81).filter { session.game.givens[$0] == 0 }
        for cell in open {
            session.select(cell)
            session.enter(session.game.solution[cell])
        }
        #expect(session.isSolved)
        #expect(session.game.completed)
        #expect(session.pulse.delays.count == 81)
        #expect(recorder.events.last == .solved)
        #expect(recorder.events.contains(.unitComplete))
    }

    @Test func pauseStopsTheClock() async throws {
        let (session, _) = makeSession()
        session.togglePause()
        let frozen = session.elapsed()
        try await Task.sleep(for: .milliseconds(30))
        #expect(session.elapsed() == frozen)
        #expect(!session.isClockRunning)
        session.togglePause()
        #expect(session.isClockRunning)
    }
}

@MainActor
@Suite struct StoreTests {
    private func store(today: Day) -> SudokuStore {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("quod-tests-\(UUID())")
        return SudokuStore(root: root, today: { today })
    }

    private func solved(_ game: SavedGame, seconds: TimeInterval, hints: Int = 0) -> SavedGame {
        var game = game
        game.values = (0..<81).map { game.givens[$0] == 0 ? game.solution[$0] : 0 }
        game.elapsed = seconds
        game.hintsUsed = hints
        game.completed = true
        return game
    }

    @Test func streakCountsDailiesOnTheirOwnDay() async {
        let day = Day(year: 2026, month: 12, day: 2)
        var today = day.adding(days: -2)
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("quod-tests-\(UUID())")
        let store = SudokuStore(root: root, today: { today })
        for offset in 0..<3 {
            today = day.adding(days: offset - 2)
            let game = await store.daily(today, .easy)
            let result = store.finish(solved(game, seconds: 200), style: .clean, appearance: .system)
            #expect(result.streak == offset + 1)
        }
        #expect(store.currentStreak == 3)
        // An archive solve today does not extend the streak.
        let old = await store.daily(day.adding(days: -10), .easy)
        let result = store.finish(solved(old, seconds: 100), style: .clean, appearance: .system)
        #expect(result.streak == 3)
        #expect(result.earned.contains { $0.id == "archive" })
        #expect(store.trophies["streak3"] != nil)
    }

    @Test func personalBestsIgnoreHintedSolves() async {
        let store = store(today: Day(year: 2026, month: 12, day: 2))
        let first = await store.practice(.easy)
        _ = store.finish(solved(first, seconds: 300), style: .clean, appearance: .system)
        let second = await store.practice(.easy)
        #expect(second.id != first.id)
        let hinted = store.finish(solved(second, seconds: 100, hints: 2), style: .clean, appearance: .system)
        #expect(!hinted.isNewBest)
        #expect(store.best(.easy) == 300)
        let third = await store.practice(.easy)
        let fast = store.finish(solved(third, seconds: 200), style: .book, appearance: .night)
        #expect(fast.isNewBest)
        #expect(fast.previousBest == 300)
        #expect(Set(fast.earned.map(\.id)).isSuperset(of: ["best", "book", "night"]))
    }

    @Test func persistsAcrossLaunches() async {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("quod-tests-\(UUID())")
        let day = Day(year: 2026, month: 12, day: 2)
        let a = SudokuStore(root: root, today: { day })
        var game = await a.daily(day, .medium)
        game.values[game.givens.firstIndex(of: 0)!] = 5
        a.save(game)
        let b = SudokuStore(root: root, today: { day })
        #expect(b.games[game.id]?.values == game.values)
        #expect(b.status(.daily(day), .medium) != .fresh)
    }

    @Test func refreshDayUpdatesStreakAndRemoteStatsAcrossMidnight() async {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("quod-rollover-\(UUID())")
        var day = Day(year: 2026, month: 12, day: 2)
        let store = SudokuStore(root: root, today: { day })

        let easy = await store.daily(day, .easy)
        let finishedEasy = solved(easy, seconds: 165)
        let outcome = store.finish(finishedEasy, style: .clean, appearance: .system)
        #expect(store.currentStreak == 1)
        #expect(store.remoteStats.solved == 1)
        #expect(store.remoteStats.streak == 1)
        #expect(store.remoteStats.longestStreak == 1)
        #expect(store.remoteStats.best.easy == 165)

        // Guest daily solve queues locally for when the player signs in.
        let guestAccount = Account(tokens: InMemoryTokens())
        _ = await store.submitOnline(finishedEasy, record: outcome.record, using: guestAccount)
        #expect(store.pendingScores.items.count == 1)
        #expect(store.pendingScores.items[0].date == "2026-12-02")
        #expect(store.pendingScores.items[0].seconds == 165)

        // Same day: refreshDay is a no-op.
        #expect(!store.refreshDay())
        #expect(store.dayRevision == 0)

        // Next day: streak still alive at 1, revision increments.
        day = day.adding(days: 1)
        #expect(store.refreshDay())
        #expect(store.dayRevision == 1)
        #expect(store.currentStreak == 1)
        #expect(store.dailiesSolved(on: day).isEmpty)

        // Two days after solve without playing: streak drops to 0, longestStreak and solved stay 1.
        day = day.adding(days: 1)
        #expect(store.refreshDay())
        #expect(store.dayRevision == 2)
        #expect(store.currentStreak == 0)
        #expect(store.longestStreak == 1)
        #expect(store.remoteStats.streak == 0)
        #expect(store.remoteStats.longestStreak == 1)
        #expect(store.remoteStats.solved == 1)
    }
}

private final class InMemoryTokens: TokenStore, @unchecked Sendable {
    private var token: String?
    func read() -> String? { token }
    func write(_ value: String?) { token = value }
}
