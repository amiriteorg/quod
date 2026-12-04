package app.quod.games.data

import android.content.Context
import androidx.core.content.edit
import app.quod.games.ui.state.Appearance
import app.quod.games.ui.state.BoardStyle
import app.quod.games.ui.state.KeyCount
import app.quod.games.ui.state.LookSettings
import app.quod.games.ui.state.PlayPreferences
import app.quod.games.ui.state.Tint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Look and play settings on the device (QuodCore `QuodSettings`, SudokuGame `SudokuPreferences`),
 * kept in SharedPreferences under the same keys the iPhone app uses in UserDefaults.
 */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("quod.settings", Context.MODE_PRIVATE)

    private val _look = MutableStateFlow(readLook())
    val look: StateFlow<LookSettings> = _look.asStateFlow()

    private val _play = MutableStateFlow(readPlay())
    val play: StateFlow<PlayPreferences> = _play.asStateFlow()

    fun updateLook(change: (LookSettings) -> LookSettings) {
        val next = change(_look.value)
        _look.value = next
        prefs.edit {
            putString(STYLE, next.style.name.lowercase())
            putString(APPEARANCE, next.appearance.name.lowercase())
            putString(TINT, next.tint.name.lowercase())
            putBoolean(HAPTICS, next.haptics)
        }
    }

    fun updatePlay(change: (PlayPreferences) -> PlayPreferences) {
        val next = change(_play.value)
        _play.value = next
        prefs.edit {
            putBoolean("sudoku.showTimer", next.showTimer)
            putBoolean("sudoku.checkMistakes", next.checkMistakes)
            if (next.conflictsChoice == null) remove("sudoku.highlightConflicts") else putBoolean("sudoku.highlightConflicts", next.conflictsChoice)
            putBoolean("sudoku.highlightHouse", next.highlightHouse)
            putBoolean("sudoku.highlightSame", next.highlightSame)
            putBoolean("sudoku.autoCleanNotes", next.autoCleanNotes)
            putBoolean("sudoku.dimFinishedDigits", next.dimFinishedDigits)
            putString("sudoku.keyCount", next.keyCount.name.lowercase())
        }
    }

    private fun readLook() = LookSettings(
        style = enumOf(prefs.getString(STYLE, null), BoardStyle.Clean),
        appearance = enumOf(prefs.getString(APPEARANCE, null), Appearance.System),
        tint = enumOf(prefs.getString(TINT, null), Tint.Tangerine),
        haptics = prefs.getBoolean(HAPTICS, true),
    )

    private fun readPlay() = PlayPreferences(
        showTimer = prefs.getBoolean("sudoku.showTimer", true),
        checkMistakes = prefs.getBoolean("sudoku.checkMistakes", true),
        conflictsChoice = if (prefs.contains("sudoku.highlightConflicts")) prefs.getBoolean("sudoku.highlightConflicts", false) else null,
        highlightHouse = prefs.getBoolean("sudoku.highlightHouse", true),
        highlightSame = prefs.getBoolean("sudoku.highlightSame", true),
        autoCleanNotes = prefs.getBoolean("sudoku.autoCleanNotes", true),
        dimFinishedDigits = prefs.getBoolean("sudoku.dimFinishedDigits", true),
        keyCount = enumOf(prefs.getString("sudoku.keyCount", null), KeyCount.Remaining),
    )

    private inline fun <reified E : Enum<E>> enumOf(raw: String?, fallback: E): E =
        enumValues<E>().firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: fallback

    private companion object {
        const val STYLE = "quod.style"
        const val APPEARANCE = "quod.appearance"
        const val TINT = "quod.tint"
        const val HAPTICS = "quod.haptics"
    }
}
