package app.quod.games.ui.social

import app.quod.engine.Difficulty
import app.quod.game.Day
import app.quod.game.InMemoryStorage
import app.quod.game.ProfileStore
import app.quod.game.StickerCatalog
import app.quod.game.Tint
import app.quod.games.ui.AccountAction
import app.quod.online.APIError
import app.quod.online.Relation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialModelsTest {
    private val api = FakeApi()
    private val profile = ProfileStore(InMemoryStorage())

    // MARK: Sign in

    @Test fun creatingAnAccountSignsInSendsTheLookAndThenTheQueuedScores() = runBlocking {
        api.on("POST", "/v1/auth/register", 201, FakeApi.session("tok"))
        api.on("PATCH", "/v1/me/profile", body = """{"profile":${FakeApi.profile(color = "ocean")}}""")
        profile.update { it.copy(avatarColor = Tint.Ocean) }
        val account = api.account()
        var after = 0
        val form = SignInForm(account, profile) { after++ }
        assertTrue(form.submit("  Ada  ", "correct horse"))
        assertTrue(account.isSignedIn)
        assertEquals("ada", account.username)
        assertEquals(listOf("POST /v1/auth/register", "PATCH /v1/me/profile"), api.calls)
        assertTrue(api.seen[0].body!!.contains("\"username\":\"ada\""))
        assertTrue(api.seen[1].body!!.contains("\"color\":\"ocean\""))
        assertEquals(1, after)
        assertFalse(form.busy)
        assertNull(form.error)
    }

    @Test fun aTakenUsernameSaysSoAndStaysSignedOut() = runBlocking {
        api.error("POST", "/v1/auth/register", 409, "username_taken")
        val account = api.account()
        val form = SignInForm(account, profile)
        assertFalse(form.submit("ada", "correct horse"))
        assertEquals("That username is taken.", form.error)
        assertFalse(account.isSignedIn)
    }

    @Test fun offlineSignInSaysSo() = runBlocking {
        api.offline = true
        val form = SignInForm(api.account(), profile)
        form.creating = false
        assertFalse(form.submit("ada", "x"))
        assertEquals(APIError.OFFLINE_MESSAGE, form.error)
    }

    @Test fun theFormChecksNamesAndPasswordsAsTheServerDoes() {
        val form = SignInForm(api.account(), profile)
        assertFalse(form.canSubmit("ab", "correct horse"))
        assertEquals("3–20 characters", form.liveHint("ab", ""))
        assertFalse(form.canSubmit("ada", "short"))
        assertEquals("Passwords need at least 8 characters", form.liveHint("ada", "short"))
        assertTrue(form.canSubmit("ada.l_99", "12345678"))
        assertTrue(form.nameLooksGood("ada"))
        form.creating = false
        // Signing in takes whatever was registered; only emptiness is refused.
        assertTrue(form.canSubmit("ab", "x"))
        assertFalse(form.canSubmit("  ", "x"))
        assertNull(form.liveHint("ab", "x"))
    }

    @Test fun signingInToAnAccountWithItsOwnLookAdoptsIt() = runBlocking {
        val remote = FakeApi.profile(sticker = "grid", color = "iris", banner = "aurora", bio = "No hints")
        api.on("POST", "/v1/auth/login", body = FakeApi.session("tok", remote))
        api.on("GET", "/v1/me", body = """{"profile":$remote,"blocked":["mallory"],"incomingRequests":2}""")
        val account = api.account()
        val form = SignInForm(account, profile).apply { creating = false }
        assertTrue(form.submit("ada", "whatever"))
        assertEquals("grid", profile.look.avatarSticker)
        assertEquals(Tint.Iris, profile.look.avatarColor)
        assertEquals("No hints", profile.look.bio)
        assertEquals(setOf("mallory"), account.blocked)
        assertEquals(2, account.incomingRequests)
    }

    // MARK: Account actions

    @Test fun deletingTheAccountSignsOut() = runBlocking {
        api.on("DELETE", "/v1/me", 204, "")
        val account = signedIn()
        val form = AccountActionForm(account, AccountAction.Delete)
        assertTrue(form.canRun("pw", ""))
        assertTrue(form.run("pw", ""))
        assertFalse(account.isSignedIn)
        assertEquals("""{"password":"pw"}""", api.seen.last().body)
    }

    @Test fun aWrongPasswordKeepsTheAccount() = runBlocking {
        api.error("POST", "/v1/auth/password", 401, "invalid_credentials")
        val account = signedIn()
        val form = AccountActionForm(account, AccountAction.Password)
        assertFalse(form.canRun("old", "short"))
        assertFalse(form.run("old", "new password"))
        assertEquals("That username and password don’t match.", form.error)
        assertTrue(account.isSignedIn)
    }

    // MARK: Boards

    @Test fun aBoardLoadsAndShowsYourRank() = runBlocking {
        api.on(
            "GET", "/v1/leaderboards/2026-12-04/easy",
            body = """{"date":"2026-12-04","difficulty":"easy","scope":"global","total":2,"entries":[${FakeApi.entry(1, "bo", 140)},${FakeApi.entry(2, "ada", 151)}],"me":${FakeApi.entry(2, "ada", 151)}}""",
        )
        val model = LeaderboardModel(signedIn())
        model.load(Day(2026, 12, 4), Difficulty.Easy, friendsOnly = false)
        assertEquals(2, model.board!!.entries.size)
        assertEquals(2, model.board!!.me!!.rank)
        assertFalse(model.loading)
        assertEquals("scope=global&limit=50", api.seen.last().query)
    }

    @Test fun anOfflineBoardSaysSoAndClears() = runBlocking {
        val model = LeaderboardModel(signedIn())
        api.offline = true
        model.load(Day(2026, 12, 4), Difficulty.Hard, friendsOnly = true)
        assertNull(model.board)
        assertEquals(APIError.OFFLINE_MESSAGE, model.error)
        assertFalse(model.loading)
    }

    @Test fun theBoardStepsBetweenTheFirstDayAndToday() {
        val today = Day(2026, 12, 4)
        assertNull(LeaderboardModel.step(today, 1, today))
        assertEquals(Day(2026, 12, 3), LeaderboardModel.step(today, -1, today))
        assertNull(LeaderboardModel.step(Day(2026, 1, 1), -1, today))
        assertEquals(Difficulty.Medium, LeaderboardModel.initialDifficulty(setOf(Difficulty.Hard, Difficulty.Medium)))
        assertEquals(Difficulty.Easy, LeaderboardModel.initialDifficulty(emptySet()))
    }

    @Test fun thePublicBoardNeedsNoAccount() = runBlocking {
        api.on("GET", "/v1/public/leaderboards/2026-12-04/medium", body = """{"date":"2026-12-04","difficulty":"medium","total":1,"entries":[${FakeApi.entry(1, "bo", 300)}]}""")
        val account = api.account()
        val model = PublicBoardModel(account)
        model.load(Day(2026, 12, 4), Difficulty.Medium)
        assertEquals(1, model.board!!.total)
        assertNull(api.seen.single().contentType)
    }

    // MARK: Friends

    @Test fun friendsListAndRelations() = runBlocking {
        api.on(
            "GET", "/v1/friends",
            body = """{"friends":[${FakeApi.profile("bo")}],"incoming":[${FakeApi.profile("cy")}],"outgoing":[${FakeApi.profile("di")}]}""",
        )
        val account = signedIn()
        val model = FriendsModel(account)
        model.reload()
        assertTrue(model.loaded)
        assertEquals(Relation.Friends, model.relation("bo"))
        assertEquals(Relation.Incoming, model.relation("cy"))
        assertEquals(Relation.Outgoing, model.relation("di"))
        assertEquals(Relation.None, model.relation("ed"))
        assertEquals(1, account.incomingRequests)
        assertEquals("Sent", FriendsModel.label(Relation.Outgoing))
    }

    @Test fun acceptingARequestReloadsTheList() = runBlocking {
        api.on("GET", "/v1/friends", body = """{"friends":[],"incoming":[${FakeApi.profile("cy")}],"outgoing":[]}""")
        api.on("POST", "/v1/friends/cy", body = """{"relation":"friends"}""")
        val model = FriendsModel(signedIn())
        assertTrue(model.act { addFriend("cy") })
        assertEquals(listOf("POST /v1/friends/cy", "GET /v1/friends"), api.calls)
    }

    @Test fun aFailedActionShowsWhy() = runBlocking {
        api.error("POST", "/v1/friends/cy", 429, "rate_limited")
        val model = FriendsModel(signedIn())
        assertFalse(model.act { addFriend("cy") })
        assertEquals("Too many tries. Wait a minute and try again.", model.error)
    }

    @Test fun searchLeavesYouOut() = runBlocking {
        api.on("GET", "/v1/users", body = """{"users":[${FakeApi.profile("ada")},${FakeApi.profile("adam")}]}""")
        val model = FriendsModel(signedIn())
        model.search(" Ad ")
        assertEquals("q=ad", api.seen.last().query)
        assertEquals(listOf("adam"), model.visibleResults.map { it.username })
        model.search("")
        assertTrue(model.results.isEmpty())
        api.offline = true
        model.search("x")
        assertEquals(APIError.OFFLINE_MESSAGE, model.searchError)
    }

    // MARK: Players, block and report

    @Test fun aPlayerCanBeBlockedAndReported() = runBlocking {
        api.on("GET", "/v1/users/mallory", body = """{"profile":${FakeApi.profile("mallory")},"relation":"none"}""")
        api.on("POST", "/v1/blocks/mallory", 204, "")
        api.on("POST", "/v1/reports", 204, "")
        val account = signedIn()
        val model = PlayerModel(account, "mallory")
        model.fetch()
        assertEquals(Relation.None, model.page!!.relation)
        assertTrue(model.report("Offensive bio"))
        assertEquals("Thanks. We’ll take a look.", model.note)
        assertEquals("""{"reason":"Offensive bio","username":"mallory"}""", api.seen.last().body)
        assertTrue(model.block())
        assertTrue("mallory" in account.blocked)
    }

    @Test fun aMissingPlayerSaysSo() = runBlocking {
        api.error("GET", "/v1/users/ghost", 404, "not_found", "No such player.")
        val model = PlayerModel(signedIn(), "ghost")
        model.fetch()
        assertNull(model.page)
        assertEquals("No such player.", model.loadError)
    }

    @Test fun addingAFriendRefetchesTheCard() = runBlocking {
        api.on("GET", "/v1/users/bo", body = """{"profile":${FakeApi.profile("bo")},"relation":"outgoing"}""")
        api.on("POST", "/v1/friends/bo", 201, """{"relation":"outgoing"}""")
        val model = PlayerModel(signedIn(), "bo")
        assertTrue(model.addFriend())
        assertEquals(Relation.Outgoing, model.page!!.relation)
    }

    // MARK: Profile

    @Test fun signedOutTheProfileSavesOnTheDeviceOnly() = runBlocking {
        val model = ProfileEditorModel(profile, api.account())
        model.look = model.look.copy(avatarSticker = "grid", avatarColor = Tint.Rose)
        model.editBio("No hints, ever.")
        model.usePhoto(byteArrayOf(1, 2, 3))
        assertTrue(model.save())
        assertEquals("grid", profile.look.avatarSticker)
        assertEquals("No hints, ever.", profile.look.bio)
        assertArrayEquals(byteArrayOf(1, 2, 3), profile.localAvatarData)
        assertTrue(api.calls.isEmpty())
    }

    @Test fun signedInThePhotoUploadsAndTheLookIsSent() = runBlocking {
        api.on("PUT", "/v1/me/avatar", body = """{"profile":${FakeApi.profile(imageVersion = "v9")}}""")
        api.on("PATCH", "/v1/me/profile", body = """{"profile":${FakeApi.profile(imageVersion = "v9", banner = "dots")}}""")
        val uploaded = ArrayList<String>()
        val model = ProfileEditorModel(profile, signedIn()) { url, _ -> uploaded += url }
        model.look = model.look.copy(banner = app.quod.game.ProfileBanner.Dots)
        model.usePhoto(byteArrayOf(9, 9))
        assertTrue(model.save())
        assertEquals(listOf("PUT /v1/me/avatar", "PATCH /v1/me/profile"), api.calls)
        assertEquals("image/jpeg", api.seen[0].contentType)
        assertEquals("v9", profile.look.avatarImageVersion)
        assertEquals(listOf("${FakeApi.BASE}/users/ada/avatar?v=v9"), uploaded)
    }

    @Test fun aSyncFailureKeepsTheEditorOpenButSavesHere() = runBlocking {
        val model = ProfileEditorModel(profile, signedIn())
        model.look = model.look.copy(avatarColor = Tint.Iris)
        api.offline = true
        assertFalse(model.save())
        assertEquals("Saved on this device, but couldn’t sync: ${APIError.OFFLINE_MESSAGE}", model.saveError)
        assertEquals(Tint.Iris, profile.look.avatarColor)
    }

    @Test fun theBioStopsAtEightyCharactersAndTheShowcaseAtThree() {
        val model = ProfileEditorModel(profile, api.account())
        model.editBio("é".repeat(100))
        assertEquals(80, characterCount(model.bio))
        val starters = StickerCatalog.starters.toList()
        starters.forEach { assertTrue(model.toggleShowcase(it)) }
        assertEquals(3, model.look.showcase.size)
        profile.unlock(listOf("star"))
        assertFalse(model.toggleShowcase("star"))
        assertTrue(model.toggleShowcase(starters[0]))
        assertEquals(2, model.look.showcase.size)
    }

    @Test fun pickingAStickerDropsThePhoto() {
        profile.saveLocalAvatar(byteArrayOf(1))
        val model = ProfileEditorModel(profile, api.account())
        assertTrue(model.hasCustomPhoto)
        model.pickSticker("spark")
        assertFalse(model.hasCustomPhoto)
        assertNull(model.previewLocalData)
        assertEquals("spark", model.look.avatarSticker)
    }

    @Test fun usingAStickerAsAvatarRemovesTheUploadedPhoto() = runBlocking {
        val withPhoto = FakeApi.profile(imageVersion = "v1")
        api.on("POST", "/v1/auth/login", body = FakeApi.session("tok", withPhoto))
        api.on("GET", "/v1/me", body = """{"profile":$withPhoto,"blocked":[]}""")
        api.on("DELETE", "/v1/me/avatar", body = """{"profile":${FakeApi.profile()}}""")
        api.on("PATCH", "/v1/me/profile", body = """{"profile":${FakeApi.profile(sticker = "spark")}}""")
        val account = api.account()
        account.login("ada", "pw")
        val actions = StickerActions(profile, account)
        val spark = StickerCatalog.sticker("spark")!!
        actions.useAsAvatar(spark)
        assertTrue(actions.isAvatar(spark))
        assertEquals(listOf("DELETE /v1/me/avatar", "PATCH /v1/me/profile"), api.calls.drop(2))
        actions.toggleShowcase(spark)
        assertTrue(actions.inShowcase(spark))
    }

    @Test fun graphemesCountAsSwiftCountsThem() {
        assertEquals(1, characterCount("👍🏽"))
        assertEquals(3, characterCount("abc"))
        assertEquals("ab", prefixCharacters("abc", 2))
        assertNotNull(prefixCharacters("", 3))
    }

    private suspend fun signedIn(): app.quod.online.Account {
        api.on("POST", "/v1/auth/login", body = FakeApi.session("tok"))
        api.on("GET", "/v1/me", body = """{"profile":${FakeApi.profile()},"blocked":[]}""")
        val account = api.account()
        account.login("ada", "pw")
        api.seen.clear()
        return account
    }
}
