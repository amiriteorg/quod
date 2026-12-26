import Foundation
import Testing
import QuodCore
import SudokuEngine
@testable import SudokuGame

private let today = Day(year: 2026, month: 12, day: 3)

/// "Export my data" and "Reset local progress".
@MainActor
@Suite struct ExportResetTests {
    private let root = FileManager.default.temporaryDirectory.appendingPathComponent("quod-export-\(UUID().uuidString)")

    private func defaults() -> UserDefaults { UserDefaults(suiteName: "test-\(UUID())")! }

    private func record(_ difficulty: Difficulty, _ kind: PuzzleKind, seconds: TimeInterval, hints: Int = 0) -> SolveRecord {
        SolveRecord(id: PuzzleSeed.id(kind, difficulty), kind: kind, difficulty: difficulty, seconds: seconds,
                    mistakes: 1, hints: hints, usedNotes: true, solvedOn: today,
                    finishedAt: Date(timeIntervalSince1970: 1_800_000_000 + seconds), style: .book, appearance: .night)
    }

    /// A store with two solves, a trophy, a practice number and a game in progress, all on disk.
    private func seededStore() -> SudokuStore {
        JSONStore<[SolveRecord]>(namespace: "sudoku", name: "records", root: root)
            .save([record(.hard, .practice(4), seconds: 1500, hints: 2), record(.easy, .daily(today), seconds: 240)])
        let profile = ProfileStore(root: root.appendingPathComponent("profile"))
        let store = SudokuStore(root: root, today: { today }, profile: profile)
        let game = SavedGame(kind: .practice(9), puzzle: Generator.generate(seed: "export", difficulty: .medium))
        store.save(game)
        return store
    }

    @Test func exportsRecordsMetaProfileAndSettings() throws {
        defer { try? FileManager.default.removeItem(at: root) }
        let store = seededStore()
        let settings = QuodSettings(defaults: defaults())
        settings.style = .pixel
        let prefs = SudokuPreferences(defaults: defaults())
        prefs.checkMistakes = false
        let reminder = DailyReminder(defaults: defaults())
        reminder.hour = 7
        let now = Date(timeIntervalSince1970: 1_801_000_000)

        let export = store.makeExport(settings: settings, prefs: prefs, reminder: reminder, now: now, appVersion: "1.1.0")

        #expect(export.format == "quod.export")
        #expect(export.version == 1)
        #expect(export.appVersion == "1.1.0")
        #expect(export.sudoku.records.map(\.seconds) == [240, 1500], "Oldest first")
        // Hard practice #4 is solved and no meta was saved, so the store resumes Hard at 5 rather than
        // reusing a number (SudokuStore.healPracticeNumbers); the others start at 1.
        #expect(export.sudoku.nextPractice == ["easy": 1, "medium": 1, "hard": 5])
        #expect(export.profile.look == store.profile.look)
        #expect(export.profile.stickers == store.profile.stickers)
        #expect(export.settings.style == .pixel)
        #expect(export.settings.numberFirst == false)
        #expect(!export.settings.checkMistakes)
        #expect(export.settings.highlightConflicts, "The effective value, not the raw choice")
        #expect(export.settings.reminder == .init(on: false, hour: 7, minute: 0))
    }

    @Test func encodesReadableJSONThatReadsBack() throws {
        defer { try? FileManager.default.removeItem(at: root) }
        let store = seededStore()
        let now = Date(timeIntervalSince1970: 1_801_000_000) // 2027-01-26T21:46:40Z
        let export = store.makeExport(settings: QuodSettings(defaults: defaults()), prefs: SudokuPreferences(defaults: defaults()),
                                      reminder: DailyReminder(defaults: defaults()), now: now, appVersion: nil)

        let data = try export.encoded()
        let json = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        #expect(Set(json.keys) == ["format", "version", "exportedAt", "sudoku", "profile", "settings"], "No app version when unknown")
        #expect(json["exportedAt"] as? String == "2027-01-26T21:46:40Z", "ISO 8601, not seconds since 2001")
        let text = try #require(String(data: data, encoding: .utf8))
        #expect(text.contains("\n  \"format\" : \"quod.export\""), "Pretty-printed with sorted keys")
        #expect(text.contains("\"solvedOn\" : \"2026-12-03\""), "Days read as dates")

        let back = try QuodExport.decode(data)
        #expect(back.sudoku.records.map(\.id) == export.sudoku.records.map(\.id))
        #expect(back.sudoku.records.map(\.hints) == [0, 2])
        #expect(back.exportedAt == now)
        #expect(back.settings == export.settings)
        #expect(back.profile.look == export.profile.look)
        #expect(try back.encoded() == data, "Stable: encoding twice gives the same bytes")
    }

    @Test func theFileIsNamedForTheDay() {
        let export = SudokuStore(root: root, today: { today }, profile: ProfileStore(root: root.appendingPathComponent("p")))
            .makeExport(settings: QuodSettings(defaults: defaults()), prefs: SudokuPreferences(defaults: defaults()),
                        reminder: DailyReminder(defaults: defaults()), now: today.date(), appVersion: nil)
        defer { try? FileManager.default.removeItem(at: root) }
        #expect(export.fileName == "Quod data 2026-12-03.json")
    }

    @Test func writesTheFileItShares() throws {
        defer { try? FileManager.default.removeItem(at: root) }
        let store = seededStore()
        let folder = root.appendingPathComponent("share")
        let export = store.makeExport(settings: QuodSettings(defaults: defaults()), prefs: SudokuPreferences(defaults: defaults()),
                                      reminder: DailyReminder(defaults: defaults()), now: today.date(), appVersion: nil)

        let url = try export.writeTemporaryFile(in: folder)
        #expect(url.lastPathComponent == "Quod data 2026-12-03.json")
        #expect(try QuodExport.decode(Data(contentsOf: url)).sudoku.records.count == 2)

        // A later export replaces the earlier file rather than piling up copies.
        _ = try export.writeTemporaryFile(in: folder)
        #expect(try FileManager.default.contentsOfDirectory(atPath: folder.path) == ["Quod data 2026-12-03.json"])
    }

    @Test func resetForgetsProgressButKeepsTheLook() throws {
        defer { try? FileManager.default.removeItem(at: root) }
        let store = seededStore()
        store.profile.unlock(stickers: ["star"])
        let stickers = store.profile.stickers
        _ = store.practiceNumber(.medium)
        #expect(store.records.count == 2)
        #expect(!store.games.isEmpty)

        store.resetProgress()

        #expect(store.records.isEmpty)
        #expect(store.games.isEmpty)
        #expect(store.trophies.isEmpty)
        #expect(store.currentStreak == 0)
        #expect(store.best(.easy) == nil)
        #expect(store.practiceNumber(.hard) == 1)
        #expect(store.profile.stickers == stickers, "Stickers and the look stay")

        let reopened = SudokuStore(root: root, today: { today }, profile: ProfileStore(root: root.appendingPathComponent("profile")))
        #expect(reopened.records.isEmpty, "Gone from disk too")
        #expect(reopened.games.isEmpty)
        #expect(reopened.profile.hasSticker("star"))
    }
}
