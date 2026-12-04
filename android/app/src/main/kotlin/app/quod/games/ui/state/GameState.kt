package app.quod.games.ui.state

import androidx.compose.runtime.Immutable

/**
 * Everything the Play screen draws, as one immutable snapshot. Mirrors SudokuGame `SavedGame` plus
 * the observable parts of `GameSession` (mode, hint, pause, pulse and per-cell animation triggers).
 */
@Immutable
data class GameUiState(
    val id: String,
    val kind: PuzzleKind,
    val difficulty: Difficulty,
    /** 81 printed clues, 0 for an open cell. `SavedGame.givens`. */
    val givens: List<Int>,
    /** 81 digits of the unique solution. `SavedGame.solution`; used to mark wrong digits. */
    val solution: List<Int>,
    /** 81 digits the player wrote, 0 for none. Givens are not copied here. `SavedGame.values`. */
    val values: List<Int>,
    /**
     * 81 pencil-mark masks as shown (bit `d - 1` for digit `d`): manual notes plus live auto-notes,
     * already resolved. `SavedGame.displayedNotes(at:)` for every cell.
     */
    val notes: List<Int>,
    val selected: Int?,
    val mode: InputMode,
    val mistakes: Int,
    val hintsUsed: Int,
    val autoNotes: Boolean,
    val clock: GameClock,
    val hint: Hint?,
    /** `GameSession.hintAffectsNotes(step)` for the hint's current step: "Apply & next" or "Next". */
    val hintAffectsNotes: Boolean = false,
    val isPaused: Boolean,
    val isSolved: Boolean,
    val canUndo: Boolean,
    val canRedo: Boolean,
    /** The wave of light across cells after a closed unit, a finished digit or the solve. */
    val pulse: Pulse = Pulse.None,
    /** Per-cell monotonic triggers: a bump runs that cell's pop, pulse or shake once. */
    val cellEntry: List<Int> = Zeros,
    val cellPulse: List<Int> = Zeros,
    val cellShake: List<Int> = Zeros,
    /** Bumped when the grid is full but not right (with mistake marks off): shows "Not quite". */
    val notQuite: Int = 0,
) {
    fun digit(index: Int): Int = if (givens[index] != 0) givens[index] else values[index]
    fun isGiven(index: Int): Boolean = givens[index] != 0
    fun isWrong(index: Int): Boolean = givens[index] == 0 && values[index] != 0 && values[index] != solution[index]

    /** The digit under the selection, which the board highlights everywhere. */
    val focusDigit: Int?
        get() = selected?.let { digit(it) }?.takeIf { it != 0 }

    /** How many times each digit appears, indexed 1...9. */
    val digitCounts: IntArray
        get() = IntArray(10).also { counts -> for (i in 0 until 81) counts[digit(i)]++ }

    /** Every filled cell whose digit repeats in its row, column or box (rules only, never the solution). */
    val conflictingCells: Set<Int>
        get() {
            val cells = HashSet<Int>()
            for (unit in Cells.units) {
                val seen = HashMap<Int, Int>()
                for (index in unit) {
                    val d = digit(index)
                    if (d == 0) continue
                    val first = seen[d]
                    if (first != null) {
                        cells += first
                        cells += index
                    } else {
                        seen[d] = index
                    }
                }
            }
            return cells
        }

    /** Digits with all nine placed and none clashing. */
    val finishedDigits: Set<Int>
        get() {
            val counts = digitCounts
            val conflicts = conflictingCells
            return (1..9).filter { d -> counts[d] == 9 && (0 until 81).none { digit(it) == d && it in conflicts } }.toSet()
        }

    /** 0...1, for progress rings. */
    val progress: Double
        get() {
            val open = givens.count { it == 0 }
            if (open == 0) return 1.0
            val done = (0 until 81).count { givens[it] == 0 && values[it] != 0 }
            return done.toDouble() / open
        }

    companion object {
        val Zeros: List<Int> = List(81) { 0 }
    }
}

/**
 * The game clock as data: seconds banked so far, plus when it last started running
 * (`SystemClock.elapsedRealtime()` millis), or null while stopped. `GameSession.elapsed(at:)`.
 */
@Immutable
data class GameClock(val bankedSeconds: Double, val runningSinceMillis: Long?) {
    fun elapsed(nowMillis: Long): Double =
        bankedSeconds + (runningSinceMillis?.let { (nowMillis - it).coerceAtLeast(0) / 1000.0 } ?: 0.0)

    val isRunning: Boolean get() = runningSinceMillis != null
}

/** SudokuGame `Pulse`: a wave of light, with a delay in seconds before each cell lights. */
@Immutable
data class Pulse(val id: Int, val delays: Map<Int, Double>, val strength: Double) {
    companion object {
        val None = Pulse(0, emptyMap(), 0.0)
    }
}

/** SudokuEngine `Step`: one logical step, as a hint can explain it. */
@Immutable
data class Step(
    val technique: Technique,
    /** Where to look, without spoiling the answer. */
    val nudge: String,
    /** Why the step works. */
    val text: String,
    val cells: List<Int>,
    /** The row, column or box that frames the step (empty for multi-house patterns). */
    val unit: List<Int> = emptyList(),
    /** Pattern cells, or blocking proof cells for singles. */
    val patternCells: List<Int> = emptyList(),
    /** Candidate masks to highlight inside each pattern cell. */
    val patternMarks: Map<Int, Int> = emptyMap(),
    val digits: List<Int> = emptyList(),
    val eliminations: List<Elimination> = emptyList(),
    val placement: Placement? = null,
) {
    @Immutable data class Placement(val cell: Int, val digit: Int)
    @Immutable data class Elimination(val cell: Int, val digit: Int)

    val affectedCells: List<Int> get() = eliminations.map { it.cell }.distinct()

    fun eliminatedMask(cell: Int): Int =
        eliminations.fold(0) { mask, e -> if (e.cell == cell) mask or Cells.bit(e.digit) else mask }

    /** "Removes 4 and 7 from 3 cells", or null for placements. */
    val eliminationSummary: String?
        get() {
            if (eliminations.isEmpty()) return null
            val removed = eliminations.map { it.digit }.distinct().sorted()
            val count = affectedCells.size
            val digitsText = when (removed.size) {
                1 -> "${removed[0]}"
                2 -> "${removed[0]} and ${removed[1]}"
                else -> removed.dropLast(1).joinToString(", ") + ", and ${removed.last()}"
            }
            return "Removes $digitsText from ${if (count == 1) "1 cell" else "$count cells"}"
        }
}

/** SudokuGame `Hint`: what the hint banner and the board overlay are showing. */
@Immutable
data class Hint(val kind: Kind) {
    enum class Stage { Nudge, Detail }

    sealed interface Kind {
        /** One or more written digits that do not belong. */
        data class Mistake(val cells: List<Int>) : Kind
        /** A chain of named steps ending in a placement. */
        data class Steps(val steps: List<Step>, val index: Int, val stage: Stage) : Kind
        /** The techniques stall: reveal one cell. */
        data class Reveal(val cell: Int, val digit: Int, val stage: Stage) : Kind
    }

    val step: Step? get() = (kind as? Kind.Steps)?.let { it.steps[it.index] }

    val stage: Stage
        get() = when (kind) {
            is Kind.Mistake -> Stage.Detail
            is Kind.Steps -> kind.stage
            is Kind.Reveal -> kind.stage
        }

    val isMistake: Boolean get() = kind is Kind.Mistake

    val canGoBack: Boolean get() = (kind as? Kind.Steps)?.let { it.index > 0 } ?: false

    /** Cells in the framing row, column or box. */
    val unitCells: Set<Int> get() = step?.unit?.toSet() ?: emptySet()

    /** The cell that will receive a digit, once the stage shows it. Hidden for a hidden single's nudge. */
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

    /** The ghost digit for the target, once the player asks for detail. */
    val previewDigit: Step.Placement?
        get() = when (kind) {
            is Kind.Mistake -> null
            is Kind.Reveal -> if (kind.stage == Stage.Detail) Step.Placement(kind.cell, kind.digit) else null
            is Kind.Steps -> if (kind.stage == Stage.Detail) kind.steps[kind.index].placement else null
        }

    /** Pattern cells, or blocking proof digits for a single in detail. */
    val patternCells: Set<Int>
        get() {
            val k = kind as? Kind.Steps ?: return emptySet()
            val s = k.steps[k.index]
            if (s.placement != null && k.stage == Stage.Nudge) return emptySet()
            return s.patternCells.toSet()
        }

    /** Cells losing candidates in an elimination step. */
    val affectedCells: Set<Int> get() = step?.affectedCells?.toSet() ?: emptySet()

    val mistakeCells: Set<Int> get() = (kind as? Kind.Mistake)?.cells?.toSet() ?: emptySet()

    /** Candidate bits to highlight inside a pattern cell. */
    fun patternMask(cell: Int): Int {
        val s = step ?: return 0
        if (s.placement != null) return 0
        return s.patternMarks[cell] ?: 0
    }

    /** Candidate bits struck out of `cell`. */
    fun eliminatedMask(cell: Int): Int {
        val s = step ?: return 0
        if (s.placement != null) return 0
        return s.eliminatedMask(cell)
    }

    /** "2/4" progress through a chain, or null for a single step. */
    val progress: Pair<Int, Int>?
        get() = (kind as? Kind.Steps)?.takeIf { it.steps.size > 1 }?.let { it.index to it.steps.size }
}
