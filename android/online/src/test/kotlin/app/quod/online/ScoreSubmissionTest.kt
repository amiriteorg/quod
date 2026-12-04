package app.quod.online

import app.quod.engine.Difficulty
import app.quod.game.Appearance
import app.quod.game.BoardStyle
import app.quod.game.Day
import app.quod.game.InMemoryKeyValueStore
import app.quod.game.InMemoryStorage
import app.quod.game.PuzzleFactory
import app.quod.game.SavedGame
import app.quod.game.SudokuStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.ContinuationInterceptor

private val factory = PuzzleFactory()

private fun solved(game: SavedGame, seconds: Double, hints: Int = 0): SavedGame = game.copy(
    values = List(81) { if (game.givens[it] == 0) game.solution[it] else 0 },
    elapsed = seconds,
    hintsUsed = hints,
    completed = true,
)

/** Daily scores: what is sent, what waits, and the stats that go with them (the online parts of `SessionTests.swift`). */
class ScoreSubmissionTest {
    private val server = StubServer()

    private fun test(body: suspend CoroutineScope.(CoroutineScope) -> Unit) = runBlocking {
        val job = SupervisorJob()
        try {
            body(CoroutineScope(coroutineContext[ContinuationInterceptor]!! + job))
        } finally {
            job.cancel()
        }
    }

    /** Signing in starts a sync, signing out stops it: iOS's `.onChange(of: account.username)`. */
    @Test fun followingTheAccountSyncsOnSignIn() = test { scope ->
        val storage = InMemoryStorage()
        val store = SudokuStore(storage, today = { Day(2026, 12, 2) }, clock = TestClock(), factory = factory)
        val account = Account(MemoryTokenStore(), InMemoryKeyValueStore(), server.base, server)
        val sync = SudokuSync(store, storage, account, scope, TestClock())
        val following = sync.followAccount(account)
        kotlinx.coroutines.yield()
        assertTrue("The current state is not acted on", server.requests.isEmpty())

        server.on("POST", "/v1/auth/login", StubReply.Json(200, Fixture.session(token = "tok")))
        server.on("GET", "/v1/me", StubReply.Json(200, Fixture.me()))
        server.on("GET", "/v1/me/sync", StubReply.Json(200, """{"cursor":0,"full":true,"games":[],"records":[]}"""))
        account.login("ada", "correct horse")
        repeat(20) { if ("GET /v1/me/sync" !in server.calls) kotlinx.coroutines.delay(10) }
        assertTrue(server.calls.toString(), "GET /v1/me/sync" in server.calls)
        assertEquals("ada", sync.ledger.account)
        following.cancel()
    }

    /** Port of `refreshDayUpdatesStreakAndRemoteStatsAcrossMidnight`, with its guest score queue. */
    @Test fun refreshDayUpdatesStreakAndRemoteStatsAcrossMidnight() = test { scope ->
        var day = Day(2026, 12, 2)
        val storage = InMemoryStorage()
        val store = SudokuStore(storage, today = { day }, clock = TestClock(), factory = factory)
        val sync = SudokuSync(store, storage, server = null, scope = scope, clock = TestClock())

        val easy = store.daily(day, Difficulty.Easy)
        val finishedEasy = solved(easy, 165.0)
        val outcome = store.finish(finishedEasy, BoardStyle.Clean, Appearance.System)
        assertEquals(1, store.currentStreak)
        assertEquals(1, store.remoteStats.solved)
        assertEquals(1, store.remoteStats.streak)
        assertEquals(1, store.remoteStats.longestStreak)
        assertEquals(165, store.remoteStats.best.easy)

        // Guest daily solve queues locally for when the player signs in.
        val guestAccount = Account(MemoryTokenStore(), InMemoryKeyValueStore(), server.base, server)
        assertNull(sync.submitOnline(finishedEasy, outcome.record, guestAccount))
        assertEquals(1, sync.pendingScores.items.size)
        assertEquals("2026-12-02", sync.pendingScores.items[0].date)
        assertEquals(165, sync.pendingScores.items[0].seconds)
        assertTrue("A guest sends nothing", server.requests.isEmpty())

        // Same day: refreshDay is a no-op.
        assertFalse(store.refreshDay())
        assertEquals(0, store.dayRevision)

        // Next day: streak still alive at 1, revision increments.
        day = day.adding(1)
        assertTrue(store.refreshDay())
        assertEquals(1, store.dayRevision)
        assertEquals(1, store.currentStreak)
        assertTrue(store.dailiesSolved(day).isEmpty())

        // Two days after solve without playing: streak drops to 0, longestStreak and solved stay 1.
        day = day.adding(1)
        assertTrue(store.refreshDay())
        assertEquals(2, store.dayRevision)
        assertEquals(0, store.currentStreak)
        assertEquals(1, store.longestStreak)
        assertEquals(0, store.remoteStats.streak)
        assertEquals(1, store.remoteStats.longestStreak)
        assertEquals(1, store.remoteStats.solved)
    }

    @Test fun onlyAnOnDayDailyMakesAScore() = test { _ ->
        val day = Day(2026, 12, 2)
        val store = SudokuStore(InMemoryStorage(), today = { day }, clock = TestClock(), factory = factory)
        val daily = solved(store.daily(day, Difficulty.Medium), 402.4)
        val record = store.finish(daily, BoardStyle.Clean, Appearance.System).record
        val submission = store.scoreSubmission(daily, record)!!
        assertEquals(
            ScoreSubmission("2026-12-02", "medium", 402, 0, 0, daily.solution.joinToString(""), "2026-12-02"),
            submission,
        )

        val archive = solved(store.daily(day.adding(-3), Difficulty.Easy), 200.0)
        assertNull("An archive solve is not on its day", store.scoreSubmission(archive, store.finish(archive, BoardStyle.Clean, Appearance.System).record))
        val practice = solved(store.practice(Difficulty.Easy), 200.0)
        assertNull(store.scoreSubmission(practice, store.finish(practice, BoardStyle.Clean, Appearance.System).record))
    }

    @Test fun aSignedInSolveGoesUpWithStatsAndTheGuestQueueFollows() = test { scope ->
        val day = Day(2026, 12, 2)
        val storage = InMemoryStorage()
        val store = SudokuStore(storage, today = { day }, clock = TestClock(), factory = factory)
        val sync = SudokuSync(store, storage, server = null, scope = scope, clock = TestClock())
        val account = Account(MemoryTokenStore(), InMemoryKeyValueStore(), server.base, server)

        // Solved as a guest: queued.
        val easy = solved(store.daily(day, Difficulty.Easy), 165.0)
        sync.submitOnline(easy, store.finish(easy, BoardStyle.Clean, Appearance.System).record, account)
        assertEquals(1, sync.pendingScores.items.size)

        // Signed in, the next solve goes up, and the queue with it.
        server.on("POST", "/v1/auth/login", StubReply.Json(200, Fixture.session(token = "tok")))
        server.on("GET", "/v1/me", StubReply.Json(200, """{"profile":${Fixture.profile().replace("\"solved\":42", "\"solved\":0")},"blocked":[]}"""))
        account.login("ada", "correct horse")
        server.on("POST", "/v1/scores", StubReply.Json(201, """{"ranked":true,"rank":1,"total":1,"best":300}"""))
        server.on("PUT", "/v1/me/stats", StubReply.Empty(204))
        val hard = solved(store.daily(day, Difficulty.Hard), 300.0)
        val revision = sync.syncRevision.value
        val result = sync.submitOnline(hard, store.finish(hard, BoardStyle.Clean, Appearance.System).record, account)
        assertEquals(ScoreResult(ranked = true, rank = 1, total = 1, best = 300), result)
        assertTrue(sync.pendingScores.items.isEmpty())
        val scores = server.requests.filter { it.path == "/v1/scores" }.map { it.json!!["difficulty"]!!.jsonPrimitive.content }
        assertEquals(listOf("hard", "easy"), scores)
        val stats = server.requests.last { it.path == "/v1/me/stats" }
        assertEquals(2, stats.json!!["solved"]!!.jsonPrimitive.int)
        assertEquals(revision + 1, sync.syncRevision.value)

        // A permanent refusal is dropped, not retried.
        server.on("POST", "/v1/scores", StubReply.error(400, "invalid_solution"))
        val medium = solved(store.daily(day, Difficulty.Medium), 200.0)
        assertNull(sync.submitOnline(medium, store.finish(medium, BoardStyle.Clean, Appearance.System).record, account))
        assertTrue(sync.pendingScores.items.isEmpty())

        // Offline: kept for syncOnline.
        server.on("POST", "/v1/scores", StubReply.Fail(java.net.UnknownHostException()))
        sync.pendingScores.enqueue(ScoreSubmission("2026-12-02", "medium", 200, 0, 0, "1".repeat(81), "2026-12-02"))
        assertEquals(0, sync.syncOnline(account))
        assertEquals(1, sync.pendingScores.items.size)
        server.on("POST", "/v1/scores", StubReply.Json(201, """{"ranked":true,"rank":1,"total":1,"best":200}"""))
        assertEquals(1, sync.syncOnline(account))
        assertTrue(sync.pendingScores.items.isEmpty())
    }
}
