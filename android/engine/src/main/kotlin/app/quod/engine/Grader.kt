package app.quod.engine

/**
 * The three levels. A level is defined by the hardest human technique a puzzle needs,
 * not by how many clues were removed.
 */
enum class Difficulty(val rawValue: String) {
    Easy("easy"),
    Medium("medium"),
    Hard("hard");

    val id: String get() = rawValue

    val title: String
        get() = when (this) {
            Easy -> "Easy"
            Medium -> "Medium"
            Hard -> "Hard"
        }

    /** What a solver needs for this level, in plain words. */
    val summary: String
        get() = when (this) {
            Easy -> "Singles only"
            Medium -> "Pairs and pointing"
            Hard -> "Triples, wings and fish"
        }

    companion object {
        /** The level for a raw value (`"easy"`, `"medium"`, `"hard"`), or null. */
        fun of(rawValue: String): Difficulty? = entries.firstOrNull { it.rawValue == rawValue }
    }
}

/** Human solving techniques, in the order the grader tries them. Enum order is the rank order. */
enum class Technique(val rawValue: String) {
    NakedSingle("naked-single"),
    HiddenSingle("hidden-single"),
    NakedPair("naked-pair"),
    HiddenPair("hidden-pair"),
    Pointing("pointing"),
    Claiming("claiming"),
    NakedTriple("naked-triple"),
    HiddenTriple("hidden-triple"),
    XWing("x-wing"),
    YWing("y-wing"),
    Swordfish("swordfish");

    val rank: Int get() = ordinal + 1

    val difficulty: Difficulty
        get() = when {
            rank <= HiddenSingle.rank -> Difficulty.Easy
            rank <= Claiming.rank -> Difficulty.Medium
            else -> Difficulty.Hard
        }

    val title: String
        get() = when (this) {
            NakedSingle -> "Naked single"
            HiddenSingle -> "Hidden single"
            NakedPair -> "Naked pair"
            HiddenPair -> "Hidden pair"
            Pointing -> "Pointing"
            Claiming -> "Box claim"
            NakedTriple -> "Naked triple"
            HiddenTriple -> "Hidden triple"
            XWing -> "X-Wing"
            YWing -> "Y-Wing"
            Swordfish -> "Swordfish"
        }

    companion object {
        /** The technique for a raw value (`"naked-pair"`), or null. */
        fun of(rawValue: String): Technique? = entries.firstOrNull { it.rawValue == rawValue }
    }
}

/**
 * One logical step, as a hint can explain it.
 *
 * Build steps with [Step.make], which, like Swift's initializer, uses [text] as the nudge when no
 * nudge is given. The data-class constructor and `copy` take every field as is.
 */
data class Step(
    val technique: Technique,
    /** Plain-language nudge pointing where to look without spoiling the answer. */
    val nudge: String,
    /** Full explanation of why the step works. */
    val text: String,
    /** Cells the step is about (the pattern first, then any cells it clears). */
    val cells: List<Int>,
    /** The primary row, column, or box that frames this step (empty for multi-house patterns). */
    val unit: List<Int> = emptyList(),
    /** Pattern cells (pair/triple/pointing/fish/wing) or blocking proof cells (for singles). */
    val patternCells: List<Int> = emptyList(),
    /** Candidate bitmask to highlight inside each pattern cell (empty for filled proof cells). */
    val patternMarks: Map<Int, Int> = emptyMap(),
    /** Key digits involved in this step (e.g. locked pair digits, fish digit, or placed digit). */
    val digits: List<Int> = emptyList(),
    /** Candidate removals performed by this step (empty for placement steps). */
    val eliminations: List<Elimination> = emptyList(),
    val placement: Placement?,
) {
    data class Placement(val cell: Int, val digit: Int)

    /** One candidate digit eliminated from one cell by this step. */
    data class Elimination(val cell: Int, val digit: Int)

    /** Distinct cells that lose at least one candidate in this step, in elimination order. */
    val affectedCells: List<Int>
        get() = eliminations.map { it.cell }.distinct()

    /** Bitmask of candidates removed from [cell] by this step. */
    fun eliminatedMask(cell: Int): Int =
        eliminations.fold(0) { mask, elim -> if (elim.cell == cell) mask or Board.bit(elim.digit) else mask }

    /** Bitmask of all [digits] in this step. */
    val digitsMask: Int
        get() = digits.fold(0) { mask, d -> mask or Board.bit(d) }

    /** Short human summary of what candidates this elimination step removes, or null for placements. */
    val eliminationSummary: String?
        get() {
            if (eliminations.isEmpty()) return null
            val removedDigits = eliminations.map { it.digit }.toSet().sorted()
            val count = affectedCells.size
            val digitsText = when (removedDigits.size) {
                1 -> "${removedDigits[0]}"
                2 -> "${removedDigits[0]} and ${removedDigits[1]}"
                else -> removedDigits.dropLast(1).joinToString(", ") + ", and ${removedDigits.last()}"
            }
            return "Removes $digitsText from ${if (count == 1) "1 cell" else "$count cells"}"
        }

    companion object {
        /** Swift's `Step.init`: an empty [nudge] falls back to [text]. */
        fun make(
            technique: Technique,
            nudge: String = "",
            text: String,
            cells: List<Int>,
            unit: List<Int> = emptyList(),
            patternCells: List<Int> = emptyList(),
            patternMarks: Map<Int, Int> = emptyMap(),
            digits: List<Int> = emptyList(),
            eliminations: List<Elimination> = emptyList(),
            placement: Placement?,
        ): Step = Step(
            technique = technique,
            nudge = nudge.ifEmpty { text },
            text = text,
            cells = cells,
            unit = unit,
            patternCells = patternCells,
            patternMarks = patternMarks,
            digits = digits,
            eliminations = eliminations,
            placement = placement,
        )
    }
}

data class Grade(
    val solved: Boolean,
    val difficulty: Difficulty?,
    val hardest: Technique?,
    val values: List<Int>?,
) {
    companion object {
        val unsolved = Grade(solved = false, difficulty = null, hardest = null, values = null)
    }
}

/**
 * Solves like a person does, one named technique at a time, and reports the hardest one needed.
 *
 * Port of `Packages/QuodKit/Sources/SudokuEngine/Grader.swift`. Boards are 81 digits (0 = empty);
 * candidate grids are 81 masks.
 */
object Grader {
    private sealed interface Outcome {
        data class Found(val step: Step) : Outcome
        data object Contradiction : Outcome
        data object Nothing : Outcome
    }

    fun grade(puzzle: List<Int>, upTo: Technique = Technique.Swordfish): Grade {
        val (values, cand) = prepare(puzzle) ?: return Grade.unsolved
        var hardest: Technique? = null
        repeat(320) {
            if (values.count { it != 0 } == 81) {
                return Grade(solved = true, difficulty = hardest?.difficulty ?: Difficulty.Easy, hardest = hardest, values = values.toList())
            }
            val step = findStep(values, cand, ceiling = upTo, detailed = false)
                ?: return Grade(solved = false, difficulty = null, hardest = hardest, values = null)
            val h = hardest
            if (h == null || step.technique > h) hardest = step.technique
        }
        return Grade.unsolved
    }

    /**
     * The next logical step on a partly filled board, or null when the known techniques are stuck
     * or the board already breaks a rule.
     */
    fun nextStep(board: List<Int>): Step? {
        val (values, cand) = prepare(board) ?: return null
        return findStep(values, cand, ceiling = Technique.Swordfish, detailed = true)
    }

    /**
     * The chain of steps from this board to the next digit that can be written: any eliminations
     * first, then the placement they unlock. Empty when the board is broken or the techniques stall.
     */
    fun stepsToNextPlacement(board: List<Int>, limit: Int = 12): List<Step> {
        val (values, cand) = prepare(board) ?: return emptyList()
        val steps = ArrayList<Step>()
        while (steps.size < limit) {
            val step = findStep(values, cand, ceiling = Technique.Swordfish, detailed = true) ?: break
            steps.add(step)
            if (step.placement != null) break
        }
        return if (steps.lastOrNull()?.placement == null) emptyList() else steps
    }

    /**
     * Hint-focused chain to the next placement:
     * - If [preferredCell] is immediately solvable (naked or hidden single), returns that single step.
     * - Otherwise finds the next placement and prunes unrelated eliminations so only steps that
     *   genuinely unlock the placement remain.
     */
    fun hintSteps(board: List<Int>, preferredCell: Int? = null, limit: Int = 12): List<Step> {
        val (initialValues, initialCand) = prepare(board) ?: return emptyList()

        if (preferredCell != null && preferredCell in 0 until 81 && initialValues[preferredCell] == 0) {
            val direct = directSingle(preferredCell, initialValues, initialCand)
            if (direct != null) return listOf(direct)
        }

        val values = initialValues.copyOf()
        val cand = initialCand.copyOf()
        val searchCap = maxOf(limit, 64)
        val raw = ArrayList<Step>()
        while (raw.size < searchCap) {
            val step = findStep(values, cand, ceiling = Technique.Swordfish, detailed = true) ?: break
            raw.add(step)
            if (step.placement != null) break
        }
        if (raw.lastOrNull()?.placement == null) return emptyList()
        val pruned = pruneChain(raw, initialValues, initialCand)
        return if (pruned.size <= limit) pruned else emptyList()
    }

    /** Candidate masks implied by the filled digits, or null if the board breaks a rule. */
    fun candidates(board: List<Int>): List<Int>? = prepare(board)?.second?.toList()

    /**
     * Apply one technique to an explicit candidate grid. Used by tests and future teaching modes.
     * [values] and [candidates] are updated in place only when the technique finds a step.
     */
    fun apply(technique: Technique, values: IntArray, candidates: IntArray): Step? {
        val v = values.copyOf()
        val c = candidates.copyOf()
        val outcome = run(technique, v, c, detailed = true)
        if (outcome !is Outcome.Found) return null
        v.copyInto(values)
        c.copyInto(candidates)
        return outcome.step
    }

    /**
     * Every step of the human solve from the givens, eliminations as well as placements, carrying
     * candidates over between steps (the server's `proof`). For parity tests against the TS engine.
     */
    internal fun proof(puzzle: List<Int>): Pair<List<Step>, Boolean> {
        val (values, cand) = prepare(puzzle) ?: return emptyList<Step>() to false
        val steps = ArrayList<Step>()
        repeat(320) {
            if (values.count { it != 0 } == 81) return steps to true
            val step = findStep(values, cand, ceiling = Technique.Swordfish, detailed = true) ?: return steps to false
            steps.add(step)
        }
        return steps to false
    }

    // Setup

    private fun prepare(puzzle: List<Int>): Pair<IntArray, IntArray>? {
        if (puzzle.size != 81) return null
        val rowUsed = IntArray(9)
        val colUsed = IntArray(9)
        val boxUsed = IntArray(9)
        for (index in 0 until 81) {
            val value = puzzle[index]
            if (value == 0) continue
            if (value !in 1..9) return null
            val b = Board.bit(value)
            val r = Board.row(index)
            val c = Board.col(index)
            val x = Board.box(index)
            if (rowUsed[r] and b != 0 || colUsed[c] and b != 0 || boxUsed[x] and b != 0) return null
            rowUsed[r] = rowUsed[r] or b
            colUsed[c] = colUsed[c] or b
            boxUsed[x] = boxUsed[x] or b
        }
        val cand = IntArray(81)
        for (index in 0 until 81) {
            if (puzzle[index] != 0) continue
            val used = rowUsed[Board.row(index)] or colUsed[Board.col(index)] or boxUsed[Board.box(index)]
            val mask = Board.all and used.inv()
            if (mask == 0) return null
            cand[index] = mask
        }
        return puzzle.toIntArray() to cand
    }

    /** Applies the first technique (up to [ceiling]) that finds a step; [values] and [cand] change only then. */
    private fun findStep(values: IntArray, cand: IntArray, ceiling: Technique, detailed: Boolean): Step? {
        for (technique in Technique.entries) {
            if (technique > ceiling) break
            val trialValues = values.copyOf()
            val trialCand = cand.copyOf()
            val outcome = run(technique, trialValues, trialCand, detailed)
            if (outcome !is Outcome.Found) continue
            trialValues.copyInto(values)
            trialCand.copyInto(cand)
            return outcome.step
        }
        return null
    }

    private fun run(technique: Technique, values: IntArray, cand: IntArray, detailed: Boolean): Outcome =
        when (technique) {
            Technique.NakedSingle -> nakedSingle(values, cand, detailed)
            Technique.HiddenSingle -> hiddenSingle(values, cand, detailed)
            Technique.NakedPair -> nakedSet(values, cand, size = 2, detailed = detailed)
            Technique.HiddenPair -> hiddenSet(values, cand, size = 2, detailed = detailed)
            Technique.Pointing -> pointing(values, cand, detailed)
            Technique.Claiming -> claiming(values, cand, detailed)
            Technique.NakedTriple -> nakedSet(values, cand, size = 3, detailed = detailed)
            Technique.HiddenTriple -> hiddenSet(values, cand, size = 3, detailed = detailed)
            Technique.XWing -> fish(values, cand, size = 2, detailed = detailed)
            Technique.YWing -> yWing(values, cand, detailed)
            Technique.Swordfish -> fish(values, cand, size = 3, detailed = detailed)
        }

    // Preferred cell & chain pruning

    private fun directSingle(cell: Int, values: IntArray, cand: IntArray): Step? {
        // 1. Naked single at the selected cell.
        if (Integer.bitCount(cand[cell]) == 1) {
            val digit = Board.digitOfSingle(cand[cell])
            if (!place(values.copyOf(), cand.copyOf(), cell, digit)) return null
            return makeNakedSingleStep(cell, digit, values, detailed = true)
        }

        // 2. Hidden single at the selected cell in its box, row, or column.
        val units = listOf(Board.boxes[Board.box(cell)], Board.rows[Board.row(cell)], Board.cols[Board.col(cell)])
        for (unit in units) {
            for (digit in Board.digits(cand[cell])) {
                val b = Board.bit(digit)
                val onlyHere = unit.all { it == cell || values[it] != 0 || cand[it] and b == 0 }
                if (!onlyHere) continue
                if (!place(values.copyOf(), cand.copyOf(), cell, digit)) continue
                return makeHiddenSingleStep(cell, digit, unit, values, detailed = true)
            }
        }
        return null
    }

    private fun pruneChain(raw: List<Step>, values: IntArray, initialCand: IntArray): List<Step> {
        val finalStep = raw.lastOrNull()
        if (raw.size <= 1 || finalStep == null || finalStep.placement == null) return raw
        var elims = raw.dropLast(1)
        // Backward greedy pruning prefers keeping simpler earlier techniques when two steps overlap.
        for (i in elims.size - 1 downTo 0) {
            val trial = elims.toMutableList().apply { removeAt(i) }
            if (simulate(trial + finalStep, values, initialCand) != null) elims = trial
        }
        return simulate(elims + finalStep, values, initialCand) ?: raw
    }

    private fun simulate(steps: List<Step>, values: IntArray, initialCand: IntArray): List<Step>? {
        val cand = initialCand.copyOf()
        val rebuilt = ArrayList<Step>(steps.size)
        for (original in steps) {
            var step = original
            if (!isStillJustified(step, values, cand)) return null
            if (step.placement == null) {
                val active = ArrayList<Step.Elimination>()
                for (elim in step.eliminations) {
                    val b = Board.bit(elim.digit)
                    if (values[elim.cell] == 0 && cand[elim.cell] and b != 0) {
                        cand[elim.cell] = cand[elim.cell] xor b
                        if (cand[elim.cell] == 0) return null
                        active.add(elim)
                    }
                }
                if (active.isEmpty()) return null
                step = step.copy(eliminations = active)
                step = step.copy(cells = step.patternCells + step.affectedCells)
                if (step.technique != Technique.YWing) {
                    val dMask = step.digitsMask
                    val marks = LinkedHashMap<Int, Int>()
                    for (c in step.patternCells) {
                        val m = cand[c] and dMask
                        if (m != 0) marks[c] = m
                    }
                    step = step.copy(patternMarks = marks)
                }
            }
            rebuilt.add(step)
        }
        return rebuilt
    }

    private fun isStillJustified(step: Step, values: IntArray, cand: IntArray): Boolean {
        fun anyEliminationLive(): Boolean =
            step.eliminations.any { values[it.cell] == 0 && cand[it.cell] and Board.bit(it.digit) != 0 }

        when (step.technique) {
            Technique.NakedSingle -> {
                val p = step.placement ?: return false
                return values[p.cell] == 0 && cand[p.cell] == Board.bit(p.digit)
            }

            Technique.HiddenSingle -> {
                val p = step.placement ?: return false
                if (step.unit.isEmpty()) return false
                val b = Board.bit(p.digit)
                if (values[p.cell] != 0 || cand[p.cell] and b == 0) return false
                return step.unit.all { it == p.cell || values[it] != 0 || cand[it] and b == 0 }
            }

            Technique.NakedPair, Technique.NakedTriple -> {
                val size = if (step.technique == Technique.NakedPair) 2 else 3
                val union = step.digitsMask
                if (step.patternCells.size != size || step.unit.isEmpty() || Integer.bitCount(union) != size) return false
                var actualUnion = 0
                for (c in step.patternCells) {
                    if (values[c] != 0 || Integer.bitCount(cand[c]) !in 2..size || cand[c] and union.inv() != 0) return false
                    actualUnion = actualUnion or cand[c]
                }
                if (actualUnion != union) return false
                return anyEliminationLive()
            }

            Technique.HiddenPair, Technique.HiddenTriple -> {
                val size = if (step.technique == Technique.HiddenPair) 2 else 3
                val keep = step.digitsMask
                if (step.patternCells.size != size || step.unit.isEmpty() || Integer.bitCount(keep) != size) return false
                val patternSet = step.patternCells.toSet()
                for (c in step.unit) {
                    if (c in patternSet || values[c] != 0) continue
                    if (cand[c] and keep != 0) return false
                }
                for (digit in step.digits) {
                    val b = Board.bit(digit)
                    val count = step.patternCells.count { values[it] == 0 && cand[it] and b != 0 }
                    if (count !in 2..size) return false
                }
                return anyEliminationLive()
            }

            Technique.Pointing, Technique.Claiming -> {
                val digit = step.digits.firstOrNull() ?: return false
                if (step.unit.isEmpty() || step.patternCells.size < 2) return false
                val b = Board.bit(digit)
                val patternSet = step.patternCells.toSet()
                for (c in step.patternCells) if (values[c] != 0 || cand[c] and b == 0) return false
                for (c in step.unit) {
                    if (c in patternSet || values[c] != 0) continue
                    if (cand[c] and b != 0) return false
                }
                return step.eliminations.any { values[it.cell] == 0 && cand[it.cell] and b != 0 }
            }

            Technique.XWing, Technique.Swordfish -> {
                val size = if (step.technique == Technique.XWing) 2 else 3
                val digit = step.digits.firstOrNull() ?: return false
                if (step.patternCells.isEmpty()) return false
                val b = Board.bit(digit)
                val rows = step.patternCells.map(Board::row).toSet()
                val cols = step.patternCells.map(Board::col).toSet()
                if (rows.size != size || cols.size != size) return false
                val patternSet = step.patternCells.toSet()
                val elimCells = step.eliminations.map { it.cell }.toSet()
                val byRows = when {
                    elimCells.all { Board.row(it) !in rows && Board.col(it) in cols } -> true
                    elimCells.all { Board.col(it) !in cols && Board.row(it) in rows } -> false
                    else -> return false
                }
                if (byRows) {
                    for (r in rows) {
                        val hits = Board.rows[r].filter { values[it] == 0 && cand[it] and b != 0 }
                        if (hits.size !in 2..size || !hits.all { it in patternSet }) return false
                    }
                } else {
                    for (c in cols) {
                        val hits = Board.cols[c].filter { values[it] == 0 && cand[it] and b != 0 }
                        if (hits.size !in 2..size || !hits.all { it in patternSet }) return false
                    }
                }
                return step.eliminations.any { values[it.cell] == 0 && cand[it.cell] and b != 0 }
            }

            Technique.YWing -> {
                if (step.patternCells.size != 3) return false
                for (c in step.patternCells) {
                    val expected = step.patternMarks[c] ?: return false
                    if (values[c] != 0 || cand[c] != expected) return false
                }
                return anyEliminationLive()
            }
        }
    }

    // Helpers

    private fun joinDigits(digits: List<Int>): String = when (digits.size) {
        1 -> "${digits[0]}"
        2 -> "${digits[0]} and ${digits[1]}"
        else -> digits.dropLast(1).joinToString(", ") + ", and ${digits.last()}"
    }

    private fun place(values: IntArray, cand: IntArray, cell: Int, digit: Int): Boolean {
        val b = Board.bit(digit)
        if (values[cell] != 0 || cand[cell] and b == 0) return false
        values[cell] = digit
        cand[cell] = 0
        for (other in Board.peers[cell]) {
            if (values[other] != 0 || cand[other] and b == 0) continue
            cand[other] = cand[other] xor b
            if (cand[other] == 0) return false
        }
        return true
    }

    /** Remove `b` from [cells] (skipping some). Returns the cells changed, or null on a contradiction. */
    private inline fun eliminate(cells: List<Int>, b: Int, values: IntArray, cand: IntArray, skip: (Int) -> Boolean): List<Int>? {
        val removed = ArrayList<Int>()
        for (index in cells) {
            if (skip(index) || values[index] != 0 || cand[index] and b == 0) continue
            cand[index] = cand[index] xor b
            if (cand[index] == 0) return null
            removed.add(index)
        }
        return removed
    }

    private fun cellName(index: Int): String = "row ${Board.row(index) + 1}, column ${Board.col(index) + 1}"

    /** Minimal set of filled peer cells (at most 1 per other digit) proving a naked single. */
    private fun blockingPeersForNakedSingle(cell: Int, digit: Int, values: IntArray): List<Int> {
        val r = Board.row(cell)
        val c = Board.col(cell)
        val b = Board.box(cell)
        val blockers = ArrayList<Int>()
        for (otherDigit in 1..9) {
            if (otherDigit == digit) continue
            val matches = Board.peers[cell].filter { values[it] == otherDigit }
            val best = matches.firstOrNull { Board.box(it) == b }
                ?: matches.firstOrNull { Board.row(it) == r }
                ?: matches.firstOrNull { Board.col(it) == c }
                ?: matches.firstOrNull()
            if (best != null) blockers.add(best)
        }
        return blockers.sorted()
    }

    /** Minimal greedy cover of filled cells containing [digit] that block all other empty cells in [unit]. */
    private fun blockingPeersForHiddenSingle(digit: Int, unit: List<Int>, target: Int, values: IntArray): List<Int> {
        val uncovered = unit.filter { it != target && values[it] == 0 }.toMutableSet()
        if (uncovered.isEmpty()) return emptyList()
        val sources = (0 until 81).filter { values[it] == digit }
        val chosen = ArrayList<Int>()
        while (uncovered.isNotEmpty()) {
            var bestSource: Int? = null
            var bestCover: Set<Int> = emptySet()
            for (source in sources) {
                val covered = uncovered.filter { Board.sees(source, it) }.toSet()
                if (covered.size > bestCover.size) {
                    bestCover = covered
                    bestSource = source
                }
            }
            val pick = bestSource ?: break
            if (bestCover.isEmpty()) break
            chosen.add(pick)
            uncovered.removeAll(bestCover)
        }
        return chosen.sorted()
    }

    private fun makeNakedSingleStep(cell: Int, digit: Int, values: IntArray, detailed: Boolean): Step {
        if (!detailed) {
            return Step.make(technique = Technique.NakedSingle, text = "", cells = listOf(cell), placement = Step.Placement(cell, digit))
        }
        val blockers = blockingPeersForNakedSingle(cell, digit, values)
        return Step.make(
            technique = Technique.NakedSingle,
            nudge = "Look at ${cellName(cell)} — only one digit can fit here.",
            text = "Only $digit can go in ${cellName(cell)}.",
            cells = listOf(cell),
            unit = emptyList(),
            patternCells = blockers,
            patternMarks = emptyMap(),
            digits = listOf(digit),
            eliminations = emptyList(),
            placement = Step.Placement(cell, digit),
        )
    }

    private fun makeHiddenSingleStep(cell: Int, digit: Int, unit: List<Int>, values: IntArray, detailed: Boolean): Step {
        if (!detailed) {
            return Step.make(technique = Technique.HiddenSingle, text = "", cells = listOf(cell), placement = Step.Placement(cell, digit))
        }
        val unitLabel = Board.unitName(unit)
        val blockers = blockingPeersForHiddenSingle(digit, unit, cell, values)
        return Step.make(
            technique = Technique.HiddenSingle,
            nudge = "Look at $unitLabel — $digit only fits in one cell.",
            text = "$digit fits in only one cell of $unitLabel.",
            cells = listOf(cell),
            unit = unit,
            patternCells = blockers,
            patternMarks = emptyMap(),
            digits = listOf(digit),
            eliminations = emptyList(),
            placement = Step.Placement(cell, digit),
        )
    }

    // Techniques

    private fun nakedSingle(values: IntArray, cand: IntArray, detailed: Boolean): Outcome {
        for (index in 0 until 81) {
            if (values[index] != 0 || Integer.bitCount(cand[index]) != 1) continue
            val digit = Board.digitOfSingle(cand[index])
            val beforeValues = values.copyOf()
            if (!place(values, cand, index, digit)) return Outcome.Contradiction
            return Outcome.Found(makeNakedSingleStep(index, digit, beforeValues, detailed))
        }
        return Outcome.Nothing
    }

    private fun hiddenSingle(values: IntArray, cand: IntArray, detailed: Boolean): Outcome {
        for (unit in Board.units) {
            for (digitIndex in 0 until 9) {
                val b = 1 shl digitIndex
                var found = -1
                var count = 0
                for (index in unit) {
                    if (values[index] != 0 || cand[index] and b == 0) continue
                    count += 1
                    found = index
                    if (count > 1) break
                }
                if (count != 1 || found < 0 || Integer.bitCount(cand[found]) <= 1) continue
                val digit = digitIndex + 1
                val beforeValues = values.copyOf()
                if (!place(values, cand, found, digit)) return Outcome.Contradiction
                return Outcome.Found(makeHiddenSingleStep(found, digit, unit, beforeValues, detailed))
            }
        }
        return Outcome.Nothing
    }

    private fun nakedSet(values: IntArray, cand: IntArray, size: Int, detailed: Boolean): Outcome {
        val technique = if (size == 2) Technique.NakedPair else Technique.NakedTriple
        for (unit in Board.units) {
            val open = unit.filter { values[it] == 0 && Integer.bitCount(cand[it]) in 2..size }
            if (open.size < size) continue
            for (group in Board.combinations(open, size)) {
                var union = 0
                for (index in group) union = union or cand[index]
                if (Integer.bitCount(union) != size) continue
                val removed = ArrayList<Int>()
                val elims = ArrayList<Step.Elimination>()
                var broken = false
                for (index in unit) {
                    if (index in group || values[index] != 0 || cand[index] and union == 0) continue
                    val removedMask = cand[index] and union
                    cand[index] = cand[index] and union.inv()
                    if (cand[index] == 0) broken = true
                    removed.add(index)
                    if (detailed) for (d in Board.digits(removedMask)) elims.add(Step.Elimination(index, d))
                }
                if (broken) return Outcome.Contradiction
                if (removed.isEmpty()) continue
                if (!detailed) {
                    return Outcome.Found(Step.make(technique = technique, text = "", cells = group + removed, placement = null))
                }
                val digitList = Board.digits(union)
                val digits = joinDigits(digitList)
                val where = Board.unitName(unit)
                val marks = LinkedHashMap<Int, Int>().apply { for (c in group) put(c, cand[c] and union) }
                return Outcome.Found(
                    Step.make(
                        technique = technique,
                        nudge = if (size == 2) "Look at $where — two cells only allow $digits."
                        else "Look at $where — three cells only allow $digits.",
                        text = if (size == 2) "A pair in $where locks $digits into two cells."
                        else "A triple in $where locks $digits into three cells.",
                        cells = group + removed,
                        unit = unit,
                        patternCells = group,
                        patternMarks = marks,
                        digits = digitList,
                        eliminations = elims,
                        placement = null,
                    ),
                )
            }
        }
        return Outcome.Nothing
    }

    private class DigitCells(val digitIndex: Int, val cells: List<Int>)

    private fun hiddenSet(values: IntArray, cand: IntArray, size: Int, detailed: Boolean): Outcome {
        val technique = if (size == 2) Technique.HiddenPair else Technique.HiddenTriple
        for (unit in Board.units) {
            val positions = List(9) { ArrayList<Int>() }
            for (index in unit) {
                if (values[index] != 0) continue
                var mask = cand[index]
                while (mask != 0) {
                    val b = mask and -mask
                    positions[Integer.numberOfTrailingZeros(b)].add(index)
                    mask = mask xor b
                }
            }
            val digits = positions.withIndex()
                .filter { it.value.size in 2..size }
                .map { DigitCells(it.index, it.value) }
            if (digits.size < size) continue
            for (group in Board.combinations(digits, size)) {
                val covered = ArrayList<Int>()
                for (entry in group) for (index in entry.cells) if (index !in covered) covered.add(index)
                if (covered.size != size) continue
                var keep = 0
                for (entry in group) keep = keep or (1 shl entry.digitIndex)
                val removed = ArrayList<Int>()
                val elims = ArrayList<Step.Elimination>()
                var broken = false
                for (index in covered) {
                    if (cand[index] and keep.inv() == 0) continue
                    val removedMask = cand[index] and keep.inv()
                    cand[index] = cand[index] and keep
                    if (cand[index] == 0) broken = true
                    removed.add(index)
                    if (detailed) for (d in Board.digits(removedMask)) elims.add(Step.Elimination(index, d))
                }
                if (broken) return Outcome.Contradiction
                if (removed.isEmpty()) continue
                if (!detailed) {
                    return Outcome.Found(Step.make(technique = technique, text = "", cells = covered + removed, placement = null))
                }
                val digitList = group.map { it.digitIndex + 1 }
                val names = joinDigits(digitList)
                val unitName = Board.unitName(unit)
                val marks = LinkedHashMap<Int, Int>().apply { for (c in covered) put(c, cand[c] and keep) }
                return Outcome.Found(
                    Step.make(
                        technique = technique,
                        nudge = if (size == 2) "Look at $unitName — $names only fit in two cells."
                        else "Look at $unitName — $names only fit in three cells.",
                        text = if (size == 2) "In $unitName, $names share a hidden pair."
                        else "In $unitName, $names share a hidden triple.",
                        cells = covered + removed,
                        unit = unit,
                        patternCells = covered,
                        patternMarks = marks,
                        digits = digitList,
                        eliminations = elims,
                        placement = null,
                    ),
                )
            }
        }
        return Outcome.Nothing
    }

    private fun pointing(values: IntArray, cand: IntArray, detailed: Boolean): Outcome {
        for (box in 0 until 9) {
            val cells = Board.boxes[box]
            for (digitIndex in 0 until 9) {
                val b = 1 shl digitIndex
                val digit = digitIndex + 1
                val hits = cells.filter { values[it] == 0 && cand[it] and b != 0 }
                if (hits.size < 2) continue
                val row = Board.row(hits[0])
                val col = Board.col(hits[0])
                if (hits.all { Board.row(it) == row }) {
                    val removed = eliminate(Board.rows[row], b, values, cand) { Board.box(it) == box }
                        ?: return Outcome.Contradiction
                    if (removed.isNotEmpty()) {
                        if (!detailed) {
                            return Outcome.Found(Step.make(technique = Technique.Pointing, text = "", cells = hits + removed, placement = null))
                        }
                        return Outcome.Found(
                            Step.make(
                                technique = Technique.Pointing,
                                nudge = "Look at box ${box + 1} — $digit only sits in row ${row + 1}.",
                                text = "In box ${box + 1}, $digit points along row ${row + 1}.",
                                cells = hits + removed,
                                unit = cells,
                                patternCells = hits,
                                patternMarks = hits.associateWith { b },
                                digits = listOf(digit),
                                eliminations = removed.map { Step.Elimination(it, digit) },
                                placement = null,
                            ),
                        )
                    }
                }
                if (hits.all { Board.col(it) == col }) {
                    val removed = eliminate(Board.cols[col], b, values, cand) { Board.box(it) == box }
                        ?: return Outcome.Contradiction
                    if (removed.isNotEmpty()) {
                        if (!detailed) {
                            return Outcome.Found(Step.make(technique = Technique.Pointing, text = "", cells = hits + removed, placement = null))
                        }
                        return Outcome.Found(
                            Step.make(
                                technique = Technique.Pointing,
                                nudge = "Look at box ${box + 1} — $digit only sits in column ${col + 1}.",
                                text = "In box ${box + 1}, $digit points along column ${col + 1}.",
                                cells = hits + removed,
                                unit = cells,
                                patternCells = hits,
                                patternMarks = hits.associateWith { b },
                                digits = listOf(digit),
                                eliminations = removed.map { Step.Elimination(it, digit) },
                                placement = null,
                            ),
                        )
                    }
                }
            }
        }
        return Outcome.Nothing
    }

    private class Line(val cells: List<Int>, val isRow: Boolean, val number: Int)

    private fun claiming(values: IntArray, cand: IntArray, detailed: Boolean): Outcome {
        val lines = (0 until 9).map { Line(Board.rows[it], true, it) } + (0 until 9).map { Line(Board.cols[it], false, it) }
        for (line in lines) {
            for (digitIndex in 0 until 9) {
                val b = 1 shl digitIndex
                val digit = digitIndex + 1
                val hits = line.cells.filter { values[it] == 0 && cand[it] and b != 0 }
                if (hits.size < 2) continue
                val box = Board.box(hits[0])
                if (!hits.all { Board.box(it) == box }) continue
                val removed = eliminate(Board.boxes[box], b, values, cand) {
                    if (line.isRow) Board.row(it) == line.number else Board.col(it) == line.number
                } ?: return Outcome.Contradiction
                if (removed.isEmpty()) continue
                if (!detailed) {
                    return Outcome.Found(Step.make(technique = Technique.Claiming, text = "", cells = hits + removed, placement = null))
                }
                val label = if (line.isRow) "row ${line.number + 1}" else "column ${line.number + 1}"
                return Outcome.Found(
                    Step.make(
                        technique = Technique.Claiming,
                        nudge = "Look at $label — $digit only fits inside box ${box + 1}.",
                        text = "In $label, $digit is claimed by box ${box + 1}.",
                        cells = hits + removed,
                        unit = line.cells,
                        patternCells = hits,
                        patternMarks = hits.associateWith { b },
                        digits = listOf(digit),
                        eliminations = removed.map { Step.Elimination(it, digit) },
                        placement = null,
                    ),
                )
            }
        }
        return Outcome.Nothing
    }

    private class FishLine(val line: Int, val spots: List<Int>)

    private fun fish(values: IntArray, cand: IntArray, size: Int, detailed: Boolean): Outcome {
        val technique = if (size == 2) Technique.XWing else Technique.Swordfish
        for (digitIndex in 0 until 9) {
            val b = 1 shl digitIndex
            val digit = digitIndex + 1
            for (byRows in listOf(true, false)) {
                // For rows: lines are rows and spots are columns. For columns, the reverse.
                fun index(line: Int, spot: Int): Int = if (byRows) line * 9 + spot else spot * 9 + line
                val lines = ArrayList<FishLine>()
                for (line in 0 until 9) {
                    val spots = (0 until 9).filter { values[index(line, it)] == 0 && cand[index(line, it)] and b != 0 }
                    if (spots.size in 2..size) lines.add(FishLine(line, spots))
                }
                if (lines.size < size) continue
                for (group in Board.combinations(lines, size)) {
                    val cover = ArrayList<Int>()
                    for (entry in group) for (spot in entry.spots) if (spot !in cover) cover.add(spot)
                    if (cover.size != size) continue
                    val chosen = group.map { it.line }.toSet()
                    val removed = ArrayList<Int>()
                    for (line in 0 until 9) {
                        if (line in chosen) continue
                        for (spot in cover) {
                            val cell = index(line, spot)
                            if (values[cell] == 0 && cand[cell] and b != 0) {
                                cand[cell] = cand[cell] xor b
                                if (cand[cell] == 0) return Outcome.Contradiction
                                removed.add(cell)
                            }
                        }
                    }
                    if (removed.isEmpty()) continue
                    val pattern = group.flatMap { entry -> entry.spots.map { index(entry.line, it) } }
                    if (!detailed) {
                        return Outcome.Found(Step.make(technique = technique, text = "", cells = pattern + removed, placement = null))
                    }
                    val lineWord = if (byRows) "rows" else "columns"
                    val crossWord = if (byRows) "columns" else "rows"
                    val lineNums = joinDigits(group.map { it.line + 1 })
                    val coverNums = joinDigits(cover.sorted().map { it + 1 })
                    return Outcome.Found(
                        Step.make(
                            technique = technique,
                            nudge = "Look for $digit in $lineWord $lineNums — it lines up on $crossWord $coverNums.",
                            text = if (size == 2) "$digit forms an X-Wing on $lineWord $lineNums, locking $crossWord $coverNums."
                            else "$digit forms a swordfish on $lineWord $lineNums, locking $crossWord $coverNums.",
                            cells = pattern + removed,
                            unit = emptyList(),
                            patternCells = pattern,
                            patternMarks = pattern.associateWith { b },
                            digits = listOf(digit),
                            eliminations = removed.map { Step.Elimination(it, digit) },
                            placement = null,
                        ),
                    )
                }
            }
        }
        return Outcome.Nothing
    }

    private fun yWing(values: IntArray, cand: IntArray, detailed: Boolean): Outcome {
        val bivalue = (0 until 81).filter { values[it] == 0 && Integer.bitCount(cand[it]) == 2 }
        for (pivot in bivalue) {
            val pivotMask = cand[pivot]
            for (left in bivalue) {
                if (left == pivot || !Board.sees(pivot, left)) continue
                val leftMask = cand[left]
                val shared = leftMask and pivotMask
                if (Integer.bitCount(shared) != 1) continue
                val wing = leftMask and pivotMask.inv()
                if (Integer.bitCount(wing) != 1) continue
                val other = pivotMask and shared.inv()
                for (right in bivalue) {
                    if (right == pivot || right == left || Board.sees(left, right) || !Board.sees(pivot, right)) continue
                    val rightMask = cand[right]
                    if (rightMask != other or wing) continue
                    val removed = ArrayList<Int>()
                    var broken = false
                    for (index in 0 until 81) {
                        if (values[index] != 0 || index == left || index == right) continue
                        if (cand[index] and wing == 0 || !Board.sees(index, left) || !Board.sees(index, right)) continue
                        cand[index] = cand[index] xor wing
                        if (cand[index] == 0) broken = true
                        removed.add(index)
                    }
                    if (broken) return Outcome.Contradiction
                    if (removed.isEmpty()) continue
                    if (!detailed) {
                        return Outcome.Found(Step.make(technique = Technique.YWing, text = "", cells = listOf(pivot, left, right) + removed, placement = null))
                    }
                    val digit = Board.digitOfSingle(wing)
                    val pattern = listOf(pivot, left, right)
                    return Outcome.Found(
                        Step.make(
                            technique = Technique.YWing,
                            nudge = "Look at ${cellName(pivot)} and its two wings — one wing must be $digit.",
                            text = "A Y-Wing pivoted at ${cellName(pivot)} removes $digit from cells that see both wings.",
                            cells = pattern + removed,
                            unit = emptyList(),
                            patternCells = pattern,
                            patternMarks = linkedMapOf(pivot to pivotMask, left to leftMask, right to rightMask),
                            digits = listOf(digit),
                            eliminations = removed.map { Step.Elimination(it, digit) },
                            placement = null,
                        ),
                    )
                }
            }
        }
        return Outcome.Nothing
    }
}
