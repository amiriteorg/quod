import Foundation
import QuodCore
import QuodOnline
import SudokuEngine

/// What this device knows about syncing with an account, kept in its own small file
/// (`sudoku/sync.json`) beside the games and records it describes.
public struct SyncLedger: Codable, Equatable, Sendable {
    /// The account these stamps belong to. Nil until the device first syncs.
    public var account: String?
    /// Sent as `since` on the next pull. Nil until the first pull for `account` succeeds.
    public var cursor: Int64?
    /// Per game: the server stamp of the latest copy (or tombstone) this device sent or received.
    /// Each upload names it as its `base`, so it never lands over a copy this device has not seen.
    public var synced: [String: Int64] = [:]
    /// Per game: the board of that copy, the common ancestor when both devices have moved since.
    public var boards: [String: SyncedBoard] = [:]
    /// Games changed here since they were last synced.
    public var dirty: Set<String> = []
    /// Games finished or abandoned here whose tombstone has not reached the server, and when.
    public var removed: [String: Date] = [:]
    /// Solves the server has not got yet.
    public var unsent: Set<String> = []

    public init(account: String? = nil) {
        self.account = account
    }

    enum CodingKeys: String, CodingKey { case account, cursor, synced, boards, dirty, removed, unsent }

    /// Every field but the account may be missing, as in a ledger written by an earlier version.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        account = try c.decodeIfPresent(String.self, forKey: .account)
        cursor = try c.decodeIfPresent(Int64.self, forKey: .cursor)
        synced = try c.decodeIfPresent([String: Int64].self, forKey: .synced) ?? [:]
        boards = try c.decodeIfPresent([String: SyncedBoard].self, forKey: .boards) ?? [:]
        dirty = try c.decodeIfPresent(Set<String>.self, forKey: .dirty) ?? []
        removed = try c.decodeIfPresent([String: Date].self, forKey: .removed) ?? [:]
        unsent = try c.decodeIfPresent(Set<String>.self, forKey: .unsent) ?? []
    }
}

/// The digits and notes of a game: what a three-way merge compares cell by cell.
public struct SyncedBoard: Codable, Equatable, Sendable {
    public var values: [Int]
    public var notes: [UInt16]

    public init(values: [Int], notes: [UInt16]) {
        self.values = values
        self.notes = notes
    }

    public init(_ game: SavedGame) {
        self.init(values: game.values, notes: game.notes)
    }
}

public extension PuzzleSeed {
    /// The kind and level of a puzzle id, or nil unless `id(kind, difficulty)` gives back exactly it.
    static func parse(_ id: String) -> (kind: PuzzleKind, difficulty: Difficulty)? {
        let parts = id.split(separator: ":", omittingEmptySubsequences: false).map(String.init)
        guard parts.count == 3 else { return nil }
        let parsed: (PuzzleKind, Difficulty)?
        switch parts[0] {
        case "daily":
            parsed = Day(parts[1]).filter(\.isOnTheCalendar).flatMap { day in Difficulty(rawValue: parts[2]).map { (.daily(day), $0) } }
        case "practice":
            parsed = Difficulty(rawValue: parts[1]).flatMap { level in Int(parts[2]).filter { $0 >= 1 }.map { (.practice($0), level) } }
        default:
            parsed = nil
        }
        guard let (kind, difficulty) = parsed, Self.id(kind, difficulty) == id else { return nil }
        return (kind, difficulty)
    }
}

private extension Day {
    /// A date that exists: `Day("2026-13-02")` parses, but no calendar has that day.
    var isOnTheCalendar: Bool {
        var gregorian = Calendar(identifier: .gregorian)
        gregorian.timeZone = TimeZone(identifier: "UTC")!
        return (1...12).contains(month) && Day(date(calendar: gregorian), calendar: gregorian) == self
    }
}

private extension Optional {
    func filter(_ keep: (Wrapped) -> Bool) -> Wrapped? {
        flatMap { keep($0) ? $0 : nil }
    }
}

extension Date {
    /// Milliseconds since 1970, as the sync API counts time.
    var syncMilliseconds: Int64 { Int64((timeIntervalSince1970 * 1000).rounded()) }

    init(syncMilliseconds ms: Int64) { self.init(timeIntervalSince1970: Double(ms) / 1000) }
}

public extension SolveRecord {
    /// The record as the sync API carries it.
    var syncRecord: SyncRecord {
        SyncRecord(id: id, seconds: seconds, mistakes: mistakes, hints: hints, usedNotes: usedNotes,
                   solvedOn: solvedOn.key, finishedAt: finishedAt.syncMilliseconds,
                   style: style.rawValue, appearance: appearance.rawValue)
    }

    /// A record from the server, or nil when its id or day does not parse. A look this version
    /// does not know falls back to the default one.
    init?(_ sync: SyncRecord) {
        guard let (kind, difficulty) = PuzzleSeed.parse(sync.id), let day = Day(sync.solvedOn),
              sync.seconds.isFinite, sync.seconds >= 0 else { return nil }
        self.init(id: sync.id, kind: kind, difficulty: difficulty, seconds: sync.seconds,
                  mistakes: max(0, sync.mistakes), hints: max(0, sync.hints), usedNotes: sync.usedNotes,
                  solvedOn: day, finishedAt: Date(syncMilliseconds: sync.finishedAt),
                  style: BoardStyle(rawValue: sync.style) ?? .clean,
                  appearance: Appearance(rawValue: sync.appearance) ?? .system)
    }
}

extension SavedGame {
    /// The copy another device receives: no undo history or solve log, which stay where they were made.
    var syncCopy: SavedGame {
        var copy = self
        copy.history = []
        copy.log = nil
        return copy
    }

    /// Safe to put in play: 81 cells everywhere the board reads.
    var isWellFormed: Bool {
        [givens.count, solution.count, values.count, notes.count].allSatisfy { $0 == 81 }
            && (autoNotesHidden?.count ?? 81) == 81
            && PuzzleSeed.parse(id).map { $0.kind == kind && $0.difficulty == difficulty } == true
    }
}

/// How the server's changes fold into this device's games and solves. Pure, so every rule has a test.
///
/// - **Solves:** union by id; for one puzzle the earliest `finishedAt` wins, the first solve, as
///   `SudokuStore.finish` keeps it on a replay. Compared in whole milliseconds, the API's unit.
/// - **Games:** a remote copy no newer than the one this device last synced leaves the local one
///   alone. A newer one is merged cell by cell against the board both last shared (an empty
///   board if this device never synced the game): a cell changed on one side only takes that
///   side's digit and notes; one changed on both takes the open board's, or else the board
///   further along (the remote one on a tie). The clock, mistakes and hints take the larger of
///   the two. A moved clock alone never outweighs moves made elsewhere. The merge rebases on the
///   remote stamp, and goes up only if its board differs from the remote one.
/// - **Tombstones** remove the local game, unless it has unsynced changes made after the server
///   stamped the tombstone (by this device's clock); then the local copy stays and is pushed.
/// - **Finished elsewhere:** a game whose puzzle gains a solve in the merge is dropped, and a
///   live server copy of a solved puzzle gets a tombstone. A game whose puzzle was already solved
///   here is a replay: it stays on this device and is never synced.
/// - **Open games** (a live play screen) are never yanked: they are not dropped, nothing on them
///   is lost, and a play screen takes a merged board only when the merge brought in a change.
/// - **Full answers** (first sync, or a cursor the server could not vouch for) list everything
///   the server has, so anything here it lacks is uploaded: games marked dirty, solves unsent.
public enum ProgressMerge {
    public struct Local: Sendable {
        public var games: [String: SavedGame]
        public var records: [SolveRecord]
        public var ledger: SyncLedger
        /// Games with a live play screen.
        public var open: Set<String>

        public init(games: [String: SavedGame], records: [SolveRecord], ledger: SyncLedger, open: Set<String> = []) {
            self.games = games; self.records = records; self.ledger = ledger; self.open = open
        }
    }

    public struct Outcome: Sendable {
        public var games: [String: SavedGame]
        public var records: [SolveRecord]
        public var ledger: SyncLedger
        /// Open games whose play screen should take the newer remote copy now in `games`.
        public var adopted: [String] = []
        public var gamesChanged = false
        public var recordsChanged = false
    }

    public static func apply(_ page: SyncPage<SavedGame>, to local: Local) -> Outcome {
        var out = Outcome(games: local.games, records: local.records, ledger: local.ledger)
        let solvedBefore = Set(local.records.map(\.id))
        mergeRecords(page, into: &out)
        let solved = Set(out.records.map(\.id))
        let newlySolved = solved.subtracting(solvedBefore)

        var seen: Set<String> = []
        for remote in page.games {
            seen.insert(remote.id)
            if solved.contains(remote.id) {
                finishedElsewhere(remote, newly: newlySolved.contains(remote.id), open: local.open, into: &out)
            } else if remote.deleted {
                applyTombstone(remote, open: local.open, into: &out)
            } else if let state = remote.state, state.id == remote.id, state.isWellFormed {
                applyCopy(state.syncCopy, stamp: remote.updatedAt, open: local.open, into: &out)
            } else if remote.updatedAt > out.ledger.synced[remote.id] ?? Int64.min {
                // An unreadable copy (from a newer version, say) leaves the local one as it is, and
                // stays on the server: this device does not push over a copy it cannot merge.
                out.ledger.dirty.remove(remote.id)
            }
        }

        // Solved elsewhere, with no word on the game itself in this page.
        for id in newlySolved where !seen.contains(id) && out.games[id] != nil && !local.open.contains(id) {
            if out.ledger.synced[id] != nil { out.ledger.removed[id] = out.ledger.removed[id] ?? Date() }
            drop(id, into: &out)
        }

        if page.full {
            let held = Set(page.records.map(\.id))
            out.ledger.unsent.formUnion(solved.subtracting(held))
            out.ledger.dirty.formUnion(out.games.keys.filter { !seen.contains($0) })
        }
        // Replays stay here; tombstones for games that came back to life are moot.
        out.ledger.dirty.subtract(solved)
        out.ledger.dirty.formIntersection(out.games.keys)
        out.ledger.cursor = page.cursor
        return out
    }

    private static func mergeRecords(_ page: SyncPage<SavedGame>, into out: inout Outcome) {
        var index = Dictionary(out.records.enumerated().map { ($1.id, $0) }, uniquingKeysWith: { first, _ in first })
        for remote in page.records.compactMap(SolveRecord.init) {
            guard let at = index[remote.id] else {
                index[remote.id] = out.records.count
                out.records.append(remote)
                out.ledger.unsent.remove(remote.id)
                out.recordsChanged = true
                continue
            }
            let mine = out.records[at].finishedAt.syncMilliseconds, theirs = remote.finishedAt.syncMilliseconds
            if theirs < mine {
                out.records[at] = remote
                out.ledger.unsent.remove(remote.id)
                out.recordsChanged = true
            } else if theirs > mine {
                // Ours came first: the server keeps the earliest, so send it.
                out.ledger.unsent.insert(remote.id)
            }
        }
        if out.recordsChanged { out.records.sort { $0.finishedAt < $1.finishedAt } }
    }

    private static func finishedElsewhere(_ remote: SyncGame<SavedGame>, newly: Bool, open: Set<String>, into out: inout Outcome) {
        let id = remote.id
        if remote.deleted {
            out.ledger.removed[id] = nil
        } else {
            // A live copy of a solved puzzle on the server is stale: tombstone it.
            out.ledger.removed[id] = out.ledger.removed[id] ?? Date()
        }
        if newly, out.games[id] != nil, !open.contains(id) { drop(id, into: &out) }
    }

    private static func applyTombstone(_ remote: SyncGame<SavedGame>, open: Set<String>, into out: inout Outcome) {
        let id = remote.id
        out.ledger.removed[id] = nil
        // The tombstone is the server's copy now: a later upload of this game names it.
        out.ledger.synced[id] = remote.updatedAt
        out.ledger.boards[id] = nil
        guard let local = out.games[id] else { return }
        let changedSince = out.ledger.dirty.contains(id) && local.updatedAt > Date(syncMilliseconds: remote.updatedAt)
        if open.contains(id) || changedSince {
            // Kept, and pushed when it next changes (or now, if it already has).
            return
        }
        drop(id, into: &out)
    }

    private static func applyCopy(_ remote: SavedGame, stamp: Int64, open: Set<String>, into out: inout Outcome) {
        let id = remote.id
        let known = out.ledger.synced[id] ?? Int64.min
        guard stamp > known else { return }
        // The board both devices last shared, read before this copy becomes the shared one.
        let shared = out.ledger.boards[id]
        out.ledger.synced[id] = stamp
        out.ledger.boards[id] = SyncedBoard(remote)
        out.gamesChanged = true
        guard out.ledger.removed[id] == nil, let local = out.games[id], local.isWellFormed else {
            // New here, or finished or abandoned here and changed elsewhere since (or unreadable
            // here): the remote copy.
            out.ledger.removed[id] = nil
            out.games[id] = remote
            out.ledger.dirty.remove(id)
            return
        }
        let merged = merge(local, remote, shared: shared, preferLocal: open.contains(id) || filled(local) > filled(remote))
        out.games[id] = merged
        if SyncedBoard(merged) == SyncedBoard(remote) {
            out.ledger.dirty.remove(id)
        } else {
            out.ledger.dirty.insert(id)
        }
        if open.contains(id), SyncedBoard(merged) != SyncedBoard(local) { out.adopted.append(id) }
    }

    private static func filled(_ game: SavedGame) -> Int {
        game.values.indices.filter { game.givens[$0] == 0 && game.values[$0] != 0 }.count
    }

    /// Three-way merge of two copies of one game against the board they last shared.
    static func merge(_ local: SavedGame, _ remote: SavedGame, shared: SyncedBoard?, preferLocal: Bool) -> SavedGame {
        let empty = SyncedBoard(values: Array(repeating: 0, count: 81), notes: Array(repeating: 0, count: 81))
        let base = shared.flatMap { $0.values.count == 81 && $0.notes.count == 81 ? $0 : nil } ?? empty
        func pick<T: Equatable>(_ mine: T, _ theirs: T, _ ancestor: T) -> T {
            if mine == theirs { return mine }
            if mine == ancestor { return theirs }
            if theirs == ancestor { return mine }
            return preferLocal ? mine : theirs
        }
        var merged = preferLocal ? local : remote
        for cell in 0..<81 {
            // A digit and its notes travel together: a cell is one change.
            let mine = Cell(value: local.values[cell], notes: local.notes[cell])
            let theirs = Cell(value: remote.values[cell], notes: remote.notes[cell])
            let ancestor = Cell(value: base.values[cell], notes: base.notes[cell])
            let chosen = pick(mine, theirs, ancestor)
            merged.values[cell] = chosen.value
            merged.notes[cell] = chosen.notes
        }
        merged.elapsed = max(local.elapsed, remote.elapsed)
        merged.mistakes = max(local.mistakes, remote.mistakes)
        merged.hintsUsed = max(local.hintsUsed, remote.hintsUsed)
        merged.usedNotes = local.usedNotes || remote.usedNotes
        merged.selected = local.selected
        merged.log = local.log
        merged.updatedAt = max(local.updatedAt, remote.updatedAt)
        // The undo stack is this device's own, and still true only if its board did not change.
        merged.history = SyncedBoard(merged) == SyncedBoard(local) ? local.history : []
        return merged
    }

    private struct Cell: Equatable { var value: Int; var notes: UInt16 }

    private static func drop(_ id: String, into out: inout Outcome) {
        out.games[id] = nil
        out.ledger.dirty.remove(id)
        out.ledger.boards[id] = nil
        out.gamesChanged = true
    }
}

public extension Trophies {
    /// Every trophy the solves earn, replayed in the order they were finished, each dated by the
    /// solve that first earned it: what `SudokuStore.finish` would have awarded one by one.
    static func replay(_ records: [SolveRecord]) -> [String: Date] {
        var owned: [String: Date] = [:]
        var streakDays: Set<Day> = []
        var levelsByDay: [Day: Set<Difficulty>] = [:]
        var best: [Difficulty: TimeInterval] = [:]
        for (offset, record) in records.sorted(by: { $0.finishedAt < $1.finishedAt }).enumerated() {
            if record.countsForStreak, let day = record.kind.day { streakDays.insert(day) }
            var dailies = 0
            if let day = record.kind.day {
                levelsByDay[day, default: []].insert(record.difficulty)
                dailies = levelsByDay[day]?.count ?? 0
            }
            let previous = best[record.difficulty]
            let isNewBest = record.countsForBest && previous.map { record.seconds < $0 } == true
            if record.countsForBest { best[record.difficulty] = min(previous ?? .infinity, record.seconds) }
            let context = Context(record: record, solveCount: offset + 1,
                                  streak: Streak.current(streakDays, today: record.solvedOn),
                                  dailiesSolvedThatDay: dailies, isNewBest: isNewBest)
            for trophy in earned(context, owned: Set(owned.keys)) { owned[trophy.id] = record.finishedAt }
        }
        return owned
    }
}
