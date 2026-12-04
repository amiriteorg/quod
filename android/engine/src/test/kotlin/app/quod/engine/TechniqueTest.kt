package app.quod.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Each named technique on a hand-built candidate grid. Every grid starts open (all nine candidates
 * everywhere, no digits) and is then narrowed to exactly the pattern under test.
 *
 * Port of `TechniqueTests.swift`.
 */
private class Grid(
    val values: IntArray = IntArray(81),
    val cand: IntArray = IntArray(81) { Board.all },
) {
    fun remove(digit: Int, cells: List<Int>) {
        for (cell in cells) cand[cell] = cand[cell] and Board.bit(digit).inv()
    }

    fun set(cell: Int, vararg digits: Int) {
        cand[cell] = digits.fold(0) { mask, d -> mask or Board.bit(d) }
    }

    fun has(digit: Int, cell: Int): Boolean = cand[cell] and Board.bit(digit) != 0

    fun apply(technique: Technique): Step? = Grader.apply(technique, values, cand)

    fun copy(): Grid = Grid(values.copyOf(), cand.copyOf())

    companion object {
        fun cell(row: Int, col: Int): Int = (row - 1) * 9 + (col - 1)
    }
}

class TechniqueTest {
    @Test fun nakedSingle() {
        val grid = Grid()
        val target = Grid.cell(2, 2)
        grid.set(target, 4)
        val step = requireNotNull(grid.apply(Technique.NakedSingle))
        assertEquals(Technique.NakedSingle, step.technique)
        assertEquals(Step.Placement(target, 4), step.placement)
        assertEquals(4, grid.values[target])
        assertEquals(0, grid.cand[target])
        // Placing clears the digit from every peer and nothing else.
        assertTrue(Board.peers[target].all { !grid.has(4, it) })
        assertTrue(grid.has(4, Grid.cell(9, 9)))
    }

    @Test fun hiddenSingle() {
        val grid = Grid()
        val target = Grid.cell(1, 4)
        grid.remove(7, Board.rows[0].filter { it != target })
        val step = requireNotNull(grid.apply(Technique.HiddenSingle))
        assertEquals(Technique.HiddenSingle, step.technique)
        assertEquals(Step.Placement(target, 7), step.placement)
        assertTrue(step.text.contains("row 1"))
        assertEquals(7, grid.values[target])
    }

    @Test fun nakedPair() {
        val grid = Grid()
        val pair = listOf(Grid.cell(1, 1), Grid.cell(1, 2))
        for (cell in pair) grid.set(cell, 1, 2)
        val step = requireNotNull(grid.apply(Technique.NakedPair))
        assertEquals(Technique.NakedPair, step.technique)
        assertNull(step.placement)
        assertEquals(pair, step.cells.take(2))
        for (cell in Board.rows[0]) {
            if (cell in pair) continue
            assertTrue(!grid.has(1, cell) && !grid.has(2, cell))
            assertTrue(grid.has(3, cell))
        }
        for (cell in pair) assertEquals(Board.bit(1) or Board.bit(2), grid.cand[cell])
        // The row went first, so the shared box is left for a later step.
        assertTrue(grid.has(1, Grid.cell(2, 1)))
    }

    @Test fun hiddenPair() {
        val grid = Grid()
        val pair = listOf(Grid.cell(1, 1), Grid.cell(1, 2))
        for (digit in listOf(1, 2)) grid.remove(digit, Board.rows[0].filter { it !in pair })
        val step = requireNotNull(grid.apply(Technique.HiddenPair))
        assertEquals(Technique.HiddenPair, step.technique)
        assertTrue(step.text.contains("1 and 2"))
        for (cell in pair) assertEquals(Board.bit(1) or Board.bit(2), grid.cand[cell])
        assertEquals(Board.all and (Board.bit(1) or Board.bit(2)).inv(), grid.cand[Grid.cell(1, 3)])
    }

    @Test fun nakedTriple() {
        val grid = Grid()
        grid.set(Grid.cell(1, 1), 1, 2)
        grid.set(Grid.cell(1, 2), 2, 3)
        grid.set(Grid.cell(1, 3), 1, 3)
        val step = requireNotNull(grid.apply(Technique.NakedTriple))
        assertEquals(Technique.NakedTriple, step.technique)
        for (cell in Board.rows[0].drop(3)) {
            assertTrue(!grid.has(1, cell) && !grid.has(2, cell) && !grid.has(3, cell))
        }
        assertNull("Three two-candidate cells over three digits are not a pair", grid.apply(Technique.NakedPair))
    }

    @Test fun pointing() {
        // In box 1, digit 5 only sits in row 1, so it leaves the rest of row 1.
        val grid = Grid()
        val boxCells = Board.boxes[0]
        grid.remove(5, boxCells.filter { Board.row(it) != 0 })
        val step = requireNotNull(grid.apply(Technique.Pointing))
        assertEquals(Technique.Pointing, step.technique)
        assertEquals("In box 1, 5 points along row 1.", step.text)
        for (col in 4..9) assertFalse(grid.has(5, Grid.cell(1, col)))
        for (col in 1..3) assertTrue(grid.has(5, Grid.cell(1, col)))
        assertTrue(grid.has(5, Grid.cell(4, 1)))
    }

    @Test fun claiming() {
        // In row 1, digit 6 only sits in box 1, so it leaves the rest of box 1.
        val grid = Grid()
        val row = Board.rows[0]
        grid.remove(6, row.filter { Board.box(it) != 0 || Board.col(it) == 2 })
        val step = requireNotNull(grid.apply(Technique.Claiming))
        assertEquals(Technique.Claiming, step.technique)
        assertEquals("In row 1, 6 is claimed by box 1.", step.text)
        for (cell in Board.boxes[0]) if (Board.row(cell) != 0) assertFalse(grid.has(6, cell))
        assertTrue(grid.has(6, Grid.cell(1, 1)) && grid.has(6, Grid.cell(1, 2)))
        assertTrue(grid.has(6, Grid.cell(4, 1)))
    }

    @Test fun xWingOnColumns() {
        // In columns 1 and 9, digit 3 only sits in rows 2 and 8, so it leaves those rows elsewhere.
        val grid = Grid()
        for (col in listOf(0, 8)) {
            grid.remove(3, Board.cols[col].filter { Board.row(it) !in listOf(1, 7) })
        }
        val step = requireNotNull(grid.apply(Technique.XWing))
        assertEquals(Technique.XWing, step.technique)
        assertTrue(step.text.contains("columns"))
        for (col in 2..8) {
            assertFalse(grid.has(3, Grid.cell(2, col)))
            assertFalse(grid.has(3, Grid.cell(8, col)))
        }
        assertTrue(grid.has(3, Grid.cell(2, 1)) && grid.has(3, Grid.cell(8, 9)))
        assertTrue(grid.has(3, Grid.cell(5, 5)))
    }

    @Test fun yWing() {
        // Pivot r1c1 {1,2}; wings r1c5 {1,3} and r5c1 {2,3}. Whatever the pivot is, one wing is 3,
        // so r5c5, which sees both wings, cannot be 3.
        val grid = Grid()
        val pivot = Grid.cell(1, 1)
        val left = Grid.cell(1, 5)
        val right = Grid.cell(5, 1)
        val target = Grid.cell(5, 5)
        grid.set(pivot, 1, 2)
        grid.set(left, 1, 3)
        grid.set(right, 2, 3)
        val step = requireNotNull(grid.apply(Technique.YWing))
        assertEquals(Technique.YWing, step.technique)
        assertEquals(listOf(pivot, left, right, target), step.cells)
        assertFalse(grid.has(3, target))
        assertEquals(Board.all and Board.bit(3).inv(), grid.cand[target])
        assertTrue(grid.has(3, left) && grid.has(3, right))
    }

    @Test fun swordfish() {
        // Digit 1 in rows 1, 5 and 9 is limited to columns 1, 5 and 9 (two spots per row, so no
        // X-Wing hides inside), which clears 1 from those columns in every other row.
        val grid = Grid()
        val spots = mapOf(0 to listOf(0, 4), 4 to listOf(4, 8), 8 to listOf(0, 8))
        for ((row, cols) in spots) grid.remove(1, Board.rows[row].filter { Board.col(it) !in cols })
        val fishless = grid.copy()
        assertNull(fishless.apply(Technique.XWing))

        val step = requireNotNull(grid.apply(Technique.Swordfish))
        assertEquals(Technique.Swordfish, step.technique)
        for (row in 1..9) {
            if (row in listOf(1, 5, 9)) continue
            for (col in listOf(1, 5, 9)) assertFalse(grid.has(1, Grid.cell(row, col)))
            assertTrue(grid.has(1, Grid.cell(row, 2)))
        }
        assertTrue(grid.has(1, Grid.cell(1, 1)) && grid.has(1, Grid.cell(5, 9)))
    }

    @Test fun nothingToDoLeavesTheGridAlone() {
        val grid = Grid()
        val before = grid.cand.copyOf()
        for (technique in Technique.entries) {
            assertNull("$technique fired on an open grid", grid.apply(technique))
        }
        assertTrue(grid.cand.contentEquals(before))
        assertTrue(grid.values.all { it == 0 })
    }

    @Test fun aContradictionIsReportedAsNoStepAndChangesNothing() {
        // Two peers that can only be 4: placing one empties the other.
        val grid = Grid()
        grid.set(Grid.cell(1, 1), 4)
        grid.set(Grid.cell(1, 2), 4)
        val before = grid.copy()
        assertNull(grid.apply(Technique.NakedSingle))
        assertTrue(grid.cand.contentEquals(before.cand))
        assertTrue(grid.values.contentEquals(before.values))
    }

    @Test fun structuredMetadataIsPopulatedForEliminationsAndSingles() {
        // Naked pair populates unit, patternCells, patternMarks, digits, and exact eliminations.
        val pairGrid = Grid()
        val p1 = Grid.cell(1, 1)
        val p2 = Grid.cell(1, 2)
        pairGrid.set(p1, 1, 2)
        pairGrid.set(p2, 1, 2)
        val pairStep = requireNotNull(pairGrid.apply(Technique.NakedPair))
        assertEquals(Board.rows[0], pairStep.unit)
        assertEquals(listOf(p1, p2), pairStep.patternCells)
        assertEquals(listOf(1, 2), pairStep.digits)
        assertEquals(Board.bit(1) or Board.bit(2), pairStep.patternMarks[p1])
        assertEquals(Board.bit(1) or Board.bit(2), pairStep.patternMarks[p2])
        assertEquals(7, pairStep.affectedCells.size)
        assertEquals(14, pairStep.eliminations.size)
        assertEquals("Removes 1 and 2 from 7 cells", pairStep.eliminationSummary)

        // Y-Wing populates pivot+wings patternMarks and exact wing elimination.
        val wingGrid = Grid()
        val pivot = Grid.cell(1, 1)
        val left = Grid.cell(1, 5)
        val right = Grid.cell(5, 1)
        val target = Grid.cell(5, 5)
        wingGrid.set(pivot, 1, 2)
        wingGrid.set(left, 1, 3)
        wingGrid.set(right, 2, 3)
        val wingStep = requireNotNull(wingGrid.apply(Technique.YWing))
        assertEquals(listOf(pivot, left, right), wingStep.patternCells)
        assertEquals(Board.bit(1) or Board.bit(2), wingStep.patternMarks[pivot])
        assertEquals(Board.bit(1) or Board.bit(3), wingStep.patternMarks[left])
        assertEquals(Board.bit(2) or Board.bit(3), wingStep.patternMarks[right])
        assertEquals(listOf(Step.Elimination(target, 3)), wingStep.eliminations)
        assertEquals("Removes 3 from 1 cell", wingStep.eliminationSummary)
    }

    @Test fun aStepWithoutANudgeFallsBackToItsText() {
        val step = Step.make(technique = Technique.NakedSingle, text = "Only 4.", cells = listOf(0), placement = Step.Placement(0, 4))
        assertEquals("Only 4.", step.nudge)
        assertEquals("Look here.", Step.make(technique = Technique.NakedSingle, nudge = "Look here.", text = "Only 4.", cells = listOf(0), placement = null).nudge)
    }
}
