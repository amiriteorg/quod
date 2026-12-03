import Foundation
import SwiftUI
import Testing
import QuodCore
import SudokuEngine
@testable import SudokuGame

@MainActor
private func makeSession(seed: String = "keyboard") -> GameSession {
    let game = SavedGame(kind: .practice(1), puzzle: Generator.generate(seed: seed, difficulty: .easy))
    let prefs = SudokuPreferences(defaults: UserDefaults(suiteName: "test-\(UUID())")!)
    return GameSession(game: game, prefs: prefs, feedback: { _ in }, persist: { _ in })
}

private func map(_ key: KeyEquivalent, _ characters: String? = nil, _ modifiers: EventModifiers = []) -> PlayAction? {
    PlayKeys.action(key: key, characters: characters ?? String(key.character), modifiers: modifiers)
}

@Suite struct PlayKeysTests {
    @Test func digitsFromTheMainRowAndTheKeypad() {
        for digit in 1...9 {
            #expect(map(KeyEquivalent(Character("\(digit)"))) == .enter(digit))
            #expect(map(KeyEquivalent(Character("\(digit)")), nil, .numericPad) == .enter(digit))
        }
        #expect(map("0") == nil)
    }

    @Test func shiftOrOptionWithADigitIsANote() {
        #expect(map("4", "4", .shift) == .note(4))
        #expect(map("4", "4", .option) == .note(4))
        // The key carries the digit even when the characters are the shifted or optioned symbol.
        #expect(map("4", "$", .shift) == .note(4))
        #expect(map("4", "¢", .option) == .note(4))
        #expect(map("7", "7", [.shift, .numericPad]) == .note(7))
    }

    @Test func aLayoutThatShiftsForDigitsStillWritesThem() {
        // AZERTY: the top-row key is "&" and Shift types "1". That is a digit, not a note.
        #expect(map("&", "1", .shift) == .enter(1))
        #expect(map("é", "2", .shift) == .enter(2))
        // Unshifted, the same key types its symbol, which is not a digit.
        #expect(map("&", "&") == nil)
    }

    @Test func arrowsMove() {
        #expect(map(.upArrow, nil, .numericPad) == .move(rows: -1, cols: 0))
        #expect(map(.downArrow) == .move(rows: 1, cols: 0))
        #expect(map(.leftArrow) == .move(rows: 0, cols: -1))
        #expect(map(.rightArrow, nil, .function) == .move(rows: 0, cols: 1))
    }

    @Test func editingKeys() {
        #expect(map(.delete) == .erase)
        #expect(map(.deleteForward) == .erase)
        // UIKit (iPhone, iPad, Mac Catalyst) delivers Forward Delete as U+007F, not SwiftUI's U+F728.
        #expect(map("\u{7F}") == .erase)
        #expect(map("z", "z", .command) == .undo)
        #expect(map("z", "Z", [.command, .shift]) == .redo)
        #expect(map("u") == .undo)
        #expect(map("z") == .undo)
    }

    @Test func tabWalksEmptyCells() {
        #expect(map(.tab) == .nextEmpty)
        #expect(map(.tab, nil, .shift) == .previousEmpty)
        #expect(map("\u{19}") == .previousEmpty)
    }

    @Test func modesHintsAndPause() {
        #expect(map("n") == .toggleNotesMode)
        #expect(map("N", "N", .shift) == .toggleNotesMode)
        #expect(map("h") == .hint)
        #expect(map(.space) == .togglePause)
        #expect(map(.return) == .advanceHint)
        #expect(map("\u{3}", nil, .numericPad) == .advanceHint)
        #expect(map(.escape) == .dismissHint)
    }

    @Test func leavesSystemShortcutsAlone() {
        #expect(map("n", "n", .command) == nil)
        #expect(map("h", "h", .command) == nil)
        #expect(map("1", "1", .command) == nil)
        #expect(map("z", "z", .control) == nil)
        #expect(map("5", "5", .control) == nil)
        #expect(map("q") == nil)
    }
}

@MainActor
@Suite struct KeyboardSessionTests {
    @Test func tabFindsTheNextAndPreviousEmptyCell() throws {
        let session = makeSession()
        let empties = (0..<81).filter { session.game.digit(at: $0) == 0 }
        try #require(empties.count > 2)
        // From no selection: the first empty cell, or the last going back.
        session.select(nil)
        #expect(session.emptyCell(forward: true) == empties.first)
        #expect(session.emptyCell(forward: false) == empties.last)
        session.select(empties[0])
        session.perform(.nextEmpty)
        #expect(session.selected == empties[1])
        session.perform(.previousEmpty)
        #expect(session.selected == empties[0])
        // Wraps around both ends.
        session.perform(.previousEmpty)
        #expect(session.selected == empties.last)
        session.perform(.nextEmpty)
        #expect(session.selected == empties[0])
    }

    @Test func tabSkipsFilledCellsAndGivens() throws {
        let session = makeSession()
        let empties = (0..<81).filter { session.game.digit(at: $0) == 0 }
        session.select(empties[1])
        session.enter(session.game.solution[empties[1]])
        session.select(empties[0])
        session.perform(.nextEmpty)
        #expect(session.selected == empties[2])
        #expect(session.emptyCell(forward: true).map { session.game.digit(at: $0) } == 0)
    }

    @Test func noEmptyCellLeavesTheSelection() throws {
        let session = makeSession()
        let empties = (0..<81).filter { session.game.digit(at: $0) == 0 }
        // Fill all but one, then that one is its own next and previous.
        for cell in empties.dropLast() {
            session.select(cell)
            session.enter(session.game.solution[cell])
        }
        let last = try #require(empties.last)
        session.select(last)
        #expect(session.emptyCell(forward: true) == last)
        #expect(session.emptyCell(forward: false) == last)
    }

    @Test func noteTogglesWithoutChangingMode() throws {
        let session = makeSession()
        let cell = try #require((0..<81).first { session.game.digit(at: $0) == 0 })
        session.select(cell)
        session.perform(.note(3))
        #expect(session.mode == .pen)
        #expect(session.game.notes[cell] & Board.bit(3) != 0)
        session.perform(.note(3))
        #expect(session.game.notes[cell] & Board.bit(3) == 0)
        // In notes mode a plain digit is a note too.
        session.perform(.toggleNotesMode)
        session.perform(.enter(5))
        #expect(session.game.notes[cell] & Board.bit(5) != 0)
        #expect(session.game.values[cell] == 0)
    }

    @Test func redoPutsBackWhatUndoTookAway() throws {
        let session = makeSession()
        let empties = (0..<81).filter { session.game.digit(at: $0) == 0 }
        let a = empties[0], b = empties[1]
        session.select(a)
        session.enter(session.game.solution[a])
        session.select(b)
        session.perform(.note(2))
        #expect(!session.canRedo)

        session.perform(.undo)
        session.perform(.undo)
        #expect(session.game.values[a] == 0 && session.game.notes[b] == 0)
        #expect(session.canRedo)

        session.perform(.redo)
        #expect(session.game.values[a] == session.game.solution[a])
        #expect(session.selected == a)
        session.perform(.redo)
        #expect(session.game.notes[b] & Board.bit(2) != 0)
        #expect(!session.canRedo)

        // And undo works again after a redo.
        session.perform(.undo)
        #expect(session.game.notes[b] == 0)
    }

    @Test func aNewMoveClearsRedo() throws {
        let session = makeSession()
        let empties = (0..<81).filter { session.game.digit(at: $0) == 0 }
        session.select(empties[0])
        session.enter(session.game.solution[empties[0]])
        session.undo()
        #expect(session.canRedo)
        session.select(empties[1])
        session.enter(session.game.solution[empties[1]])
        #expect(!session.canRedo)
        session.redo()
        #expect(session.game.values[empties[0]] == 0)
    }

    @Test func restartClearsRedo() throws {
        let session = makeSession()
        let cell = try #require((0..<81).first { session.game.digit(at: $0) == 0 })
        session.select(cell)
        session.enter(session.game.solution[cell])
        session.undo()
        session.restart()
        #expect(!session.canRedo)
    }

    @Test func hintKeysPassThroughWithoutAHint() {
        let session = makeSession()
        #expect(session.hint == nil)
        #expect(session.perform(.advanceHint) == false)
        #expect(session.perform(.dismissHint) == false)
        #expect(session.perform(.hint))
        #expect(session.hint != nil)
        #expect(session.perform(.dismissHint))
        #expect(session.hint == nil)
    }

    @Test func pausedBoardIgnoresInput() throws {
        let session = makeSession()
        let cell = try #require((0..<81).first { session.game.digit(at: $0) == 0 })
        session.select(cell)
        session.perform(.togglePause)
        #expect(session.isPaused)
        session.perform(.enter(session.game.solution[cell]))
        session.perform(.nextEmpty)
        #expect(session.game.values[cell] == 0)
        #expect(session.selected == cell)
        session.perform(.togglePause)
        #expect(!session.isPaused)
    }
}
