package app.quod.games.ui.state

import androidx.compose.runtime.Immutable
import java.time.Instant
import java.time.LocalDate

/** SudokuGame `SudokuStore.Status`: how one daily (or any puzzle) stands. */
sealed interface PuzzleStatus {
    data object Fresh : PuzzleStatus
    data class Playing(val progress: Double, val elapsed: Double) : PuzzleStatus
    data class Solved(val seconds: Double) : PuzzleStatus
}

/** SudokuGame `SolveRecord`: a finished puzzle. */
@Immutable
data class SolveRecord(
    val id: String,
    val kind: PuzzleKind,
    val difficulty: Difficulty,
    val seconds: Double,
    val mistakes: Int,
    val hints: Int,
    val usedNotes: Boolean,
    val solvedOn: LocalDate,
    val finishedAt: Instant,
    val style: BoardStyle,
    val appearance: Appearance,
) {
    /** Only unassisted solves set a personal best. */
    val countsForBest: Boolean get() = hints == 0

    /** A daily solved on its own day counts toward the streak. */
    val countsForStreak: Boolean get() = kind.day == solvedOn
}

/** An unfinished game, as lists and cards show it (`SavedGame` without the move history). */
@Immutable
data class GameSummary(
    val id: String,
    val kind: PuzzleKind,
    val difficulty: Difficulty,
    val givens: List<Int>,
    val values: List<Int>,
    val progress: Double,
    val elapsed: Double,
    val updatedAt: Instant,
) {
    /** The player has written something (`latestInProgress` ignores untouched grids). */
    val isTouched: Boolean get() = values.any { it != 0 }
}

/**
 * What every Sudoku screen outside Play reads: one immutable snapshot of `SudokuStore`.
 *
 * The model owns the rules (streaks, trophies, accomplishment values); this keeps their results.
 * The query functions below are plain lookups and filters over those results, ported from
 * `SudokuStore` and `SolveHistory` so the screens read the same way the Swift views do.
 */
@Immutable
data class StoreState(
    /** The player's local calendar day. `SudokuStore.currentDay`. */
    val today: LocalDate,
    /** Every finished solve, oldest first. `SudokuStore.records`. */
    val records: List<SolveRecord>,
    /** Unfinished games. `SudokuStore.games` (values only). */
    val games: List<GameSummary>,
    /** Earned trophy ids and when. `SudokuStore.trophies`. */
    val trophies: Map<String, Instant>,
    val currentStreak: Int,
    val longestStreak: Int,
    /** Days with a daily solved on the day itself. `SudokuStore.streakDays`. */
    val streakDays: Set<LocalDate>,
    /** `Accomplishments.value(_, in: summary)` for each accomplishment id; null means nothing yet. */
    val accomplishmentValues: Map<String, Int?>,
    /** Today's daily grids (givens), once composed, for the Today card's thumbnail. */
    val dailyPreviews: Map<Difficulty, List<Int>> = emptyMap(),
) {
    fun game(kind: PuzzleKind, difficulty: Difficulty): GameSummary? =
        games.firstOrNull { it.kind == kind && it.difficulty == difficulty }

    fun status(kind: PuzzleKind, difficulty: Difficulty): PuzzleStatus {
        records.lastOrNull { it.kind == kind && it.difficulty == difficulty }?.let { return PuzzleStatus.Solved(it.seconds) }
        val game = game(kind, difficulty)
        if (game != null && (game.progress > 0 || game.elapsed >= 1)) return PuzzleStatus.Playing(game.progress, game.elapsed)
        return PuzzleStatus.Fresh
    }

    fun practiceInProgress(difficulty: Difficulty): GameSummary? =
        games.filter { it.difficulty == difficulty && !it.kind.isDaily }.maxByOrNull { it.updatedAt }

    /** The most recently touched unfinished game. */
    val latestInProgress: GameSummary?
        get() = games.filter { it.isTouched }.maxByOrNull { it.updatedAt }

    fun dailiesSolved(day: LocalDate): Set<Difficulty> =
        records.filter { it.kind.day == day }.map { it.difficulty }.toSet()

    fun dailiesStarted(day: LocalDate): Set<Difficulty> =
        games.filter { it.kind.day == day }.map { it.difficulty }.toSet()

    /** Fastest unassisted time for a level. */
    fun best(difficulty: Difficulty, source: HistorySource = HistorySource.All): Double? =
        records.filter { it.difficulty == difficulty && it.countsForBest && source.includes(it.kind) }.minOfOrNull { it.seconds }

    /** Mean unassisted time for a level. */
    fun average(difficulty: Difficulty, source: HistorySource = HistorySource.All): Double? {
        val times = records.filter { it.difficulty == difficulty && it.countsForBest && source.includes(it.kind) }.map { it.seconds }
        return if (times.isEmpty()) null else times.average()
    }

    fun solvedCount(difficulty: Difficulty? = null): Int = records.count { difficulty == null || it.difficulty == difficulty }

    /** A level's solves from one source, newest first. `SolveHistory.solves`. */
    fun history(difficulty: Difficulty, source: HistorySource): List<SolveRecord> =
        records.filter { it.difficulty == difficulty && source.includes(it.kind) }.sortedByDescending { it.finishedAt }
}

/** SudokuGame `HistorySource`. */
enum class HistorySource(val title: String) {
    All("All"), Daily("Daily"), Practice("Practice");

    fun includes(kind: PuzzleKind): Boolean = when (this) {
        All -> true
        Daily -> kind.isDaily
        Practice -> !kind.isDaily
    }
}

/** SudokuGame `SudokuStore.Result`: what a solve earned, for the Solved card. */
@Immutable
data class SolveResult(
    val record: SolveRecord,
    val previousBest: Double?,
    val isNewBest: Boolean,
    val streak: Int,
    val streakGrew: Boolean,
    val earned: List<Trophy>,
    /** The best time for the level after this solve, for the "Best 4:44" line. */
    val best: Double?,
    /** The hardest technique the grid needs (`Grader.grade(givens).hardest`). */
    val hardest: Technique?,
    /** Whether another puzzle follows: practice always; a daily while the day has one unsolved. */
    val hasNext: Boolean,
    /** Solved before: a replay earns nothing. */
    val isReplay: Boolean = false,
)
