package app.quod.game

/** The words that go with a shared solve. Port of `SolveShare.swift`; the app gives days their local form. */
object SolveShare {
    /** "Daily · 26 Dec · Medium", or "Practice #7 · Hard". */
    fun title(record: SolveRecord, shortTitle: (Day) -> String): String = when (val kind = record.kind) {
        is PuzzleKind.Daily -> "Daily · ${shortTitle(kind.day)} · ${record.difficulty.title}"
        is PuzzleKind.Practice -> "Practice #${kind.number} · ${record.difficulty.title}"
    }

    /** What was good about it: nothing when there were both mistakes and hints. */
    fun merits(record: SolveRecord): List<String> = buildList {
        if (record.mistakes == 0) add("no mistakes")
        if (record.hints == 0) add("no hints")
    }

    /** The streak a solve was part of, when that is worth showing: an archive solve is no part of one. */
    fun streak(record: SolveRecord, streak: Int?): Int? = streak?.takeIf { record.countsForStreak && it > 1 }

    /** [streak] is the streak it was part of, or null when that is not known. */
    fun text(record: SolveRecord, streak: Int?, shortTitle: (Day) -> String): String = buildList {
        add("Quod · Sudoku")
        add(title(record, shortTitle))
        val merits = merits(record).joinToString(", ")
        add("⏱ ${Clock.format(record.seconds)}" + if (merits.isEmpty()) "" else " · $merits")
        streak(record, streak)?.let { add("🔥 $it-day streak") }
    }.joinToString("\n")
}
