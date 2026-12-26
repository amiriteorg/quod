package app.quod.online

import app.quod.game.InMemoryKeyValueStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.UnknownHostException

/** The four sync calls against a stub of docs/API.md "Sync". Port of `SyncClientTests.swift`. */
class SyncClientTest {
    /** Stands in for the app's saved game, which the sync calls never look inside. */
    @Serializable
    data class State(val id: String, val values: List<Int>)

    private val server = StubServer()

    private fun makeAccount() = Account(MemoryTokenStore("tok-sync"), InMemoryKeyValueStore(), server.base, server)

    private val recordJSON = """
        {"id":"daily:2026-12-02:medium","seconds":402,"mistakes":1,"hints":0,"usedNotes":true,"solvedOn":"2026-12-02",
         "finishedAt":1764676800000,"style":"clean","appearance":"dark"}
    """.trimIndent()

    private val record = SyncRecord("daily:2026-12-02:medium", 402.0, 1, 0, true, "2026-12-02", 1_764_676_800_000, "clean", "dark")

    @Test fun pullingWithoutACursorAsksForEverything() = runBlocking {
        server.on("GET", "/v1/me/sync", StubReply.Json(200, """
            {"cursor":1764676800123,"full":true,
             "games":[{"id":"practice:hard:14","state":{"id":"practice:hard:14","values":[1,2]},"deleted":false,"updatedAt":1764676800001},
                      {"id":"daily:2026-12-01:easy","state":null,"deleted":true,"updatedAt":1764676800002}],
             "records":[$recordJSON]}
        """.trimIndent()))
        val page = makeAccount().syncChanges(null, State.serializer())

        val sent = server.requests.last()
        assertEquals("GET /v1/me/sync", "${sent.method} ${sent.path}")
        assertNull(sent.query)
        assertEquals("Bearer tok-sync", sent.authorization)
        assertEquals(1_764_676_800_123, page.cursor)
        assertTrue(page.full)
        assertEquals(listOf("practice:hard:14", "daily:2026-12-01:easy"), page.games.map { it.id })
        assertEquals(State("practice:hard:14", listOf(1, 2)), page.games[0].state)
        assertEquals(1_764_676_800_001, page.games[0].updatedAt)
        assertTrue(page.games[1].deleted)
        assertNull(page.games[1].state)
        assertEquals(listOf(record), page.records)
    }

    @Test fun pullingWithACursorSendsItAsSince() = runBlocking {
        server.on("GET", "/v1/me/sync", StubReply.Json(200, """{"cursor":42,"full":false,"games":[],"records":[]}"""))
        val page = makeAccount().syncChanges(41, State.serializer())
        assertEquals("since=41", server.requests.last().query)
        assertEquals(42L, page.cursor)
        assertFalse(page.full)
    }

    @Test fun entriesThisAppCannotReadAreSkippedNotFatal() = runBlocking {
        server.on("GET", "/v1/me/sync", StubReply.Json(200, """
            {"cursor":9,
             "games":[{"id":"practice:easy:1","state":{"shape":"from the future"},"deleted":false,"updatedAt":3},
                      {"id":"practice:easy:2","deleted":"maybe","updatedAt":4},
                      {"id":"practice:easy:3","state":{"id":"practice:easy:3","values":[]},"deleted":false,"updatedAt":5}],
             "records":[{"id":"practice:easy:1"},$recordJSON]}
        """.trimIndent()))
        val page = makeAccount().syncChanges(1, State.serializer())
        assertFalse("A missing full means an incremental answer", page.full)
        assertEquals(listOf("practice:easy:1", "practice:easy:3"), page.games.map { it.id })
        assertNull("Unreadable state: the entry stays, so the app can keep its own copy", page.games[0].state)
        assertFalse(page.games[0].deleted)
        assertEquals(listOf(record), page.records)
    }

    @Test fun uploadingAGameSendsItsStateAndBaseAndReturnsTheServerStamp() = runBlocking {
        server.on("PUT", "/v1/me/games/daily:2026-12-02:medium",
            StubReply.Json(200, """{"id":"daily:2026-12-02:medium","updatedAt":1764676800999}"""))
        val account = makeAccount()
        val stamp = account.uploadGame("daily:2026-12-02:medium", State("daily:2026-12-02:medium", listOf(0, 5)), State.serializer(), base = 1_764_676_800_500)
        val sent = server.requests.last()
        assertEquals("PUT /v1/me/games/daily:2026-12-02:medium", "${sent.method} ${sent.path}")
        assertEquals("application/json", sent.contentType)
        assertEquals(json("""{"state":{"id":"daily:2026-12-02:medium","values":[0,5]},"base":1764676800500}"""), sent.json)
        assertEquals("Sorted keys, as JSONEncoder writes them",
            """{"base":1764676800500,"state":{"id":"daily:2026-12-02:medium","values":[0,5]}}""", sent.body!!.decodeToString())
        assertEquals(1_764_676_800_999, stamp)

        // A device that has seen no copy says so with null, not by leaving base out.
        account.uploadGame("daily:2026-12-02:medium", State("daily:2026-12-02:medium", emptyList()), State.serializer(), base = null)
        assertEquals(JsonNull, server.requests.last().json!!["base"])
    }

    /** The state is the saved game exactly as iOS encodes it (SwiftJson), without its undo history. */
    @Test fun aSavedGameGoesUpInTheIOSEncoding() = runBlocking {
        val game = syncTestGame(filled = 4, at = 12.345678).copy(elapsed = 61.5, mistakes = 1)
        server.on("PUT", "/v1/me/games/${game.id}", StubReply.Json(200, """{"id":"${game.id}","updatedAt":5}"""))
        assertEquals(5L, makeAccount().pushGame(game.syncCopy, base = null))
        val expected = """{"base":null,"state":""" + app.quod.game.SwiftJson.encode(app.quod.game.SwiftJson.storage, app.quod.game.SavedGame.serializer(), game.syncCopy) + "}"
        assertEquals(expected, server.requests.last().body!!.decodeToString())
        assertTrue("No undo history on the wire", expected.contains(""""history":[]"""))
        assertTrue("Dates as seconds since 2001", expected.contains(""""updatedAt":786283212.345678"""))
    }

    @Test fun theSolveLogStaysOnThisDevice() {
        val game = syncTestGame(filled = 4, at = 12.0).copy(log = listOf(6085))
        assertEquals("Not sent", null, game.syncCopy.log)
        val remote = game.syncCopy.copy(elapsed = game.elapsed + 10)
        for (preferLocal in listOf(true, false)) {
            assertEquals("A merge keeps this device's", game.log, ProgressMerge.merge(game, remote, shared = null, preferLocal = preferLocal).log)
        }
    }

    @Test fun deletingAGameLeavesATombstone() = runBlocking {
        server.on("DELETE", "/v1/me/games/practice:medium:3", StubReply.Json(200, """{"id":"practice:medium:3","updatedAt":77}"""))
        val stamp = makeAccount().deleteGame("practice:medium:3")
        assertEquals(listOf("DELETE /v1/me/games/practice:medium:3"), server.calls)
        assertTrue(server.requests.last().body == null || server.requests.last().body!!.isEmpty())
        assertEquals(77L, stamp)
    }

    @Test fun uploadingRecordsSendsTheWireShape() = runBlocking {
        server.on("POST", "/v1/me/records", StubReply.Empty(204))
        makeAccount().uploadRecords(listOf(record))
        val sent = server.requests.last()
        assertEquals("POST /v1/me/records", "${sent.method} ${sent.path}")
        assertEquals(
            json("""{"records":[{"id":"daily:2026-12-02:medium","seconds":402,"mistakes":1,"hints":0,"usedNotes":true,
                "solvedOn":"2026-12-02","finishedAt":1764676800000,"style":"clean","appearance":"dark"}]}"""),
            sent.json,
        )
        assertEquals(
            "Whole seconds without a point, keys sorted",
            """{"records":[{"appearance":"dark","finishedAt":1764676800000,"hints":0,"id":"daily:2026-12-02:medium","mistakes":1,"seconds":402,"solvedOn":"2026-12-02","style":"clean","usedNotes":true}]}""",
            sent.body!!.decodeToString(),
        )
    }

    @Test fun failuresComeBackAsAPIErrors() = runBlocking {
        val account = makeAccount()
        server.on("PUT", "/v1/me/games/practice:easy:1", StubReply.error(400, "bad_request"))
        assertEquals(APIError(400, "bad_request", "Server says no."),
            thrown<APIError> { account.uploadGame("practice:easy:1", State("practice:easy:1", emptyList()), State.serializer(), null) })
        server.on("POST", "/v1/me/records", StubReply.error(429, "rate_limited"))
        assertEquals(APIError(429, "rate_limited", "Server says no."), thrown<APIError> { account.uploadRecords(listOf(record)) })
        server.on("GET", "/v1/me/sync", StubReply.Fail(UnknownHostException()))
        assertEquals(APIError.offline, thrown<APIError> { account.syncChanges(null, State.serializer()) })
    }
}

/** The board a signed-out player sees on the Friends tab. Port of `PublicLeaderboardTests.swift`. */
class PublicLeaderboardTest {
    private val server = StubServer()
    private val client get() = APIClient(server.base, server)

    @Test fun readsTheBoardWithoutAnAccount() = runBlocking {
        val ada = """{"rank":1,"username":"ada","avatar":{"sticker":"pencil","color":"ocean","frame":"ring","imageVersion":null},"title":"purist","tint":"ocean","seconds":151,"mistakes":0}"""
        val bob = """{"rank":2,"username":"bob","avatar":{"sticker":"star","color":"rose"},"title":null,"tint":"rose","seconds":190,"mistakes":2}"""
        server.on("GET", "/v1/public/leaderboards/2026-12-02/hard",
            StubReply.Json(200, """{"date":"2026-12-02","difficulty":"hard","total":7,"entries":[$ada,$bob]}"""))

        val board = client.publicLeaderboard("2026-12-02", "hard")

        assertEquals("2026-12-02", board.date)
        assertEquals("hard", board.difficulty)
        assertEquals("The total counts everyone, not only the entries sent", 7, board.total)
        assertEquals(listOf("ada", "bob"), board.entries.map { it.username })
        assertEquals(listOf(1, 2), board.entries.map { it.rank })
        assertEquals(2, board.entries[1].mistakes)
        assertEquals("ring", board.entries[0].avatar.frame)

        val seen = server.requests.first()
        assertEquals(listOf("GET /v1/public/leaderboards/2026-12-02/hard"), server.calls)
        assertEquals("limit=50", seen.query)
        assertNull("Signed out, nothing identifies the reader", seen.authorization)
        assertEquals("application/json", seen.accept)
    }

    @Test fun anEmptyBoardDecodes() = runBlocking {
        server.on("GET", "/v1/public/leaderboards/2026-12-03/easy",
            StubReply.Json(200, """{"date":"2026-12-03","difficulty":"easy","total":0,"entries":[]}"""))
        val board = client.publicLeaderboard("2026-12-03", "easy", limit = 10)
        assertEquals(PublicLeaderboard("2026-12-03", "easy", 0, emptyList()), board)
        assertEquals("limit=10", server.requests.first().query)
    }

    @Test fun offlineIsTheFriendlyOfflineError() = runBlocking {
        server.on("GET", "/v1/public/leaderboards/2026-12-03/medium", StubReply.Fail(UnknownHostException()))
        assertEquals(APIError.offline, thrown<APIError> { client.publicLeaderboard("2026-12-03", "medium") })
    }

    @Test fun aServerErrorKeepsItsCode() = runBlocking {
        server.on("GET", "/v1/public/leaderboards/nonsense/medium", StubReply.error(400, "bad_request", "Dates look like 2026-12-02 or today."))
        assertEquals(APIError(400, "bad_request", "Dates look like 2026-12-02 or today."),
            thrown<APIError> { client.publicLeaderboard("nonsense", "medium") })
    }
}
