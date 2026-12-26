package app.quod.game

import app.quod.engine.Difficulty
import app.quod.engine.Generator
import app.quod.engine.Puzzle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import java.time.Instant
import kotlin.math.floor

/**
 * Composes puzzles off the caller's thread and remembers them for the process.
 * Port of the `PuzzleFactory` actor in `SudokuStore.swift`.
 */
class PuzzleFactory(dispatcher: CoroutineDispatcher = Dispatchers.Default) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val cache = HashMap<String, Puzzle>()
    private val running = HashMap<String, Deferred<Puzzle>>()

    /** The puzzle for a kind and level, composed once; concurrent callers share one composition. */
    suspend fun puzzle(kind: PuzzleKind, difficulty: Difficulty): Puzzle {
        val task = start(kind, difficulty) ?: return synchronized(this) { cache.getValue(key(kind, difficulty)) }
        val puzzle = task.await()
        synchronized(this) {
            val key = key(kind, difficulty)
            cache[key] = puzzle
            running.remove(key)
        }
        return puzzle
    }

    /** Start composing in the background without waiting, so the puzzle opens instantly later. */
    fun warm(kind: PuzzleKind, difficulty: Difficulty) {
        start(kind, difficulty)
    }

    /** The running composition, or null when the puzzle is already cached. */
    private fun start(kind: PuzzleKind, difficulty: Difficulty): Deferred<Puzzle>? = synchronized(this) {
        val key = key(kind, difficulty)
        if (key in cache) return null
        running.getOrPut(key) {
            val seed = PuzzleSeed.seed(kind, difficulty)
            scope.async { Generator.generate(seed, difficulty) }
        }
    }

    private fun key(kind: PuzzleKind, difficulty: Difficulty) = "${difficulty.rawValue}|${PuzzleSeed.seed(kind, difficulty)}"

    companion object {
        val shared = PuzzleFactory()
    }
}

/**
 * Everything Sudoku keeps on the device: games in progress, finished solves, trophies.
 *
 * Port of `SudokuStore.swift` (+`History`, +`Reminder`). Files and their JSON are the iOS app's:
 * `sudoku/games.json` (id → [SavedGame]), `sudoku/records.json` ([SolveRecord]s) and
 * `sudoku/meta.json` (trophies, next practice numbers). Widgets are not ported.
 *
 * Cross-device sync and score submission live in `:online` (`app.quod.online.SudokuSync`), which
 * hears about local changes through [syncHooks] and folds merged progress back in through
 * [applySynced]. Without it, everything stays on the device.
 *
 * Collect [state] to observe; the query methods ([status], [best], [currentStreak]...) read the
 * current state, so call them while composing from a collected state. Not thread-safe: call it from
 * the main thread. [daily] and [practice] suspend while a puzzle is composed on a background thread.
 *
 * @param today the player's local day; by default [clock]'s day in its zone.
 */
class SudokuStore(
    private val storage: QuodStorage,
    val profile: ProfileStore = ProfileStore(storage),
    private val clock: QuodClock = QuodClock.system,
    private val today: () -> Day = { clock.today() },
    private val factory: PuzzleFactory = PuzzleFactory.shared,
) {
    @Serializable
    internal data class Meta(
        val trophies: Map<String, @Contextual Instant>,
        val nextPractice: Map<String, Int>,
    )

    /** Everything the store holds, as one immutable value. */
    data class State(
        val games: Map<String, SavedGame>,
        val records: List<SolveRecord>,
        val trophies: Map<String, Instant>,
        val nextPractice: Map<String, Int>,
        /** Increments when the local calendar day rolls over (see [refreshDay]). */
        val dayRevision: Int,
    )

    private val gamesFile = mapStore(storage, "sudoku", "games", SavedGame.serializer(), clock)
    private val recordsFile = listStore(storage, "sudoku", "records", SolveRecord.serializer(), clock)
    private val metaFile = JSONStore(storage, "sudoku", "meta", Meta.serializer(), clock)

    var games: Map<String, SavedGame> = gamesFile.loadLossy(SavedGame.serializer()) ?: emptyMap()
        private set
    var records: List<SolveRecord> = recordsFile.loadLossy(SolveRecord.serializer()) ?: emptyList()
        private set
    var trophies: Map<String, Instant>
        private set
    /** Increments when the local calendar day rolls over so views re-read [currentDay]. */
    var dayRevision: Int = 0
        private set
    private var nextPractice: Map<String, Int>
    private var lastObservedDay: Day = today()

    init {
        val meta = metaFile.load() ?: Meta(emptyMap(), emptyMap())
        trophies = meta.trophies
        nextPractice = meta.nextPractice
        healPracticeNumbers()
        reconcileRewards()
    }

    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * What a sync engine hears about changes made on this device: Swift's `noteChanged`,
     * `noteRemoved`, `noteSolved` and `forgetSyncProgress` (`SudokuStore+Sync.swift`). Each is called
     * synchronously, right after the change is saved, from the thread that made it.
     */
    interface SyncHooks {
        /** A game was saved (a move, a new game). */
        fun noteChanged(id: String)

        /** A game was finished or abandoned here: it should go from the player's other devices too. */
        fun noteRemoved(id: String)

        /** A new solve was recorded. */
        fun noteSolved(id: String)

        /** [resetProgress] forgot everything here; nothing of it may delete the account's copies. */
        fun forgetSyncProgress()
    }

    /** Installed by `:online`'s `SudokuSync`; null keeps everything on the device. */
    var syncHooks: SyncHooks? = null

    private fun snapshot() = State(games, records, trophies, nextPractice, dayRevision)

    private fun publish() {
        _state.value = snapshot()
    }

    /**
     * Never hand out a practice number that already has a solve or a game, even if meta was lost:
     * a reused number would make the new puzzle look like a replay of the old one.
     */
    private fun healPracticeNumbers() {
        val used = HashMap<String, Int>()
        val kinds = records.map { it.kind to it.difficulty } + games.values.map { it.kind to it.difficulty }
        for ((kind, difficulty) in kinds) {
            if (kind is PuzzleKind.Practice) used[difficulty.rawValue] = maxOf(used[difficulty.rawValue] ?: 0, kind.number)
        }
        val next = LinkedHashMap(nextPractice)
        var changed = false
        for ((level, highest) in used) {
            if ((next[level] ?: 1) <= highest) {
                next[level] = highest + 1
                changed = true
            }
        }
        nextPractice = next
        if (changed) saveMeta()
    }

    /** Grant any stickers and titles already earned, for example by solves made before stickers existed. */
    fun reconcileRewards() {
        val owed = Accomplishments.rewards(summary)
        val trophyStickers = trophies.keys.mapNotNull { StickerCatalog.trophyStickers[it] }
        profile.unlock(stickers = owed.stickers + trophyStickers, titles = owed.titles)
    }

    val summary: SolveSummary get() = SolveSummary(records, longestStreak)

    val currentDay: Day get() = today()

    /**
     * Re-check the local calendar day (on returning to the foreground, at midnight, or on a time zone
     * change) and bump [dayRevision] if it changed.
     */
    fun refreshDay(): Boolean {
        val now = today()
        if (now == lastObservedDay) return false
        lastObservedDay = now
        dayRevision += 1
        publish()
        return true
    }

    // Status

    sealed interface Status {
        data object Fresh : Status
        data class Playing(val progress: Double, val elapsed: Double) : Status
        data class Solved(val seconds: Double) : Status
    }

    fun status(kind: PuzzleKind, difficulty: Difficulty): Status {
        val id = PuzzleSeed.id(kind, difficulty)
        records.lastOrNull { it.id == id }?.let { return Status.Solved(it.seconds) }
        val game = games[id]
        if (game != null && !game.completed && (game.progress > 0 || game.elapsed >= 1)) {
            return Status.Playing(game.progress, game.elapsed)
        }
        return Status.Fresh
    }

    /** The solve of a puzzle, if it is solved. */
    fun record(kind: PuzzleKind, difficulty: Difficulty): SolveRecord? {
        val id = PuzzleSeed.id(kind, difficulty)
        return records.lastOrNull { it.id == id }
    }

    /** The in-progress practice puzzle of a level, if any. */
    fun practiceInProgress(difficulty: Difficulty): SavedGame? =
        games.values.filter { !it.completed && it.difficulty == difficulty && !it.kind.isDaily }.maxByOrNull { it.updatedAt }

    /** The most recently touched unfinished game. */
    val latestInProgress: SavedGame? get() = latestInProgress(besides = null)

    /**
     * As [latestInProgress], leaving out one day's dailies: Today gives those their own card, and
     * touching one must not hide the older game it would otherwise offer.
     */
    fun latestInProgress(besides: Day?): SavedGame? =
        games.values.filter { !it.completed && !it.isUntouched && (besides == null || it.kind.day != besides) }.maxByOrNull { it.updatedAt }

    fun practiceNumber(difficulty: Difficulty): Int = nextPractice[difficulty.rawValue] ?: 1

    // Starting

    /** Resume or begin a daily. */
    suspend fun daily(day: Day, difficulty: Difficulty): SavedGame {
        val kind = PuzzleKind.Daily(day)
        games[PuzzleSeed.id(kind, difficulty)]?.let { return it }
        val puzzle = factory.puzzle(kind, difficulty)
        // Another call may have begun the same daily while this one waited for the puzzle.
        games[PuzzleSeed.id(kind, difficulty)]?.let { return it }
        val game = SavedGame(kind, puzzle, updatedAt = clock.now())
        save(game)
        return games.getValue(game.id)
    }

    /** Resume the open practice puzzle of a level, or begin the next one. */
    suspend fun practice(difficulty: Difficulty, fresh: Boolean = false): SavedGame {
        val open = practiceInProgress(difficulty)
        if (!fresh && open != null) return open
        if (fresh && open != null && open.isUntouched) {
            // An untouched puzzle is not worth skipping past.
            return open
        }
        val number = practiceNumber(difficulty)
        nextPractice = nextPractice + (difficulty.rawValue to number + 1)
        saveMeta()
        publish()
        val kind = PuzzleKind.Practice(number)
        val puzzle = factory.puzzle(kind, difficulty)
        val game = SavedGame(kind, puzzle, updatedAt = clock.now())
        save(game)
        return games.getValue(game.id)
    }

    /**
     * The puzzle "New puzzle" gives from a practice puzzle: always another one. An untouched puzzle is
     * let go of; a started one stays in progress.
     */
    suspend fun nextPractice(after: SavedGame): SavedGame {
        if (!after.kind.isDaily && after.isUntouched) discard(after.id)
        return practice(after.difficulty, fresh = true)
    }

    /** Warm the generator for the day's dailies so they open instantly. */
    fun prefetch(day: Day) {
        for (difficulty in Difficulty.entries) factory.warm(PuzzleKind.Daily(day), difficulty)
    }

    /** A play session for [game] that saves every move here. */
    fun session(game: SavedGame, prefs: SudokuPreferences, feedback: (Haptics.Event) -> Unit = {}): GameSession =
        GameSession(game, prefs, feedback, persist = ::save, clock = clock)

    // Saving

    fun save(game: SavedGame) {
        val stamped = game.copy(updatedAt = clock.now())
        games = games + (stamped.id to stamped)
        gamesFile.save(games)
        syncHooks?.noteChanged(stamped.id)
        publish()
    }

    /** Abandon a game: with sync, it goes from the player's other devices too. */
    fun discard(id: String) {
        games = games - id
        gamesFile.save(games)
        syncHooks?.noteRemoved(id)
        publish()
    }

    // Finishing

    data class Result(
        val record: SolveRecord,
        val previousBest: Double?,
        val isNewBest: Boolean,
        val streak: Int,
        val streakGrew: Boolean,
        val earned: List<Trophy>,
        val stickers: List<Sticker>,
        val titles: List<String>,
        val levelUps: List<Accomplishments.LevelUp>,
        /** The puzzle was solved before. A replay earns nothing (and, with sync, is not submitted). */
        val isReplay: Boolean = false,
    )

    /** Record a solve and work out what it earned. Pass the session's [GameSession.snapshot]. */
    fun finish(game: SavedGame, style: BoardStyle, appearance: Appearance): Result {
        val streakBefore = currentStreak
        val summaryBefore = summary
        val previousBest = best(game.difficulty)
        val earlier = records.firstOrNull { it.id == game.id }
        if (earlier != null) {
            // Solved before (a widget or archive replay): keep the first solve, award nothing again.
            games = games - game.id
            gamesFile.save(games)
            syncHooks?.noteRemoved(game.id)
            publish()
            return Result(
                record = earlier, previousBest = previousBest, isNewBest = false, streak = streakBefore, streakGrew = false,
                earned = emptyList(), stickers = emptyList(), titles = emptyList(), levelUps = emptyList(), isReplay = true,
            )
        }
        val now = clock.now()
        val record = SolveRecord(
            id = game.id, kind = game.kind, difficulty = game.difficulty,
            // The seconds the clock showed, not rounded up.
            seconds = floor(game.elapsed), mistakes = game.mistakes, hints = game.hintsUsed,
            usedNotes = game.usedNotes, solvedOn = currentDay, finishedAt = now,
            style = style, appearance = appearance,
        )
        records = records + record
        recordsFile.save(records)
        SolveLog.of(game)?.let { logFile(record.id).save(it) }
        syncHooks?.noteSolved(record.id)
        games = games - game.id
        gamesFile.save(games)
        syncHooks?.noteRemoved(game.id)

        val isNewBest = record.countsForBest && previousBest != null && record.seconds < previousBest
        val streak = currentStreak
        val dailiesThatDay = record.kind.day?.let { day -> records.filter { it.kind.day == day }.map { it.difficulty }.toSet().size } ?: 0
        val earned = Trophies.earned(
            Trophies.Context(record, solveCount = records.size, streak = streak, dailiesSolvedThatDay = dailiesThatDay, isNewBest = isNewBest),
            owned = trophies.keys,
        )
        trophies = trophies + earned.associate { it.id to now }
        saveMeta()

        val summaryAfter = summary
        val levelUps = Accomplishments.levelUps(summaryBefore, summaryAfter)
        val stickerIDs = earned.mapNotNull { StickerCatalog.trophyStickers[it.id] }.toMutableList()
        val titleIDs = ArrayList<String>()
        for (up in levelUps) {
            val r = up.accomplishment.rewards(up.tier)
            stickerIDs += r.stickers
            titleIDs += r.titles
        }
        val fresh = profile.unlock(stickers = stickerIDs, titles = titleIDs)
        publish()
        return Result(
            record = record, previousBest = previousBest, isNewBest = isNewBest, streak = streak, streakGrew = streak > streakBefore,
            earned = earned, stickers = fresh, titles = titleIDs, levelUps = levelUps,
        )
    }

    private fun saveMeta() {
        metaFile.save(Meta(trophies, nextPractice))
    }

    // Solve logs

    private fun logFile(id: String) = JSONStore(storage, SOLVES, id.replace(':', '-'), SolveLog.serializer(), clock)

    /** How a finished puzzle was solved, when it was solved on this device. */
    fun solveLog(id: String): SolveLog? = logFile(id).load()

    // Stats

    /** Days with a daily solved on the day itself. */
    val streakDays: Set<Day> get() = records.filter { it.countsForStreak }.mapNotNull { it.kind.day }.toSet()

    val currentStreak: Int get() = Streak.current(streakDays, today = currentDay)
    val longestStreak: Int get() = Streak.longest(streakDays)

    /** Fastest unassisted time for a level, dailies and practice together (or dailies only). */
    fun best(difficulty: Difficulty, dailyOnly: Boolean = false): Double? =
        records.filter { it.difficulty == difficulty && it.countsForBest && (!dailyOnly || it.kind.isDaily) }.minOfOrNull { it.seconds }

    /** Mean unassisted time for a level. Like bests, it leaves out solves with hints. */
    fun average(difficulty: Difficulty): Double? = SolveHistory.average(records, difficulty)

    fun solvedCount(difficulty: Difficulty? = null): Int = records.count { difficulty == null || it.difficulty == difficulty }

    /** Which levels of a day's dailies are solved. */
    fun dailiesSolved(on: Day): Set<Difficulty> = records.filter { it.kind.day == on }.map { it.difficulty }.toSet()

    fun dailiesStarted(on: Day): Set<Difficulty> = games.values.filter { it.kind.day == on && !it.completed }.map { it.difficulty }.toSet()

    val cleanSolves: Int get() = records.count { it.mistakes == 0 && it.hints == 0 }

    /** Any of today's dailies solved, which is when the daily reminder has nothing left to say today. */
    val solvedADailyToday: Boolean get() = dailiesSolved(currentDay).isNotEmpty()

    /** A level's solves from one source, newest first. */
    fun history(level: Difficulty, source: HistorySource = HistorySource.All): List<SolveRecord> =
        SolveHistory.solves(records, level, source)

    // Reset

    /**
     * Forget, on this device, every game in progress, every solve and every trophy, and start practice
     * numbering over. Settings, the profile look, stickers, titles and any account are not touched.
     * Nothing is deleted from the account: signed in, the next sync brings its games and solves back.
     */
    fun resetProgress() {
        games = emptyMap()
        records = emptyList()
        trophies = emptyMap()
        nextPractice = emptyMap()
        gamesFile.save(games)
        recordsFile.save(records)
        saveMeta()
        for (file in storage.list(SOLVES)) storage.delete("$SOLVES/$file")
        syncHooks?.forgetSyncProgress()
        publish()
    }

    // Sync

    /**
     * Take the games and solves a sync merged (null: unchanged), and bring everything derived from
     * them up to date: trophies earned by solves made elsewhere, stickers, practice numbering.
     * For the sync engine (`:online`'s `SudokuSync`); the play screens never call it.
     */
    fun applySynced(games: Map<String, SavedGame>?, records: List<SolveRecord>?) {
        if (games != null) {
            this.games = LinkedHashMap(games)
            gamesFile.save(this.games)
        }
        if (records != null) {
            this.records = records.toList()
            recordsFile.save(this.records)
            val owned = LinkedHashMap(trophies)
            var gained = false
            for ((id, earned) in Trophies.replay(records)) {
                if (owned[id] == null) {
                    owned[id] = earned
                    gained = true
                }
            }
            if (gained) {
                trophies = owned
                saveMeta()
            }
            reconcileRewards()
        }
        healPracticeNumbers()
        publish()
    }

    // Export

    /** This device's Quod data as of [now] (Swift's `makeExport`). The reminder is passed in until reminders are ported. */
    fun makeExport(
        settings: QuodSettings,
        prefs: SudokuPreferences,
        reminder: QuodExport.Settings.Reminder = QuodExport.Settings.Reminder.default,
        now: Instant = clock.now(),
        appVersion: String?,
    ): QuodExport = QuodExport(
        format = QuodExport.FORMAT_NAME,
        version = QuodExport.CURRENT_VERSION,
        exportedAt = now,
        appVersion = appVersion,
        sudoku = QuodExport.Sudoku(
            records = records.sortedBy { it.finishedAt },
            trophies = trophies,
            nextPractice = Difficulty.entries.associate { it.rawValue to practiceNumber(it) },
        ),
        profile = QuodExport.Profile(look = profile.look, stickers = profile.stickers, titles = profile.titles),
        settings = QuodExport.Settings(
            style = settings.style, appearance = settings.appearance, tint = settings.tint, haptics = settings.haptics,
            showTimer = prefs.showTimer, checkMistakes = prefs.checkMistakes, highlightConflicts = prefs.highlightConflicts,
            highlightHouse = prefs.highlightHouse, highlightSame = prefs.highlightSame,
            autoCleanNotes = prefs.autoCleanNotes, dimFinishedDigits = prefs.dimFinishedDigits, keyCount = prefs.keyCount,
            numberFirst = prefs.numberFirst,
            reminder = reminder,
        ),
    )

    private companion object {
        /** One file per solve logged here. */
        const val SOLVES = "sudoku/solves"
    }
}
