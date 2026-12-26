import Foundation
import Observation
import QuodCore
import SudokuEngine

public enum InputMode: Sendable { case pen, pencil }

/// A wave of light across some cells: a closed row, a finished digit, the solved grid.
public struct Pulse: Equatable, Sendable {
    public var id: Int
    /// Delay before each cell lights, in seconds.
    public var delays: [Int: Double]
    public var strength: Double

    static let none = Pulse(id: 0, delays: [:], strength: 0)
}

/// What the hint banner and board overlay are showing.
public struct Hint: Equatable, Sendable {
    /// Progressive reveal stage for a placement or fallback reveal.
    public enum Stage: Equatable, Sendable {
        /// Points where to look (house/cell & technique) without spoiling the answer yet.
        case nudge
        /// Shows the full visual proof and lets the player apply or place the digit.
        case detail
    }

    public enum Kind: Equatable, Sendable {
        /// One or more written digits that do not belong.
        case mistake(cells: [Int])
        /// A pruned chain of named steps ending in a placement.
        case steps([Step], index: Int, stage: Stage)
        /// The techniques stall: reveal one cell.
        case reveal(cell: Int, digit: Int, stage: Stage)
    }

    public var kind: Kind

    public init(kind: Kind) {
        self.kind = kind
    }

    public var step: Step? {
        if case let .steps(steps, index, _) = kind { return steps[index] }
        return nil
    }

    public var stage: Stage {
        switch kind {
        case .mistake: .detail
        case let .steps(_, _, stage), let .reveal(_, _, stage): stage
        }
    }

    public var canGoBack: Bool {
        if case let .steps(_, index, _) = kind { return index > 0 }
        return false
    }

    /// Cells in the framing row, column, or box for this hint step.
    public var unitCells: Set<Int> {
        switch kind {
        case .mistake, .reveal: []
        case let .steps(steps, index, _): Set(steps[index].unit)
        }
    }

    /// The cell that will receive a digit (or be revealed), when visible at the current stage.
    /// Hidden during a Hidden Single `.nudge` so the player can scan the highlighted unit first.
    public var targetCell: Int? {
        switch kind {
        case .mistake: return nil
        case let .reveal(cell, _, _): return cell
        case let .steps(steps, index, stage):
            let s = steps[index]
            guard let p = s.placement else { return nil }
            if stage == .nudge && s.technique == .hiddenSingle { return nil }
            return p.cell
        }
    }

    /// Ghost preview digit for `targetCell` once the player reveals full detail.
    public var previewDigit: (cell: Int, digit: Int)? {
        switch kind {
        case .mistake: return nil
        case let .reveal(cell, digit, stage): return stage == .detail ? (cell, digit) : nil
        case let .steps(steps, index, stage):
            guard stage == .detail, let p = steps[index].placement else { return nil }
            return (p.cell, p.digit)
        }
    }

    /// Pattern cells (for eliminations) or blocking proof digits (for singles in `.detail`).
    public var patternCells: Set<Int> {
        switch kind {
        case .mistake, .reveal: return []
        case let .steps(steps, index, stage):
            let s = steps[index]
            if s.placement != nil && stage == .nudge { return [] }
            return Set(s.patternCells)
        }
    }

    /// Cells losing candidates in an elimination step.
    public var affectedCells: Set<Int> {
        switch kind {
        case .mistake, .reveal: []
        case let .steps(steps, index, _): Set(steps[index].affectedCells)
        }
    }

    /// Wrong cells flagged by a mistake hint.
    public var mistakeCells: Set<Int> {
        if case let .mistake(cells) = kind { return Set(cells) }
        return []
    }

    /// Candidate bits to highlight inside a pattern cell for the active elimination step.
    public func patternMask(at cell: Int) -> UInt16 {
        guard case let .steps(steps, index, _) = kind else { return 0 }
        let s = steps[index]
        guard s.placement == nil else { return 0 }
        return s.patternMarks[cell] ?? 0
    }

    /// Candidate bits struck out from `cell` by the active elimination step.
    public func eliminatedMask(at cell: Int) -> UInt16 {
        guard case let .steps(steps, index, _) = kind else { return 0 }
        let s = steps[index]
        guard s.placement == nil else { return 0 }
        return s.eliminatedMask(at: cell)
    }

    /// The cells the hint is about: where asking again means asking for this same hint.
    var subjectCells: Set<Int> {
        switch kind {
        case let .mistake(cells): return Set(cells)
        case let .reveal(cell, _, _): return [cell]
        case let .steps(steps, index, _):
            if let placement = steps[index].placement { return [placement.cell] }
            return Set(steps[index].patternCells).union(steps[index].affectedCells)
        }
    }

    /// Cells to outline on the board.
    public var cells: Set<Int> {
        switch kind {
        case let .mistake(cells): return Set(cells)
        case let .reveal(cell, _, _): return [cell]
        case let .steps(steps, index, stage):
            let s = steps[index]
            if stage == .nudge && s.technique == .hiddenSingle {
                return Set(s.unit)
            }
            return Set(s.cells)
        }
    }
}

/// One puzzle in play: input rules, undo, timer, hints, and the feel events that go with them.
@MainActor
@Observable
public final class GameSession {
    public private(set) var game: SavedGame
    public var mode: InputMode = .pen
    public private(set) var pulse = Pulse.none
    /// Bumped to shake a wrong digit.
    public private(set) var shake: (cell: Int, id: Int) = (-1, 0)
    /// Per-cell monotonic triggers so only the affected cells run entry, pulse or shake animations.
    public private(set) var cellEntry: [Int] = Array(repeating: 0, count: 81)
    public private(set) var cellPulse: [Int] = Array(repeating: 0, count: 81)
    public private(set) var cellShake: [Int] = Array(repeating: 0, count: 81)
    /// Bumped when the grid is full but not right (with mistake marks off).
    public private(set) var notQuite = 0
    public private(set) var hint: Hint? {
        didSet { if let hint { paidHint = (game.board, hint) } }
    }
    public private(set) var isPaused = false
    public private(set) var isSolved = false

    @ObservationIgnored private let prefs: SudokuPreferences
    @ObservationIgnored private let feedback: (Haptics.Event) -> Void
    @ObservationIgnored private let persist: (SavedGame) -> Void
    @ObservationIgnored private var resumedAt: Date?
    /// The last hint shown and the board it was about. Closing a hint and asking again is free.
    @ObservationIgnored private var paidHint: (board: [Int], hint: Hint)?
    /// Moves undone since the last new one, for redo. Kept in memory only.
    private var redoStack: [Move] = []
    private var armed: Int?
    @ObservationIgnored private var isActive = true
    @ObservationIgnored private var isAbandoned = false
    /// The digits as last written to the solve log, to tell what a move changed.
    @ObservationIgnored private var loggedValues: [Int]
    @ObservationIgnored private var hintedCell: Int?

    private static let historyCap = 400

    public init(
        game: SavedGame,
        prefs: SudokuPreferences = .shared,
        feedback: @escaping (Haptics.Event) -> Void = { Haptics.shared.play($0) },
        persist: @escaping (SavedGame) -> Void = { SudokuStore.shared.save($0) }
    ) {
        self.game = game
        self.prefs = prefs
        self.feedback = feedback
        self.persist = persist
        loggedValues = game.values
        isSolved = game.completed
        syncClock()
    }

    // MARK: Reading

    public var selected: Int? { game.selected }

    /// The digit picked up from the keypad when numbers come first, waiting for the cells it goes in.
    public var armedDigit: Int? { prefs.numberFirst && canPlay ? armed : nil }

    /// The picked-up digit, or the one under the selection: the board highlights it everywhere.
    /// A hint has its own highlights, so a picked-up digit steps back while one is open.
    public var focusDigit: Int? {
        if hint == nil, let armedDigit { return armedDigit }
        guard let s = game.selected else { return nil }
        let d = game.digit(at: s)
        return d == 0 ? nil : d
    }

    public func elapsed(at date: Date = Date()) -> TimeInterval {
        // Never less than what is banked, even if the device's clock is set back mid-game.
        game.elapsed + (resumedAt.map { max(0, date.timeIntervalSince($0)) } ?? 0)
    }

    /// When the clock would have read 0:00, so a display can tick on the clock's own seconds.
    public var clockOrigin: Date {
        let now = Date()
        return now.addingTimeInterval(-elapsed(at: now))
    }

    public var isClockRunning: Bool { resumedAt != nil }

    private var canPlay: Bool { !isPaused && !isSolved }

    /// Digits with all nine placed and none clashing. Every row already has one, so a tenth can only clash.
    public var finishedDigits: Set<Int> {
        let counts = game.digitCounts
        return Set((1...9).filter { d in
            counts[d] == 9 && !(0..<81).contains { game.digit(at: $0) == d && game.conflicts($0) }
        })
    }

    // MARK: Clock

    /// Called with the scene phase: the clock never runs in the background.
    public func setActive(_ active: Bool) {
        isActive = active
        syncClock()
    }

    /// Pause without toggling: for leaving the app. Does nothing once solved or already paused.
    public func pause() {
        guard !isSolved, !isPaused else { return }
        isPaused = true
        hint = nil
        syncClock()
    }

    public func togglePause() {
        guard !isSolved else { return }
        isPaused.toggle()
        hint = nil
        feedback(.toggle)
        syncClock()
    }

    private func syncClock() {
        let shouldRun = isActive && !isPaused && !isSolved
        if shouldRun, resumedAt == nil {
            resumedAt = Date()
        } else if !shouldRun, let started = resumedAt {
            game.elapsed += max(0, Date().timeIntervalSince(started))
            resumedAt = nil
            commit()
        }
    }

    // MARK: Selection

    public func select(_ index: Int?, haptic: Bool = true) {
        guard canPlay, game.selected != index else { return }
        game.selected = index
        if haptic { feedback(.tick) }
    }

    public func moveSelection(rows: Int, cols: Int) {
        let current = game.selected ?? 40
        let r = (Board.row(current) + rows + 9) % 9
        let c = (Board.col(current) + cols + 9) % 9
        select(r * 9 + c)
    }

    public func toggleMode() {
        mode = mode == .pen ? .pencil : .pen
        feedback(.toggle)
    }

    /// The next (or previous) cell without a digit in reading order, wrapping around the grid.
    /// From no selection it starts at the top left (or the bottom right going back).
    public func emptyCell(forward: Bool) -> Int? {
        let start = game.selected ?? (forward ? -1 : 81)
        for step in 1...81 {
            let index = ((start + (forward ? step : -step)) % 81 + 81) % 81
            if game.digit(at: index) == 0 { return index }
        }
        return nil
    }

    public func selectEmptyCell(forward: Bool) {
        guard canPlay else { return }
        guard let target = emptyCell(forward: forward) else { feedback(.deny); return }
        select(target)
    }

    /// Runs one keyboard or menu action. False when it does not apply here (no hint to step or close),
    /// so the key can go on to the system.
    @discardableResult
    public func perform(_ action: PlayAction) -> Bool {
        switch action {
        case let .enter(digit): enter(digit)
        case let .note(digit): note(digit)
        case let .move(rows, cols): moveSelection(rows: rows, cols: cols)
        case .nextEmpty: selectEmptyCell(forward: true)
        case .previousEmpty: selectEmptyCell(forward: false)
        case .erase: erase()
        case .undo: undo()
        case .redo: redo()
        case .togglePause: togglePause()
        case .toggleNotesMode: toggleMode()
        case .hint: requestHint()
        case .advanceHint:
            guard hint != nil else { return false }
            advanceHint()
        case .dismissHint:
            guard hint != nil else { return false }
            dismissHint()
        }
        return true
    }

    // MARK: Input

    /// A number key: writes in pen or toggles a pencil mark, by mode.
    public func enter(_ digit: Int) {
        guard canPlay, let cell = game.selected else { return }
        if game.isGiven(cell) { feedback(.deny); return }
        if mode == .pencil { toggleNote(digit, at: cell); return }
        // Writing the digit a cell already holds does nothing; a double tap must not erase it.
        if game.values[cell] == digit { return }
        // A finished digit has nowhere left to go: a slip on its faded key is not a mistake. With marks
        // off the board takes whatever is written and says nothing until it is full.
        if prefs.checkMistakes, finishedDigits.contains(digit) { feedback(.deny); return }
        write(digit, at: cell)
    }

    /// A key on the number pad. Cell first, it writes in the selected cell; number first, it picks the
    /// digit up, or puts it down again. (A keyboard always writes: see `enter`.)
    public func press(_ digit: Int) {
        guard prefs.numberFirst else { enter(digit); return }
        guard canPlay else { return }
        if armed == digit {
            armed = nil
        } else if mode == .pen, prefs.checkMistakes, finishedDigits.contains(digit) {
            feedback(.deny)
            return
        } else {
            armed = digit
            game.selected = nil
        }
        feedback(.tick)
    }

    /// A long press on a number key: a pencil mark for one digit without a trip to the Notes switch.
    public func hold(_ digit: Int) {
        guard prefs.numberFirst else { toggleNote(digit); return }
        guard canPlay else { return }
        mode = .pencil
        armed = digit
        game.selected = nil
        feedback(.toggle)
    }

    /// A tap on the board. With a digit picked up it goes in an open cell; on a cell that already holds
    /// a digit, that digit is picked up instead, so nothing right is ever written over by a stray tap.
    public func tap(_ cell: Int) {
        guard let digit = armedDigit else { select(cell); return }
        select(cell, haptic: false)
        let held = game.digit(at: cell)
        if held == 0 || (prefs.checkMistakes && game.isWrong(cell) && held != digit) {
            enter(digit)
            if mode == .pen, finishedDigits.contains(digit) { armed = nil }
        } else if held != digit {
            armed = held
            feedback(.tick)
        }
    }

    /// Toggles a pencil mark whatever the mode (Shift or Option with a digit).
    public func note(_ digit: Int) {
        guard canPlay, let cell = game.selected else { return }
        if game.isGiven(cell) { feedback(.deny); return }
        toggleNote(digit, at: cell)
    }

    func toggleNote(_ digit: Int, at cell: Int) {
        guard game.digit(at: cell) == 0 else { feedback(.deny); return }
        remember([cell])
        let bit = Board.bit(digit)
        if game.autoNotes {
            let isAuto = game.autoCandidates(at: cell) & bit != 0
            let isShown = game.displayedNotes(at: cell) & bit != 0
            var hidden = game.autoNotesHidden ?? Array(repeating: 0, count: 81)
            if isShown {
                if isAuto { hidden[cell] |= bit }
                game.notes[cell] &= ~bit
            } else {
                if isAuto {
                    hidden[cell] &= ~bit
                } else {
                    game.notes[cell] |= bit
                }
            }
            game.autoNotesHidden = hidden.contains { $0 != 0 } ? hidden : nil
        } else {
            game.notes[cell] ^= bit
        }
        game.usedNotes = true
        feedback(.note)
        commit()
    }

    private func write(_ digit: Int, at cell: Int, fromHint: Bool = false) {
        let bit = Board.bit(digit)
        let wrong = digit != game.solution[cell]
        // A wrong digit shown as wrong must not wipe pencil marks that may still be right.
        let clean = (prefs.autoCleanNotes || game.autoNotes) && (!wrong || !prefs.checkMistakes)
        let touchedPeers = clean ? Board.peers[cell].filter { game.notes[$0] & bit != 0 } : []
        remember([cell] + touchedPeers)
        if fromHint { hintedCell = cell }
        game.values[cell] = digit
        game.notes[cell] = 0
        game.autoNotesHidden?[cell] = 0
        for peer in touchedPeers { game.notes[peer] &= ~bit }

        if wrong && !fromHint { game.mistakes += 1 }
        if !fromHint { hint = nil }

        let pulseBefore = pulse.id
        if game.isSolved {
            solve(lastCell: cell)
        } else if wrong && prefs.checkMistakes {
            shake = (cell, shake.id + 1)
            cellShake[cell] += 1
            feedback(.mistake)
        } else if game.filledCount == 81 {
            notQuite += 1
            feedback(.mistake)
        } else {
            celebrate(after: cell, digit: digit)
        }
        // Pop the written digit unless a completion pulse is already animating this cell on the same frame.
        if pulse.id == pulseBefore || pulse.delays[cell] == nil {
            cellEntry[cell] += 1
        }
        commit()
    }

    /// Light up rows, columns and boxes that just closed cleanly, and a digit with all nine placed.
    private func celebrate(after cell: Int, digit: Int) {
        let units = [Board.rows[Board.row(cell)], Board.cols[Board.col(cell)], Board.boxes[Board.box(cell)]]
        let closed = units.filter { unit in
            let digits = unit.map(game.digit(at:))
            return !digits.contains(0) && Set(digits).count == 9
        }
        if !closed.isEmpty {
            var delays: [Int: Double] = [:]
            for unit in closed { for index in unit { delays[index] = distance(cell, index) * 0.045 } }
            emitPulse(delays, strength: 0.3)
            feedback(.unitComplete)
        } else if finishedDigits.contains(digit) {
            let cells = (0..<81).filter { game.digit(at: $0) == digit }
            emitPulse(Dictionary(uniqueKeysWithValues: cells.map { ($0, distance(cell, $0) * 0.03) }), strength: 0.24)
            feedback(.digitComplete)
        } else {
            feedback(.place)
        }
    }

    private func solve(lastCell: Int) {
        isSolved = true
        hint = nil
        game.completed = true
        game.selected = nil
        emitPulse(Dictionary(uniqueKeysWithValues: (0..<81).map { ($0, distance(lastCell, $0) * 0.045) }), strength: 0.45)
        feedback(.solved)
        syncClock()
    }

    private func emitPulse(_ delays: [Int: Double], strength: Double) {
        pulse = Pulse(id: pulse.id + 1, delays: delays, strength: strength)
        for index in delays.keys {
            cellPulse[index] += 1
        }
    }

    private func distance(_ a: Int, _ b: Int) -> Double {
        let dr = Double(Board.row(a) - Board.row(b)), dc = Double(Board.col(a) - Board.col(b))
        return (dr * dr + dc * dc).squareRoot()
    }

    public func erase() {
        guard canPlay, let cell = game.selected else { return }
        if game.isGiven(cell) { feedback(.deny); return }
        if game.values[cell] != 0 {
            remember([cell])
            game.values[cell] = 0
            hint = nil
        } else if game.displayedNotes(at: cell) != 0 {
            remember([cell])
            game.notes[cell] = 0
            if game.autoNotes {
                var hidden = game.autoNotesHidden ?? Array(repeating: 0, count: 81)
                hidden[cell] |= game.autoCandidates(at: cell)
                game.autoNotesHidden = hidden
            }
        } else {
            feedback(.deny)
            return
        }
        feedback(.erase)
        commit()
    }

    public func undo() {
        guard canPlay, let move = game.history.popLast() else { feedback(.deny); return }
        redoStack.append(capture(move.cells.map(\.index)))
        restore(move)
        feedback(.undo)
        commit()
    }

    /// Puts back the last undone move. Any new move clears what there was to redo.
    public func redo() {
        guard canPlay, let move = redoStack.popLast() else { feedback(.deny); return }
        appendHistory(capture(move.cells.map(\.index)))
        restore(move)
        if game.isSolved, let last = move.cells.first?.index {
            solve(lastCell: last)
        } else {
            feedback(.undo)
        }
        commit()
    }

    public var canUndo: Bool { !game.history.isEmpty }
    public var canRedo: Bool { !redoStack.isEmpty }

    private func restore(_ move: Move) {
        for snap in move.cells {
            game.values[snap.index] = snap.value
            game.notes[snap.index] = snap.notes
            if let autoHidden = snap.autoHidden {
                var hidden = game.autoNotesHidden ?? Array(repeating: 0, count: 81)
                hidden[snap.index] = autoHidden
                game.autoNotesHidden = hidden.contains { $0 != 0 } ? hidden : nil
            }
        }
        game.selected = move.cells.first?.index ?? game.selected
        hint = nil
    }

    /// Toggle live auto-notes on or off. When on, every open cell with 2+ options shows its candidates;
    /// turning it off removes all auto-notes while keeping the player's own manual notes.
    public func setAutoNotes(_ on: Bool) {
        guard canPlay, game.autoNotes != on else { return }
        if on {
            game.autoNotes = true
            game.autoNotesOverlay = true
            game.autoNotesHidden = nil
            game.usedNotes = true
        } else {
            // Legacy saves (before overlay auto-notes) wrote auto-candidates directly into `notes`.
            if game.autoNotesOverlay != true {
                let open = (0..<81).filter { game.digit(at: $0) == 0 && game.notes[$0] != 0 }
                if !open.isEmpty {
                    remember(open)
                    for index in open { game.notes[index] = 0 }
                }
                game.autoNotesOverlay = true
            }
            game.autoNotes = false
            game.autoNotesHidden = nil
        }
        feedback(.toggle)
        commit()
    }

    /// Clear the grid. The clock, mistakes and hints carry on, so restarting never buys a better time.
    public func restart() {
        // A solved game has a record already; restarting it would leave an orphan in progress.
        guard !isSolved else { return }
        var fresh = SavedGame(kind: game.kind, puzzle: Puzzle(
            givens: game.givens, solution: game.solution, difficulty: game.difficulty, hardest: nil, seed: ""))
        fresh.elapsed = elapsed()
        fresh.mistakes = game.mistakes
        fresh.hintsUsed = game.hintsUsed
        fresh.usedNotes = game.usedNotes
        game = fresh
        loggedValues = fresh.values
        resumedAt = nil
        isPaused = false
        isSolved = false
        hint = nil
        mode = .pen
        armed = nil
        redoStack = []
        feedback(.undo)
        syncClock()
        commit()
    }

    /// Take a board merged with moves from another device (see `ProgressMerge`): every move made
    /// on this screen is in it. The store already holds the copy, so nothing is saved. The undo
    /// history starts empty, the clock carries on from the copy's time, and the selection and
    /// pause stay as they are on this screen.
    public func adopt(_ remote: SavedGame) {
        guard remote.id == game.id, !isSolved, !remote.completed else { return }
        let selection = game.selected
        game = remote
        game.history = []
        game.selected = selection ?? remote.selected
        if resumedAt != nil { resumedAt = Date() }
        redoStack = []
        hint = nil
    }

    // MARK: Hints

    public func requestHint() {
        guard canPlay else { return }
        if hint != nil { hint = nil; return }
        feedback(.press)
        if let again = paidHintAgain {
            show(again)
            return
        }
        game.hintsUsed += 1
        show(nextHint())
        commit()
    }

    /// The last hint, when the board has not changed since and the player has not asked about another cell.
    private var paidHintAgain: Hint? {
        guard let paidHint, paidHint.board == game.board else { return nil }
        let subject = paidHint.hint.subjectCells
        return game.selected.map(subject.contains) ?? true ? paidHint.hint : nil
    }

    private func nextHint() -> Hint {
        var wrong = (0..<81).filter(game.isWrong)
        if !wrong.isEmpty {
            if let s = game.selected, let idx = wrong.firstIndex(of: s), idx > 0 { wrong.swapAt(0, idx) }
            return Hint(kind: .mistake(cells: wrong))
        }
        let chain = Grader.hintSteps(game.board, preferredCell: game.selected)
        // Start past what the player has already crossed off; the placement at the end always stays.
        let steps = Array(chain.drop { $0.placement == nil && isCrossedOff($0) })
        guard let first = steps.first else {
            let cell = game.selected.flatMap { game.digit(at: $0) == 0 ? $0 : nil }
                ?? (0..<81).first { game.digit(at: $0) == 0 } ?? 0
            return Hint(kind: .reveal(cell: cell, digit: game.solution[cell], stage: .nudge))
        }
        // A placement opens with a gentle nudge so the player can spot the answer first; an elimination
        // opens in detail, with its pattern and struck-out marks visible.
        return Hint(kind: .steps(steps, index: 0, stage: first.placement == nil ? .detail : .nudge))
    }

    /// Shows a hint and moves the selection to what it is about, or away when that would give it away.
    private func show(_ next: Hint) {
        hint = next
        switch next.kind {
        case let .mistake(cells): game.selected = cells.first
        case .reveal, .steps: game.selected = next.targetCell
        }
    }

    /// True when the player's notes already show everything a step would rule out.
    private func isCrossedOff(_ step: Step) -> Bool {
        step.eliminations.allSatisfy { elim in
            let shown = game.displayedNotes(at: elim.cell)
            return shown != 0 && shown & Board.bit(elim.digit) == 0
        }
    }

    /// True when advancing an elimination step will visibly cross off at least one displayed note.
    public func hintAffectsNotes(_ step: Step) -> Bool {
        step.eliminations.contains { elim in
            game.displayedNotes(at: elim.cell) & Board.bit(elim.digit) != 0
        }
    }

    /// The banner's main button: reveal explanation, apply elimination & advance, place the digit, or clear mistakes.
    public func advanceHint() {
        guard canPlay, let current = hint else { return }
        switch current.kind {
        case let .mistake(cells):
            hint = nil
            game.selected = cells.first
            remember(cells)
            for cell in cells { game.values[cell] = 0 }
            feedback(.erase)
            commit()

        case let .reveal(cell, digit, stage):
            if stage == .nudge {
                hint = Hint(kind: .reveal(cell: cell, digit: digit, stage: .detail))
                game.selected = cell
                feedback(.tick)
            } else {
                hint = nil
                game.selected = cell
                write(digit, at: cell, fromHint: true)
            }

        case let .steps(steps, index, stage):
            let currentStep = steps[index]
            if currentStep.placement == nil {
                applyEliminationsToNotes(currentStep.eliminations)
                if index + 1 < steps.count {
                    let nextStep = steps[index + 1]
                    hint = Hint(kind: .steps(steps, index: index + 1, stage: .detail))
                    game.selected = nextStep.placement?.cell
                    feedback(.tick)
                } else {
                    hint = nil
                }
            } else if stage == .nudge {
                hint = Hint(kind: .steps(steps, index: index, stage: .detail))
                game.selected = currentStep.placement?.cell
                feedback(.tick)
            } else if let placement = currentStep.placement {
                hint = nil
                game.selected = placement.cell
                write(placement.digit, at: placement.cell, fromHint: true)
            } else {
                hint = nil
            }
        }
    }

    /// Step backward in a multi-step hint chain so the player can re-read an earlier elimination.
    public func retreatHint() {
        guard canPlay, case let .steps(steps, index, _) = hint?.kind, index > 0 else { return }
        let prev = steps[index - 1]
        hint = Hint(kind: .steps(steps, index: index - 1, stage: .detail))
        game.selected = prev.placement?.cell
        feedback(.tick)
    }

    public func dismissHint() {
        hint = nil
    }

    private func applyEliminationsToNotes(_ eliminations: [Step.Elimination]) {
        guard !eliminations.isEmpty else { return }
        var seen: Set<Int> = []
        let changedCells = eliminations.compactMap { elim -> Int? in
            guard game.displayedNotes(at: elim.cell) & Board.bit(elim.digit) != 0 else { return nil }
            return seen.insert(elim.cell).inserted ? elim.cell : nil
        }
        guard !changedCells.isEmpty else { return }
        remember(changedCells)
        for elim in eliminations {
            let bit = Board.bit(elim.digit)
            game.notes[elim.cell] &= ~bit
            if game.autoNotes && game.autoCandidates(at: elim.cell) & bit != 0 {
                var hidden = game.autoNotesHidden ?? Array(repeating: 0, count: 81)
                hidden[elim.cell] |= bit
                game.autoNotesHidden = hidden
            }
        }
        commit()
    }

    // MARK: Plumbing

    /// Records a new move for undo. A new move ends any chance to redo.
    private func remember(_ cells: [Int]) {
        appendHistory(capture(cells))
        redoStack.removeAll()
    }

    private func capture(_ cells: [Int]) -> Move {
        Move(cells: cells.map {
            CellSnapshot(index: $0, value: game.values[$0], notes: game.notes[$0], autoHidden: game.autoNotesHidden?[$0] ?? 0)
        })
    }

    private func appendHistory(_ move: Move) {
        game.history.append(move)
        if game.history.count > Self.historyCap { game.history.removeFirst(game.history.count - Self.historyCap) }
    }

    /// Stop saving: the store has let go of this game, and the screen closing must not bring it back.
    public func abandon() {
        isAbandoned = true
    }

    private func commit() {
        guard !isAbandoned else { return }
        logChanges()
        var snapshot = game
        snapshot.elapsed = elapsed()
        persist(snapshot)
    }

    /// Add what changed since the last save to the solve log: a write, an erasure, an undo, whatever
    /// moved the digits.
    private func logChanges() {
        guard game.values != loggedValues else { return }
        var log = game.log ?? []
        let seconds = Int(elapsed())
        for cell in 0..<81 where game.values[cell] != loggedValues[cell] && log.count < SolveLog.cap {
            log.append(SolveLog.Event(seconds: seconds, cell: cell, digit: game.values[cell], byHint: cell == hintedCell).packed)
        }
        game.log = log
        loggedValues = game.values
        hintedCell = nil
    }

    /// The game with the clock folded in, for saving or finishing.
    public var snapshot: SavedGame {
        var copy = game
        copy.elapsed = elapsed()
        return copy
    }
}
