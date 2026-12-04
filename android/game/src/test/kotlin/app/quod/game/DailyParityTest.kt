package app.quod.game

import app.quod.engine.Board
import app.quod.engine.Difficulty
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The store's dailies, end to end, against the server-generated fixtures in
 * `android/engine/src/test/resources/fixtures/dailies.json` (see `android/engine/fixtures/make-fixtures.ts`):
 * the seed the app derives for a day, and the grid `SudokuStore.daily` opens.
 */
class DailyParityTest {
    private val entries = run {
        val text = requireNotNull(DailyParityTest::class.java.getResource("/fixtures/dailies.json")).readText()
        Json.parseToJsonElement(text).jsonObject.getValue("entries").jsonArray.map { it.jsonObject }
    }

    @Test fun everyDailySeedMatchesTheServer() {
        assertTrue(entries.size >= 180)
        for (entry in entries) {
            val day = requireNotNull(Day.parse(entry.getValue("date").jsonPrimitive.content))
            val difficulty = requireNotNull(Difficulty.of(entry.getValue("difficulty").jsonPrimitive.content))
            assertEquals(entry.getValue("seed").jsonPrimitive.content, PuzzleSeed.seed(PuzzleKind.Daily(day), difficulty))
        }
    }

    @Test fun theStoreOpensTheServersDailies() = runBlocking<Unit> {
        // A week of dailies at every level through the store; the engine's own parity test covers every day.
        for (entry in entries.take(21)) {
            val day = requireNotNull(Day.parse(entry.getValue("date").jsonPrimitive.content))
            val difficulty = requireNotNull(Difficulty.of(entry.getValue("difficulty").jsonPrimitive.content))
            val store = SudokuStore(InMemoryStorage(), today = { day }, clock = TestClock())
            val game = store.daily(day, difficulty)
            assertEquals("$day $difficulty", entry.getValue("puzzle").jsonPrimitive.content, Board.string(game.givens))
            assertEquals("$day $difficulty", entry.getValue("solution").jsonPrimitive.content, Board.string(game.solution))
            assertEquals("daily:${day.key}:${difficulty.rawValue}", game.id)
        }
    }
}
