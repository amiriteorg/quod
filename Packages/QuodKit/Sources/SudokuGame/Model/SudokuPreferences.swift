import Foundation
import Observation

/// What the small counter under each number key shows.
public enum KeyCount: String, CaseIterable, Codable, Sendable, Identifiable {
    case remaining, placed, off

    public var id: String { rawValue }

    public var name: String {
        switch self {
        case .remaining: "Remaining"
        case .placed: "Placed"
        case .off: "Off"
        }
    }
}

/// Sudoku-specific play settings.
@MainActor
@Observable
public final class SudokuPreferences {
    public static let shared = SudokuPreferences()

    @ObservationIgnored private let defaults: UserDefaults

    public var showTimer: Bool { didSet { defaults.set(showTimer, forKey: "sudoku.showTimer") } }
    /// Mark a wrong digit the moment it is written.
    public var checkMistakes: Bool { didSet { defaults.set(checkMistakes, forKey: "sudoku.checkMistakes") } }
    /// Mark a digit that repeats in its row, column or box, by the rules alone (never the solution).
    /// Until the player chooses, it is on exactly when "Mark mistakes" is off.
    public var highlightConflicts: Bool {
        get { conflictsChoice ?? !checkMistakes }
        set { conflictsChoice = newValue }
    }
    private var conflictsChoice: Bool? { didSet { defaults.set(conflictsChoice, forKey: "sudoku.highlightConflicts") } }
    /// Wash the row, column and box of the selected cell.
    public var highlightHouse: Bool { didSet { defaults.set(highlightHouse, forKey: "sudoku.highlightHouse") } }
    /// Wash every cell and pencil mark holding the selected digit.
    public var highlightSame: Bool { didSet { defaults.set(highlightSame, forKey: "sudoku.highlightSame") } }
    /// Writing a digit removes it from pencil marks it can see.
    public var autoCleanNotes: Bool { didSet { defaults.set(autoCleanNotes, forKey: "sudoku.autoCleanNotes") } }
    /// Dim a number key once all nine are placed.
    public var dimFinishedDigits: Bool { didSet { defaults.set(dimFinishedDigits, forKey: "sudoku.dimFinishedDigits") } }
    /// Pick a number, then tap the cells it goes in, instead of picking the cell first.
    public var numberFirst: Bool { didSet { defaults.set(numberFirst, forKey: "sudoku.numberFirst") } }
    /// Whether the number keys count remaining, placed, or nothing.
    public var keyCount: KeyCount { didSet { defaults.set(keyCount.rawValue, forKey: "sudoku.keyCount") } }

    public init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        func flag(_ key: String, _ fallback: Bool) -> Bool { defaults.object(forKey: key) as? Bool ?? fallback }
        showTimer = flag("sudoku.showTimer", true)
        checkMistakes = flag("sudoku.checkMistakes", true)
        conflictsChoice = defaults.object(forKey: "sudoku.highlightConflicts") as? Bool
        highlightHouse = flag("sudoku.highlightHouse", true)
        highlightSame = flag("sudoku.highlightSame", true)
        autoCleanNotes = flag("sudoku.autoCleanNotes", true)
        dimFinishedDigits = flag("sudoku.dimFinishedDigits", true)
        numberFirst = flag("sudoku.numberFirst", false)
        keyCount = defaults.string(forKey: "sudoku.keyCount").flatMap(KeyCount.init) ?? .remaining
    }
}
