import Foundation
import Observation
import QuodCore
import SudokuEngine

/// Which lesson positions the player has found, kept on this device.
@MainActor
@Observable
public final class LearnStore {
    public static let shared = LearnStore(root: LaunchOptions.storageRoot)

    /// Technique raw value → the indexes of its positions found without being shown.
    public private(set) var found: [String: Set<Int>]
    @ObservationIgnored private let file: JSONStore<[String: Set<Int>]>

    public init(root: URL? = nil) {
        file = JSONStore(namespace: "sudoku", name: "learn", root: root)
        found = file.load() ?? [:]
    }

    public func foundCount(_ technique: Technique) -> Int { found[technique.rawValue]?.count ?? 0 }
    public var totalFound: Int { Technique.allCases.reduce(0) { $0 + foundCount($1) } }
    public static let total = Technique.allCases.count * Lessons.perTechnique

    public func isFound(_ lesson: Lesson) -> Bool { found[lesson.technique.rawValue]?.contains(lesson.index) ?? false }
    public func isLearned(_ technique: Technique) -> Bool { foundCount(technique) >= Lessons.perTechnique }

    public func markFound(_ lesson: Lesson) {
        guard found[lesson.technique.rawValue, default: []].insert(lesson.index).inserted else { return }
        file.save(found)
    }

    /// The technique to suggest: the first, in the grader's order, with positions left to find.
    public var suggested: Technique? { Technique.allCases.first { !isLearned($0) } }

    /// The lesson to open a technique on: its first position not found yet, or the first of all.
    public func startIndex(_ technique: Technique) -> Int {
        (0..<Lessons.perTechnique).first { !(found[technique.rawValue]?.contains($0) ?? false) } ?? 0
    }
}

/// One technique's positions, one at a time: tap the cells of the pattern, then see why it works.
@MainActor
@Observable
public final class LessonSession {
    public enum Phase: Equatable, Sendable { case looking, found, shown }

    public let technique: Technique
    public let lessons: [Lesson]
    public private(set) var index: Int
    public private(set) var picks: Set<Int> = []
    public private(set) var phase = Phase.looking
    /// What to say under the board while looking: how the last try went, or a nudge asked for.
    public private(set) var remark: String?
    /// A digit whose notes stand out on the board. Most patterns are found one digit at a time.
    public private(set) var lens: Int?
    /// Bumped to shake the cells that were wrong.
    public private(set) var misses: [Int: Int] = [:]

    @ObservationIgnored private let store: LearnStore
    @ObservationIgnored private let feedback: (Haptics.Event) -> Void

    public init(technique: Technique, store: LearnStore = .shared,
                feedback: @escaping (Haptics.Event) -> Void = { Haptics.shared.play($0) }) {
        self.technique = technique
        self.store = store
        self.feedback = feedback
        lessons = Lessons.lessons(technique)
        index = store.startIndex(technique)
    }

    public var lesson: Lesson { lessons[index] }

    /// Singles are found by scanning the digits, so notes would give them away.
    public var showsNotes: Bool { technique.difficulty != .easy }

    public var isLast: Bool { index == lessons.count - 1 }

    public func tap(_ cell: Int) {
        guard phase == .looking else { return }
        guard lesson.board[cell] == 0 else { feedback(.deny); return }
        if picks.remove(cell) != nil { feedback(.tick); return }
        picks.insert(cell)
        guard picks.count >= lesson.answer.count else { feedback(.tick); return }
        check()
    }

    private func check() {
        let right = picks.intersection(lesson.answer)
        if right.count == lesson.answer.count {
            phase = .found
            remark = nil
            lens = nil
            store.markFound(lesson)
            feedback(.unitComplete)
            return
        }
        for cell in picks.subtracting(right) { misses[cell, default: 0] += 1 }
        remark = switch (right.count, lesson.answer.count) {
        case (_, 1): "Not that one. Try another."
        case (0, _): "None of those. Try again."
        case (1, 2): "One of those belongs. The other doesn’t."
        case (1, _): "One of those belongs. The rest don’t."
        default: "\(right.count) of those belong. The rest don’t."
        }
        // The right cells stay picked, so a near miss is a step forward.
        picks = right
        feedback(.mistake)
    }

    public func toggleLens(_ digit: Int) {
        guard phase == .looking else { return }
        lens = lens == digit ? nil : digit
        feedback(.tick)
    }

    public func nudge() {
        guard phase == .looking else { return }
        remark = lesson.step.nudge
        feedback(.press)
    }

    /// Give up the answer. It explains the position but does not count as found.
    public func show() {
        guard phase == .looking else { return }
        phase = .shown
        picks = []
        lens = nil
        remark = nil
        feedback(.press)
    }

    public func go(to next: Int) {
        guard lessons.indices.contains(next) else { return }
        index = next
        picks = []
        phase = .looking
        remark = nil
        lens = nil
        misses = [:]
        feedback(.tick)
    }

    public func retry() { go(to: index) }

    /// The next position to try after this one: the next not found yet, else simply the next. Nil when
    /// the technique is done.
    public var nextIndex: Int? {
        let order = lessons.indices.map { (index + 1 + $0) % lessons.count }.dropLast()
        return order.first { !store.isFound(lessons[$0]) }
    }
}
