package app.quod.game

import app.quod.engine.Board
import app.quod.engine.Difficulty
import app.quod.engine.Puzzle
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import java.time.Instant

/**
 * Where a puzzle comes from. JSON: `{"daily":{"_0":"2026-12-02"}}` or `{"practice":{"_0":14}}`,
 * Swift's synthesized form for an enum with an unlabeled payload.
 */
@Serializable(with = PuzzleKindSerializer::class)
sealed interface PuzzleKind {
    /** One of the three shared puzzles for a calendar day. */
    data class Daily(override val day: Day) : PuzzleKind

    /** The nth practice puzzle of a level. Unlimited. */
    data class Practice(val number: Int) : PuzzleKind

    /** The day of a daily, or null for practice. */
    val day: Day? get() = null

    val isDaily: Boolean get() = this is Daily
}

/** The seeds that make every player's puzzles identical. */
object PuzzleSeed {
    /** A game's id: `daily:2026-12-02:medium`, `practice:hard:14`. */
    fun id(kind: PuzzleKind, difficulty: Difficulty): String = when (kind) {
        is PuzzleKind.Daily -> "daily:${kind.day.key}:${difficulty.rawValue}"
        is PuzzleKind.Practice -> "practice:${difficulty.rawValue}:${kind.number}"
    }

    /**
     * The generator seed. The medium daily keeps the original web build's seed, so it is the same
     * grid there too (and on the server: `dailySeed` in `server/src/puzzles.ts`).
     */
    fun seed(kind: PuzzleKind, difficulty: Difficulty): String = when (kind) {
        is PuzzleKind.Daily -> if (difficulty == Difficulty.Medium) "daily:${kind.day.key}" else "daily:${kind.day.key}:${difficulty.rawValue}"
        is PuzzleKind.Practice -> "practice:${difficulty.rawValue}:${kind.number}"
    }
}

/** One cell before a move, so the move can be undone. `notes` and `autoHidden` are candidate masks. */
@Serializable
data class CellSnapshot(
    val index: Int,
    val value: Int,
    val notes: Int,
    val autoHidden: Int? = null,
)

@Serializable
data class Move(val cells: List<CellSnapshot>)

/**
 * A puzzle in play, as saved on disk. Field for field the iOS `SavedGame`, in the same JSON.
 *
 * Immutable: [GameSession] replaces it on every move. Cells are indexed 0..80; masks use bit `d - 1`.
 */
@Serializable
data class SavedGame(
    val id: String,
    val kind: PuzzleKind,
    @Serializable(with = DifficultySerializer::class) val difficulty: Difficulty,
    val givens: List<Int>,
    val solution: List<Int>,
    /** Digits the player wrote (0 = empty). Givens are not copied here. */
    val values: List<Int>,
    val notes: List<Int>,
    /** Auto-note candidates explicitly removed by the player while Auto notes is on. */
    val autoNotesHidden: List<Int>? = null,
    /** Marks games using live overlay auto-notes (so older saves that wrote auto-notes into `notes` can clear cleanly). */
    val autoNotesOverlay: Boolean? = null,
    /** Seconds on the clock. */
    val elapsed: Double = 0.0,
    val mistakes: Int = 0,
    val hintsUsed: Int = 0,
    val usedNotes: Boolean = false,
    val autoNotes: Boolean = false,
    val completed: Boolean = false,
    val history: List<Move> = emptyList(),
    val selected: Int? = null,
    @Contextual val updatedAt: Instant,
    /** The digits so far in order, packed (see [SolveLog.Event]). Stays on this device. */
    val log: List<Int>? = null,
) {
    fun digit(index: Int): Int = if (givens[index] != 0) givens[index] else values[index]

    fun isGiven(index: Int): Boolean = givens[index] != 0

    fun isWrong(index: Int): Boolean = givens[index] == 0 && values[index] != 0 && values[index] != solution[index]

    /** The full board as the player sees it. */
    val board: List<Int> get() = List(81) { digit(it) }

    val isSolved: Boolean get() = (0 until 81).all { digit(it) == solution[it] }

    val filledCount: Int get() = (0 until 81).count { digit(it) != 0 }

    /** Nothing written yet, not even a note: not worth keeping as a game in progress. */
    val isUntouched: Boolean get() = values.all { it == 0 } && notes.all { it == 0 }

    /** 0..1, for progress rings. */
    val progress: Double
        get() {
            val open = givens.count { it == 0 }
            if (open <= 0) return 1.0
            val done = (0 until 81).count { givens[it] == 0 && values[it] != 0 }
            return done.toDouble() / open.toDouble()
        }

    /** Candidates implied by the digits on the board. */
    fun candidates(index: Int): Int {
        if (digit(index) != 0) return 0
        var used = 0
        for (peer in Board.peers[index]) {
            val d = digit(peer)
            if (d != 0) used = used or Board.bit(d)
        }
        return Board.all and used.inv()
    }

    /** Auto-note candidates for a cell: shown only when 2 or more legal options remain. */
    fun autoCandidates(index: Int): Int {
        val mask = candidates(index)
        return if (Integer.bitCount(mask) >= 2) mask else 0
    }

    /** Notes actually shown in a cell: manual notes, plus live 2+-option auto notes when enabled. */
    fun displayedNotes(index: Int): Int {
        if (digit(index) != 0) return 0
        if (!autoNotes) return notes[index]
        val hidden = autoNotesHidden?.get(index) ?: 0
        return (autoCandidates(index) and hidden.inv()) or notes[index]
    }

    /** How many times each digit appears, indexed 1..9 (index 0 counts empty cells). */
    val digitCounts: List<Int>
        get() {
            val counts = IntArray(10)
            for (index in 0 until 81) counts[digit(index)] += 1
            return counts.toList()
        }

    /** True when the cell's digit repeats elsewhere in its row, column or box. */
    fun conflicts(index: Int): Boolean {
        val d = digit(index)
        if (d == 0) return false
        return Board.peers[index].any { digit(it) == d }
    }

    /**
     * Every filled cell whose digit repeats in its row, column or box.
     *
     * Only the rules decide this, never the solution: a wrong digit that clashes with nothing is not
     * here, and a right digit that a wrong one copies is. So it can be shown to purists who turn off
     * "Mark mistakes" without giving anything away. (`SavedGame+Conflicts.swift`.)
     */
    val conflictingCells: Set<Int>
        get() {
            val cells = HashSet<Int>()
            for (unit in Board.units) {
                val seen = HashMap<Int, Int>()
                for (index in unit) {
                    val d = digit(index)
                    if (d == 0) continue
                    val first = seen[d]
                    if (first != null) {
                        cells.add(first)
                        cells.add(index)
                    } else {
                        seen[d] = index
                    }
                }
            }
            return cells
        }

    companion object {
        /** A fresh game, as Swift's `SavedGame(kind:puzzle:)`. */
        operator fun invoke(kind: PuzzleKind, puzzle: Puzzle, updatedAt: Instant = QuodClock.system.now()): SavedGame = SavedGame(
            id = PuzzleSeed.id(kind, puzzle.difficulty),
            kind = kind,
            difficulty = puzzle.difficulty,
            givens = puzzle.givens,
            solution = puzzle.solution,
            values = List(81) { 0 },
            notes = List(81) { 0 },
            autoNotesHidden = null,
            autoNotesOverlay = true,
            elapsed = 0.0,
            mistakes = 0,
            hintsUsed = 0,
            usedNotes = false,
            autoNotes = false,
            completed = false,
            history = emptyList(),
            // Start in the middle, where the eye lands.
            selected = if (puzzle.givens[40] == 0) 40 else puzzle.givens.indexOf(0).takeIf { it >= 0 },
            updatedAt = updatedAt,
        )
    }
}

/** A finished puzzle. Field for field the iOS `SolveRecord`, in the same JSON. */
@Serializable
data class SolveRecord(
    val id: String,
    val kind: PuzzleKind,
    @Serializable(with = DifficultySerializer::class) val difficulty: Difficulty,
    val seconds: Double,
    val mistakes: Int,
    val hints: Int,
    val usedNotes: Boolean,
    val solvedOn: Day,
    @Contextual val finishedAt: Instant,
    val style: BoardStyle,
    val appearance: Appearance,
) {
    /** Only unassisted solves can set a personal best. */
    val countsForBest: Boolean get() = hints == 0

    /** A daily solved on its own day counts toward the streak. */
    val countsForStreak: Boolean get() = kind.day == solvedOn
}
