package app.quod.game

import app.quod.engine.Difficulty
import app.quod.engine.Generator
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** A clock the test moves by hand, so timer tests need no sleeping. */
class TestClock(
    var instant: Instant = Instant.parse("2026-12-02T09:00:00Z"),
    var zoneId: ZoneId = ZoneOffset.UTC,
) : QuodClock {
    override fun now(): Instant = instant
    override fun zone(): ZoneId = zoneId

    fun advance(seconds: Double) {
        instant = instant.plusNanos((seconds * 1e9).toLong())
    }
}

/** Collects the haptic events and the last saved game, as the Swift tests' `Recorder`. */
class Recorder {
    val events = ArrayList<Haptics.Event>()
    var saved: SavedGame? = null
}

/** A practice session on a generated puzzle with fresh preferences. */
fun makeSession(
    difficulty: Difficulty = Difficulty.Easy,
    seed: String = "session",
    prefs: SudokuPreferences = SudokuPreferences(InMemoryKeyValueStore()),
    clock: TestClock = TestClock(),
): Pair<GameSession, Recorder> {
    val puzzle = Generator.generate(seed, difficulty)
    val game = SavedGame(PuzzleKind.Practice(1), puzzle, updatedAt = clock.now())
    val recorder = Recorder()
    val session = GameSession(game, prefs, feedback = { recorder.events.add(it) }, persist = { recorder.saved = it }, clock = clock)
    return session to recorder
}

fun bit(digit: Int): Int = app.quod.engine.Board.bit(digit)
