import Foundation

/// A day's worldwide board as anyone can see it, signed in or not: no friends scope and no `me`.
/// Mirrors `GET /v1/public/leaderboards/:date/:difficulty` (`getPublicBoard` in server/src/routes/leaderboards.ts).
public struct PublicLeaderboard: Codable, Equatable, Sendable {
    public var date: String
    public var difficulty: String
    public var total: Int
    public var entries: [LeaderboardEntry]

    public init(date: String, difficulty: String, total: Int, entries: [LeaderboardEntry]) {
        self.date = date
        self.difficulty = difficulty
        self.total = total
        self.entries = entries
    }
}

public extension APIClient {
    /// The public board for a day and level. Needs no account.
    func publicLeaderboard(date: String, difficulty: String, limit: Int = 50) async throws -> PublicLeaderboard {
        try await send("GET", "public/leaderboards/\(date.pathSegment)/\(difficulty.pathSegment)?limit=\(limit)")
    }
}
