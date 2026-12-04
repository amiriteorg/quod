package app.quod.online

import app.quod.engine.Difficulty
import app.quod.game.Appearance
import app.quod.game.BoardStyle
import app.quod.game.Day
import app.quod.game.GameSession
import app.quod.game.InMemoryKeyValueStore
import app.quod.game.InMemoryStorage
import app.quod.game.ProfileStore
import app.quod.game.PuzzleFactory
import app.quod.game.PuzzleKind
import app.quod.game.QuodClock
import app.quod.game.SavedGame
import app.quod.game.StickerCatalog
import app.quod.game.SudokuPreferences
import app.quod.game.SudokuStore
import app.quod.game.SwiftJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.ContinuationInterceptor
import kotlin.time.Duration.Companion.milliseconds

private val today = Day(2026, 12, 2)

/** Generated puzzles, shared by every test here: the same seeds give the same grids. */
private val factory = PuzzleFactory()

/**
 * The server's side of docs/API.md "Sync", in memory: per-account stamps, tombstones, the
 * earliest solve of each puzzle, a cursor. Each device reaches it through a [Device].
 */
class FakeSyncServer {
    data class Row(val state: SavedGame?, val deleted: Boolean, val stamp: Long)
    data class Held(val record: SyncRecord, val stamp: Long)

    val games = HashMap<String, HashMap<String, Row>>()
    val records = HashMap<String, HashMap<String, Held>>()
    val heads = HashMap<String, Long>()
    var clock = 1_764_590_400_000L

    /** What every device sent, as "PUT practice:easy:1" and so on. */
    val calls = ArrayList<String>()

    /** Answers every call with this error instead, when set. */
    var failure: APIError? = null

    /** Answers these game uploads with `bad_request`. */
    var refuse: Set<String> = emptySet()

    fun stamp(account: String): Long {
        clock += 1
        val next = maxOf(clock, (heads[account] ?: 0) + 1)
        heads[account] = next
        return next
    }
}

class Device(val server: FakeSyncServer, var signedInAs: String? = null) : ProgressServer {
    override val syncAccount: String? get() = signedInAs

    private fun account(): String {
        server.failure?.let { throw it }
        return signedInAs ?: throw APIError(401, "unauthorized", "")
    }

    /** Through JSON, as on the wire, so nothing local leaks across. */
    private fun wire(game: SavedGame): SavedGame =
        SwiftJson.storage.decodeFromString(SavedGame.serializer(), SwiftJson.encode(SwiftJson.storage, SavedGame.serializer(), game))

    override suspend fun pullProgress(since: Long?): SyncPage<SavedGame> {
        val name = account()
        server.calls.add("GET ${since?.toString() ?: "all"}")
        val head = server.heads[name] ?: 0
        val full = since == null || since > head
        val after = if (full) Long.MIN_VALUE else since
        val games = server.games[name].orEmpty().entries.filter { it.value.stamp > after }.sortedBy { it.value.stamp }
            .map { SyncGame(it.key, it.value.state?.let(::wire), it.value.deleted, it.value.stamp) }
        val records = server.records[name].orEmpty().values.filter { it.stamp > after }.sortedBy { it.stamp }.map { it.record }
        return SyncPage(head, full, games, records)
    }

    override suspend fun pushGame(game: SavedGame, base: Long?): Long {
        val name = account()
        server.calls.add("PUT ${game.id}")
        if (game.id in server.refuse) throw APIError(400, "bad_request", "")
        val held = server.games[name]?.get(game.id)
        if (held != null && held.stamp != base) {
            server.calls[server.calls.size - 1] += " conflict"
            throw APIError(409, "conflict", "")
        }
        val stamp = server.stamp(name)
        server.games.getOrPut(name) { HashMap() }[game.id] = FakeSyncServer.Row(wire(game), deleted = false, stamp = stamp)
        return stamp
    }

    override suspend fun pushTombstone(id: String): Long {
        val name = account()
        server.calls.add("DELETE $id")
        val stamp = server.stamp(name)
        server.games.getOrPut(name) { HashMap() }[id] = FakeSyncServer.Row(null, deleted = true, stamp = stamp)
        return stamp
    }

    override suspend fun pushRecords(records: List<SyncRecord>) {
        val name = account()
        server.calls.add("POST ${records.joinToString(",") { it.id }}")
        val stamp = server.stamp(name)
        for (record in records) {
            val held = server.records[name]?.get(record.id)
            if (held != null && held.record.finishedAt <= record.finishedAt) continue
            server.records.getOrPut(name) { HashMap() }[record.id] = FakeSyncServer.Held(record, stamp)
        }
    }
}

/** A store and its sync engine: one device's app. */
private class Phone(val store: SudokuStore, val sync: SudokuSync) {
    val games get() = store.games
    val records get() = store.records
    val ledger get() = sync.ledger
    suspend fun syncProgress() = sync.syncProgress()
    suspend fun pushProgress() = sync.pushProgress()
}

/** Two devices (and their stores) on one fake server. Port of `ProgressSyncTests.swift`. */
class ProgressSyncTest {
    private val server = FakeSyncServer()
    private lateinit var scope: CoroutineScope

    /** Runs [body] on one thread, as the app's main thread, with a scope for the debounced pushes. */
    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking {
        val job = SupervisorJob()
        scope = CoroutineScope(coroutineContext[ContinuationInterceptor]!! + job)
        try {
            body()
        } finally {
            job.cancel()
        }
    }

    private fun store(device: Device): Phone {
        val storage = InMemoryStorage()
        val clock = QuodClock.system
        val store = SudokuStore(storage, ProfileStore(storage, clock), clock, today = { today }, factory = factory)
        val sync = SudokuSync(store, storage, device, scope, clock)
        sync.pushDelay = null
        return Phone(store, sync)
    }

    private fun session(game: SavedGame, phone: Phone): GameSession {
        val session = GameSession(game, SudokuPreferences(InMemoryKeyValueStore()), feedback = {}, persist = { phone.store.save(it) })
        phone.sync.attach(session)
        return session
    }

    /** Write [count] correct digits, as a player would, from the top left (or the bottom right). */
    private fun play(session: GameSession, count: Int, fromTheEnd: Boolean = false) {
        val open = (0 until 81).filter { session.game.givens[it] == 0 && session.game.values[it] == 0 }
        for (cell in if (fromTheEnd) open.reversed().take(count) else open.take(count)) {
            session.select(cell, haptic = false)
            session.enter(session.game.solution[cell])
        }
    }

    private suspend fun daily(phone: Phone, difficulty: Difficulty = Difficulty.Medium) = phone.store.daily(today, difficulty)

    // The round trip

    @Test fun halfAPuzzleOnOnePhoneOpensWithTheSameProgressOnTheOther() = test {
        val a = Device(server, "ada")
        val b = Device(server, "ada")
        val phoneA = store(a)
        val phoneB = store(b)
        phoneA.syncProgress()
        phoneB.syncProgress()

        val game = daily(phoneA)
        val playing = session(game, phoneA)
        play(playing, 20)
        phoneA.pushProgress()
        assertEquals(listOf("PUT ${game.id}"), server.calls.filter { it.startsWith("PUT") })
        assertEquals("Sent without the undo stack", true, server.games["ada"]?.get(game.id)?.state?.history?.isEmpty())
        assertEquals("which stays here", 20, phoneA.games[game.id]?.history?.size)

        phoneB.syncProgress()
        val there = phoneB.games[game.id]!!
        assertEquals(playing.game.values, there.values)
        assertTrue(there.history.isEmpty())
        assertEquals(phoneA.store.status(PuzzleKind.Daily(today), Difficulty.Medium), phoneB.store.status(PuzzleKind.Daily(today), Difficulty.Medium))
        assertTrue("Received, not changed", phoneB.ledger.dirty.isEmpty())
    }

    @Test fun solvingOnOnePhoneMovesItToHistoryOnTheOther() = test {
        val a = Device(server, "ada")
        val b = Device(server, "ada")
        val phoneA = store(a)
        val phoneB = store(b)
        phoneA.syncProgress()
        phoneB.syncProgress()
        val game = daily(phoneA)
        val briefly = session(game, phoneA)
        play(briefly, 10)
        // On iOS the session goes with the statement that made it; here the screen says so.
        phoneA.sync.detach(briefly)
        phoneA.pushProgress()
        phoneB.syncProgress()

        // B finishes it.
        val onB = session(phoneB.games[game.id]!!, phoneB)
        play(onB, 81)
        assertTrue(onB.isSolved)
        val result = phoneB.store.finish(onB.snapshot, BoardStyle.Book, Appearance.Night)
        assertFalse(result.isReplay)
        phoneB.pushProgress()
        assertEquals(listOf("POST ${game.id}", "DELETE ${game.id}"), server.calls.takeLast(2))

        // A had it in progress; after a pull it is solved, with B's time, and earned what B earned.
        assertEquals(game.id, phoneA.store.latestInProgress?.id)
        phoneA.syncProgress()
        assertNull(phoneA.games[game.id])
        assertNull(phoneA.store.latestInProgress)
        assertEquals(listOf(game.id), phoneA.store.history(Difficulty.Medium).map { it.id })
        assertEquals(SudokuStore.Status.Solved(result.record.seconds), phoneA.store.status(PuzzleKind.Daily(today), Difficulty.Medium))
        assertNotNull(phoneA.store.trophies["first"])
        assertNotNull(phoneA.store.trophies["book"])
        assertEquals(1, phoneA.store.currentStreak)
        assertTrue("Nothing to send back", server.calls.last().startsWith("GET"))
    }

    // Pushing

    @Test fun movesArePushedAfterAQuietSpellAndOnlyOnce() = test {
        val a = Device(server, "ada")
        val phone = store(a)
        phone.syncProgress()
        phone.sync.pushDelay = 80.milliseconds
        val playing = session(daily(phone), phone)
        play(playing, 5)
        delay(30)
        play(playing, 5)
        assertTrue("Still within the quiet spell", server.calls.none { it.startsWith("PUT") })
        delay(400)
        assertEquals(1, server.calls.count { it.startsWith("PUT") })
        assertEquals(playing.game.values, server.games["ada"]?.get(playing.game.id)?.state?.values)
    }

    @Test fun nothingIsPushedForAnAccountBeforeItsFirstPull() = test {
        val a = Device(server, "ada")
        val phone = store(a)
        server.failure = APIError.offline
        phone.syncProgress()
        daily(phone)
        server.failure = null
        phone.pushProgress()
        assertTrue(server.calls.isEmpty())
        phone.syncProgress()
        assertEquals("GET all", server.calls.first())
        assertTrue(server.calls.any { it.startsWith("PUT") })
    }

    @Test fun offlineFailuresAreSilentAndRetriedLater() = test {
        val a = Device(server, "ada")
        val phone = store(a)
        phone.syncProgress()
        val playing = session(daily(phone), phone)
        play(playing, 3)
        server.failure = APIError.offline
        phone.pushProgress()
        phone.syncProgress()
        assertEquals("Still waiting to go up", setOf(playing.game.id), phone.ledger.dirty)
        assertNotNull("Play carried on", phone.games[playing.game.id])
        server.failure = null
        phone.syncProgress()
        assertTrue(phone.ledger.dirty.isEmpty())
        assertEquals(playing.game.values, server.games["ada"]?.get(playing.game.id)?.state?.values)
    }

    @Test fun aGameTheServerRefusesIsDroppedFromTheQueueNotRetriedForever() = test {
        val a = Device(server, "ada")
        val phone = store(a)
        phone.syncProgress()
        val refused = phone.store.practice(Difficulty.Easy)
        val fine = phone.store.practice(Difficulty.Hard)
        server.refuse = setOf(refused.id)
        phone.pushProgress()
        assertTrue(phone.ledger.dirty.isEmpty())
        assertNotNull(server.games["ada"]?.get(fine.id))
        assertNull(server.games["ada"]?.get(refused.id))
    }

    @Test fun aMoveMadeWhileAPushIsOutIsSentNextTime() = test {
        val a = Device(server, "ada")
        val phone = store(a)
        phone.syncProgress()
        val game = daily(phone)
        phone.pushProgress()
        // Simulate the save landing between the request and its answer.
        val before = phone.games[game.id]!!
        val later = before.copy(values = before.values.toMutableList().also { it[(0 until 81).first { i -> before.givens[i] == 0 }] = 1 })
        phone.store.save(later)
        assertEquals(setOf(game.id), phone.ledger.dirty)
        phone.pushProgress()
        assertTrue(phone.ledger.dirty.isEmpty())
    }

    // Play screens

    @Test fun anOpenBoardFollowsTheOtherDeviceAndKeepsItsOwnMoves() = test {
        val a = Device(server, "ada")
        val b = Device(server, "ada")
        val phoneA = store(a)
        val mac = store(b)
        phoneA.syncProgress()
        mac.syncProgress()
        val game = daily(phoneA)
        val onPhone = session(game, phoneA)
        play(onPhone, 4)
        phoneA.pushProgress()
        mac.syncProgress()

        // The Mac plays on; the phone's board is open and clean, so it follows.
        val onMac = session(mac.games[game.id]!!, mac)
        play(onMac, 6)
        mac.pushProgress()
        phoneA.syncProgress()
        assertEquals(onMac.game.values, onPhone.game.values)
        assertFalse("The undo stack starts over with the other device's copy", onPhone.canUndo)

        // The Mac plays on again, and so does the phone before it hears: both sets of moves are kept,
        // on the phone's open board and on the server.
        play(onMac, 2)
        mac.pushProgress()
        play(onPhone, 1, fromTheEnd = true)
        val mine = onPhone.game.values
        phoneA.syncProgress()
        val both = (0 until 81).map { if (mine[it] != 0) mine[it] else onMac.game.values[it] }
        assertEquals(both, onPhone.game.values)
        assertEquals(both, server.games["ada"]?.get(game.id)?.state?.values)
    }

    @Test fun anIdleOpenBoardNeverOverwritesMovesMadeElsewhere() = test {
        val a = Device(server, "ada")
        val b = Device(server, "ada")
        val phone = store(a)
        val pad = store(b)
        phone.syncProgress()
        pad.syncProgress()
        val game = daily(phone)
        val onPhone = session(game, phone)
        play(onPhone, 3)
        phone.pushProgress()
        pad.syncProgress()

        // The iPad plays on while the phone's board sits open and untouched.
        val onPad = session(pad.games[game.id]!!, pad)
        play(onPad, 4)
        pad.pushProgress()
        val padValues = onPad.game.values

        // The phone goes to the background: pausing saves its clock, and leaving pushes at once,
        // before any pull. That must not put the phone's older board back over the iPad's moves.
        onPhone.setActive(true)
        onPhone.pause()
        phone.pushProgress()
        assertEquals("The iPad's moves survive", padValues, server.games["ada"]?.get(game.id)?.state?.values)
        assertEquals("and the phone's open board takes them", padValues, onPhone.game.values)
        assertEquals(padValues, phone.games[game.id]?.values)

        pad.syncProgress()
        assertEquals(padValues, onPad.game.values)
        assertTrue("Same board: the iPad keeps its undo stack", onPad.canUndo)
    }

    @Test fun movesOnBothDevicesAreMergedAndNeitherIsLost() = test {
        val a = Device(server, "ada")
        val b = Device(server, "ada")
        val phone = store(a)
        val pad = store(b)
        phone.syncProgress()
        pad.syncProgress()
        val game = daily(phone)
        val onPhone = session(game, phone)
        play(onPhone, 2)
        phone.pushProgress()
        pad.syncProgress()

        // Both play before hearing from the other, in different corners. The iPad's goes up first.
        val onPad = session(pad.games[game.id]!!, pad)
        play(onPad, 5)
        pad.pushProgress()
        play(onPhone, 3, fromTheEnd = true)
        val phoneValues = onPhone.game.values
        phone.pushProgress()
        val both = (0 until 81).map { if (phoneValues[it] != 0) phoneValues[it] else onPad.game.values[it] }
        assertTrue("The phone's first try met the iPad's copy", "PUT ${game.id} conflict" in server.calls)
        assertEquals("The phone keeps its moves and gains the iPad's", both, onPhone.game.values)
        assertEquals("and the merge goes up", both, server.games["ada"]?.get(game.id)?.state?.values)
        assertTrue(phone.ledger.dirty.isEmpty())

        pad.syncProgress()
        assertEquals("The iPad's open board catches up", both, onPad.game.values)
    }

    // Accounts

    @Test fun aGuestWhoSignsInUnionsTheirProgressWithTheAccounts() = test {
        // The account already has a solve and a game, from another device.
        val other = Device(server, "ada")
        val old = store(other)
        old.syncProgress()
        val accountGame = old.store.practice(Difficulty.Medium)
        val played = accountGame.copy(values = accountGame.values.toMutableList().also { it[(0 until 81).first { i -> accountGame.givens[i] == 0 }] = 9 })
        old.store.save(played)
        val solvedThere = daily(old, Difficulty.Easy)
        old.store.finish(solvedThere, BoardStyle.Clean, Appearance.Dark)
        old.pushProgress()

        // A guest on a new phone has their own.
        val guest = Device(server)
        val phone = store(guest)
        val mine = daily(phone, Difficulty.Hard)
        val solvedHere = phone.store.practice(Difficulty.Easy)
        phone.store.finish(solvedHere, BoardStyle.Clean, Appearance.Dark)
        phone.syncProgress()
        assertTrue("A guest sends nothing", server.calls.none { !it.startsWith("GET") && mine.id in it })

        guest.signedInAs = "ada"
        phone.syncProgress()
        assertEquals(setOf(solvedThere.id, solvedHere.id), phone.records.map { it.id }.toSet())
        assertEquals(played.values, phone.games[accountGame.id]?.values)
        assertNotNull(phone.games[mine.id])
        assertEquals(setOf(solvedThere.id, solvedHere.id), server.records["ada"]!!.keys)
        assertEquals(false, server.games["ada"]?.get(mine.id)?.deleted)
        assertEquals("Never reuse a number the account has used", 2, phone.store.practiceNumber(Difficulty.Medium))

        old.syncProgress()
        assertEquals(setOf(solvedThere.id, solvedHere.id), old.records.map { it.id }.toSet())
        assertNotNull(old.games[mine.id])
    }

    @Test fun signingOutStopsSyncingAndSigningBackInSendsWhatChanged() = test {
        val a = Device(server, "ada")
        val phone = store(a)
        phone.syncProgress()
        a.signedInAs = null
        phone.sync.stopSyncing()
        val game = daily(phone)
        phone.syncProgress()
        phone.pushProgress()
        assertEquals(listOf("GET all"), server.calls)
        assertEquals("Noted for later", setOf(game.id), phone.ledger.dirty)
        assertNotNull("Local data stays", phone.games[game.id])

        a.signedInAs = "ada"
        phone.syncProgress()
        assertNotNull(server.games["ada"]?.get(game.id))
    }

    @Test fun anotherAccountStartsAFreshLedger() = test {
        val a = Device(server, "ada")
        val phone = store(a)
        phone.syncProgress()
        val game = daily(phone)
        phone.pushProgress()
        a.signedInAs = "bob"
        phone.syncProgress()
        assertEquals("bob", phone.ledger.account)
        assertEquals(listOf("GET all", "PUT ${game.id}"), server.calls.takeLast(2))
        assertNotNull(server.games["bob"]?.get(game.id))
    }

    @Test fun resettingHereNeverDeletesTheAccountsCopy() = test {
        val a = Device(server, "ada")
        val phone = store(a)
        phone.syncProgress()
        val game = daily(phone)
        val solved = phone.store.practice(Difficulty.Easy)
        phone.store.finish(solved, BoardStyle.Clean, Appearance.Dark)
        phone.pushProgress()
        val sent = server.calls.size

        phone.store.resetProgress()
        phone.pushProgress()
        assertEquals("No tombstones, no uploads", sent, server.calls.size)
        phone.syncProgress()
        assertEquals("GET all", server.calls.last())
        assertNotNull(phone.games[game.id])
        assertEquals(listOf(solved.id), phone.records.map { it.id })
    }

    @Test fun practiceNumbersAndRewardsCatchUpWithSolvesMadeElsewhere() = test {
        val a = Device(server, "ada")
        val b = Device(server, "ada")
        val phoneA = store(a)
        val phoneB = store(b)
        phoneA.syncProgress()
        phoneB.syncProgress()
        for (difficulty in Difficulty.entries) {
            phoneB.store.finish(daily(phoneB, difficulty), BoardStyle.Pixel, Appearance.Night)
        }
        phoneB.store.finish(phoneB.store.practice(Difficulty.Hard), BoardStyle.Clean, Appearance.Dark)
        phoneB.pushProgress()

        phoneA.syncProgress()
        assertEquals(4, phoneA.records.size)
        assertEquals(2, phoneA.store.practiceNumber(Difficulty.Hard))
        for (trophy in listOf("first", "daily", "trio", "pixel", "night", "hard")) {
            assertNotNull(trophy, phoneA.store.trophies[trophy])
        }
        val trioSticker = StickerCatalog.trophyStickers.getValue("trio")
        assertNotNull("Trophy stickers follow the trophies", phoneA.store.profile.stickers[trioSticker])
    }

    // Beyond the Swift suite

    @Test fun aRateLimitedPushTriesAgainAfterTheServersMinute() = test {
        val a = Device(server, "ada")
        val phone = store(a)
        phone.syncProgress()
        phone.sync.pushDelay = 80.milliseconds
        val game = daily(phone)
        server.failure = APIError(429, "rate_limited", "")
        phone.pushProgress()
        assertEquals(setOf(game.id), phone.ledger.dirty)
        server.failure = null
        // The retry waits 61 seconds: nothing goes before then.
        delay(300)
        assertTrue(server.calls.none { it.startsWith("PUT") })
        phone.sync.stopSyncing()
    }

    @Test fun theLedgerSurvivesARelaunch() = test {
        val storage = InMemoryStorage()
        val a = Device(server, "ada")
        val first = SudokuStore(storage, today = { today }, factory = factory)
        val sync = SudokuSync(first, storage, a, scope).also { it.pushDelay = null }
        sync.syncProgress()
        val game = first.daily(today, Difficulty.Easy)
        a.signedInAs = null
        first.save(game)

        val relaunched = SudokuStore(storage, today = { today }, factory = factory)
        val again = SudokuSync(relaunched, storage, a, scope).also { it.pushDelay = null }
        assertEquals("ada", again.ledger.account)
        assertEquals(setOf(game.id), again.ledger.dirty)
        a.signedInAs = "ada"
        again.syncProgress()
        assertNotNull(server.games["ada"]?.get(game.id))
    }
}
