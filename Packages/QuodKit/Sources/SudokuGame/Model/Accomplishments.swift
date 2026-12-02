import Foundation
import QuodCore
import SudokuEngine

/// A long-running goal with three tiers. The first tier gives a sticker, the second a title,
/// the third the holo edition of the sticker.
public struct Accomplishment: Identifiable, Sendable, Hashable {
    public enum Measure: Sendable, Hashable {
        /// Higher is better; tiers are counts.
        case count
        /// Lower is better; tiers are seconds.
        case fastest
    }

    public var id: String
    public var name: String
    public var symbol: String
    public var measure: Measure
    public var tiers: [Int]
    /// "Solve %d puzzles"-style detail for a tier threshold.
    public var detail: @Sendable (Int) -> String

    public static func == (a: Accomplishment, b: Accomplishment) -> Bool { a.id == b.id }
    public func hash(into hasher: inout Hasher) { hasher.combine(id) }

    /// The rewards for reaching a tier (1-based).
    public func rewards(tier: Int) -> (stickers: [String], titles: [String]) {
        switch tier {
        case 1: ([id], [])
        case 2: ([], [id])
        case 3: (["\(id)-holo"], [])
        default: ([], [])
        }
    }

    /// Tiers reached for a measured value (nil value means nothing yet).
    public func tier(for value: Int?) -> Int {
        guard let value else { return 0 }
        switch measure {
        case .count: return tiers.filter { value >= $0 }.count
        case .fastest: return tiers.filter { value <= $0 }.count
        }
    }
}

/// Everything measured for accomplishments, computed from finished solves.
public struct SolveSummary: Sendable, Equatable {
    public var total = 0
    public var unassisted = 0
    public var perfect = 0
    public var hard = 0
    public var bestEasy: Int?
    public var archive = 0
    public var fullDays = 0
    public var night = 0
    public var inkOnly = 0
    public var longestStreak = 0

    public init(records: [SolveRecord], longestStreak: Int) {
        self.longestStreak = longestStreak
        total = records.count
        var dailies: [Day: Set<Difficulty>] = [:]
        for r in records {
            if r.hints == 0 { unassisted += 1 }
            if r.hints == 0 && r.mistakes == 0 { perfect += 1 }
            if r.difficulty == .hard { hard += 1 }
            if r.difficulty == .easy && r.hints == 0 { bestEasy = min(bestEasy ?? .max, Int(r.seconds)) }
            if let day = r.kind.day {
                if day < r.solvedOn { archive += 1 }
                dailies[day, default: []].insert(r.difficulty)
            }
            if r.appearance == .night { night += 1 }
            if r.difficulty != .easy && !r.usedNotes && r.hints == 0 { inkOnly += 1 }
        }
        fullDays = dailies.values.filter { $0.count == 3 }.count
    }
}

public enum Accomplishments {
    public static let all: [Accomplishment] = [
        .init(id: "solver", name: "Solver", symbol: "checkmark.seal", measure: .count, tiers: [10, 50, 250],
              detail: { "Solve \($0) puzzles" }),
        .init(id: "habit", name: "Habit", symbol: "flame", measure: .count, tiers: [3, 7, 30],
              detail: { "Reach a \($0)-day streak" }),
        .init(id: "purist", name: "Purist", symbol: "lightbulb.slash", measure: .count, tiers: [5, 25, 100],
              detail: { "\($0) solves with no hints" }),
        .init(id: "clean", name: "Clean Hands", symbol: "sparkles", measure: .count, tiers: [5, 25, 100],
              detail: { "\($0) solves with no hints or mistakes" }),
        .init(id: "deep", name: "Deep Water", symbol: "fish", measure: .count, tiers: [1, 10, 50],
              detail: { $0 == 1 ? "Solve a hard puzzle" : "Solve \($0) hard puzzles" }),
        .init(id: "quick", name: "Quickdraw", symbol: "hare", measure: .fastest, tiers: [300, 180, 90],
              detail: { "Easy in under \(Clock.format(TimeInterval($0)))" }),
        .init(id: "traveller", name: "Time Traveller", symbol: "clock.arrow.circlepath", measure: .count, tiers: [1, 10, 50],
              detail: { $0 == 1 ? "Solve a daily from an earlier day" : "Solve \($0) earlier dailies" }),
        .init(id: "completionist", name: "Full Set", symbol: "square.stack.3d.up", measure: .count, tiers: [1, 7, 30],
              detail: { $0 == 1 ? "All three dailies in one day" : "All three dailies on \($0) days" }),
        .init(id: "owl", name: "Night Owl", symbol: "moon.stars", measure: .count, tiers: [1, 10, 50],
              detail: { $0 == 1 ? "Solve in Night mode" : "\($0) solves in Night mode" }),
        .init(id: "ink", name: "Inkslinger", symbol: "signature", measure: .count, tiers: [1, 10, 25],
              detail: { "\($0) medium or hard \($0 == 1 ? "solve" : "solves") with no notes" }),
    ]

    public static func value(_ a: Accomplishment, in s: SolveSummary) -> Int? {
        switch a.id {
        case "solver": s.total
        case "habit": s.longestStreak
        case "purist": s.unassisted
        case "clean": s.perfect
        case "deep": s.hard
        case "quick": s.bestEasy
        case "traveller": s.archive
        case "completionist": s.fullDays
        case "owl": s.night
        case "ink": s.inkOnly
        default: nil
        }
    }

    public struct LevelUp: Sendable, Hashable {
        public var accomplishment: Accomplishment
        public var tier: Int
    }

    /// Tiers newly reached between two summaries.
    public static func levelUps(from before: SolveSummary, to after: SolveSummary) -> [LevelUp] {
        all.flatMap { a -> [LevelUp] in
            let old = a.tier(for: value(a, in: before)), new = a.tier(for: value(a, in: after))
            return new > old ? ((old + 1)...new).map { LevelUp(accomplishment: a, tier: $0) } : []
        }
    }

    /// Every reward owed for the tiers reached so far.
    public static func rewards(for summary: SolveSummary) -> (stickers: [String], titles: [String]) {
        var stickers: [String] = [], titles: [String] = []
        for a in all {
            let reached = a.tier(for: value(a, in: summary))
            guard reached > 0 else { continue }
            for tier in 1...reached {
                let r = a.rewards(tier: tier)
                stickers += r.stickers
                titles += r.titles
            }
        }
        return (stickers, titles)
    }
}
