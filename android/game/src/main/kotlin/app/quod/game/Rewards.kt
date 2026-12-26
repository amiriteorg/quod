package app.quod.game

import app.quod.engine.Difficulty

/** Stickers and titles owed or granted. */
data class Rewards(val stickers: List<String>, val titles: List<String>)

/**
 * A long-running goal with three tiers. The first tier gives a sticker, the second a title,
 * the third the holo edition of the sticker. Equal by [id].
 *
 * Port of `Accomplishments.swift`.
 */
class Accomplishment(
    val id: String,
    val name: String,
    /** SF Symbol name on iOS. */
    val symbol: String,
    val measure: Measure,
    val tiers: List<Int>,
    /** "Solve %d puzzles"-style detail for a tier threshold. */
    val detail: (Int) -> String,
) {
    enum class Measure {
        /** Higher is better; tiers are counts. */
        Count,
        /** Lower is better; tiers are seconds. */
        Fastest,
    }

    /** The rewards for reaching a tier (1-based). */
    fun rewards(tier: Int): Rewards = when (tier) {
        1 -> Rewards(listOf(id), emptyList())
        2 -> Rewards(emptyList(), listOf(id))
        3 -> Rewards(listOf("$id-holo"), emptyList())
        else -> Rewards(emptyList(), emptyList())
    }

    /** Tiers reached for a measured value (null means nothing yet). */
    fun tier(value: Int?): Int {
        if (value == null) return 0
        return when (measure) {
            Measure.Count -> tiers.count { value >= it }
            Measure.Fastest -> tiers.count { value <= it }
        }
    }

    override fun equals(other: Any?): Boolean = other is Accomplishment && other.id == id
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = "Accomplishment($id)"
}

/** Everything measured for accomplishments, computed from finished solves. */
data class SolveSummary(
    val total: Int = 0,
    val unassisted: Int = 0,
    val perfect: Int = 0,
    val hard: Int = 0,
    val bestEasy: Int? = null,
    val archive: Int = 0,
    val fullDays: Int = 0,
    val night: Int = 0,
    val inkOnly: Int = 0,
    val longestStreak: Int = 0,
) {
    companion object {
        operator fun invoke(records: List<SolveRecord>, longestStreak: Int): SolveSummary {
            var unassisted = 0
            var perfect = 0
            var hard = 0
            var bestEasy: Int? = null
            var archive = 0
            var night = 0
            var inkOnly = 0
            val dailies = HashMap<Day, MutableSet<Difficulty>>()
            for (r in records) {
                if (r.hints == 0) unassisted += 1
                if (r.hints == 0 && r.mistakes == 0) perfect += 1
                if (r.difficulty == Difficulty.Hard) hard += 1
                if (r.difficulty == Difficulty.Easy && r.hints == 0) bestEasy = minOf(bestEasy ?: Int.MAX_VALUE, r.seconds.toInt())
                val day = r.kind.day
                if (day != null) {
                    if (day < r.solvedOn) archive += 1
                    dailies.getOrPut(day) { HashSet() }.add(r.difficulty)
                }
                if (r.appearance == Appearance.Night) night += 1
                if (r.difficulty != Difficulty.Easy && !r.usedNotes && r.hints == 0) inkOnly += 1
            }
            return SolveSummary(
                total = records.size,
                unassisted = unassisted,
                perfect = perfect,
                hard = hard,
                bestEasy = bestEasy,
                archive = archive,
                fullDays = dailies.values.count { it.size == 3 },
                night = night,
                inkOnly = inkOnly,
                longestStreak = longestStreak,
            )
        }
    }
}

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
            if (it == 1) "All three dailies of one day" else "All three dailies on $it days"
        },
        Accomplishment("owl", "Night Owl", "moon.stars", Accomplishment.Measure.Count, listOf(1, 10, 50)) {
            if (it == 1) "Solve in Night mode" else "$it solves in Night mode"
        },
        Accomplishment("ink", "Inkslinger", "signature", Accomplishment.Measure.Count, listOf(1, 10, 25)) {
            "$it medium or hard ${if (it == 1) "solve" else "solves"} with no notes"
        },
    )

    fun value(a: Accomplishment, s: SolveSummary): Int? = when (a.id) {
        "solver" -> s.total
        "habit" -> s.longestStreak
        "purist" -> s.unassisted
        "clean" -> s.perfect
        "deep" -> s.hard
        "quick" -> s.bestEasy
        "traveller" -> s.archive
        "completionist" -> s.fullDays
        "owl" -> s.night
        "ink" -> s.inkOnly
        else -> null
    }

    data class LevelUp(val accomplishment: Accomplishment, val tier: Int)

    /** Tiers newly reached between two summaries. */
    fun levelUps(before: SolveSummary, after: SolveSummary): List<LevelUp> = all.flatMap { a ->
        val old = a.tier(value(a, before))
        val new = a.tier(value(a, after))
        if (new > old) ((old + 1)..new).map { LevelUp(a, it) } else emptyList()
    }

    /** Every reward owed for the tiers reached so far. */
    fun rewards(summary: SolveSummary): Rewards {
        val stickers = ArrayList<String>()
        val titles = ArrayList<String>()
        for (a in all) {
            val reached = a.tier(value(a, summary))
            for (tier in 1..reached) {
                val r = a.rewards(tier)
                stickers += r.stickers
                titles += r.titles
            }
        }
        return Rewards(stickers, titles)
    }
}

/** A quiet achievement. Names read like margin notes, not arcade banners. Port of `Trophies.swift`. */
data class Trophy(val id: String, val name: String, val detail: String, val symbol: String)

object Trophies {
    val all: List<Trophy> = listOf(
        Trophy("first", "First grid", "Finish any puzzle", "square.grid.3x3"),
        Trophy("easy", "Warm up", "Finish an easy puzzle", "sun.min"),
        Trophy("medium", "Steady hand", "Finish a medium puzzle", "hand.raised"),
        Trophy("hard", "Deep water", "Finish a hard puzzle", "water.waves"),
        Trophy("daily", "Today, done", "Finish a daily puzzle", "calendar"),
        Trophy("trio", "Full set", "Finish all three dailies of one day", "square.stack.3d.up"),
        Trophy("streak3", "Three days", "Reach a 3-day streak", "flame"),
        Trophy("streak7", "A full week", "Reach a 7-day streak", "flame.fill"),
        Trophy("streak30", "A month of mornings", "Reach a 30-day streak", "sunrise"),
        Trophy("streak100", "Hundred", "Reach a 100-day streak", "rosette"),
        Trophy("clean", "Clean sheet", "Finish with no mistakes and no hints", "checkmark.seal"),
        Trophy("alone", "On your own", "Finish a hard puzzle with no hints", "figure.walk"),
        Trophy("ink", "Ink only", "Finish medium or hard without notes", "pencil.slash"),
        Trophy("quick", "Quick", "Finish easy in under 3 minutes, no hints", "hare"),
        Trophy("swift", "Swift", "Finish medium in under 6 minutes, no hints", "bolt"),
        Trophy("lightning", "Lightning", "Finish hard in under 10 minutes, no hints", "bolt.fill"),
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

    data class Context(
        val record: SolveRecord,
        val solveCount: Int,
        val streak: Int,
        val dailiesSolvedThatDay: Int,
        val isNewBest: Boolean,
    )

    /** Trophies the solve earns that are not already owned, in display order. */
    fun earned(c: Context, owned: Set<String>): List<Trophy> {
        val r = c.record
        val rules = mapOf(
            "first" to true,
            "easy" to (r.difficulty == Difficulty.Easy),
            "medium" to (r.difficulty == Difficulty.Medium),
            "hard" to (r.difficulty == Difficulty.Hard),
            "daily" to r.kind.isDaily,
            "trio" to (c.dailiesSolvedThatDay >= 3),
            "streak3" to (c.streak >= 3),
            "streak7" to (c.streak >= 7),
            "streak30" to (c.streak >= 30),
            "streak100" to (c.streak >= 100),
            "clean" to (r.mistakes == 0 && r.hints == 0),
            "alone" to (r.difficulty == Difficulty.Hard && r.hints == 0),
            "ink" to (r.difficulty != Difficulty.Easy && !r.usedNotes && r.hints == 0),
            "quick" to (r.difficulty == Difficulty.Easy && r.seconds < 180 && r.hints == 0),
            "swift" to (r.difficulty == Difficulty.Medium && r.seconds < 360 && r.hints == 0),
            "lightning" to (r.difficulty == Difficulty.Hard && r.seconds < 600 && r.hints == 0),
            "ten" to (c.solveCount >= 10),
            "fifty" to (c.solveCount >= 50),
            "hundred" to (c.solveCount >= 100),
            "book" to (r.style == BoardStyle.Book),
            "pixel" to (r.style == BoardStyle.Pixel),
            "night" to (r.appearance == Appearance.Night),
            "archive" to (r.kind.day?.let { it < r.solvedOn } ?: false),
            "best" to c.isNewBest,
        )
        return all.filter { rules[it.id] == true && it.id !in owned }
    }

    /**
     * Every trophy the solves earn, replayed in the order they were finished, each dated by the
     * solve that first earned it: what [SudokuStore.finish] would have awarded one by one. Used when
     * a sync brings in solves made on another device. Port of `Trophies.replay` (`ProgressMerge.swift`).
     */
    fun replay(records: List<SolveRecord>): Map<String, java.time.Instant> {
        val owned = LinkedHashMap<String, java.time.Instant>()
        val streakDays = HashSet<Day>()
        val levelsByDay = HashMap<Day, MutableSet<Difficulty>>()
        val best = HashMap<Difficulty, Double>()
        for ((offset, record) in records.sortedBy { it.finishedAt }.withIndex()) {
            val day = record.kind.day
            if (record.countsForStreak && day != null) streakDays.add(day)
            var dailies = 0
            if (day != null) {
                val levels = levelsByDay.getOrPut(day) { HashSet() }
                levels.add(record.difficulty)
                dailies = levels.size
            }
            val previous = best[record.difficulty]
            val isNewBest = record.countsForBest && previous != null && record.seconds < previous
            if (record.countsForBest) best[record.difficulty] = minOf(previous ?: Double.POSITIVE_INFINITY, record.seconds)
            val context = Context(
                record, solveCount = offset + 1, streak = Streak.current(streakDays, today = record.solvedOn),
                dailiesSolvedThatDay = dailies, isNewBest = isNewBest,
            )
            for (trophy in earned(context, owned.keys)) owned[trophy.id] = record.finishedAt
        }
        return owned
    }
}

/**
 * When Quod may ask for a store rating: only right after something went well, and rarely.
 *
 * The moment is finishing a full daily set (Easy, Medium and Hard of one day) without a single hint,
 * from the third such set on, at most once per app version. Port of `ReviewMilestone.swift`; on
 * Android the app asks through the Play In-App Review API and keeps the asked version itself.
 */
object ReviewMilestone {
    const val threshold = 3

    /** Days whose three dailies were all solved without a hint. */
    fun cleanFullSets(records: List<SolveRecord>): Int {
        val levels = HashMap<Day, MutableSet<Difficulty>>()
        for (record in records) {
            if (record.hints != 0) continue
            val day = record.kind.day ?: continue
            levels.getOrPut(day) { HashSet() }.add(record.difficulty)
        }
        return levels.values.count { it.size == Difficulty.entries.size }
    }

    /**
     * True when the latest solve completed a clean full set, there are now at least three, and this
     * version of the app has not asked yet.
     */
    fun shouldAsk(setsBefore: Int, setsAfter: Int, askedVersion: String?, currentVersion: String): Boolean =
        setsAfter > setsBefore && setsAfter >= threshold && askedVersion != currentVersion
}
