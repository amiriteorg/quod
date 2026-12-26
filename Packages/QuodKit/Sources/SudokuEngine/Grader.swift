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
public enum Technique: String, CaseIterable, Codable, Sendable, Comparable, Identifiable {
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

    public var id: String { rawValue }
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
    public struct Placement: Sendable, Equatable {
        public var cell: Int
        public var digit: Int

        public init(cell: Int, digit: Int) {
            self.cell = cell
            self.digit = digit
        }
    }

    /// One candidate digit eliminated from one cell by this step.
    public struct Elimination: Sendable, Equatable, Hashable {
        public var cell: Int
        public var digit: Int

        public init(cell: Int, digit: Int) {
            self.cell = cell
            self.digit = digit
        }
    }

    public var technique: Technique
    /// Plain-language nudge pointing where to look without spoiling the answer.
    public var nudge: String
    /// Full explanation of why the step works.
    public var text: String
    /// Cells the step is about (the pattern first, then any cells it clears).
    public var cells: [Int]
    /// The primary row, column, or box that frames this step (empty for multi-house patterns).
    public var unit: [Int]
    /// Pattern cells (pair/triple/pointing/fish/wing) or blocking proof cells (for singles).
    public var patternCells: [Int]
    /// Candidate bitmask to highlight inside each pattern cell (empty for filled proof cells).
    public var patternMarks: [Int: UInt16]
    /// Key digits involved in this step (e.g. locked pair digits, fish digit, or placed digit).
    public var digits: [Int]
    /// Candidate removals performed by this step (empty for placement steps).
    public var eliminations: [Elimination]
    public var placement: Placement?

    public init(
        technique: Technique,
        nudge: String = "",
        text: String,
        cells: [Int],
        unit: [Int] = [],
        patternCells: [Int] = [],
        patternMarks: [Int: UInt16] = [:],
        digits: [Int] = [],
        eliminations: [Elimination] = [],
        placement: Placement?
    ) {
        self.technique = technique
        self.nudge = nudge.isEmpty ? text : nudge
        self.text = text
        self.cells = cells
        self.unit = unit
        self.patternCells = patternCells
        self.patternMarks = patternMarks
        self.digits = digits
        self.eliminations = eliminations
        self.placement = placement
    }

    /// Distinct cells that lose at least one candidate in this step.
    public var affectedCells: [Int] {
        var seen: Set<Int> = []
        return eliminations.compactMap { seen.insert($0.cell).inserted ? $0.cell : nil }
    }

    /// Bitmask of candidates removed from `cell` by this step.
    public func eliminatedMask(at cell: Int) -> UInt16 {
        eliminations.reduce(0) { mask, elim in
            elim.cell == cell ? (mask | Board.bit(elim.digit)) : mask
        }
    }

    /// Bitmask of all `digits` in this step.
    public var digitsMask: UInt16 {
        digits.reduce(0) { $0 | Board.bit($1) }
    }

    /// Short human summary of what candidates this elimination step removes, or nil for placements.
    public var eliminationSummary: String? {
        guard !eliminations.isEmpty else { return nil }
        let removedDigits = Array(Set(eliminations.map(\.digit))).sorted()
        let count = affectedCells.count
        let digitsText: String
        switch removedDigits.count {
        case 1: digitsText = "\(removedDigits[0])"
        case 2: digitsText = "\(removedDigits[0]) and \(removedDigits[1])"
        default: digitsText = removedDigits.dropLast().map(String.init).joined(separator: ", ") + ", and \(removedDigits.last!)"
        }
        return "Removes \(digitsText) from \(count == 1 ? "1 cell" : "\(count) cells")"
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
            guard let step = findStep(&values, &cand, ceiling: ceiling, detailed: false) else {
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
        return findStep(&values, &cand, ceiling: .swordfish, detailed: true)
    }

    /// The chain of steps from this board to the next digit that can be written: any eliminations
    /// first, then the placement they unlock. Empty when the board is broken or the techniques stall.
    public static func stepsToNextPlacement(_ board: [Int], limit: Int = 12) -> [Step] {
        guard var (values, cand) = prepare(board) else { return [] }
        var steps: [Step] = []
        while steps.count < limit, let step = findStep(&values, &cand, ceiling: .swordfish, detailed: true) {
            steps.append(step)
            if step.placement != nil { break }
        }
        return steps.last?.placement == nil ? [] : steps
    }

    /// Hint-focused chain to the next placement:
    /// - If `preferredCell` is immediately solvable (naked or hidden single), returns that single step.
    /// - Otherwise finds the next placement and prunes unrelated eliminations so only steps that
    ///   genuinely unlock the placement remain.
    public static func hintSteps(_ board: [Int], preferredCell: Int? = nil, limit: Int = 12) -> [Step] {
        guard let (initialValues, initialCand) = prepare(board) else { return [] }

        if let preferred = preferredCell, (0..<81).contains(preferred), initialValues[preferred] == 0 {
            if let direct = directSingle(at: preferred, values: initialValues, cand: initialCand) {
                return [direct]
            }
        }

        var values = initialValues
        var cand = initialCand
        let searchCap = max(limit, 64)
        var raw: [Step] = []
        while raw.count < searchCap, let step = findStep(&values, &cand, ceiling: .swordfish, detailed: true) {
            raw.append(step)
            if step.placement != nil { break }
        }
        guard raw.last?.placement != nil else { return [] }
        let pruned = pruneChain(raw, values: initialValues, initialCand: initialCand)
        return pruned.count <= limit ? pruned : []
    }

    /// Candidate masks implied by the filled digits, or nil if the board breaks a rule.
    public static func candidates(_ board: [Int]) -> [UInt16]? {
        prepare(board)?.1
    }

    /// Apply one technique to an explicit candidate grid. Used by tests and future teaching modes.
    public static func apply(_ technique: Technique, values: inout [Int], candidates: inout [UInt16]) -> Step? {
        var v = values, c = candidates
        guard case let .step(step) = run(technique, &v, &c, detailed: true) else { return nil }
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

    private static func findStep(_ values: inout [Int], _ cand: inout [UInt16], ceiling: Technique, detailed: Bool) -> Step? {
        for technique in Technique.allCases {
            if technique > ceiling { break }
            var trialValues = values
            var trialCand = cand
            guard case let .step(step) = run(technique, &trialValues, &trialCand, detailed: detailed) else { continue }
            values = trialValues
            cand = trialCand
            return step
        }
        return nil
    }

    private static func run(_ technique: Technique, _ values: inout [Int], _ cand: inout [UInt16], detailed: Bool) -> Outcome {
        switch technique {
        case .nakedSingle: nakedSingle(&values, &cand, detailed: detailed)
        case .hiddenSingle: hiddenSingle(&values, &cand, detailed: detailed)
        case .nakedPair: nakedSet(&values, &cand, size: 2, detailed: detailed)
        case .hiddenPair: hiddenSet(&values, &cand, size: 2, detailed: detailed)
        case .pointing: pointing(&values, &cand, detailed: detailed)
        case .claiming: claiming(&values, &cand, detailed: detailed)
        case .nakedTriple: nakedSet(&values, &cand, size: 3, detailed: detailed)
        case .hiddenTriple: hiddenSet(&values, &cand, size: 3, detailed: detailed)
        case .xWing: fish(&values, &cand, size: 2, detailed: detailed)
        case .yWing: yWing(&values, &cand, detailed: detailed)
        case .swordfish: fish(&values, &cand, size: 3, detailed: detailed)
        }
    }

    // MARK: - Preferred cell & chain pruning

    private static func directSingle(at cell: Int, values: [Int], cand: [UInt16]) -> Step? {
        // 1. Naked single at the selected cell.
        if cand[cell].nonzeroBitCount == 1 {
            let digit = Board.digit(ofSingle: cand[cell])
            var v = values, c = cand
            guard place(&v, &c, cell: cell, digit: digit) else { return nil }
            return makeNakedSingleStep(cell: cell, digit: digit, values: values, detailed: true)
        }

        // 2. Hidden single at the selected cell in its box, row, or column.
        let units = [Board.boxes[Board.box(cell)], Board.rows[Board.row(cell)], Board.cols[Board.col(cell)]]
        for unit in units {
            for digit in Board.digits(in: cand[cell]) {
                let b = Board.bit(digit)
                let onlyHere = unit.allSatisfy { $0 == cell || values[$0] != 0 || cand[$0] & b == 0 }
                guard onlyHere else { continue }
                var v = values, c = cand
                guard place(&v, &c, cell: cell, digit: digit) else { continue }
                return makeHiddenSingleStep(cell: cell, digit: digit, unit: unit, values: values, detailed: true)
            }
        }
        return nil
    }

    private static func pruneChain(_ raw: [Step], values: [Int], initialCand: [UInt16]) -> [Step] {
        guard raw.count > 1, let finalStep = raw.last, finalStep.placement != nil else { return raw }
        var elims = Array(raw.dropLast())
        // Backward greedy pruning prefers keeping simpler earlier techniques when two steps overlap.
        for i in stride(from: elims.count - 1, through: 0, by: -1) {
            var trial = elims
            trial.remove(at: i)
            if simulate(trial + [finalStep], values: values, initialCand: initialCand) != nil {
                elims = trial
            }
        }
        return simulate(elims + [finalStep], values: values, initialCand: initialCand) ?? raw
    }

    private static func simulate(_ steps: [Step], values: [Int], initialCand: [UInt16]) -> [Step]? {
        var cand = initialCand
        var rebuilt: [Step] = []
        rebuilt.reserveCapacity(steps.count)
        for var step in steps {
            guard isStillJustified(step, values: values, cand: cand) else { return nil }
            if step.placement == nil {
                var active: [Step.Elimination] = []
                for elim in step.eliminations {
                    let b = Board.bit(elim.digit)
                    if values[elim.cell] == 0 && cand[elim.cell] & b != 0 {
                        cand[elim.cell] ^= b
                        if cand[elim.cell] == 0 { return nil }
                        active.append(elim)
                    }
                }
                if active.isEmpty { return nil }
                step.eliminations = active
                let affected = step.affectedCells
                step.cells = step.patternCells + affected
                if step.technique != .yWing {
                    let dMask = step.digitsMask
                    var marks: [Int: UInt16] = [:]
                    for c in step.patternCells {
                        let m = cand[c] & dMask
                        if m != 0 { marks[c] = m }
                    }
                    step.patternMarks = marks
                }
            }
            rebuilt.append(step)
        }
        return rebuilt
    }

    private static func isStillJustified(_ step: Step, values: [Int], cand: [UInt16]) -> Bool {
        switch step.technique {
        case .nakedSingle:
            guard let p = step.placement else { return false }
            return values[p.cell] == 0 && cand[p.cell] == Board.bit(p.digit)

        case .hiddenSingle:
            guard let p = step.placement, !step.unit.isEmpty else { return false }
            let b = Board.bit(p.digit)
            guard values[p.cell] == 0, cand[p.cell] & b != 0 else { return false }
            return step.unit.allSatisfy { $0 == p.cell || values[$0] != 0 || cand[$0] & b == 0 }

        case .nakedPair, .nakedTriple:
            let size = step.technique == .nakedPair ? 2 : 3
            let union = step.digitsMask
            guard step.patternCells.count == size, !step.unit.isEmpty, union.nonzeroBitCount == size else { return false }
            var actualUnion: UInt16 = 0
            for c in step.patternCells {
                guard values[c] == 0, (2...size).contains(cand[c].nonzeroBitCount), cand[c] & ~union == 0 else { return false }
                actualUnion |= cand[c]
            }
            guard actualUnion == union else { return false }
            return step.eliminations.contains { values[$0.cell] == 0 && cand[$0.cell] & Board.bit($0.digit) != 0 }

        case .hiddenPair, .hiddenTriple:
            let size = step.technique == .hiddenPair ? 2 : 3
            let keep = step.digitsMask
            guard step.patternCells.count == size, !step.unit.isEmpty, keep.nonzeroBitCount == size else { return false }
            let patternSet = Set(step.patternCells)
            for c in step.unit where !patternSet.contains(c) && values[c] == 0 {
                if cand[c] & keep != 0 { return false }
            }
            for digit in step.digits {
                let b = Board.bit(digit)
                let count = step.patternCells.filter { values[$0] == 0 && cand[$0] & b != 0 }.count
                if !(2...size).contains(count) { return false }
            }
            return step.eliminations.contains { values[$0.cell] == 0 && cand[$0.cell] & Board.bit($0.digit) != 0 }

        case .pointing, .claiming:
            guard let digit = step.digits.first, !step.unit.isEmpty, step.patternCells.count >= 2 else { return false }
            let b = Board.bit(digit)
            let patternSet = Set(step.patternCells)
            for c in step.patternCells where values[c] != 0 || cand[c] & b == 0 { return false }
            for c in step.unit where !patternSet.contains(c) && values[c] == 0 {
                if cand[c] & b != 0 { return false }
            }
            return step.eliminations.contains { values[$0.cell] == 0 && cand[$0.cell] & b != 0 }

        case .xWing, .swordfish:
            let size = step.technique == .xWing ? 2 : 3
            guard let digit = step.digits.first, !step.patternCells.isEmpty else { return false }
            let b = Board.bit(digit)
            let rows = Set(step.patternCells.map(Board.row))
            let cols = Set(step.patternCells.map(Board.col))
            guard rows.count == size, cols.count == size else { return false }
            let patternSet = Set(step.patternCells)
            let elimCells = Set(step.eliminations.map(\.cell))
            let byRows: Bool
            if elimCells.allSatisfy({ !rows.contains(Board.row($0)) && cols.contains(Board.col($0)) }) {
                byRows = true
            } else if elimCells.allSatisfy({ !cols.contains(Board.col($0)) && rows.contains(Board.row($0)) }) {
                byRows = false
            } else {
                return false
            }
            if byRows {
                for r in rows {
                    let hits = Board.rows[r].filter { values[$0] == 0 && cand[$0] & b != 0 }
                    guard (2...size).contains(hits.count), hits.allSatisfy({ patternSet.contains($0) }) else { return false }
                }
            } else {
                for c in cols {
                    let hits = Board.cols[c].filter { values[$0] == 0 && cand[$0] & b != 0 }
                    guard (2...size).contains(hits.count), hits.allSatisfy({ patternSet.contains($0) }) else { return false }
                }
            }
            return step.eliminations.contains { values[$0.cell] == 0 && cand[$0.cell] & b != 0 }

        case .yWing:
            guard step.patternCells.count == 3 else { return false }
            for c in step.patternCells {
                guard values[c] == 0, let expected = step.patternMarks[c], cand[c] == expected else { return false }
            }
            return step.eliminations.contains { values[$0.cell] == 0 && cand[$0.cell] & Board.bit($0.digit) != 0 }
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

    /// Minimal set of filled peer cells (at most 1 per other digit) proving a naked single.
    private static func blockingPeersForNakedSingle(_ cell: Int, excluding digit: Int, values: [Int]) -> [Int] {
        let r = Board.row(cell), c = Board.col(cell), b = Board.box(cell)
        var blockers: [Int] = []
        for otherDigit in 1...9 where otherDigit != digit {
            let matches = Board.peers[cell].filter { values[$0] == otherDigit }
            if let best = matches.first(where: { Board.box($0) == b })
                ?? matches.first(where: { Board.row($0) == r })
                ?? matches.first(where: { Board.col($0) == c })
                ?? matches.first {
                blockers.append(best)
            }
        }
        return blockers.sorted()
    }

    /// Minimal greedy cover of filled cells containing `digit` that block all other empty cells in `unit`.
    private static func blockingPeersForHiddenSingle(digit: Int, in unit: [Int], target: Int, values: [Int]) -> [Int] {
        var uncovered = Set(unit.filter { $0 != target && values[$0] == 0 })
        guard !uncovered.isEmpty else { return [] }
        let sources = (0..<81).filter { values[$0] == digit }
        var chosen: [Int] = []
        while !uncovered.isEmpty {
            var bestSource: Int?
            var bestCover: Set<Int> = []
            for source in sources {
                let covered = uncovered.filter { Board.sees(source, $0) }
                if covered.count > bestCover.count {
                    bestCover = covered
                    bestSource = source
                }
            }
            guard let pick = bestSource, !bestCover.isEmpty else { break }
            chosen.append(pick)
            uncovered.subtract(bestCover)
        }
        return chosen.sorted()
    }

    private static func makeNakedSingleStep(cell: Int, digit: Int, values: [Int], detailed: Bool) -> Step {
        guard detailed else {
            return Step(technique: .nakedSingle, text: "", cells: [cell], placement: .init(cell: cell, digit: digit))
        }
        let blockers = blockingPeersForNakedSingle(cell, excluding: digit, values: values)
        return Step(
            technique: .nakedSingle,
            nudge: "Look at \(cellName(cell)) — only one digit can fit here.",
            text: "Only \(digit) can go in \(cellName(cell)).",
            cells: [cell],
            unit: [],
            patternCells: blockers,
            patternMarks: [:],
            digits: [digit],
            eliminations: [],
            placement: .init(cell: cell, digit: digit))
    }

    private static func makeHiddenSingleStep(cell: Int, digit: Int, unit: [Int], values: [Int], detailed: Bool) -> Step {
        guard detailed else {
            return Step(technique: .hiddenSingle, text: "", cells: [cell], placement: .init(cell: cell, digit: digit))
        }
        let unitLabel = Board.unitName(unit)
        let blockers = blockingPeersForHiddenSingle(digit: digit, in: unit, target: cell, values: values)
        return Step(
            technique: .hiddenSingle,
            nudge: "Look at \(unitLabel) — \(digit) only fits in one cell.",
            text: "\(digit) fits in only one cell of \(unitLabel).",
            cells: [cell],
            unit: unit,
            patternCells: blockers,
            patternMarks: [:],
            digits: [digit],
            eliminations: [],
            placement: .init(cell: cell, digit: digit))
    }

    // MARK: - Techniques

    private static func nakedSingle(_ values: inout [Int], _ cand: inout [UInt16], detailed: Bool) -> Outcome {
        for index in 0..<81 where values[index] == 0 && cand[index].nonzeroBitCount == 1 {
            let digit = Board.digit(ofSingle: cand[index])
            let beforeValues = values
            guard place(&values, &cand, cell: index, digit: digit) else { return .contradiction }
            return .step(makeNakedSingleStep(cell: index, digit: digit, values: beforeValues, detailed: detailed))
        }
        return .none
    }

    private static func hiddenSingle(_ values: inout [Int], _ cand: inout [UInt16], detailed: Bool) -> Outcome {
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
                let beforeValues = values
                guard place(&values, &cand, cell: found, digit: digit) else { return .contradiction }
                return .step(makeHiddenSingleStep(cell: found, digit: digit, unit: unit, values: beforeValues, detailed: detailed))
            }
        }
        return .none
    }

    private static func nakedSet(_ values: inout [Int], _ cand: inout [UInt16], size: Int, detailed: Bool) -> Outcome {
        let technique: Technique = size == 2 ? .nakedPair : .nakedTriple
        for unit in Board.units {
            let open = unit.filter { values[$0] == 0 && (2...size).contains(cand[$0].nonzeroBitCount) }
            if open.count < size { continue }
            for group in Board.combinations(open, size) {
                var union: UInt16 = 0
                for index in group { union |= cand[index] }
                guard union.nonzeroBitCount == size else { continue }
                var removed: [Int] = []
                var elims: [Step.Elimination] = []
                var broken = false
                for index in unit where !group.contains(index) && values[index] == 0 && cand[index] & union != 0 {
                    let removedMask = cand[index] & union
                    cand[index] &= ~union
                    if cand[index] == 0 { broken = true }
                    removed.append(index)
                    if detailed {
                        for d in Board.digits(in: removedMask) {
                            elims.append(.init(cell: index, digit: d))
                        }
                    }
                }
                if broken { return .contradiction }
                if removed.isEmpty { continue }
                guard detailed else {
                    return .step(Step(technique: technique, text: "", cells: group + removed, placement: nil))
                }
                let digitList = Board.digits(in: union)
                let digits = joinDigits(digitList)
                let where_ = Board.unitName(unit)
                let marks = Dictionary(uniqueKeysWithValues: group.map { ($0, cand[$0] & union) })
                return .step(Step(
                    technique: technique,
                    nudge: size == 2
                        ? "Look at \(where_) — two cells only allow \(digits)."
                        : "Look at \(where_) — three cells only allow \(digits).",
                    text: size == 2
                        ? "A pair in \(where_) locks \(digits) into two cells."
                        : "A triple in \(where_) locks \(digits) into three cells.",
                    cells: group + removed,
                    unit: unit,
                    patternCells: group,
                    patternMarks: marks,
                    digits: digitList,
                    eliminations: elims,
                    placement: nil))
            }
        }
        return .none
    }

    private static func hiddenSet(_ values: inout [Int], _ cand: inout [UInt16], size: Int, detailed: Bool) -> Outcome {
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
                var elims: [Step.Elimination] = []
                var broken = false
                for index in covered where cand[index] & ~keep != 0 {
                    let removedMask = cand[index] & ~keep
                    cand[index] &= keep
                    if cand[index] == 0 { broken = true }
                    removed.append(index)
                    if detailed {
                        for d in Board.digits(in: removedMask) {
                            elims.append(.init(cell: index, digit: d))
                        }
                    }
                }
                if broken { return .contradiction }
                if removed.isEmpty { continue }
                guard detailed else {
                    return .step(Step(technique: technique, text: "", cells: covered + removed, placement: nil))
                }
                let digitList = group.map { $0.digitIndex + 1 }
                let names = joinDigits(digitList)
                let unitName = Board.unitName(unit)
                let marks = Dictionary(uniqueKeysWithValues: covered.map { ($0, cand[$0] & keep) })
                return .step(Step(
                    technique: technique,
                    nudge: size == 2
                        ? "Look at \(unitName) — \(names) only fit in two cells."
                        : "Look at \(unitName) — \(names) only fit in three cells.",
                    text: size == 2
                        ? "In \(unitName), \(names) share a hidden pair."
                        : "In \(unitName), \(names) share a hidden triple.",
                    cells: covered + removed,
                    unit: unit,
                    patternCells: covered,
                    patternMarks: marks,
                    digits: digitList,
                    eliminations: elims,
                    placement: nil))
            }
        }
        return .none
    }

    private static func pointing(_ values: inout [Int], _ cand: inout [UInt16], detailed: Bool) -> Outcome {
        for box in 0..<9 {
            let cells = Board.boxes[box]
            for digitIndex in 0..<9 {
                let b = UInt16(1) << UInt16(digitIndex)
                let digit = digitIndex + 1
                let hits = cells.filter { values[$0] == 0 && cand[$0] & b != 0 }
                if hits.count < 2 { continue }
                let row = Board.row(hits[0]), col = Board.col(hits[0])
                if hits.allSatisfy({ Board.row($0) == row }) {
                    guard let removed = eliminate(Board.rows[row], b, values, &cand, skip: { Board.box($0) == box }) else { return .contradiction }
                    if !removed.isEmpty {
                        guard detailed else {
                            return .step(Step(technique: .pointing, text: "", cells: hits + removed, placement: nil))
                        }
                        let marks = Dictionary(uniqueKeysWithValues: hits.map { ($0, b) })
                        return .step(Step(
                            technique: .pointing,
                            nudge: "Look at box \(box + 1) — \(digit) only sits in row \(row + 1).",
                            text: "In box \(box + 1), \(digit) points along row \(row + 1).",
                            cells: hits + removed,
                            unit: cells,
                            patternCells: hits,
                            patternMarks: marks,
                            digits: [digit],
                            eliminations: removed.map { .init(cell: $0, digit: digit) },
                            placement: nil))
                    }
                }
                if hits.allSatisfy({ Board.col($0) == col }) {
                    guard let removed = eliminate(Board.cols[col], b, values, &cand, skip: { Board.box($0) == box }) else { return .contradiction }
                    if !removed.isEmpty {
                        guard detailed else {
                            return .step(Step(technique: .pointing, text: "", cells: hits + removed, placement: nil))
                        }
                        let marks = Dictionary(uniqueKeysWithValues: hits.map { ($0, b) })
                        return .step(Step(
                            technique: .pointing,
                            nudge: "Look at box \(box + 1) — \(digit) only sits in column \(col + 1).",
                            text: "In box \(box + 1), \(digit) points along column \(col + 1).",
                            cells: hits + removed,
                            unit: cells,
                            patternCells: hits,
                            patternMarks: marks,
                            digits: [digit],
                            eliminations: removed.map { .init(cell: $0, digit: digit) },
                            placement: nil))
                    }
                }
            }
        }
        return .none
    }

    private static func claiming(_ values: inout [Int], _ cand: inout [UInt16], detailed: Bool) -> Outcome {
        let lines: [(cells: [Int], isRow: Bool, number: Int)] =
            (0..<9).map { (Board.rows[$0], true, $0) } + (0..<9).map { (Board.cols[$0], false, $0) }
        for line in lines {
            for digitIndex in 0..<9 {
                let b = UInt16(1) << UInt16(digitIndex)
                let digit = digitIndex + 1
                let hits = line.cells.filter { values[$0] == 0 && cand[$0] & b != 0 }
                if hits.count < 2 { continue }
                let box = Board.box(hits[0])
                guard hits.allSatisfy({ Board.box($0) == box }) else { continue }
                let inLine: (Int) -> Bool = line.isRow
                    ? { Board.row($0) == line.number }
                    : { Board.col($0) == line.number }
                guard let removed = eliminate(Board.boxes[box], b, values, &cand, skip: inLine) else { return .contradiction }
                if removed.isEmpty { continue }
                guard detailed else {
                    return .step(Step(technique: .claiming, text: "", cells: hits + removed, placement: nil))
                }
                let label = line.isRow ? "row \(line.number + 1)" : "column \(line.number + 1)"
                let marks = Dictionary(uniqueKeysWithValues: hits.map { ($0, b) })
                return .step(Step(
                    technique: .claiming,
                    nudge: "Look at \(label) — \(digit) only fits inside box \(box + 1).",
                    text: "In \(label), \(digit) is claimed by box \(box + 1).",
                    cells: hits + removed,
                    unit: line.cells,
                    patternCells: hits,
                    patternMarks: marks,
                    digits: [digit],
                    eliminations: removed.map { .init(cell: $0, digit: digit) },
                    placement: nil))
            }
        }
        return .none
    }

    private static func fish(_ values: inout [Int], _ cand: inout [UInt16], size: Int, detailed: Bool) -> Outcome {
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
                    guard detailed else {
                        return .step(Step(technique: technique, text: "", cells: pattern + removed, placement: nil))
                    }
                    let lineWord = byRows ? "rows" : "columns"
                    let crossWord = byRows ? "columns" : "rows"
                    let lineNums = joinDigits(group.map { $0.line + 1 })
                    let coverNums = joinDigits(cover.sorted().map { $0 + 1 })
                    let marks = Dictionary(uniqueKeysWithValues: pattern.map { ($0, b) })
                    return .step(Step(
                        technique: technique,
                        nudge: "Look for \(digit) in \(lineWord) \(lineNums) — it lines up on \(crossWord) \(coverNums).",
                        text: size == 2
                            ? "\(digit) forms an X-Wing on \(lineWord) \(lineNums), locking \(crossWord) \(coverNums)."
                            : "\(digit) forms a swordfish on \(lineWord) \(lineNums), locking \(crossWord) \(coverNums).",
                        cells: pattern + removed,
                        unit: [],
                        patternCells: pattern,
                        patternMarks: marks,
                        digits: [digit],
                        eliminations: removed.map { .init(cell: $0, digit: digit) },
                        placement: nil))
                }
            }
        }
        return .none
    }

    private static func yWing(_ values: inout [Int], _ cand: inout [UInt16], detailed: Bool) -> Outcome {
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
                    let rightMask = cand[right]
                    guard rightMask == other | wing else { continue }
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
                    guard detailed else {
                        return .step(Step(technique: .yWing, text: "", cells: [pivot, left, right] + removed, placement: nil))
                    }
                    let digit = Board.digit(ofSingle: wing)
                    let pattern = [pivot, left, right]
                    return .step(Step(
                        technique: .yWing,
                        nudge: "Look at \(cellName(pivot)) and its two wings — one wing must be \(digit).",
                        text: "A Y-Wing pivoted at \(cellName(pivot)) removes \(digit) from cells that see both wings.",
                        cells: pattern + removed,
                        unit: [],
                        patternCells: pattern,
                        patternMarks: [pivot: pivotMask, left: leftMask, right: rightMask],
                        digits: [digit],
                        eliminations: removed.map { .init(cell: $0, digit: digit) },
                        placement: nil))
                }
            }
        }
        return .none
    }
}
