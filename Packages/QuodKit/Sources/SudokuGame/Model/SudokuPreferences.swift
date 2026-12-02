import Foundation
import Observation

/// Sudoku-specific play settings.
@MainActor
@Observable
public final class SudokuPreferences {
    public static let shared = SudokuPreferences()

    @ObservationIgnored private let defaults: UserDefaults

    public var showTimer: Bool { didSet { defaults.set(showTimer, forKey: "sudoku.showTimer") } }
    /// Mark a wrong digit the moment it is written.
    public var checkMistakes: Bool { didSet { defaults.set(checkMistakes, forKey: "sudoku.checkMistakes") } }
    /// Wash the row, column and box of the selected cell.
    public var highlightHouse: Bool { didSet { defaults.set(highlightHouse, forKey: "sudoku.highlightHouse") } }
    /// Wash every cell and pencil mark holding the selected digit.
    public var highlightSame: Bool { didSet { defaults.set(highlightSame, forKey: "sudoku.highlightSame") } }
    /// Writing a digit removes it from pencil marks it can see.
    public var autoCleanNotes: Bool { didSet { defaults.set(autoCleanNotes, forKey: "sudoku.autoCleanNotes") } }
    /// Dim a number key once all nine are placed.
    public var dimFinishedDigits: Bool { didSet { defaults.set(dimFinishedDigits, forKey: "sudoku.dimFinishedDigits") } }

    public init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        func flag(_ key: String, _ fallback: Bool) -> Bool { defaults.object(forKey: key) as? Bool ?? fallback }
        showTimer = flag("sudoku.showTimer", true)
        checkMistakes = flag("sudoku.checkMistakes", true)
        highlightHouse = flag("sudoku.highlightHouse", true)
        highlightSame = flag("sudoku.highlightSame", true)
        autoCleanNotes = flag("sudoku.autoCleanNotes", true)
        dimFinishedDigits = flag("sudoku.dimFinishedDigits", true)
    }
}
