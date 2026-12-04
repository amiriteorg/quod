package app.quod.online

import app.quod.engine.Difficulty
import app.quod.game.Appearance
import app.quod.game.AvatarFrame
import app.quod.game.BoardStyle
import app.quod.game.Day
import app.quod.game.GameSession
import app.quod.game.InMemoryKeyValueStore
import app.quod.game.InMemoryStorage
import app.quod.game.ProfileBanner
import app.quod.game.ProfileLook
import app.quod.game.ProfileStore
import app.quod.game.QuodClock
import app.quod.game.SavedGame
import app.quod.game.SudokuPreferences
import app.quod.game.SudokuStore
import app.quod.game.Tint
import app.quod.game.today
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import javax.imageio.ImageIO
import kotlin.coroutines.ContinuationInterceptor

/**
 * The whole client against a running API (server/), over real HTTP: accounts, profile and avatar,
 * a verified daily score, leaderboards, friends, safety, stats, two-device sync and deletion.
 *
 * Opt-in, never part of `test`: start a server on a fresh database, then
 *   ./gradlew :online:integrationTest -PquodApi=http://localhost:8787/v1
 * (README, "Online"). Each run makes its own accounts and deletes them at the end.
 */
class LiveServerTest {
    private val base = System.getProperty("quod.api") ?: error("Run through :online:integrationTest -PquodApi=<base URL>")
    private val runID = Instant.now().toEpochMilli().toString(36).takeLast(6)
    private val password = "correct horse $runID"

    /** The server's own day: daily scores rank on UTC dates near now. */
    private val utc = object : QuodClock {
        override fun now(): Instant = Instant.now().truncatedTo(ChronoUnit.MICROS)
        override fun zone(): ZoneId = ZoneOffset.UTC
    }
    private val today: Day = utc.today()

    /** Logs every exchange, so the run shows the statuses the server really answered. */
    private class Recording(private val inner: HttpTransport) : HttpTransport {
        val log = ArrayList<String>()
        override suspend fun execute(request: HttpRequest): HttpResponse =
            inner.execute(request).also { log.add("${request.method} ${URI(request.url).rawPath.removePrefix("/v1")} -> ${it.status}") }
    }

    private val wire = Recording(UrlConnectionTransport())

    private class Device(val account: Account, val store: SudokuStore, val sync: SudokuSync)

    private fun device(scope: CoroutineScope): Device {
        val storage = InMemoryStorage()
        val account = Account(MemoryTokenStore(), InMemoryKeyValueStore(), base, wire)
        val store = SudokuStore(storage, ProfileStore(storage, utc), utc)
        val sync = SudokuSync(store, storage, account, scope, utc).also { it.pushDelay = null }
        return Device(account, store, sync)
    }

    private var stepNumber = 0

    private suspend fun step(name: String, body: suspend () -> String) {
        stepNumber += 1
        val mark = wire.log.size
        val result = body()
        println("[$stepNumber] $name: $result")
        for (line in wire.log.drop(mark)) println("      $line")
    }

    private fun session(device: Device, game: SavedGame): GameSession =
        GameSession(game, SudokuPreferences(InMemoryKeyValueStore()), persist = { device.store.save(it) }, clock = utc)
            .also { device.sync.attach(it) }

    private fun play(session: GameSession, count: Int, fromTheEnd: Boolean = false) {
        val open = (0 until 81).filter { session.game.givens[it] == 0 && session.game.values[it] == 0 }
        for (cell in if (fromTheEnd) open.reversed().take(count) else open.take(count)) {
            session.select(cell, haptic = false)
            session.enter(session.game.solution[cell])
        }
    }

    private fun solvedCopy(game: SavedGame, seconds: Double) =
        game.copy(values = List(81) { if (game.givens[it] == 0) game.solution[it] else 0 }, elapsed = seconds, completed = true)

    private fun tinyJpeg(): ByteArray {
        System.setProperty("java.awt.headless", "true")
        val image = BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until 32) for (y in 0 until 32) image.setRGB(x, y, (x * 8 shl 16) or (y * 8 shl 8) or 0x80)
        return ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
    }

    @Test fun theWholeClientAgainstALiveServer() = runBlocking {
        val job = SupervisorJob()
        val scope = CoroutineScope(coroutineContext[ContinuationInterceptor]!! + job)
        try {
            run(scope)
        } finally {
            job.cancel()
        }
    }

    private suspend fun run(scope: CoroutineScope) {
        println("Live run $runID against $base, server day $today")
        val phoneA = device(scope)
        val phoneB = device(scope)
        val ada = phoneA.account
        val adaName = "ada_$runID"
        val bobName = "bob_$runID"
        val bob = Account(MemoryTokenStore(), InMemoryKeyValueStore(), base, wire)

        step("health") {
            val health = ada.client.send("GET", "health", JsonElement.serializer()) as JsonObject
            assertEquals("true", health["ok"]!!.jsonPrimitive.content)
            "ok, version ${health["version"]!!.jsonPrimitive.content}"
        }

        step("register two users") {
            ada.register(adaName, password, phoneA.store.profile.look)
            bob.register(bobName.uppercase(), password, ProfileLook.default)
            assertEquals(adaName, ada.username)
            assertEquals("Usernames go lowercased", bobName, bob.username)
            assertEquals("tangerine", ada.profile!!.avatar.color)
            "$adaName and $bobName signed in"
        }

        step("profile patch") {
            val look = ProfileLook(avatarSticker = "grid", avatarColor = Tint.Ocean, avatarFrame = AvatarFrame.Ring, title = null,
                showcase = listOf("spark", "pencil"), banner = ProfileBanner.Aurora, bio = "Ink only.\nNo hints.")
            ada.updateLook(look)
            val profile = ada.profile!!
            assertEquals(RemoteProfile.Avatar("grid", "ocean", "ring", null), profile.avatar)
            assertEquals(listOf("spark", "pencil"), profile.showcase)
            assertEquals("aurora", profile.banner)
            assertEquals("Ink only. No hints.", profile.bio)
            assertNull(profile.title)
            assertEquals(look.copy(bio = "Ink only. No hints."), profile.look)
            "sticker grid, ocean, ring frame, aurora banner, bio \"${profile.bio}\""
        }

        step("avatar upload") {
            val jpeg = tinyJpeg()
            val updated = ada.uploadAvatar(jpeg)
            val version = updated.avatar.imageVersion
            assertNotNull(version)
            val url = ada.avatarURL(adaName, version)!!
            val fetched = UrlConnectionTransport().execute(HttpRequest("GET", url, emptyMap(), null, 20_000))
            assertEquals(200, fetched.status)
            assertEquals("image/jpeg", fetched.headers["content-type"])
            assertArrayEquals(jpeg, fetched.body)
            val bad = thrown<APIError> { ada.uploadAvatar("not an image".encodeToByteArray()) }
            assertEquals("invalid_image", bad.code)
            "${jpeg.size}-byte JPEG stored as version $version and served back byte for byte; text refused (${bad.code}: ${bad.friendlyMessage})"
        }

        step("guest score queued on a second device") {
            val game = solvedCopy(phoneB.store.daily(today, Difficulty.Hard), 412.0)
            val record = phoneB.store.finish(game, BoardStyle.Clean, Appearance.Dark).record
            assertNull(phoneB.sync.submitOnline(game, record, phoneB.account))
            assertEquals(1, phoneB.sync.pendingScores.items.size)
            "hard daily solved signed out: ${phoneB.sync.pendingScores.items.single().let { "${it.date} ${it.difficulty} ${it.seconds}s" }} waits"
        }

        step("sign in on the second device; the guest score and solve go up") {
            phoneB.account.loginWithProfile(adaName, password, phoneB.store.profile)
            assertEquals("The account's look comes down", "grid", phoneB.store.profile.look.avatarSticker)
            phoneB.sync.syncAccountState(phoneB.account)
            assertTrue(phoneB.sync.pendingScores.items.isEmpty())
            val board = ada.leaderboard(today.key, "hard", friendsOnly = false)
            assertEquals(listOf(adaName), board.entries.map { it.username })
            assertEquals(412, board.me?.seconds)
            assertEquals("The avatar version came with the profile", ada.profile!!.avatar.imageVersion, phoneB.store.profile.look.avatarImageVersion)
            "queue flushed; $adaName ranks ${board.me?.rank} of ${board.total} on ${today.key} hard"
        }

        step("verified daily score") {
            val game = solvedCopy(phoneA.store.daily(today, Difficulty.Medium), 300.0)
            val record = phoneA.store.finish(game, BoardStyle.Book, Appearance.Night).record
            val result = phoneA.sync.submitOnline(game, record, ada)!!
            assertEquals(ScoreResult(ranked = true, rank = 1, total = 1, best = 300), result)
            assertTrue(phoneA.sync.pendingScores.items.isEmpty())

            // Bob is faster, with the real grid too.
            val solution = game.solution.joinToString("")
            val bobs = bob.submit(ScoreSubmission(today.key, "medium", 250, 0, 0, solution, today.key))
            assertEquals(ScoreResult(ranked = true, rank = 1, total = 2, best = 250), bobs)

            val wrong = solution.replaceRange(0, 2, solution.substring(0, 2).reversed())
            val refused = thrown<APIError> { bob.submit(ScoreSubmission(today.key, "medium", 200, 0, 0, wrong, today.key)) }
            assertEquals("invalid_solution", refused.code)
            "ada ranked ${result.rank}/${result.total} in 300s; bob ${bobs.rank}/${bobs.total} in 250s; a wrong grid is ${refused.code}"
        }

        step("leaderboards: the day's and the public one") {
            val board = ada.leaderboard(today.key, "medium", friendsOnly = false)
            assertEquals(listOf(bobName, adaName), board.entries.map { it.username })
            assertEquals(listOf(1, 2), board.entries.map { it.rank })
            assertEquals(adaName, board.me?.username)
            assertEquals("ocean", board.entries[1].avatar.color)
            val public = ada.client.publicLeaderboard(today.key, "medium")
            assertEquals(listOf(bobName, adaName), public.entries.map { it.username })
            val todayBoard = APIClient(base, wire).publicLeaderboard("today", "medium")
            assertEquals(today.key, todayBoard.date)
            "global ${board.entries.map { "${it.rank}. ${it.username} ${it.seconds}s" }}, me = ${board.me?.rank}; public total ${public.total}"
        }

        step("friend request and accept, friends board") {
            assertEquals(Relation.Outgoing, ada.addFriend(bobName))
            bob.refresh()
            assertEquals(1, bob.incomingRequests)
            val pending = bob.friends()
            assertEquals(listOf(adaName), pending.incoming.map { it.username })
            assertEquals(Relation.Friends, bob.addFriend(adaName))
            assertEquals(listOf(bobName), ada.friends().friends.map { it.username })
            assertEquals(Relation.Friends, ada.player(bobName).relation)
            assertEquals(listOf(bobName), ada.search(bobName.uppercase()).map { it.username })
            val friendsBoard = ada.leaderboard(today.key, "medium", friendsOnly = true)
            assertEquals("friends", friendsBoard.scope)
            assertEquals(listOf(bobName, adaName), friendsBoard.entries.map { it.username })
            "requested, accepted; friends board ${friendsBoard.entries.map { it.username }}"
        }

        step("stats PUT") {
            val stats = RemoteProfile.Stats(7, 2, 3, RemoteProfile.Stats.Best(easy = 100, medium = 290), trophies = 4, stickers = 5)
            assertTrue(ada.pushStats(stats, force = true))
            val seen = bob.player(adaName).profile.stats!!
            assertEquals(7, seen.solved)
            assertEquals("The faster of reported and verified", 290, seen.best.medium)
            assertEquals(4, seen.trophies)
            "bob sees solved ${seen.solved}, best ${seen.best}, trophies ${seen.trophies}"
        }

        step("report and block") {
            ada.report(bobName, "Testing the report path.")
            ada.block(bobName)
            assertEquals(setOf(bobName), ada.blocked)
            ada.refresh()
            assertEquals("The server's block list agrees", setOf(bobName), ada.blocked)
            assertEquals(Relation.Blocked, ada.player(bobName).relation)
            assertEquals("not_found", thrown<APIError> { bob.player(adaName) }.code)
            assertTrue("Blocking ends the friendship", ada.friends().friends.isEmpty())
            assertEquals("Blocked players leave the board", listOf(adaName), ada.leaderboard(today.key, "medium", false).entries.map { it.username })
            ada.unblock(bobName)
            assertTrue(ada.blocked.isEmpty())
            "reported (202), blocked: hidden both ways and unfriended; unblocked"
        }

        step("sync: first pulls on both devices") {
            phoneA.sync.syncAccountState(ada)
            phoneB.sync.syncProgress()
            val ids = setOf("daily:${today.key}:medium", "daily:${today.key}:hard")
            assertEquals(ids, phoneA.store.records.map { it.id }.toSet())
            assertEquals(ids, phoneB.store.records.map { it.id }.toSet())
            assertNotNull("The medium solve's trophies come along", phoneB.store.trophies["book"])
            "both devices hold ${ids.size} solves"
        }

        val easyID = "daily:${today.key}:easy"
        val onA = session(phoneA, phoneA.store.daily(today, Difficulty.Easy))
        lateinit var onB: GameSession

        step("sync: a game pushed by one device is pulled by the other") {
            play(onA, 10)
            phoneA.sync.pushProgress()
            phoneB.sync.syncProgress()
            val there = phoneB.store.games[easyID]!!
            assertEquals(onA.game.values, there.values)
            assertTrue(there.history.isEmpty())
            onB = session(phoneB, there)
            // What the server holds is exactly the copy sent: SwiftJson in, the same game out.
            val held = ada.syncChanges(null, SavedGame.serializer()).games.single { it.id == easyID }.state!!
            assertEquals(phoneA.store.games[easyID]!!.copy(history = emptyList()), held)
            "10 cells on A arrive on B; the server's copy decodes to the very game A sent"
        }

        step("sync: a conflicting write gets 409 and is merged cell by cell") {
            play(onB, 5)
            phoneB.sync.pushProgress()
            play(onA, 3, fromTheEnd = true)
            val mark = wire.log.size
            phoneA.sync.pushProgress()
            val exchanges = wire.log.drop(mark)
            assertTrue(exchanges.toString(), exchanges.any { it == "PUT /me/games/$easyID -> 409" })
            assertTrue(exchanges.toString(), exchanges.last() == "PUT /me/games/$easyID -> 200")
            val bValues = onB.game.values
            val aValues = onA.game.values
            assertEquals("A kept its 3 and gained B's 5", 10 + 5 + 3, (0 until 81).count { onA.game.givens[it] == 0 && aValues[it] != 0 })
            phoneB.sync.syncProgress()
            assertEquals("B's open board catches up", aValues, onB.game.values)
            assertTrue((0 until 81).all { bValues[it] == 0 || aValues[it] == bValues[it] })
            "A's PUT met B's copy (409), A pulled, merged, and the merge went up; both boards hold all 18 moves"
        }

        step("sync: a solve and its tombstone reach the other device") {
            play(onB, 81)
            assertTrue(onB.isSolved)
            val result = phoneB.store.finish(onB.snapshot, BoardStyle.Pixel, Appearance.Dark)
            phoneB.sync.detach(onB)
            val mark = wire.log.size
            phoneB.sync.pushProgress()
            val exchanges = wire.log.drop(mark)
            assertEquals(listOf("POST /me/records -> 204", "DELETE /me/games/$easyID -> 200"), exchanges)
            phoneA.sync.detach(onA)
            phoneA.sync.syncProgress()
            assertNull(phoneA.store.games[easyID])
            assertEquals(result.record.syncRecord, phoneA.store.records.single { it.id == easyID }.syncRecord)
            assertNotNull(phoneA.store.trophies["pixel"])
            val held = ada.syncChanges(null, SavedGame.serializer())
            assertTrue(held.games.single { it.id == easyID }.deleted)
            "B solved it; A dropped the game and took B's record (${result.record.seconds}s) and its trophies"
        }

        step("delete accounts") {
            ada.deleteAccount(password)
            assertFalse(ada.isSignedIn)
            phoneB.account.refresh()
            assertFalse("The other device's session went with the account", phoneB.account.isSignedIn)
            assertEquals("invalid_credentials", thrown<APIError> { ada.login(adaName, password) }.code)
            bob.deleteAccount(password)
            val after = APIClient(base, wire).publicLeaderboard(today.key, "medium")
            assertTrue("Their scores went with them", after.entries.isEmpty())
            "both deleted; sessions revoked, sign-in refused, scores gone"
        }
    }
}
