import Foundation
import QuodCore
import SudokuEngine

/// When Quod may ask for an App Store rating: only right after something went well, and rarely.
///
/// The moment is finishing a full daily set (Easy, Medium and Hard of one day) without a single hint,
/// from the third such set on, at most once per app version. Apple rate-limits the prompt as well.
public enum ReviewMilestone {
    public static let threshold = 3

    /// Days whose three dailies were all solved without a hint.
    public static func cleanFullSets(_ records: [SolveRecord]) -> Int {
        var levels: [Day: Set<Difficulty>] = [:]
        for record in records where record.hints == 0 {
            if let day = record.kind.day { levels[day, default: []].insert(record.difficulty) }
        }
        return levels.values.filter { $0.count == Difficulty.allCases.count }.count
    }

    /// True when the latest solve completed a clean full set, there are now at least three, and this
    /// version of the app has not asked yet.
    public static func shouldAsk(setsBefore: Int, setsAfter: Int, askedVersion: String?, currentVersion: String) -> Bool {
        setsAfter > setsBefore && setsAfter >= threshold && askedVersion != currentVersion
    }
}
