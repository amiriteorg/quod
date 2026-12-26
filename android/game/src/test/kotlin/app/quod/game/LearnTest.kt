package app.quod.game

import app.quod.engine.Lessons
import app.quod.engine.Technique
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Port of `LearnTests.swift`. */
class LearnTest {
    private val storage = InMemoryStorage()
    private val store = LearnStore(storage)

    private val LessonSession.lesson get() = state.value.lesson
    private fun LessonSession.find() = lesson.answer.forEach { tap(it) }

    @Test fun tappingThePatternFindsItAndIsRemembered() {
        val s = LessonSession(Technique.XWing, store)
        s.find()
        assertEquals(LessonSession.Phase.Found, s.state.value.phase)
        assertEquals(1, store.progress.foundCount(Technique.XWing))
        assertEquals("The iPhone app's file", "{\"x-wing\":[0]}", storage.read("sudoku/learn.json")!!.decodeToString())
        assertTrue("Kept across launches", LearnStore(storage).progress.isFound(s.lesson))
        assertEquals("Coming back opens the next one", 1, LessonSession(Technique.XWing, store).state.value.index)
    }

    @Test fun aNearMissKeepsTheRightCells() {
        val s = LessonSession(Technique.NakedPair, store)
        val right = s.lesson.answer.first()
        val wrong = (0 until 81).first { s.lesson.board[it] == 0 && it !in s.lesson.answer }
        s.tap(right)
        s.tap(wrong)
        val state = s.state.value
        assertEquals(LessonSession.Phase.Looking, state.phase)
        assertEquals(setOf(right), state.picks)
        assertEquals(1, state.misses[wrong])
        assertEquals("One of those belongs. The other doesn’t.", state.remark)
        assertEquals(0, store.progress.totalFound)
        s.tap(right)
        assertTrue("A second tap takes a pick back", s.state.value.picks.isEmpty())
    }

    @Test fun beingShownDoesNotCount() {
        val s = LessonSession(Technique.HiddenSingle, store)
        assertFalse("Notes would give a single away", s.showsNotes)
        s.show()
        assertEquals(LessonSession.Phase.Shown, s.state.value.phase)
        assertEquals(0, store.progress.totalFound)
        s.retry()
        s.find()
        assertEquals("It can be found on a second try", 1, store.progress.foundCount(Technique.HiddenSingle))
    }

    @Test fun aTechniqueIsLearnedWhenEveryPositionIsFound() {
        assertEquals(Technique.NakedSingle, store.progress.suggested)
        val s = LessonSession(Technique.NakedSingle, store)
        repeat(Lessons.perTechnique) {
            assertFalse(store.progress.isLearned(Technique.NakedSingle))
            s.find()
            s.nextIndex?.let(s::go)
        }
        assertTrue(store.progress.isLearned(Technique.NakedSingle))
        assertNull(s.nextIndex)
        assertEquals(Technique.HiddenSingle, store.progress.suggested)
        assertEquals(66, LearnProgress.total)
    }

    @Test fun filledCellsCannotBePicked() {
        val s = LessonSession(Technique.YWing, store)
        s.tap(s.lesson.board.indexOfFirst { it != 0 })
        assertTrue(s.state.value.picks.isEmpty())
    }

    @Test fun theLensAndTheNudgeAreForLooking() {
        val s = LessonSession(Technique.Pointing, store)
        s.toggleLens(3)
        assertEquals(3, s.state.value.lens)
        s.toggleLens(3)
        assertNull(s.state.value.lens)
        s.nudge()
        assertEquals(s.lesson.step.nudge, s.state.value.remark)
        s.show()
        s.toggleLens(3)
        assertNull(s.state.value.lens)
        assertNull(s.state.value.remark)
    }
}
