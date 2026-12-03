import Foundation
import Testing
import QuodCore
@testable import QuodOnline

/// The board a signed-out player sees on the Friends tab.
@Suite struct PublicLeaderboardTests {
    let server = StubServer()

    private var client: APIClient { APIClient(base: server.base, session: server.makeSession()) }

    @Test func readsTheBoardWithoutAnAccount() async throws {
        let ada = #"{"rank":1,"username":"ada","avatar":{"sticker":"pencil","color":"ocean","frame":"ring","imageVersion":null},"title":"purist","tint":"ocean","seconds":151,"mistakes":0}"#
        let bob = #"{"rank":2,"username":"bob","avatar":{"sticker":"star","color":"rose"},"title":null,"tint":"rose","seconds":190,"mistakes":2}"#
        server.on("GET", "/v1/public/leaderboards/2026-12-02/hard",
                  .json(200, #"{"date":"2026-12-02","difficulty":"hard","total":7,"entries":[\#(ada),\#(bob)]}"#))

        let board = try await client.publicLeaderboard(date: "2026-12-02", difficulty: "hard")

        #expect(board.date == "2026-12-02")
        #expect(board.difficulty == "hard")
        #expect(board.total == 7, "The total counts everyone, not only the entries sent")
        #expect(board.entries.map(\.username) == ["ada", "bob"])
        #expect(board.entries.map(\.rank) == [1, 2])
        #expect(board.entries[1].mistakes == 2)
        #expect(board.entries[0].avatar.frame == "ring")

        let seen = try #require(server.requests.first)
        #expect(server.calls == ["GET /v1/public/leaderboards/2026-12-02/hard"])
        #expect(seen.query == "limit=50")
        #expect(seen.authorization == nil, "Signed out, nothing identifies the reader")
        #expect(seen.accept == "application/json")
    }

    @Test func anEmptyBoardDecodes() async throws {
        server.on("GET", "/v1/public/leaderboards/2026-12-03/easy",
                  .json(200, #"{"date":"2026-12-03","difficulty":"easy","total":0,"entries":[]}"#))

        let board = try await client.publicLeaderboard(date: "2026-12-03", difficulty: "easy", limit: 10)

        #expect(board == PublicLeaderboard(date: "2026-12-03", difficulty: "easy", total: 0, entries: []))
        #expect(server.requests.first?.query == "limit=10")
    }

    @Test func offlineIsTheFriendlyOfflineError() async {
        server.on("GET", "/v1/public/leaderboards/2026-12-03/medium", .fail(.notConnectedToInternet))

        await #expect(throws: APIError.offline) {
            _ = try await client.publicLeaderboard(date: "2026-12-03", difficulty: "medium")
        }
    }

    @Test func aServerErrorKeepsItsCode() async {
        server.on("GET", "/v1/public/leaderboards/nonsense/medium", .error(400, "bad_request", "Dates look like 2026-12-02 or today."))

        await #expect(throws: APIError(status: 400, code: "bad_request", message: "Dates look like 2026-12-02 or today.")) {
            _ = try await client.publicLeaderboard(date: "nonsense", difficulty: "medium")
        }
    }
}
