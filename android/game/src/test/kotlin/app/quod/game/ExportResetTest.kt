package app.quod.game

import app.quod.engine.Difficulty
import app.quod.engine.Generator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

private val exportToday = Day(2026, 12, 3)

/** "Export my data" and "Reset local progress". Port of `ExportResetTests.swift`. */
class ExportResetTest {
    private val storage = InMemoryStorage()
    private val profileStorage = InMemoryStorage()
    private val clock = TestClock()

    private fun record(difficulty: Difficulty, kind: PuzzleKind, seconds: Double, hints: Int = 0) = SolveRecord(
        id = PuzzleSeed.id(kind, difficulty), kind = kind, difficulty = difficulty, seconds = seconds,
        mistakes = 1, hints = hints, usedNotes = true, solvedOn = exportToday,
        finishedAt = Instant.ofEpochSecond(1_800_000_000 + seconds.toLong()), style = BoardStyle.Book, appearance = Appearance.Night,
    )

    /** A store with two solves, a trophy, a practice number and a game in progress, all in storage. */
    private fun seededStore(): SudokuStore {
        listStore(storage, "sudoku", "records", SolveRecord.serializer())
            .save(listOf(record(Difficulty.Hard, PuzzleKind.Practice(4), 1500.0, hints = 2), record(Difficulty.Easy, PuzzleKind.Daily(exportToday), 240.0)))
        val store = SudokuStore(storage, ProfileStore(profileStorage, clock), clock, today = { exportToday })
        store.save(SavedGame(PuzzleKind.Practice(9), Generator.generate("export", Difficulty.Medium)))
        return store
    }

    @Test fun exportsRecordsMetaProfileAndSettings() {
        val store = seededStore()
        val settings = QuodSettings(InMemoryKeyValueStore()).apply { style = BoardStyle.Pixel }
        val prefs = SudokuPreferences(InMemoryKeyValueStore()).apply { checkMistakes = false; numberFirst = true }
        val reminder = QuodExport.Settings.Reminder.default.copy(hour = 7)
        val now = Instant.ofEpochSecond(1_801_000_000)

        val export = store.makeExport(settings, prefs, reminder, now = now, appVersion = "1.1.0")

        assertEquals("quod.export", export.format)
        assertEquals(1, export.version)
        assertEquals("1.1.0", export.appVersion)
        assertEquals("Oldest first", listOf(240.0, 1500.0), export.sudoku.records.map { it.seconds })
        // Hard practice #4 is solved and no meta was saved, so the store resumes Hard at 5 rather than
        // reusing a number (SudokuStore.healPracticeNumbers); the others start at 1.
        assertEquals(mapOf("easy" to 1, "medium" to 1, "hard" to 5), export.sudoku.nextPractice)
        assertEquals(store.profile.look, export.profile.look)
        assertEquals(store.profile.stickers, export.profile.stickers)
        assertEquals(BoardStyle.Pixel, export.settings.style)
        assertFalse(export.settings.checkMistakes)
        assertTrue("The effective value, not the raw choice", export.settings.highlightConflicts)
        assertEquals(true, export.settings.numberFirst)
        assertEquals(QuodExport.Settings.Reminder(on = false, hour = 7, minute = 0), export.settings.reminder)
    }

    @Test fun encodesReadableJSONThatReadsBack() {
        val store = seededStore()
        val now = Instant.ofEpochSecond(1_801_000_000) // 2027-01-26T21:46:40Z
        val export = store.makeExport(QuodSettings(InMemoryKeyValueStore()), SudokuPreferences(InMemoryKeyValueStore()), now = now, appVersion = null)

        val data = export.encoded()
        val json = Json.parseToJsonElement(data).jsonObject
        assertEquals("No app version when unknown", setOf("format", "version", "exportedAt", "sudoku", "profile", "settings"), json.keys)
        assertEquals("ISO 8601, not seconds since 2001", "2027-01-26T21:46:40Z", json.getValue("exportedAt").jsonPrimitive.content)
        assertTrue("Pretty-printed with sorted keys", data.contains("\n  \"format\" : \"quod.export\""))
        assertTrue("Days read as dates", data.contains("\"solvedOn\" : \"2026-12-03\""))

        val back = QuodExport.decode(data)
        assertEquals(export.sudoku.records.map { it.id }, back.sudoku.records.map { it.id })
        assertEquals(listOf(0, 2), back.sudoku.records.map { it.hints })
        assertEquals(now, back.exportedAt)
        assertEquals(export.settings, back.settings)
        assertEquals(export.profile.look, back.profile.look)
        assertEquals("Stable: encoding twice gives the same text", data, back.encoded())
    }

    @Test fun theFileIsNamedForTheDay() {
        val zone = ZoneId.of("Europe/Copenhagen")
        val store = SudokuStore(storage, ProfileStore(profileStorage, clock), clock, today = { exportToday })
        val export = store.makeExport(QuodSettings(), SudokuPreferences(), now = exportToday.date(zone), appVersion = null)
        assertEquals("Quod data 2026-12-03.json", export.fileName(zone))
        // The name follows the player's day, not UTC's.
        val lateEvening = Instant.parse("2026-12-03T23:30:00Z")
        assertEquals("Quod data 2026-12-04.json", export.copy(exportedAt = lateEvening).fileName(ZoneId.of("Asia/Tokyo")))
        assertEquals("Quod data 2026-12-03.json", export.copy(exportedAt = lateEvening).fileName(ZoneOffset.UTC))
    }

    @Test fun resetForgetsProgressButKeepsTheLook() {
        val store = seededStore()
        store.profile.unlock(stickers = listOf("star"))
        val stickers = store.profile.stickers
        store.practiceNumber(Difficulty.Medium)
        assertEquals(2, store.records.size)
        assertFalse(store.games.isEmpty())

        store.resetProgress()

        assertTrue(store.records.isEmpty())
        assertTrue(store.games.isEmpty())
        assertTrue(store.trophies.isEmpty())
        assertEquals(0, store.currentStreak)
        assertNull(store.best(Difficulty.Easy))
        assertEquals(1, store.practiceNumber(Difficulty.Hard))
        assertEquals("Stickers and the look stay", stickers, store.profile.stickers)
        assertTrue(store.state.value.records.isEmpty())

        val reopened = SudokuStore(storage, ProfileStore(profileStorage, clock), clock, today = { exportToday })
        assertTrue("Gone from storage too", reopened.records.isEmpty())
        assertTrue(reopened.games.isEmpty())
        assertTrue(reopened.profile.hasSticker("star"))
    }
}
