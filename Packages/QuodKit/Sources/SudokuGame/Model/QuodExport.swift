import Foundation
import QuodCore
import SudokuEngine

/// Everything Quod keeps about you on this device, as one JSON file you can take with you.
///
/// Version 1 holds solve records, trophies and practice numbering, the profile look with its stickers
/// and titles, and every setting. Games in progress are left out: they carry their solutions.
public struct QuodExport: Codable, Sendable {
    public static let formatName = "quod.export"
    public static let currentVersion = 1

    public var format: String
    public var version: Int
    public var exportedAt: Date
    public var appVersion: String?
    public var sudoku: Sudoku
    public var profile: Profile
    public var settings: Settings

    public struct Sudoku: Codable, Sendable {
        public var records: [SolveRecord]
        public var trophies: [String: Date]
        /// The next practice number per level.
        public var nextPractice: [String: Int]
    }

    public struct Profile: Codable, Sendable {
        public var look: ProfileLook
        public var stickers: [String: Date]
        public var titles: [String: Date]
    }

    public struct Settings: Codable, Equatable, Sendable {
        public var style: BoardStyle
        public var appearance: Appearance
        public var tint: Tint
        public var haptics: Bool
        public var showTimer: Bool
        public var checkMistakes: Bool
        public var highlightConflicts: Bool
        public var highlightHouse: Bool
        public var highlightSame: Bool
        public var autoCleanNotes: Bool
        public var dimFinishedDigits: Bool
        public var keyCount: KeyCount
        /// Missing from exports made before number-first input.
        public var numberFirst: Bool?
        public var reminder: Reminder

        public struct Reminder: Codable, Equatable, Sendable {
            public var on: Bool
            public var hour: Int
            public var minute: Int
        }
    }

    /// Pretty, key-sorted JSON with ISO 8601 dates, so the file reads well and diffs cleanly.
    public func encoded() throws -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]
        encoder.dateEncodingStrategy = .iso8601
        return try encoder.encode(self)
    }

    public static func decode(_ data: Data) throws -> QuodExport {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        return try decoder.decode(QuodExport.self, from: data)
    }

    /// `Quod data 2026-12-03.json`.
    public var fileName: String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .current
        return "Quod data \(Day(exportedAt, calendar: calendar).key).json"
    }
}

@MainActor
public extension SudokuStore {
    /// This device's Quod data as of `now`.
    func makeExport(settings: QuodSettings = .shared, prefs: SudokuPreferences = .shared,
                    reminder: DailyReminder = .shared, now: Date = Date(),
                    appVersion: String? = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String) -> QuodExport {
        QuodExport(
            format: QuodExport.formatName,
            version: QuodExport.currentVersion,
            exportedAt: now,
            appVersion: appVersion,
            sudoku: .init(
                records: records.sorted { $0.finishedAt < $1.finishedAt },
                trophies: trophies,
                nextPractice: Dictionary(uniqueKeysWithValues: Difficulty.allCases.map { ($0.rawValue, practiceNumber($0)) })),
            profile: .init(look: profile.look, stickers: profile.stickers, titles: profile.titles),
            settings: .init(
                style: settings.style, appearance: settings.appearance, tint: settings.tint, haptics: settings.haptics,
                showTimer: prefs.showTimer, checkMistakes: prefs.checkMistakes, highlightConflicts: prefs.highlightConflicts,
                highlightHouse: prefs.highlightHouse, highlightSame: prefs.highlightSame,
                autoCleanNotes: prefs.autoCleanNotes, dimFinishedDigits: prefs.dimFinishedDigits, keyCount: prefs.keyCount,
                numberFirst: prefs.numberFirst,
                reminder: .init(on: reminder.isOn, hour: reminder.hour, minute: reminder.minute)))
    }
}

public extension QuodExport {
    /// Write the file to share, in a temporary folder of its own, replacing any earlier export.
    func writeTemporaryFile(in folder: URL = FileManager.default.temporaryDirectory
        .appendingPathComponent("QuodExport", isDirectory: true)) throws -> URL {
        try? FileManager.default.removeItem(at: folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let url = folder.appendingPathComponent(fileName)
        try encoded().write(to: url, options: [.atomic])
        return url
    }
}
