import Foundation
import QuodCore

/// The words that go with a shared solve.
public enum SolveShare {
    /// "Daily · Dec 26 · Medium", or "Practice #7 · Hard".
    public static func title(_ record: SolveRecord) -> String {
        switch record.kind {
        case let .daily(day): "Daily · \(day.shortTitle) · \(record.difficulty.title)"
        case let .practice(n): "Practice #\(n) · \(record.difficulty.title)"
        }
    }

    /// What was good about it: nothing when there were both mistakes and hints.
    public static func merits(_ record: SolveRecord) -> [String] {
        (record.mistakes == 0 ? ["no mistakes"] : []) + (record.hints == 0 ? ["no hints"] : [])
    }

    /// `streak` is the streak it was part of, or nil when that is not worth a line.
    public static func text(_ record: SolveRecord, streak: Int?) -> String {
        var lines = ["Quod · Sudoku", title(record)]
        lines.append((["⏱ \(Clock.format(record.seconds))"] + [merits(record).joined(separator: ", ")].filter { !$0.isEmpty })
            .joined(separator: " · "))
        if record.countsForStreak, let streak, streak > 1 { lines.append("🔥 \(streak)-day streak") }
        return lines.joined(separator: "\n")
    }
}
