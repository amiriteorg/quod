import Foundation
import Testing
import QuodCore
import SudokuEngine
@testable import SudokuGame

private let today = Day(year: 2026, month: 12, day: 3)
private let start = Date(timeIntervalSince1970: 1_800_000_000)

/// A finished puzzle; a larger `order` finished later.
private func solve(_ difficulty: Difficulty, _ kind: PuzzleKind, seconds: TimeInterval, hints: Int = 0, mistakes: Int = 0,
                   order: Int) -> SolveRecord {
    SolveRecord(id: PuzzleSeed.id(kind, difficulty), kind: kind, difficulty: difficulty, seconds: seconds,
                mistakes: mistakes, hints: hints, usedNotes: false, solvedOn: kind.day ?? today,
                finishedAt: start.addingTimeInterval(TimeInterval(order) * 3600), style: .clean, appearance: .system)
}

private let records: [SolveRecord] = [
    solve(.easy, .daily(today.adding(days: -2)), seconds: 300, order: 1),
    solve(.easy, .practice(1), seconds: 200, hints: 2, order: 2),
    solve(.medium, .daily(today.adding(days: -1)), seconds: 900, order: 3),
    solve(.easy, .practice(2), seconds: 240, mistakes: 1, order: 4),
    solve(.easy, .daily(today), seconds: 180, order: 5),
]

@Suite struct HistoryTests {
    @Test func aLevelsSolvesNewestFirst() {
        let easy = SolveHistory.solves(records, level: .easy)
        #expect(easy.map(\.seconds) == [180, 240, 200, 300])
        #expect(SolveHistory.solves(records, level: .medium).map(\.seconds) == [900])
        #expect(SolveHistory.solves(records, level: .hard).isEmpty)
    }

    @Test func filtersByDailyOrPractice() {
        #expect(SolveHistory.solves(records, level: .easy, source: .daily).map(\.seconds) == [180, 300])
        #expect(SolveHistory.solves(records, level: .easy, source: .practice).map(\.seconds) == [240, 200])
    }

    @Test func averagesLeaveOutHintedSolvesLikeBests() {
        // 300, 240 and 180 count; the 200 with hints does not.
        #expect(SolveHistory.average(records, level: .easy) == 240)
        #expect(SolveHistory.best(records, level: .easy) == 180, "The faster hinted 200 is not a best either")
        #expect(SolveHistory.average(records, level: .easy, source: .practice) == 240)
        #expect(SolveHistory.average(records, level: .easy, source: .daily) == 240)
        #expect(SolveHistory.average(records, level: .hard) == nil)
    }

    @Test func onlyHintedSolvesHaveNoAverage() {
        let hinted = [solve(.hard, .practice(1), seconds: 1000, hints: 1, order: 1)]
        #expect(SolveHistory.average(hinted, level: .hard) == nil)
        #expect(SolveHistory.best(hinted, level: .hard) == nil)
        #expect(SolveHistory.solves(hinted, level: .hard).count == 1, "It still shows in the history")
    }

    @Test func trendRunsOldestToNewestAndMarksHints() {
        let points = SolveHistory.trend(records, level: .easy)
        #expect(points.map(\.seconds) == [300, 200, 240, 180])
        #expect(points.map(\.ordinal) == [1, 2, 3, 4])
        #expect(points.map(\.assisted) == [false, true, false, false])
    }

    @Test func trendKeepsTheMostRecent() {
        let many = (1...40).map { solve(.medium, .practice($0), seconds: TimeInterval(600 + $0), order: $0) }
        let points = SolveHistory.trend(many, level: .medium, limit: 30)
        #expect(points.count == 30)
        #expect(points.first?.seconds == 611, "Solves 11 to 40")
        #expect(points.last?.seconds == 640)
        #expect(SolveHistory.trend(many, level: .medium, limit: 0).isEmpty)
    }

    @MainActor
    @Test func theStoreAndMeUseTheSameUnassistedAverage() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("quod-history-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: root) }
        JSONStore<[SolveRecord]>(namespace: "sudoku", name: "records", root: root).save(records)

        let store = SudokuStore(root: root, today: { today }, profile: ProfileStore(root: root.appendingPathComponent("profile")))

        #expect(store.average(.easy) == 240)
        #expect(store.best(.easy) == 180)
        #expect(store.solvedCount(.easy) == 4, "Solved counts every solve, hinted or not")
        #expect(store.history(.easy, source: .practice).map(\.seconds) == [240, 200])
    }
}

@Suite struct PlayYearTests {
    private var calendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Europe/Oslo")!
        calendar.firstWeekday = 2
        return calendar
    }

    @Test func itEndsOnTodayAndStartsOnTheFirstWeekday() throws {
        // Thursday 3 December 2026.
        let year = PlayYear([], ending: today, calendar: calendar)
        #expect(year.weeks.count == 53)
        #expect(year.weeks.allSatisfy { $0.count == 7 })
        #expect(year.weeks.last?.compactMap { $0 }.map(\.key) == ["2026-11-30", "2026-12-01", "2026-12-02", "2026-12-03"])
        let first = try #require(year.weeks[0][0])
        #expect(first.key == "2025-12-01")
        // Every day once and in order, across both changes to and from summer time.
        let days = year.weeks.flatMap { $0 }.compactMap { $0 }
        #expect(days.count == Set(days).count)
        #expect(zip(days, days.dropFirst()).allSatisfy { $0.days(until: $1, calendar: calendar) == 1 })
    }

    @Test func aSundayStartPutsTodayElsewhereInItsWeek() {
        var calendar = calendar
        calendar.firstWeekday = 1
        let year = PlayYear([], ending: today, calendar: calendar)
        #expect(year.weeks.last?.compactMap { $0 }.map(\.key) == ["2026-11-29", "2026-11-30", "2026-12-01", "2026-12-02", "2026-12-03"])
    }

    @Test func aSolveCountsOnTheDayItWasMade() {
        var late = solve(.hard, .daily(today.adding(days: -40)), seconds: 1000, order: 6)
        late.solvedOn = today
        var old = solve(.easy, .practice(9), seconds: 50, order: 0)
        old.solvedOn = today.adding(days: -400)
        let year = PlayYear(records + [late, old], ending: today, calendar: calendar)
        // The two practice puzzles, the easy daily and the archive one.
        #expect(year.days[today] == .init(solved: 4, seconds: 200 + 240 + 180 + 1000))
        #expect(year.days[today.adding(days: -40)] == nil, "An archive puzzle belongs to the day it was solved")
        #expect(year.solved == 6, "The one from over a year ago is left out")
        #expect(year.seconds == 300 + 900 + 200 + 240 + 180 + 1000)
    }
}
