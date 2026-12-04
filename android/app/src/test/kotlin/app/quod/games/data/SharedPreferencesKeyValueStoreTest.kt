package app.quod.games.data

import android.content.SharedPreferences
import app.quod.game.Appearance
import app.quod.game.BoardStyle
import app.quod.game.KeyCount
import app.quod.game.QuodSettings
import app.quod.game.SudokuPreferences
import app.quod.game.Tint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedPreferencesKeyValueStoreTest {
    @Test fun valuesRoundTripAndNullRemoves() {
        val prefs = FakeSharedPreferences()
        val kv = SharedPreferencesKeyValueStore(prefs)
        kv.putBoolean("sudoku.showTimer", false)
        kv.putInt("count", 3)
        kv.putString("quod.style", "book")
        assertEquals(false, kv.getBoolean("sudoku.showTimer"))
        assertEquals(3, kv.getInt("count"))
        assertEquals("book", kv.getString("quod.style"))
        kv.putString("quod.style", null)
        assertNull(kv.getString("quod.style"))
        assertFalse(prefs.contains("quod.style"))
    }

    @Test fun aMissingKeyIsNullNotAFalseDefault() {
        val kv = SharedPreferencesKeyValueStore(FakeSharedPreferences())
        assertNull(kv.getBoolean("sudoku.highlightConflicts"))
        assertNull(kv.getInt("n"))
    }

    @Test fun aValueOfAnotherTypeReadsAsUnset() {
        val prefs = FakeSharedPreferences()
        prefs.edit().putString("sudoku.showTimer", "yes").apply()
        val kv = SharedPreferencesKeyValueStore(prefs)
        assertNull(kv.getBoolean("sudoku.showTimer"))
        // So the setting falls back to its default instead of crashing.
        assertTrue(SudokuPreferences(kv).showTimer)
    }

    /** What the first Android build saved (its own SettingsStore, same file and keys) still reads. */
    @Test fun settingsSavedByTheFirstBuildCarryOver() {
        val prefs = FakeSharedPreferences()
        prefs.edit()
            .putString("quod.style", "book").putString("quod.appearance", "night").putString("quod.tint", "ocean")
            .putBoolean("quod.haptics", false)
            .putBoolean("sudoku.checkMistakes", false).putBoolean("sudoku.highlightConflicts", false)
            .putString("sudoku.keyCount", "placed")
            .apply()
        val kv = SharedPreferencesKeyValueStore(prefs)
        val look = QuodSettings(kv)
        assertEquals(BoardStyle.Book, look.style)
        assertEquals(Appearance.Night, look.appearance)
        assertEquals(Tint.Ocean, look.tint)
        assertFalse(look.haptics)
        val play = SudokuPreferences(kv)
        assertFalse(play.checkMistakes)
        assertFalse(play.highlightConflicts)
        assertEquals(KeyCount.Placed, play.keyCount)
    }

    @Test fun settingsWriteTheIosKeysAndValues() {
        val prefs = FakeSharedPreferences()
        val kv = SharedPreferencesKeyValueStore(prefs)
        QuodSettings(kv).apply { style = BoardStyle.Pixel; tint = Tint.Iris; haptics = false }
        SudokuPreferences(kv).apply { keyCount = KeyCount.Off; highlightConflicts = true }
        assertEquals("pixel", prefs.getString("quod.style", null))
        assertEquals("iris", prefs.getString("quod.tint", null))
        assertEquals(false, prefs.getBoolean("quod.haptics", true))
        assertEquals("off", prefs.getString("sudoku.keyCount", null))
        assertEquals(true, prefs.getBoolean("sudoku.highlightConflicts", false))
    }
}

/** SharedPreferences in memory, as strict as the real one: a getter of the wrong type throws. */
class FakeSharedPreferences : SharedPreferences {
    private val values = LinkedHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)
    override fun getString(key: String, defValue: String?): String? = if (key in values) values[key] as String? else defValue
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        @Suppress("UNCHECKED_CAST") (if (key in values) values[key] as MutableSet<String>? else defValues)
    override fun getInt(key: String, defValue: Int): Int = if (key in values) values[key] as Int else defValue
    override fun getLong(key: String, defValue: Long): Long = if (key in values) values[key] as Long else defValue
    override fun getFloat(key: String, defValue: Float): Float = if (key in values) values[key] as Float else defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = if (key in values) values[key] as Boolean else defValue
    override fun contains(key: String): Boolean = key in values
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val changes = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var clear = false
        override fun putString(key: String, value: String?) = apply { changes[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { changes[key] = values }
        override fun putInt(key: String, value: Int) = apply { changes[key] = value }
        override fun putLong(key: String, value: Long) = apply { changes[key] = value }
        override fun putFloat(key: String, value: Float) = apply { changes[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value }
        override fun remove(key: String) = apply { removals += key }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            if (clear) values.clear()
            removals.forEach { values.remove(it) }
            values.putAll(changes)
        }
    }
}
