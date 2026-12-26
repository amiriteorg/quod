import Foundation
import Testing
import QuodCore
import SudokuEngine
@testable import SudokuGame

/// A session on a fixed easy puzzle with isolated preferences and a recorder for feedback events.
@MainActor
private struct Harness {
    let session: GameSession
    let prefs: SudokuPreferences
    let recorder: Recorder
    let suite: String

    init(seed: String = "rules", checkMistakes: Bool = true) {
        suite = "rules-\(UUID().uuidString)"
        prefs = SudokuPreferences(defaults: UserDefaults(suiteName: suite)!)
        prefs.checkMistakes = checkMistakes
        let puzzle = Generator.generate(seed: seed, difficulty: .easy)
        let recorder = Recorder()
        self.recorder = recorder
        session = GameSession(game: SavedGame(kind: .practice(1), puzzle: puzzle), prefs: prefs,
                              feedback: { recorder.events.append($0) }, persist: { recorder.saved = $0 })
    }

    var game: SavedGame { session.game }
    var openCells: [Int] { (0..<81).filter { game.givens[$0] == 0 } }

    func cleanUp() { UserDefaults.standard.removePersistentDomain(forName: suite) }

    /// An open cell with an open peer, for tests about notes on neighbours.
    func openPair() -> (cell: Int, peer: Int)? {
        for cell in openCells {
            if let peer = Board.peers[cell].first(where: { game.givens[$0] == 0 }) { return (cell, peer) }
        }
        return nil
    }

    func write(_ digit: Int, at cell: Int) {
        session.select(cell)
        session.enter(digit)
    }

    func wrongDigit(for cell: Int) -> Int { (1...9).first { $0 != game.solution[cell] }! }
}

@MainActor
@Suite struct SessionRulesTests {
    @Test func theSameDigitTwiceIsANoOp() throws {
        let h = Harness()
        defer { h.cleanUp() }
        let cell = try #require(h.openCells.first)
        let digit = h.game.solution[cell]
        h.write(digit, at: cell)
        let history = h.game.history.count
        let events = h.recorder.events.count
        h.session.enter(digit)
        #expect(h.game.values[cell] == digit, "A second tap must not erase the digit")
        #expect(h.game.history.count == history)
        #expect(h.recorder.events.count == events)
    }

    @Test func aMarkedMistakeKeepsPeerNotes() throws {
        let h = Harness(checkMistakes: true)
        defer { h.cleanUp() }
        let (cell, peer) = try #require(h.openPair())
        let wrong = h.wrongDigit(for: cell)
        h.session.mode = .pencil
        h.write(wrong, at: peer)
        h.session.mode = .pen
        h.write(wrong, at: cell)
        #expect(h.game.isWrong(cell))
        #expect(h.game.notes[peer] & Board.bit(wrong) != 0, "A digit shown as wrong must not clean notes")
        #expect(h.recorder.events.last == .mistake)
    }

    @Test func anUnmarkedMistakeStillTidiesPeerNotes() throws {
        let h = Harness(checkMistakes: false)
        defer { h.cleanUp() }
        let (cell, peer) = try #require(h.openPair())
        let wrong = h.wrongDigit(for: cell)
        h.session.mode = .pencil
        h.write(wrong, at: peer)
        h.session.mode = .pen
        h.write(wrong, at: cell)
        #expect(h.game.notes[peer] & Board.bit(wrong) == 0)
        #expect(h.game.mistakes == 1, "Mistakes are counted with marks off too")
        #expect(h.recorder.events.last != .mistake, "Nothing gives the mistake away")
    }

    @Test func restartKeepsTheClockMistakesAndHints() async throws {
        let h = Harness()
        defer { h.cleanUp() }
        let cell = try #require(h.openCells.first)
        h.write(h.wrongDigit(for: cell), at: cell)
        h.session.requestHint()
        h.session.mode = .pencil
        try await Task.sleep(for: .milliseconds(20))
        let before = h.session.elapsed()

        h.session.restart()
        #expect(h.session.elapsed() >= before)
        #expect(h.game.mistakes == 1)
        #expect(h.game.hintsUsed == 1)
        #expect(h.game.values.allSatisfy { $0 == 0 })
        #expect(h.game.notes.allSatisfy { $0 == 0 })
        #expect(h.game.history.isEmpty)
        #expect(h.session.hint == nil)
        #expect(h.session.mode == .pen)
        #expect(h.session.isClockRunning)
        #expect(h.recorder.saved?.elapsed ?? 0 >= before)
    }

    @Test func eraseIsDeniedOnGivensAndEmptyCells() throws {
        let h = Harness()
        defer { h.cleanUp() }
        let given = try #require((0..<81).first { h.game.givens[$0] != 0 })
        h.session.select(given)
        h.session.erase()
        #expect(h.recorder.events.last == .deny)
        #expect(h.game.digit(at: given) == h.game.givens[given])

        let cell = try #require(h.openCells.first)
        h.session.select(cell)
        h.session.erase()
        #expect(h.recorder.events.last == .deny)
        #expect(h.game.history.isEmpty)

        h.session.enter(h.game.solution[cell])
        h.session.erase()
        #expect(h.game.values[cell] == 0)
        #expect(h.recorder.events.last == .erase)
    }

    @Test func aNoteTwiceIsGone() throws {
        let h = Harness()
        defer { h.cleanUp() }
        let cell = try #require(h.openCells.first)
        h.session.mode = .pencil
        h.write(4, at: cell)
        #expect(h.game.notes[cell] == Board.bit(4))
        h.session.enter(4)
        #expect(h.game.notes[cell] == 0)
        #expect(h.game.usedNotes)
        #expect(h.game.values[cell] == 0)
    }

    @Test func undoHistoryIsCapped() throws {
        let h = Harness()
        defer { h.cleanUp() }
        let cell = try #require(h.openCells.first)
        h.session.mode = .pencil
        h.session.select(cell)
        for _ in 0..<450 { h.session.enter(2) }
        #expect(h.game.history.count == 400)
        // The oldest moves fell off; the newest still undo.
        h.session.undo()
        #expect(h.game.notes[cell] == Board.bit(2))
        #expect(h.game.history.count == 399)
    }

    @Test func closingARowPulsesIt() throws {
        let h = Harness()
        defer { h.cleanUp() }
        // The row with the fewest gaps that still leaves the grid unsolved.
        let row = try #require(Board.rows.filter { $0.contains { h.game.givens[$0] == 0 } }
            .min { $0.filter { h.game.givens[$0] == 0 }.count < $1.filter { h.game.givens[$0] == 0 }.count })
        let gaps = row.filter { h.game.givens[$0] == 0 }
        let pulseBefore = h.session.pulse.id
        for cell in gaps { h.write(h.game.solution[cell], at: cell) }
        #expect(!h.session.isSolved)
        #expect(h.recorder.events.last == .unitComplete)
        #expect(h.session.pulse.id > pulseBefore)
        #expect(Set(row).isSubset(of: h.session.pulse.delays.keys))
        #expect(h.session.pulse.delays[gaps.last!] == 0, "The wave starts at the last digit")
    }

    @Test func theNinthCopyOfADigitIsCelebrated() throws {
        let h = Harness()
        defer { h.cleanUp() }
        // Choose a digit and a last cell whose row, column and box each keep another gap, so the
        // finishing move closes no unit and only the digit can be celebrated.
        func keepsAGap(_ cell: Int, _ digit: Int) -> Bool {
            let units = [Board.rows[Board.row(cell)], Board.cols[Board.col(cell)], Board.boxes[Board.box(cell)]]
            return units.allSatisfy { unit in unit.contains { h.game.givens[$0] == 0 && h.game.solution[$0] != digit } }
        }
        var choice: (digit: Int, cells: [Int], last: Int)?
        for digit in 1...9 {
            let cells = h.openCells.filter { h.game.solution[$0] == digit }
            if let last = cells.first(where: { keepsAGap($0, digit) }) {
                choice = (digit, cells, last)
                break
            }
        }
        let (digit, cells, last) = try #require(choice)
        for cell in cells where cell != last { h.write(digit, at: cell) }
        #expect(!h.session.finishedDigits.contains(digit))
        h.write(digit, at: last)
        #expect(h.recorder.events.last == .digitComplete)
        #expect(h.session.finishedDigits.contains(digit))
        #expect(Set(h.session.pulse.delays.keys) == Set((0..<81).filter { h.game.solution[$0] == digit }))
    }

    @Test func aFullWrongGridSaysNotQuite() throws {
        let h = Harness(checkMistakes: false)
        defer { h.cleanUp() }
        let open = h.openCells
        for cell in open.dropLast() { h.write(h.game.solution[cell], at: cell) }
        h.write(h.wrongDigit(for: open.last!), at: open.last!)
        #expect(h.game.filledCount == 81)
        #expect(!h.session.isSolved)
        #expect(h.session.notQuite == 1)
        #expect(h.recorder.events.last == .mistake)
    }

    @Test func pausingBlocksInput() throws {
        let h = Harness()
        defer { h.cleanUp() }
        let cell = try #require(h.openCells.first)
        h.session.select(cell)
        h.session.togglePause()
        h.session.enter(h.game.solution[cell])
        h.session.erase()
        h.session.requestHint()
        #expect(h.game.values[cell] == 0)
        #expect(h.session.hint == nil)
        #expect(h.game.hintsUsed == 0)
        h.session.togglePause()
        h.session.enter(h.game.solution[cell])
        #expect(h.game.values[cell] == h.game.solution[cell])
    }

    @Test func aSecondHintTapClosesTheBannerForFree() {
        let h = Harness()
        defer { h.cleanUp() }
        h.session.requestHint()
        #expect(h.session.hint != nil)
        #expect(h.game.hintsUsed == 1)
        h.session.requestHint()
        #expect(h.session.hint == nil)
        #expect(h.game.hintsUsed == 1)
    }

    @Test func theSameHintAgainIsFree() throws {
        let h = Harness()
        defer { h.cleanUp() }
        h.session.requestHint()
        let first = try #require(h.session.hint)
        h.session.dismissHint()
        h.session.requestHint()
        #expect(h.session.hint == first)
        #expect(h.game.hintsUsed == 1, "Reading a hint again after closing it is not a second hint")

        // A hint about something else is.
        h.session.advanceHint()
        h.session.advanceHint()
        #expect(h.session.hint == nil, "The digit is placed")
        h.session.requestHint()
        #expect(h.game.hintsUsed == 2)
    }

    @Test func aHintElsewhereOnTheSameBoardCosts() throws {
        let h = Harness()
        defer { h.cleanUp() }
        let board = h.game.board
        let singles = h.openCells.filter { Grader.hintSteps(board, preferredCell: $0).first?.placement?.cell == $0 }
        try #require(singles.count >= 2)
        h.session.select(singles[0])
        h.session.requestHint()
        h.session.dismissHint()
        h.session.select(singles[1])
        h.session.requestHint()
        #expect(h.game.hintsUsed == 2, "Selecting another cell must not make every hint free")
    }

    @Test func aHintSkipsWhatTheNotesAlreadyRuleOut() throws {
        // A hard grid whose next hint opens with an elimination.
        let suite = "crossed-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        var game = SavedGame(kind: .practice(1), puzzle: Generator.generate(seed: "crossed", difficulty: .hard))
        var chain = Grader.hintSteps(game.board, preferredCell: nil)
        while let place = chain.first?.placement {
            game.values[place.cell] = place.digit
            chain = Grader.hintSteps(game.board, preferredCell: nil)
        }
        let first = try #require(chain.first)
        game.selected = nil
        let session = GameSession(game: game, prefs: SudokuPreferences(defaults: UserDefaults(suiteName: suite)!),
                                  feedback: { _ in }, persist: { _ in })
        session.setAutoNotes(true)
        for elimination in first.eliminations {
            session.select(elimination.cell)
            session.note(elimination.digit)
        }
        session.select(nil)
        session.requestHint()
        #expect(session.hint?.step == chain[1], "The player has already done the first step")
        #expect(session.game.hintsUsed == 1)
    }

    @Test func aFinishedDigitIsDeniedNotCountedAsAMistake() throws {
        let h = Harness()
        defer { h.cleanUp() }
        let digit = 5
        for cell in h.openCells where h.game.solution[cell] == digit { h.write(digit, at: cell) }
        #expect(h.session.finishedDigits.contains(digit))
        let open = try #require(h.openCells.first { h.game.values[$0] == 0 })
        h.write(digit, at: open)
        #expect(h.game.values[open] == 0, "All nine are placed: a tenth can only be a slip")
        #expect(h.game.mistakes == 0)
        #expect(h.recorder.events.last == .deny)

        // With marks off nothing is judged as it is written.
        h.prefs.checkMistakes = false
        h.write(digit, at: open)
        #expect(h.game.values[open] == digit)
    }

    @Test func aClashingNinthCopyLeavesTheDigitPlayable() throws {
        let h = Harness()
        defer { h.cleanUp() }
        let digit = 5
        let spots = h.openCells.filter { h.game.solution[$0] == digit }
        for cell in spots.dropLast() { h.write(digit, at: cell) }
        // The ninth copy goes somewhere wrong, so the player can still put one in the right place.
        let wrong = try #require(h.openCells.first { h.game.values[$0] == 0 && h.game.solution[$0] != digit })
        h.write(digit, at: wrong)
        let last = try #require(spots.last)
        h.write(digit, at: last)
        #expect(h.game.values[last] == digit)
    }

    @Test func aClockThatJumpsBackNeverTakesTimeAway() {
        let h = Harness()
        defer { h.cleanUp() }
        let before = h.session.elapsed(at: Date())
        #expect(h.session.elapsed(at: Date().addingTimeInterval(-3600)) >= 0)
        #expect(before >= 0)
    }

    @Test func selectionWrapsAroundTheEdges() {
        let h = Harness()
        defer { h.cleanUp() }
        h.session.select(0)
        h.session.moveSelection(rows: -1, cols: 0)
        #expect(h.session.selected == 72)
        h.session.moveSelection(rows: 0, cols: -1)
        #expect(h.session.selected == 80)
        h.session.moveSelection(rows: 1, cols: 1)
        #expect(h.session.selected == 0)
    }

    @Test func theClockStopsInTheBackground() async throws {
        let h = Harness()
        defer { h.cleanUp() }
        h.session.setActive(false)
        #expect(!h.session.isClockRunning)
        let frozen = h.session.elapsed()
        try await Task.sleep(for: .milliseconds(20))
        #expect(h.session.elapsed() == frozen)
        h.session.setActive(true)
        #expect(h.session.isClockRunning)
    }

    @Test func keyCountPreferenceDefaultsAndPersists() {
        let suite = "keycount-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let prefs = SudokuPreferences(defaults: defaults)
        #expect(prefs.keyCount == .remaining)
        prefs.keyCount = .placed
        #expect(SudokuPreferences(defaults: defaults).keyCount == .placed)
        prefs.keyCount = .off
        #expect(SudokuPreferences(defaults: defaults).keyCount == .off)
    }

    @Test func animationTriggersAreScopedPerCell() throws {
        let h = Harness()
        defer { h.cleanUp() }
        let row = try #require(Board.rows.filter { $0.contains { h.game.givens[$0] == 0 } }
            .min { $0.filter { h.game.givens[$0] == 0 }.count < $1.filter { h.game.givens[$0] == 0 }.count })
        let gaps = row.filter { h.game.givens[$0] == 0 }
        let first = try #require(gaps.first)
        let other = try #require(h.openCells.first { !row.contains($0) })

        // A wrong digit shakes only its own cell; another mistake does not reset the first.
        h.write(h.wrongDigit(for: first), at: first)
        #expect(h.session.cellShake[first] == 1)
        #expect(h.session.cellEntry[first] == 1)
        h.write(h.wrongDigit(for: other), at: other)
        #expect(h.session.cellShake[first] == 1)
        #expect(h.session.cellShake[other] == 1)

        // Erase and undo do not pop the cell.
        let entryBefore = h.session.cellEntry[other]
        h.session.erase()
        #expect(h.session.cellEntry[other] == entryBefore)
        h.session.undo()
        h.session.undo()
        #expect(h.session.cellEntry[other] == entryBefore)

        // Closing a row pulses only the pulsing cells and skips cellEntry on the closing cell.
        for cell in gaps.dropLast() { h.write(h.game.solution[cell], at: cell) }
        let last = try #require(gaps.last)
        let lastEntryBefore = h.session.cellEntry[last]
        let outsidePulseBefore = h.session.cellPulse[other]
        h.write(h.game.solution[last], at: last)
        #expect(h.session.cellPulse[last] > 0)
        #expect(h.session.cellEntry[last] == lastEntryBefore, "Completion pulse owns scale on the closing cell")
        if !h.session.pulse.delays.keys.contains(other) {
            #expect(h.session.cellPulse[other] == outsidePulseBefore)
        }
    }
}
