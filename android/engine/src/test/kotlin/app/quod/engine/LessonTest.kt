package app.quod.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Port of `LessonTests.swift`. */
class LessonTest {
    @Test fun everyPositionTeachesItsTechnique() {
        for (technique in Technique.entries) {
            val lessons = Lessons.lessons(technique)
            assertEquals("$technique: a board the technique does not work on is dropped", Lessons.perTechnique, lessons.size)
            assertEquals(lessons.size, lessons.map { it.board }.toSet().size)
            for (lesson in lessons) {
                assertEquals(technique, lesson.step.technique)
                assertEquals("${lesson.id} comes from a proper puzzle", 1, Solver.countSolutions(lesson.board, limit = 2))
                assertTrue(lesson.answer.isNotEmpty())
                assertTrue(lesson.answer.all { lesson.board[it] == 0 })
                if (lesson.step.placement == null) assertTrue(lesson.step.eliminations.isNotEmpty())
            }
        }
    }

    /**
     * The grader reports the first instance it meets, so reordering the board brings up any other one.
     * A second instance would mark a player wrong for a right answer.
     */
    @Test fun thereIsOnlyOneRightAnswer() {
        val three = listOf(0, 1, 2)
        for (technique in Technique.entries) for (lesson in Lessons.lessons(technique)) {
            val rng = SeededRandom(lesson.id)
            repeat(80) {
                val bands = rng.shuffled(three)
                val stacks = rng.shuffled(three)
                val rows = bands.flatMap { band -> rng.shuffled(three).map { band * 3 + it } }
                val cols = stacks.flatMap { stack -> rng.shuffled(three).map { stack * 3 + it } }
                val digits = listOf(0) + rng.shuffled((1..9).toList())
                val flip = rng.next() < 0.5
                val source = (0 until 81).map { if (flip) rows[it % 9] * 9 + cols[it / 9] else rows[it / 9] * 9 + cols[it % 9] }
                val values = source.map { digits[lesson.board[it]] }
                val marks = requireNotNull(Grader.candidates(values))
                val step = Grader.apply(technique, values.toIntArray(), marks.toIntArray())
                assertNotNull("${lesson.id}: not found after reordering", step)
                val cells = step!!.placement?.let { listOf(it.cell) } ?: step.patternCells
                assertEquals("${lesson.id} has a second answer", lesson.answer, cells.map { source[it] }.toSet())
            }
        }
    }

    @Test fun everyTechniqueIsExplained() {
        for (technique in Technique.entries) {
            assertTrue(technique.explanation.isNotEmpty())
            assertTrue(technique.task(cells = 3).endsWith("."))
        }
        assertEquals("a hidden pair", Technique.HiddenPair.inSentence)
        assertEquals("an X-Wing", Technique.XWing.inSentence)
    }
}
