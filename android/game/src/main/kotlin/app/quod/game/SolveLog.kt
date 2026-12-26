package app.quod.game

import app.quod.engine.Grader
import app.quod.engine.Technique
import kotlinx.serialization.Serializable

/**
 * Every digit of a solve in the order it went in, for replaying it afterwards.
 *
 * Kept beside the records on this device, one small file per solve. It is never synced: a game
 * carried on from another device logs what arrived from there at the moment it arrived.
 *
 * Port of `SolveLog.swift`; [packed] is [Event]s, one number each.
 */
@Serializable
data class SolveLog(val id: String, val givens: List<Int>, val solution: List<Int>, val packed: List<Int>) {
    constructor(id: String, givens: List<Int>, solution: List<Int>, events: Iterable<Event>) :
        this(id, givens, solution, events.map { it.packed })

    /** A cell changing: a digit written, or (0) cleared. */
    data class Event(
        /** On the game's clock. */
        val seconds: Int,
        val cell: Int,
        val digit: Int,
        /** Placed by a hint rather than the player. */
        val byHint: Boolean = false,
    ) {
        /** One number per event, to keep a game's save small: seconds, then cell, hint and digit. */
        val packed: Int get() = seconds * 2000 + cell * 20 + (if (byHint) 10 else 0) + digit

        companion object {
            fun unpack(packed: Int): Event? {
                val rest = packed % 2000
                if (packed < 0 || rest / 20 >= 81) return null
                return Event(seconds = packed / 2000, cell = rest / 20, digit = rest % 10, byHint = rest % 20 >= 10)
            }
        }
    }

    val events: List<Event> get() = packed.mapNotNull(Event::unpack)

    companion object {
        /** A solve longer than this is not logged past it. The longest real ones are a few hundred. */
        internal const val CAP = 1000

        /** The log a finished game leaves, or null when it has none (it was begun before logs existed). */
        fun of(game: SavedGame): SolveLog? =
            game.log?.takeIf { it.isNotEmpty() }?.let { SolveLog(game.id, game.givens, game.solution, it) }
    }
}

/** A solve told back: the board at any point in it, the order it was filled, where it slowed down. */
class SolveStory private constructor(
    val givens: List<Int>,
    val solution: List<Int>,
    val events: List<SolveLog.Event>,
    /**
     * The board before the first event. Cells the log never mentions (written before it began) are
     * there from the start, so the last board is always the solved one.
     */
    val opening: List<Int>,
) {
    /** The board after the first [count] events. */
    fun board(after: Int): List<Int> {
        val board = opening.toMutableList()
        for (event in events.take(maxOf(0, after))) board[event.cell] = event.digit
        return board
    }

    /** When each cell got its final digit, 0 for the first and 1 for the last. Givens have none. */
    val order: List<Double?> by lazy {
        val settled = LinkedHashMap<Int, Int>()
        events.forEachIndexed { offset, event -> if (event.digit != 0) settled[event.cell] = offset }
        val ranked = settled.entries.sortedBy { it.value }.map { it.key }
        val order = givens.map { if (it == 0) 0.0 else null }.toMutableList()
        ranked.forEachIndexed { rank, cell -> order[cell] = (rank + 1).toDouble() / ranked.size }
        order
    }

    /** The longest gap between two digits going in right. */
    data class Pause(
        val seconds: Int,
        /** The events before it, so `board(after)` is what the player was looking at. */
        val after: Int,
        /** The digit that ended it. */
        val event: SolveLog.Event,
        /** The hardest technique on the way to the next digit from there, if the techniques find one. */
        val technique: Technique?,
    )

    val longestPause: Pause? by lazy {
        var best: Pause? = null
        var previous: Int? = null
        events.forEachIndexed { offset, event ->
            if (event.digit != solution[event.cell]) return@forEachIndexed
            val gap = previous?.let { event.seconds - it } ?: 0
            if (gap > (best?.seconds ?: 0)) best = Pause(gap, offset, event, technique = null)
            previous = event.seconds
        }
        best?.let { pause ->
            // Wrong digits on the board would send the techniques astray: look without them.
            val board = board(pause.after).mapIndexed { cell, digit -> if (digit == solution[cell]) digit else 0 }
            pause.copy(technique = Grader.hintSteps(board, preferredCell = pause.event.cell).maxOfOrNull { it.technique })
        }
    }

    companion object {
        /** The story [log] tells, or null when it is damaged or does not end in the solution. */
        fun of(log: SolveLog): SolveStory? {
            if (log.givens.size != 81 || log.solution.size != 81) return null
            val events = log.events
            val last = events.associate { it.cell to it.digit }
            if (events.isEmpty() || last.any { (cell, digit) -> log.solution[cell] != digit }) return null
            val opening = List(81) { cell ->
                if (log.givens[cell] != 0) log.givens[cell] else if (cell in last) 0 else log.solution[cell]
            }
            return SolveStory(log.givens, log.solution, events, opening)
        }
    }
}
