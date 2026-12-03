import Foundation
import Testing
import QuodCore
@testable import QuodOnline

/// The four sync calls against a stub of docs/API.md "Sync".
@MainActor
@Suite struct SyncClientTests {
    /// Stands in for the app's saved game, which QuodOnline never sees.
    struct State: Codable, Equatable, Sendable {
        var id: String
        var values: [Int]
    }

    let server = StubServer()

    private func makeAccount() -> Account {
        Account(tokens: MemoryTokenStore("tok-sync"), base: server.base, session: server.makeSession())
    }

    private let recordJSON = #"""
    {"id":"daily:2026-12-02:medium","seconds":402,"mistakes":1,"hints":0,"usedNotes":true,"solvedOn":"2026-12-02",
     "finishedAt":1764676800000,"style":"clean","appearance":"dark"}
    """#

    private var record: SyncRecord {
        SyncRecord(id: "daily:2026-12-02:medium", seconds: 402, mistakes: 1, hints: 0, usedNotes: true,
                   solvedOn: "2026-12-02", finishedAt: 1_764_676_800_000, style: "clean", appearance: "dark")
    }

    @Test func pullingWithoutACursorAsksForEverything() async throws {
        server.on("GET", "/v1/me/sync", .json(200, #"""
        {"cursor":1764676800123,"full":true,
         "games":[{"id":"practice:hard:14","state":{"id":"practice:hard:14","values":[1,2]},"deleted":false,"updatedAt":1764676800001},
                  {"id":"daily:2026-12-01:easy","state":null,"deleted":true,"updatedAt":1764676800002}],
         "records":[\#(recordJSON)]}
        """#))
        let page = try await makeAccount().syncChanges(since: nil, as: State.self)

        let sent = try #require(server.requests.last)
        #expect("\(sent.method) \(sent.path)" == "GET /v1/me/sync")
        #expect(sent.query == nil)
        #expect(sent.authorization == "Bearer tok-sync")
        #expect(page.cursor == 1_764_676_800_123)
        #expect(page.full)
        #expect(page.games.map(\.id) == ["practice:hard:14", "daily:2026-12-01:easy"])
        #expect(page.games[0].state == State(id: "practice:hard:14", values: [1, 2]))
        #expect(page.games[0].updatedAt == 1_764_676_800_001)
        #expect(page.games[1].deleted)
        #expect(page.games[1].state == nil)
        #expect(page.records == [record])
    }

    @Test func pullingWithACursorSendsItAsSince() async throws {
        server.on("GET", "/v1/me/sync", .json(200, #"{"cursor":42,"full":false,"games":[],"records":[]}"#))
        let page = try await makeAccount().syncChanges(since: 41, as: State.self)
        #expect(server.requests.last?.query == "since=41")
        #expect(page.cursor == 42)
        #expect(!page.full)
    }

    @Test func entriesThisAppCannotReadAreSkippedNotFatal() async throws {
        server.on("GET", "/v1/me/sync", .json(200, #"""
        {"cursor":9,
         "games":[{"id":"practice:easy:1","state":{"shape":"from the future"},"deleted":false,"updatedAt":3},
                  {"id":"practice:easy:2","deleted":"maybe","updatedAt":4},
                  {"id":"practice:easy:3","state":{"id":"practice:easy:3","values":[]},"deleted":false,"updatedAt":5}],
         "records":[{"id":"practice:easy:1"},\#(recordJSON)]}
        """#))
        let page = try await makeAccount().syncChanges(since: 1, as: State.self)
        #expect(!page.full, "A missing full means an incremental answer")
        #expect(page.games.map(\.id) == ["practice:easy:1", "practice:easy:3"])
        #expect(page.games[0].state == nil, "Unreadable state: the entry stays, so the app can keep its own copy")
        #expect(!page.games[0].deleted)
        #expect(page.records == [record])
    }

    @Test func uploadingAGameSendsItsStateAndBaseAndReturnsTheServerStamp() async throws {
        server.on("PUT", "/v1/me/games/daily:2026-12-02:medium",
                  .json(200, #"{"id":"daily:2026-12-02:medium","updatedAt":1764676800999}"#))
        let account = makeAccount()
        let stamp = try await account.uploadGame("daily:2026-12-02:medium",
                                                 state: State(id: "daily:2026-12-02:medium", values: [0, 5]), base: 1_764_676_800_500)
        let sent = try #require(server.requests.last)
        #expect("\(sent.method) \(sent.path)" == "PUT /v1/me/games/daily:2026-12-02:medium")
        #expect(sent.contentType == "application/json")
        #expect(sent.json == ["state": ["id": "daily:2026-12-02:medium", "values": [0, 5]], "base": 1_764_676_800_500] as NSDictionary)
        #expect(stamp == 1_764_676_800_999)

        // A device that has seen no copy says so with null, not by leaving base out.
        _ = try await account.uploadGame("daily:2026-12-02:medium", state: State(id: "daily:2026-12-02:medium", values: []), base: nil)
        #expect(server.requests.last?.json?["base"] is NSNull)
    }

    @Test func deletingAGameLeavesATombstone() async throws {
        server.on("DELETE", "/v1/me/games/practice:medium:3", .json(200, #"{"id":"practice:medium:3","updatedAt":77}"#))
        let stamp = try await makeAccount().deleteGame("practice:medium:3")
        #expect(server.calls == ["DELETE /v1/me/games/practice:medium:3"])
        #expect(server.requests.last?.body == nil || server.requests.last?.body?.isEmpty == true)
        #expect(stamp == 77)
    }

    @Test func uploadingRecordsSendsTheWireShape() async throws {
        server.on("POST", "/v1/me/records", .empty(204))
        try await makeAccount().uploadRecords([record])
        let sent = try #require(server.requests.last)
        #expect("\(sent.method) \(sent.path)" == "POST /v1/me/records")
        #expect(sent.json == ["records": [[
            "id": "daily:2026-12-02:medium", "seconds": 402, "mistakes": 1, "hints": 0, "usedNotes": true,
            "solvedOn": "2026-12-02", "finishedAt": 1_764_676_800_000, "style": "clean", "appearance": "dark",
        ]]] as NSDictionary)
    }

    @Test func failuresComeBackAsAPIErrors() async throws {
        let account = makeAccount()
        server.on("PUT", "/v1/me/games/practice:easy:1", .error(400, "bad_request"))
        await #expect(throws: APIError(status: 400, code: "bad_request", message: "Server says no.")) {
            try await account.uploadGame("practice:easy:1", state: State(id: "practice:easy:1", values: []), base: nil)
        }
        server.on("POST", "/v1/me/records", .error(429, "rate_limited"))
        await #expect(throws: APIError(status: 429, code: "rate_limited", message: "Server says no.")) {
            try await account.uploadRecords([record])
        }
        server.on("GET", "/v1/me/sync", .fail(.notConnectedToInternet))
        await #expect(throws: APIError.offline) {
            _ = try await account.syncChanges(since: nil, as: State.self)
        }
    }
}
