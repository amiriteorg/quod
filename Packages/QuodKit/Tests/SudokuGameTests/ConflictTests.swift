import Foundation
import Testing
import QuodCore
import SudokuEngine
@testable import SudokuGame

/// Rule-based duplicate marks: what "Highlight conflicts" shows, and that it never uses the solution.
@Suite struct ConflictTests {
    private let game = SavedGame(kind: .practice(1), puzzle: Generator.generate(seed: "conflicts", difficulty: .easy))

    /// An empty cell in `unit` and a given digit elsewhere in the same unit.
    private func openCellBesideAGiven(in units: [[Int]]) -> (cell: Int, given: Int)? {
        for unit in units {
            if let open = unit.first(where: { game.givens[$0] == 0 }), let given = unit.first(where: { game.givens[$0] != 0 }) {
                return (open, given)
            }
        }
        return nil
    }

    @Test func aFreshPuzzleHasNone() {
        #expect(game.conflictingCells.isEmpty)
    }

    @Test(arguments: ["row", "column", "box"])
    func aRepeatMarksBothCells(_ house: String) throws {
        let units = house == "row" ? Board.rows : house == "column" ? Board.cols : Board.boxes
        let (cell, given) = try #require(openCellBesideAGiven(in: units))
        var game = game
        game.values[cell] = game.givens[given]

        #expect(game.conflictingCells.contains(cell))
        #expect(game.conflictingCells.contains(given), "The given it repeats is marked too; neither is called wrong")
        #expect(game.conflicts(cell) && game.conflicts(given))
    }

    @Test func aWrongDigitThatRepeatsNothingIsNotMarked() throws {
        // Find an open cell and a wrong digit that appears nowhere among its peers.
        var game = game
        let pick = (0..<81).lazy.compactMap { cell -> (Int, Int)? in
            guard game.givens[cell] == 0 else { return nil }
            let seen = Set(Board.peers[cell].map(game.digit(at:)))
            guard let digit = (1...9).first(where: { $0 != game.solution[cell] && !seen.contains($0) }) else { return nil }
            return (cell, digit)
        }.first
        let (cell, digit) = try #require(pick)
        game.values[cell] = digit

        #expect(game.isWrong(cell), "Mark mistakes would flag it")
        #expect(!game.conflictingCells.contains(cell), "Conflicts never consult the solution")
    }

    @Test func agreesWithTheSingleCellCheckEverywhere() throws {
        var game = game
        let (cell, given) = try #require(openCellBesideAGiven(in: Board.rows))
        game.values[cell] = game.givens[given]
        let (other, otherGiven) = try #require(openCellBesideAGiven(in: Board.cols.reversed()))
        game.values[other] = game.givens[otherGiven]

        let marked = game.conflictingCells
        for index in 0..<81 {
            #expect(marked.contains(index) == game.conflicts(index), "Cell \(index)")
        }
    }

    @Test func aSolvedGridHasNone() {
        var game = game
        for index in 0..<81 where game.givens[index] == 0 { game.values[index] = game.solution[index] }
        #expect(game.isSolved)
        #expect(game.conflictingCells.isEmpty)
    }
}

/// The setting: on by default only while "Mark mistakes" is off, until the player chooses.
@MainActor
@Suite struct ConflictPreferenceTests {
    private func defaults() -> UserDefaults { UserDefaults(suiteName: "test-\(UUID())")! }

    @Test func followsMarkMistakesUntilChosen() {
        let prefs = SudokuPreferences(defaults: defaults())
        #expect(prefs.checkMistakes)
        #expect(!prefs.highlightConflicts, "Off while mistakes are marked")
        prefs.checkMistakes = false
        #expect(prefs.highlightConflicts, "On for purists who turn mistakes off")
        prefs.checkMistakes = true
        #expect(!prefs.highlightConflicts)
    }

    @Test func aChoiceSticksAndPersists() {
        let store = defaults()
        let prefs = SudokuPreferences(defaults: store)
        prefs.highlightConflicts = true
        #expect(prefs.highlightConflicts)
        prefs.checkMistakes = false
        prefs.checkMistakes = true
        #expect(prefs.highlightConflicts, "An explicit choice no longer follows Mark mistakes")

        let reopened = SudokuPreferences(defaults: store)
        #expect(reopened.highlightConflicts)

        reopened.highlightConflicts = false
        reopened.checkMistakes = false
        #expect(!SudokuPreferences(defaults: store).highlightConflicts)
    }
}
