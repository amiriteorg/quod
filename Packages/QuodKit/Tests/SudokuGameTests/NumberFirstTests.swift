import Foundation
import Testing
import QuodCore
import SudokuEngine
@testable import SudokuGame

/// Number-first input: pick a digit up, then tap the cells it goes in.
@MainActor
@Suite struct NumberFirstTests {
    private func session(_ body: (GameSession, SudokuPreferences, [Int]) throws -> Void) rethrows {
        let suite = "number-first-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let prefs = SudokuPreferences(defaults: UserDefaults(suiteName: suite)!)
        prefs.numberFirst = true
        let puzzle = Generator.generate(seed: "number-first", difficulty: .easy)
        let session = GameSession(game: SavedGame(kind: .practice(1), puzzle: puzzle), prefs: prefs,
                                  feedback: { _ in }, persist: { _ in })
        try body(session, prefs, (0..<81).filter { puzzle.givens[$0] == 0 })
    }

    @Test func aPickedUpDigitGoesInEachCellTapped() throws {
        try session { session, _, open in
            let digit = 4
            let spots = open.filter { session.game.solution[$0] == digit }
            try #require(spots.count >= 2)
            session.press(digit)
            #expect(session.armedDigit == digit)
            #expect(session.game.values.allSatisfy { $0 == 0 }, "Picking a digit up writes nothing")
            #expect(session.focusDigit == digit, "The board shows where it already is")
            for cell in spots { session.tap(cell) }
            #expect(spots.allSatisfy { session.game.values[$0] == digit })
            #expect(session.armedDigit == nil, "All nine are in: nothing left to place")
            session.press(digit)
            #expect(session.armedDigit == nil, "A finished digit cannot be picked up")
        }
    }

    @Test func theSameKeyPutsItDown() {
        session { session, _, open in
            session.press(3)
            session.press(3)
            #expect(session.armedDigit == nil)
            session.tap(open[0])
            #expect(session.game.selected == open[0])
            #expect(session.game.values[open[0]] == 0, "With nothing picked up a tap only selects")
        }
    }

    @Test func aTapOnADigitPicksThatOneUp() throws {
        try session { session, _, _ in
            let given = try #require((0..<81).first { session.game.givens[$0] != 0 && !session.finishedDigits.contains(session.game.givens[$0]) })
            let digit = session.game.givens[given]
            session.press(digit % 9 + 1)
            session.tap(given)
            #expect(session.armedDigit == digit)
            #expect(session.game.mistakes == 0)
        }
    }

    @Test func aRightDigitIsNeverWrittenOverButAWrongOneIs() {
        session { session, _, open in
            let cell = open[0]
            let right = session.game.solution[cell]
            let wrong = (1...9).first { $0 != right && !session.finishedDigits.contains($0) }!
            session.press(wrong)
            session.tap(cell)
            #expect(session.game.values[cell] == wrong)
            session.press(right)
            session.tap(cell)
            #expect(session.game.values[cell] == right)
            session.press(wrong)
            session.tap(cell)
            #expect(session.game.values[cell] == right)
            #expect(session.game.mistakes == 1)
        }
    }

    @Test func notesModeMarksTheTappedCells() {
        session { session, _, open in
            session.hold(6)
            #expect(session.mode == .pencil)
            session.tap(open[0])
            session.tap(open[1])
            #expect(session.game.notes[open[0]] == Board.bit(6) && session.game.notes[open[1]] == Board.bit(6))
            session.tap(open[1])
            #expect(session.game.notes[open[1]] == 0, "A second tap takes the mark back")
        }
    }

    @Test func cellFirstIsUnchanged() {
        session { session, prefs, open in
            prefs.numberFirst = false
            let cell = open[0]
            session.tap(cell)
            #expect(session.armedDigit == nil)
            session.press(session.game.solution[cell])
            #expect(session.game.values[cell] == session.game.solution[cell])
        }
    }
}
