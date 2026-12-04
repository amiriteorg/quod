package app.quod.games.ui.sample

import android.os.SystemClock
import app.quod.games.ui.state.Cells
import app.quod.games.ui.state.Difficulty
import app.quod.games.ui.state.Feedback
import app.quod.games.ui.state.GameClock
import app.quod.games.ui.state.GameController
import app.quod.games.ui.state.GameUiState
import app.quod.games.ui.state.HapticEvent
import app.quod.games.ui.state.Hint
import app.quod.games.ui.state.InputMode
import app.quod.games.ui.state.PlayPreferences
import app.quod.games.ui.state.Pulse
import app.quod.games.ui.state.PuzzleKind
import app.quod.games.ui.state.Step
import app.quod.games.ui.state.Technique
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.sqrt

/** A game as the sample store keeps it: `SavedGame` minus what only persistence needs. */
internal class SampleGame(
    val id: String,
    val kind: PuzzleKind,
    val difficulty: Difficulty,
    val givens: List<Int>,
    val solution: List<Int>,
) {
    val values = IntArray(81)
    val notes = IntArray(81)
    val autoHidden = IntArray(81)
    var elapsed = 0.0
    var mistakes = 0
    var hintsUsed = 0
    var usedNotes = false
    var autoNotes = false
    var completed = false
    var selected: Int? = if (givens[40] == 0) 40 else givens.indexOf(0).takeIf { it >= 0 }
    var updatedAt: java.time.Instant = java.time.Instant.now()
    val history = ArrayList<List<Snap>>()

    data class Snap(val index: Int, val value: Int, val notes: Int, val autoHidden: Int)

    fun digit(i: Int) = if (givens[i] != 0) givens[i] else values[i]
    fun isGiven(i: Int) = givens[i] != 0
    fun isWrong(i: Int) = givens[i] == 0 && values[i] != 0 && values[i] != solution[i]
    val isSolved: Boolean get() = (0 until 81).all { digit(it) == solution[it] }
    val filledCount: Int get() = (0 until 81).count { digit(it) != 0 }

    fun candidates(i: Int): Int {
        if (digit(i) != 0) return 0
        var used = 0
        for (p in Cells.peers[i]) digit(p).let { if (it != 0) used = used or Cells.bit(it) }
        return 0x1FF and used.inv()
    }

    fun autoCandidates(i: Int): Int = candidates(i).let { if (Integer.bitCount(it) >= 2) it else 0 }

    fun displayedNotes(i: Int): Int {
        if (digit(i) != 0) return 0
        if (!autoNotes) return notes[i]
        return (autoCandidates(i) and autoHidden[i].inv()) or notes[i]
    }

    val progress: Double
        get() {
            val open = givens.count { it == 0 }
            return if (open == 0) 1.0 else (0 until 81).count { givens[it] == 0 && values[it] != 0 }.toDouble() / open
        }
}

/**
 * A sample `GameSession`, so the Play screen can be driven and checked before `:game` is wired in.
 * It follows the Swift input rules (pen and pencil, tidy notes, mistakes, undo and redo, closed-unit
 * and finished-digit pulses, the solve) closely. Its hints are a small finder (mistakes, then
 * pointing when auto notes are on, then singles, then a reveal), not the real grader.
 */
internal class SampleGameController(
    private val game: SampleGame,
    private val feedback: Feedback,
    private val prefs: () -> PlayPreferences,
    private val persist: (SampleGame) -> Unit,
) : GameController {
    private var mode = InputMode.Pen
    private var pulse = Pulse.None
    private val cellEntry = IntArray(81)
    private val cellPulse = IntArray(81)
    private val cellShake = IntArray(81)
    private var notQuite = 0
    private var hint: Hint? = null
    private var isPaused = false
    private var isSolved = game.completed
    private var isActive = false
    private var runningSince: Long? = null
    private val redoStack = ArrayList<List<SampleGame.Snap>>()

    private val _state = MutableStateFlow(snapshot())
    override val state: StateFlow<GameUiState> = _state

    private val canPlay get() = !isPaused && !isSolved

    val elapsedNow: Double get() = game.elapsed + (runningSince?.let { (SystemClock.elapsedRealtime() - it) / 1000.0 } ?: 0.0)

    val model: SampleGame get() = game

    private fun snapshot(): GameUiState {
        val h = hint
        val affects = h?.step?.let { step -> step.eliminations.any { game.displayedNotes(it.cell) and Cells.bit(it.digit) != 0 } } ?: false
        return GameUiState(
            id = game.id, kind = game.kind, difficulty = game.difficulty,
            givens = game.givens, solution = game.solution,
            values = game.values.toList(),
            notes = List(81) { game.displayedNotes(it) },
            selected = game.selected, mode = mode,
            mistakes = game.mistakes, hintsUsed = game.hintsUsed, autoNotes = game.autoNotes,
            clock = GameClock(game.elapsed, runningSince),
            hint = h, hintAffectsNotes = affects,
            isPaused = isPaused, isSolved = isSolved,
            canUndo = game.history.isNotEmpty(), canRedo = redoStack.isNotEmpty(),
            pulse = pulse, cellEntry = cellEntry.toList(), cellPulse = cellPulse.toList(), cellShake = cellShake.toList(),
            notQuite = notQuite,
        )
    }

    private fun publish() {
        _state.value = snapshot()
    }

    private fun commit() {
        game.updatedAt = java.time.Instant.now()
        val banked = game.elapsed
        game.elapsed = elapsedNow
        persist(game)
        game.elapsed = banked
        publish()
    }

    // MARK: Clock

    override fun setActive(active: Boolean) {
        isActive = active
        syncClock()
        publish()
    }

    override fun pause() {
        if (isSolved || isPaused) return
        isPaused = true
        hint = null
        syncClock()
        publish()
    }

    override fun togglePause() {
        if (isSolved) return
        isPaused = !isPaused
        hint = null
        feedback.play(HapticEvent.Toggle)
        syncClock()
        publish()
    }

    private fun syncClock() {
        val shouldRun = isActive && !isPaused && !isSolved
        val since = runningSince
        if (shouldRun && since == null) {
            runningSince = SystemClock.elapsedRealtime()
        } else if (!shouldRun && since != null) {
            game.elapsed += (SystemClock.elapsedRealtime() - since) / 1000.0
            runningSince = null
            persist(game)
        }
    }

    // MARK: Selection

    override fun select(index: Int?, haptic: Boolean) {
        if (!canPlay || game.selected == index) return
        game.selected = index
        if (haptic) feedback.play(HapticEvent.Tick)
        publish()
    }

    override fun moveSelection(rows: Int, cols: Int) {
        val current = game.selected ?: 40
        val r = (Cells.row(current) + rows + 9) % 9
        val c = (Cells.col(current) + cols + 9) % 9
        select(r * 9 + c, true)
    }

    override fun toggleMode() {
        mode = if (mode == InputMode.Pen) InputMode.Pencil else InputMode.Pen
        feedback.play(HapticEvent.Toggle)
        publish()
    }

    // MARK: Input

    override fun enter(digit: Int) {
        val cell = game.selected ?: return
        if (!canPlay) return
        if (game.isGiven(cell)) { feedback.play(HapticEvent.Deny); return }
        if (mode == InputMode.Pencil) { toggleNote(digit, cell); return }
        if (game.values[cell] == digit) return
        write(digit, cell, fromHint = false)
    }

    override fun toggleNote(digit: Int) {
        val cell = game.selected ?: return
        if (!canPlay || digit !in 1..9) return
        if (game.isGiven(cell)) { feedback.play(HapticEvent.Deny); return }
        toggleNote(digit, cell)
    }

    private fun toggleNote(digit: Int, cell: Int) {
        if (game.digit(cell) != 0) { feedback.play(HapticEvent.Deny); return }
        remember(listOf(cell))
        val bit = Cells.bit(digit)
        if (game.autoNotes) {
            val isAuto = game.autoCandidates(cell) and bit != 0
            val isShown = game.displayedNotes(cell) and bit != 0
            if (isShown) {
                if (isAuto) game.autoHidden[cell] = game.autoHidden[cell] or bit
                game.notes[cell] = game.notes[cell] and bit.inv()
            } else if (isAuto) {
                game.autoHidden[cell] = game.autoHidden[cell] and bit.inv()
            } else {
                game.notes[cell] = game.notes[cell] or bit
            }
        } else {
            game.notes[cell] = game.notes[cell] xor bit
        }
        game.usedNotes = true
        feedback.play(HapticEvent.Note)
        commit()
    }

    private fun write(digit: Int, cell: Int, fromHint: Boolean) {
        val p = prefs()
        val bit = Cells.bit(digit)
        val wrong = digit != game.solution[cell]
        val clean = (p.autoCleanNotes || game.autoNotes) && (!wrong || !p.checkMistakes)
        val touched = if (clean) Cells.peers[cell].filter { game.notes[it] and bit != 0 } else emptyList()
        remember(listOf(cell) + touched)
        game.values[cell] = digit
        game.notes[cell] = 0
        game.autoHidden[cell] = 0
        for (peer in touched) game.notes[peer] = game.notes[peer] and bit.inv()
        if (wrong && !fromHint) game.mistakes++
        if (!fromHint) hint = null

        val pulseBefore = pulse.id
        when {
            game.isSolved -> solve(cell)
            wrong && p.checkMistakes -> {
                cellShake[cell]++
                feedback.play(HapticEvent.Mistake)
            }
            game.filledCount == 81 -> {
                notQuite++
                feedback.play(HapticEvent.Mistake)
            }
            else -> celebrate(cell, digit)
        }
        if (pulse.id == pulseBefore || pulse.delays[cell] == null) cellEntry[cell]++
        commit()
    }

    private fun celebrate(cell: Int, digit: Int) {
        val units = listOf(Cells.rows[Cells.row(cell)], Cells.cols[Cells.col(cell)], Cells.boxes[Cells.box(cell)])
        val closed = units.filter { unit -> unit.map(game::digit).let { d -> 0 !in d && d.toSet().size == 9 } }
        if (closed.isNotEmpty()) {
            val delays = HashMap<Int, Double>()
            for (unit in closed) for (i in unit) delays[i] = distance(cell, i) * 0.045
            emitPulse(delays, 0.3)
            feedback.play(HapticEvent.UnitComplete)
        } else if ((0 until 81).count { game.digit(it) == digit } == 9) {
            val cells = (0 until 81).filter { game.digit(it) == digit }
            emitPulse(cells.associateWith { distance(cell, it) * 0.03 }, 0.24)
            feedback.play(HapticEvent.DigitComplete)
        } else {
            feedback.play(HapticEvent.Place)
        }
    }

    private fun solve(lastCell: Int) {
        isSolved = true
        hint = null
        game.completed = true
        game.selected = null
        emitPulse((0 until 81).associateWith { distance(lastCell, it) * 0.045 }, 0.45)
        feedback.play(HapticEvent.Solved)
        syncClock()
    }

    private fun emitPulse(delays: Map<Int, Double>, strength: Double) {
        pulse = Pulse(pulse.id + 1, delays, strength)
        for (i in delays.keys) cellPulse[i]++
    }

    private fun distance(a: Int, b: Int): Double {
        val dr = (Cells.row(a) - Cells.row(b)).toDouble()
        val dc = (Cells.col(a) - Cells.col(b)).toDouble()
        return sqrt(dr * dr + dc * dc)
    }

    override fun erase() {
        val cell = game.selected ?: return
        if (!canPlay) return
        if (game.isGiven(cell)) { feedback.play(HapticEvent.Deny); return }
        if (game.values[cell] != 0) {
            remember(listOf(cell))
            game.values[cell] = 0
            hint = null
        } else if (game.displayedNotes(cell) != 0) {
            remember(listOf(cell))
            game.notes[cell] = 0
            if (game.autoNotes) game.autoHidden[cell] = game.autoHidden[cell] or game.autoCandidates(cell)
        } else {
            feedback.play(HapticEvent.Deny)
            return
        }
        feedback.play(HapticEvent.Erase)
        commit()
    }

    override fun undo() {
        if (!canPlay || game.history.isEmpty()) { feedback.play(HapticEvent.Deny); return }
        val move = game.history.removeAt(game.history.lastIndex)
        redoStack += capture(move.map { it.index })
        restore(move)
        feedback.play(HapticEvent.Undo)
        commit()
    }

    override fun redo() {
        if (!canPlay || redoStack.isEmpty()) { feedback.play(HapticEvent.Deny); return }
        val move = redoStack.removeAt(redoStack.lastIndex)
        game.history += capture(move.map { it.index })
        restore(move)
        if (game.isSolved) solve(move.first().index) else feedback.play(HapticEvent.Undo)
        commit()
    }

    private fun restore(move: List<SampleGame.Snap>) {
        for (snap in move) {
            game.values[snap.index] = snap.value
            game.notes[snap.index] = snap.notes
            game.autoHidden[snap.index] = snap.autoHidden
        }
        game.selected = move.firstOrNull()?.index ?: game.selected
        hint = null
    }

    override fun setAutoNotes(on: Boolean) {
        if (!canPlay || game.autoNotes == on) return
        game.autoNotes = on
        game.autoHidden.fill(0)
        if (on) game.usedNotes = true
        feedback.play(HapticEvent.Toggle)
        commit()
    }

    override fun restart() {
        if (isSolved) return
        game.values.fill(0)
        game.notes.fill(0)
        game.autoHidden.fill(0)
        game.history.clear()
        redoStack.clear()
        hint = null
        mode = InputMode.Pen
        isPaused = false
        feedback.play(HapticEvent.Undo)
        syncClock()
        commit()
    }

    // MARK: Hints

    override fun requestHint() {
        if (!canPlay) return
        if (hint != null) { hint = null; publish(); return }
        game.hintsUsed++
        feedback.play(HapticEvent.Press)
        val wrong = (0 until 81).filter(game::isWrong).toMutableList()
        if (wrong.isNotEmpty()) {
            game.selected?.let { s -> wrong.indexOf(s).takeIf { it > 0 }?.let { wrong[it] = wrong[0]; wrong[0] = s } }
            hint = Hint(Hint.Kind.Mistake(wrong))
            game.selected = wrong[0]
        } else {
            val steps = SampleHints.steps(game)
            when {
                steps.isEmpty() -> {
                    val cell = game.selected?.takeIf { game.digit(it) == 0 } ?: (0 until 81).first { game.digit(it) == 0 }
                    hint = Hint(Hint.Kind.Reveal(cell, game.solution[cell], Hint.Stage.Nudge))
                    game.selected = cell
                }
                steps[0].placement != null -> {
                    hint = Hint(Hint.Kind.Steps(steps, 0, Hint.Stage.Nudge))
                    game.selected = if (steps[0].technique == Technique.HiddenSingle) null else steps[0].placement?.cell
                }
                else -> {
                    hint = Hint(Hint.Kind.Steps(steps, 0, Hint.Stage.Detail))
                    game.selected = null
                }
            }
        }
        commit()
    }

    override fun advanceHint() {
        val current = hint ?: return
        if (!canPlay) return
        when (val k = current.kind) {
            is Hint.Kind.Mistake -> {
                hint = null
                game.selected = k.cells.firstOrNull()
                remember(k.cells)
                for (c in k.cells) game.values[c] = 0
                feedback.play(HapticEvent.Erase)
                commit()
            }
            is Hint.Kind.Reveal -> if (k.stage == Hint.Stage.Nudge) {
                hint = Hint(k.copy(stage = Hint.Stage.Detail))
                game.selected = k.cell
                feedback.play(HapticEvent.Tick)
                publish()
            } else {
                hint = null
                game.selected = k.cell
                write(k.digit, k.cell, fromHint = true)
            }
            is Hint.Kind.Steps -> {
                val step = k.steps[k.index]
                val placement = step.placement
                if (placement == null) {
                    applyEliminations(step.eliminations)
                    if (k.index + 1 < k.steps.size) {
                        hint = Hint(Hint.Kind.Steps(k.steps, k.index + 1, Hint.Stage.Detail))
                        game.selected = k.steps[k.index + 1].placement?.cell
                        feedback.play(HapticEvent.Tick)
                    } else {
                        hint = null
                    }
                    publish()
                } else if (k.stage == Hint.Stage.Nudge) {
                    hint = Hint(k.copy(stage = Hint.Stage.Detail))
                    game.selected = placement.cell
                    feedback.play(HapticEvent.Tick)
                    publish()
                } else {
                    hint = null
                    game.selected = placement.cell
                    write(placement.digit, placement.cell, fromHint = true)
                }
            }
        }
    }

    override fun retreatHint() {
        val k = hint?.kind as? Hint.Kind.Steps ?: return
        if (!canPlay || k.index == 0) return
        hint = Hint(Hint.Kind.Steps(k.steps, k.index - 1, Hint.Stage.Detail))
        game.selected = k.steps[k.index - 1].placement?.cell
        feedback.play(HapticEvent.Tick)
        publish()
    }

    override fun dismissHint() {
        hint = null
        publish()
    }

    private fun applyEliminations(eliminations: List<Step.Elimination>) {
        val changed = eliminations.filter { game.displayedNotes(it.cell) and Cells.bit(it.digit) != 0 }.map { it.cell }.distinct()
        if (changed.isEmpty()) return
        remember(changed)
        for (e in eliminations) {
            val bit = Cells.bit(e.digit)
            game.notes[e.cell] = game.notes[e.cell] and bit.inv()
            if (game.autoNotes && game.autoCandidates(e.cell) and bit != 0) game.autoHidden[e.cell] = game.autoHidden[e.cell] or bit
        }
        commit()
    }

    // MARK: Plumbing

    private fun remember(cells: List<Int>) {
        game.history += capture(cells)
        if (game.history.size > 400) game.history.removeAt(0)
        redoStack.clear()
    }

    private fun capture(cells: List<Int>) = cells.map { SampleGame.Snap(it, game.values[it], game.notes[it], game.autoHidden[it]) }
}

/** A tiny hint finder for the sample: enough to show every hint visual, not the real grader. */
internal object SampleHints {
    private fun cellName(i: Int) = "row ${Cells.row(i) + 1}, column ${Cells.col(i) + 1}"

    private fun unitName(unit: List<Int>): String {
        val first = unit[0]
        return when {
            unit.all { Cells.row(it) == Cells.row(first) } -> "row ${Cells.row(first) + 1}"
            unit.all { Cells.col(it) == Cells.col(first) } -> "column ${Cells.col(first) + 1}"
            else -> "box ${Cells.box(first) + 1}"
        }
    }

    fun steps(game: SampleGame): List<Step> {
        val single = { preferred: Int? -> nakedSingle(game, preferred) ?: hiddenSingle(game) ?: nakedSingle(game, null) }
        if (game.autoNotes) pointing(game)?.let { p -> return listOfNotNull(p, single(null)) }
        return listOfNotNull(single(game.selected))
    }

    private fun nakedSingle(game: SampleGame, preferred: Int?): Step? {
        val order = listOfNotNull(preferred) + (0 until 81)
        for (cell in order) {
            if (game.digit(cell) != 0) continue
            val cand = game.candidates(cell)
            if (Integer.bitCount(cand) != 1) continue
            val digit = Integer.numberOfTrailingZeros(cand) + 1
            val blockers = (1..9).filter { it != digit }.mapNotNull { d -> Cells.peers[cell].firstOrNull { game.digit(it) == d } }.distinct().sorted()
            return Step(
                Technique.NakedSingle,
                nudge = "Look at ${cellName(cell)} — only one digit can fit here.",
                text = "Only $digit can go in ${cellName(cell)}.",
                cells = listOf(cell), patternCells = blockers, digits = listOf(digit),
                placement = Step.Placement(cell, digit),
            )
        }
        return null
    }

    private fun hiddenSingle(game: SampleGame): Step? {
        for (unit in Cells.units) for (digit in 1..9) {
            if (unit.any { game.digit(it) == digit }) continue
            val spots = unit.filter { game.digit(it) == 0 && game.candidates(it) and Cells.bit(digit) != 0 }
            if (spots.size != 1) continue
            val cell = spots[0]
            val others = unit.filter { it != cell && game.digit(it) == 0 }.toMutableSet()
            val blockers = ArrayList<Int>()
            val sources = (0 until 81).filter { game.digit(it) == digit }
            while (others.isNotEmpty()) {
                val best = sources.maxByOrNull { s -> others.count { Cells.sees(s, it) } } ?: break
                val covered = others.filter { Cells.sees(best, it) }
                if (covered.isEmpty()) break
                blockers += best
                others -= covered.toSet()
            }
            val label = unitName(unit)
            return Step(
                Technique.HiddenSingle,
                nudge = "Look at $label — $digit only fits in one cell.",
                text = "$digit fits in only one cell of $label.",
                cells = listOf(cell), unit = unit, patternCells = blockers.sorted(), digits = listOf(digit),
                placement = Step.Placement(cell, digit),
            )
        }
        return null
    }

    private fun pointing(game: SampleGame): Step? {
        for (box in 0 until 9) for (digit in 1..9) {
            val bit = Cells.bit(digit)
            val cells = Cells.boxes[box]
            val hits = cells.filter { game.displayedNotes(it) and bit != 0 }
            if (hits.size < 2) continue
            val row = Cells.row(hits[0])
            val col = Cells.col(hits[0])
            val line = when {
                hits.all { Cells.row(it) == row } -> Cells.rows[row] to "row ${row + 1}"
                hits.all { Cells.col(it) == col } -> Cells.cols[col] to "column ${col + 1}"
                else -> continue
            }
            val removed = line.first.filter { Cells.box(it) != box && game.displayedNotes(it) and bit != 0 }
            if (removed.isEmpty()) continue
            return Step(
                Technique.Pointing,
                nudge = "Look at box ${box + 1} — $digit only sits in ${line.second}.",
                text = "In box ${box + 1}, $digit points along ${line.second}.",
                cells = hits + removed, unit = cells, patternCells = hits,
                patternMarks = hits.associateWith { bit }, digits = listOf(digit),
                eliminations = removed.map { Step.Elimination(it, digit) },
            )
        }
        return null
    }
}
