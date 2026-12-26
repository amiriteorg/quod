package app.quod.game

import app.quod.engine.Difficulty
import app.quod.engine.Lesson
import app.quod.engine.Lessons
import app.quod.engine.Technique
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer

/** What a player has found so far: technique raw value to the indexes of its positions found without being shown. */
data class LearnProgress(val found: Map<String, Set<Int>> = emptyMap()) {
    fun foundCount(technique: Technique): Int = found[technique.rawValue]?.size ?: 0
    val totalFound: Int get() = Technique.entries.sumOf { foundCount(it) }

    fun isFound(lesson: Lesson): Boolean = found[lesson.technique.rawValue]?.contains(lesson.index) ?: false
    fun isLearned(technique: Technique): Boolean = foundCount(technique) >= Lessons.perTechnique

    /** The technique to suggest: the first, in the grader's order, with positions left to find. */
    val suggested: Technique? get() = Technique.entries.firstOrNull { !isLearned(it) }

    /** The lesson to open a technique on: its first position not found yet, or the first of all. */
    fun startIndex(technique: Technique): Int =
        (0 until Lessons.perTechnique).firstOrNull { found[technique.rawValue]?.contains(it) != true } ?: 0

    companion object {
        val total: Int = Technique.entries.size * Lessons.perTechnique
    }
}

/** Which lesson positions the player has found, kept on this device (`sudoku/learn.json`). Port of `LearnStore`. */
class LearnStore(storage: QuodStorage, clock: QuodClock = QuodClock.system) {
    private val file = mapStore(storage, "sudoku", "learn", SetSerializer(Int.serializer()), clock)
    private val _state = MutableStateFlow(LearnProgress(file.load() ?: emptyMap()))

    val state: StateFlow<LearnProgress> = _state.asStateFlow()
    val progress: LearnProgress get() = _state.value

    fun markFound(lesson: Lesson) {
        if (progress.isFound(lesson)) return
        val key = lesson.technique.rawValue
        val found = progress.found + (key to (progress.found[key].orEmpty() + lesson.index).sorted().toSet())
        file.save(found)
        _state.value = LearnProgress(found)
    }
}

/**
 * One technique's positions, one at a time: tap the cells of the pattern, then see why it works.
 * Port of `LessonSession` in `Learn.swift`. Collect [state]; call it from the main thread.
 */
class LessonSession(
    val technique: Technique,
    private val store: LearnStore,
    private val feedback: (Haptics.Event) -> Unit = {},
) {
    enum class Phase { Looking, Found, Shown }

    data class State(
        val lesson: Lesson,
        val picks: Set<Int> = emptySet(),
        val phase: Phase = Phase.Looking,
        /** What to say under the board while looking: how the last try went, or a nudge asked for. */
        val remark: String? = null,
        /** A digit whose notes stand out on the board. Most patterns are found one digit at a time. */
        val lens: Int? = null,
        /** Bumped to shake the cells that were wrong. */
        val misses: Map<Int, Int> = emptyMap(),
    ) {
        val index: Int get() = lesson.index
    }

    val lessons: List<Lesson> = Lessons.lessons(technique)

    private val _state = MutableStateFlow(State(lessons[store.progress.startIndex(technique)]))
    val state: StateFlow<State> = _state.asStateFlow()
    private var now: State
        get() = _state.value
        set(value) { _state.value = value }

    /** Singles are found by scanning the digits, so notes would give them away. */
    val showsNotes: Boolean get() = technique.difficulty != Difficulty.Easy

    fun tap(cell: Int) {
        if (now.phase != Phase.Looking) return
        if (now.lesson.board[cell] != 0) {
            feedback(Haptics.Event.Deny)
            return
        }
        if (cell in now.picks) {
            now = now.copy(picks = now.picks - cell)
            feedback(Haptics.Event.Tick)
            return
        }
        now = now.copy(picks = now.picks + cell)
        if (now.picks.size < now.lesson.answer.size) feedback(Haptics.Event.Tick) else check()
    }

    private fun check() {
        val answer = now.lesson.answer
        val right = now.picks intersect answer
        if (right.size == answer.size) {
            now = now.copy(phase = Phase.Found, remark = null, lens = null)
            store.markFound(now.lesson)
            feedback(Haptics.Event.UnitComplete)
            return
        }
        val remark = when {
            answer.size == 1 -> "Not that one. Try another."
            right.isEmpty() -> "None of those. Try again."
            right.size == 1 && answer.size == 2 -> "One of those belongs. The other doesn’t."
            right.size == 1 -> "One of those belongs. The rest don’t."
            else -> "${right.size} of those belong. The rest don’t."
        }
        val misses = now.misses + (now.picks - right).associateWith { (now.misses[it] ?: 0) + 1 }
        // The right cells stay picked, so a near miss is a step forward.
        now = now.copy(picks = right, remark = remark, misses = misses)
        feedback(Haptics.Event.Mistake)
    }

    fun toggleLens(digit: Int) {
        if (now.phase != Phase.Looking) return
        now = now.copy(lens = if (now.lens == digit) null else digit)
        feedback(Haptics.Event.Tick)
    }

    fun nudge() {
        if (now.phase != Phase.Looking) return
        now = now.copy(remark = now.lesson.step.nudge)
        feedback(Haptics.Event.Press)
    }

    /** Give up the answer. It explains the position but does not count as found. */
    fun show() {
        if (now.phase != Phase.Looking) return
        now = now.copy(phase = Phase.Shown, picks = emptySet(), lens = null, remark = null)
        feedback(Haptics.Event.Press)
    }

    fun go(to: Int) {
        val lesson = lessons.getOrNull(to) ?: return
        now = State(lesson)
        feedback(Haptics.Event.Tick)
    }

    fun retry() = go(now.index)

    /**
     * The next position to try after this one: the next not found yet, wrapping around. Null when the
     * others are all found.
     */
    val nextIndex: Int?
        get() = (1 until lessons.size).map { (now.index + it) % lessons.size }.firstOrNull { !store.progress.isFound(lessons[it]) }
}
