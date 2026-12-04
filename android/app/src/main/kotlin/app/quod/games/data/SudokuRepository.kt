package app.quod.games.data

import android.content.Context
import app.quod.engine.Difficulty
import app.quod.engine.Grader
import app.quod.engine.Technique
import app.quod.game.Day
import app.quod.game.GameSession
import app.quod.game.Haptics
import app.quod.game.KeyValueStore
import app.quod.game.ProfileStore
import app.quod.game.PuzzleFactory
import app.quod.game.PuzzleKind
import app.quod.game.QuodClock
import app.quod.game.QuodExport
import app.quod.game.QuodSettings
import app.quod.game.QuodStorage
import app.quod.game.SavedGame
import app.quod.game.SudokuPreferences
import app.quod.game.SudokuStore
import app.quod.game.today
import java.io.File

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
        )
    }

    /** The player's data as one JSON value (`QuodExport`); write [QuodExport.encoded] to share it. */
    fun export(appVersion: String?): QuodExport = store.makeExport(settings, prefs, appVersion = appVersion)

    companion object {
        /** The device's repository: files under `filesDir/Quod`, settings in the app's preferences file. */
        fun create(context: Context): SudokuRepository = SudokuRepository(
            storage = FileStorage(File(context.filesDir, "Quod")),
            keyValues = SharedPreferencesKeyValueStore(
                context.getSharedPreferences(SharedPreferencesKeyValueStore.FILE, Context.MODE_PRIVATE),
            ),
        )
    }
}
