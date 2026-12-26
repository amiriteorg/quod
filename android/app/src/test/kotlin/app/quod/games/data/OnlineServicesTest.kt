package app.quod.games.data

import androidx.lifecycle.SavedStateHandle
import app.quod.engine.Difficulty
import app.quod.game.Day
import app.quod.game.GameSession
import app.quod.game.InMemoryKeyValueStore
import app.quod.game.InMemoryStorage
import app.quod.game.QuodClock
import app.quod.games.ui.QuodViewModel
import app.quod.games.ui.Route
import app.quod.games.ui.Tab
import app.quod.games.ui.social.FakeApi
import app.quod.games.ui.today.ZoomKeys
import app.quod.online.Account
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** The app's online wiring: scores sent after a solve, kept while offline, and sent when the connection returns. */
class OnlineServicesTest {
    private val today = Day(2026, 12, 1)
    private val clock = object : QuodClock {
        override fun now(): Instant = Instant.parse("2026-12-01T09:00:00Z")
        override fun zone(): ZoneId = ZoneOffset.UTC
    }
    private val api = FakeApi()
    private val storage = InMemoryStorage()

    private fun routes() {
        api.on("POST", "/v1/auth/login", body = FakeApi.session("tok"))
        api.on("GET", "/v1/me", body = """{"profile":${FakeApi.profile()},"blocked":[],"incomingRequests":0}""")
        api.on("GET", "/v1/me/sync", body = """{"cursor":5,"full":true,"games":[],"records":[]}""")
        api.on("POST", "/v1/me/records", 204, "")
        api.on("PUT", "/v1/me/stats", 204, "")
        api.on("DELETE", "/v1/me/games/daily:2026-12-01:easy", body = """{"updatedAt":6}""")
        api.on("POST", "/v1/scores", body = """{"ranked":true,"rank":1,"total":1,"best":120}""")
    }

    /** Run [block] with services whose background work lives in a scope cancelled at the end. */
    private fun withServices(block: suspend CoroutineScope.(OnlineServices, SudokuRepository, Account) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        try {
            routes()
            val repository = SudokuRepository(storage, InMemoryKeyValueStore(), clock)
            val account = api.account()
            val online = OnlineServices(repository.store, storage, account, scope, clock)
            block(online, repository, account)
        } finally {
            scope.cancel()
        }
    }

    private fun solve(session: GameSession) {
        val game = session.state.value.game
        for (i in 0 until 81) if (game.givens[i] == 0) {
            session.select(i)
            session.enter(game.solution[i])
        }
    }

    @Test fun aDailySolvedSignedInIsSentAndRanked() = withServices { online, repository, account ->
        account.login("ada", "pw")
        val vm = QuodViewModel(repository, SavedStateHandle(), this, online)
        vm.openDaily(today, Difficulty.Easy, ZoomKeys.DAILY)!!.join()
        val id = (vm.routes.last() as Route.Play).gameId
        val session = vm.session(id)!!
        solve(session)
        vm.finish(id, session)
        repeat(20) { if (vm.ranks[id] == null) yield() }
        assertEquals(1, vm.ranks[id]?.rank)
        assertTrue("POST /v1/scores" in api.calls)
        val score = api.seen.first { it.path == "/v1/scores" }.body!!
        assertTrue(score.contains("\"date\":\"2026-12-01\"") && score.contains("\"difficulty\":\"easy\""))
        assertTrue(online.sync.pendingScores.items.isEmpty())
    }

    @Test fun aDailySolvedOfflineWaitsAndIsSentWhenTheConnectionReturns() = withServices { online, repository, account ->
        account.login("ada", "pw")
        api.offline = true
        online.onConnectivity(false)
        val vm = QuodViewModel(repository, SavedStateHandle(), this, online)
        vm.openDaily(today, Difficulty.Easy, ZoomKeys.DAILY)!!.join()
        val id = (vm.routes.last() as Route.Play).gameId
        val session = vm.session(id)!!
        solve(session)
        vm.finish(id, session)
        repeat(20) { yield() }
        assertNull("no rank offline", vm.ranks[id])
        assertEquals(listOf("2026-12-01"), online.sync.pendingScores.items.map { it.date })
        assertTrue(account.isSignedIn)

        // Back online: the queue drains.
        api.offline = false
        online.onConnectivity(true)!!.join()
        assertTrue(online.sync.pendingScores.items.isEmpty())
        assertTrue("POST /v1/scores" in api.calls)
    }

    @Test fun theQueueSurvivesARestartAndDrainsAtLaunch() = runBlocking {
        // First run: solved offline, then the app is killed.
        withServices { online, repository, account ->
            account.login("ada", "pw")
            api.offline = true
            val vm = QuodViewModel(repository, SavedStateHandle(), this, online)
            vm.openDaily(today, Difficulty.Easy, ZoomKeys.DAILY)!!.join()
            val id = (vm.routes.last() as Route.Play).gameId
            val session = vm.session(id)!!
            solve(session)
            vm.finish(id, session)
            repeat(20) { yield() }
            assertEquals(1, online.sync.pendingScores.items.size)
        }
        // Next launch, online: the same files, a new process.
        api.offline = false
        api.seen.clear()
        withServices { online, _, account ->
            account.login("ada", "pw")
            assertEquals(1, online.sync.pendingScores.items.size)
            online.onForeground()!!.join()
            assertTrue(online.sync.pendingScores.items.isEmpty())
            assertTrue("POST /v1/scores" in api.calls)
        }
    }

    @Test fun signedOutAScoreIsQueuedForLater() = withServices { online, repository, _ ->
        val vm = QuodViewModel(repository, SavedStateHandle(), this, online)
        vm.openDaily(today, Difficulty.Easy, ZoomKeys.DAILY)!!.join()
        val id = (vm.routes.last() as Route.Play).gameId
        val session = vm.session(id)!!
        solve(session)
        vm.finish(id, session)
        repeat(20) { yield() }
        assertEquals(1, online.sync.pendingScores.items.size)
        assertFalse("POST /v1/scores" in api.calls)
    }

    @Test fun twoTriggersInARowShareOneSync() = withServices { online, _, account ->
        account.login("ada", "pw")
        val first = online.syncAccountState()
        val second = online.syncAccountState()
        assertNotNull(first)
        assertSame(first, second)
        first!!.join()
        // Coming online when already online is not a trigger.
        assertNull(online.onConnectivity(true))
    }

    @Test fun pullingMeBringsWhatWasPlayedElsewhere() = withServices { online, repository, account ->
        account.login("ada", "pw")
        online.refresh(progress = false)
        assertFalse("Friends has no progress to show", "GET /v1/me/sync" in api.calls)
        online.refresh(progress = true)
        assertTrue("GET /v1/me/sync" in api.calls)
    }

    @Test fun theRankOpensThatDaysBoard() = withServices { online, repository, _ ->
        val vm = QuodViewModel(repository, SavedStateHandle(), this, online)
        vm.openDaily(today, Difficulty.Hard, ZoomKeys.DAILY)!!.join()
        vm.showBoard(today, Difficulty.Hard)
        assertEquals(Tab.Friends, vm.tab)
        assertEquals(listOf<Route>(Route.Home), vm.routes.toList())
        assertEquals(Difficulty.Hard, vm.boardFocus?.difficulty)
    }
}
