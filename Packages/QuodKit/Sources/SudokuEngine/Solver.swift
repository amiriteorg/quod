/// Backtracking solution counter with a most-constrained-cell heuristic.
public enum Solver {
    /// Count solutions, stopping once `limit` is reached.
    /// 0 means unsolvable, 1 unique, and `limit` means "at least this many".
    public static func countSolutions(_ input: [Int], limit: Int = 2) -> Int {
        var rowUsed = [UInt16](repeating: 0, count: 9)
        var colUsed = [UInt16](repeating: 0, count: 9)
        var boxUsed = [UInt16](repeating: 0, count: 9)
        var empty: [Int] = []
        empty.reserveCapacity(81)

        for index in 0..<81 {
            let value = input[index]
            if value != 0 {
                guard (1...9).contains(value) else { return 0 }
                let b = Board.bit(value)
                let r = Board.row(index), c = Board.col(index), x = Board.box(index)
                if rowUsed[r] & b != 0 || colUsed[c] & b != 0 || boxUsed[x] & b != 0 { return 0 }
                rowUsed[r] |= b; colUsed[c] |= b; boxUsed[x] |= b
            } else {
                empty.append(index)
            }
        }

        let total = empty.count

        // `budget` is what is still wanted, so a branch never counts past the overall limit.
        func search(_ filled: Int, _ budget: Int) -> Int {
            if filled == total { return 1 }
            var bestAt = filled
            var bestMask: UInt16 = 0
            var bestCount = 10
            for i in filled..<total {
                let cell = empty[i]
                let used: UInt16 = rowUsed[Board.row(cell)] | colUsed[Board.col(cell)] | boxUsed[Board.box(cell)]
                let candidates: UInt16 = Board.all & ~used
                let count = candidates.nonzeroBitCount
                if count < bestCount {
                    bestCount = count
                    bestMask = candidates
                    bestAt = i
                    if count < 2 { break }
                }
            }
            if bestCount == 0 { return 0 }

            empty.swapAt(filled, bestAt)
            let cell = empty[filled]
            let r = Board.row(cell), c = Board.col(cell), x = Board.box(cell)
            var found = 0
            var mask = bestMask
            while mask != 0 {
                let b = mask & (~mask &+ 1)
                mask ^= b
                rowUsed[r] |= b; colUsed[c] |= b; boxUsed[x] |= b
                found += search(filled + 1, budget - found)
                rowUsed[r] ^= b; colUsed[c] ^= b; boxUsed[x] ^= b
                if found >= budget { break }
            }
            empty.swapAt(filled, bestAt)
            return found
        }

        return search(0, limit)
    }

    /// The unique solution, or nil when there are none or several.
    public static func solve(_ input: [Int]) -> [Int]? {
        guard countSolutions(input, limit: 2) == 1 else { return nil }
        var values = input
        func fill(_ index: Int) -> Bool {
            if index == 81 { return true }
            if values[index] != 0 { return fill(index + 1) }
            var used: UInt16 = 0
            for peer in Board.peers[index] where values[peer] != 0 { used |= Board.bit(values[peer]) }
            for digit in 1...9 where used & Board.bit(digit) == 0 {
                values[index] = digit
                if fill(index + 1) { return true }
            }
            values[index] = 0
            return false
        }
        return fill(0) ? values : nil
    }
}
