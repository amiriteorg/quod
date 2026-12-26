import Foundation
import Testing
import QuodCore
import SudokuEngine
@testable import SudokuGame

@MainActor
@Suite struct LearnTests {
    private func root() -> URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("learn-\(UUID().uuidString)")
    }

    private func session(_ technique: Technique, _ store: LearnStore) -> LessonSession {
        LessonSession(technique: technique, store: store, feedback: { _ in })
    }

    @Test func tappingThePatternFindsItAndIsRemembered() {
        let root = root()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = LearnStore(root: root)
        let s = session(.xWing, store)
        for cell in s.lesson.answer { s.tap(cell) }
        #expect(s.phase == .found)
        #expect(store.foundCount(.xWing) == 1)
        #expect(LearnStore(root: root).isFound(s.lesson), "Kept across launches")
        #expect(session(.xWing, store).index == 1, "Coming back opens the next one")
    }

    @Test func aNearMissKeepsTheRightCells() throws {
        let root = root()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = LearnStore(root: root)
        let s = session(.nakedPair, store)
        let right = try #require(s.lesson.answer.first)
        let wrong = try #require((0..<81).first { s.lesson.board[$0] == 0 && !s.lesson.answer.contains($0) })
        s.tap(right)
        s.tap(wrong)
        #expect(s.phase == .looking)
        #expect(s.picks == [right])
        #expect(s.misses[wrong] == 1)
        #expect(s.remark?.hasPrefix("One of those") == true)
        #expect(store.totalFound == 0)
        s.tap(right)
        #expect(s.picks.isEmpty, "A second tap takes a pick back")
    }

    @Test func beingShownDoesNotCount() {
        let root = root()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = LearnStore(root: root)
        let s = session(.hiddenSingle, store)
        s.show()
        #expect(s.phase == .shown)
        #expect(store.totalFound == 0)
        s.retry()
        for cell in s.lesson.answer { s.tap(cell) }
        #expect(store.foundCount(.hiddenSingle) == 1, "It can be found on a second try")
    }

    @Test func aTechniqueIsLearnedWhenEveryPositionIsFound() {
        let root = root()
        defer { try? FileManager.default.removeItem(at: root) }
        let store = LearnStore(root: root)
        #expect(store.suggested == .nakedSingle)
        let s = session(.nakedSingle, store)
        for n in 0..<Lessons.perTechnique {
            #expect(!store.isLearned(.nakedSingle))
            for cell in s.lesson.answer { s.tap(cell) }
            if n < Lessons.perTechnique - 1, let next = s.nextIndex { s.go(to: next) }
        }
        #expect(store.isLearned(.nakedSingle))
        #expect(s.nextIndex == nil)
        #expect(store.suggested == .hiddenSingle)
    }

    @Test func filledCellsCannotBePicked() throws {
        let root = root()
        defer { try? FileManager.default.removeItem(at: root) }
        let s = session(.yWing, LearnStore(root: root))
        s.tap(try #require(s.lesson.board.firstIndex { $0 != 0 }))
        #expect(s.picks.isEmpty)
    }
}
