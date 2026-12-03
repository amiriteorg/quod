import Foundation
import SudokuEngine

public extension SavedGame {
    /// Every filled cell whose digit repeats in its row, column or box.
    ///
    /// Only the rules decide this, never the solution: a wrong digit that clashes with nothing is not
    /// here, and a right digit that a wrong one copies is. So it can be shown to purists who turn off
    /// "Mark mistakes" without giving anything away.
    var conflictingCells: Set<Int> {
        var cells = Set<Int>()
        for unit in Board.units {
            var seen: [Int: Int] = [:]
            for index in unit {
                let d = digit(at: index)
                guard d != 0 else { continue }
                if let first = seen[d] {
                    cells.insert(first)
                    cells.insert(index)
                } else {
                    seen[d] = index
                }
            }
        }
        return cells
    }
}
