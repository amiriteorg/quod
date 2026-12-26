import Foundation
import Testing
import QuodCore
import SudokuEngine
@testable import SudokuGame

@MainActor
@Suite struct SolveLogTests {
    private let today = Day(year: 2026, month: 12, day: 2)

    private func root() -> URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("log-\(UUID().uuidString)")
    }

    private func prefs() -> SudokuPreferences {
        let prefs = SudokuPreferences(defaults: UserDefaults(suiteName: "log-\(UUID().uuidString)")!)
        prefs.checkMistakes = true
        return prefs
    }

    private func newGame(_ difficulty: Difficulty = .easy) -> SavedGame {
        SavedGame(kind: .practice(1), puzzle: Generator.generate(seed: "log", difficulty: difficulty))
    }

    @Test func eventsSurvivePacking() {
        for event in [SolveLog.Event(seconds: 0, cell: 0, digit: 0),
                      .init(seconds: 7261, cell: 80, digit: 9, byHint: true),
                      .init(seconds: 59, cell: 41, digit: 0),
                      .init(seconds: 1, cell: 80, digit: 9)] {
            #expect(SolveLog.Event(packed: event.packed) == event)
        }
        #expect(SolveLog.Event(packed: -5) == nil)
        #expect(SolveLog.Event(packed: 81 * 20) == nil, "No such cell")
    }

    @Test func aSolveIsToldBackMoveByMove() throws {
        let root = root()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = SudokuStore(root: root, today: { today }, profile: ProfileStore(root: root))
        let session = GameSession(game: newGame(), prefs: prefs(), feedback: { _ in }, persist: { store.save($0) })
        let open = (0..<81).filter { session.game.givens[$0] == 0 }
        let solution = session.game.solution

        // A wrong digit, undone; then a hint; then the rest.
        let wrong = (1...9).first { $0 != solution[open[0]] && !session.finishedDigits.contains($0) }!
        session.select(open[0])
        session.enter(wrong)
        session.undo()
        session.requestHint()
        while session.hint != nil { session.advanceHint() }
        for cell in open where session.game.values[cell] == 0 {
            session.select(cell)
            session.enter(solution[cell])
        }
        try #require(session.isSolved)
        _ = store.finish(session.snapshot, style: .clean, appearance: .light)

        let log = try #require(store.solveLog(session.game.id))
        let story = try #require(SolveStory(log))
        #expect(story.events[0] == .init(seconds: 0, cell: open[0], digit: wrong))
        #expect(story.events[1].digit == 0, "The undo cleared it")
        #expect(story.events[2].byHint)
        #expect(!story.events[3].byHint)
        #expect(story.board(after: 0) == session.game.givens)
        #expect(story.board(after: 1)[open[0]] == wrong)
        #expect(story.board(after: story.events.count) == solution)
        let order = story.order
        #expect(order.compactMap { $0 }.count == open.count, "Every open cell has its place in the order")
        #expect(order[story.events.last!.cell] == 1)

        store.resetProgress()
        #expect(store.solveLog(session.game.id) == nil, "Starting over takes the logs too")
    }

    @Test func aGameBegunBeforeLogsStillEndsSolved() throws {
        var game = newGame()
        let open = (0..<81).filter { game.givens[$0] == 0 }
        for cell in open.dropLast(5) { game.values[cell] = game.solution[cell] }
        let session = GameSession(game: game, prefs: prefs(), feedback: { _ in }, persist: { _ in })
        for cell in open.suffix(5) {
            session.select(cell)
            session.enter(game.solution[cell])
        }
        let story = try #require(SolveLog(session.snapshot).flatMap(SolveStory.init))
        #expect(story.events.count == 5)
        #expect(story.board(after: 0)[open[0]] == game.solution[open[0]], "What came before the log is there from the start")
        #expect(story.board(after: 5) == game.solution)
    }

    @Test func theLongestPauseIsFoundAndNamed() throws {
        let game = newGame(.medium)
        var board = game.givens
        var events: [SolveLog.Event] = []
        var clock = 0
        var slow: Int?
        // Place each digit the way the grader would, and dawdle at the first that needs more than singles.
        while let step = Grader.hintSteps(board).last, let place = step.placement {
            let hard = Grader.hintSteps(board).count > 1
            clock += hard && slow == nil ? 90 : 4
            if hard && slow == nil { slow = events.count }
            events.append(.init(seconds: clock, cell: place.cell, digit: place.digit))
            board[place.cell] = place.digit
        }
        try #require(board == game.solution)
        let story = try #require(SolveStory(SolveLog(id: game.id, givens: game.givens, solution: game.solution, events: events)))
        let pause = try #require(story.longestPause)
        #expect(pause.seconds == 90)
        #expect(pause.after == slow)
        #expect(pause.technique?.difficulty == .medium)
    }

    @Test func theLogStaysOffTheServerAndOutOfTheWay() throws {
        var game = newGame()
        #expect(try !String(decoding: JSONEncoder().encode(game), as: UTF8.self).contains("\"log\""), "Nothing new in a save without one")
        game.log = [SolveLog.Event(seconds: 3, cell: 4, digit: 5).packed]
        #expect(game.syncCopy.log == nil)
        var remote = game.syncCopy
        remote.elapsed += 10
        #expect(ProgressMerge.merge(game, remote, shared: nil, preferLocal: false).log == game.log, "A merge keeps this device's")
        let older = try JSONEncoder().encode(game.syncCopy)
        #expect(try JSONDecoder().decode(SavedGame.self, from: older).log == nil)
    }
}

@Suite struct SolveShareTests {
    private func record(_ kind: PuzzleKind, mistakes: Int = 0, hints: Int = 0) -> SolveRecord {
        SolveRecord(id: "x", kind: kind, difficulty: .medium, seconds: 504, mistakes: mistakes, hints: hints, usedNotes: false,
                    solvedOn: Day(year: 2026, month: 12, day: 2), finishedAt: Date(), style: .clean, appearance: .light)
    }

    @Test func theTextSaysOnlyWhatIsTrue() {
        let daily = record(.daily(Day(year: 2026, month: 12, day: 2)))
        let lines = SolveShare.text(daily, streak: 5).split(separator: "\n").map(String.init)
        #expect(lines.count == 4)
        #expect(lines[2] == "⏱ 8:24 · no mistakes, no hints")
        #expect(lines[3] == "🔥 5-day streak")
        #expect(SolveShare.text(daily, streak: 1).split(separator: "\n").count == 3, "One day is not a streak yet")
        #expect(SolveShare.text(record(.practice(7), mistakes: 1, hints: 2), streak: 5) == "Quod · Sudoku\nPractice #7 · Medium\n⏱ 8:24")
        let archive = record(.daily(Day(year: 2026, month: 11, day: 1)))
        #expect(!SolveShare.text(archive, streak: 5).contains("streak"), "An archive solve is no part of the streak")
    }
}
