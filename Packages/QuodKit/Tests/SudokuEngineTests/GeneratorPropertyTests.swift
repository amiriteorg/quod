import Foundation
import Testing
@testable import SudokuEngine

/// Puzzles shared by the property tests below, composed once per level. Hard grids take most of a
/// second each in a debug build, so the seeds are composed side by side.
private enum Corpus {
    static let size = 20
    static let easy = make(.easy)
    static let medium = make(.medium)
    static let hard = make(.hard)

    static func puzzles(_ difficulty: Difficulty) -> [Puzzle] {
        switch difficulty {
        case .easy: easy
        case .medium: medium
        case .hard: hard
        }
    }

    private static func make(_ difficulty: Difficulty) -> [Puzzle] {
        let lock = NSLock()
        nonisolated(unsafe) var out = [Puzzle?](repeating: nil, count: size)
        DispatchQueue.concurrentPerform(iterations: size) { index in
            let puzzle = Generator.generate(seed: "property-\(difficulty.rawValue)-\(index)", difficulty: difficulty)
            lock.withLock { out[index] = puzzle }
        }
        return out.map { $0! }
    }
}

@Suite struct GeneratorPropertyTests {
    @Test(arguments: Difficulty.allCases)
    func fifteenSeedsAreUniqueConsistentAndAtTheirLevel(_ difficulty: Difficulty) {
        let maxClues = [Difficulty.easy: 50, .medium: 38, .hard: 32][difficulty]!
        for (index, puzzle) in Corpus.puzzles(difficulty).prefix(15).enumerated() {
            let label = "\(difficulty) #\(index)"
            #expect(puzzle.difficulty == difficulty, "\(label)")
            #expect(puzzle.seed == "property-\(difficulty.rawValue)-\(index)", "\(label)")
            #expect(Solver.countSolutions(puzzle.givens, limit: 2) == 1, "\(label) is not unique")
            #expect(Board.isCompleteAndValid(puzzle.solution), "\(label) has a broken solution")
            #expect((0..<81).allSatisfy { puzzle.givens[$0] == 0 || puzzle.givens[$0] == puzzle.solution[$0] },
                    "\(label) has a given that disagrees with its solution")
            #expect((22...maxClues).contains(puzzle.clueCount), "\(label) has \(puzzle.clueCount) clues")

            let graded = Grader.grade(puzzle.givens)
            #expect(graded.solved, "\(label) does not fall to the techniques")
            #expect(graded.difficulty == difficulty, "\(label) grades as \(String(describing: graded.difficulty))")
            #expect(graded.hardest == puzzle.hardest, "\(label)")
            #expect(graded.values == puzzle.solution, "\(label)")
        }
    }

    @Test func seedsGiveDifferentGrids() {
        for difficulty in Difficulty.allCases {
            let grids = Set(Corpus.puzzles(difficulty).map { Board.string($0.givens) })
            #expect(grids.count == Corpus.size)
        }
    }
}

@Suite struct HintChainTests {
    /// The hint banner shows at most this many steps; a longer chain falls back to revealing a cell.
    static let cap = 12

    /// From the givens to the full grid, every hint chain ends in a placement that matches the
    /// solution, and only its last step places a digit. Chains over the cap come back empty.
    @Test(arguments: Difficulty.allCases)
    func everyChainEndsInACorrectPlacement(_ difficulty: Difficulty) throws {
        var overCap = 0
        for (index, puzzle) in Corpus.puzzles(difficulty).enumerated() {
            var board = puzzle.givens
            var chains = 0
            while Board.clueCount(board) < 81 {
                let chain = Grader.stepsToNextPlacement(board, limit: 81)
                let placement = try #require(chain.last?.placement,
                                             "\(difficulty) #\(index): techniques stall at \(Board.string(board))")
                #expect(chain.dropLast().allSatisfy { $0.placement == nil })
                #expect(board[placement.cell] == 0)
                #expect(placement.digit == puzzle.solution[placement.cell],
                        "\(difficulty) #\(index): \(chain.last!.technique) placed a wrong digit")

                let capped = Grader.stepsToNextPlacement(board)
                if chain.count <= Self.cap {
                    #expect(capped == chain)
                } else {
                    #expect(capped.isEmpty, "A chain over the cap must not be cut short")
                    overCap += 1
                }
                board[placement.cell] = placement.digit
                chains += 1
            }
            #expect(board == puzzle.solution)
            #expect(chains == 81 - puzzle.clueCount)
        }
        if difficulty != .hard { #expect(overCap == 0, "\(difficulty) needed a chain over \(Self.cap) steps") }
    }

    @Test func aBrokenBoardHasNoChain() {
        var board = [Int](repeating: 0, count: 81)
        board[0] = 3
        board[80] = 3
        board[8] = 3 // same row as cell 0
        #expect(Grader.stepsToNextPlacement(board).isEmpty)
        #expect(Grader.stepsToNextPlacement([1, 2, 3]).isEmpty)
        #expect(Grader.hintSteps(board).isEmpty)
    }

    @Test(arguments: Difficulty.allCases)
    func prunedHintChainsAreShorterSoundAndComplete(_ difficulty: Difficulty) throws {
        var rawElimCount = 0
        var prunedElimCount = 0
        for (index, puzzle) in Corpus.puzzles(difficulty).prefix(10).enumerated() {
            var board = puzzle.givens
            while Board.clueCount(board) < 81 {
                let raw = Grader.stepsToNextPlacement(board, limit: 81)
                let pruned = Grader.hintSteps(board, limit: 81)
                let placement = try #require(pruned.last?.placement,
                                             "\(difficulty) #\(index): hintSteps stalled at \(Board.string(board))")
                #expect(pruned.count <= raw.count)
                #expect(placement.digit == puzzle.solution[placement.cell])
                #expect(pruned.dropLast().allSatisfy { step in
                    step.placement == nil && !step.eliminations.isEmpty && !step.patternCells.isEmpty && step.eliminationSummary != nil
                })
                #expect(!pruned.last!.nudge.isEmpty)
                #expect(!pruned.last!.digits.isEmpty)
                if pruned.last!.technique == .hiddenSingle {
                    #expect(!pruned.last!.unit.isEmpty)
                }
                rawElimCount += max(0, raw.count - 1)
                prunedElimCount += max(0, pruned.count - 1)
                board[placement.cell] = placement.digit
            }
            #expect(board == puzzle.solution)
        }
        if difficulty == .hard {
            #expect(prunedElimCount < rawElimCount, "Dependency pruning should trim unrelated eliminations on Hard puzzles")
        }
    }
}
