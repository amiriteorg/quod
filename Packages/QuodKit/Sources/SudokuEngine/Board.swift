/// Grid geometry and candidate bitmasks shared by the solver, grader and generator.
///
/// Cells are indexed 0...80, row-major. A candidate mask uses bit `d - 1` for digit `d`.
public enum Board {
    public static let all: UInt16 = 0x1FF

    @inline(__always) public static func row(_ index: Int) -> Int { index / 9 }
    @inline(__always) public static func col(_ index: Int) -> Int { index % 9 }
    @inline(__always) public static func box(_ index: Int) -> Int { (index / 27) * 3 + (index % 9) / 3 }

    @inline(__always) public static func bit(_ digit: Int) -> UInt16 { UInt16(1) << UInt16(digit - 1) }

    public static func sees(_ a: Int, _ b: Int) -> Bool {
        a != b && (row(a) == row(b) || col(a) == col(b) || box(a) == box(b))
    }

    public static let rows: [[Int]] = (0..<9).map { r in (0..<9).map { r * 9 + $0 } }
    public static let cols: [[Int]] = (0..<9).map { c in (0..<9).map { $0 * 9 + c } }
    public static let boxes: [[Int]] = (0..<9).map { b in
        let br = (b / 3) * 3, bc = (b % 3) * 3
        return (0..<3).flatMap { r in (0..<3).map { c in (br + r) * 9 + bc + c } }
    }
    /// Rows, then columns, then boxes: the order the grader searches in.
    public static let units: [[Int]] = rows + cols + boxes

    /// The 20 cells that share a row, column or box with each cell.
    public static let peers: [[Int]] = (0..<81).map { i in (0..<81).filter { sees(i, $0) } }

    public static func digits(in mask: UInt16) -> [Int] {
        (1...9).filter { mask & bit($0) != 0 }
    }

    @inline(__always) public static func count(_ mask: UInt16) -> Int { mask.nonzeroBitCount }

    /// The digit for a single-bit mask.
    @inline(__always) public static func digit(ofSingle mask: UInt16) -> Int { mask.trailingZeroBitCount + 1 }

    public static func clueCount(_ values: [Int]) -> Int { values.reduce(0) { $0 + ($1 == 0 ? 0 : 1) } }

    public static func isCompleteAndValid(_ values: [Int]) -> Bool {
        guard values.count == 81 else { return false }
        for unit in units {
            var mask: UInt16 = 0
            for index in unit {
                let value = values[index]
                guard (1...9).contains(value) else { return false }
                let b = bit(value)
                if mask & b != 0 { return false }
                mask |= b
            }
        }
        return true
    }

    public static func unitName(_ unit: [Int]) -> String {
        let first = unit[0]
        if unit.allSatisfy({ row($0) == row(first) }) { return "row \(row(first) + 1)" }
        if unit.allSatisfy({ col($0) == col(first) }) { return "column \(col(first) + 1)" }
        return "box \(box(first) + 1)"
    }

    /// k-combinations in lexicographic order of the input.
    static func combinations<T>(_ items: [T], _ k: Int) -> [[T]] {
        var out: [[T]] = []
        var current: [T] = []
        func walk(_ start: Int) {
            if current.count == k { out.append(current); return }
            guard start < items.count else { return }
            for i in start..<items.count {
                current.append(items[i])
                walk(i + 1)
                current.removeLast()
            }
        }
        walk(0)
        return out
    }

    /// Parse an 81-character string of digits, `0` or `.` for an empty cell.
    public static func parse(_ text: String) -> [Int]? {
        let values = text.compactMap { ch -> Int? in ch == "." ? 0 : ch.wholeNumberValue }
        return values.count == 81 ? values : nil
    }

    public static func string(_ values: [Int]) -> String { values.map(String.init).joined() }
}
