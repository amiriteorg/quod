import Testing
@testable import SudokuEngine

@Suite struct LessonTests {
    @Test(arguments: Technique.allCases)
    func everyPositionTeachesItsTechnique(_ technique: Technique) {
        let lessons = Lessons.lessons(technique)
        #expect(lessons.count == Lessons.perTechnique, "A board the technique does not work on is dropped")
        #expect(Set(lessons.map(\.board)).count == lessons.count)
        for lesson in lessons {
            #expect(lesson.step.technique == technique)
            #expect(Solver.countSolutions(lesson.board, limit: 2) == 1, "\(lesson.id) comes from a proper puzzle")
            #expect(!lesson.answer.isEmpty)
            #expect(lesson.answer.allSatisfy { lesson.board[$0] == 0 })
            if lesson.step.placement == nil { #expect(!lesson.step.eliminations.isEmpty) }
        }
    }

    /// The grader reports the first instance it meets, so reordering the board brings up any other one.
    /// A second instance would mark a player wrong for a right answer.
    @Test(arguments: Technique.allCases)
    func thereIsOnlyOneRightAnswer(_ technique: Technique) {
        for lesson in Lessons.lessons(technique) {
            var rng = SeededRandom(seed: lesson.id)
            for _ in 0..<80 {
                let bands = rng.shuffled([0, 1, 2]), stacks = rng.shuffled([0, 1, 2])
                let rows = bands.flatMap { band in rng.shuffled([0, 1, 2]).map { band * 3 + $0 } }
                let cols = stacks.flatMap { stack in rng.shuffled([0, 1, 2]).map { stack * 3 + $0 } }
                let digits = [0] + rng.shuffled([1, 2, 3, 4, 5, 6, 7, 8, 9])
                let flip = rng.next() < 0.5
                let source = (0..<81).map { flip ? rows[$0 % 9] * 9 + cols[$0 / 9] : rows[$0 / 9] * 9 + cols[$0 % 9] }
                var values = source.map { digits[lesson.board[$0]] }
                var marks = Grader.candidates(values)!
                guard let step = Grader.apply(technique, values: &values, candidates: &marks) else {
                    Issue.record("\(lesson.id): not found after reordering")
                    continue
                }
                let cells = step.placement.map { [$0.cell] } ?? step.patternCells
                #expect(Set(cells.map { source[$0] }) == lesson.answer, "\(lesson.id) has a second answer")
            }
        }
    }

    @Test func everyTechniqueIsExplained() {
        for technique in Technique.allCases {
            #expect(!technique.explanation.isEmpty)
            #expect(technique.task(cells: 3).hasSuffix("."))
        }
    }
}
