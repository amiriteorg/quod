package app.quod.games.ui.state

import androidx.compose.runtime.Immutable

/**
 * SudokuGame `Trophy`. `symbol` keeps the SF Symbol name from Swift; the UI maps it to an Android
 * icon (see `QuodIcons.symbol`).
 */
@Immutable
data class Trophy(val id: String, val name: String, val detail: String, val symbol: String)

/** SudokuGame `Trophies.all`, in display order. Copy, not logic: the model decides who earns what. */
object Trophies {
    val all: List<Trophy> = listOf(
        Trophy("first", "First grid", "Finish any puzzle", "square.grid.3x3"),
        Trophy("easy", "Warm up", "Finish an easy puzzle", "sun.min"),
        Trophy("medium", "Steady hand", "Finish a medium puzzle", "hand.raised"),
        Trophy("hard", "Deep water", "Finish a hard puzzle", "water.waves"),
        Trophy("daily", "Today, done", "Finish a daily puzzle", "calendar"),
        Trophy("trio", "Full set", "Finish all three dailies in one day", "square.stack.3d.up"),
        Trophy("streak3", "Three days", "Reach a 3-day streak", "flame"),
        Trophy("streak7", "A full week", "Reach a 7-day streak", "flame.fill"),
        Trophy("streak30", "A month of mornings", "Reach a 30-day streak", "sunrise"),
        Trophy("streak100", "Hundred", "Reach a 100-day streak", "rosette"),
        Trophy("clean", "Clean sheet", "Finish with no mistakes and no hints", "checkmark.seal"),
        Trophy("alone", "On your own", "Finish a hard puzzle with no hints", "figure.walk"),
        Trophy("ink", "Ink only", "Finish medium or hard without notes", "pencil.slash"),
        Trophy("quick", "Quick", "Finish easy in under 3 minutes", "hare"),
        Trophy("swift", "Swift", "Finish medium in under 6 minutes", "bolt"),
        Trophy("lightning", "Lightning", "Finish hard in under 10 minutes", "bolt.fill"),
        Trophy("ten", "Ten grids", "Finish ten puzzles", "10.circle"),
        Trophy("fifty", "Fifty grids", "Finish fifty puzzles", "50.circle"),
        Trophy("hundred", "A hundred grids", "Finish a hundred puzzles", "100.circle"),
        Trophy("book", "In the margins", "Finish in the Book style", "book.closed"),
        Trophy("pixel", "Sprite", "Finish in the Pixel style", "square.grid.4x3.fill"),
        Trophy("night", "After dark", "Finish in Night mode", "moon.stars"),
        Trophy("archive", "Time traveller", "Finish a daily from an earlier day", "clock.arrow.circlepath"),
        Trophy("best", "Personal best", "Beat your best time", "stopwatch"),
    )

    fun trophy(id: String): Trophy? = all.firstOrNull { it.id == id }
}

/** SudokuGame `Accomplishment`: a long-running goal with three tiers. */
@Immutable
data class Accomplishment(
    val id: String,
    val name: String,
    val symbol: String,
    val measure: Measure,
    val tiers: List<Int>,
    val detail: (Int) -> String,
) {
    enum class Measure { Count, Fastest }

    /** Tiers reached for a measured value (null: nothing yet). */
    fun tier(value: Int?): Int {
        if (value == null) return 0
        return when (measure) {
            Measure.Count -> tiers.count { value >= it }
            Measure.Fastest -> tiers.count { value <= it }
        }
    }
}

/** SudokuGame `Accomplishments.all`. */
object Accomplishments {
    val all: List<Accomplishment> = listOf(
        Accomplishment("solver", "Solver", "checkmark.seal", Accomplishment.Measure.Count, listOf(10, 50, 250)) { "Solve $it puzzles" },
        Accomplishment("habit", "Habit", "flame", Accomplishment.Measure.Count, listOf(3, 7, 30)) { "Reach a $it-day streak" },
        Accomplishment("purist", "Purist", "lightbulb.slash", Accomplishment.Measure.Count, listOf(5, 25, 100)) { "$it solves with no hints" },
        Accomplishment("clean", "Clean Hands", "sparkles", Accomplishment.Measure.Count, listOf(5, 25, 100)) { "$it solves with no hints or mistakes" },
        Accomplishment("deep", "Deep Water", "fish", Accomplishment.Measure.Count, listOf(1, 10, 50)) {
            if (it == 1) "Solve a hard puzzle" else "Solve $it hard puzzles"
        },
        Accomplishment("quick", "Quickdraw", "hare", Accomplishment.Measure.Fastest, listOf(300, 180, 90)) {
            "Easy in under ${Clock.format(it.toDouble())}"
        },
        Accomplishment("traveller", "Time Traveller", "clock.arrow.circlepath", Accomplishment.Measure.Count, listOf(1, 10, 50)) {
            if (it == 1) "Solve a daily from an earlier day" else "Solve $it earlier dailies"
        },
        Accomplishment("completionist", "Full Set", "square.stack.3d.up", Accomplishment.Measure.Count, listOf(1, 7, 30)) {
            if (it == 1) "All three dailies in one day" else "All three dailies on $it days"
        },
        Accomplishment("owl", "Night Owl", "moon.stars", Accomplishment.Measure.Count, listOf(1, 10, 50)) {
            if (it == 1) "Solve in Night mode" else "$it solves in Night mode"
        },
        Accomplishment("ink", "Inkslinger", "signature", Accomplishment.Measure.Count, listOf(1, 10, 25)) {
            "$it medium or hard ${if (it == 1) "solve" else "solves"} with no notes"
        },
    )
}
