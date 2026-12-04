package app.quod.games.data

import android.content.SharedPreferences
import app.quod.game.KeyValueStore

/**
 * `:game`'s settings store over SharedPreferences, the Android `UserDefaults`. Keys are the iOS
 * app's (`quod.style`, `sudoku.showTimer`...). A value stored under another type reads as unset,
 * as a missing key does, so a stray entry can never crash the app.
 */
class SharedPreferencesKeyValueStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun getBoolean(key: String): Boolean? = read(key) { prefs.getBoolean(key, false) }
    override fun getInt(key: String): Int? = read(key) { prefs.getInt(key, 0) }
    override fun getString(key: String): String? = read(key) { prefs.getString(key, null) }

    override fun putBoolean(key: String, value: Boolean?) = edit(key, value) { putBoolean(key, it) }
    override fun putInt(key: String, value: Int?) = edit(key, value) { putInt(key, it) }
    override fun putString(key: String, value: String?) = edit(key, value) { putString(key, it) }

    private inline fun <T> read(key: String, get: () -> T): T? {
        if (!prefs.contains(key)) return null
        return try {
            get()
        } catch (_: ClassCastException) {
            null
        }
    }

    private inline fun <T : Any> edit(key: String, value: T?, crossinline put: SharedPreferences.Editor.(T) -> Unit) {
        val editor = prefs.edit()
        if (value == null) editor.remove(key) else editor.put(value)
        editor.apply()
    }

    companion object {
        /** The preferences file the app has used since its first build; keep it, or settings are lost. */
        const val FILE = "quod.settings"
    }
}
