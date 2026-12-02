import Foundation
import Testing
import QuodCore
@testable import QuodOnline

/// Account keeps a copy of your profile in `UserDefaults.standard`, so these run one at a time and
/// clear it before and after each test.
@MainActor
@Suite(.serialized) final class AccountTests {
    private nonisolated static let cacheKey = "quod.account.profile"
    let server = StubServer()
    let tokens = MemoryTokenStore()

    init() { UserDefaults.standard.removeObject(forKey: Self.cacheKey) }
    deinit { UserDefaults.standard.removeObject(forKey: Self.cacheKey) }

    private func makeAccount(tokens: TokenStore? = nil) -> Account {
        Account(tokens: tokens ?? self.tokens, base: server.base, session: server.makeSession())
    }

    private func signIn(_ account: Account) async throws {
        server.on("POST", "/v1/auth/login", .json(200, Fixture.session(token: "tok-1")))
        server.on("GET", "/v1/me", .json(200, Fixture.me()))
        try await account.login(username: "ada", password: "correct horse")
        #expect(account.isSignedIn)
    }

    // MARK: Signing in

    @Test func registerStoresTheTokenAndPushesTheLook() async throws {
        server.on("POST", "/v1/auth/register", .json(201, Fixture.session(token: "tok-1")))
        server.on("PATCH", "/v1/me/profile", .json(200, #"{"profile":\#(Fixture.profile(sticker: "grid", color: "ocean", title: nil))}"#))
        let account = makeAccount()
        let look = ProfileLook(avatarSticker: "grid", avatarColor: .ocean, title: nil, showcase: ["spark"])

        try await account.register(username: "Ada", password: "correct horse", look: look)

        #expect(tokens.read() == "tok-1")
        #expect(account.isSignedIn)
        #expect(account.username == "ada")
        #expect(account.profile?.avatar == .init(sticker: "grid", color: "ocean"), "The PATCH response wins")
        #expect(server.calls == ["POST /v1/auth/register", "PATCH /v1/me/profile"])

        let register = server.requests[0]
        #expect(register.authorization == nil)
        #expect(register.contentType == "application/json")
        #expect(register.accept == "application/json")
        #expect(register.json == ["username": "ada", "password": "correct horse"] as NSDictionary)

        let patch = server.requests[1]
        #expect(patch.authorization == "Bearer tok-1")
        #expect(patch.json == [
            "avatar": ["sticker": "grid", "color": "ocean", "frame": "none"],
            "banner": "wash",
            "bio": NSNull(),
            "showcase": ["spark"],
            "tint": "ocean",
            "title": NSNull(),
        ] as NSDictionary)

        // The next launch starts signed in from the cached profile, before any network call.
        let relaunched = makeAccount()
        #expect(relaunched.username == "ada")
        #expect(server.requests.count == 2)
    }

    @Test func loginRefreshesTheProfileAndBlockList() async throws {
        server.on("POST", "/v1/auth/login", .json(200, Fixture.session(token: "tok-2")))
        server.on("GET", "/v1/me", .json(200, Fixture.me(blocked: ["troll"])))
        let account = makeAccount()

        try await account.login(username: "ADA", password: "correct horse")

        #expect(server.calls == ["POST /v1/auth/login", "GET /v1/me"])
        #expect(server.requests[0].json == ["username": "ada", "password": "correct horse"] as NSDictionary)
        #expect(server.requests[1].authorization == "Bearer tok-2")
        #expect(server.requests[1].body == nil || server.requests[1].body?.isEmpty == true)
        #expect(account.blocked == ["troll"])
        #expect(account.profile?.stats?.best.medium == 402)
    }

    @Test func anErrorEnvelopeBecomesAnAPIError() async throws {
        server.on("POST", "/v1/auth/login", .error(401, "invalid_credentials", "Wrong password."))
        let account = makeAccount()
        let failure = await #expect(throws: APIError.self) {
            try await account.login(username: "ada", password: "nope")
        }
        #expect(failure == APIError(status: 401, code: "invalid_credentials", message: "Wrong password."))
        #expect(failure?.friendlyMessage == "That username and password don’t match.")
        #expect(!account.isSignedIn)
        #expect(tokens.read() == nil)
    }

    @Test func registerErrorsKeepYouSignedOut() async throws {
        server.on("POST", "/v1/auth/register", .error(409, "username_taken"))
        let account = makeAccount()
        await #expect(throws: APIError(status: 409, code: "username_taken", message: "Server says no.")) {
            try await account.register(username: "ada", password: "correct horse", look: .default)
        }
        #expect(!account.isSignedIn)
        #expect(server.calls == ["POST /v1/auth/register"])
    }

    // MARK: Session

    @Test func unauthorizedOnRefreshSignsOut() async throws {
        let account = makeAccount()
        try await signIn(account)
        #expect(UserDefaults.standard.data(forKey: Self.cacheKey) != nil)

        server.on("GET", "/v1/me", .error(401, "unauthorized"))
        await account.refresh()

        #expect(!account.isSignedIn)
        #expect(tokens.read() == nil)
        #expect(UserDefaults.standard.data(forKey: Self.cacheKey) == nil)
    }

    @Test func otherRefreshFailuresKeepTheSession() async throws {
        let account = makeAccount()
        try await signIn(account)

        server.on("GET", "/v1/me", .json(500, "<html>oops</html>"))
        await account.refresh()
        #expect(account.isSignedIn)
        #expect(tokens.read() == "tok-1")

        server.on("GET", "/v1/me", .fail(.notConnectedToInternet))
        await account.refresh()
        #expect(account.isSignedIn)
        #expect(tokens.read() == "tok-1")
    }

    @Test func refreshWithoutATokenStaysQuiet() async {
        let account = makeAccount()
        await account.refresh()
        #expect(!account.isSignedIn)
        #expect(server.requests.isEmpty)
    }

    @Test func signingOutClearsEvenWhenTheServerFails() async throws {
        let account = makeAccount()
        try await signIn(account)
        server.on("POST", "/v1/auth/logout", .json(500, "{}"))
        await account.logout()
        #expect(server.calls.last == "POST /v1/auth/logout")
        #expect(server.requests.last?.authorization == "Bearer tok-1")
        #expect(!account.isSignedIn)
        #expect(tokens.read() == nil)
        #expect(account.blocked.isEmpty)
    }

    @Test func deletingTheAccountSendsThePasswordAndSignsOut() async throws {
        let account = makeAccount()
        try await signIn(account)
        server.on("DELETE", "/v1/me", .empty(204))
        try await account.deleteAccount(password: "correct horse")
        #expect(server.requests.last?.method == "DELETE")
        #expect(server.requests.last?.json == ["password": "correct horse"] as NSDictionary)
        #expect(!account.isSignedIn)
        #expect(tokens.read() == nil)
    }

    @Test func changingThePasswordSendsBoth() async throws {
        let account = makeAccount()
        try await signIn(account)
        server.on("POST", "/v1/auth/password", .empty(204))
        try await account.changePassword(current: "correct horse", new: "battery staple")
        #expect(server.calls.last == "POST /v1/auth/password")
        #expect(server.requests.last?.json == ["currentPassword": "correct horse", "newPassword": "battery staple"] as NSDictionary)
        #expect(account.isSignedIn)
    }

    // MARK: Calls

    @Test func signedOutCallsThatNeedYouSendNothing() async throws {
        let account = makeAccount()
        await account.pushStats(.empty)
        try await account.updateLook(.default)
        #expect(server.requests.isEmpty)
    }

    @Test func statsGoUpWhenSignedIn() async throws {
        let account = makeAccount()
        try await signIn(account)
        server.on("PUT", "/v1/me/stats", .empty(204))
        let stats = RemoteProfile.Stats(solved: 3, streak: 2, longestStreak: 5, best: .init(easy: 90, medium: nil, hard: nil),
                                        trophies: 4, stickers: 6)
        await account.pushStats(stats)
        let sent = try #require(server.requests.last)
        #expect("\(sent.method) \(sent.path)" == "PUT /v1/me/stats")
        #expect(sent.json?["solved"] as? Int == 3)
        #expect((sent.json?["best"] as? NSDictionary)?["easy"] as? Int == 90)
    }

    @Test func requestPathsMethodsAndHeaders() async throws {
        let account = makeAccount(tokens: MemoryTokenStore("tok-9"))
        let entry = #"{"rank":1,"username":"ada","avatar":{"sticker":"pencil","color":"ocean"},"tint":"ocean","seconds":151,"mistakes":0}"#
        server.on("GET", "/v1/leaderboards/2026-12-02/medium",
                  .json(200, #"{"date":"2026-12-02","difficulty":"medium","scope":"friends","total":1,"entries":[\#(entry)],"me":null}"#))
        server.on("GET", "/v1/users/ada.l_99", .json(200, #"{"profile":\#(Fixture.profile()),"relation":"friends"}"#))
        server.on("GET", "/v1/users", .json(200, #"{"users":[\#(Fixture.profile())]}"#))
        server.on("GET", "/v1/friends", .json(200, #"{"friends":[\#(Fixture.profile())],"incoming":[],"outgoing":[]}"#))
        server.on("POST", "/v1/friends/bob", .json(201, #"{"relation":"outgoing"}"#))
        server.on("DELETE", "/v1/friends/bob", .empty(204))
        server.on("POST", "/v1/blocks/bob", .empty(204))
        server.on("DELETE", "/v1/blocks/bob", .empty(204))
        server.on("POST", "/v1/reports", .json(202, "{}"))
        server.on("POST", "/v1/scores", .json(201, #"{"ranked":true,"rank":3,"total":40,"best":151}"#))

        let board = try await account.leaderboard(date: "2026-12-02", difficulty: "medium", friendsOnly: true, limit: 10)
        #expect(board.entries.map(\.username) == ["ada"])
        #expect(board.me == nil)
        _ = try await account.leaderboard(date: "2026-12-02", difficulty: "medium", friendsOnly: false)
        let page = try await account.player("ada.l_99")
        #expect(page.relation == .friends)
        #expect(try await account.search("Ad").map(\.username) == ["ada"])
        _ = try await account.search("é")
        #expect(try await account.search("").isEmpty)
        #expect(try await account.friends().friends.count == 1)
        #expect(try await account.addFriend("bob") == .outgoing)
        try await account.removeFriend("bob")
        try await account.block("bob")
        #expect(account.blocked == ["bob"])
        try await account.unblock("bob")
        #expect(account.blocked.isEmpty)
        try await account.report("bob", reason: String(repeating: "x", count: 600))
        let score = ScoreSubmission(date: "2026-12-02", difficulty: "medium", seconds: 402, mistakes: 1, hints: 0,
                                    grid: String(repeating: "1", count: 81), solvedOn: "2026-12-02")
        #expect(try await account.submit(score) == ScoreResult(ranked: true, rank: 3, total: 40, best: 151))

        let seen = server.requests
        #expect(seen.map { "\($0.method) \($0.path)" } == [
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
        ])
        #expect(seen.map(\.query) == [
            "scope=friends&limit=10", "scope=global&limit=50", nil, "q=ad", "q=%C3%A9",
            nil, nil, nil, nil, nil, nil, nil,
        ])
        #expect(seen.allSatisfy { $0.authorization == "Bearer tok-9" && $0.accept == "application/json" })
        // Only requests with a body say it is JSON.
        #expect(seen.filter { $0.contentType != nil }.map(\.path) == ["/v1/reports", "/v1/scores"])
        #expect((seen[10].json?["reason"] as? String)?.count == 500, "Reasons are cut to 500 characters")
        #expect(seen[10].json?["username"] as? String == "bob")
        #expect(seen[11].json == [
            "date": "2026-12-02", "difficulty": "medium", "seconds": 402, "mistakes": 1, "hints": 0,
            "grid": String(repeating: "1", count: 81), "solvedOn": "2026-12-02",
        ] as NSDictionary)
    }

    @Test func avatarUploadDeleteAndURL() async throws {
        let account = makeAccount()
        try await signIn(account)
        let uploadedProfile = #"{"username":"ada","avatar":{"sticker":"pencil","color":"tangerine","frame":"gold","imageVersion":"v123"},"title":null,"showcase":[],"tint":"tangerine","banner":"aurora","bio":"No hints"}"#
        let deletedProfile = #"{"username":"ada","avatar":{"sticker":"pencil","color":"tangerine","frame":"gold","imageVersion":null},"title":null,"showcase":[],"tint":"tangerine","banner":"aurora","bio":"No hints"}"#
        server.on("PUT", "/v1/me/avatar", .json(200, #"{"profile":\#(uploadedProfile)}"#))
        server.on("DELETE", "/v1/me/avatar", .json(200, #"{"profile":\#(deletedProfile)}"#))

        let jpeg = Data([0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10])
        let updated = try await account.uploadAvatar(jpeg)
        #expect(updated.avatar.imageVersion == "v123")
        #expect(updated.look.avatarFrame == .gold)
        #expect(updated.look.banner == .aurora)
        #expect(updated.look.bio == "No hints")
        #expect(account.avatarURL(username: "ada", version: "v123")?.absoluteString.hasSuffix("/v1/users/ada/avatar?v=v123") == true)
        #expect(account.avatarURL(username: "ada", version: nil) == nil)

        let cleared = try await account.deleteAvatar()
        #expect(cleared.avatar.imageVersion == nil)
    }
}

@Suite struct APIClientTests {
    private func client(_ server: StubServer, token: String? = nil) -> APIClient {
        APIClient(base: server.base, session: server.makeSession(), token: { token })
    }

    @Test(arguments: [URLError.Code.notConnectedToInternet, .networkConnectionLost, .timedOut, .cannotFindHost, .cannotConnectToHost])
    func transportFailuresReadAsOffline(_ code: URLError.Code) async {
        let server = StubServer()
        server.on("GET", "/v1/health", .fail(code))
        await #expect(throws: APIError.offline) {
            let _: Empty = try await client(server).send("GET", "health")
        }
    }

    @Test func otherTransportFailuresPassThrough() async {
        let server = StubServer()
        server.on("GET", "/v1/health", .fail(.badServerResponse))
        let error = await #expect(throws: URLError.self) {
            let _: Empty = try await client(server).send("GET", "health")
        }
        #expect(error?.code == .badServerResponse)
    }

    @Test func anErrorWithoutAnEnvelopeKeepsItsStatus() async {
        let server = StubServer()
        server.on("GET", "/v1/health", .json(502, "<html>bad gateway</html>"))
        let error = await #expect(throws: APIError.self) {
            let _: Empty = try await client(server).send("GET", "health")
        }
        #expect(error?.status == 502)
        #expect(error?.code == "http_502")
        #expect(error?.friendlyMessage.isEmpty == false)
    }

    @Test func noContentDecodesAsEmpty() async throws {
        let server = StubServer()
        server.on("POST", "/v1/auth/logout", .empty(204))
        let reply: Empty = try await client(server, token: "t").send("POST", "auth/logout")
        #expect(reply == Empty())
        #expect(server.requests.first?.authorization == "Bearer t")
        #expect(server.requests.first?.contentType == nil)
    }

    /// `String.pathSegment` escapes a segment and `send` uses the path as written, so `a b` leaves
    /// as `a%20b`, not `a%2520b`. A `/` in a segment stays inside it, and the query survives.
    @Test func pathSegmentsAreEscapedOnce() async throws {
        let server = StubServer()
        server.on("GET", "/v1/users/a%20b", .json(200, #"{"users":[]}"#))
        server.on("GET", "/v1/users/a%2Fb", .json(200, #"{"users":[]}"#))
        server.on("GET", "/v1/leaderboards/2026-12-02/hard", .json(200, #"{"users":[]}"#))
        let _: Empty = try await client(server).send("GET", "users/\("a b".pathSegment)")
        let _: Empty = try await client(server).send("GET", "/users/\("a/b".pathSegment)")
        let _: Empty = try await client(server).send("GET", "leaderboards/2026-12-02/hard?scope=friends&limit=5")
        #expect(server.requests.map(\.path) == ["/v1/users/a%20b", "/v1/users/a%2Fb", "/v1/leaderboards/2026-12-02/hard"])
        #expect(server.requests.last?.query == "scope=friends&limit=5")
    }

    @Test func friendlyMessagesForKnownCodes() {
        #expect(APIError(status: 409, code: "username_taken", message: "x").friendlyMessage == "That username is taken.")
        #expect(APIError(status: 429, code: "rate_limited", message: "x").friendlyMessage.contains("Wait a minute"))
        #expect(APIError.offline.friendlyMessage == APIError.offline.message)
        #expect(APIError(status: 400, code: "something_new", message: "").friendlyMessage == "Something went wrong.")
        #expect(APIError(status: 400, code: "something_new", message: "Exact words").friendlyMessage == "Exact words")
    }
}

@Suite struct ModelTests {
    @Test func theDocumentedProfileDecodes() throws {
        let profile = try JSONDecoder().decode(RemoteProfile.self, from: Data(Fixture.profile().utf8))
        #expect(profile.username == "ada")
        #expect(profile.id == "ada")
        #expect(profile.title == "purist")
        #expect(profile.stats?.best == .init(easy: 151, medium: 402, hard: nil))
        #expect(profile.joined == "2026-12-02")
    }

    @Test func aRemoteLookFallsBackForUnknownIds() throws {
        let json = #"{"username":"bo","avatar":{"sticker":"from-the-future","color":"chartreuse"},"title":null,"showcase":["crown","nope"],"tint":"ocean"}"#
        let profile = try JSONDecoder().decode(RemoteProfile.self, from: Data(json.utf8))
        #expect(profile.stats == nil)
        #expect(profile.look == ProfileLook(avatarSticker: "pencil", avatarColor: .tangerine, title: nil, showcase: ["crown"]))
    }

    @Test func relationsMatchTheContract() throws {
        for raw in ["self", "friends", "outgoing", "incoming", "blocked", "none"] {
            #expect(Relation(rawValue: raw) != nil, "\(raw)")
        }
    }
}

@MainActor
@Suite struct UsernameRuleTests {
    @Test(arguments: ["ada", "Ada", "a.d_a9", "abc", "abcdefghijklmnopqrst", "a.b", "___"])
    func accepted(_ name: String) {
        #expect(Account.usernameProblem(name) == nil)
    }

    @Test(arguments: ["", "ab", "abcdefghijklmnopqrstu"])
    func lengthIsThreeToTwenty(_ name: String) {
        #expect(Account.usernameProblem(name) == "3–20 characters")
    }

    @Test(arguments: ["a b", "ad@m", "émile", "ada-lovelace", "ада", "a😀b", "١٢٣"])
    func onlyLettersDigitsUnderscoreAndDot(_ name: String) {
        #expect(Account.usernameProblem(name) == "Letters, numbers, _ and . only")
    }

    @Test(arguments: [".ada", "ada.", "...", ".a."])
    func noDotAtEitherEnd(_ name: String) {
        #expect(Account.usernameProblem(name) == "Can’t start or end with .")
    }
}

@MainActor
@Suite(.serialized) struct StatsAndPendingQueueTests {
    private func makeSubmission(date: String = "2026-12-02", difficulty: String = "easy", seconds: Int = 180, mistakes: Int = 0, hints: Int = 0) -> ScoreSubmission {
        ScoreSubmission(date: date, difficulty: difficulty, seconds: seconds, mistakes: mistakes, hints: hints, grid: String(repeating: "1", count: 81), solvedOn: date)
    }

    @Test func shouldPushStatsGuardsAgainstEmptyFreshInstallOverwritingRemote() {
        let remoteWithSolves = RemoteProfile.Stats(solved: 15, streak: 3, longestStreak: 7, best: .init(easy: 120, medium: nil, hard: nil), trophies: 2, stickers: 4)
        // Fresh device with 0 solves must NOT overwrite existing remote stats.
        #expect(!Account.shouldPushStats(local: .empty, remote: remoteWithSolves))
        // Fresh account (remote solved == 0) CAN push empty stats.
        #expect(Account.shouldPushStats(local: .empty, remote: .empty))
        // Device with >= 1 solve CAN push even if streak expired to 0.
        let expired = RemoteProfile.Stats(solved: 1, streak: 0, longestStreak: 1, best: .init(easy: 180, medium: nil, hard: nil), trophies: 1, stickers: 1)
        #expect(Account.shouldPushStats(local: expired, remote: remoteWithSolves))
    }

    @Test func pushStatsUpdatesLocalCachedProfileImmediately() async {
        let stub = StubServer()
        let tokens = MemoryTokenStore("tok")
        let account = Account(tokens: tokens, base: stub.base, session: stub.makeSession())
        stub.on("GET", "/v1/me", .json(200, #"{"profile":\#(Fixture.profile()),"blocked":[]}"#))
        await account.refresh()
        #expect(account.profile?.stats?.solved == 42)

        stub.on("PUT", "/v1/me/stats", .empty(204))
        let updated = RemoteProfile.Stats(solved: 43, streak: 7, longestStreak: 11, best: .init(easy: 150, medium: 402, hard: nil), trophies: 9, stickers: 7)
        let ok = await account.pushStats(updated)
        #expect(ok)
        #expect(account.profile?.stats == updated)
    }

    @Test func pendingScoreQueueDedupesPrunesAndRetriesTransientFailures() async {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("quod-pending-\(UUID())")
        let queue = PendingScoreQueue(root: root)

        let slower = makeSubmission(date: "2026-12-02", difficulty: "easy", seconds: 250)
        let faster = makeSubmission(date: "2026-12-02", difficulty: "easy", seconds: 140)
        let old = makeSubmission(date: "2026-11-20", difficulty: "medium", seconds: 300)
        queue.enqueue(slower)
        queue.enqueue(faster)
        queue.enqueue(old)
        #expect(queue.items.count == 2)
        #expect(queue.items.first(where: { $0.date == "2026-12-02" })?.seconds == 140)

        // Reload from disk verifies persistence.
        let reloaded = PendingScoreQueue(root: root)
        #expect(reloaded.items.count == 2)

        // Transient 500 keeps score queued; old score (>2 days) gets pruned.
        let stub = StubServer()
        let tokens = MemoryTokenStore("tok")
        let account = Account(tokens: tokens, base: stub.base, session: stub.makeSession())
        stub.on("GET", "/v1/me", .json(200, #"{"profile":\#(Fixture.profile()),"blocked":[]}"#))
        await account.refresh()

        stub.on("POST", "/v1/scores", .error(500, "internal", "Down"))
        let sentWhileDown = await reloaded.flush(using: account, today: Day(year: 2026, month: 12, day: 2))
        #expect(sentWhileDown == 0)
        #expect(reloaded.items.count == 1)
        #expect(reloaded.items[0].date == "2026-12-02")

        // Next attempt succeeds and clears the queue.
        stub.on("POST", "/v1/scores", .json(201, #"{"ranked":true,"rank":1,"total":1,"best":140}"#))
        let sentAfterRecovery = await reloaded.flush(using: account, today: Day(year: 2026, month: 12, day: 2))
        #expect(sentAfterRecovery == 1)
        #expect(reloaded.items.isEmpty)

        // Permanent 422 drops the bad submission so it never loops.
        reloaded.enqueue(makeSubmission(date: "2026-12-02", difficulty: "hard", seconds: 99))
        stub.on("POST", "/v1/scores", .error(422, "invalid_solution", "Wrong grid"))
        let sentBad = await reloaded.flush(using: account, today: Day(year: 2026, month: 12, day: 2))
        #expect(sentBad == 0)
        #expect(reloaded.items.isEmpty)
    }
}
