import Foundation
import Testing
import QuodCore
import SudokuEngine
@testable import SudokuGame

private let today = Day(year: 2026, month: 12, day: 2)

private func record(_ difficulty: Difficulty = .easy, kind: PuzzleKind = .practice(1), seconds: TimeInterval = 400,
                    mistakes: Int = 0, hints: Int = 0, usedNotes: Bool = true, solvedOn: Day = today,
                    style: BoardStyle = .clean, appearance: Appearance = .system) -> SolveRecord {
    SolveRecord(id: PuzzleSeed.id(kind, difficulty), kind: kind, difficulty: difficulty, seconds: seconds,
                mistakes: mistakes, hints: hints, usedNotes: usedNotes, solvedOn: solvedOn, finishedAt: Date(),
                style: style, appearance: appearance)
}

private func accomplishment(_ id: String) -> Accomplishment { Accomplishments.all.first { $0.id == id }! }

@Suite struct AccomplishmentTests {
    @Test func countTiers() {
        let solver = accomplishment("solver") // 10, 50, 250
        #expect(solver.tier(for: nil) == 0)
        #expect(solver.tier(for: 0) == 0)
        #expect(solver.tier(for: 9) == 0)
        #expect(solver.tier(for: 10) == 1)
        #expect(solver.tier(for: 49) == 1)
        #expect(solver.tier(for: 50) == 2)
        #expect(solver.tier(for: 250) == 3)
        #expect(solver.tier(for: 10_000) == 3)
    }

    @Test func fastestTiers() {
        let quick = accomplishment("quick") // under 300, 180, 90 seconds
        #expect(quick.measure == .fastest)
        #expect(quick.tier(for: nil) == 0, "No easy solve yet is not a fast one")
        #expect(quick.tier(for: 301) == 0)
        #expect(quick.tier(for: 300) == 1)
        #expect(quick.tier(for: 181) == 1)
        #expect(quick.tier(for: 180) == 2)
        #expect(quick.tier(for: 90) == 3)
        #expect(quick.tier(for: 12) == 3)
    }

    @Test func rewardsByTier() {
        let owl = accomplishment("owl")
        #expect(owl.rewards(tier: 1) == (["owl"], []))
        #expect(owl.rewards(tier: 2) == ([], ["owl"]))
        #expect(owl.rewards(tier: 3) == (["owl-holo"], []))
        #expect(owl.rewards(tier: 0) == ([], []))
        #expect(owl.rewards(tier: 4) == ([], []))
    }

    @Test func everyRewardExistsInTheCatalogs() {
        for a in Accomplishments.all {
            #expect(a.tiers.count == 3, "\(a.id)")
            #expect(a.measure == .count ? a.tiers == a.tiers.sorted() : a.tiers == a.tiers.sorted(by: >), "\(a.id)")
            for tier in 1...3 {
                let r = a.rewards(tier: tier)
                for id in r.stickers { #expect(StickerCatalog.sticker(id) != nil, "\(a.id) tier \(tier) gives unknown sticker \(id)") }
                for id in r.titles { #expect(TitleCatalog.name(id) != nil, "\(a.id) tier \(tier) gives unknown title \(id)") }
            }
        }
        for (trophy, sticker) in StickerCatalog.trophyStickers {
            #expect(Trophies.trophy(trophy) != nil, "sticker \(sticker) is tied to unknown trophy \(trophy)")
        }
    }

    @Test func everyAccomplishmentHasAMeasure() {
        var s = SolveSummary(records: [], longestStreak: 0)
        s.bestEasy = 100
        for a in Accomplishments.all { #expect(Accomplishments.value(a, in: s) != nil, "\(a.id)") }
    }

    @Test func levelUpsBetweenSummaries() {
        var before = SolveSummary(records: [], longestStreak: 0)
        before.total = 9
        var after = before
        after.total = 10
        #expect(Accomplishments.levelUps(from: before, to: after).map { "\($0.accomplishment.id)\($0.tier)" } == ["solver1"])

        // A jump over two thresholds reports both tiers, in order.
        after.total = 60
        after.longestStreak = 3
        #expect(Accomplishments.levelUps(from: before, to: after).map { "\($0.accomplishment.id)\($0.tier)" }
                == ["solver1", "solver2", "habit1"])

        // A faster easy solve levels up the fastest measure.
        var slow = before
        slow.bestEasy = 250
        var fast = slow
        fast.bestEasy = 85
        #expect(Accomplishments.levelUps(from: slow, to: fast).map { "\($0.accomplishment.id)\($0.tier)" } == ["quick2", "quick3"])

        #expect(Accomplishments.levelUps(from: after, to: after).isEmpty)
    }

    @Test func rewardsOwedForASummary() {
        var s = SolveSummary(records: [], longestStreak: 0)
        s.total = 50
        s.hard = 1
        let owed = Accomplishments.rewards(for: s)
        #expect(owed.stickers == ["solver", "deep"])
        #expect(owed.titles == ["solver"])
    }
}

@Suite struct SolveSummaryTests {
    @Test func countsEachMeasure() {
        let yesterday = today.adding(days: -1)
        let records = [
            record(.easy, kind: .daily(yesterday), seconds: 200, solvedOn: today),            // archive
            record(.easy, kind: .daily(today), seconds: 150, hints: 1),                       // hinted
            record(.medium, kind: .daily(today), seconds: 500, mistakes: 2, usedNotes: false), // ink
            record(.hard, kind: .daily(today), seconds: 900, usedNotes: false, appearance: .night), // ink, night
            record(.hard, kind: .practice(3), seconds: 800, hints: 2, usedNotes: false),       // hinted: not ink
            record(.medium, kind: .daily(yesterday), seconds: 300, solvedOn: yesterday),       // two levels only
            record(.easy, kind: .practice(9), seconds: 120, appearance: .night),
        ]
        let s = SolveSummary(records: records, longestStreak: 4)
        #expect(s.total == 7)
        #expect(s.unassisted == 5)
        #expect(s.perfect == 4)
        #expect(s.hard == 2)
        #expect(s.bestEasy == 120, "Fastest unassisted easy; the hinted 150 does not count")
        #expect(s.archive == 1)
        #expect(s.fullDays == 1, "Today has all three levels, yesterday only two")
        #expect(s.night == 2)
        #expect(s.inkOnly == 2)
        #expect(s.longestStreak == 4)
    }

    @Test func aRepeatedLevelIsNotAFullDay() {
        let records = [record(.easy, kind: .daily(today)), record(.easy, kind: .daily(today)), record(.medium, kind: .daily(today))]
        #expect(SolveSummary(records: records, longestStreak: 1).fullDays == 0)
    }
}

@Suite struct TrophyRuleTests {
    private func earned(_ r: SolveRecord, solveCount: Int = 1, streak: Int = 0, dailies: Int = 0,
                        isNewBest: Bool = false, owned: Set<String> = []) -> Set<String> {
        Set(Trophies.earned(.init(record: r, solveCount: solveCount, streak: streak,
                                  dailiesSolvedThatDay: dailies, isNewBest: isNewBest), owned: owned).map(\.id))
    }

    @Test func idsAreUnique() {
        #expect(Set(Trophies.all.map(\.id)).count == Trophies.all.count)
    }

    @Test func cleanNeedsNoMistakesAndNoHints() {
        #expect(earned(record()).contains("clean"))
        #expect(!earned(record(hints: 1)).contains("clean"))
        #expect(!earned(record(mistakes: 1)).contains("clean"))
    }

    @Test func archiveIsAnEarlierDaily() {
        #expect(earned(record(kind: .daily(today.adding(days: -3)))).contains("archive"))
        #expect(!earned(record(kind: .daily(today))).contains("archive"))
        #expect(!earned(record(kind: .practice(4))).contains("archive"))
    }

    @Test func trioNeedsAllThreeDailies() {
        #expect(earned(record(kind: .daily(today)), dailies: 3).contains("trio"))
        #expect(!earned(record(kind: .daily(today)), dailies: 2).contains("trio"))
    }

    @Test func inkIsMediumOrHardWithoutNotesOrHints() {
        #expect(earned(record(.medium, usedNotes: false)).contains("ink"))
        #expect(earned(record(.hard, usedNotes: false)).contains("ink"))
        #expect(!earned(record(.easy, usedNotes: false)).contains("ink"))
        #expect(!earned(record(.hard, usedNotes: true)).contains("ink"))
        #expect(!earned(record(.hard, hints: 1, usedNotes: false)).contains("ink"))
    }

    @Test func ownedTrophiesAreNotEarnedAgainAndOrderIsKept() {
        let r = record(.easy, seconds: 100, style: .book, appearance: .night)
        let first = Trophies.earned(.init(record: r, solveCount: 1, streak: 0, dailiesSolvedThatDay: 0, isNewBest: false), owned: [])
        #expect(first.map(\.id) == ["first", "easy", "clean", "quick", "book", "night"])
        #expect(earned(r, owned: ["first", "easy", "book"]) == ["clean", "quick", "night"])
    }

    @Test func thresholds() {
        #expect(earned(record(.easy, seconds: 179)).contains("quick"))
        #expect(!earned(record(.easy, seconds: 180)).contains("quick"))
        #expect(earned(record(.hard, seconds: 599)).contains("lightning"))
        #expect(earned(record(), streak: 7).isSuperset(of: ["streak3", "streak7"]))
        #expect(!earned(record(), streak: 7).contains("streak30"))
        #expect(earned(record(), solveCount: 50).isSuperset(of: ["ten", "fifty"]))
        #expect(earned(record(), isNewBest: true).contains("best"))
    }

    @Test func speedTrophiesNeedAnUnassistedSolve() {
        #expect(earned(record(.easy, seconds: 100)).contains("quick"))
        #expect(!earned(record(.easy, seconds: 100, hints: 1)).contains("quick"))
        #expect(!earned(record(.medium, seconds: 100, hints: 1)).contains("swift"))
        #expect(!earned(record(.hard, seconds: 100, hints: 40)).contains("lightning"), "Hints fill the grid in seconds")
    }
}

@MainActor
@Suite struct StoreRewardTests {
    private func roots() -> (store: URL, profile: URL) {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent("quod-rewards-\(UUID().uuidString)")
        return (base.appendingPathComponent("store"), base.appendingPathComponent("profile"))
    }

    /// A finished game without composing a puzzle: `finish` only reads its bookkeeping.
    private func finished(_ difficulty: Difficulty, _ kind: PuzzleKind, seconds: TimeInterval, hints: Int = 0,
                          usedNotes: Bool = true) -> SavedGame {
        let solution = Array(repeating: 1, count: 81)
        var game = SavedGame(kind: kind, puzzle: Puzzle(givens: Array(repeating: 0, count: 81), solution: solution,
                                                       difficulty: difficulty, hardest: nil, seed: "fake"))
        game.values = solution
        game.elapsed = seconds
        game.hintsUsed = hints
        game.usedNotes = usedNotes
        game.completed = true
        return game
    }

    @Test func finishUnlocksTrophyStickersAndAccomplishmentRewards() {
        let (storeRoot, profileRoot) = roots()
        let profile = ProfileStore(root: profileRoot)
        let store = SudokuStore(root: storeRoot, today: { today }, profile: profile)

        let result = store.finish(finished(.easy, .practice(1), seconds: 200), style: .book, appearance: .system)
        // Trophies "first" → star and "book" → book; Quickdraw tier 1 (easy under 5:00) → quick.
        #expect(Set(result.earned.map(\.id)).isSuperset(of: ["first", "book"]))
        #expect(Set(result.stickers.map(\.id)) == ["star", "book", "quick"])
        #expect(result.levelUps.map { "\($0.accomplishment.id)\($0.tier)" } == ["quick1"])
        #expect(result.titles.isEmpty)
        for id in ["star", "book", "quick"] { #expect(profile.hasSticker(id)) }
        #expect(profile.unseen == ["star", "book", "quick"])

        // Nothing is granted twice.
        let again = store.finish(finished(.easy, .practice(2), seconds: 250), style: .book, appearance: .system)
        #expect(again.stickers.isEmpty)
        #expect(!again.earned.contains { $0.id == "first" || $0.id == "book" })
    }

    @Test func theSolveIsRecordedAsTheClockShowedIt() {
        let (storeRoot, profileRoot) = roots()
        let store = SudokuStore(root: storeRoot, today: { today }, profile: ProfileStore(root: profileRoot))
        let result = store.finish(finished(.easy, .practice(1), seconds: 219.7), style: .clean, appearance: .system)
        #expect(Clock.format(result.record.seconds) == Clock.format(219.7), "The card must agree with the clock on the board")
        #expect(result.record.seconds == 219)
    }

    @Test func continueOffersTheLatestGameThatIsNotTodays() {
        let (storeRoot, profileRoot) = roots()
        let store = SudokuStore(root: storeRoot, today: { today }, profile: ProfileStore(root: profileRoot))
        func playing(_ kind: PuzzleKind) -> SavedGame {
            var game = finished(.medium, kind, seconds: 30)
            game.completed = false
            game.values[80] = 0
            return game
        }
        store.save(playing(.daily(today.adding(days: -2))))
        store.save(playing(.daily(today)))
        #expect(store.latestInProgress?.kind == .daily(today))
        #expect(store.latestInProgress(besides: today)?.kind == .daily(today.adding(days: -2)),
                "Today's puzzle has its own card; it must not hide the older one")
    }

    @Test func aNewPracticePuzzleIsAlwaysAnotherOne() async {
        let (storeRoot, profileRoot) = roots()
        let store = SudokuStore(root: storeRoot, today: { today }, profile: ProfileStore(root: profileRoot))
        let first = await store.practice(.easy)
        // Asked for from the untouched puzzle itself, "New puzzle" must not hand the same one back.
        let second = await store.nextPractice(after: first)
        #expect(second.id != first.id)
        #expect(store.games[first.id] == nil, "An untouched puzzle is not left behind as in progress")

        // A started one waits.
        var started = second
        started.values[started.givens.firstIndex(of: 0)!] = 1
        store.save(started)
        let third = await store.nextPractice(after: started)
        #expect(third.id != started.id)
        #expect(store.games[started.id] != nil)
    }

    @Test func aSecondTierGivesATitle() throws {
        let (storeRoot, profileRoot) = roots()
        let profile = ProfileStore(root: profileRoot)
        let store = SudokuStore(root: storeRoot, today: { today }, profile: profile)
        var last: SudokuStore.Result?
        for n in 1...10 {
            last = store.finish(finished(.hard, .practice(n), seconds: 1200, usedNotes: true), style: .clean, appearance: .system)
        }
        let result = try #require(last)
        #expect(result.levelUps.contains { $0.accomplishment.id == "deep" && $0.tier == 2 })
        #expect(result.titles.contains("deep"))
        #expect(profile.titles["deep"] != nil)
        #expect(profile.hasSticker("deep"), "Tier 1 came with the first hard solve")
        #expect(store.records.count == 10)
    }

    @Test func finishingTheSameGameTwiceKeepsOneRecord() {
        let (storeRoot, profileRoot) = roots()
        let store = SudokuStore(root: storeRoot, today: { today }, profile: ProfileStore(root: profileRoot))
        let game = finished(.medium, .daily(today), seconds: 300)
        _ = store.finish(game, style: .clean, appearance: .system)
        _ = store.finish(game, style: .clean, appearance: .system)
        #expect(store.records.count == 1)
        #expect(store.games[game.id] == nil)
    }

    /// A daily solved, then reopened from a widget and solved faster, must not count again: no new
    /// best, no speed trophy, and the first time stays the record (it is what was submitted).
    @Test func aReplayOfASolvedDailyEarnsNothing() {
        let (storeRoot, profileRoot) = roots()
        let store = SudokuStore(root: storeRoot, today: { today }, profile: ProfileStore(root: profileRoot))
        let first = store.finish(finished(.easy, .daily(today), seconds: 250), style: .clean, appearance: .system)
        #expect(!first.isReplay)

        let replay = store.finish(finished(.easy, .daily(today), seconds: 90), style: .clean, appearance: .system)
        #expect(replay.isReplay)
        #expect(replay.record.seconds == 250)
        #expect(!replay.isNewBest)
        #expect(replay.earned.isEmpty && replay.stickers.isEmpty && replay.levelUps.isEmpty)
        #expect(!store.trophies.keys.contains("quick"), "Easy under 3:00 must not come from a replay")
        #expect(store.records.count == 1)
        #expect(store.best(.easy) == 250)
    }

    /// Losing meta.json must not hand out practice numbers that already have solves.
    @Test func lostMetaDoesNotReusePracticeNumbers() async throws {
        let (storeRoot, profileRoot) = roots()
        let first = SudokuStore(root: storeRoot, today: { today }, profile: ProfileStore(root: profileRoot))
        for n in 1...3 { _ = first.finish(finished(.easy, .practice(n), seconds: 200), style: .clean, appearance: .system) }
        try FileManager.default.removeItem(at: storeRoot.appendingPathComponent("sudoku/meta.json"))
        let after = SudokuStore(root: storeRoot, today: { today }, profile: ProfileStore(root: profileRoot))
        #expect(after.practiceNumber(.easy) == 4)
        #expect(after.practiceNumber(.hard) == 1)
    }

    @Test func reconcileBackfillsRewardsForEarlierSolves() {
        let (storeRoot, profileRoot) = roots()
        let before = SudokuStore(root: storeRoot, today: { today }, profile: ProfileStore(root: profileRoot))
        for n in 1...10 {
            _ = before.finish(finished(.medium, .practice(n), seconds: 600, usedNotes: false), style: .pixel, appearance: .night)
        }
        // A profile that never saw those solves, as when stickers were added after them.
        let freshRoot = profileRoot.deletingLastPathComponent().appendingPathComponent("fresh-profile")
        let fresh = ProfileStore(root: freshRoot)
        #expect(fresh.stickers.count == StickerCatalog.starters.count)
        let after = SudokuStore(root: storeRoot, today: { today }, profile: fresh)
        #expect(after.records.count == 10)

        let owed = Accomplishments.rewards(for: after.summary)
        let trophyStickers = after.trophies.keys.compactMap { StickerCatalog.trophyStickers[$0] }
        #expect(Set(owed.stickers + trophyStickers).isSubset(of: fresh.stickers.keys))
        #expect(Set(owed.titles).isSubset(of: fresh.titles.keys))
        // Spot checks: ten solves, ten night solves, ten ink solves, the pixel trophy, the first trophy.
        for id in ["solver", "owl", "ink", "controller", "star", "purist", "clean"] { #expect(fresh.hasSticker(id), "\(id)") }
        for id in ["owl", "ink"] { #expect(fresh.titles[id] != nil, "\(id)") }

        // Running it again grants nothing new.
        let unseen = fresh.unseen
        after.reconcileRewards()
        #expect(fresh.unseen == unseen)
    }
}

@Suite struct SavedGameCodingTests {
    @Test func roundTripsThroughJSON() throws {
        let puzzle = Generator.generate(seed: "coding", difficulty: .easy)
        var game = SavedGame(kind: .daily(today), puzzle: puzzle)
        let open = try #require((0..<81).first { puzzle.givens[$0] == 0 })
        let other = try #require((0..<81).last { puzzle.givens[$0] == 0 })
        game.values[open] = 7
        game.notes[other] = Board.bit(2) | Board.bit(9)
        game.elapsed = 123.5
        game.mistakes = 2
        game.hintsUsed = 1
        game.usedNotes = true
        game.autoNotes = true
        game.history = [Move(cells: [CellSnapshot(index: open, value: 0, notes: Board.bit(7))])]
        game.selected = nil

        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        let data = try encoder.encode(game)
        let decoded = try JSONDecoder().decode(SavedGame.self, from: data)
        #expect(try encoder.encode(decoded) == data)
        #expect(decoded.id == "daily:2026-12-02:easy")
        #expect(decoded.kind == .daily(today))
        #expect(decoded.values == game.values && decoded.notes == game.notes)
        #expect(decoded.givens == puzzle.givens && decoded.solution == puzzle.solution)
        #expect(decoded.history.first?.cells == game.history.first?.cells)
        #expect(decoded.selected == nil)
        #expect(decoded.updatedAt == game.updatedAt)

        let practice = SavedGame(kind: .practice(14), puzzle: puzzle)
        let back = try JSONDecoder().decode(SavedGame.self, from: encoder.encode(practice))
        #expect(back.kind == .practice(14))
        #expect(back.id == "practice:easy:14")
    }

    @Test func seedsKeepTheWebBuildsMediumDaily() {
        #expect(PuzzleSeed.seed(.daily(today), .medium) == "daily:2026-12-02")
        #expect(PuzzleSeed.seed(.daily(today), .hard) == "daily:2026-12-02:hard")
        #expect(PuzzleSeed.seed(.practice(3), .easy) == "practice:easy:3")
        #expect(PuzzleSeed.id(.daily(today), .medium) == "daily:2026-12-02:medium")
    }
}
