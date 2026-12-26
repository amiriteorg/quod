import Foundation
import QuodCore
import SudokuEngine

/// Which solves a history view counts.
public enum HistorySource: String, CaseIterable, Identifiable, Sendable {
    case all, daily, practice

    public var id: String { rawValue }

    public var name: String {
        switch self {
        case .all: "All"
        case .daily: "Daily"
        case .practice: "Practice"
        }
    }

    func includes(_ kind: PuzzleKind) -> Bool {
        switch self {
        case .all: true
        case .daily: kind.isDaily
        case .practice: !kind.isDaily
        }
    }
}

/// Questions about past solves, answered from the records alone. Pure, so the Me tab, the History
/// screen and the tests all agree.
public enum SolveHistory {
    /// A level's solves from one source, newest first.
    public static func solves(_ records: [SolveRecord], level: Difficulty, source: HistorySource = .all) -> [SolveRecord] {
        records
            .filter { $0.difficulty == level && source.includes($0.kind) }
            .sorted { $0.finishedAt > $1.finishedAt }
    }

    /// Mean time of the unassisted solves. Solves with hints are left out, as they are from bests,
    /// so a hinted crawl never drags the number around. Nil when there is nothing to average.
    public static func average(_ records: [SolveRecord], level: Difficulty, source: HistorySource = .all) -> TimeInterval? {
        let times = records.filter { $0.difficulty == level && $0.countsForBest && source.includes($0.kind) }.map(\.seconds)
        guard !times.isEmpty else { return nil }
        return times.reduce(0, +) / Double(times.count)
    }

    /// Fastest unassisted time, as `SudokuStore.best` reports it, for one source.
    public static func best(_ records: [SolveRecord], level: Difficulty, source: HistorySource = .all) -> TimeInterval? {
        records.filter { $0.difficulty == level && $0.countsForBest && source.includes($0.kind) }.map(\.seconds).min()
    }

    /// One point on the trend chart.
    public struct TrendPoint: Identifiable, Equatable, Sendable {
        /// 1 for the oldest solve shown.
        public var ordinal: Int
        public var id: String
        public var seconds: TimeInterval
        public var assisted: Bool
        public var finishedAt: Date
    }

    /// The most recent `limit` solves, oldest first, for a left-to-right chart.
    public static func trend(_ records: [SolveRecord], level: Difficulty, source: HistorySource = .all, limit: Int = 30) -> [TrendPoint] {
        let recent = solves(records, level: level, source: source).prefix(max(0, limit)).reversed()
        return recent.enumerated().map { offset, record in
            TrendPoint(ordinal: offset + 1, id: record.id, seconds: record.seconds,
                       assisted: !record.countsForBest, finishedAt: record.finishedAt)
        }
    }
}

/// A year of play, a square a day: what was solved on each, whatever puzzle it was.
public struct PlayYear: Equatable, Sendable {
    public struct Tally: Equatable, Sendable {
        public var solved = 0
        public var seconds: TimeInterval = 0
    }

    /// Fifty-three weeks, oldest first, each from the locale's first weekday; the last one holds
    /// today, and its days still to come are nil.
    public let weeks: [[Day?]]
    /// Only the days in `weeks` with something solved.
    public let days: [Day: Tally]

    public init(_ records: [SolveRecord], ending today: Day, calendar: Calendar = .current) {
        let weekday = calendar.component(.weekday, from: today.date(calendar: calendar))
        let sinceWeekStart = (weekday - calendar.firstWeekday + 7) % 7
        let first = today.adding(days: -(52 * 7 + sinceWeekStart), calendar: calendar)
        weeks = (0..<53).map { week in
            (0..<7).map { offset in
                let day = first.adding(days: week * 7 + offset, calendar: calendar)
                return day > today ? nil : day
            }
        }
        days = records.reduce(into: [:]) { days, record in
            guard record.solvedOn >= first, record.solvedOn <= today else { return }
            days[record.solvedOn, default: Tally()].solved += 1
            days[record.solvedOn, default: Tally()].seconds += record.seconds
        }
    }

    public var solved: Int { days.values.reduce(0) { $0 + $1.solved } }
    public var seconds: TimeInterval { days.values.reduce(0) { $0 + $1.seconds } }
}

public extension SudokuStore {
    /// A level's solves from one source, newest first.
    func history(_ level: Difficulty, source: HistorySource = .all) -> [SolveRecord] {
        SolveHistory.solves(records, level: level, source: source)
    }
}
