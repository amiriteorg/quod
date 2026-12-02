import Foundation
import Testing
@testable import SudokuEngine

/// A known puzzle with one solution (the `suite-easy-0` fixture).
private let puzzleText = "000490300201007000040001500850040000069102750010050064008900010000800406000013000"
private let solutionText = "785496321231587649946321587857649132469132758312758964578964213123875496694213875"

@Suite struct BoardTests {
    @Test func everyCellHasTwentyPeers() {
        for cell in 0..<81 {
            let peers = Board.peers[cell]
            #expect(peers.count == 20)
            #expect(!peers.contains(cell))
            #expect(Set(peers).count == 20)
            #expect(peers.allSatisfy { Board.sees(cell, $0) })
        }
        #expect(!Board.sees(0, 0))
    }

    @Test func twentySevenUnitsCoverTheGridThreeTimes() {
        #expect(Board.units.count == 27)
        #expect(Board.units.allSatisfy { $0.count == 9 && Set($0).count == 9 })
        var hits = [Int](repeating: 0, count: 81)
        for unit in Board.units { for cell in unit { hits[cell] += 1 } }
        #expect(hits.allSatisfy { $0 == 3 })
        // Rows, then columns, then boxes.
        #expect(Board.units[0] == Array(0..<9))
        #expect(Board.units[9] == stride(from: 0, to: 81, by: 9).map { $0 })
        #expect(Board.units[18] == [0, 1, 2, 9, 10, 11, 18, 19, 20])
        #expect(Board.unitName(Board.units[4]) == "row 5")
        #expect(Board.unitName(Board.units[9 + 2]) == "column 3")
        #expect(Board.unitName(Board.units[18 + 8]) == "box 9")
    }

    @Test func geometryOfOneCell() {
        // Row 5, column 8 sits in box 6 (0-based: row 4, col 7, box 5).
        let cell = 4 * 9 + 7
        #expect(Board.row(cell) == 4)
        #expect(Board.col(cell) == 7)
        #expect(Board.box(cell) == 5)
        #expect(Board.boxes[5].contains(cell))
    }

    @Test func masksAndDigits() {
        let mask = Board.bit(1) | Board.bit(5) | Board.bit(9)
        #expect(Board.digits(in: mask) == [1, 5, 9])
        #expect(Board.count(mask) == 3)
        #expect(Board.digit(ofSingle: Board.bit(7)) == 7)
        #expect(Board.digits(in: Board.all) == Array(1...9))
        #expect(Board.digits(in: 0).isEmpty)
    }

    @Test func combinationsAreLexicographic() {
        let pairs = Board.combinations([1, 2, 3, 4], 2)
        #expect(pairs == [[1, 2], [1, 3], [1, 4], [2, 3], [2, 4], [3, 4]])
        #expect(Board.combinations(Array(0..<9), 3).count == 84)
        #expect(Board.combinations([1, 2], 3).isEmpty)
    }

    @Test func parseAndStringRoundTrip() throws {
        let values = try #require(Board.parse(puzzleText))
        #expect(values.count == 81)
        #expect(Board.string(values) == puzzleText)
        // Dots read as empty cells and come back as zeros.
        let dotted = puzzleText.replacingOccurrences(of: "0", with: ".")
        #expect(Board.parse(dotted) == values)
        #expect(Board.clueCount(values) == puzzleText.filter { $0 != "0" }.count)
    }

    @Test func parseRejectsTheWrongLength() {
        #expect(Board.parse(String(puzzleText.dropLast())) == nil)
        #expect(Board.parse(puzzleText + "1") == nil)
        #expect(Board.parse("") == nil)
    }

    @Test func completeAndValidAcceptsOnlyAFinishedGrid() throws {
        let solution = try #require(Board.parse(solutionText))
        #expect(Board.isCompleteAndValid(solution))

        var withZero = solution
        withZero[40] = 0
        #expect(!Board.isCompleteAndValid(withZero))

        var duplicate = solution
        duplicate[1] = duplicate[0]
        #expect(!Board.isCompleteAndValid(duplicate))

        // Swapping two cells keeps the row legal but breaks their columns.
        var swapped = solution
        swapped.swapAt(0, 1)
        #expect(!Board.isCompleteAndValid(swapped))

        var outOfRange = solution
        outOfRange[0] = 10
        #expect(!Board.isCompleteAndValid(outOfRange))

        #expect(!Board.isCompleteAndValid(Array(solution.dropLast())))
    }
}

@Suite struct SolverTests {
    /// "`limit` means at least this many": the count stops at the limit instead of overshooting it.
    @Test(arguments: 1...6)
    func limitIsRespectedOnAnOpenBoard(_ limit: Int) {
        let empty = [Int](repeating: 0, count: 81)
        #expect(Solver.countSolutions(empty, limit: limit) == limit)
        var sparse = empty
        sparse[0] = 1
        sparse[40] = 5
        sparse[80] = 9
        #expect(Solver.countSolutions(sparse, limit: limit) == limit)
    }

    @Test func aUniquePuzzleHasOneSolution() throws {
        let puzzle = try #require(Board.parse(puzzleText))
        #expect(Solver.countSolutions(puzzle, limit: 2) == 1)
        #expect(Solver.solve(puzzle).map(Board.string) == solutionText)
        let solution = try #require(Board.parse(solutionText))
        #expect(Solver.solve(solution) == solution)
    }

    @Test func duplicateGivensHaveNoSolution() {
        var board = [Int](repeating: 0, count: 81)
        board[0] = 5
        board[8] = 5
        #expect(Solver.countSolutions(board) == 0)
        #expect(Solver.solve(board) == nil)
    }

    @Test func aCellWithNoCandidatesHasNoSolution() {
        // Row 1 holds 1–8 in columns 2–9 and the 9 sits just below the first cell, so the first
        // cell has nothing left although no given repeats.
        var board = [Int](repeating: 0, count: 81)
        for col in 1..<9 { board[col] = col }
        board[9] = 9
        #expect(Solver.countSolutions(board) == 0)
    }

    @Test func outOfRangeValuesHaveNoSolution() {
        var board = [Int](repeating: 0, count: 81)
        board[3] = 12
        #expect(Solver.countSolutions(board) == 0)
    }

    @Test func severalSolutionsSolveToNil() {
        #expect(Solver.solve([Int](repeating: 0, count: 81)) == nil)
    }
}

@Suite struct TechniqueOrderTests {
    @Test func levelsFollowTheTechniqueOrder() {
        #expect(Technique.allCases.map(\.rank) == Array(1...Technique.allCases.count))
        #expect(Technique.nakedSingle < .hiddenSingle)
        #expect(Technique.claiming < .nakedTriple)
        #expect(Technique.allCases.filter { $0.difficulty == .easy } == [.nakedSingle, .hiddenSingle])
        #expect(Technique.allCases.filter { $0.difficulty == .medium } == [.nakedPair, .hiddenPair, .pointing, .claiming])
        #expect(Technique.allCases.filter { $0.difficulty == .hard } == [.nakedTriple, .hiddenTriple, .xWing, .yWing, .swordfish])
    }

    @Test func candidatesReflectTheGivens() throws {
        let puzzle = try #require(Board.parse(puzzleText))
        let cand = try #require(Grader.candidates(puzzle))
        let solution = try #require(Board.parse(solutionText))
        for cell in 0..<81 {
            if puzzle[cell] != 0 {
                #expect(cand[cell] == 0)
            } else {
                #expect(cand[cell] & Board.bit(solution[cell]) != 0)
                for peer in Board.peers[cell] where puzzle[peer] != 0 {
                    #expect(cand[cell] & Board.bit(puzzle[peer]) == 0)
                }
            }
        }
        var broken = puzzle
        broken[0] = 4 // already in row 1
        #expect(Grader.candidates(broken) == nil)
    }
}
