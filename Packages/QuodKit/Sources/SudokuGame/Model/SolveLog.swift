import Foundation
import QuodCore
import SudokuEngine

/// Every digit of a solve in the order it went in, for replaying it afterwards.
///
/// Kept beside the records on this device, one small file per solve. It is never synced: a game
/// carried on from another device logs what arrived from there at the moment it arrived.
public struct SolveLog: Codable, Sendable, Equatable {
    /// A cell changing: a digit written, or (0) cleared.
    public struct Event: Equatable, Sendable {
        /// On the game's clock.
        public var seconds: Int
        public var cell: Int
        public var digit: Int
        /// Placed by a hint rather than the player.
        public var byHint = false

        public init(seconds: Int, cell: Int, digit: Int, byHint: Bool = false) {
            self.seconds = seconds
            self.cell = cell
            self.digit = digit
            self.byHint = byHint
        }

        /// One number per event, to keep a game's save small: seconds, then cell, hint and digit.
        var packed: Int { seconds * 2000 + cell * 20 + (byHint ? 10 : 0) + digit }

        init?(packed: Int) {
            let rest = packed % 2000
            guard packed >= 0, rest / 20 < 81 else { return nil }
            self.init(seconds: packed / 2000, cell: rest / 20, digit: rest % 10, byHint: rest % 20 >= 10)
        }
    }

    /// A solve longer than this is not logged past it. The longest real ones are a few hundred.
    static let cap = 1000

    public var id: String
    public var givens: [Int]
    public var solution: [Int]
    public var packed: [Int]

    public init(id: String, givens: [Int], solution: [Int], events: [Event]) {
        self.id = id
        self.givens = givens
        self.solution = solution
        packed = events.map(\.packed)
    }

    /// The log a finished game leaves, or nil when it has none (it was begun before logs existed).
    public init?(_ game: SavedGame) {
        guard let packed = game.log, !packed.isEmpty else { return nil }
        id = game.id
        givens = game.givens
        solution = game.solution
        self.packed = packed
    }

    public var events: [Event] { packed.compactMap(Event.init(packed:)) }
}

/// A solve told back: the board at any point in it, the order it was filled, where it slowed down.
public struct SolveStory: Sendable, Equatable {
    public let givens: [Int]
    public let solution: [Int]
    public let events: [SolveLog.Event]
    /// The board before the first event. Cells the log never mentions (written before it began) are
    /// there from the start, so the last board is always the solved one.
    public let opening: [Int]

    public init?(_ log: SolveLog) {
        guard log.givens.count == 81, log.solution.count == 81 else { return nil }
        givens = log.givens
        solution = log.solution
        let events = log.events
        self.events = events
        var last: [Int: Int] = [:]
        for event in events { last[event.cell] = event.digit }
        opening = (0..<81).map { cell in
            if log.givens[cell] != 0 { return log.givens[cell] }
            return last[cell] == nil ? log.solution[cell] : 0
        }
        guard !events.isEmpty, last.allSatisfy({ log.solution[$0.key] == $0.value }) else { return nil }
    }

    /// The board after the first `count` events.
    public func board(after count: Int) -> [Int] {
        var board = opening
        for event in events.prefix(max(0, count)) { board[event.cell] = event.digit }
        return board
    }

    /// When each cell got its final digit, 0 for the first and 1 for the last. Givens have none.
    public var order: [Double?] {
        var settled: [Int: Int] = [:]
        for (offset, event) in events.enumerated() where event.digit != 0 { settled[event.cell] = offset }
        let ranked = settled.sorted { $0.value < $1.value }.map(\.key)
        var order: [Double?] = (0..<81).map { givens[$0] == 0 ? 0 : nil }
        for (rank, cell) in ranked.enumerated() { order[cell] = Double(rank + 1) / Double(ranked.count) }
        return order
    }

    /// The longest gap between two digits going in right.
    public struct Pause: Equatable, Sendable {
        public var seconds: Int
        /// The events before it, so `board(after:)` is what the player was looking at.
        public var after: Int
        /// The digit that ended it.
        public var event: SolveLog.Event
        /// The hardest technique on the way to the next digit from there, if the techniques find one.
        public var technique: Technique?
    }

    public var longestPause: Pause? {
        var best: (seconds: Int, after: Int, event: SolveLog.Event)?
        var previous: Int?
        for (offset, event) in events.enumerated() {
            guard event.digit == solution[event.cell] else { continue }
            if let previous, event.seconds - previous > best?.seconds ?? 0 {
                best = (event.seconds - previous, offset, event)
            }
            previous = event.seconds
        }
        guard let best else { return nil }
        // Wrong digits on the board would send the techniques astray: look without them.
        let board = zip(board(after: best.after), solution).map { $0 == $1 ? $0 : 0 }
        let technique = Grader.hintSteps(board, preferredCell: best.event.cell).map(\.technique).max()
        return Pause(seconds: best.seconds, after: best.after, event: best.event, technique: technique)
    }
}
