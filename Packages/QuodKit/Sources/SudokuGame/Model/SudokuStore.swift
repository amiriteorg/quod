import Foundation
import Observation
import QuodCore
import QuodOnline
import SudokuEngine
#if os(iOS) && canImport(WidgetKit) && !targetEnvironment(macCatalyst)
import WidgetKit
#endif

/// Composes puzzles off the main thread and remembers them for the session.
public actor PuzzleFactory {
    public static let shared = PuzzleFactory()
    private var cache: [String: Puzzle] = [:]
    private var running: [String: Task<Puzzle, Never>] = [:]

    public func puzzle(_ kind: PuzzleKind, _ difficulty: Difficulty) async -> Puzzle {
        let seed = PuzzleSeed.seed(kind, difficulty)
        let key = "\(difficulty.rawValue)|\(seed)"
        if let hit = cache[key] { return hit }
        if let task = running[key] { return await task.value }
        let task = Task.detached(priority: .userInitiated) {
            Generator.generate(seed: seed, difficulty: difficulty)
        }
        running[key] = task
        let puzzle = await task.value
        cache[key] = puzzle
        running[key] = nil
        return puzzle
    }
}

/// Everything Sudoku keeps on the device: games in progress, finished solves, trophies.
@MainActor
@Observable
public final class SudokuStore {
    public static let shared = SudokuStore(root: LaunchOptions.storageRoot, today: { LaunchOptions.today ?? Day.today() },
                                           profile: .shared, server: Account.shared)

    public private(set) var games: [String: SavedGame]
    public private(set) var records: [SolveRecord]
    public private(set) var trophies: [String: Date]
    /// Increments when the local calendar day rolls over so SwiftUI views re-evaluate `currentDay`.
    public private(set) var dayRevision = 0
    /// Increments whenever an online score or stats sync completes so leaderboards reload immediately.
    public private(set) var syncRevision = 0
    private var nextPractice: [String: Int]

    @ObservationIgnored private let root: URL?
    @ObservationIgnored private let gamesFile: JSONStore<[String: SavedGame]>
    @ObservationIgnored private let recordsFile: JSONStore<[SolveRecord]>
    @ObservationIgnored private let metaFile: JSONStore<Meta>
    @ObservationIgnored private let today: () -> Day
    @ObservationIgnored private var lastObservedDay: Day
    @ObservationIgnored public let profile: ProfileStore
    @ObservationIgnored public let pendingScores: PendingScoreQueue

    // Cross-device sync, run by SudokuStore+Sync.swift.
    @ObservationIgnored let server: (any ProgressServer)?
    @ObservationIgnored let ledgerFile: JSONStore<SyncLedger>
    @ObservationIgnored var ledger: SyncLedger
    /// How long after a change to push it. Nil pushes only when asked (tests).
    @ObservationIgnored var pushDelay: Duration? = .seconds(3)
    @ObservationIgnored var pushTimer: Task<Void, Never>?
    @ObservationIgnored var syncChain: Task<Void, Never>?
    @ObservationIgnored var sessions: [String: [WeakSession]] = [:]

    struct Meta: Codable {
        var trophies: [String: Date]
        var nextPractice: [String: Int]
    }

    /// `server` is where a signed-in player's games and solves sync; nil keeps everything here.
    public init(root: URL? = nil, today: @escaping () -> Day = { Day.today() }, profile: ProfileStore? = nil,
                server: (any ProgressServer)? = nil) {
        self.profile = profile ?? ProfileStore(root: root)
        self.server = server
        self.root = root
        pendingScores = PendingScoreQueue(root: root)
        gamesFile = JSONStore(namespace: "sudoku", name: "games", root: root)
        recordsFile = JSONStore(namespace: "sudoku", name: "records", root: root)
        metaFile = JSONStore(namespace: "sudoku", name: "meta", root: root)
        ledgerFile = JSONStore(namespace: "sudoku", name: "sync", root: root)
        ledger = ledgerFile.load() ?? SyncLedger()
        self.today = today
        lastObservedDay = today()
        games = gamesFile.loadLossy() ?? [:]
        records = recordsFile.loadLossy() ?? []
        let meta = metaFile.load() ?? Meta(trophies: [:], nextPractice: [:])
        trophies = meta.trophies
        nextPractice = meta.nextPractice
        healPracticeNumbers()
        reconcileRewards()
        publishWidgetSnapshot()
    }

    /// Never hand out a practice number that already has a solve or a game, even if meta was lost:
    /// a reused number would make the new puzzle look like a replay of the old one.
    private func healPracticeNumbers() {
        var used: [String: Int] = [:]
        let kinds = records.map { ($0.kind, $0.difficulty) } + games.values.map { ($0.kind, $0.difficulty) }
        for (kind, difficulty) in kinds {
            if case let .practice(n) = kind { used[difficulty.rawValue] = max(used[difficulty.rawValue] ?? 0, n) }
        }
        var changed = false
        for (level, highest) in used where (nextPractice[level] ?? 1) <= highest {
            nextPractice[level] = highest + 1
            changed = true
        }
        if changed { saveMeta() }
    }

    /// Grant any stickers and titles already earned, for example by solves made before stickers existed.
    public func reconcileRewards() {
        let owed = Accomplishments.rewards(for: summary)
        let trophyStickers = trophies.keys.compactMap { StickerCatalog.trophyStickers[$0] }
        profile.unlock(stickers: owed.stickers + trophyStickers, titles: owed.titles)
    }

    public var summary: SolveSummary { SolveSummary(records: records, longestStreak: longestStreak) }

    /// What the server shows on your profile.
    public var remoteStats: RemoteProfile.Stats {
        RemoteProfile.Stats(
            solved: records.count, streak: currentStreak, longestStreak: longestStreak,
            best: .init(easy: best(.easy).map { Int($0) }, medium: best(.medium).map { Int($0) }, hard: best(.hard).map { Int($0) }),
            trophies: trophies.count, stickers: profile.stickers.count)
    }

    public var currentDay: Day {
        _ = dayRevision
        return today()
    }

    /// Re-check the local calendar day (e.g. on app foreground or midnight change) and refresh widgets if it changed.
    @discardableResult
    public func refreshDay() -> Bool {
        let now = today()
        guard now != lastObservedDay else { return false }
        lastObservedDay = now
        dayRevision += 1
        publishWidgetSnapshot()
        return true
    }

    /// Build a server score payload for an on-day daily solve eligible for the leaderboard.
    public func scoreSubmission(for game: SavedGame, record: SolveRecord) -> ScoreSubmission? {
        guard let day = game.kind.day, record.countsForStreak, day >= Day(year: 2026, month: 1, day: 1) else { return nil }
        return ScoreSubmission(
            date: day.key,
            difficulty: game.difficulty.rawValue,
            seconds: Int(record.seconds),
            mistakes: record.mistakes,
            hints: record.hints,
            grid: Board.string(game.board),
            solvedOn: record.solvedOn.key
        )
    }

    /// Queue a finished daily solve locally and immediately submit + sync stats when signed in.
    public func submitOnline(_ game: SavedGame, record: SolveRecord, using account: Account) async -> ScoreResult? {
        let submission = scoreSubmission(for: game, record: record)
        if let submission {
            pendingScores.enqueue(submission)
        }
        guard account.isSignedIn else { return nil }

        var result: ScoreResult?
        if let submission {
            do {
                result = try await account.submit(submission)
                pendingScores.remove(date: submission.date, difficulty: submission.difficulty)
            } catch let error as APIError where ["invalid_solution", "implausible_time", "bad_request", "future_date"].contains(error.code) {
                pendingScores.remove(date: submission.date, difficulty: submission.difficulty)
            } catch {
                // Keep queued for retry when back online.
            }
        }
        _ = await pendingScores.flush(using: account, today: currentDay)
        _ = await account.pushStats(remoteStats)
        syncRevision += 1
        return result
    }

    /// Flush any queued offline/guest daily scores and push fresh stats when signed in.
    @discardableResult
    public func syncOnline(using account: Account) async -> Int {
        guard account.isSignedIn else { return 0 }
        let sent = await pendingScores.flush(using: account, today: currentDay)
        let pushed = await account.pushStats(remoteStats)
        if sent > 0 || pushed {
            syncRevision += 1
        }
        return sent
    }

    // MARK: Status

    public enum Status: Equatable {
        case fresh
        case playing(progress: Double, elapsed: TimeInterval)
        case solved(seconds: TimeInterval)
    }

    public func status(_ kind: PuzzleKind, _ difficulty: Difficulty) -> Status {
        let id = PuzzleSeed.id(kind, difficulty)
        if let record = records.last(where: { $0.id == id }) { return .solved(seconds: record.seconds) }
        if let game = games[id], !game.completed, game.progress > 0 || game.elapsed >= 1 {
            return .playing(progress: game.progress, elapsed: game.elapsed)
        }
        return .fresh
    }

    /// The solve of a puzzle, if it is solved.
    public func record(_ kind: PuzzleKind, _ difficulty: Difficulty) -> SolveRecord? {
        let id = PuzzleSeed.id(kind, difficulty)
        return records.last { $0.id == id }
    }

    /// The in-progress practice puzzle of a level, if any.
    public func practiceInProgress(_ difficulty: Difficulty) -> SavedGame? {
        games.values
            .filter { !$0.completed && $0.difficulty == difficulty && !$0.kind.isDaily }
            .max { $0.updatedAt < $1.updatedAt }
    }

    /// The most recently touched unfinished game.
    public var latestInProgress: SavedGame? { latestInProgress(besides: nil) }

    /// As `latestInProgress`, leaving out one day's dailies: Today gives those their own card, and
    /// touching one must not hide the older game it would otherwise offer.
    public func latestInProgress(besides day: Day?) -> SavedGame? {
        games.values
            .filter { game in
                !game.completed && !game.isUntouched && (day == nil || game.kind.day != day)
            }
            .max { $0.updatedAt < $1.updatedAt }
    }

    public func practiceNumber(_ difficulty: Difficulty) -> Int { nextPractice[difficulty.rawValue] ?? 1 }

    // MARK: Starting

    /// Resume or begin a daily.
    public func daily(_ day: Day, _ difficulty: Difficulty) async -> SavedGame {
        let kind = PuzzleKind.daily(day)
        if let game = games[PuzzleSeed.id(kind, difficulty)] { return game }
        let puzzle = await PuzzleFactory.shared.puzzle(kind, difficulty)
        let game = SavedGame(kind: kind, puzzle: puzzle)
        save(game)
        return game
    }

    /// Resume the open practice puzzle of a level, or begin the next one.
    public func practice(_ difficulty: Difficulty, fresh: Bool = false) async -> SavedGame {
        if !fresh, let open = practiceInProgress(difficulty) { return open }
        if fresh, let open = practiceInProgress(difficulty), open.isUntouched {
            // An untouched puzzle is not worth skipping past.
            return open
        }
        let number = practiceNumber(difficulty)
        nextPractice[difficulty.rawValue] = number + 1
        saveMeta()
        let kind = PuzzleKind.practice(number)
        let puzzle = await PuzzleFactory.shared.puzzle(kind, difficulty)
        let game = SavedGame(kind: kind, puzzle: puzzle)
        save(game)
        return game
    }

    /// The puzzle "New puzzle" gives from a practice puzzle: always another one. An untouched puzzle is
    /// let go of; a started one stays in progress.
    public func nextPractice(after game: SavedGame) async -> SavedGame {
        if !game.kind.isDaily, game.isUntouched { discard(game.id) }
        return await practice(game.difficulty, fresh: true)
    }

    /// Warm the generator for the day's dailies so they open instantly.
    public func prefetch(_ day: Day) {
        Task {
            for difficulty in Difficulty.allCases {
                _ = await PuzzleFactory.shared.puzzle(.daily(day), difficulty)
            }
        }
    }

    // MARK: Saving

    /// Called on every move, so nothing here waits: the file is written off the main thread, and the
    /// widgets, which nobody can see while they play, hear of it from `settle()`.
    public func save(_ game: SavedGame) {
        var game = game
        game.updatedAt = Date()
        games[game.id] = game
        gamesFile.saveSoon(games)
        noteChanged(game.id)
    }

    /// Leaving a puzzle or the app: make sure the last move is on disk and the widgets show it.
    public func settle() {
        JSONStoreWriter.flush()
        publishWidgetSnapshot()
    }

    /// Abandon a game: it goes from the player's other devices too.
    public func discard(_ id: String) {
        games[id] = nil
        gamesFile.save(games)
        noteRemoved(id)
        publishWidgetSnapshot()
    }

    // MARK: Finishing

    public struct Result: Sendable {
        public var record: SolveRecord
        public var previousBest: TimeInterval?
        public var isNewBest: Bool
        public var streak: Int
        public var streakGrew: Bool
        public var earned: [Trophy]
        public var stickers: [Sticker]
        public var titles: [String]
        public var levelUps: [Accomplishments.LevelUp]
        /// The puzzle was solved before. A replay earns nothing and is not submitted.
        public var isReplay = false
    }

    /// Record a solve and work out what it earned.
    public func finish(_ game: SavedGame, style: BoardStyle, appearance: Appearance) -> Result {
        let streakBefore = currentStreak
        let summaryBefore = summary
        let previousBest = best(game.difficulty)
        if let earlier = records.first(where: { $0.id == game.id }) {
            // Solved before (a widget or archive replay): keep the first solve, award nothing again.
            games[game.id] = nil
            gamesFile.save(games)
            noteRemoved(game.id)
            return Result(record: earlier, previousBest: previousBest, isNewBest: false,
                          streak: streakBefore, streakGrew: false, earned: [], stickers: [],
                          titles: [], levelUps: [], isReplay: true)
        }
        let record = SolveRecord(
            id: game.id, kind: game.kind, difficulty: game.difficulty,
            seconds: game.elapsed.rounded(.down), mistakes: game.mistakes, hints: game.hintsUsed,
            usedNotes: game.usedNotes, solvedOn: currentDay, finishedAt: Date(),
            style: style, appearance: appearance)
        records.append(record)
        recordsFile.save(records)
        if let log = SolveLog(game) { logFile(record.id).save(log) }
        noteSolved(record.id)
        games[game.id] = nil
        gamesFile.save(games)
        noteRemoved(game.id)

        let isNewBest = record.countsForBest && previousBest.map { record.seconds < $0 } == true
        let streak = currentStreak
        let dailiesThatDay = record.kind.day.map { day in
            Set(records.filter { $0.kind.day == day }.map(\.difficulty)).count
        } ?? 0
        let earned = Trophies.earned(
            .init(record: record, solveCount: records.count, streak: streak,
                  dailiesSolvedThatDay: dailiesThatDay, isNewBest: isNewBest),
            owned: Set(trophies.keys))
        for trophy in earned { trophies[trophy.id] = Date() }
        saveMeta()

        let summaryAfter = summary
        let levelUps = Accomplishments.levelUps(from: summaryBefore, to: summaryAfter)
        var stickerIDs = earned.compactMap { StickerCatalog.trophyStickers[$0.id] }
        var titleIDs: [String] = []
        for up in levelUps {
            let r = up.accomplishment.rewards(tier: up.tier)
            stickerIDs += r.stickers
            titleIDs += r.titles
        }
        let fresh = profile.unlock(stickers: stickerIDs, titles: titleIDs)
        publishWidgetSnapshot()
        return Result(record: record, previousBest: previousBest, isNewBest: isNewBest,
                      streak: streak, streakGrew: streak > streakBefore, earned: earned,
                      stickers: fresh, titles: titleIDs, levelUps: levelUps)
    }

    /// Write a compact summary to the shared App Group so Home & Lock Screen widgets stay in sync.
    public func publishWidgetSnapshot(tint: Tint = QuodSettings.shared.tint, style: BoardStyle = QuodSettings.shared.style) {
        let day = currentDay
        let streakSet = streakDays
        let weekDone = (0..<7).reversed().map { streakSet.contains(day.adding(days: -$0)) }
        let items: [WidgetSnapshot.DailyItem] = Difficulty.allCases.map { diff in
            switch status(.daily(day), diff) {
            case .fresh:
                .init(id: diff.rawValue, title: diff.title, state: .fresh)
            case let .playing(progress, elapsed):
                .init(id: diff.rawValue, title: diff.title, state: .playing, seconds: Int(elapsed), progress: progress)
            case let .solved(seconds):
                .init(id: diff.rawValue, title: diff.title, state: .solved, seconds: Int(seconds), progress: 1)
            }
        }
        let snapshot = WidgetSnapshot(
            dayKey: day.key,
            currentStreak: currentStreak,
            longestStreak: longestStreak,
            doneToday: !dailiesSolved(on: day).isEmpty,
            weekDone: weekDone,
            dailies: items,
            totalSolved: records.count,
            tint: tint,
            style: style
        )
        WidgetSnapshot.save(snapshot)
        #if os(iOS) && canImport(WidgetKit) && !targetEnvironment(macCatalyst)
        WidgetCenter.shared.reloadAllTimelines()
        #endif
    }

    private func saveMeta() {
        metaFile.save(Meta(trophies: trophies, nextPractice: nextPractice))
    }

    // MARK: Solve logs

    private func logFile(_ id: String) -> JSONStore<SolveLog> {
        JSONStore(namespace: "sudoku/solves", name: id.replacingOccurrences(of: ":", with: "-"), root: root)
    }

    /// How a finished puzzle was solved, when it was solved on this device.
    public func solveLog(_ id: String) -> SolveLog? { logFile(id).load() }

    // MARK: Stats

    /// Days with a daily solved on the day itself.
    public var streakDays: Set<Day> {
        Set(records.filter(\.countsForStreak).compactMap(\.kind.day))
    }

    public var currentStreak: Int { Streak.current(streakDays, today: currentDay) }
    public var longestStreak: Int { Streak.longest(streakDays) }

    /// Fastest unassisted time for a level, dailies and practice together.
    public func best(_ difficulty: Difficulty, dailyOnly: Bool = false) -> TimeInterval? {
        records.filter { $0.difficulty == difficulty && $0.countsForBest && (!dailyOnly || $0.kind.isDaily) }
            .map(\.seconds).min()
    }

    /// Mean unassisted time for a level. Like bests, it leaves out solves with hints.
    public func average(_ difficulty: Difficulty) -> TimeInterval? {
        SolveHistory.average(records, level: difficulty)
    }

    public func solvedCount(_ difficulty: Difficulty? = nil) -> Int {
        records.filter { difficulty == nil || $0.difficulty == difficulty }.count
    }

    /// Which levels of a day's dailies are solved.
    public func dailiesSolved(on day: Day) -> Set<Difficulty> {
        Set(records.filter { $0.kind.day == day }.map(\.difficulty))
    }

    public func dailiesStarted(on day: Day) -> Set<Difficulty> {
        Set(games.values.filter { $0.kind.day == day && !$0.completed }.map(\.difficulty))
    }

    public var cleanSolves: Int { records.filter { $0.mistakes == 0 && $0.hints == 0 }.count }

    // MARK: Reset

    /// Forget, on this device, every game in progress, every solve and every trophy, and start practice
    /// numbering over. Settings, the profile look, stickers, titles and any account are not touched.
    /// Nothing is deleted from the account: signed in, the next sync brings its games and solves back.
    public func resetProgress() {
        games = [:]
        records = []
        trophies = [:]
        nextPractice = [:]
        gamesFile.save(games)
        recordsFile.save(records)
        saveMeta()
        logFile("any").removeFolder()
        forgetSyncProgress()
        publishWidgetSnapshot()
    }

    // MARK: Sync

    /// Take the games and solves a sync merged (nil: unchanged), and bring everything derived from
    /// them up to date: trophies earned by solves made elsewhere, stickers, practice numbering, widgets.
    func applySynced(games merged: [String: SavedGame]?, records mergedRecords: [SolveRecord]?) {
        if let merged {
            games = merged
            gamesFile.save(games)
        }
        if let mergedRecords {
            records = mergedRecords
            recordsFile.save(records)
            var gained = false
            for (id, earned) in Trophies.replay(records) where trophies[id] == nil {
                trophies[id] = earned
                gained = true
            }
            if gained { saveMeta() }
            reconcileRewards()
        }
        healPracticeNumbers()
        publishWidgetSnapshot()
    }
}
