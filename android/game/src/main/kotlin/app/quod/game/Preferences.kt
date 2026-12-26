package app.quod.game

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What the small counter under each number key shows. */
@Serializable
enum class KeyCount(val rawValue: String) {
    @SerialName("remaining") Remaining("remaining"),
    @SerialName("placed") Placed("placed"),
    @SerialName("off") Off("off");

    val id: String get() = rawValue
    val title: String
        get() = when (this) {
            Remaining -> "Remaining"
            Placed -> "Placed"
            Off -> "Off"
        }

    companion object {
        fun of(rawValue: String?): KeyCount? = entries.firstOrNull { it.rawValue == rawValue }
    }
}

/**
 * Sudoku-specific play settings, kept under the iOS app's `UserDefaults` keys.
 *
 * Port of `SudokuPreferences.swift`. Setting a property saves it at once. Collect [state] to observe.
 */
class SudokuPreferences(private val defaults: KeyValueStore = InMemoryKeyValueStore()) {
    data class State(
        val showTimer: Boolean,
        val checkMistakes: Boolean,
        val highlightConflicts: Boolean,
        val highlightHouse: Boolean,
        val highlightSame: Boolean,
        val autoCleanNotes: Boolean,
        val dimFinishedDigits: Boolean,
        val numberFirst: Boolean,
        val keyCount: KeyCount,
    )

    var showTimer: Boolean = defaults.getBoolean(Keys.showTimer) ?: true
        set(value) { field = value; defaults.putBoolean(Keys.showTimer, value); publish() }

    /** Mark a wrong digit the moment it is written. */
    var checkMistakes: Boolean = defaults.getBoolean(Keys.checkMistakes) ?: true
        set(value) { field = value; defaults.putBoolean(Keys.checkMistakes, value); publish() }

    /**
     * Mark a digit that repeats in its row, column or box, by the rules alone (never the solution).
     * Until the player chooses, it is on exactly when "Mark mistakes" is off.
     */
    var highlightConflicts: Boolean
        get() = conflictsChoice ?: !checkMistakes
        set(value) { conflictsChoice = value }

    private var conflictsChoice: Boolean? = defaults.getBoolean(Keys.highlightConflicts)
        set(value) { field = value; defaults.putBoolean(Keys.highlightConflicts, value); publish() }

    /** Wash the row, column and box of the selected cell. */
    var highlightHouse: Boolean = defaults.getBoolean(Keys.highlightHouse) ?: true
        set(value) { field = value; defaults.putBoolean(Keys.highlightHouse, value); publish() }

    /** Wash every cell and pencil mark holding the selected digit. */
    var highlightSame: Boolean = defaults.getBoolean(Keys.highlightSame) ?: true
        set(value) { field = value; defaults.putBoolean(Keys.highlightSame, value); publish() }

    /** Writing a digit removes it from pencil marks it can see. */
    var autoCleanNotes: Boolean = defaults.getBoolean(Keys.autoCleanNotes) ?: true
        set(value) { field = value; defaults.putBoolean(Keys.autoCleanNotes, value); publish() }

    /** Dim a number key once all nine are placed. */
    var dimFinishedDigits: Boolean = defaults.getBoolean(Keys.dimFinishedDigits) ?: true
        set(value) { field = value; defaults.putBoolean(Keys.dimFinishedDigits, value); publish() }

    /** Pick a number, then tap the cells it goes in, instead of picking the cell first. */
    var numberFirst: Boolean = defaults.getBoolean(Keys.numberFirst) ?: false
        set(value) { field = value; defaults.putBoolean(Keys.numberFirst, value); publish() }

    /** Whether the number keys count remaining, placed, or nothing. */
    var keyCount: KeyCount = KeyCount.of(defaults.getString(Keys.keyCount)) ?: KeyCount.Remaining
        set(value) { field = value; defaults.putString(Keys.keyCount, value.rawValue); publish() }

    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<State> = _state.asStateFlow()

    private fun snapshot() = State(
        showTimer, checkMistakes, highlightConflicts, highlightHouse, highlightSame, autoCleanNotes, dimFinishedDigits, numberFirst, keyCount,
    )

    private fun publish() {
        _state.value = snapshot()
    }

    object Keys {
        const val showTimer = "sudoku.showTimer"
        const val checkMistakes = "sudoku.checkMistakes"
        const val highlightConflicts = "sudoku.highlightConflicts"
        const val highlightHouse = "sudoku.highlightHouse"
        const val highlightSame = "sudoku.highlightSame"
        const val autoCleanNotes = "sudoku.autoCleanNotes"
        const val dimFinishedDigits = "sudoku.dimFinishedDigits"
        const val numberFirst = "sudoku.numberFirst"
        const val keyCount = "sudoku.keyCount"
    }
}

/**
 * App-wide preferences shared by every game: look and feel. Port of `QuodSettings.swift` minus its
 * side effects (alternate app icon, widget refresh, haptics switch, SwiftUI theme), which the app
 * performs by collecting [state].
 */
class QuodSettings(private val defaults: KeyValueStore = InMemoryKeyValueStore()) {
    data class State(val style: BoardStyle, val appearance: Appearance, val tint: Tint, val haptics: Boolean)

    var style: BoardStyle = BoardStyle.of(defaults.getString(Keys.style)) ?: BoardStyle.Clean
        set(value) { field = value; defaults.putString(Keys.style, value.rawValue); publish() }

    var appearance: Appearance = Appearance.of(defaults.getString(Keys.appearance)) ?: Appearance.System
        set(value) { field = value; defaults.putString(Keys.appearance, value.rawValue); publish() }

    /** The accent. On iOS the home-screen icon follows it. */
    var tint: Tint = Tint.of(defaults.getString(Keys.tint)) ?: Tint.Tangerine
        set(value) { field = value; defaults.putString(Keys.tint, value.rawValue); publish() }

    var haptics: Boolean = defaults.getBoolean(Keys.haptics) ?: true
        set(value) { field = value; defaults.putBoolean(Keys.haptics, value); publish() }

    /** Light or dark for the app's chrome; null follows the system. Night plays dark. */
    val prefersDark: Boolean?
        get() = when (appearance) {
            Appearance.System -> null
            Appearance.Light -> false
            Appearance.Dark, Appearance.Night -> true
        }

    private val _state = MutableStateFlow(State(style, appearance, tint, haptics))
    val state: StateFlow<State> = _state.asStateFlow()

    private fun publish() {
        _state.value = State(style, appearance, tint, haptics)
    }

    object Keys {
        const val style = "quod.style"
        const val appearance = "quod.appearance"
        const val tint = "quod.tint"
        const val haptics = "quod.haptics"
    }
}
