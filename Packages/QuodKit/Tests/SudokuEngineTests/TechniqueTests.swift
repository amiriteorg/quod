import Testing
@testable import SudokuEngine

/// Each named technique on a hand-built candidate grid. Every grid starts open (all nine candidates
/// everywhere, no digits) and is then narrowed to exactly the pattern under test.
private struct Grid {
    var values = [Int](repeating: 0, count: 81)
    var cand = [UInt16](repeating: Board.all, count: 81)

    static func cell(_ row: Int, _ col: Int) -> Int { (row - 1) * 9 + (col - 1) }

    mutating func remove(_ digit: Int, from cells: [Int]) {
        for cell in cells { cand[cell] &= ~Board.bit(digit) }
    }

    mutating func set(_ cell: Int, _ digits: Int...) {
        cand[cell] = digits.reduce(0) { $0 | Board.bit($1) }
    }

    func has(_ digit: Int, at cell: Int) -> Bool { cand[cell] & Board.bit(digit) != 0 }

    mutating func apply(_ technique: Technique) -> Step? {
        Grader.apply(technique, values: &values, candidates: &cand)
    }
}

@Suite struct TechniqueTests {
    @Test func nakedSingle() throws {
        var grid = Grid()
        let target = Grid.cell(2, 2)
        grid.set(target, 4)
        let found = grid.apply(.nakedSingle)
        let step = try #require(found)
        #expect(step.technique == .nakedSingle)
        #expect(step.placement == .init(cell: target, digit: 4))
        #expect(grid.values[target] == 4)
        #expect(grid.cand[target] == 0)
        // Placing clears the digit from every peer and nothing else.
        #expect(Board.peers[target].allSatisfy { !grid.has(4, at: $0) })
        #expect(grid.has(4, at: Grid.cell(9, 9)))
    }

    @Test func hiddenSingle() throws {
        var grid = Grid()
        let target = Grid.cell(1, 4)
        grid.remove(7, from: Board.rows[0].filter { $0 != target })
        let found = grid.apply(.hiddenSingle)
        let step = try #require(found)
        #expect(step.technique == .hiddenSingle)
        #expect(step.placement == .init(cell: target, digit: 7))
        #expect(step.text.contains("row 1"))
        #expect(grid.values[target] == 7)
    }

    @Test func nakedPair() throws {
        var grid = Grid()
        let pair = [Grid.cell(1, 1), Grid.cell(1, 2)]
        for cell in pair { grid.set(cell, 1, 2) }
        let found = grid.apply(.nakedPair)
        let step = try #require(found)
        #expect(step.technique == .nakedPair)
        #expect(step.placement == nil)
        #expect(Array(step.cells.prefix(2)) == pair)
        for cell in Board.rows[0] where !pair.contains(cell) {
            #expect(!grid.has(1, at: cell) && !grid.has(2, at: cell))
            #expect(grid.has(3, at: cell))
        }
        for cell in pair { #expect(grid.cand[cell] == Board.bit(1) | Board.bit(2)) }
        // The row went first, so the shared box is left for a later step.
        #expect(grid.has(1, at: Grid.cell(2, 1)))
    }

    @Test func hiddenPair() throws {
        var grid = Grid()
        let pair = [Grid.cell(1, 1), Grid.cell(1, 2)]
        for digit in [1, 2] { grid.remove(digit, from: Board.rows[0].filter { !pair.contains($0) }) }
        let found = grid.apply(.hiddenPair)
        let step = try #require(found)
        #expect(step.technique == .hiddenPair)
        #expect(step.text.contains("1 and 2"))
        for cell in pair { #expect(grid.cand[cell] == Board.bit(1) | Board.bit(2)) }
        #expect(grid.cand[Grid.cell(1, 3)] == Board.all & ~(Board.bit(1) | Board.bit(2)))
    }

    @Test func nakedTriple() throws {
        var grid = Grid()
        grid.set(Grid.cell(1, 1), 1, 2)
        grid.set(Grid.cell(1, 2), 2, 3)
        grid.set(Grid.cell(1, 3), 1, 3)
        let found = grid.apply(.nakedTriple)
        let step = try #require(found)
        #expect(step.technique == .nakedTriple)
        for cell in Board.rows[0].dropFirst(3) {
            #expect(!grid.has(1, at: cell) && !grid.has(2, at: cell) && !grid.has(3, at: cell))
        }
        let pair = grid.apply(.nakedPair)
        #expect(pair == nil, "Three two-candidate cells over three digits are not a pair")
    }

    @Test func pointing() throws {
        // In box 1, digit 5 only sits in row 1, so it leaves the rest of row 1.
        var grid = Grid()
        let boxCells = Board.boxes[0]
        grid.remove(5, from: boxCells.filter { Board.row($0) != 0 })
        let found = grid.apply(.pointing)
        let step = try #require(found)
        #expect(step.technique == .pointing)
        #expect(step.text == "In box 1, 5 points along row 1.")
        for col in 4...9 { #expect(!grid.has(5, at: Grid.cell(1, col))) }
        for col in 1...3 { #expect(grid.has(5, at: Grid.cell(1, col))) }
        #expect(grid.has(5, at: Grid.cell(4, 1)))
    }

    @Test func claiming() throws {
        // In row 1, digit 6 only sits in box 1, so it leaves the rest of box 1.
        var grid = Grid()
        let row = Board.rows[0]
        grid.remove(6, from: row.filter { Board.box($0) != 0 || Board.col($0) == 2 })
        let found = grid.apply(.claiming)
        let step = try #require(found)
        #expect(step.technique == .claiming)
        #expect(step.text == "In row 1, 6 is claimed by box 1.")
        for cell in Board.boxes[0] where Board.row(cell) != 0 { #expect(!grid.has(6, at: cell)) }
        #expect(grid.has(6, at: Grid.cell(1, 1)) && grid.has(6, at: Grid.cell(1, 2)))
        #expect(grid.has(6, at: Grid.cell(4, 1)))
    }

    @Test func xWingOnColumns() throws {
        // In columns 1 and 9, digit 3 only sits in rows 2 and 8, so it leaves those rows elsewhere.
        var grid = Grid()
        for col in [0, 8] {
            grid.remove(3, from: Board.cols[col].filter { ![1, 7].contains(Board.row($0)) })
        }
        let found = grid.apply(.xWing)
        let step = try #require(found)
        #expect(step.technique == .xWing)
        #expect(step.text.contains("columns"))
        for col in 2...8 {
            #expect(!grid.has(3, at: Grid.cell(2, col)))
            #expect(!grid.has(3, at: Grid.cell(8, col)))
        }
        #expect(grid.has(3, at: Grid.cell(2, 1)) && grid.has(3, at: Grid.cell(8, 9)))
        #expect(grid.has(3, at: Grid.cell(5, 5)))
    }

    @Test func yWing() throws {
        // Pivot r1c1 {1,2}; wings r1c5 {1,3} and r5c1 {2,3}. Whatever the pivot is, one wing is 3,
        // so r5c5, which sees both wings, cannot be 3.
        var grid = Grid()
        let pivot = Grid.cell(1, 1), left = Grid.cell(1, 5), right = Grid.cell(5, 1), target = Grid.cell(5, 5)
        grid.set(pivot, 1, 2)
        grid.set(left, 1, 3)
        grid.set(right, 2, 3)
        let found = grid.apply(.yWing)
        let step = try #require(found)
        #expect(step.technique == .yWing)
        #expect(step.cells == [pivot, left, right, target])
        #expect(!grid.has(3, at: target))
        #expect(grid.cand[target] == Board.all & ~Board.bit(3))
        #expect(grid.has(3, at: left) && grid.has(3, at: right))
    }

    @Test func swordfish() throws {
        // Digit 1 in rows 1, 5 and 9 is limited to columns 1, 5 and 9 (two spots per row, so no
        // X-Wing hides inside), which clears 1 from those columns in every other row.
        var grid = Grid()
        let spots: [Int: [Int]] = [0: [0, 4], 4: [4, 8], 8: [0, 8]]
        for (row, cols) in spots {
            grid.remove(1, from: Board.rows[row].filter { !cols.contains(Board.col($0)) })
        }
        var fishless = grid
        let wing = fishless.apply(.xWing)
        #expect(wing == nil)

        let found = grid.apply(.swordfish)

        let step = try #require(found)
        #expect(step.technique == .swordfish)
        for row in 1...9 where ![1, 5, 9].contains(row) {
            for col in [1, 5, 9] { #expect(!grid.has(1, at: Grid.cell(row, col))) }
            #expect(grid.has(1, at: Grid.cell(row, 2)))
        }
        #expect(grid.has(1, at: Grid.cell(1, 1)) && grid.has(1, at: Grid.cell(5, 9)))
    }

    @Test func nothingToDoLeavesTheGridAlone() {
        var grid = Grid()
        let before = grid.cand
        for technique in Technique.allCases {
            let step = grid.apply(technique)
            #expect(step == nil, "\(technique) fired on an open grid")
        }
        #expect(grid.cand == before)
        #expect(grid.values.allSatisfy { $0 == 0 })
    }

    @Test func aContradictionIsReportedAsNoStepAndChangesNothing() {
        // Two peers that can only be 4: placing one empties the other.
        var grid = Grid()
        grid.set(Grid.cell(1, 1), 4)
        grid.set(Grid.cell(1, 2), 4)
        let before = grid
        let step = grid.apply(.nakedSingle)
        #expect(step == nil)
        #expect(grid.cand == before.cand)
        #expect(grid.values == before.values)
    }

    @Test func structuredMetadataIsPopulatedForEliminationsAndSingles() throws {
        // Naked pair populates unit, patternCells, patternMarks, digits, and exact eliminations.
        var pairGrid = Grid()
        let p1 = Grid.cell(1, 1), p2 = Grid.cell(1, 2)
        pairGrid.set(p1, 1, 2)
        pairGrid.set(p2, 1, 2)
        let foundPair = pairGrid.apply(.nakedPair)
        let pairStep = try #require(foundPair)
        #expect(pairStep.unit == Board.rows[0])
        #expect(pairStep.patternCells == [p1, p2])
        #expect(pairStep.digits == [1, 2])
        #expect(pairStep.patternMarks[p1] == (Board.bit(1) | Board.bit(2)))
        #expect(pairStep.patternMarks[p2] == (Board.bit(1) | Board.bit(2)))
        #expect(pairStep.affectedCells.count == 7)
        #expect(pairStep.eliminations.count == 14)
        #expect(pairStep.eliminationSummary == "Removes 1 and 2 from 7 cells")

        // Y-Wing populates pivot+wings patternMarks and exact wing elimination.
        var wingGrid = Grid()
        let pivot = Grid.cell(1, 1), left = Grid.cell(1, 5), right = Grid.cell(5, 1), target = Grid.cell(5, 5)
        wingGrid.set(pivot, 1, 2)
        wingGrid.set(left, 1, 3)
        wingGrid.set(right, 2, 3)
        let foundWing = wingGrid.apply(.yWing)
        let wingStep = try #require(foundWing)
        #expect(wingStep.patternCells == [pivot, left, right])
        #expect(wingStep.patternMarks[pivot] == (Board.bit(1) | Board.bit(2)))
        #expect(wingStep.patternMarks[left] == (Board.bit(1) | Board.bit(3)))
        #expect(wingStep.patternMarks[right] == (Board.bit(2) | Board.bit(3)))
        #expect(wingStep.eliminations == [.init(cell: target, digit: 3)])
        #expect(wingStep.eliminationSummary == "Removes 3 from 1 cell")
    }
}
