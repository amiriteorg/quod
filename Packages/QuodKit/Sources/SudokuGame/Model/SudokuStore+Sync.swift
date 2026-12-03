import Foundation
import QuodCore
import QuodOnline

/// Where a signed-in player's games and solves sync. `Account` in the app; an in-memory server in tests.
@MainActor
public protocol ProgressServer: AnyObject {
    /// The signed-in account, or nil: nothing syncs while signed out.
    var syncAccount: String? { get }
    func pullProgress(since cursor: Int64?) async throws -> SyncPage<SavedGame>
    /// Returns the server's stamp for the copy it now holds.
    func pushGame(_ game: SavedGame) async throws -> Int64
    func pushTombstone(_ id: String) async throws -> Int64
    func pushRecords(_ records: [SyncRecord]) async throws
}

extension Account: ProgressServer {
    public var syncAccount: String? { isSignedIn ? username : nil }

    public func pullProgress(since cursor: Int64?) async throws -> SyncPage<SavedGame> {
        try await syncChanges(since: cursor, as: SavedGame.self)
    }

    public func pushGame(_ game: SavedGame) async throws -> Int64 {
        try await uploadGame(game.id, state: game)
    }

    public func pushTombstone(_ id: String) async throws -> Int64 {
        try await deleteGame(id)
    }

    public func pushRecords(_ records: [SyncRecord]) async throws {
        try await uploadRecords(records)
    }
}

/// A play screen's session, held weakly: it lives exactly as long as the screen does.
@MainActor
final class WeakSession {
    weak var session: GameSession?
    init(_ session: GameSession) { self.session = session }
}

/// Syncing a signed-in player's puzzles in progress and finished solves across their devices.
///
/// - **Pull** (launch, foreground, sign-in): fetch what changed since the ledger's cursor, fold it
///   in with `ProgressMerge`, then push.
/// - **Push**: solves not yet sent, tombstones for games finished or abandoned here, then games
///   changed here (without their undo history). After a move it waits for 3 seconds of quiet;
///   going to the background pushes at once. Nothing is pushed for an account before its first
///   pull, so a device never overwrites progress it has not seen.
/// - **Open games:** a play screen keeps its board. A newer remote copy replaces it only when
///   nothing on it is unsynced; otherwise the local copy is kept and pushed (`ProgressMerge`).
/// - **Signing out** keeps everything here and stops syncing; changes keep being noted, so signing
///   back in to the same account pushes them. Signing in to another account (or for the first
///   time) starts a fresh ledger, and the first pull unions this device's progress with the account's.
/// - Never blocks play: every failure is silent and waits for the next pull or push.
extension SudokuStore {
    // MARK: Noting changes

    /// Changes are noted once this device has synced with an account, signed in or not.
    private var tracking: Bool { ledger.account != nil }

    func noteChanged(_ id: String) {
        guard tracking else { return }
        if ledger.dirty.insert(id).inserted { saveLedger() }
        schedulePush()
    }

    func noteRemoved(_ id: String) {
        guard tracking else { return }
        ledger.dirty.remove(id)
        ledger.removed[id] = Date()
        saveLedger()
        schedulePush(after: .seconds(1))
    }

    func noteSolved(_ id: String) {
        guard tracking else { return }
        ledger.unsent.insert(id)
        saveLedger()
        schedulePush(after: .seconds(1))
    }

    /// After a local reset: forget every stamp and pending change, so nothing deletes the account's
    /// copies, and the next pull starts over from everything the account holds.
    func forgetSyncProgress() {
        pushTimer?.cancel()
        ledger = SyncLedger(account: ledger.account)
        saveLedger()
    }

    func saveLedger() { ledgerFile.save(ledger) }

    // MARK: Play screens

    /// A play screen registers its session, so a sync never yanks the board from under it.
    public func attach(_ session: GameSession) {
        let id = session.game.id
        var list = (sessions[id] ?? []).filter { $0.session != nil && $0.session !== session }
        list.append(WeakSession(session))
        sessions[id] = list
    }

    /// Games with a live play screen.
    var openGameIDs: Set<String> {
        Set(sessions.compactMap { id, list in list.contains { $0.session != nil } ? id : nil })
    }

    // MARK: Syncing

    /// Pull what changed on the account, merge it, then push what changed here.
    public func syncProgress() async {
        await serialized { await self.pullThenPush() }
    }

    /// Push what changed here now, as when the app goes to the background.
    public func pushProgress() async {
        pushTimer?.cancel()
        await serialized { await self.pushPending() }
    }

    /// Signed out: stop the pending push. The ledger stays, for signing back in.
    public func stopSyncing() {
        pushTimer?.cancel()
        pushTimer = nil
    }

    /// Push after `delay` (the quiet period after a move by default), replacing any push already waiting.
    func schedulePush(after delay: Duration? = nil) {
        guard let pushDelay, let name = server?.syncAccount, ledger.account == name, ledger.cursor != nil else { return }
        pushTimer?.cancel()
        pushTimer = Task { @MainActor [weak self] in
            try? await Task.sleep(for: delay ?? pushDelay)
            guard !Task.isCancelled else { return }
            await self?.pushProgress()
        }
    }

    /// One sync at a time: each waits for the one before.
    private func serialized(_ work: @escaping @MainActor () async -> Void) async {
        let previous = syncChain
        let task = Task { @MainActor in
            await previous?.value
            await work()
        }
        syncChain = task
        await task.value
    }

    private func pullThenPush() async {
        guard let server, let name = server.syncAccount else { return }
        if ledger.account != name { startLedger(for: name) }
        let page: SyncPage<SavedGame>
        do {
            page = try await server.pullProgress(since: ledger.cursor)
        } catch {
            return
        }
        guard server.syncAccount == name, ledger.account == name else { return }
        apply(page)
        await pushPending()
    }

    /// A new account on this device: nothing here has been synced with it, and every game here is
    /// a change to offer it. The first pull is a full one, which settles which solves it lacks.
    private func startLedger(for name: String) {
        var fresh = SyncLedger(account: name)
        let solved = Set(records.map(\.id))
        fresh.dirty = Set(games.keys).subtracting(solved)
        ledger = fresh
        saveLedger()
    }

    func apply(_ page: SyncPage<SavedGame>) {
        let outcome = ProgressMerge.apply(page, to: .init(games: games, records: records, ledger: ledger, open: openGameIDs))
        ledger = outcome.ledger
        saveLedger()
        applySynced(games: outcome.gamesChanged ? outcome.games : nil, records: outcome.recordsChanged ? outcome.records : nil)
        for id in outcome.adopted {
            guard let game = games[id] else { continue }
            for box in sessions[id] ?? [] { box.session?.adopt(game) }
        }
    }

    // MARK: Pushing

    /// Most writes one push sends: the server allows 60 a minute, shared with scores and stats.
    static let writesPerPush = 45
    static let recordsPerBatch = 50

    private enum Failure { case later, rateLimited, refused }

    private static func failure(_ error: Error) -> Failure {
        guard let api = error as? APIError else { return .later }
        switch api.code {
        case "bad_request", "payload_too_large": return .refused
        case "rate_limited": return .rateLimited
        default: return .later
        }
    }

    /// Solves, then tombstones, then games. Stops at the first failure that is not about one item
    /// (offline, signed out, server trouble); an item the server refuses is dropped from the queue.
    private func pushPending() async {
        guard let server, let name = server.syncAccount, ledger.account == name, ledger.cursor != nil else { return }
        var writes = 0
        var stopped: Failure?
        func stillOn() -> Bool { server.syncAccount == name && ledger.account == name }

        // Solves, oldest first.
        ledger.unsent.formIntersection(records.map(\.id))
        while stopped == nil, writes < Self.writesPerPush, stillOn() {
            let batch = records.filter { ledger.unsent.contains($0.id) }.prefix(Self.recordsPerBatch)
            if batch.isEmpty { break }
            writes += 1
            do {
                try await server.pushRecords(batch.map(\.syncRecord))
                ledger.unsent.subtract(batch.map(\.id))
            } catch {
                let failure = Self.failure(error)
                if failure == .refused, batch.count > 1 {
                    // Find the one the server will not take: send the rest one by one.
                    for record in batch where stillOn() && writes < Self.writesPerPush {
                        writes += 1
                        do {
                            try await server.pushRecords([record.syncRecord])
                            ledger.unsent.remove(record.id)
                        } catch {
                            let single = Self.failure(error)
                            if single == .refused { ledger.unsent.remove(record.id) } else { stopped = single; break }
                        }
                    }
                } else if failure == .refused {
                    ledger.unsent.subtract(batch.map(\.id))
                } else {
                    stopped = failure
                }
            }
            saveLedger()
        }

        // Tombstones.
        for id in ledger.removed.keys.sorted() where stopped == nil && writes < Self.writesPerPush && stillOn() {
            writes += 1
            do {
                _ = try await server.pushTombstone(id)
                if games[id] == nil { ledger.synced[id] = nil }
                ledger.removed[id] = nil
            } catch {
                let failure = Self.failure(error)
                if failure == .refused { ledger.removed[id] = nil } else { stopped = failure }
            }
            saveLedger()
        }

        // Games, most recently touched first. Replays (already solved here) stay on this device.
        let solved = Set(records.map(\.id))
        let queue = ledger.dirty.compactMap { games[$0] }.sorted { $0.updatedAt > $1.updatedAt }.map(\.id)
        ledger.dirty = ledger.dirty.filter { games[$0] != nil && !solved.contains($0) }
        for id in queue where stopped == nil && writes < Self.writesPerPush && stillOn() {
            guard let game = games[id], ledger.dirty.contains(id), !records.contains(where: { $0.id == id }) else { continue }
            guard game.isWellFormed else {
                ledger.dirty.remove(id)
                continue
            }
            writes += 1
            do {
                let stamp = try await server.pushGame(game.syncCopy)
                ledger.synced[id] = stamp
                // A move made while the request was out is still to send.
                if games[id]?.updatedAt == game.updatedAt { ledger.dirty.remove(id) }
            } catch {
                let failure = Self.failure(error)
                if failure == .refused { ledger.dirty.remove(id) } else { stopped = failure }
            }
            saveLedger()
        }
        saveLedger()

        // Out of budget or rate limited: carry on once the server's minute has passed.
        let pending = !ledger.unsent.isEmpty || !ledger.removed.isEmpty || !ledger.dirty.isEmpty
        if stillOn(), pending, stopped == .rateLimited || (stopped == nil && writes >= Self.writesPerPush) {
            schedulePush(after: .seconds(61))
        }
    }
}
