package app.quod.games.ui.state

import androidx.compose.runtime.Immutable
import app.quod.engine.Difficulty
import app.quod.game.Accomplishment
import app.quod.game.Accomplishments
import app.quod.game.Day
import app.quod.game.HistorySource
import app.quod.game.PuzzleKind
import app.quod.game.PuzzleSeed
import app.quod.game.SavedGame
import app.quod.game.SolveHistory
import app.quod.game.SolveRecord
import app.quod.game.SudokuStore
import app.quod.game.SolveSummary
import java.time.Instant

/**
 * What every screen outside Play reads: [SudokuStore] at one published [state]. A new value each
 * time the store publishes, so Compose recomposes; every query is the store's own (or
 * [SolveHistory]'s), so the rules live in `:game` only.
 */
@Immutable
class StoreView(private val store: SudokuStore, val state: SudokuStore.State) {
    val today: Day = store.currentDay
    val records: List<SolveRecord> get() = state.records
    val trophies: Map<String, Instant> get() = state.trophies

    val currentStreak: Int by lazy { store.currentStreak }
    val longestStreak: Int by lazy { store.longestStreak }
    val streakDays: Set<Day> by lazy { store.streakDays }
    private val summary: SolveSummary by lazy { store.summary }

    fun status(kind: PuzzleKind, difficulty: Difficulty): SudokuStore.Status = store.status(kind, difficulty)

    /** The first solve of a puzzle, to look back on. */
    fun record(kind: PuzzleKind, difficulty: Difficulty): SolveRecord? = store.record(kind, difficulty)

    fun game(kind: PuzzleKind, difficulty: Difficulty): SavedGame? = state.games[PuzzleSeed.id(kind, difficulty)]

    fun practiceInProgress(difficulty: Difficulty): SavedGame? = store.practiceInProgress(difficulty)

    val latestInProgress: SavedGame? get() = store.latestInProgress

    /** What Today's Continue card offers: today's dailies have their own card. */
    val continued: SavedGame? get() = store.latestInProgress(besides = today)

    fun dailiesSolved(day: Day): Set<Difficulty> = store.dailiesSolved(day)

    fun dailiesStarted(day: Day): Set<Difficulty> = store.dailiesStarted(day)

    fun best(difficulty: Difficulty, dailyOnly: Boolean = false): Double? = store.best(difficulty, dailyOnly)

    fun best(difficulty: Difficulty, source: HistorySource): Double? = SolveHistory.best(state.records, difficulty, source)

    fun average(difficulty: Difficulty, source: HistorySource = HistorySource.All): Double? = SolveHistory.average(state.records, difficulty, source)

    fun solvedCount(difficulty: Difficulty? = null): Int = store.solvedCount(difficulty)

    fun history(level: Difficulty, source: HistorySource): List<SolveRecord> = store.history(level, source)

    fun trend(level: Difficulty, source: HistorySource): List<SolveHistory.TrendPoint> = SolveHistory.trend(state.records, level, source)

    /** An accomplishment's measured value (`Accomplishments.value`); null means nothing yet. */
    fun value(accomplishment: Accomplishment): Int? = Accomplishments.value(accomplishment, summary)
}
