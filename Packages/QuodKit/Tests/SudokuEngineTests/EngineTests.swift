import Foundation
import Testing
@testable import SudokuEngine

/// Output of the original TypeScript engine for the same seeds. Matching it keeps dailies stable
/// for players moving from the web build.
private let fixtures: [(seed: String, difficulty: Difficulty, puzzle: String, solution: String, hardest: Technique)] = [
    ("daily:2026-12-01", .medium,
     "548000003000000005000000690000300956000102000483000002032000000900000000700200549",
     "548961273169723485327845691271384956695172834483596712832459167954617328716238549", .nakedPair),
    ("daily:2026-12-02", .medium,
     "000003008000007010070100630920300070000019000060008021058001040092600000300870000",
     "219463758634587219875192634921346875587219463463758921758921346192634587346875192", .nakedPair),
    ("suite-easy-0", .easy,
     "000490300201007000040001500850040000069102750010050064008900010000800406000013000",
     "785496321231587649946321587857649132469132758312758964578964213123875496694213875", .hiddenSingle),
    ("suite-hard-0", .hard,
     "000800904000040020005207083000305200900000001004018000030904600060050000200000010",
     "672831954318549726495267183186395247953472861724618539531924678867153492249786315", .yWing),
    ("suite-medium-1", .medium,
     "800000520000070019601400000010200480000700000078003050000000200150040030084000005",
     "837916524542378619691425873316259487925784361478163952763591248159842736284637195", .pointing),
]

@Suite struct GeneratorTests {
    @Test func baseGridIsValid() {
        #expect(Generator.baseIsValid)
    }

    @Test func randomStreamMatchesReference() {
        // FNV-1a("a") is a published test vector.
        #expect(SeededRandom.fnv1a("a") == 0xE40C_292C)
        var rng = SeededRandom(state: 1)
        let first = rng.next()
        #expect(first >= 0 && first < 1)
    }

    @Test(arguments: 0..<fixtures.count)
    func matchesTheWebBuild(_ index: Int) {
        let fixture = fixtures[index]
        let puzzle = Generator.generate(seed: fixture.seed, difficulty: fixture.difficulty)
        #expect(Board.string(puzzle.givens) == fixture.puzzle)
        #expect(Board.string(puzzle.solution) == fixture.solution)
        #expect(puzzle.hardest == fixture.hardest)
    }

    @Test func isDeterministic() {
        let a = Generator.generate(seed: "daily:2027-01-01", difficulty: .hard)
        let b = Generator.generate(seed: "daily:2027-01-01", difficulty: .hard)
        #expect(a == b)
        let c = Generator.generate(seed: "daily:2027-01-02", difficulty: .hard)
        #expect(a.givens != c.givens)
    }

    @Test(arguments: Difficulty.allCases)
    func everyPuzzleIsUniqueAndGradesAtItsLevel(_ difficulty: Difficulty) {
        let clock = ContinuousClock()
        var puzzles: [Puzzle] = []
        let elapsed = clock.measure {
            puzzles = (0..<6).map { Generator.generate(seed: "suite-\(difficulty.rawValue)-\($0)", difficulty: difficulty) }
        }
        print("\(difficulty): \(elapsed) for 6 —", puzzles.map { "\($0.clueCount) clues, \($0.hardest?.rawValue ?? "given")" }.joined(separator: " · "))
        for puzzle in puzzles {
            #expect(Solver.countSolutions(puzzle.givens, limit: 2) == 1)
            #expect(Board.isCompleteAndValid(puzzle.solution))
            let graded = Grader.grade(puzzle.givens)
            #expect(graded.solved)
            #expect(graded.difficulty == difficulty)
            #expect(graded.values == puzzle.solution)
            for index in 0..<81 where puzzle.givens[index] != 0 {
                #expect(puzzle.givens[index] == puzzle.solution[index])
            }
        }
    }

    @Test func levelsAreRealCeilings() {
        let easy = Generator.generate(seed: "ceiling-easy", difficulty: .easy)
        let medium = Generator.generate(seed: "ceiling-medium", difficulty: .medium)
        let hard = Generator.generate(seed: "ceiling-hard", difficulty: .hard)
        // Easy falls to singles alone.
        #expect(Grader.grade(easy.givens, upTo: .hiddenSingle).solved)
        // Medium cannot be finished with singles, but can with pairs and pointing.
        #expect(!Grader.grade(medium.givens, upTo: .hiddenSingle).solved)
        #expect(Grader.grade(medium.givens, upTo: .claiming).solved)
        // Hard cannot be finished without the harder techniques.
        #expect(!Grader.grade(hard.givens, upTo: .claiming).solved)
        #expect(Grader.grade(hard.givens).solved)
    }
}

@Suite struct GraderTests {
    @Test func nextStepNamesASingleOnAnEasyGrid() throws {
        let puzzle = Generator.generate(seed: "hint", difficulty: .easy)
        let step = try #require(Grader.nextStep(puzzle.givens))
        #expect(step.technique <= .hiddenSingle)
        let placement = try #require(step.placement)
        #expect(puzzle.solution[placement.cell] == placement.digit)
    }

    @Test func nextStepRefusesABrokenBoard() {
        var board = [Int](repeating: 0, count: 81)
        board[0] = 5
        board[1] = 5
        #expect(Grader.nextStep(board) == nil)
    }

    @Test func solverCountsMultipleSolutions() {
        #expect(Solver.countSolutions([Int](repeating: 0, count: 81), limit: 2) == 2)
    }

    @Test func xWingEliminates() throws {
        // In rows 1 and 9, digit 1 can only sit in columns 1 and 9, so it leaves those columns elsewhere.
        // Row 5 has a third spot, so it is not part of the wing.
        var values = [Int](repeating: 0, count: 81)
        var cand = [UInt16](repeating: Board.all & ~Board.bit(1), count: 81)
        for cell in [0, 8, 72, 80, 36, 40, 44] { cand[cell] = Board.all }
        let step = try #require(Grader.apply(.xWing, values: &values, candidates: &cand))
        #expect(step.technique == .xWing)
        #expect(cand[36] & Board.bit(1) == 0)
        #expect(cand[44] & Board.bit(1) == 0)
        #expect(cand[0] & Board.bit(1) != 0)
    }
}
