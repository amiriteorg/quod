import Foundation
import QuodCore
import SudokuEngine

/// A quiet achievement. Names read like margin notes, not arcade banners.
public struct Trophy: Identifiable, Sendable, Hashable {
    public var id: String
    public var name: String
    public var detail: String
    public var symbol: String
}

public enum Trophies {
    public static let all: [Trophy] = [
        Trophy(id: "first", name: "First grid", detail: "Finish any puzzle", symbol: "square.grid.3x3"),
        Trophy(id: "easy", name: "Warm up", detail: "Finish an easy puzzle", symbol: "sun.min"),
        Trophy(id: "medium", name: "Steady hand", detail: "Finish a medium puzzle", symbol: "hand.raised"),
        Trophy(id: "hard", name: "Deep water", detail: "Finish a hard puzzle", symbol: "water.waves"),
        Trophy(id: "daily", name: "Today, done", detail: "Finish a daily puzzle", symbol: "calendar"),
        Trophy(id: "trio", name: "Full set", detail: "Finish all three dailies in one day", symbol: "square.stack.3d.up"),
        Trophy(id: "streak3", name: "Three days", detail: "Reach a 3-day streak", symbol: "flame"),
        Trophy(id: "streak7", name: "A full week", detail: "Reach a 7-day streak", symbol: "flame.fill"),
        Trophy(id: "streak30", name: "A month of mornings", detail: "Reach a 30-day streak", symbol: "sunrise"),
        Trophy(id: "streak100", name: "Hundred", detail: "Reach a 100-day streak", symbol: "rosette"),
        Trophy(id: "clean", name: "Clean sheet", detail: "Finish with no mistakes and no hints", symbol: "checkmark.seal"),
        Trophy(id: "alone", name: "On your own", detail: "Finish a hard puzzle with no hints", symbol: "figure.walk"),
        Trophy(id: "ink", name: "Ink only", detail: "Finish medium or hard without notes", symbol: "pencil.slash"),
        Trophy(id: "quick", name: "Quick", detail: "Finish easy in under 3 minutes", symbol: "hare"),
        Trophy(id: "swift", name: "Swift", detail: "Finish medium in under 6 minutes", symbol: "bolt"),
        Trophy(id: "lightning", name: "Lightning", detail: "Finish hard in under 10 minutes", symbol: "bolt.fill"),
        Trophy(id: "ten", name: "Ten grids", detail: "Finish ten puzzles", symbol: "10.circle"),
        Trophy(id: "fifty", name: "Fifty grids", detail: "Finish fifty puzzles", symbol: "50.circle"),
        Trophy(id: "hundred", name: "A hundred grids", detail: "Finish a hundred puzzles", symbol: "100.circle"),
        Trophy(id: "book", name: "In the margins", detail: "Finish in the Book style", symbol: "book.closed"),
        Trophy(id: "pixel", name: "Sprite", detail: "Finish in the Pixel style", symbol: "square.grid.4x3.fill"),
        Trophy(id: "night", name: "After dark", detail: "Finish in Night mode", symbol: "moon.stars"),
        Trophy(id: "archive", name: "Time traveller", detail: "Finish a daily from an earlier day", symbol: "clock.arrow.circlepath"),
        Trophy(id: "best", name: "Personal best", detail: "Beat your best time", symbol: "stopwatch"),
    ]

    public static func trophy(_ id: String) -> Trophy? { all.first { $0.id == id } }

    public struct Context: Sendable {
        public var record: SolveRecord
        public var solveCount: Int
        public var streak: Int
        public var dailiesSolvedThatDay: Int
        public var isNewBest: Bool
    }

    /// Trophies the solve earns that are not already owned, in display order.
    public static func earned(_ c: Context, owned: Set<String>) -> [Trophy] {
        let r = c.record
        let rules: [String: Bool] = [
            "first": true,
            "easy": r.difficulty == .easy,
            "medium": r.difficulty == .medium,
            "hard": r.difficulty == .hard,
            "daily": r.kind.isDaily,
            "trio": c.dailiesSolvedThatDay >= 3,
            "streak3": c.streak >= 3,
            "streak7": c.streak >= 7,
            "streak30": c.streak >= 30,
            "streak100": c.streak >= 100,
            "clean": r.mistakes == 0 && r.hints == 0,
            "alone": r.difficulty == .hard && r.hints == 0,
            "ink": r.difficulty != .easy && !r.usedNotes && r.hints == 0,
            "quick": r.difficulty == .easy && r.seconds < 180,
            "swift": r.difficulty == .medium && r.seconds < 360,
            "lightning": r.difficulty == .hard && r.seconds < 600,
            "ten": c.solveCount >= 10,
            "fifty": c.solveCount >= 50,
            "hundred": c.solveCount >= 100,
            "book": r.style == .book,
            "pixel": r.style == .pixel,
            "night": r.appearance == .night,
            "archive": r.kind.day.map { $0 < r.solvedOn } ?? false,
            "best": c.isNewBest,
        ]
        return all.filter { rules[$0.id] == true && !owned.contains($0.id) }
    }
}
