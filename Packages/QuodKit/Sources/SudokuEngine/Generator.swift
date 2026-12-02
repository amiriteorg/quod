/// A generated puzzle with its unique solution and the technique that sets its level.
public struct Puzzle: Sendable, Codable, Equatable {
    public var givens: [Int]
    public var solution: [Int]
    public var difficulty: Difficulty
    public var hardest: Technique?
    public var seed: String

    public var clueCount: Int { Board.clueCount(givens) }

    public init(givens: [Int], solution: [Int], difficulty: Difficulty, hardest: Technique?, seed: String) {
        self.givens = givens
        self.solution = solution
        self.difficulty = difficulty
        self.hardest = hardest
        self.seed = seed
    }
}

/// Composes puzzles on the device from a seed string.
///
/// A full grid is a band, stack, row, column and digit morph of one valid base grid. Clues are then
/// removed in symmetric pairs while the solution stays unique, and each candidate is graded by the
/// hardest technique a person needs. The same seed always gives the same puzzle, so a date can act
/// as a shared daily with no server.
public enum Generator {
    /// Bumping this changes every puzzle. It is part of the seed, so keep it stable.
    public static let version = "sudoku-v1"

    private static let base: [Int] = [
        1, 2, 3, 4, 5, 6, 7, 8, 9, 4, 5, 6, 7, 8, 9, 1, 2, 3, 7, 8, 9, 1, 2, 3, 4, 5, 6, 2, 3, 4, 5, 6, 7,
        8, 9, 1, 5, 6, 7, 8, 9, 1, 2, 3, 4, 8, 9, 1, 2, 3, 4, 5, 6, 7, 3, 4, 5, 6, 7, 8, 9, 1, 2, 6, 7, 8, 9,
        1, 2, 3, 4, 5, 9, 1, 2, 3, 4, 5, 6, 7, 8,
    ]

    /// Reject puzzles that are still too full to feel like their level.
    private static func maxClues(_ difficulty: Difficulty) -> Int {
        switch difficulty {
        case .easy: 50
        case .medium: 38
        case .hard: 32
        }
    }

    public static var baseIsValid: Bool { Board.isCompleteAndValid(base) }

    public static func generate(seed: String, difficulty: Difficulty) -> Puzzle {
        let key = "\(version)|\(difficulty.rawValue)|\(seed)"
        // The first 36 attempts match the original web build. Later ones are a safety net that,
        // in practice, is never reached.
        for attempt in 0..<400 {
            var rng = SeededRandom(seed: "\(key)|\(attempt)")
            let solution = morph(&rng)
            if let dug = dig(solution, &rng, target: difficulty) {
                return Puzzle(givens: dug.puzzle, solution: solution, difficulty: difficulty, hardest: dug.technique, seed: seed)
            }
        }
        preconditionFailure("Could not compose a \(difficulty) puzzle for \(seed)")
    }

    private static func morph(_ rng: inout SeededRandom) -> [Int] {
        let map = [0] + rng.shuffled([1, 2, 3, 4, 5, 6, 7, 8, 9])
        let bands = rng.shuffled([0, 1, 2])
        let rowsInBand = (0..<3).map { _ in rng.shuffled([0, 1, 2]) }
        var rows: [Int] = []
        for band in bands { for row in rowsInBand[band] { rows.append(band * 3 + row) } }
        let stacks = rng.shuffled([0, 1, 2])
        let colsInStack = (0..<3).map { _ in rng.shuffled([0, 1, 2]) }
        var cols: [Int] = []
        for stack in stacks { for col in colsInStack[stack] { cols.append(stack * 3 + col) } }
        let transpose = rng.next() < 0.5
        var out = [Int](repeating: 0, count: 81)
        for row in 0..<9 {
            for col in 0..<9 {
                let value = map[base[rows[row] * 9 + cols[col]]]
                out[transpose ? col * 9 + row : row * 9 + col] = value
            }
        }
        return out
    }

    private static func removalOrder(_ rng: inout SeededRandom) -> [Int] {
        var pairs: [[Int]] = (0..<40).map { [$0, 80 - $0] }
        pairs.append([40])
        rng.shuffle(&pairs)
        return pairs.flatMap { $0 }
    }

    private static func dig(_ solution: [Int], _ rng: inout SeededRandom, target: Difficulty) -> (puzzle: [Int], technique: Technique?)? {
        var values = solution
        var saved: (puzzle: [Int], technique: Technique?)?
        var misses = 0

        for cell in removalOrder(&rng) {
            if values[cell] == 0 { continue }
            let previous = values[cell]
            values[cell] = 0
            if Solver.countSolutions(values, limit: 2) != 1 {
                values[cell] = previous
                continue
            }
            let graded = Grader.grade(values)
            guard graded.solved, let level = graded.difficulty, let gradedValues = graded.values else {
                values[cell] = previous
                misses += 1
                if misses > 28 { break }
                continue
            }
            if gradedValues != solution {
                values[cell] = previous
                misses += 1
                continue
            }
            misses = 0
            let clues = Board.clueCount(values)
            if level == target {
                saved = (values, graded.hardest)
                // Easy keeps going until a hidden single is actually needed, then stops so the
                // grid stays approachable. Medium stops once pairs or pointing show up. Hard stops
                // at the first deeper technique.
                let easyReady = target == .easy && ((graded.hardest == .hiddenSingle && clues <= 34) || clues <= 30)
                if easyReady || (target == .medium && clues <= 32) || target == .hard { break }
            } else if saved != nil && target == .easy && level != .easy {
                break
            } else if saved != nil && target == .medium && level == .hard {
                break
            }
            if clues <= 22 { break }
        }

        guard let saved else { return nil }
        let clues = Board.clueCount(saved.puzzle)
        if clues > maxClues(target) || clues < 22 { return nil }
        return saved
    }
}
