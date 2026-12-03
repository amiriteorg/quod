import Foundation
import Testing
import QuodCore
import SudokuEngine
@testable import SudokuGame

@MainActor
private final class Haptic {
    var events: [Haptics.Event] = []
}

@MainActor
private func makeSession(seed: String = "note-shortcut") -> (GameSession, Haptic) {
    let haptic = Haptic()
    let puzzle = Generator.generate(seed: seed, difficulty: .easy)
    let prefs = SudokuPreferences(defaults: UserDefaults(suiteName: "test-\(UUID())")!)
    let session = GameSession(game: SavedGame(kind: .practice(1), puzzle: puzzle), prefs: prefs,
                              feedback: { haptic.events.append($0) }, persist: { _ in })
    return (session, haptic)
}

/// A long press on a number key toggles that pencil mark without leaving pen mode.
@MainActor
@Suite struct NoteShortcutTests {
    @Test func togglesTheNoteAndKeepsPenMode() throws {
        let (session, haptic) = makeSession()
        let cell = try #require((0..<81).first { session.game.givens[$0] == 0 })
        session.select(cell)
        #expect(session.mode == .pen)

        session.toggleNote(4)
        #expect(session.game.notes[cell] == Board.bit(4))
        #expect(session.game.values[cell] == 0, "A note, not a digit")
        #expect(session.mode == .pen)
        #expect(session.game.usedNotes)
        #expect(haptic.events.last == .note)

        session.toggleNote(7)
        #expect(session.game.notes[cell] == Board.bit(4) | Board.bit(7))
        session.toggleNote(4)
        #expect(session.game.notes[cell] == Board.bit(7))
        #expect(session.mode == .pen)
    }

    @Test func undoTakesTheNoteBack() throws {
        let (session, _) = makeSession()
        let cell = try #require((0..<81).first { session.game.givens[$0] == 0 })
        session.select(cell)
        session.toggleNote(2)
        session.undo()
        #expect(session.game.notes[cell] == 0)
    }

    @Test func refusesGivensAndFilledCells() throws {
        let (session, haptic) = makeSession()
        let given = try #require((0..<81).first { session.game.givens[$0] != 0 })
        session.select(given)
        haptic.events = []
        session.toggleNote(1)
        #expect(session.game.notes[given] == 0)
        #expect(haptic.events == [.deny])

        let open = try #require((0..<81).first { session.game.givens[$0] == 0 })
        session.select(open)
        session.enter(session.game.solution[open])
        haptic.events = []
        session.toggleNote(1)
        #expect(session.game.notes[open] == 0)
        #expect(haptic.events == [.deny])
    }

    @Test func doesNothingWithoutASelectionOrWhilePaused() throws {
        let (session, haptic) = makeSession()
        session.select(nil)
        haptic.events = []
        session.toggleNote(5)
        #expect(session.game.notes.allSatisfy { $0 == 0 })
        #expect(haptic.events.isEmpty)

        let cell = try #require((0..<81).first { session.game.givens[$0] == 0 })
        session.select(cell)
        session.togglePause()
        haptic.events = []
        session.toggleNote(5)
        #expect(session.game.notes[cell] == 0)
        #expect(haptic.events.isEmpty)
    }

    @Test func ignoresDigitsOffThePad() throws {
        let (session, _) = makeSession()
        let cell = try #require((0..<81).first { session.game.givens[$0] == 0 })
        session.select(cell)
        session.toggleNote(0)
        session.toggleNote(10)
        #expect(session.game.notes[cell] == 0)
    }

    @Test func inPencilModeItMatchesATap() throws {
        let (session, _) = makeSession()
        let cell = try #require((0..<81).first { session.game.givens[$0] == 0 })
        session.select(cell)
        session.mode = .pencil
        session.toggleNote(3)
        #expect(session.game.notes[cell] == Board.bit(3))
        session.enter(3)
        #expect(session.game.notes[cell] == 0)
        #expect(session.mode == .pencil)
    }
}
