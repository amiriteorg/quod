package app.quod.game

import app.quod.engine.Difficulty
import java.time.DayOfWeek
import java.time.Instant

/** Which solves a history view counts. */
enum class HistorySource(val rawValue: String) {
    All("all"),
    Daily("daily"),
    Practice("practice");

    val id: String get() = rawValue
    val title: String
        get() = when (this) {
            All -> "All"
            Daily -> "Daily"
            Practice -> "Practice"
        }

    fun includes(kind: PuzzleKind): Boolean = when (this) {
        All -> true
        Daily -> kind.isDaily
        Practice -> !kind.isDaily
    }
}

/**
 * Questions about past solves, answered from the records alone. Pure, so the Me tab, the History
 * screen and the tests all agree. Port of `SudokuStore+History.swift`.
 */
object SolveHistory {
    /** A level's solves from one source, newest first. */
    fun solves(records: List<SolveRecord>, level: Difficulty, source: HistorySource = HistorySource.All): List<SolveRecord> =
        records.filter { it.difficulty == level && source.includes(it.kind) }.sortedByDescending { it.finishedAt }

    /**
     * Mean time of the unassisted solves. Solves with hints are left out, as they are from bests,
     * so a hinted crawl never drags the number around. Null when there is nothing to average.
     */
    fun average(records: List<SolveRecord>, level: Difficulty, source: HistorySource = HistorySource.All): Double? {
        val times = records.filter { it.difficulty == level && it.countsForBest && source.includes(it.kind) }.map { it.seconds }
        if (times.isEmpty()) return null
        return times.sum() / times.size
    }

    /** Fastest unassisted time, as [SudokuStore.best] reports it, for one source. */
    fun best(records: List<SolveRecord>, level: Difficulty, source: HistorySource = HistorySource.All): Double? =
        records.filter { it.difficulty == level && it.countsForBest && source.includes(it.kind) }.minOfOrNull { it.seconds }

    /** One point on the trend chart. */
    data class TrendPoint(
        /** 1 for the oldest solve shown. */
        val ordinal: Int,
        val id: String,
        val seconds: Double,
        val assisted: Boolean,
        val finishedAt: Instant,
    )

    /** The most recent [limit] solves, oldest first, for a left-to-right chart. */
    fun trend(records: List<SolveRecord>, level: Difficulty, source: HistorySource = HistorySource.All, limit: Int = 30): List<TrendPoint> {
        val recent = solves(records, level, source).take(maxOf(0, limit)).reversed()
        return recent.mapIndexed { offset, record ->
            TrendPoint(offset + 1, record.id, record.seconds, !record.countsForBest, record.finishedAt)
        }
    }
}

/** A year of play, a square a day: what was solved on each, whatever puzzle it was. Port of `PlayYear`. */
class PlayYear(records: List<SolveRecord>, ending: Day, firstDayOfWeek: DayOfWeek) {
    data class Tally(val solved: Int = 0, val seconds: Double = 0.0)

    /**
     * Fifty-three weeks, oldest first, each from [firstDayOfWeek]; the last one holds the day it ends
     * on, and that week's days still to come are null.
     */
    val weeks: List<List<Day?>>

    /** Only the days in [weeks] with something solved. */
    val days: Map<Day, Tally>

    init {
        val sinceWeekStart = Math.floorMod(ending.toLocalDate().dayOfWeek.value - firstDayOfWeek.value, 7)
        val first = ending.adding(-(52 * 7 + sinceWeekStart))
        weeks = List(53) { week -> List(7) { offset -> first.adding(week * 7 + offset).takeIf { it <= ending } } }
        days = records.filter { it.solvedOn in first..ending }
            .groupingBy { it.solvedOn }
            .fold(Tally()) { tally, record -> Tally(tally.solved + 1, tally.seconds + record.seconds) }
    }

    val solved: Int get() = days.values.sumOf { it.solved }
    val seconds: Double get() = days.values.sumOf { it.seconds }
}
