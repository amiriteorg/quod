import Foundation
import QuodCore

public extension SudokuStore {
    /// Any of today's dailies solved, which is when the daily reminder has nothing left to say today.
    var solvedADailyToday: Bool { !dailiesSolved(on: currentDay).isEmpty }
}
