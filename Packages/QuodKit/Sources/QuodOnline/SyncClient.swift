import Foundation

/// One finished puzzle as `/me/records` and `/me/sync` carry it (docs/API.md "Sync").
public struct SyncRecord: Codable, Equatable, Sendable {
    /// The puzzle id, `daily:2026-12-02:medium` or `practice:hard:14`.
    public var id: String
    public var seconds: Double
    public var mistakes: Int
    public var hints: Int
    public var usedNotes: Bool
    /// The player's local day, `YYYY-MM-DD`.
    public var solvedOn: String
    /// Milliseconds since 1970. For one puzzle, the earliest finish is the one kept.
    public var finishedAt: Int64
    public var style: String
    public var appearance: String

    public init(id: String, seconds: Double, mistakes: Int, hints: Int, usedNotes: Bool, solvedOn: String,
                finishedAt: Int64, style: String, appearance: String) {
        self.id = id; self.seconds = seconds; self.mistakes = mistakes; self.hints = hints
        self.usedNotes = usedNotes; self.solvedOn = solvedOn; self.finishedAt = finishedAt
        self.style = style; self.appearance = appearance
    }
}

/// A game as the server last saw it: a state, or a tombstone for a game finished or abandoned.
public struct SyncGame<State: Decodable & Sendable>: Decodable, Sendable {
    public var id: String
    /// Nil for a tombstone, and for a state this version of the app cannot read.
    public var state: State?
    public var deleted: Bool
    /// The server's change stamp for this write.
    public var updatedAt: Int64

    public init(id: String, state: State?, deleted: Bool, updatedAt: Int64) {
        self.id = id; self.state = state; self.deleted = deleted; self.updatedAt = updatedAt
    }

    enum CodingKeys: String, CodingKey { case id, state, deleted, updatedAt }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        deleted = try c.decode(Bool.self, forKey: .deleted)
        updatedAt = try c.decode(Int64.self, forKey: .updatedAt)
        // A state from a newer app that this one cannot read is skipped, not fatal to the page.
        state = deleted ? nil : try? c.decodeIfPresent(State.self, forKey: .state)
    }
}

/// What changed on the server since a cursor.
public struct SyncPage<State: Decodable & Sendable>: Decodable, Sendable {
    /// Send this back as `since` next time.
    public var cursor: Int64
    /// Everything the server holds, not only the changes: upload whatever it lacks.
    public var full: Bool
    public var games: [SyncGame<State>]
    public var records: [SyncRecord]

    public init(cursor: Int64, full: Bool, games: [SyncGame<State>], records: [SyncRecord]) {
        self.cursor = cursor; self.full = full; self.games = games; self.records = records
    }

    enum CodingKeys: String, CodingKey { case cursor, full, games, records }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        cursor = try c.decode(Int64.self, forKey: .cursor)
        full = try c.decodeIfPresent(Bool.self, forKey: .full) ?? false
        // One entry this app cannot read costs that entry, not the whole sync.
        games = try c.decode([Skippable<SyncGame<State>>].self, forKey: .games).compactMap(\.value)
        records = try c.decode([Skippable<SyncRecord>].self, forKey: .records).compactMap(\.value)
    }
}

private struct Skippable<Wrapped: Decodable>: Decodable {
    let value: Wrapped?
    init(from decoder: Decoder) throws { value = try? Wrapped(from: decoder) }
}

private struct GameUpload<State: Encodable & Sendable>: Encodable, Sendable {
    var state: State
    var base: Int64?

    enum CodingKeys: String, CodingKey { case state, base }

    /// `base` goes as null, not left out, when this device has seen no copy.
    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(state, forKey: .state)
        try c.encode(base, forKey: .base)
    }
}
private struct GameStamp: Decodable { var id: String; var updatedAt: Int64 }
private struct RecordsUpload: Encodable, Sendable { var records: [SyncRecord] }

/// The four sync calls. Callers check `isSignedIn`; signed out, the server answers `unauthorized`.
public extension Account {
    /// Everything changed since `cursor`; nil asks for everything.
    func syncChanges<State: Decodable & Sendable>(since cursor: Int64?, as: State.Type = State.self) async throws -> SyncPage<State> {
        try await client.send("GET", cursor.map { "me/sync?since=\($0)" } ?? "me/sync")
    }

    /// Store a game in progress over the server copy stamped `base`, the latest this device has
    /// seen (nil: none). Returns the new stamp; throws `conflict` if the server holds another copy.
    @discardableResult
    func uploadGame<State: Encodable & Sendable>(_ id: String, state: State, base: Int64?) async throws -> Int64 {
        let stamp: GameStamp = try await client.send("PUT", "me/games/\(id.pathSegment)", body: GameUpload(state: state, base: base))
        return stamp.updatedAt
    }

    /// Leave a tombstone, so the game goes from your other devices too. Returns its stamp.
    @discardableResult
    func deleteGame(_ id: String) async throws -> Int64 {
        let stamp: GameStamp = try await client.send("DELETE", "me/games/\(id.pathSegment)")
        return stamp.updatedAt
    }

    /// Add finished solves, at most 50 at a time; the server keeps the earliest of each puzzle.
    func uploadRecords(_ records: [SyncRecord]) async throws {
        _ = try await client.send("POST", "me/records", body: RecordsUpload(records: records), as: Empty.self)
    }
}
