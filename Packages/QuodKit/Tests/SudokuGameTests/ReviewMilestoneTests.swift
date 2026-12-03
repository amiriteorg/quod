import Foundation
import Testing
import QuodCore
import SudokuEngine
@testable import SudokuGame

/// When Quod may ask for a rating.
@Suite struct ReviewMilestoneTests {
    private let first = Day(year: 2026, month: 12, day: 1)

    private func daily(_ day: Day, _ level: Difficulty, hints: Int = 0) -> SolveRecord {
        SolveRecord(id: PuzzleSeed.id(.daily(day), level), kind: .daily(day), difficulty: level, seconds: 300,
                    mistakes: 2, hints: hints, usedNotes: true, solvedOn: day, finishedAt: Date(),
                    style: .clean, appearance: .system)
    }

    private func fullSet(_ day: Day, hintOn: Difficulty? = nil) -> [SolveRecord] {
        Difficulty.allCases.map { daily(day, $0, hints: $0 == hintOn ? 1 : 0) }
    }

    @Test func countsDaysWithAllThreeSolvedWithoutHints() {
        var records = fullSet(first) + fullSet(first.adding(days: 1))
        #expect(ReviewMilestone.cleanFullSets(records) == 2)

        records += fullSet(first.adding(days: 2), hintOn: .hard)
        #expect(ReviewMilestone.cleanFullSets(records) == 2, "One hint spoils the set")

        records += [daily(first.adding(days: 3), .easy), daily(first.adding(days: 3), .medium)]
        #expect(ReviewMilestone.cleanFullSets(records) == 2, "Two of three is not a set")

        records.append(SolveRecord(id: "practice:hard:1", kind: .practice(1), difficulty: .hard, seconds: 900, mistakes: 0,
                                   hints: 0, usedNotes: true, solvedOn: first.adding(days: 3), finishedAt: Date(),
                                   style: .clean, appearance: .system))
        #expect(ReviewMilestone.cleanFullSets(records) == 2, "Practice does not complete a daily set")

        records.append(daily(first.adding(days: 3), .hard))
        #expect(ReviewMilestone.cleanFullSets(records) == 3)
    }

    @Test func asksOnTheThirdCleanSet() {
        #expect(ReviewMilestone.shouldAsk(setsBefore: 2, setsAfter: 3, askedVersion: nil, currentVersion: "1.1.0"))
    }

    @Test func neverBeforeTheThird() {
        #expect(!ReviewMilestone.shouldAsk(setsBefore: 0, setsAfter: 1, askedVersion: nil, currentVersion: "1.1.0"))
        #expect(!ReviewMilestone.shouldAsk(setsBefore: 1, setsAfter: 2, askedVersion: nil, currentVersion: "1.1.0"))
    }

    @Test func onlyRightAfterASetIsCompleted() {
        #expect(!ReviewMilestone.shouldAsk(setsBefore: 3, setsAfter: 3, askedVersion: nil, currentVersion: "1.1.0"),
                "A solve that finished no set (or a hinted one) asks nothing")
        #expect(!ReviewMilestone.shouldAsk(setsBefore: 5, setsAfter: 0, askedVersion: nil, currentVersion: "1.1.0"),
                "Resetting progress asks nothing")
    }

    @Test func atMostOncePerVersion() {
        #expect(!ReviewMilestone.shouldAsk(setsBefore: 2, setsAfter: 3, askedVersion: "1.1.0", currentVersion: "1.1.0"))
        #expect(!ReviewMilestone.shouldAsk(setsBefore: 6, setsAfter: 7, askedVersion: "1.1.0", currentVersion: "1.1.0"))
        #expect(ReviewMilestone.shouldAsk(setsBefore: 6, setsAfter: 7, askedVersion: "1.1.0", currentVersion: "1.2.0"),
                "A new version may ask once, at the next clean set")
    }
}
