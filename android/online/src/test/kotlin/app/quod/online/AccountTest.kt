package app.quod.online

import app.quod.game.AvatarFrame
import app.quod.game.Day
import app.quod.game.InMemoryKeyValueStore
import app.quod.game.InMemoryStorage
import app.quod.game.ProfileBanner
import app.quod.game.ProfileLook
import app.quod.game.Tint
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

/** Runs [block] and returns what it threw, failing if it threw nothing or something else. */
suspend inline fun <reified T : Throwable> thrown(noinline block: suspend () -> Unit): T {
    try {
        block()
    } catch (e: Throwable) {
        if (e is T) return e
        throw AssertionError("Expected ${T::class.simpleName}, got $e", e)
    }
    throw AssertionError("Expected ${T::class.simpleName}, nothing was thrown")
}

/** Port of `AccountTests.swift` (AccountTests). */
class AccountTest {
    private val server = StubServer()
    private val tokens = MemoryTokenStore()
    private val defaults = InMemoryKeyValueStore()

    private fun makeAccount(tokens: TokenStore = this.tokens) = Account(tokens, defaults, server.base, server)

    private suspend fun signIn(account: Account) {
        server.on("POST", "/v1/auth/login", StubReply.Json(200, Fixture.session(token = "tok-1")))
        server.on("GET", "/v1/me", StubReply.Json(200, Fixture.me()))
        account.login("ada", "correct horse")
        assertTrue(account.isSignedIn)
    }

    // Signing in

    @Test fun registerStoresTheTokenAndPushesTheLook() = runBlocking {
        server.on("POST", "/v1/auth/register", StubReply.Json(201, Fixture.session(token = "tok-1")))
        server.on("PATCH", "/v1/me/profile", StubReply.Json(200, """{"profile":${Fixture.profile(sticker = "grid", color = "ocean", title = null)}}"""))
        val account = makeAccount()
        val look = ProfileLook(avatarSticker = "grid", avatarColor = Tint.Ocean, title = null, showcase = listOf("spark"))

        account.register("Ada", "correct horse", look)

        assertEquals("tok-1", tokens.read())
        assertTrue(account.isSignedIn)
        assertEquals("ada", account.username)
        assertEquals("The PATCH response wins", RemoteProfile.Avatar("grid", "ocean"), account.profile?.avatar)
        assertEquals(listOf("POST /v1/auth/register", "PATCH /v1/me/profile"), server.calls)

        val register = server.requests[0]
        assertNull(register.authorization)
        assertEquals("application/json", register.contentType)
        assertEquals("application/json", register.accept)
        assertEquals(json("""{"username":"ada","password":"correct horse"}"""), register.json)

        val patch = server.requests[1]
        assertEquals("Bearer tok-1", patch.authorization)
        assertEquals(
            json("""{"avatar":{"sticker":"grid","color":"ocean","frame":"none"},"banner":"wash","bio":null,"showcase":["spark"],"tint":"ocean","title":null}"""),
            patch.json,
        )

        // The next launch starts signed in from the cached profile, before any network call.
        val relaunched = makeAccount()
        assertEquals("ada", relaunched.username)
        assertEquals(2, server.requests.size)
    }

    @Test fun loginRefreshesTheProfileAndBlockList() = runBlocking {
        server.on("POST", "/v1/auth/login", StubReply.Json(200, Fixture.session(token = "tok-2")))
        server.on("GET", "/v1/me", StubReply.Json(200, Fixture.me(blocked = listOf("troll"))))
        val account = makeAccount()

        account.login("ADA", "correct horse")

        assertEquals(listOf("POST /v1/auth/login", "GET /v1/me"), server.calls)
        assertEquals(json("""{"username":"ada","password":"correct horse"}"""), server.requests[0].json)
        assertEquals("Bearer tok-2", server.requests[1].authorization)
        assertTrue(server.requests[1].body == null || server.requests[1].body!!.isEmpty())
        assertEquals(setOf("troll"), account.blocked)
        assertEquals(402, account.profile?.stats?.best?.medium)
    }

    @Test fun anErrorEnvelopeBecomesAnAPIError() = runBlocking {
        server.on("POST", "/v1/auth/login", StubReply.error(401, "invalid_credentials", "Wrong password."))
        val account = makeAccount()
        val failure = thrown<APIError> { account.login("ada", "nope") }
        assertEquals(APIError(401, "invalid_credentials", "Wrong password."), failure)
        assertEquals("That username and password don’t match.", failure.friendlyMessage)
        assertFalse(account.isSignedIn)
        assertNull(tokens.read())
    }

    @Test fun registerErrorsKeepYouSignedOut() = runBlocking {
        server.on("POST", "/v1/auth/register", StubReply.error(409, "username_taken"))
        val account = makeAccount()
        val failure = thrown<APIError> { account.register("ada", "correct horse", ProfileLook.default) }
        assertEquals(APIError(409, "username_taken", "Server says no."), failure)
        assertFalse(account.isSignedIn)
        assertEquals(listOf("POST /v1/auth/register"), server.calls)
    }

    @Test fun aSuspendedAccountShowsTheServersWords() = runBlocking {
        val words = "This account is suspended. If you think that is a mistake, write to hello@quod.app."
        server.on("POST", "/v1/auth/login", StubReply.error(403, "suspended", words))
        val failure = thrown<APIError> { makeAccount().login("ada", "correct horse") }
        assertEquals("suspended", failure.code)
        assertEquals(words, failure.friendlyMessage)
    }

    // Session

    @Test fun unauthorizedOnRefreshSignsOut() = runBlocking {
        val account = makeAccount()
        signIn(account)
        assertNotNull(defaults.getString(Account.CACHE_KEY))

        server.on("GET", "/v1/me", StubReply.error(401, "unauthorized"))
        account.refresh()

        assertFalse(account.isSignedIn)
        assertNull(tokens.read())
        assertNull(defaults.getString(Account.CACHE_KEY))
    }

    @Test fun otherRefreshFailuresKeepTheSession() = runBlocking {
        val account = makeAccount()
        signIn(account)

        server.on("GET", "/v1/me", StubReply.Json(500, "<html>oops</html>"))
        account.refresh()
        assertTrue(account.isSignedIn)
        assertEquals("tok-1", tokens.read())

        server.on("GET", "/v1/me", StubReply.Fail(UnknownHostException("offline")))
        account.refresh()
        assertTrue(account.isSignedIn)
        assertEquals("tok-1", tokens.read())
    }

    @Test fun refreshWithoutATokenStaysQuiet() = runBlocking {
        val account = makeAccount()
        account.refresh()
        assertFalse(account.isSignedIn)
        assertTrue(server.requests.isEmpty())
    }

    @Test fun signingOutClearsEvenWhenTheServerFails() = runBlocking {
        val account = makeAccount()
        signIn(account)
        server.on("POST", "/v1/auth/logout", StubReply.Json(500, "{}"))
        account.logout()
        assertEquals("POST /v1/auth/logout", server.calls.last())
        assertEquals("Bearer tok-1", server.requests.last().authorization)
        assertFalse(account.isSignedIn)
        assertNull(tokens.read())
        assertTrue(account.blocked.isEmpty())
    }

    @Test fun deletingTheAccountSendsThePasswordAndSignsOut() = runBlocking {
        val account = makeAccount()
        signIn(account)
        server.on("DELETE", "/v1/me", StubReply.Empty(204))
        account.deleteAccount("correct horse")
        assertEquals("DELETE", server.requests.last().method)
        assertEquals(json("""{"password":"correct horse"}"""), server.requests.last().json)
        assertFalse(account.isSignedIn)
        assertNull(tokens.read())
    }

    @Test fun changingThePasswordSendsBoth() = runBlocking {
        val account = makeAccount()
        signIn(account)
        server.on("POST", "/v1/auth/password", StubReply.Empty(204))
        account.changePassword("correct horse", "battery staple")
        assertEquals("POST /v1/auth/password", server.calls.last())
        assertEquals(json("""{"currentPassword":"correct horse","newPassword":"battery staple"}"""), server.requests.last().json)
        assertTrue(account.isSignedIn)
    }

    // Calls

    @Test fun signedOutCallsThatNeedYouSendNothing() = runBlocking {
        val account = makeAccount()
        account.pushStats(RemoteProfile.Stats.empty)
        account.updateLook(ProfileLook.default)
        assertTrue(server.requests.isEmpty())
    }

    @Test fun statsGoUpWhenSignedIn() = runBlocking {
        val account = makeAccount()
        signIn(account)
        server.on("PUT", "/v1/me/stats", StubReply.Empty(204))
        val stats = RemoteProfile.Stats(3, 2, 5, RemoteProfile.Stats.Best(easy = 90, medium = null, hard = null), trophies = 4, stickers = 6)
        account.pushStats(stats)
        val sent = server.requests.last()
        assertEquals("PUT /v1/me/stats", "${sent.method} ${sent.path}")
        assertEquals(3, sent.json!!["solved"]!!.jsonPrimitive.int)
        assertEquals(90, sent.json!!["best"]!!.jsonObject["easy"]!!.jsonPrimitive.int)
        // A nil best is left out, as Swift's JSONEncoder does, not sent as null.
        assertEquals("""{"best":{"easy":90},"longestStreak":5,"solved":3,"stickers":6,"streak":2,"trophies":4}""", sent.body!!.decodeToString())
    }

    @Test fun requestPathsMethodsAndHeaders() = runBlocking {
        val account = makeAccount(tokens = MemoryTokenStore("tok-9"))
        val entry = """{"rank":1,"username":"ada","avatar":{"sticker":"pencil","color":"ocean"},"tint":"ocean","seconds":151,"mistakes":0}"""
        server.on("GET", "/v1/leaderboards/2026-12-02/medium",
            StubReply.Json(200, """{"date":"2026-12-02","difficulty":"medium","scope":"friends","total":1,"entries":[$entry],"me":null}"""))
        server.on("GET", "/v1/users/ada.l_99", StubReply.Json(200, """{"profile":${Fixture.profile()},"relation":"friends"}"""))
        server.on("GET", "/v1/users", StubReply.Json(200, """{"users":[${Fixture.profile()}]}"""))
        server.on("GET", "/v1/friends", StubReply.Json(200, """{"friends":[${Fixture.profile()}],"incoming":[],"outgoing":[]}"""))
        server.on("POST", "/v1/friends/bob", StubReply.Json(201, """{"relation":"outgoing"}"""))
        server.on("DELETE", "/v1/friends/bob", StubReply.Empty(204))
        server.on("POST", "/v1/blocks/bob", StubReply.Empty(204))
        server.on("DELETE", "/v1/blocks/bob", StubReply.Empty(204))
        server.on("POST", "/v1/reports", StubReply.Json(202, "{}"))
        server.on("POST", "/v1/scores", StubReply.Json(201, """{"ranked":true,"rank":3,"total":40,"best":151}"""))

        val board = account.leaderboard("2026-12-02", "medium", friendsOnly = true, limit = 10)
        assertEquals(listOf("ada"), board.entries.map { it.username })
        assertNull(board.me)
        account.leaderboard("2026-12-02", "medium", friendsOnly = false)
        val page = account.player("ada.l_99")
        assertEquals(Relation.Friends, page.relation)
        assertEquals(listOf("ada"), account.search("Ad").map { it.username })
        account.search("é")
        assertTrue(account.search("").isEmpty())
        assertEquals(1, account.friends().friends.size)
        assertEquals(Relation.Outgoing, account.addFriend("bob"))
        account.removeFriend("bob")
        account.block("bob")
        assertEquals(setOf("bob"), account.blocked)
        account.unblock("bob")
        assertTrue(account.blocked.isEmpty())
        account.report("bob", "x".repeat(600))
        val score = ScoreSubmission("2026-12-02", "medium", 402, 1, 0, "1".repeat(81), "2026-12-02")
        assertEquals(ScoreResult(ranked = true, rank = 3, total = 40, best = 151), account.submit(score))

        val seen = server.requests
        assertEquals(
            listOf(
                "GET /v1/leaderboards/2026-12-02/medium",
                "GET /v1/leaderboards/2026-12-02/medium",
                "GET /v1/users/ada.l_99",
                "GET /v1/users",
                "GET /v1/users",
                "GET /v1/friends",
                "POST /v1/friends/bob",
                "DELETE /v1/friends/bob",
                "POST /v1/blocks/bob",
                "DELETE /v1/blocks/bob",
                "POST /v1/reports",
                "POST /v1/scores",
            ),
            seen.map { "${it.method} ${it.path}" },
        )
        assertEquals(
            listOf("scope=friends&limit=10", "scope=global&limit=50", null, "q=ad", "q=%C3%A9", null, null, null, null, null, null, null),
            seen.map { it.query },
        )
        assertTrue(seen.all { it.authorization == "Bearer tok-9" && it.accept == "application/json" })
        // Only requests with a body say it is JSON.
        assertEquals(listOf("/v1/reports", "/v1/scores"), seen.filter { it.contentType != null }.map { it.path })
        assertEquals("Reasons are cut to 500 characters", 500, seen[10].json!!["reason"]!!.jsonPrimitive.content.length)
        assertEquals("bob", seen[10].json!!["username"]!!.jsonPrimitive.content)
        assertEquals(
            json("""{"date":"2026-12-02","difficulty":"medium","seconds":402,"mistakes":1,"hints":0,"grid":"${"1".repeat(81)}","solvedOn":"2026-12-02"}"""),
            seen[11].json,
        )
    }

    @Test fun avatarUploadDeleteAndURL() = runBlocking {
        val account = makeAccount()
        signIn(account)
        val uploaded = """{"username":"ada","avatar":{"sticker":"pencil","color":"tangerine","frame":"gold","imageVersion":"v123"},"title":null,"showcase":[],"tint":"tangerine","banner":"aurora","bio":"No hints"}"""
        val deleted = """{"username":"ada","avatar":{"sticker":"pencil","color":"tangerine","frame":"gold","imageVersion":null},"title":null,"showcase":[],"tint":"tangerine","banner":"aurora","bio":"No hints"}"""
        server.on("PUT", "/v1/me/avatar", StubReply.Json(200, """{"profile":$uploaded}"""))
        server.on("DELETE", "/v1/me/avatar", StubReply.Json(200, """{"profile":$deleted}"""))

        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
        val updated = account.uploadAvatar(jpeg)
        assertEquals("v123", updated.avatar.imageVersion)
        assertEquals(AvatarFrame.Gold, updated.look.avatarFrame)
        assertEquals(ProfileBanner.Aurora, updated.look.banner)
        assertEquals("No hints", updated.look.bio)
        assertTrue(account.avatarURL("ada", "v123")!!.endsWith("/v1/users/ada/avatar?v=v123"))
        assertNull(account.avatarURL("ada", null))
        val upload = server.requests.last()
        assertEquals("image/jpeg", upload.contentType)
        assertTrue("The bytes go as they are", upload.body!!.contentEquals(jpeg))

        val cleared = account.deleteAvatar()
        assertNull(cleared.avatar.imageVersion)
        assertNull(account.profile?.avatar?.imageVersion)
    }

    @Test fun theStateFlowFollowsSigningInAndOut() = runBlocking {
        val account = makeAccount()
        assertEquals(Account.State(), account.state.value)
        signIn(account)
        assertEquals("ada", account.state.value.username)
        server.on("POST", "/v1/auth/logout", StubReply.Empty(204))
        account.logout()
        assertFalse(account.state.value.isSignedIn)
    }
}

/** Port of `AccountTests.swift` (APIClientTests). */
class APIClientTest {
    private fun client(server: StubServer, token: String? = null) = APIClient(server.base, server, token = { token })

    @Test fun transportFailuresReadAsOffline() = runBlocking {
        val failures = listOf(
            UnknownHostException("cannotFindHost"),
            ConnectException("cannotConnectToHost"),
            NoRouteToHostException("notConnectedToInternet"),
            SocketTimeoutException("timedOut"),
            SocketException("networkConnectionLost"),
            EOFException("networkConnectionLost"),
        )
        for (failure in failures) {
            val server = StubServer()
            server.on("GET", "/v1/health", StubReply.Fail(failure))
            val error = thrown<APIError> { client(server).send("GET", "health", Empty.serializer()) }
            assertEquals(failure.toString(), APIError.offline, error)
        }
    }

    @Test fun otherTransportFailuresPassThrough() = runBlocking {
        val server = StubServer()
        val failure = SSLHandshakeException("badServerResponse")
        server.on("GET", "/v1/health", StubReply.Fail(failure))
        val error = thrown<IOException> { client(server).send("GET", "health", Empty.serializer()) }
        assertTrue(error === failure)
    }

    @Test fun anErrorWithoutAnEnvelopeKeepsItsStatus() = runBlocking {
        val server = StubServer()
        server.on("GET", "/v1/health", StubReply.Json(502, "<html>bad gateway</html>"))
        val error = thrown<APIError> { client(server).send("GET", "health", Empty.serializer()) }
        assertEquals(502, error.status)
        assertEquals("http_502", error.code)
        assertEquals("bad gateway", error.message)
        assertTrue(error.friendlyMessage.isNotEmpty())
    }

    @Test fun noContentDecodesAsEmpty() = runBlocking {
        val server = StubServer()
        server.on("POST", "/v1/auth/logout", StubReply.Empty(204))
        val reply = client(server, token = "t").send("POST", "auth/logout", Empty.serializer())
        assertEquals(Empty, reply)
        assertEquals("Bearer t", server.requests.first().authorization)
        assertNull(server.requests.first().contentType)
    }

    /**
     * [pathSegment] escapes a segment and `send` uses the path as written, so `a b` leaves as `a%20b`,
     * not `a%2520b`. A `/` in a segment stays inside it, and the query survives.
     */
    @Test fun pathSegmentsAreEscapedOnce() = runBlocking {
        val server = StubServer()
        server.on("GET", "/v1/users/a%20b", StubReply.Json(200, """{"users":[]}"""))
        server.on("GET", "/v1/users/a%2Fb", StubReply.Json(200, """{"users":[]}"""))
        server.on("GET", "/v1/leaderboards/2026-12-02/hard", StubReply.Json(200, """{"users":[]}"""))
        client(server).send("GET", "users/${"a b".pathSegment}", Empty.serializer())
        client(server).send("GET", "/users/${"a/b".pathSegment}", Empty.serializer())
        client(server).send("GET", "leaderboards/2026-12-02/hard?scope=friends&limit=5", Empty.serializer())
        assertEquals(listOf("/v1/users/a%20b", "/v1/users/a%2Fb", "/v1/leaderboards/2026-12-02/hard"), server.requests.map { it.path })
        assertEquals("scope=friends&limit=5", server.requests.last().query)
    }

    @Test fun percentEncodingMatchesFoundation() {
        assertEquals("daily:2026-12-02:medium", "daily:2026-12-02:medium".pathSegment)
        assertEquals("ada.l_99", "ada.l_99".pathSegment)
        assertEquals("%C3%A9mile%3F%23%25", "émile?#%".pathSegment)
        assertEquals("Xk3_9aQ2-", "Xk3_9aQ2-".queryValue)
        assertEquals("%5F%2E", "_.".alphanumericEscaped)
    }

    @Test fun aBaseWithATrailingSlashIsJoinedOnce() = runBlocking {
        val server = StubServer()
        server.on("GET", "/v1/health", StubReply.Json(200, "{}"))
        APIClient(server.base + "/", server).send("GET", "/health", Empty.serializer())
        assertEquals(listOf("/v1/health"), server.requests.map { it.path })
    }

    @Test fun friendlyMessagesForKnownCodes() {
        assertEquals("That username is taken.", APIError(409, "username_taken", "x").friendlyMessage)
        assertTrue(APIError(429, "rate_limited", "x").friendlyMessage.contains("Wait a minute"))
        assertEquals(APIError.offline.message, APIError.offline.friendlyMessage)
        assertEquals("Something went wrong.", APIError(400, "something_new", "").friendlyMessage)
        assertEquals("Exact words", APIError(400, "something_new", "Exact words").friendlyMessage)
    }
}

/** Port of `AccountTests.swift` (ModelTests). */
class ModelTest {
    @Test fun theDocumentedProfileDecodes() {
        val profile = APIClient.json.decodeFromString(RemoteProfile.serializer(), Fixture.profile())
        assertEquals("ada", profile.username)
        assertEquals("ada", profile.id)
        assertEquals("purist", profile.title)
        assertEquals(RemoteProfile.Stats.Best(easy = 151, medium = 402, hard = null), profile.stats?.best)
        assertEquals("2026-12-02", profile.joined)
    }

    @Test fun aRemoteLookFallsBackForUnknownIds() {
        val text = """{"username":"bo","avatar":{"sticker":"from-the-future","color":"chartreuse"},"title":null,"showcase":["crown","nope"],"tint":"ocean"}"""
        val profile = APIClient.json.decodeFromString(RemoteProfile.serializer(), text)
        assertNull(profile.stats)
        assertEquals(ProfileLook(avatarSticker = "pencil", avatarColor = Tint.Tangerine, title = null, showcase = listOf("crown")), profile.look)
    }

    @Test fun relationsMatchTheContract() {
        for (raw in listOf("self", "friends", "outgoing", "incoming", "blocked", "none")) {
            assertNotNull(raw, APIClient.json.decodeFromString(Relation.serializer(), "\"$raw\""))
        }
    }

    @Test fun aProfileWithoutARequiredFieldDoesNotDecode() {
        // Swift's synthesized Decodable refuses it; so does this.
        val text = """{"username":"bo","avatar":{"sticker":"pencil","color":"ocean"},"tint":"ocean"}"""
        try {
            APIClient.json.decodeFromString(RemoteProfile.serializer(), text)
            fail("showcase is required")
        } catch (_: kotlinx.serialization.SerializationException) {
        }
    }

    @Test fun theProfilePatchSpellsOutClearedFields() {
        val look = ProfileLook(avatarSticker = "grid", avatarColor = Tint.Ocean, avatarFrame = AvatarFrame.Gold, title = "purist",
            showcase = listOf("spark"), banner = ProfileBanner.Aurora, bio = "  Two\nlines  ")
        assertEquals(
            """{"avatar":{"color":"ocean","frame":"gold","sticker":"grid"},"banner":"aurora","bio":"Two lines","showcase":["spark"],"tint":"ocean","title":"purist"}""",
            APIClient.encodeBody(profilePatch(look)),
        )
        val cleared = APIClient.encodeBody(profilePatch(ProfileLook.default))
        assertTrue(cleared, cleared.contains(""""bio":null""") && cleared.contains(""""title":null"""))
        assertEquals(JsonNull, (json(cleared) as JsonObject)["title"])
    }
}

/** Port of `AccountTests.swift` (UsernameRuleTests). */
class UsernameRuleTest {
    @Test fun accepted() {
        for (name in listOf("ada", "Ada", "a.d_a9", "abc", "abcdefghijklmnopqrst", "a.b", "___")) {
            assertNull(name, Account.usernameProblem(name))
        }
    }

    @Test fun lengthIsThreeToTwenty() {
        for (name in listOf("", "ab", "abcdefghijklmnopqrstu")) assertEquals(name, "3–20 characters", Account.usernameProblem(name))
    }

    @Test fun onlyLettersDigitsUnderscoreAndDot() {
        for (name in listOf("a b", "ad@m", "émile", "ada-lovelace", "ада", "a😀b", "١٢٣")) {
            assertEquals(name, "Letters, numbers, _ and . only", Account.usernameProblem(name))
        }
    }

    @Test fun noDotAtEitherEnd() {
        for (name in listOf(".ada", "ada.", "...", ".a.")) assertEquals(name, "Can’t start or end with .", Account.usernameProblem(name))
    }
}

/** Port of `AccountTests.swift` (StatsAndPendingQueueTests). */
class StatsAndPendingQueueTest {
    private fun makeSubmission(date: String = "2026-12-02", difficulty: String = "easy", seconds: Int = 180, mistakes: Int = 0, hints: Int = 0) =
        ScoreSubmission(date, difficulty, seconds, mistakes, hints, "1".repeat(81), date)

    @Test fun shouldPushStatsGuardsAgainstEmptyFreshInstallOverwritingRemote() {
        val remoteWithSolves = RemoteProfile.Stats(15, 3, 7, RemoteProfile.Stats.Best(easy = 120), trophies = 2, stickers = 4)
        // Fresh device with 0 solves must NOT overwrite existing remote stats.
        assertFalse(Account.shouldPushStats(RemoteProfile.Stats.empty, remoteWithSolves))
        // Fresh account (remote solved == 0) CAN push empty stats.
        assertTrue(Account.shouldPushStats(RemoteProfile.Stats.empty, RemoteProfile.Stats.empty))
        // Device with >= 1 solve CAN push even if streak expired to 0.
        val expired = RemoteProfile.Stats(1, 0, 1, RemoteProfile.Stats.Best(easy = 180), trophies = 1, stickers = 1)
        assertTrue(Account.shouldPushStats(expired, remoteWithSolves))
    }

    @Test fun pushStatsUpdatesLocalCachedProfileImmediately() = runBlocking {
        val stub = StubServer()
        val account = Account(MemoryTokenStore("tok"), InMemoryKeyValueStore(), stub.base, stub)
        stub.on("GET", "/v1/me", StubReply.Json(200, """{"profile":${Fixture.profile()},"blocked":[]}"""))
        account.refresh()
        assertEquals(42, account.profile?.stats?.solved)

        stub.on("PUT", "/v1/me/stats", StubReply.Empty(204))
        val updated = RemoteProfile.Stats(43, 7, 11, RemoteProfile.Stats.Best(easy = 150, medium = 402), trophies = 9, stickers = 7)
        assertTrue(account.pushStats(updated))
        assertEquals(updated, account.profile?.stats)
    }

    @Test fun pendingScoreQueueDedupesPrunesAndRetriesTransientFailures() = runBlocking {
        val storage = InMemoryStorage()
        val queue = PendingScoreQueue(storage)

        val slower = makeSubmission(date = "2026-12-02", difficulty = "easy", seconds = 250)
        val faster = makeSubmission(date = "2026-12-02", difficulty = "easy", seconds = 140)
        val old = makeSubmission(date = "2026-11-20", difficulty = "medium", seconds = 300)
        queue.enqueue(slower)
        queue.enqueue(faster)
        queue.enqueue(old)
        assertEquals(2, queue.items.size)
        assertEquals(140, queue.items.first { it.date == "2026-12-02" }.seconds)

        // Reload from disk verifies persistence.
        val reloaded = PendingScoreQueue(storage)
        assertEquals(2, reloaded.items.size)

        // Transient 500 keeps score queued; old score (>2 days) gets pruned.
        val stub = StubServer()
        val account = Account(MemoryTokenStore("tok"), InMemoryKeyValueStore(), stub.base, stub)
        stub.on("GET", "/v1/me", StubReply.Json(200, """{"profile":${Fixture.profile()},"blocked":[]}"""))
        account.refresh()

        stub.on("POST", "/v1/scores", StubReply.error(500, "internal", "Down"))
        assertEquals(0, reloaded.flush(account, Day(2026, 12, 2)))
        assertEquals(1, reloaded.items.size)
        assertEquals("2026-12-02", reloaded.items[0].date)

        // Next attempt succeeds and clears the queue.
        stub.on("POST", "/v1/scores", StubReply.Json(201, """{"ranked":true,"rank":1,"total":1,"best":140}"""))
        assertEquals(1, reloaded.flush(account, Day(2026, 12, 2)))
        assertTrue(reloaded.items.isEmpty())

        // Permanent 422 drops the bad submission so it never loops.
        reloaded.enqueue(makeSubmission(date = "2026-12-02", difficulty = "hard", seconds = 99))
        stub.on("POST", "/v1/scores", StubReply.error(422, "invalid_solution", "Wrong grid"))
        assertEquals(0, reloaded.flush(account, Day(2026, 12, 2)))
        assertTrue(reloaded.items.isEmpty())
        assertTrue("It is saved where iOS keeps it", storage.exists("online/pending-scores.json"))
    }
}
