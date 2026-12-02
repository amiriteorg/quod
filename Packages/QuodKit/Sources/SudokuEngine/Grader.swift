/// The three levels. A level is defined by the hardest human technique a puzzle needs,
/// not by how many clues were removed.
public enum Difficulty: String, CaseIterable, Codable, Sendable, Identifiable {
    case easy, medium, hard
    public var id: String { rawValue }
    public var title: String {
        switch self {
        case .easy: "Easy"
        case .medium: "Medium"
        case .hard: "Hard"
        }
    }
    /// What a solver needs for this level, in plain words.
    public var summary: String {
        switch self {
        case .easy: "Singles only"
        case .medium: "Pairs and pointing"
        case .hard: "Triples, wings and fish"
        }
    }
}

/// Human solving techniques, in the order the grader tries them.
public enum Technique: String, CaseIterable, Codable, Sendable, Comparable {
    case nakedSingle = "naked-single"
    case hiddenSingle = "hidden-single"
    case nakedPair = "naked-pair"
    case hiddenPair = "hidden-pair"
    case pointing
    case claiming
    case nakedTriple = "naked-triple"
    case hiddenTriple = "hidden-triple"
    case xWing = "x-wing"
    case yWing = "y-wing"
    case swordfish

    public var rank: Int { Technique.allCases.firstIndex(of: self)! + 1 }

    public static func < (lhs: Technique, rhs: Technique) -> Bool { lhs.rank < rhs.rank }

    public var difficulty: Difficulty {
        if rank <= Technique.hiddenSingle.rank { return .easy }
        if rank <= Technique.claiming.rank { return .medium }
        return .hard
    }

    public var title: String {
        switch self {
        case .nakedSingle: "Naked single"
        case .hiddenSingle: "Hidden single"
        case .nakedPair: "Naked pair"
        case .hiddenPair: "Hidden pair"
        case .pointing: "Pointing"
        case .claiming: "Box claim"
        case .nakedTriple: "Naked triple"
        case .hiddenTriple: "Hidden triple"
        case .xWing: "X-Wing"
        case .yWing: "Y-Wing"
        case .swordfish: "Swordfish"
        }
    }
}

/// One logical step, as a hint can explain it.
public struct Step: Sendable, Equatable {
    public var technique: Technique
    public var text: String
    /// Cells the step is about (the pattern first, then any cells it clears).
    public var cells: [Int]
    public var placement: Placement?

    public struct Placement: Sendable, Equatable {
        public var cell: Int
        public var digit: Int
    }
}

public struct Grade: Sendable {
    public var solved: Bool
    public var difficulty: Difficulty?
    public var hardest: Technique?
    public var values: [Int]?

    static let unsolved = Grade(solved: false, difficulty: nil, hardest: nil, values: nil)
}

/// Solves like a person does, one named technique at a time, and reports the hardest one needed.
public enum Grader {
    private enum Outcome {
        case step(Step)
        case contradiction
        case none
    }

    public static func grade(_ puzzle: [Int], upTo ceiling: Technique = .swordfish) -> Grade {
        guard var (values, cand) = prepare(puzzle) else { return .unsolved }
        var hardest: Technique?
        for _ in 0..<320 {
            if Board.clueCount(values) == 81 {
                return Grade(solved: true, difficulty: hardest?.difficulty ?? .easy, hardest: hardest, values: values)
            }
            guard let step = findStep(&values, &cand, ceiling: ceiling) else {
                return Grade(solved: false, difficulty: nil, hardest: hardest, values: nil)
            }
            if hardest == nil || step.technique > hardest! { hardest = step.technique }
        }
        return .unsolved
    }

    /// The next logical step on a partly filled board, or nil when the known techniques are stuck
    /// or the board already breaks a rule.
    public static func nextStep(_ board: [Int]) -> Step? {
        guard var (values, cand) = prepare(board) else { return nil }
        return findStep(&values, &cand, ceiling: .swordfish)
    }

    /// The chain of steps from this board to the next digit that can be written: any eliminations
    /// first, then the placement they unlock. Empty when the board is broken or the techniques stall.
    public static func stepsToNextPlacement(_ board: [Int], limit: Int = 12) -> [Step] {
        guard var (values, cand) = prepare(board) else { return [] }
        var steps: [Step] = []
        while steps.count < limit, let step = findStep(&values, &cand, ceiling: .swordfish) {
            steps.append(step)
            if step.placement != nil { break }
        }
        return steps.last?.placement == nil ? [] : steps
    }

    /// Candidate masks implied by the filled digits, or nil if the board breaks a rule.
    public static func candidates(_ board: [Int]) -> [UInt16]? {
        prepare(board)?.1
    }

    /// Apply one technique to an explicit candidate grid. Used by tests and future teaching modes.
    public static func apply(_ technique: Technique, values: inout [Int], candidates: inout [UInt16]) -> Step? {
        var v = values, c = candidates
        guard case let .step(step) = run(technique, &v, &c) else { return nil }
        values = v
        candidates = c
        return step
    }

    // MARK: - Setup

    private static func prepare(_ puzzle: [Int]) -> ([Int], [UInt16])? {
        guard puzzle.count == 81 else { return nil }
        var rowUsed = [UInt16](repeating: 0, count: 9)
        var colUsed = rowUsed, boxUsed = rowUsed
        for index in 0..<81 where puzzle[index] != 0 {
            let value = puzzle[index]
            guard (1...9).contains(value) else { return nil }
            let b = Board.bit(value)
            let r = Board.row(index), c = Board.col(index), x = Board.box(index)
            if rowUsed[r] & b != 0 || colUsed[c] & b != 0 || boxUsed[x] & b != 0 { return nil }
            rowUsed[r] |= b; colUsed[c] |= b; boxUsed[x] |= b
        }
        var cand = [UInt16](repeating: 0, count: 81)
        for index in 0..<81 where puzzle[index] == 0 {
            let used: UInt16 = rowUsed[Board.row(index)] | colUsed[Board.col(index)] | boxUsed[Board.box(index)]
            let mask: UInt16 = Board.all & ~used
            if mask == 0 { return nil }
            cand[index] = mask
        }
        return (puzzle, cand)
    }

    private static func findStep(_ values: inout [Int], _ cand: inout [UInt16], ceiling: Technique) -> Step? {
        for technique in Technique.allCases {
            if technique > ceiling { break }
            var trialValues = values
            var trialCand = cand
            guard case let .step(step) = run(technique, &trialValues, &trialCand) else { continue }
            values = trialValues
            cand = trialCand
            return step
        }
        return nil
    }

    private static func run(_ technique: Technique, _ values: inout [Int], _ cand: inout [UInt16]) -> Outcome {
        switch technique {
        case .nakedSingle: nakedSingle(&values, &cand)
        case .hiddenSingle: hiddenSingle(&values, &cand)
        case .nakedPair: nakedSet(&values, &cand, size: 2)
        case .hiddenPair: hiddenSet(&values, &cand, size: 2)
        case .pointing: pointing(&values, &cand)
        case .claiming: claiming(&values, &cand)
        case .nakedTriple: nakedSet(&values, &cand, size: 3)
        case .hiddenTriple: hiddenSet(&values, &cand, size: 3)
        case .xWing: fish(&values, &cand, size: 2)
        case .yWing: yWing(&values, &cand)
        case .swordfish: fish(&values, &cand, size: 3)
        }
    }

    // MARK: - Helpers

    private static func joinDigits(_ digits: [Int]) -> String {
        switch digits.count {
        case 1: return "\(digits[0])"
        case 2: return "\(digits[0]) and \(digits[1])"
        default: return digits.dropLast().map(String.init).joined(separator: ", ") + ", and \(digits.last!)"
        }
    }

    private static func place(_ values: inout [Int], _ cand: inout [UInt16], cell: Int, digit: Int) -> Bool {
        let b = Board.bit(digit)
        guard values[cell] == 0, cand[cell] & b != 0 else { return false }
        values[cell] = digit
        cand[cell] = 0
        for other in Board.peers[cell] where values[other] == 0 && cand[other] & b != 0 {
            cand[other] ^= b
            if cand[other] == 0 { return false }
        }
        return true
    }

    /// Remove `b` from `cells` (skipping some). Returns the cells changed, or nil on a contradiction.
    private static func eliminate(_ cells: [Int], _ b: UInt16, _ values: [Int], _ cand: inout [UInt16], skip: (Int) -> Bool) -> [Int]? {
        var removed: [Int] = []
        for index in cells where !skip(index) && values[index] == 0 && cand[index] & b != 0 {
            cand[index] ^= b
            if cand[index] == 0 { return nil }
            removed.append(index)
        }
        return removed
    }

    private static func cellName(_ index: Int) -> String {
        "row \(Board.row(index) + 1), column \(Board.col(index) + 1)"
    }

    // MARK: - Techniques

    private static func nakedSingle(_ values: inout [Int], _ cand: inout [UInt16]) -> Outcome {
        for index in 0..<81 where values[index] == 0 && cand[index].nonzeroBitCount == 1 {
            let digit = Board.digit(ofSingle: cand[index])
            guard place(&values, &cand, cell: index, digit: digit) else { return .contradiction }
            return .step(Step(
                technique: .nakedSingle,
                text: "Only \(digit) can go in \(cellName(index)).",
                cells: [index],
                placement: .init(cell: index, digit: digit)))
        }
        return .none
    }

    private static func hiddenSingle(_ values: inout [Int], _ cand: inout [UInt16]) -> Outcome {
        for unit in Board.units {
            for digitIndex in 0..<9 {
                let b = UInt16(1) << UInt16(digitIndex)
                var found = -1
                var count = 0
                for index in unit where values[index] == 0 && cand[index] & b != 0 {
                    count += 1
                    found = index
                    if count > 1 { break }
                }
                guard count == 1, found >= 0, cand[found].nonzeroBitCount > 1 else { continue }
                let digit = digitIndex + 1
                guard place(&values, &cand, cell: found, digit: digit) else { return .contradiction }
                return .step(Step(
                    technique: .hiddenSingle,
                    text: "\(digit) fits in only one cell of \(Board.unitName(unit)).",
                    cells: [found],
                    placement: .init(cell: found, digit: digit)))
            }
        }
        return .none
    }

    private static func nakedSet(_ values: inout [Int], _ cand: inout [UInt16], size: Int) -> Outcome {
        let technique: Technique = size == 2 ? .nakedPair : .nakedTriple
        for unit in Board.units {
            let open = unit.filter { values[$0] == 0 && (2...size).contains(cand[$0].nonzeroBitCount) }
            if open.count < size { continue }
            for group in Board.combinations(open, size) {
                var union: UInt16 = 0
                for index in group { union |= cand[index] }
                guard union.nonzeroBitCount == size else { continue }
                var removed: [Int] = []
                var broken = false
                for index in unit where !group.contains(index) && values[index] == 0 && cand[index] & union != 0 {
                    cand[index] &= ~union
                    if cand[index] == 0 { broken = true }
                    removed.append(index)
                }
                if broken { return .contradiction }
                if removed.isEmpty { continue }
                let digits = joinDigits(Board.digits(in: union))
                let where_ = Board.unitName(unit)
                return .step(Step(
                    technique: technique,
                    text: size == 2
                        ? "A pair in \(where_) locks \(digits) into two cells."
                        : "A triple in \(where_) locks \(digits) into three cells.",
                    cells: group + removed,
                    placement: nil))
            }
        }
        return .none
    }

    private static func hiddenSet(_ values: inout [Int], _ cand: inout [UInt16], size: Int) -> Outcome {
        let technique: Technique = size == 2 ? .hiddenPair : .hiddenTriple
        for unit in Board.units {
            var positions = [[Int]](repeating: [], count: 9)
            for index in unit where values[index] == 0 {
                var mask = cand[index]
                while mask != 0 {
                    let b = mask & (~mask &+ 1)
                    positions[b.trailingZeroBitCount].append(index)
                    mask ^= b
                }
            }
            let digits = positions.enumerated()
                .filter { (2...size).contains($0.element.count) }
                .map { (digitIndex: $0.offset, cells: $0.element) }
            if digits.count < size { continue }
            for group in Board.combinations(digits, size) {
                var covered: [Int] = []
                for entry in group { for index in entry.cells where !covered.contains(index) { covered.append(index) } }
                guard covered.count == size else { continue }
                var keep: UInt16 = 0
                for entry in group { keep |= UInt16(1) << UInt16(entry.digitIndex) }
                var removed: [Int] = []
                var broken = false
                for index in covered where cand[index] & ~keep != 0 {
                    cand[index] &= keep
                    if cand[index] == 0 { broken = true }
                    removed.append(index)
                }
                if broken { return .contradiction }
                if removed.isEmpty { continue }
                let names = joinDigits(group.map { $0.digitIndex + 1 })
                let unitName = Board.unitName(unit)
                return .step(Step(
                    technique: technique,
                    text: size == 2
                        ? "In \(unitName), \(names) share a hidden pair."
                        : "In \(unitName), \(names) share a hidden triple.",
                    cells: covered + removed,
                    placement: nil))
            }
        }
        return .none
    }

    private static func pointing(_ values: inout [Int], _ cand: inout [UInt16]) -> Outcome {
        for box in 0..<9 {
            let cells = Board.boxes[box]
            for digitIndex in 0..<9 {
                let b = UInt16(1) << UInt16(digitIndex)
                let hits = cells.filter { values[$0] == 0 && cand[$0] & b != 0 }
                if hits.count < 2 { continue }
                let row = Board.row(hits[0]), col = Board.col(hits[0])
                if hits.allSatisfy({ Board.row($0) == row }) {
                    guard let removed = eliminate(Board.rows[row], b, values, &cand, skip: { Board.box($0) == box }) else { return .contradiction }
                    if !removed.isEmpty {
                        return .step(Step(
                            technique: .pointing,
                            text: "In box \(box + 1), \(digitIndex + 1) points along row \(row + 1).",
                            cells: hits + removed, placement: nil))
                    }
                }
                if hits.allSatisfy({ Board.col($0) == col }) {
                    guard let removed = eliminate(Board.cols[col], b, values, &cand, skip: { Board.box($0) == box }) else { return .contradiction }
                    if !removed.isEmpty {
                        return .step(Step(
                            technique: .pointing,
                            text: "In box \(box + 1), \(digitIndex + 1) points along column \(col + 1).",
                            cells: hits + removed, placement: nil))
                    }
                }
            }
        }
        return .none
    }

    private static func claiming(_ values: inout [Int], _ cand: inout [UInt16]) -> Outcome {
        let lines: [(cells: [Int], isRow: Bool, number: Int)] =
            (0..<9).map { (Board.rows[$0], true, $0) } + (0..<9).map { (Board.cols[$0], false, $0) }
        for line in lines {
            for digitIndex in 0..<9 {
                let b = UInt16(1) << UInt16(digitIndex)
                let hits = line.cells.filter { values[$0] == 0 && cand[$0] & b != 0 }
                if hits.count < 2 { continue }
                let box = Board.box(hits[0])
                guard hits.allSatisfy({ Board.box($0) == box }) else { continue }
                let inLine: (Int) -> Bool = line.isRow
                    ? { Board.row($0) == line.number }
                    : { Board.col($0) == line.number }
                guard let removed = eliminate(Board.boxes[box], b, values, &cand, skip: inLine) else { return .contradiction }
                if removed.isEmpty { continue }
                let label = line.isRow ? "row \(line.number + 1)" : "column \(line.number + 1)"
                return .step(Step(
                    technique: .claiming,
                    text: "In \(label), \(digitIndex + 1) is claimed by box \(box + 1).",
                    cells: hits + removed, placement: nil))
            }
        }
        return .none
    }

    private static func fish(_ values: inout [Int], _ cand: inout [UInt16], size: Int) -> Outcome {
        let technique: Technique = size == 2 ? .xWing : .swordfish
        for digitIndex in 0..<9 {
            let b = UInt16(1) << UInt16(digitIndex)
            let digit = digitIndex + 1
            for byRows in [true, false] {
                // For rows: lines are rows and spots are columns. For columns, the reverse.
                let index: (Int, Int) -> Int = byRows ? { line, spot in line * 9 + spot } : { line, spot in spot * 9 + line }
                var lines: [(line: Int, spots: [Int])] = []
                for line in 0..<9 {
                    let spots = (0..<9).filter { values[index(line, $0)] == 0 && cand[index(line, $0)] & b != 0 }
                    if (2...size).contains(spots.count) { lines.append((line, spots)) }
                }
                if lines.count < size { continue }
                for group in Board.combinations(lines, size) {
                    var cover: [Int] = []
                    for entry in group { for spot in entry.spots where !cover.contains(spot) { cover.append(spot) } }
                    guard cover.count == size else { continue }
                    let chosen = Set(group.map(\.line))
                    var removed: [Int] = []
                    for line in 0..<9 where !chosen.contains(line) {
                        for spot in cover {
                            let cell = index(line, spot)
                            if values[cell] == 0 && cand[cell] & b != 0 {
                                cand[cell] ^= b
                                if cand[cell] == 0 { return .contradiction }
                                removed.append(cell)
                            }
                        }
                    }
                    if removed.isEmpty { continue }
                    let pattern = group.flatMap { entry in entry.spots.map { index(entry.line, $0) } }
                    let lineWord = byRows ? "rows" : "columns"
                    let crossWord = byRows ? "columns" : "rows"
                    return .step(Step(
                        technique: technique,
                        text: size == 2
                            ? "\(digit) forms an X-Wing on two \(lineWord), locking those \(crossWord)."
                            : "\(digit) forms a swordfish on three \(lineWord).",
                        cells: pattern + removed, placement: nil))
                }
            }
        }
        return .none
    }

    private static func yWing(_ values: inout [Int], _ cand: inout [UInt16]) -> Outcome {
        let bivalue = (0..<81).filter { values[$0] == 0 && cand[$0].nonzeroBitCount == 2 }
        for pivot in bivalue {
            let pivotMask = cand[pivot]
            for left in bivalue where left != pivot && Board.sees(pivot, left) {
                let leftMask = cand[left]
                let shared = leftMask & pivotMask
                guard shared.nonzeroBitCount == 1 else { continue }
                let wing = leftMask & ~pivotMask
                guard wing.nonzeroBitCount == 1 else { continue }
                let other = pivotMask & ~shared
                for right in bivalue {
                    if right == pivot || right == left || Board.sees(left, right) || !Board.sees(pivot, right) { continue }
                    guard cand[right] == other | wing else { continue }
                    var removed: [Int] = []
                    var broken = false
                    for index in 0..<81 {
                        if values[index] != 0 || index == left || index == right { continue }
                        if cand[index] & wing == 0 || !Board.sees(index, left) || !Board.sees(index, right) { continue }
                        cand[index] ^= wing
                        if cand[index] == 0 { broken = true }
                        removed.append(index)
                    }
                    if broken { return .contradiction }
                    if removed.isEmpty { continue }
                    let digit = Board.digit(ofSingle: wing)
                    return .step(Step(
                        technique: .yWing,
                        text: "A Y-Wing removes \(digit) from cells that see both wings.",
                        cells: [pivot, left, right] + removed, placement: nil))
                }
            }
        }
        return .none
    }
}
