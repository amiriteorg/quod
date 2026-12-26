import Foundation
import QuodCore
import SudokuEngine

/// Where a puzzle comes from.
public enum PuzzleKind: Codable, Hashable, Sendable {
    /// One of the three shared puzzles for a calendar day.
    case daily(Day)
    /// The nth practice puzzle of a level. Unlimited.
    case practice(Int)

    public var day: Day? {
        if case let .daily(day) = self { return day }
        return nil
    }

    public var isDaily: Bool { day != nil }
}

/// The seeds that make every player's puzzles identical.
public enum PuzzleSeed {
    public static func id(_ kind: PuzzleKind, _ difficulty: Difficulty) -> String {
        switch kind {
        case let .daily(day): "daily:\(day.key):\(difficulty.rawValue)"
        case let .practice(n): "practice:\(difficulty.rawValue):\(n)"
        }
    }

    /// The medium daily keeps the original web build's seed, so it is the same grid there too.
    public static func seed(_ kind: PuzzleKind, _ difficulty: Difficulty) -> String {
        switch kind {
        case let .daily(day): difficulty == .medium ? "daily:\(day.key)" : "daily:\(day.key):\(difficulty.rawValue)"
        case let .practice(n): "practice:\(difficulty.rawValue):\(n)"
        }
    }
}

/// One cell before a move, so the move can be undone.
public struct CellSnapshot: Codable, Sendable, Equatable {
    public var index: Int
    public var value: Int
    public var notes: UInt16
    public var autoHidden: UInt16?
}

public struct Move: Codable, Sendable {
    public var cells: [CellSnapshot]
}

/// A puzzle in play, as saved on disk.
public struct SavedGame: Codable, Sendable, Identifiable {
    public var id: String
    public var kind: PuzzleKind
    public var difficulty: Difficulty
    public var givens: [Int]
    public var solution: [Int]
    /// Digits the player wrote (0 = empty). Givens are not copied here.
    public var values: [Int]
    public var notes: [UInt16]
    /// Auto-note candidates explicitly removed by the player while Auto notes is on.
    public var autoNotesHidden: [UInt16]?
    /// Marks games using live overlay auto-notes (so older saves that wrote auto-notes into `notes` can clear cleanly).
    public var autoNotesOverlay: Bool?
    public var elapsed: TimeInterval
    public var mistakes: Int
    public var hintsUsed: Int
    public var usedNotes: Bool
    public var autoNotes: Bool
    public var completed: Bool
    public var history: [Move]
    public var selected: Int?
    public var updatedAt: Date
    /// The digits so far in order, packed (see `SolveLog.Event`). Stays on this device.
    public var log: [Int]?

    public init(kind: PuzzleKind, puzzle: Puzzle) {
        id = PuzzleSeed.id(kind, puzzle.difficulty)
        self.kind = kind
        difficulty = puzzle.difficulty
        givens = puzzle.givens
        solution = puzzle.solution
        values = Array(repeating: 0, count: 81)
        notes = Array(repeating: 0, count: 81)
        autoNotesHidden = nil
        autoNotesOverlay = true
        elapsed = 0
        mistakes = 0
        hintsUsed = 0
        usedNotes = false
        autoNotes = false
        completed = false
        history = []
        // Start in the middle, where the eye lands.
        selected = puzzle.givens[40] == 0 ? 40 : puzzle.givens.firstIndex(of: 0)
        updatedAt = Date()
    }

    public func digit(at index: Int) -> Int { givens[index] != 0 ? givens[index] : values[index] }

    public func isGiven(_ index: Int) -> Bool { givens[index] != 0 }

    public func isWrong(_ index: Int) -> Bool { givens[index] == 0 && values[index] != 0 && values[index] != solution[index] }

    /// The full board as the player sees it.
    public var board: [Int] { (0..<81).map(digit(at:)) }

    public var isSolved: Bool { (0..<81).allSatisfy { digit(at: $0) == solution[$0] } }

    public var filledCount: Int { (0..<81).filter { digit(at: $0) != 0 }.count }

    /// Nothing written yet, not even a note: not worth keeping as a game in progress.
    public var isUntouched: Bool { !values.contains { $0 != 0 } && !notes.contains { $0 != 0 } }

    /// 0...1, for progress rings.
    public var progress: Double {
        let open = givens.filter { $0 == 0 }.count
        guard open > 0 else { return 1 }
        let done = (0..<81).filter { givens[$0] == 0 && values[$0] != 0 }.count
        return Double(done) / Double(open)
    }

    /// Candidates implied by the digits on the board.
    public func candidates(at index: Int) -> UInt16 {
        guard digit(at: index) == 0 else { return 0 }
        var used: UInt16 = 0
        for peer in Board.peers[index] {
            let d = digit(at: peer)
            if d != 0 { used |= Board.bit(d) }
        }
        return Board.all & ~used
    }

    /// Auto-note candidates for a cell: shown only when 2 or more legal options remain.
    public func autoCandidates(at index: Int) -> UInt16 {
        let mask = candidates(at: index)
        return mask.nonzeroBitCount >= 2 ? mask : 0
    }

    /// Notes actually shown in a cell: manual notes, plus live 2+-option auto notes when enabled.
    public func displayedNotes(at index: Int) -> UInt16 {
        guard digit(at: index) == 0 else { return 0 }
        guard autoNotes else { return notes[index] }
        let hidden = autoNotesHidden?[index] ?? 0
        return (autoCandidates(at: index) & ~hidden) | notes[index]
    }

    /// How many times each digit appears, indexed 1...9.
    public var digitCounts: [Int] {
        var counts = Array(repeating: 0, count: 10)
        for index in 0..<81 { counts[digit(at: index)] += 1 }
        return counts
    }

    /// True when the cell's digit repeats elsewhere in its row, column or box.
    public func conflicts(_ index: Int) -> Bool {
        let d = digit(at: index)
        guard d != 0 else { return false }
        return Board.peers[index].contains { digit(at: $0) == d }
    }
}

/// A finished puzzle.
public struct SolveRecord: Codable, Sendable, Identifiable {
    public var id: String
    public var kind: PuzzleKind
    public var difficulty: Difficulty
    public var seconds: TimeInterval
    public var mistakes: Int
    public var hints: Int
    public var usedNotes: Bool
    public var solvedOn: Day
    public var finishedAt: Date
    public var style: BoardStyle
    public var appearance: Appearance

    /// Only unassisted solves can set a personal best.
    public var countsForBest: Bool { hints == 0 }

    /// A daily solved on its own day counts toward the streak.
    public var countsForStreak: Bool { kind.day == solvedOn }
}
