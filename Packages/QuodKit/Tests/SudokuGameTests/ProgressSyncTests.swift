import Foundation
import Testing
import QuodCore
@testable import QuodOnline
import SudokuEngine
@testable import SudokuGame

private let today = Day(year: 2026, month: 12, day: 2)

/// The server's side of docs/API.md "Sync", in memory: per-account stamps, tombstones, the
/// earliest solve of each puzzle, a cursor. Each device reaches it through a `Device`.
@MainActor
final class FakeSyncServer {
    struct Row { var state: SavedGame?; var deleted: Bool; var stamp: Int64 }
    struct Held { var record: SyncRecord; var stamp: Int64 }
    var games: [String: [String: Row]] = [:]
    var records: [String: [String: Held]] = [:]
    var heads: [String: Int64] = [:]
    var clock: Int64 = 1_764_590_400_000
    /// What every device sent, as "PUT practice:easy:1" and so on.
    var calls: [String] = []
    /// Answers every call with this error instead, when set.
    var failure: APIError?
    /// Answers these game uploads with `bad_request`.
    var refuse: Set<String> = []

    func stamp(_ account: String) -> Int64 {
        clock += 1
        let next = max(clock, (heads[account] ?? 0) + 1)
        heads[account] = next
        return next
    }
}

@MainActor
final class Device: ProgressServer {
    let server: FakeSyncServer
    var syncAccount: String?

    init(_ server: FakeSyncServer, signedInAs account: String? = nil) {
        self.server = server
        syncAccount = account
    }

    private func account() throws -> String {
        if let failure = server.failure { throw failure }
        guard let syncAccount else { throw APIError(status: 401, code: "unauthorized", message: "") }
        return syncAccount
    }

    /// Through JSON, as on the wire, so nothing local leaks across.
    private func wire<T: Codable>(_ value: T) -> T {
        try! JSONDecoder().decode(T.self, from: JSONEncoder().encode(value))
    }

    func pullProgress(since cursor: Int64?) async throws -> SyncPage<SavedGame> {
        let name = try account()
        server.calls.append("GET \(cursor.map(String.init) ?? "all")")
        let head = server.heads[name] ?? 0
        let full = cursor == nil || cursor! > head
        let after = full ? Int64.min : cursor!
        let games = (server.games[name] ?? [:]).filter { $0.value.stamp > after }.sorted { $0.value.stamp < $1.value.stamp }
            .map { SyncGame(id: $0.key, state: $0.value.state.map(wire), deleted: $0.value.deleted, updatedAt: $0.value.stamp) }
        let records = (server.records[name] ?? [:]).values.filter { $0.stamp > after }.sorted { $0.stamp < $1.stamp }.map(\.record)
        return SyncPage(cursor: head, full: full, games: games, records: records)
    }

    func pushGame(_ game: SavedGame, base: Int64?) async throws -> Int64 {
        let name = try account()
        server.calls.append("PUT \(game.id)")
        if server.refuse.contains(game.id) { throw APIError(status: 400, code: "bad_request", message: "") }
        if let held = server.games[name]?[game.id], held.stamp != base {
            server.calls[server.calls.count - 1] += " conflict"
            throw APIError(status: 409, code: "conflict", message: "")
        }
        let stamp = server.stamp(name)
        server.games[name, default: [:]][game.id] = .init(state: wire(game), deleted: false, stamp: stamp)
        return stamp
    }

    func pushTombstone(_ id: String) async throws -> Int64 {
        let name = try account()
        server.calls.append("DELETE \(id)")
        let stamp = server.stamp(name)
        server.games[name, default: [:]][id] = .init(state: nil, deleted: true, stamp: stamp)
        return stamp
    }

    func pushRecords(_ records: [SyncRecord]) async throws {
        let name = try account()
        server.calls.append("POST \(records.map(\.id).joined(separator: ","))")
        let stamp = server.stamp(name)
        for record in records {
            if let held = server.records[name]?[record.id], held.record.finishedAt <= record.finishedAt { continue }
            server.records[name, default: [:]][record.id] = .init(record: record, stamp: stamp)
        }
    }
}

/// Two devices (and their stores) on one fake server.
@MainActor
@Suite final class ProgressSyncTests {
    let server = FakeSyncServer()
    private var roots: [URL] = []

    deinit {
        for root in roots { try? FileManager.default.removeItem(at: root) }
    }

    private func store(_ device: Device) -> SudokuStore {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("quod-sync-\(UUID().uuidString)")
        roots.append(root)
        let store = SudokuStore(root: root, today: { today }, profile: ProfileStore(root: root.appendingPathComponent("profile")),
                                server: device)
        store.pushDelay = nil
        return store
    }

    private func session(_ game: SavedGame, _ store: SudokuStore) -> GameSession {
        let prefs = SudokuPreferences(defaults: UserDefaults(suiteName: "test-\(UUID())")!)
        let session = GameSession(game: game, prefs: prefs, feedback: { _ in }, persist: { store.save($0) })
        store.attach(session)
        return session
    }

    /// Write `count` correct digits, as a player would, from the top left (or the bottom right).
    private func play(_ session: GameSession, cells count: Int, fromTheEnd: Bool = false) {
        let open = (0..<81).filter { session.game.givens[$0] == 0 && session.game.values[$0] == 0 }
        for cell in fromTheEnd ? Array(open.reversed().prefix(count)) : Array(open.prefix(count)) {
            session.select(cell, haptic: false)
            session.enter(session.game.solution[cell])
        }
    }

    private func daily(_ store: SudokuStore, _ difficulty: Difficulty = .medium) async -> SavedGame {
        await store.daily(today, difficulty)
    }

    // MARK: The round trip

    @Test func halfAPuzzleOnOnePhoneOpensWithTheSameProgressOnTheOther() async throws {
        let a = Device(server, signedInAs: "ada"), b = Device(server, signedInAs: "ada")
        let phoneA = store(a), phoneB = store(b)
        await phoneA.syncProgress()
        await phoneB.syncProgress()

        let game = await daily(phoneA)
        let playing = session(game, phoneA)
        play(playing, cells: 20)
        await phoneA.pushProgress()
        #expect(server.calls.filter { $0.hasPrefix("PUT") } == ["PUT \(game.id)"])
        #expect(server.games["ada"]?[game.id]?.state?.history.isEmpty == true, "Sent without the undo stack")
        #expect(phoneA.games[game.id]?.history.count == 20, "which stays here")

        await phoneB.syncProgress()
        let there = try #require(phoneB.games[game.id])
        #expect(there.values == playing.game.values)
        #expect(there.history.isEmpty)
        #expect(phoneB.status(.daily(today), .medium) == phoneA.status(.daily(today), .medium))
        #expect(phoneB.ledger.dirty.isEmpty, "Received, not changed")
    }

    @Test func solvingOnOnePhoneMovesItToHistoryOnTheOther() async throws {
        let a = Device(server, signedInAs: "ada"), b = Device(server, signedInAs: "ada")
        let phoneA = store(a), phoneB = store(b)
        await phoneA.syncProgress()
        await phoneB.syncProgress()
        let game = await daily(phoneA)
        play(session(game, phoneA), cells: 10)
        await phoneA.pushProgress()
        await phoneB.syncProgress()

        // B finishes it.
        let onB = session(try #require(phoneB.games[game.id]), phoneB)
        play(onB, cells: 81)
        #expect(onB.isSolved)
        let result = phoneB.finish(onB.snapshot, style: .book, appearance: .night)
        #expect(!result.isReplay)
        await phoneB.pushProgress()
        #expect(server.calls.suffix(2) == ["POST \(game.id)", "DELETE \(game.id)"])

        // A had it in progress; after a pull it is solved, with B's time, and earned what B earned.
        #expect(phoneA.latestInProgress?.id == game.id)
        await phoneA.syncProgress()
        #expect(phoneA.games[game.id] == nil)
        #expect(phoneA.latestInProgress == nil)
        #expect(phoneA.history(.medium).map(\.id) == [game.id])
        #expect(phoneA.status(.daily(today), .medium) == .solved(seconds: result.record.seconds))
        #expect(phoneA.trophies["first"] != nil)
        #expect(phoneA.trophies["book"] != nil)
        #expect(phoneA.currentStreak == 1)
        #expect(server.calls.last?.hasPrefix("GET") == true, "Nothing to send back")
    }

    // MARK: Pushing

    @Test func movesArePushedAfterAQuietSpellAndOnlyOnce() async throws {
        let a = Device(server, signedInAs: "ada")
        let phone = store(a)
        await phone.syncProgress()
        phone.pushDelay = .milliseconds(80)
        let playing = session(await daily(phone), phone)
        play(playing, cells: 5)
        try await Task.sleep(for: .milliseconds(30))
        play(playing, cells: 5)
        #expect(server.calls.filter { $0.hasPrefix("PUT") }.isEmpty, "Still within the quiet spell")
        try await Task.sleep(for: .milliseconds(400))
        #expect(server.calls.filter { $0.hasPrefix("PUT") }.count == 1)
        #expect(server.games["ada"]?[playing.game.id]?.state?.values == playing.game.values)
    }

    @Test func nothingIsPushedForAnAccountBeforeItsFirstPull() async {
        let a = Device(server, signedInAs: "ada")
        let phone = store(a)
        server.failure = .offline
        await phone.syncProgress()
        _ = await daily(phone)
        server.failure = nil
        await phone.pushProgress()
        #expect(server.calls.isEmpty)
        await phone.syncProgress()
        #expect(server.calls.first == "GET all")
        #expect(server.calls.contains { $0.hasPrefix("PUT") })
    }

    @Test func offlineFailuresAreSilentAndRetriedLater() async throws {
        let a = Device(server, signedInAs: "ada")
        let phone = store(a)
        await phone.syncProgress()
        let playing = session(await daily(phone), phone)
        play(playing, cells: 3)
        server.failure = .offline
        await phone.pushProgress()
        await phone.syncProgress()
        #expect(phone.ledger.dirty == [playing.game.id], "Still waiting to go up")
        #expect(phone.games[playing.game.id] != nil, "Play carried on")
        server.failure = nil
        await phone.syncProgress()
        #expect(phone.ledger.dirty.isEmpty)
        #expect(server.games["ada"]?[playing.game.id]?.state?.values == playing.game.values)
    }

    @Test func aGameTheServerRefusesIsDroppedFromTheQueueNotRetriedForever() async {
        let a = Device(server, signedInAs: "ada")
        let phone = store(a)
        await phone.syncProgress()
        let refused = await phone.practice(.easy)
        let fine = await phone.practice(.hard)
        server.refuse = [refused.id]
        await phone.pushProgress()
        #expect(phone.ledger.dirty.isEmpty)
        #expect(server.games["ada"]?[fine.id] != nil)
        #expect(server.games["ada"]?[refused.id] == nil)
    }

    @Test func aMoveMadeWhileAPushIsOutIsSentNextTime() async {
        let a = Device(server, signedInAs: "ada")
        let phone = store(a)
        await phone.syncProgress()
        let game = await daily(phone)
        await phone.pushProgress()
        // Simulate the save landing between the request and its answer.
        var later = phone.games[game.id]!
        later.values[(0..<81).first { later.givens[$0] == 0 }!] = 1
        phone.save(later)
        #expect(phone.ledger.dirty == [game.id])
        await phone.pushProgress()
        #expect(phone.ledger.dirty.isEmpty)
    }

    // MARK: Play screens

    @Test func anOpenBoardFollowsTheOtherDeviceAndKeepsItsOwnMoves() async throws {
        let a = Device(server, signedInAs: "ada"), b = Device(server, signedInAs: "ada")
        let phoneA = store(a), mac = store(b)
        await phoneA.syncProgress()
        await mac.syncProgress()
        let game = await daily(phoneA)
        let onPhone = session(game, phoneA)
        play(onPhone, cells: 4)
        await phoneA.pushProgress()
        await mac.syncProgress()

        // The Mac plays on; the phone's board is open and clean, so it follows.
        let onMac = session(try #require(mac.games[game.id]), mac)
        play(onMac, cells: 6)
        await mac.pushProgress()
        await phoneA.syncProgress()
        #expect(onPhone.game.values == onMac.game.values)
        #expect(!onPhone.canUndo, "The undo stack starts over with the other device's copy")

        // The Mac plays on again, and so does the phone before it hears: both sets of moves are kept,
        // on the phone's open board and on the server.
        play(onMac, cells: 2)
        await mac.pushProgress()
        play(onPhone, cells: 1, fromTheEnd: true)
        let mine = onPhone.game.values
        await phoneA.syncProgress()
        let both = (0..<81).map { mine[$0] != 0 ? mine[$0] : onMac.game.values[$0] }
        #expect(onPhone.game.values == both)
        #expect(server.games["ada"]?[game.id]?.state?.values == both)
    }

    @Test func anIdleOpenBoardNeverOverwritesMovesMadeElsewhere() async throws {
        let a = Device(server, signedInAs: "ada"), b = Device(server, signedInAs: "ada")
        let phone = store(a), pad = store(b)
        await phone.syncProgress()
        await pad.syncProgress()
        let game = await daily(phone)
        let onPhone = session(game, phone)
        play(onPhone, cells: 3)
        await phone.pushProgress()
        await pad.syncProgress()

        // The iPad plays on while the phone's board sits open and untouched.
        let onPad = session(try #require(pad.games[game.id]), pad)
        play(onPad, cells: 4)
        await pad.pushProgress()
        let padValues = onPad.game.values

        // The phone goes to the background: pausing saves its clock, and leaving pushes at once,
        // before any pull. That must not put the phone's older board back over the iPad's moves.
        onPhone.setActive(true)
        onPhone.pause()
        await phone.pushProgress()
        #expect(server.games["ada"]?[game.id]?.state?.values == padValues, "The iPad's moves survive")
        #expect(onPhone.game.values == padValues, "and the phone's open board takes them")
        #expect(phone.games[game.id]?.values == padValues)

        await pad.syncProgress()
        #expect(onPad.game.values == padValues)
        #expect(onPad.canUndo, "Same board: the iPad keeps its undo stack")
    }

    @Test func movesOnBothDevicesAreMergedAndNeitherIsLost() async throws {
        let a = Device(server, signedInAs: "ada"), b = Device(server, signedInAs: "ada")
        let phone = store(a), pad = store(b)
        await phone.syncProgress()
        await pad.syncProgress()
        let game = await daily(phone)
        let onPhone = session(game, phone)
        play(onPhone, cells: 2)
        await phone.pushProgress()
        await pad.syncProgress()

        // Both play before hearing from the other, in different corners. The iPad's goes up first.
        let onPad = session(try #require(pad.games[game.id]), pad)
        play(onPad, cells: 5)
        await pad.pushProgress()
        play(onPhone, cells: 3, fromTheEnd: true)
        let phoneValues = onPhone.game.values
        await phone.pushProgress()
        let both = (0..<81).map { phoneValues[$0] != 0 ? phoneValues[$0] : onPad.game.values[$0] }
        #expect(server.calls.contains("PUT \(game.id) conflict"), "The phone's first try met the iPad's copy")
        #expect(onPhone.game.values == both, "The phone keeps its moves and gains the iPad's")
        #expect(server.games["ada"]?[game.id]?.state?.values == both, "and the merge goes up")
        #expect(phone.ledger.dirty.isEmpty)

        await pad.syncProgress()
        #expect(onPad.game.values == both, "The iPad's open board catches up")
    }

    // MARK: Accounts

    @Test func aGuestWhoSignsInUnionsTheirProgressWithTheAccounts() async throws {
        // The account already has a solve and a game, from another device.
        let other = Device(server, signedInAs: "ada")
        let old = store(other)
        await old.syncProgress()
        let accountGame = await old.practice(.medium)
        var played = accountGame
        played.values[(0..<81).first { played.givens[$0] == 0 }!] = 9
        old.save(played)
        let solvedThere = await daily(old, .easy)
        _ = old.finish(solvedThere, style: .clean, appearance: .dark)
        await old.pushProgress()

        // A guest on a new phone has their own.
        let guest = Device(server)
        let phone = store(guest)
        let mine = await daily(phone, .hard)
        let solvedHere = await phone.practice(.easy)
        _ = phone.finish(solvedHere, style: .clean, appearance: .dark)
        await phone.syncProgress()
        #expect(server.calls.filter { !$0.hasPrefix("GET") && $0.contains(mine.id) }.isEmpty, "A guest sends nothing")

        guest.syncAccount = "ada"
        await phone.syncProgress()
        #expect(Set(phone.records.map(\.id)) == [solvedThere.id, solvedHere.id])
        #expect(phone.games[accountGame.id]?.values == played.values)
        #expect(phone.games[mine.id] != nil)
        #expect(Set(server.records["ada"]!.keys) == [solvedThere.id, solvedHere.id])
        #expect(server.games["ada"]?[mine.id]?.deleted == false)
        #expect(phone.practiceNumber(.medium) == 2, "Never reuse a number the account has used")

        await old.syncProgress()
        #expect(Set(old.records.map(\.id)) == [solvedThere.id, solvedHere.id])
        #expect(old.games[mine.id] != nil)
    }

    @Test func signingOutStopsSyncingAndSigningBackInSendsWhatChanged() async {
        let a = Device(server, signedInAs: "ada")
        let phone = store(a)
        await phone.syncProgress()
        a.syncAccount = nil
        phone.stopSyncing()
        let game = await daily(phone)
        await phone.syncProgress()
        await phone.pushProgress()
        #expect(server.calls == ["GET all"])
        #expect(phone.ledger.dirty == [game.id], "Noted for later")
        #expect(phone.games[game.id] != nil, "Local data stays")

        a.syncAccount = "ada"
        await phone.syncProgress()
        #expect(server.games["ada"]?[game.id] != nil)
    }

    @Test func anotherAccountStartsAFreshLedger() async {
        let a = Device(server, signedInAs: "ada")
        let phone = store(a)
        await phone.syncProgress()
        let game = await daily(phone)
        await phone.pushProgress()
        a.syncAccount = "bob"
        await phone.syncProgress()
        #expect(phone.ledger.account == "bob")
        #expect(server.calls.suffix(2) == ["GET all", "PUT \(game.id)"])
        #expect(server.games["bob"]?[game.id] != nil)
    }

    @Test func resettingHereNeverDeletesTheAccountsCopy() async {
        let a = Device(server, signedInAs: "ada")
        let phone = store(a)
        await phone.syncProgress()
        let game = await daily(phone)
        let solved = await phone.practice(.easy)
        _ = phone.finish(solved, style: .clean, appearance: .dark)
        await phone.pushProgress()
        let sent = server.calls.count

        phone.resetProgress()
        await phone.pushProgress()
        #expect(server.calls.count == sent, "No tombstones, no uploads")
        await phone.syncProgress()
        #expect(server.calls.last == "GET all")
        #expect(phone.games[game.id] != nil)
        #expect(phone.records.map(\.id) == [solved.id])
    }

    @Test func practiceNumbersAndRewardsCatchUpWithSolvesMadeElsewhere() async throws {
        let a = Device(server, signedInAs: "ada"), b = Device(server, signedInAs: "ada")
        let phoneA = store(a), phoneB = store(b)
        await phoneA.syncProgress()
        await phoneB.syncProgress()
        for difficulty in Difficulty.allCases {
            _ = phoneB.finish(await daily(phoneB, difficulty), style: .pixel, appearance: .night)
        }
        _ = phoneB.finish(await phoneB.practice(.hard), style: .clean, appearance: .dark)
        await phoneB.pushProgress()

        await phoneA.syncProgress()
        #expect(phoneA.records.count == 4)
        #expect(phoneA.practiceNumber(.hard) == 2)
        for trophy in ["first", "daily", "trio", "pixel", "night", "hard"] {
            #expect(phoneA.trophies[trophy] != nil, "\(trophy)")
        }
        let trioSticker = try #require(StickerCatalog.trophyStickers["trio"])
        #expect(phoneA.profile.stickers[trioSticker] != nil, "Trophy stickers follow the trophies")
    }
}
