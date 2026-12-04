package app.quod.games.ui.state

import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

/**
 * The seam between the screens and the game model. The screens only ever talk to these two
 * interfaces; `ui.sample` implements them with sample data until `:game` is wired in.
 *
 * `SudokuRepository` is `SudokuStore`; `GameController` is `GameSession`.
 */
interface SudokuRepository {
    /** Everything outside the Play screen reads this snapshot; a new value recomposes them. */
    val state: StateFlow<StoreState>

    /** Resume or begin a daily (composing it off the main thread). Returns the game id. */
    suspend fun daily(day: LocalDate, difficulty: Difficulty): String

    /** Resume the open practice puzzle of a level, or begin the next one when `fresh`. Returns the game id. */
    suspend fun practice(difficulty: Difficulty, fresh: Boolean = false): String

    /**
     * A live session for a game id, or null if the game is gone. One per open Play screen. `feedback`
     * receives the haptic events the session's actions produce (GameSession's `feedback` closure);
     * `preferences` is read at each action (mistake marks, tidy notes).
     */
    fun session(gameId: String, feedback: Feedback, preferences: () -> PlayPreferences): GameController?

    /** Record a solve and work out what it earned. `SudokuStore.finish(_:style:appearance:)`. */
    fun finish(session: GameController, style: BoardStyle, appearance: Appearance): SolveResult

    /** Re-check the local calendar day (app foreground, midnight). */
    fun refreshDay()

    /** Forget games in progress, solves and trophies on this device. Settings stay. */
    fun resetProgress()

    /** A plain JSON copy of the player's solves, trophies and settings (`QuodExport`). */
    fun exportJson(look: LookSettings, preferences: PlayPreferences): String
}

/** `GameSession`'s actions. Every mutation publishes a new [GameUiState]. */
interface GameController {
    val state: StateFlow<GameUiState>

    /** With the app's foreground state: the clock never runs in the background. */
    fun setActive(active: Boolean)

    /** Pause without toggling, for leaving the app. */
    fun pause()
    fun togglePause()

    fun select(index: Int?, haptic: Boolean = true)
    fun moveSelection(rows: Int, cols: Int)
    fun toggleMode()

    /** A number key: writes in pen or toggles a pencil mark, by mode. */
    fun enter(digit: Int)

    /** Toggle a pencil mark whatever the mode (a long press on a number key). */
    fun toggleNote(digit: Int)
    fun erase()
    fun undo()
    fun redo()
    fun setAutoNotes(on: Boolean)

    /** Clear the grid; the clock, mistakes and hints carry on. */
    fun restart()

    /** Open a hint, or close the open one. */
    fun requestHint()

    /** The banner's main button: reveal, apply and advance, place the digit, or clear mistakes. */
    fun advanceHint()
    fun retreatHint()
    fun dismissHint()
}

/** QuodCore `Haptics.Event`: each has a distinct, quiet signature so the hand learns them. */
enum class HapticEvent {
    /** Moving the selection. */
    Tick,
    /** A key or button pressed down. */
    Press,
    /** Writing a digit. */
    Place,
    /** Writing or removing a pencil mark. */
    Note,
    Erase,
    Undo,
    /** The tap did nothing (a given cell, a finished digit). */
    Deny,
    /** A digit that breaks the solution. */
    Mistake,
    /** A row, column or box just closed correctly. */
    UnitComplete,
    /** The ninth copy of a digit just went in. */
    DigitComplete,
    /** The whole grid. */
    Solved,
    /** A switch or segmented control. */
    Toggle,
}

fun interface Feedback {
    fun play(event: HapticEvent)
}
