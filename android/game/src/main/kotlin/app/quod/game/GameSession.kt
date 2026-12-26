package app.quod.game

import app.quod.engine.Board
import app.quod.engine.Grader
import app.quod.engine.Puzzle
import app.quod.engine.Step
import app.quod.engine.Technique
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import kotlin.math.sqrt

enum class InputMode { Pen, Pencil }

/** A wave of light across some cells: a closed row, a finished digit, the solved grid. */
data class Pulse(
    val id: Int,
    /** Delay before each cell lights, in seconds. */
    val delays: Map<Int, Double>,
    val strength: Double,
) {
    companion object {
        val none = Pulse(id = 0, delays = emptyMap(), strength = 0.0)
    }
}

/** Bumped to shake a wrong digit: the cell, and an id that changes on every shake. */
data class Shake(val cell: Int, val id: Int)

/** What the hint banner and board overlay are showing. */
data class Hint(val kind: Kind) {
    /** Progressive reveal stage for a placement or fallback reveal. */
    enum class Stage {
        /** Points where to look (house/cell & technique) without spoiling the answer yet. */
        Nudge,
        /** Shows the full visual proof and lets the player apply or place the digit. */
        Detail,
    }

    sealed interface Kind {
        /** One or more written digits that do not belong. */
        data class Mistake(val cells: List<Int>) : Kind
        /** A pruned chain of named steps ending in a placement. */
        data class Steps(val steps: List<Step>, val index: Int, val stage: Stage) : Kind
        /** The techniques stall: reveal one cell. */
        data class Reveal(val cell: Int, val digit: Int, val stage: Stage) : Kind
    }

    /** A digit shown ghosted in a cell before it is placed. */
    data class Preview(val cell: Int, val digit: Int)

    val step: Step? get() = (kind as? Kind.Steps)?.let { it.steps[it.index] }

    val stage: Stage
        get() = when (kind) {
            is Kind.Mistake -> Stage.Detail
            is Kind.Steps -> kind.stage
            is Kind.Reveal -> kind.stage
        }

    val canGoBack: Boolean get() = (kind as? Kind.Steps)?.let { it.index > 0 } ?: false

    /** Cells in the framing row, column, or box for this hint step. */
    val unitCells: Set<Int>
        get() = when (kind) {
            is Kind.Mistake, is Kind.Reveal -> emptySet()
            is Kind.Steps -> kind.steps[kind.index].unit.toSet()
        }

    /**
     * The cell that will receive a digit (or be revealed), when visible at the current stage.
     * Hidden during a Hidden Single nudge so the player can scan the highlighted unit first.
     */
    val targetCell: Int?
        get() = when (kind) {
            is Kind.Mistake -> null
            is Kind.Reveal -> kind.cell
            is Kind.Steps -> {
                val s = kind.steps[kind.index]
                val p = s.placement
                if (p == null || (kind.stage == Stage.Nudge && s.technique == Technique.HiddenSingle)) null else p.cell
            }
        }

    /** Ghost preview digit for [targetCell] once the player reveals full detail. */
    val previewDigit: Preview?
        get() = when (kind) {
            is Kind.Mistake -> null
            is Kind.Reveal -> if (kind.stage == Stage.Detail) Preview(kind.cell, kind.digit) else null
            is Kind.Steps -> {
                val p = kind.steps[kind.index].placement
                if (kind.stage == Stage.Detail && p != null) Preview(p.cell, p.digit) else null
            }
        }

    /** Pattern cells (for eliminations) or blocking proof digits (for singles in detail). */
    val patternCells: Set<Int>
        get() = when (kind) {
            is Kind.Mistake, is Kind.Reveal -> emptySet()
            is Kind.Steps -> {
                val s = kind.steps[kind.index]
                if (s.placement != null && kind.stage == Stage.Nudge) emptySet() else s.patternCells.toSet()
            }
        }

    /** Cells losing candidates in an elimination step. */
    val affectedCells: Set<Int>
        get() = when (kind) {
            is Kind.Mistake, is Kind.Reveal -> emptySet()
            is Kind.Steps -> kind.steps[kind.index].affectedCells.toSet()
        }

    /** Wrong cells flagged by a mistake hint. */
    val mistakeCells: Set<Int> get() = (kind as? Kind.Mistake)?.cells?.toSet() ?: emptySet()

    /** Candidate bits to highlight inside a pattern cell for the active elimination step. */
    fun patternMask(cell: Int): Int {
        val s = step ?: return 0
        if (s.placement != null) return 0
        return s.patternMarks[cell] ?: 0
    }

    /** Candidate bits struck out from [cell] by the active elimination step. */
    fun eliminatedMask(cell: Int): Int {
        val s = step ?: return 0
        if (s.placement != null) return 0
        return s.eliminatedMask(cell)
    }

    /** The cells the hint is about: where asking again means asking for this same hint. */
    internal val subjectCells: Set<Int>
        get() = when (kind) {
            is Kind.Mistake -> kind.cells.toSet()
            is Kind.Reveal -> setOf(kind.cell)
            is Kind.Steps -> {
                val s = kind.steps[kind.index]
                val p = s.placement
                if (p != null) setOf(p.cell) else s.patternCells.toSet() + s.affectedCells
            }
        }

    /** Cells to outline on the board. */
    val cells: Set<Int>
        get() = when (kind) {
            is Kind.Mistake -> kind.cells.toSet()
            is Kind.Reveal -> setOf(kind.cell)
            is Kind.Steps -> {
                val s = kind.steps[kind.index]
                if (kind.stage == Stage.Nudge && s.technique == Technique.HiddenSingle) s.unit.toSet() else s.cells.toSet()
            }
        }
}

/**
 * One puzzle in play: input rules, undo, timer, hints, and the feel events that go with them.
 *
 * Port of `GameSession.swift` (+`GameSession+Notes.swift`). The properties mirror Swift's; Compose
 * collects [state], an immutable snapshot republished after every intent. Not thread-safe: call it
 * from the main thread, as iOS does (`@MainActor`).
 *
 * - [feedback] receives haptic moments.
 * - [persist] receives the game (with the clock folded in) after every change; pass
 *   [SudokuStore.save], or use [SudokuStore.session].
 * - [clock] times the play; the clock only runs while the session is active, unpaused and unsolved.
 */
class GameSession(
    game: SavedGame,
    private val prefs: SudokuPreferences = SudokuPreferences(),
    private val feedback: (Haptics.Event) -> Unit = {},
    private val persist: (SavedGame) -> Unit = {},
    private val clock: QuodClock = QuodClock.system,
) {
    /** Everything the play screen draws, as one immutable value. */
    data class State(
        val game: SavedGame,
        val mode: InputMode,
        val pulse: Pulse,
        val shake: Shake,
        /** Per-cell monotonic triggers so only the affected cells run entry, pulse or shake animations. */
        val cellEntry: List<Int>,
        val cellPulse: List<Int>,
        val cellShake: List<Int>,
        /** Bumped when the grid is full but not right (with mistake marks off). */
        val notQuite: Int,
        val hint: Hint?,
        val isPaused: Boolean,
        val isSolved: Boolean,
        /** When the clock last started, or null while it is stopped. */
        val resumedAt: Instant?,
        val canUndo: Boolean,
        val canRedo: Boolean,
        /** The digit picked up from the keypad when numbers come first, waiting for the cells it goes in. */
        val armedDigit: Int? = null,
    ) {
        val selected: Int? get() = game.selected
        val isClockRunning: Boolean get() = resumedAt != null

        /** Seconds on the clock at [now]; tick it from the UI while [isClockRunning]. */
        fun elapsed(now: Instant): Double = game.elapsed + secondsSince(resumedAt, now)

        /**
         * The picked-up digit, or the one under the selection: the board highlights it everywhere.
         * A hint has its own highlights, so a picked-up digit steps back while one is open.
         */
        val focusDigit: Int? get() = armedDigit?.takeIf { hint == null } ?: focusDigit(game)

        /** Digits with all nine placed and none clashing. */
        val finishedDigits: Set<Int> get() = finishedDigits(game)
    }

    var game: SavedGame = game
        private set
    var mode: InputMode = InputMode.Pen
        set(value) {
            field = value
            publish()
        }
    var pulse: Pulse = Pulse.none
        private set
    /** Bumped to shake a wrong digit. */
    var shake: Shake = Shake(-1, 0)
        private set
    private val cellEntryCounts = IntArray(81)
    private val cellPulseCounts = IntArray(81)
    private val cellShakeCounts = IntArray(81)
    val cellEntry: List<Int> get() = cellEntryCounts.toList()
    val cellPulse: List<Int> get() = cellPulseCounts.toList()
    val cellShake: List<Int> get() = cellShakeCounts.toList()
    /** Bumped when the grid is full but not right (with mistake marks off). */
    var notQuite: Int = 0
        private set
    var hint: Hint? = null
        private set(value) {
            field = value
            if (value != null) paidHint = PaidHint(game.board, value)
        }
    var isPaused: Boolean = false
        private set
    var isSolved: Boolean = game.completed
        private set

    /** The last hint shown and the board it was about. Closing a hint and asking again is free. */
    private class PaidHint(val board: List<Int>, val hint: Hint)
    private var paidHint: PaidHint? = null

    private var resumedAt: Instant? = null
    /** Moves undone since the last new one, for redo. Kept in memory only. */
    private val redoStack = ArrayList<Move>()
    private var armed: Int? = null
    private var isActive = true
    private var isAbandoned = false
    /** The digits as last written to the solve log, to tell what a move changed. */
    private var loggedValues = game.values
    private var hintedCell: Int? = null

    init {
        syncClock()
    }

    private val _state = MutableStateFlow(snapshotState())

    /** The play screen's state; a new value after every intent. */
    val state: StateFlow<State> = _state.asStateFlow()

    // Reading

    val selected: Int? get() = game.selected

    /** The digit picked up from the keypad when numbers come first, waiting for the cells it goes in. */
    val armedDigit: Int? get() = if (prefs.numberFirst && canPlay) armed else null

    /** The picked-up digit, or the one under the selection: the board highlights it everywhere. */
    val focusDigit: Int? get() = armedDigit?.takeIf { hint == null } ?: focusDigit(game)

    /** Never less than what is banked, even if the device's clock is set back mid-game. */
    fun elapsed(at: Instant = clock.now()): Double = game.elapsed + secondsSince(resumedAt, at)

    val isClockRunning: Boolean get() = resumedAt != null

    private val canPlay: Boolean get() = !isPaused && !isSolved

    /** Digits with all nine placed and none clashing. Every row already has one, so a tenth can only clash. */
    val finishedDigits: Set<Int> get() = finishedDigits(game)

    // Clock

    /** Call with the app's foreground state (Lifecycle ON_RESUME / ON_PAUSE): the clock never runs in the background. */
    fun setActive(active: Boolean) = mutating {
        isActive = active
        syncClock()
    }

    /** Pause without toggling: for leaving the app. Does nothing once solved or already paused. */
    fun pause() = mutating {
        if (isSolved || isPaused) return@mutating
        isPaused = true
        hint = null
        syncClock()
    }

    fun togglePause() = mutating {
        if (isSolved) return@mutating
        isPaused = !isPaused
        hint = null
        feedback(Haptics.Event.Toggle)
        syncClock()
    }

    private fun syncClock() {
        val shouldRun = isActive && !isPaused && !isSolved
        val started = resumedAt
        if (shouldRun && started == null) {
            resumedAt = clock.now()
        } else if (!shouldRun && started != null) {
            game = game.copy(elapsed = game.elapsed + secondsSince(started, clock.now()))
            resumedAt = null
            commit()
        }
    }

    // Selection

    fun select(index: Int?, haptic: Boolean = true) = mutating {
        if (!canPlay || game.selected == index) return@mutating
        game = game.copy(selected = index)
        if (haptic) feedback(Haptics.Event.Tick)
    }

    fun moveSelection(rows: Int, cols: Int) {
        val current = game.selected ?: 40
        val r = (Board.row(current) + rows + 9) % 9
        val c = (Board.col(current) + cols + 9) % 9
        select(r * 9 + c)
    }

    fun toggleMode() = mutating {
        mode = if (mode == InputMode.Pen) InputMode.Pencil else InputMode.Pen
        feedback(Haptics.Event.Toggle)
    }

    /**
     * The next (or previous) cell without a digit in reading order, wrapping around the grid.
     * From no selection it starts at the top left (or the bottom right going back).
     */
    fun emptyCell(forward: Boolean): Int? {
        val start = game.selected ?: if (forward) -1 else 81
        for (step in 1..81) {
            val index = ((start + if (forward) step else -step) % 81 + 81) % 81
            if (game.digit(index) == 0) return index
        }
        return null
    }

    fun selectEmptyCell(forward: Boolean) = mutating {
        if (!canPlay) return@mutating
        val target = emptyCell(forward)
        if (target == null) {
            feedback(Haptics.Event.Deny)
            return@mutating
        }
        select(target)
    }

    /**
     * Runs one keyboard or menu action. False when it does not apply here (no hint to step or close),
     * so the key can go on to the system.
     */
    fun perform(action: PlayAction): Boolean {
        when (action) {
            is PlayAction.Enter -> enter(action.digit)
            is PlayAction.Note -> note(action.digit)
            is PlayAction.Move -> moveSelection(action.rows, action.cols)
            PlayAction.NextEmpty -> selectEmptyCell(forward = true)
            PlayAction.PreviousEmpty -> selectEmptyCell(forward = false)
            PlayAction.Erase -> erase()
            PlayAction.Undo -> undo()
            PlayAction.Redo -> redo()
            PlayAction.TogglePause -> togglePause()
            PlayAction.ToggleNotesMode -> toggleMode()
            PlayAction.Hint -> requestHint()
            PlayAction.AdvanceHint -> {
                if (hint == null) return false
                advanceHint()
            }
            PlayAction.DismissHint -> {
                if (hint == null) return false
                dismissHint()
            }
        }
        return true
    }

    // Input

    /** A number key: writes in pen or toggles a pencil mark, by mode. */
    fun enter(digit: Int) = mutating {
        val cell = game.selected
        if (!canPlay || cell == null) return@mutating
        if (game.isGiven(cell)) {
            feedback(Haptics.Event.Deny)
            return@mutating
        }
        if (mode == InputMode.Pencil) {
            toggleNote(digit, cell)
            return@mutating
        }
        // Writing the digit a cell already holds does nothing; a double tap must not erase it.
        if (game.values[cell] == digit) return@mutating
        // A finished digit has nowhere left to go: a slip on its faded key is not a mistake. With marks
        // off the board takes whatever is written and says nothing until it is full.
        if (prefs.checkMistakes && digit in finishedDigits) {
            feedback(Haptics.Event.Deny)
            return@mutating
        }
        write(digit, cell)
    }

    /**
     * A key on the number pad. Cell first, it writes in the selected cell; number first, it picks the
     * digit up, or puts it down again. (A keyboard always writes: see [enter].)
     */
    fun press(digit: Int) = mutating {
        if (!prefs.numberFirst) {
            enter(digit)
            return@mutating
        }
        if (!canPlay) return@mutating
        if (armed == digit) {
            armed = null
        } else if (mode == InputMode.Pen && prefs.checkMistakes && digit in finishedDigits) {
            feedback(Haptics.Event.Deny)
            return@mutating
        } else {
            armed = digit
            game = game.copy(selected = null)
        }
        feedback(Haptics.Event.Tick)
    }

    /** A long press on a number key: a pencil mark for one digit without a trip to the Notes switch. */
    fun hold(digit: Int) = mutating {
        if (!prefs.numberFirst) {
            toggleNote(digit)
            return@mutating
        }
        if (!canPlay) return@mutating
        mode = InputMode.Pencil
        armed = digit
        game = game.copy(selected = null)
        feedback(Haptics.Event.Toggle)
    }

    /**
     * A tap on the board. With a digit picked up it goes in an open cell; on a cell that already holds
     * a digit, that digit is picked up instead, so nothing right is ever written over by a stray tap.
     */
    fun tap(cell: Int) = mutating {
        val digit = armedDigit
        if (digit == null) {
            select(cell)
            return@mutating
        }
        select(cell, haptic = false)
        val held = game.digit(cell)
        if (held == 0 || (prefs.checkMistakes && game.isWrong(cell) && held != digit)) {
            enter(digit)
            if (mode == InputMode.Pen && digit in finishedDigits) armed = null
        } else if (held != digit) {
            armed = held
            feedback(Haptics.Event.Tick)
        }
    }

    /** Publish again after a play setting this session reads has changed (number first turned on or off). */
    fun refresh() = mutating { }

    /** Toggles a pencil mark whatever the mode (Shift or Option with a digit). */
    fun note(digit: Int) = mutating {
        val cell = game.selected
        if (!canPlay || cell == null) return@mutating
        if (game.isGiven(cell)) {
            feedback(Haptics.Event.Deny)
            return@mutating
        }
        toggleNote(digit, cell)
    }

    /**
     * Toggle the pencil mark for [digit] in the selected cell, whatever the input mode: a long press
     * on a number key, so one note never costs two trips to the Notes switch. The mode is left alone.
     */
    fun toggleNote(digit: Int) = mutating {
        val cell = selected
        if (isPaused || isSolved || cell == null || digit !in 1..9) return@mutating
        toggleNote(digit, cell)
    }

    internal fun toggleNote(digit: Int, cell: Int) {
        if (game.digit(cell) != 0) {
            feedback(Haptics.Event.Deny)
            return
        }
        remember(listOf(cell))
        val bit = Board.bit(digit)
        val notes = game.notes.toMutableList()
        if (game.autoNotes) {
            val isAuto = game.autoCandidates(cell) and bit != 0
            val isShown = game.displayedNotes(cell) and bit != 0
            val hidden = (game.autoNotesHidden ?: List(81) { 0 }).toMutableList()
            if (isShown) {
                if (isAuto) hidden[cell] = hidden[cell] or bit
                notes[cell] = notes[cell] and bit.inv()
            } else {
                if (isAuto) hidden[cell] = hidden[cell] and bit.inv() else notes[cell] = notes[cell] or bit
            }
            game = game.copy(notes = notes, autoNotesHidden = if (hidden.any { it != 0 }) hidden else null)
        } else {
            notes[cell] = notes[cell] xor bit
            game = game.copy(notes = notes)
        }
        game = game.copy(usedNotes = true)
        feedback(Haptics.Event.Note)
        commit()
    }

    private fun write(digit: Int, cell: Int, fromHint: Boolean = false) {
        val bit = Board.bit(digit)
        val wrong = digit != game.solution[cell]
        // A wrong digit shown as wrong must not wipe pencil marks that may still be right.
        val clean = (prefs.autoCleanNotes || game.autoNotes) && (!wrong || !prefs.checkMistakes)
        val touchedPeers = if (clean) Board.peers[cell].filter { game.notes[it] and bit != 0 } else emptyList()
        remember(listOf(cell) + touchedPeers)
        if (fromHint) hintedCell = cell
        val values = game.values.toMutableList()
        val notes = game.notes.toMutableList()
        val hidden = game.autoNotesHidden?.toMutableList()
        values[cell] = digit
        notes[cell] = 0
        hidden?.set(cell, 0)
        for (peer in touchedPeers) notes[peer] = notes[peer] and bit.inv()
        game = game.copy(
            values = values,
            notes = notes,
            autoNotesHidden = hidden,
            mistakes = if (wrong && !fromHint) game.mistakes + 1 else game.mistakes,
        )
        if (!fromHint) hint = null

        val pulseBefore = pulse.id
        if (game.isSolved) {
            solve(lastCell = cell)
        } else if (wrong && prefs.checkMistakes) {
            shake = Shake(cell, shake.id + 1)
            cellShakeCounts[cell] += 1
            feedback(Haptics.Event.Mistake)
        } else if (game.filledCount == 81) {
            notQuite += 1
            feedback(Haptics.Event.Mistake)
        } else {
            celebrate(cell, digit)
        }
        // Pop the written digit unless a completion pulse is already animating this cell on the same frame.
        if (pulse.id == pulseBefore || pulse.delays[cell] == null) cellEntryCounts[cell] += 1
        commit()
    }

    /** Light up rows, columns and boxes that just closed cleanly, and a digit with all nine placed. */
    private fun celebrate(cell: Int, digit: Int) {
        val units = listOf(Board.rows[Board.row(cell)], Board.cols[Board.col(cell)], Board.boxes[Board.box(cell)])
        val closed = units.filter { unit ->
            val digits = unit.map { game.digit(it) }
            0 !in digits && digits.toSet().size == 9
        }
        if (closed.isNotEmpty()) {
            val delays = LinkedHashMap<Int, Double>()
            for (unit in closed) for (index in unit) delays[index] = distance(cell, index) * 0.045
            emitPulse(delays, strength = 0.3)
            feedback(Haptics.Event.UnitComplete)
        } else if (digit in finishedDigits) {
            val cells = (0 until 81).filter { game.digit(it) == digit }
            emitPulse(cells.associateWith { distance(cell, it) * 0.03 }, strength = 0.24)
            feedback(Haptics.Event.DigitComplete)
        } else {
            feedback(Haptics.Event.Place)
        }
    }

    private fun solve(lastCell: Int) {
        isSolved = true
        hint = null
        game = game.copy(completed = true, selected = null)
        emitPulse((0 until 81).associateWith { distance(lastCell, it) * 0.045 }, strength = 0.45)
        feedback(Haptics.Event.Solved)
        syncClock()
    }

    private fun emitPulse(delays: Map<Int, Double>, strength: Double) {
        pulse = Pulse(id = pulse.id + 1, delays = delays, strength = strength)
        for (index in delays.keys) cellPulseCounts[index] += 1
    }

    private fun distance(a: Int, b: Int): Double {
        val dr = (Board.row(a) - Board.row(b)).toDouble()
        val dc = (Board.col(a) - Board.col(b)).toDouble()
        return sqrt(dr * dr + dc * dc)
    }

    fun erase() = mutating {
        val cell = game.selected
        if (!canPlay || cell == null) return@mutating
        if (game.isGiven(cell)) {
            feedback(Haptics.Event.Deny)
            return@mutating
        }
        if (game.values[cell] != 0) {
            remember(listOf(cell))
            game = game.copy(values = game.values.with(cell, 0))
            hint = null
        } else if (game.displayedNotes(cell) != 0) {
            remember(listOf(cell))
            game = game.copy(notes = game.notes.with(cell, 0))
            if (game.autoNotes) {
                val hidden = (game.autoNotesHidden ?: List(81) { 0 }).toMutableList()
                hidden[cell] = hidden[cell] or game.autoCandidates(cell)
                game = game.copy(autoNotesHidden = hidden)
            }
        } else {
            feedback(Haptics.Event.Deny)
            return@mutating
        }
        feedback(Haptics.Event.Erase)
        commit()
    }

    fun undo() = mutating {
        val move = if (canPlay) game.history.lastOrNull() else null
        if (move == null) {
            feedback(Haptics.Event.Deny)
            return@mutating
        }
        game = game.copy(history = game.history.dropLast(1))
        redoStack.add(capture(move.cells.map { it.index }))
        restore(move)
        feedback(Haptics.Event.Undo)
        commit()
    }

    /** Puts back the last undone move. Any new move clears what there was to redo. */
    fun redo() = mutating {
        val move = if (canPlay) redoStack.removeLastOrNull() else null
        if (move == null) {
            feedback(Haptics.Event.Deny)
            return@mutating
        }
        appendHistory(capture(move.cells.map { it.index }))
        restore(move)
        val last = move.cells.firstOrNull()?.index
        if (game.isSolved && last != null) solve(lastCell = last) else feedback(Haptics.Event.Undo)
        commit()
    }

    val canUndo: Boolean get() = game.history.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    private fun restore(move: Move) {
        val values = game.values.toMutableList()
        val notes = game.notes.toMutableList()
        var hidden = game.autoNotesHidden
        for (snap in move.cells) {
            values[snap.index] = snap.value
            notes[snap.index] = snap.notes
            val autoHidden = snap.autoHidden
            if (autoHidden != null) {
                val next = (hidden ?: List(81) { 0 }).toMutableList()
                next[snap.index] = autoHidden
                hidden = if (next.any { it != 0 }) next else null
            }
        }
        game = game.copy(values = values, notes = notes, autoNotesHidden = hidden, selected = move.cells.firstOrNull()?.index ?: game.selected)
        hint = null
    }

    /**
     * Toggle live auto-notes on or off. When on, every open cell with 2+ options shows its candidates;
     * turning it off removes all auto-notes while keeping the player's own manual notes.
     */
    fun setAutoNotes(on: Boolean) = mutating {
        if (!canPlay || game.autoNotes == on) return@mutating
        if (on) {
            game = game.copy(autoNotes = true, autoNotesOverlay = true, autoNotesHidden = null, usedNotes = true)
        } else {
            // Legacy saves (before overlay auto-notes) wrote auto-candidates directly into `notes`.
            if (game.autoNotesOverlay != true) {
                val open = (0 until 81).filter { game.digit(it) == 0 && game.notes[it] != 0 }
                if (open.isNotEmpty()) {
                    remember(open)
                    val notes = game.notes.toMutableList()
                    for (index in open) notes[index] = 0
                    game = game.copy(notes = notes)
                }
                game = game.copy(autoNotesOverlay = true)
            }
            game = game.copy(autoNotes = false, autoNotesHidden = null)
        }
        feedback(Haptics.Event.Toggle)
        commit()
    }

    /** Clear the grid. The clock, mistakes and hints carry on, so restarting never buys a better time. */
    fun restart() = mutating {
        // A solved game has a record already; restarting it would leave an orphan in progress.
        if (isSolved) return@mutating
        val fresh = SavedGame(
            game.kind,
            Puzzle(givens = game.givens, solution = game.solution, difficulty = game.difficulty, hardest = null, seed = ""),
            updatedAt = clock.now(),
        )
        game = fresh.copy(
            elapsed = elapsed(),
            mistakes = game.mistakes,
            hintsUsed = game.hintsUsed,
            usedNotes = game.usedNotes,
        )
        loggedValues = game.values
        resumedAt = null
        isPaused = false
        isSolved = false
        hint = null
        mode = InputMode.Pen
        armed = null
        redoStack.clear()
        feedback(Haptics.Event.Undo)
        syncClock()
        commit()
    }

    /**
     * Take a board merged with moves from another device (phase-2 sync, `ProgressMerge` on iOS):
     * every move made on this screen is in it. The store already holds the copy, so nothing is saved.
     * The undo history starts empty, the clock carries on from the copy's time, and the selection and
     * pause stay as they are on this screen.
     */
    fun adopt(remote: SavedGame) = mutating {
        if (remote.id != game.id || isSolved || remote.completed) return@mutating
        val selection = game.selected
        game = remote.copy(history = emptyList(), selected = selection ?: remote.selected)
        if (resumedAt != null) resumedAt = clock.now()
        redoStack.clear()
        hint = null
    }

    // Hints

    fun requestHint() = mutating {
        if (!canPlay) return@mutating
        if (hint != null) {
            hint = null
            return@mutating
        }
        feedback(Haptics.Event.Press)
        val again = paidHintAgain()
        if (again != null) {
            show(again)
            return@mutating
        }
        game = game.copy(hintsUsed = game.hintsUsed + 1)
        show(nextHint())
        commit()
    }

    /** The last hint, when the board has not changed since and the player has not asked about another cell. */
    private fun paidHintAgain(): Hint? {
        val paid = paidHint?.takeIf { it.board == game.board } ?: return null
        val cell = game.selected
        return if (cell == null || cell in paid.hint.subjectCells) paid.hint else null
    }

    private fun nextHint(): Hint {
        val wrong = (0 until 81).filter { game.isWrong(it) }.toMutableList()
        if (wrong.isNotEmpty()) {
            val idx = wrong.indexOf(game.selected ?: -1)
            if (idx > 0) wrong[idx] = wrong[0].also { wrong[0] = wrong[idx] }
            return Hint(Hint.Kind.Mistake(wrong))
        }
        // Start past what the player has already crossed off; the placement at the end always stays.
        val steps = Grader.hintSteps(game.board, preferredCell = game.selected)
            .dropWhile { it.placement == null && isCrossedOff(it) }
        if (steps.isEmpty()) {
            val cell = game.selected?.takeIf { game.digit(it) == 0 }
                ?: (0 until 81).firstOrNull { game.digit(it) == 0 } ?: 0
            return Hint(Hint.Kind.Reveal(cell, game.solution[cell], Hint.Stage.Nudge))
        }
        // A placement opens with a gentle nudge so the player can spot the answer first; an elimination
        // opens in detail, with its pattern and struck-out marks visible.
        return Hint(Hint.Kind.Steps(steps, 0, if (steps[0].placement == null) Hint.Stage.Detail else Hint.Stage.Nudge))
    }

    /** Shows a hint and moves the selection to what it is about, or away when that would give it away. */
    private fun show(next: Hint) {
        hint = next
        game = game.copy(selected = (next.kind as? Hint.Kind.Mistake)?.cells?.firstOrNull() ?: next.targetCell)
    }

    /** True when the player's notes already show everything a step would rule out. */
    private fun isCrossedOff(step: Step): Boolean = step.eliminations.all {
        val shown = game.displayedNotes(it.cell)
        shown != 0 && shown and Board.bit(it.digit) == 0
    }

    /** True when advancing an elimination step will visibly cross off at least one displayed note. */
    fun hintAffectsNotes(step: Step): Boolean =
        step.eliminations.any { game.displayedNotes(it.cell) and Board.bit(it.digit) != 0 }

    /** The banner's main button: reveal explanation, apply elimination & advance, place the digit, or clear mistakes. */
    fun advanceHint() = mutating {
        val current = hint
        if (!canPlay || current == null) return@mutating
        when (val kind = current.kind) {
            is Hint.Kind.Mistake -> {
                hint = null
                game = game.copy(selected = kind.cells.firstOrNull())
                remember(kind.cells)
                val values = game.values.toMutableList()
                for (cell in kind.cells) values[cell] = 0
                game = game.copy(values = values)
                feedback(Haptics.Event.Erase)
                commit()
            }

            is Hint.Kind.Reveal -> {
                if (kind.stage == Hint.Stage.Nudge) {
                    hint = Hint(Hint.Kind.Reveal(kind.cell, kind.digit, Hint.Stage.Detail))
                    game = game.copy(selected = kind.cell)
                    feedback(Haptics.Event.Tick)
                } else {
                    hint = null
                    game = game.copy(selected = kind.cell)
                    write(kind.digit, kind.cell, fromHint = true)
                }
            }

            is Hint.Kind.Steps -> {
                val currentStep = kind.steps[kind.index]
                val placement = currentStep.placement
                if (placement == null) {
                    applyEliminationsToNotes(currentStep.eliminations)
                    if (kind.index + 1 < kind.steps.size) {
                        val nextStep = kind.steps[kind.index + 1]
                        hint = Hint(Hint.Kind.Steps(kind.steps, kind.index + 1, Hint.Stage.Detail))
                        game = game.copy(selected = nextStep.placement?.cell)
                        feedback(Haptics.Event.Tick)
                    } else {
                        hint = null
                    }
                } else if (kind.stage == Hint.Stage.Nudge) {
                    hint = Hint(Hint.Kind.Steps(kind.steps, kind.index, Hint.Stage.Detail))
                    game = game.copy(selected = placement.cell)
                    feedback(Haptics.Event.Tick)
                } else {
                    hint = null
                    game = game.copy(selected = placement.cell)
                    write(placement.digit, placement.cell, fromHint = true)
                }
            }
        }
    }

    /** Step backward in a multi-step hint chain so the player can re-read an earlier elimination. */
    fun retreatHint() = mutating {
        val kind = hint?.kind as? Hint.Kind.Steps
        if (!canPlay || kind == null || kind.index <= 0) return@mutating
        val prev = kind.steps[kind.index - 1]
        hint = Hint(Hint.Kind.Steps(kind.steps, kind.index - 1, Hint.Stage.Detail))
        game = game.copy(selected = prev.placement?.cell)
        feedback(Haptics.Event.Tick)
    }

    fun dismissHint() = mutating {
        hint = null
    }

    private fun applyEliminationsToNotes(eliminations: List<Step.Elimination>) {
        if (eliminations.isEmpty()) return
        val changedCells = eliminations
            .filter { game.displayedNotes(it.cell) and Board.bit(it.digit) != 0 }
            .map { it.cell }
            .distinct()
        if (changedCells.isEmpty()) return
        remember(changedCells)
        for (elim in eliminations) {
            val bit = Board.bit(elim.digit)
            game = game.copy(notes = game.notes.with(elim.cell, game.notes[elim.cell] and bit.inv()))
            if (game.autoNotes && game.autoCandidates(elim.cell) and bit != 0) {
                val hidden = (game.autoNotesHidden ?: List(81) { 0 }).toMutableList()
                hidden[elim.cell] = hidden[elim.cell] or bit
                game = game.copy(autoNotesHidden = hidden)
            }
        }
        commit()
    }

    // Plumbing

    /** Records a new move for undo. A new move ends any chance to redo. */
    private fun remember(cells: List<Int>) {
        appendHistory(capture(cells))
        redoStack.clear()
    }

    private fun capture(cells: List<Int>): Move = Move(
        cells.map { CellSnapshot(index = it, value = game.values[it], notes = game.notes[it], autoHidden = game.autoNotesHidden?.get(it) ?: 0) },
    )

    private fun appendHistory(move: Move) {
        val history = game.history + move
        game = game.copy(history = if (history.size > HISTORY_CAP) history.drop(history.size - HISTORY_CAP) else history)
    }

    /** Stop saving: the store has let go of this game, and the screen closing must not bring it back. */
    fun abandon() {
        isAbandoned = true
    }

    private fun commit() {
        if (isAbandoned) return
        logChanges()
        persist(snapshot)
    }

    /**
     * Add what changed since the last save to the solve log: a write, an erasure, an undo, whatever
     * moved the digits.
     */
    private fun logChanges() {
        if (game.values == loggedValues) return
        val log = (game.log ?: emptyList()).toMutableList()
        val seconds = elapsed().toInt()
        for (cell in 0 until 81) {
            if (game.values[cell] == loggedValues[cell] || log.size >= SolveLog.CAP) continue
            log += SolveLog.Event(seconds, cell, game.values[cell], byHint = cell == hintedCell).packed
        }
        game = game.copy(log = log)
        loggedValues = game.values
        hintedCell = null
    }

    /** The game with the clock folded in, for saving or finishing. */
    val snapshot: SavedGame get() = game.copy(elapsed = elapsed())

    private fun snapshotState() = State(
        game = game,
        mode = mode,
        pulse = pulse,
        shake = shake,
        cellEntry = cellEntry,
        cellPulse = cellPulse,
        cellShake = cellShake,
        notQuite = notQuite,
        hint = hint,
        isPaused = isPaused,
        isSolved = isSolved,
        resumedAt = resumedAt,
        canUndo = canUndo,
        canRedo = canRedo,
        armedDigit = armedDigit,
    )

    private fun publish() {
        _state.value = snapshotState()
    }

    /** Runs an intent, then publishes the new state, however the intent returns. */
    private inline fun mutating(block: () -> Unit) {
        try {
            block()
        } finally {
            publish()
        }
    }

    private companion object {
        const val HISTORY_CAP = 400

        fun focusDigit(game: SavedGame): Int? {
            val s = game.selected ?: return null
            val d = game.digit(s)
            return if (d == 0) null else d
        }

        fun finishedDigits(game: SavedGame): Set<Int> {
            val counts = game.digitCounts
            return (1..9).filter { d -> counts[d] == 9 && (0 until 81).none { game.digit(it) == d && game.conflicts(it) } }.toSet()
        }

        /** Seconds the clock has run since [started], or none if it is stopped or the device's clock went back. */
        fun secondsSince(started: Instant?, now: Instant): Double =
            if (started == null) 0.0 else maxOf(0.0, secondsBetween(started, now))

        fun List<Int>.with(index: Int, value: Int): List<Int> = toMutableList().also { it[index] = value }
    }
}
