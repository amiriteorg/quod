package app.quod.games.ui.sample

import app.quod.games.ui.state.Accomplishments
import app.quod.games.ui.state.Appearance
import app.quod.games.ui.state.BoardStyle
import app.quod.games.ui.state.Difficulty
import app.quod.games.ui.state.Feedback
import app.quod.games.ui.state.GameController
import app.quod.games.ui.state.GameSummary
import app.quod.games.ui.state.LookSettings
import app.quod.games.ui.state.PlayPreferences
import app.quod.games.ui.state.PuzzleKind
import app.quod.games.ui.state.SolveRecord
import app.quod.games.ui.state.SolveResult
import app.quod.games.ui.state.StoreState
import app.quod.games.ui.state.SudokuRepository
import app.quod.games.ui.state.Technique
import app.quod.games.ui.state.Trophies
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Sample data behind [SudokuRepository], in memory only: a few weeks of plausible solves, a streak,
 * today's Easy done and Medium under way, and a practice Hard in progress. It exists so every screen
 * can be built and checked before `:game` is wired in; it is replaced, not extended, at wiring time.
 */
class SampleSudokuRepository(private val clock: () -> LocalDate = { LocalDate.now() }) : SudokuRepository {
    private val games = LinkedHashMap<String, SampleGame>()
    private val records = ArrayList<SolveRecord>()
    private val trophies = LinkedHashMap<String, Instant>()
    private val nextPractice = HashMap<Difficulty, Int>()
    private var today: LocalDate = clock()

    private val _state = MutableStateFlow(build())
    override val state: StateFlow<StoreState> = _state

    init {
        seed()
        publish()
    }

    private fun idFor(kind: PuzzleKind, difficulty: Difficulty) = when (kind) {
        is PuzzleKind.Daily -> "daily:${kind.date}:${difficulty.key}"
        is PuzzleKind.Practice -> "practice:${difficulty.key}:${kind.number}"
    }

    private fun newGame(kind: PuzzleKind, difficulty: Difficulty): SampleGame {
        val grid = when (kind) {
            is PuzzleKind.Daily -> SamplePuzzles.daily(kind.date.toEpochDay(), difficulty)
            is PuzzleKind.Practice -> SamplePuzzles.practice(kind.number, difficulty)
        }
        return SampleGame(idFor(kind, difficulty), kind, difficulty, grid.givens, grid.solution)
    }

    private fun instant(day: LocalDate, hour: Int, minute: Int): Instant = day.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant()

    private fun seed() {
        fun solve(day: LocalDate, kind: PuzzleKind, d: Difficulty, seconds: Int, mistakes: Int = 0, hints: Int = 0, notes: Boolean = true, hour: Int = 8, solvedOn: LocalDate = day) {
            records += SolveRecord(idFor(kind, d), kind, d, seconds.toDouble(), mistakes, hints, notes, solvedOn, instant(solvedOn, hour, (seconds / 7) % 60), BoardStyle.Clean, if (hour >= 22) Appearance.Night else Appearance.System)
        }
        // An earlier nine-day run, three weeks back.
        val easyTimes = listOf(352, 331, 298, 410, 276, 305, 264, 371, 289)
        for (i in 0 until 9) {
            val day = today.minusDays(30L - i)
            solve(day, PuzzleKind.Daily(day), Difficulty.Easy, easyTimes[i], mistakes = i % 3, hints = if (i == 3) 1 else 0, hour = 7 + i % 3)
            if (i % 2 == 0) solve(day, PuzzleKind.Daily(day), Difficulty.Medium, 520 + i * 31, mistakes = 1, hour = 21)
        }
        // Practice in between.
        solve(today.minusDays(18), PuzzleKind.Practice(1), Difficulty.Easy, 318)
        solve(today.minusDays(16), PuzzleKind.Practice(1), Difficulty.Medium, 702, hints = 2)
        solve(today.minusDays(12), PuzzleKind.Practice(1), Difficulty.Hard, 1312, mistakes = 2, hour = 23)
        solve(today.minusDays(9), PuzzleKind.Practice(2), Difficulty.Easy, 247, notes = false)
        // The current run: the last four days, then today's easy.
        for (back in 4 downTo 1) {
            val day = today.minusDays(back.toLong())
            solve(day, PuzzleKind.Daily(day), Difficulty.Easy, 240 + back * 23, mistakes = if (back == 2) 1 else 0, hour = 8)
        }
        val full = today.minusDays(2)
        solve(full, PuzzleKind.Daily(full), Difficulty.Medium, 611, hour = 12)
        solve(full, PuzzleKind.Daily(full), Difficulty.Hard, 1094, mistakes = 1, hour = 22)
        solve(today.minusDays(3), PuzzleKind.Daily(today.minusDays(3)), Difficulty.Medium, 655, notes = false, hour = 13)
        solve(today, PuzzleKind.Daily(today), Difficulty.Easy, 284, hour = 7)
        records.sortBy { it.finishedAt }

        nextPractice[Difficulty.Easy] = 3
        nextPractice[Difficulty.Medium] = 2
        nextPractice[Difficulty.Hard] = 3

        // Today's Medium, a third of the way in.
        newGame(PuzzleKind.Daily(today), Difficulty.Medium).apply {
            val open = (0 until 81).filter { givens[it] == 0 }
            open.filterIndexed { i, _ -> i % 3 == 0 }.forEach { values[it] = solution[it] }
            notes[open[1]] = 0b000101010
            elapsed = 252.0
            updatedAt = instant(today, 7, 40)
            games[id] = this
        }
        // A practice Hard from yesterday evening.
        newGame(PuzzleKind.Practice(2), Difficulty.Hard).apply {
            val open = (0 until 81).filter { givens[it] == 0 }
            open.filterIndexed { i, _ -> i % 2 == 0 }.forEach { values[it] = solution[it] }
            elapsed = 836.0
            usedNotes = true
            updatedAt = instant(today, 7, 55)
            games[id] = this
        }
        for (id in listOf("first", "easy", "medium", "hard", "daily", "trio", "streak3", "streak7", "clean", "quick", "ten", "night")) {
            trophies[id] = instant(today.minusDays(30L - trophies.size * 2), 8, 0)
        }
    }

    // MARK: Snapshot

    private fun streakDays(): Set<LocalDate> = records.filter { it.countsForStreak }.mapNotNull { it.kind.day }.toSet()

    private fun currentStreak(days: Set<LocalDate>): Int {
        var cursor = if (today in days) today else today.minusDays(1)
        var count = 0
        while (cursor in days) { count++; cursor = cursor.minusDays(1) }
        return count
    }

    private fun longestStreak(days: Set<LocalDate>): Int {
        var best = 0
        var run = 0
        var previous: LocalDate? = null
        for (day in days.sorted()) {
            run = if (previous != null && previous.plusDays(1) == day) run + 1 else 1
            best = maxOf(best, run)
            previous = day
        }
        return best
    }

    private fun accomplishmentValues(longest: Int): Map<String, Int?> {
        val dailies = HashMap<LocalDate, MutableSet<Difficulty>>()
        for (r in records) r.kind.day?.let { dailies.getOrPut(it) { HashSet() } += r.difficulty }
        val easyBest = records.filter { it.difficulty == Difficulty.Easy && it.hints == 0 }.minOfOrNull { it.seconds.toInt() }
        return mapOf(
            "solver" to records.size,
            "habit" to longest,
            "purist" to records.count { it.hints == 0 },
            "clean" to records.count { it.hints == 0 && it.mistakes == 0 },
            "deep" to records.count { it.difficulty == Difficulty.Hard },
            "quick" to easyBest,
            "traveller" to records.count { r -> r.kind.day?.let { it < r.solvedOn } ?: false },
            "completionist" to dailies.values.count { it.size == 3 },
            "owl" to records.count { it.appearance == Appearance.Night },
            "ink" to records.count { it.difficulty != Difficulty.Easy && !it.usedNotes && it.hints == 0 },
        ).filterKeys { key -> Accomplishments.all.any { it.id == key } }
    }

    private fun build(): StoreState {
        val days = streakDays()
        val longest = longestStreak(days)
        return StoreState(
            today = today,
            records = records.toList(),
            games = games.values.filter { !it.completed }.map {
                GameSummary(it.id, it.kind, it.difficulty, it.givens, it.values.toList(), it.progress, it.elapsed, it.updatedAt)
            },
            trophies = trophies.toMap(),
            currentStreak = currentStreak(days),
            longestStreak = longest,
            streakDays = days,
            accomplishmentValues = accomplishmentValues(longest),
            dailyPreviews = Difficulty.entries.associateWith { d ->
                games[idFor(PuzzleKind.Daily(today), d)]?.givens ?: SamplePuzzles.daily(today.toEpochDay(), d).givens
            },
        )
    }

    private fun publish() {
        _state.value = build()
    }

    // MARK: SudokuRepository

    override suspend fun daily(day: LocalDate, difficulty: Difficulty): String {
        val kind = PuzzleKind.Daily(day)
        games[idFor(kind, difficulty)]?.let { return it.id }
        delay(120) // Composing a grid takes a moment on a device; the loading veil covers it.
        val game = newGame(kind, difficulty)
        games[game.id] = game
        publish()
        return game.id
    }

    override suspend fun practice(difficulty: Difficulty, fresh: Boolean): String {
        val open = games.values.filter { !it.completed && it.difficulty == difficulty && !it.kind.isDaily }.maxByOrNull { it.updatedAt }
        if (open != null && (!fresh || open.values.all { it == 0 })) return open.id
        val number = nextPractice[difficulty] ?: 1
        nextPractice[difficulty] = number + 1
        delay(120)
        val game = newGame(PuzzleKind.Practice(number), difficulty)
        games[game.id] = game
        publish()
        return game.id
    }

    override fun session(gameId: String, feedback: Feedback, preferences: () -> PlayPreferences): GameController? {
        val game = games[gameId] ?: return null
        return SampleGameController(game, feedback, preferences) { saved ->
            saved.updatedAt = Instant.now()
            publish()
        }
    }

    override fun finish(session: GameController, style: BoardStyle, appearance: Appearance): SolveResult {
        val sample = session as SampleGameController
        val game = sample.model
        val beforeDays = streakDays()
        val streakBefore = currentStreak(beforeDays)
        val previousBest = records.filter { it.difficulty == game.difficulty && it.countsForBest }.minOfOrNull { it.seconds }
        val hardest = when (game.difficulty) {
            Difficulty.Easy -> Technique.HiddenSingle
            Difficulty.Medium -> Technique.Pointing
            Difficulty.Hard -> Technique.XWing
        }
        val hasNext = { kind: PuzzleKind -> kind.day?.let { day -> records.filter { it.kind.day == day }.map { it.difficulty }.toSet().size < 3 } ?: true }
        records.firstOrNull { it.id == game.id }?.let { earlier ->
            games.remove(game.id)
            publish()
            return SolveResult(earlier, previousBest, false, streakBefore, false, emptyList(), previousBest, hardest, hasNext(game.kind), isReplay = true)
        }
        val record = SolveRecord(
            game.id, game.kind, game.difficulty, Math.round(sample.elapsedNow).toDouble(), game.mistakes, game.hintsUsed,
            game.usedNotes, today, Instant.now(), style, appearance,
        )
        records += record
        games.remove(game.id)
        val days = streakDays()
        val streak = currentStreak(days)
        val isNewBest = record.countsForBest && previousBest?.let { record.seconds < it } == true
        val dailiesThatDay = record.kind.day?.let { day -> records.filter { it.kind.day == day }.map { it.difficulty }.toSet().size } ?: 0
        val rules = mapOf(
            "first" to true, "easy" to (record.difficulty == Difficulty.Easy), "medium" to (record.difficulty == Difficulty.Medium),
            "hard" to (record.difficulty == Difficulty.Hard), "daily" to record.kind.isDaily, "trio" to (dailiesThatDay >= 3),
            "streak3" to (streak >= 3), "streak7" to (streak >= 7), "streak30" to (streak >= 30), "streak100" to (streak >= 100),
            "clean" to (record.mistakes == 0 && record.hints == 0), "alone" to (record.difficulty == Difficulty.Hard && record.hints == 0),
            "ink" to (record.difficulty != Difficulty.Easy && !record.usedNotes && record.hints == 0),
            "quick" to (record.difficulty == Difficulty.Easy && record.seconds < 180),
            "swift" to (record.difficulty == Difficulty.Medium && record.seconds < 360),
            "lightning" to (record.difficulty == Difficulty.Hard && record.seconds < 600),
            "ten" to (records.size >= 10), "fifty" to (records.size >= 50), "hundred" to (records.size >= 100),
            "book" to (style == BoardStyle.Book), "pixel" to (style == BoardStyle.Pixel), "night" to (appearance == Appearance.Night),
            "archive" to (record.kind.day?.let { it < today } ?: false), "best" to isNewBest,
        )
        val earned = Trophies.all.filter { rules[it.id] == true && it.id !in trophies }
        earned.forEach { trophies[it.id] = Instant.now() }
        publish()
        val best = records.filter { it.difficulty == game.difficulty && it.countsForBest }.minOfOrNull { it.seconds }
        return SolveResult(record, previousBest, isNewBest, streak, streak > streakBefore, earned, best, hardest, hasNext(record.kind))
    }

    override fun refreshDay() {
        val now = clock()
        if (now != today) {
            today = now
            publish()
        }
    }

    override fun resetProgress() {
        games.clear()
        records.clear()
        trophies.clear()
        nextPractice.clear()
        publish()
    }

    override fun exportJson(look: LookSettings, preferences: PlayPreferences): String {
        val root = JSONObject()
        root.put("app", "Quod")
        root.put("exportedAt", Instant.now().toString())
        root.put("solves", JSONArray().apply {
            records.forEach { r ->
                put(JSONObject().apply {
                    put("id", r.id); put("difficulty", r.difficulty.key); put("seconds", r.seconds)
                    put("mistakes", r.mistakes); put("hints", r.hints); put("usedNotes", r.usedNotes)
                    put("solvedOn", r.solvedOn.toString()); put("finishedAt", r.finishedAt.toString())
                    put("style", r.style.name.lowercase()); put("appearance", r.appearance.name.lowercase())
                })
            }
        })
        root.put("trophies", JSONObject().apply { trophies.forEach { (id, at) -> put(id, at.toString()) } })
        root.put("settings", JSONObject().apply {
            put("style", look.style.name.lowercase()); put("appearance", look.appearance.name.lowercase())
            put("tint", look.tint.name.lowercase()); put("haptics", look.haptics)
            put("showTimer", preferences.showTimer); put("checkMistakes", preferences.checkMistakes)
            put("highlightConflicts", preferences.highlightConflicts); put("highlightHouse", preferences.highlightHouse)
            put("highlightSame", preferences.highlightSame); put("autoCleanNotes", preferences.autoCleanNotes)
            put("dimFinishedDigits", preferences.dimFinishedDigits); put("keyCount", preferences.keyCount.name.lowercase())
        })
        return root.toString(2)
    }
}
