package app.quod.games.data

import app.quod.engine.Difficulty
import app.quod.engine.Grader
import app.quod.engine.Technique
import app.quod.game.Day
import app.quod.game.GameSession
import app.quod.game.Haptics
import app.quod.game.KeyValueStore
import app.quod.game.LearnStore
import app.quod.game.ProfileStore
import app.quod.game.PuzzleFactory
import app.quod.game.PuzzleKind
import app.quod.game.QuodClock
import app.quod.game.QuodExport
import app.quod.game.QuodSettings
import app.quod.game.QuodStorage
import app.quod.game.SavedGame
import app.quod.game.SolveLog
import app.quod.game.SolveRecord
import app.quod.game.SolveStory
import app.quod.game.SudokuPreferences
import app.quod.game.SudokuStore
import app.quod.game.today
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The app's one set of `:game` objects, over Android storage: Sudoku progress, the profile, and the
 * look and play settings. Everything here is the shared model; this class only builds it and adds
 * what the Solved card needs to say after [SudokuStore.finish]. Use it from the main thread.
 */
class SudokuRepository(
    storage: QuodStorage,
    keyValues: KeyValueStore,
    clock: QuodClock = QuodClock.system,
    today: () -> Day = { clock.today() },
    val factory: PuzzleFactory = PuzzleFactory.shared,
) {
    val profile = ProfileStore(storage, clock)
    val store = SudokuStore(storage, profile, clock, today, factory)
    val prefs = SudokuPreferences(keyValues)
    val settings = QuodSettings(keyValues)
    /** Which lesson positions the player has found; kept on this device only, as on iOS. */
    val learn = LearnStore(storage, clock)

    /** A play session that saves every move and sends its feedback moments to [feedback]. */
    fun session(game: SavedGame, feedback: (Haptics.Event) -> Unit): GameSession = store.session(game, prefs, feedback)

    /** Today's grid for a level, composed (or taken from the cache) off the main thread. */
    suspend fun dailyGivens(day: Day, difficulty: Difficulty): List<Int> = factory.puzzle(PuzzleKind.Daily(day), difficulty).givens

    /** A finished puzzle, as the Solved card shows it. */
    data class Solve(
        val result: SudokuStore.Result,
        /** The level's best after this solve, for "Best 4:44". */
        val best: Double?,
        /** The hardest technique the grid needs, from the grader. */
        val hardest: Technique?,
        /** Practice always goes on; a daily while its day has one left to solve. */
        val hasNext: Boolean,
        /** The clues, and how this solve went in; the store keeps only a puzzle's first solve. */
        val givens: List<Int>,
        val log: SolveLog?,
    )

    /** Record the solve of [session] in the current look (`SudokuStore.finish`) and gather the card. */
    fun finish(session: GameSession): Solve {
        val game = session.snapshot
        val result = store.finish(game, settings.style, settings.appearance)
        return Solve(
            result = result,
            best = store.best(game.difficulty),
            hardest = Grader.grade(game.givens).hardest,
            hasNext = game.kind.day?.let { store.dailiesSolved(it).size < 3 } ?: true,
            givens = game.givens,
            log = SolveLog.of(game),
        )
    }

    /** What a finished puzzle can be looked back on with. */
    class Review(
        val givens: List<Int>,
        val solution: List<Int>,
        /** How it was filled in, or null when that was never logged on this device. */
        val story: SolveStory?,
        /** Where it slowed down, when it stopped for long enough to be worth saying. */
        val pause: SolveStory.Pause?,
        val hardest: Technique?,
    )

    /**
     * Look back on [record]: from [log], or the one the store kept, or from the finished grid alone.
     * The grading and the techniques run off the main thread.
     */
    suspend fun review(record: SolveRecord, log: SolveLog? = store.solveLog(record.id)): Review {
        val story = log?.let(SolveStory::of)
        val puzzle = if (story == null) factory.puzzle(record.kind, record.difficulty) else null
        return withContext(Dispatchers.Default) {
            val givens = story?.givens ?: puzzle!!.givens
            Review(
                givens = givens,
                solution = story?.solution ?: puzzle!!.solution,
                story = story,
                pause = story?.longestPause?.takeIf { it.seconds >= 10 },
                hardest = Grader.grade(givens).hardest,
            )
        }
    }

    /** The player's data as one JSON value (`QuodExport`); write [QuodExport.encoded] to share it. */
    fun export(appVersion: String?): QuodExport = store.makeExport(settings, prefs, appVersion = appVersion)
}
