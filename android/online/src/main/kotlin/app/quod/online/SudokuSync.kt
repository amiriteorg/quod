package app.quod.online

import app.quod.engine.Board
import app.quod.engine.Difficulty
import app.quod.game.Day
import app.quod.game.GameSession
import app.quod.game.JSONStore
import app.quod.game.QuodClock
import app.quod.game.QuodStorage
import app.quod.game.SavedGame
import app.quod.game.SolveRecord
import app.quod.game.SudokuStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Where a signed-in player's games and solves sync. [Account] in the app; an in-memory server in
 * tests. Port of `ProgressServer` (`SudokuStore+Sync.swift`).
 */
interface ProgressServer {
    /** The signed-in account, or null: nothing syncs while signed out. */
    val syncAccount: String?

    suspend fun pullProgress(since: Long?): SyncPage<SavedGame>

    /** Store [game] over the server copy stamped [base] (null: none seen). Returns the new stamp; throws `conflict` when the server holds any other copy. */
    suspend fun pushGame(game: SavedGame, base: Long?): Long

    suspend fun pushTombstone(id: String): Long

    suspend fun pushRecords(records: List<SyncRecord>)
}

/**
 * Syncing a signed-in player's puzzles in progress and finished solves across their devices, and
 * sending their daily scores and stats. Port of `SudokuStore+Sync.swift` and the online parts of
 * `SudokuStore.swift` (`pendingScores`, `syncRevision`, `submitOnline`, `syncOnline`); on iOS these
 * are methods of the store, here they live beside it, because `:game` knows nothing of the API.
 *
 * - **Pull** (launch, foreground, sign-in): fetch what changed since the ledger's cursor, fold it
 *   in with [ProgressMerge], then push.
 * - **Push**: solves not yet sent, tombstones for games finished or abandoned here, then games
 *   changed here (without their undo history). After a move it waits for 3 seconds of quiet;
 *   going to the background pushes at once. Nothing is pushed for an account before its first
 *   pull, so a device never overwrites progress it has not seen.
 * - **Never over an unseen copy:** each upload names the server copy it was based on. If another
 *   device wrote first, the server answers `conflict`; this device pulls everything, merges cell
 *   by cell ([ProgressMerge]), and sends the merge once more on the new stamp.
 * - **Open games:** a play screen ([attach]) keeps every move made on it, and takes a merged board
 *   when moves arrived from elsewhere ([GameSession.adopt]).
 * - **Signing out** keeps everything here and stops syncing; changes keep being noted, so signing
 *   back in to the same account pushes them. Signing in to another account (or for the first
 *   time) starts a fresh ledger, and the first pull unions this device's progress with the account's.
 * - Never blocks play: every failure is silent and waits for the next pull or push.
 *
 * Create it right after the [store], before anything is played: it installs itself as the store's
 * [SudokuStore.syncHooks]. Call it from the main thread. [scope] runs the debounced push; give it a
 * main-thread scope that lives as long as the app (Android: `ProcessLifecycleOwner`'s, or a
 * `MainScope()`), since the store is not thread-safe.
 *
 * @param storage the store's storage: the ledger is `sudoku/sync.json`, pending scores
 *   `online/pending-scores.json`.
 * @param server the account in the app; null keeps everything on the device.
 */
class SudokuSync(
    val store: SudokuStore,
    storage: QuodStorage,
    private val server: ProgressServer?,
    private val scope: CoroutineScope,
    private val clock: QuodClock = QuodClock.system,
) {
    private val ledgerFile = JSONStore(storage, "sudoku", "sync", SyncLedger.serializer(), clock)

    /** The ledger as of now. Internal: the engine mutates it in place. */
    internal var ledger: SyncLedger = ledgerFile.load() ?: SyncLedger()
        private set

    /** How long after a change to push it. Null pushes only when asked (tests). */
    internal var pushDelay: Duration? = 3.seconds

    private var pushTimer: Job? = null
    private val chain = Mutex()
    private val sessions = HashMap<String, MutableList<WeakReference<GameSession>>>()

    /** Daily scores waiting to be sent: solved offline or as a guest. */
    val pendingScores = PendingScoreQueue(storage, clock)

    private val _syncRevision = MutableStateFlow(0)

    /** Goes up whenever scores or stats were sent, so leaderboards reload. */
    val syncRevision: StateFlow<Int> = _syncRevision.asStateFlow()

    init {
        store.syncHooks = object : SudokuStore.SyncHooks {
            override fun noteChanged(id: String) = this@SudokuSync.noteChanged(id)
            override fun noteRemoved(id: String) = this@SudokuSync.noteRemoved(id)
            override fun noteSolved(id: String) = this@SudokuSync.noteSolved(id)
            override fun forgetSyncProgress() = this@SudokuSync.forgetSyncProgress()
        }
    }

    // Noting changes

    /** Changes are noted once this device has synced with an account, signed in or not. */
    private val tracking: Boolean get() = ledger.account != null

    private fun noteChanged(id: String) {
        if (!tracking) return
        if (ledger.dirty.add(id)) saveLedger()
        schedulePush()
    }

    private fun noteRemoved(id: String) {
        if (!tracking) return
        ledger.dirty.remove(id)
        ledger.removed[id] = clock.now()
        saveLedger()
        schedulePush(after = 1.seconds)
    }

    private fun noteSolved(id: String) {
        if (!tracking) return
        ledger.unsent.add(id)
        saveLedger()
        schedulePush(after = 1.seconds)
    }

    /**
     * After a local reset: forget every stamp and pending change, so nothing deletes the account's
     * copies, and the next pull starts over from everything the account holds.
     */
    private fun forgetSyncProgress() {
        pushTimer?.cancel()
        ledger = SyncLedger(account = ledger.account)
        saveLedger()
    }

    private fun saveLedger() = ledgerFile.save(ledger)

    // Play screens

    /**
     * A play screen registers its session, so a sync never yanks the board from under it, and the
     * board takes moves made elsewhere. Call [detach] when the screen goes away: the JVM frees a
     * session only when it collects garbage, so the weak reference kept here is only a safety net.
     */
    fun attach(session: GameSession) {
        val id = session.game.id
        val list = sessions[id].orEmpty().filter { it.get() != null && it.get() !== session }.toMutableList()
        list.add(WeakReference(session))
        sessions[id] = list
    }

    /** The play screen is gone (iOS: the session is released). */
    fun detach(session: GameSession) {
        for (list in sessions.values) list.removeAll { it.get() == null || it.get() === session }
        sessions.values.removeAll { it.isEmpty() }
    }

    /** Games with a live play screen. */
    internal val openGameIDs: Set<String>
        get() = sessions.filterValues { list -> list.any { it.get() != null } }.keys.toSet()

    // Syncing

    /** Pull what changed on the account, merge it, then push what changed here. */
    suspend fun syncProgress() = serialized { pullThenPush() }

    /** Push what changed here now, as when the app goes to the background. */
    suspend fun pushProgress() {
        pushTimer?.cancel()
        serialized { pushPending() }
    }

    /** Signed out: stop the pending push. The ledger stays, for signing back in. */
    fun stopSyncing() {
        pushTimer?.cancel()
        pushTimer = null
    }

    /** Push after [after] (the quiet period after a move by default), replacing any push already waiting. */
    private fun schedulePush(after: Duration? = null) {
        val quiet = pushDelay ?: return
        val name = server?.syncAccount ?: return
        if (ledger.account != name || ledger.cursor == null) return
        pushTimer?.cancel()
        pushTimer = scope.launch {
            delay(after ?: quiet)
            // From here the push is not this timer's to cancel: a new change schedules its own.
            if (pushTimer === this.coroutineContext[Job]) pushTimer = null
            pushProgress()
        }
    }

    /**
     * One sync at a time: each waits for the one before (a fair lock, so in call order). The work
     * runs to the end even if the caller is cancelled, as an iOS `Task` does.
     */
    private suspend fun serialized(work: suspend () -> Unit) {
        withContext(NonCancellable) { chain.withLock { work() } }
    }

    /**
     * [everything] asks for the server's whole copy, not only what changed since the cursor: after
     * a conflict, so the copy that won is in the answer whatever the cursor says.
     */
    private suspend fun pullThenPush(everything: Boolean = false, budget: Int = WRITES_PER_PUSH) {
        val server = server ?: return
        val name = server.syncAccount ?: return
        if (ledger.account != name) startLedger(name)
        val page = try {
            server.pullProgress(if (everything) null else ledger.cursor)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        if (server.syncAccount != name || ledger.account != name) return
        apply(page)
        pushPending(budget, retryConflicts = !everything)
    }

    /**
     * A new account on this device: nothing here has been synced with it, and every game here is
     * a change to offer it. The first pull is a full one, which settles which solves it lacks.
     */
    private fun startLedger(name: String) {
        val solved = store.records.map { it.id }.toSet()
        ledger = SyncLedger(account = name, dirty = LinkedHashSet(store.games.keys - solved))
        saveLedger()
    }

    internal fun apply(page: SyncPage<SavedGame>) {
        val outcome = ProgressMerge.apply(page, ProgressMerge.Local(store.games, store.records, ledger, openGameIDs), now = clock.now())
        ledger = outcome.ledger
        saveLedger()
        store.applySynced(
            games = if (outcome.gamesChanged) outcome.games else null,
            records = if (outcome.recordsChanged) outcome.records else null,
        )
        for (id in outcome.adopted) {
            val game = store.games[id] ?: continue
            for (box in sessions[id].orEmpty().toList()) box.get()?.adopt(game)
        }
    }

    // Pushing

    private enum class Failure { Later, RateLimited, Refused, Conflict }

    private fun failure(error: Throwable): Failure = when ((error as? APIError)?.code) {
        "bad_request", "payload_too_large" -> Failure.Refused
        "rate_limited" -> Failure.RateLimited
        "conflict" -> Failure.Conflict
        else -> Failure.Later
    }

    /**
     * Solves, then tombstones, then games. Stops at the first failure that is not about one item
     * (offline, signed out, server trouble); an item the server refuses is dropped from the queue.
     * A game another device changed first stays queued, and with [retryConflicts] the engine pulls
     * everything, merges, and pushes once more.
     */
    private suspend fun pushPending(budget: Int = WRITES_PER_PUSH, retryConflicts: Boolean = true) {
        val server = server ?: return
        val name = server.syncAccount ?: return
        if (ledger.account != name || ledger.cursor == null) return
        var writes = WRITES_PER_PUSH - budget
        var stopped: Failure? = null
        var conflicted = false
        fun stillOn() = server.syncAccount == name && ledger.account == name

        // Solves, oldest first.
        ledger.unsent.retainAll(store.records.map { it.id }.toSet())
        while (stopped == null && writes < WRITES_PER_PUSH && stillOn()) {
            val batch = store.records.filter { it.id in ledger.unsent }.take(RECORDS_PER_BATCH)
            if (batch.isEmpty()) break
            writes += 1
            try {
                server.pushRecords(batch.map { it.syncRecord })
                ledger.unsent.removeAll(batch.map { it.id }.toSet())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = failure(e)
                if (failure == Failure.Refused && batch.size > 1) {
                    // Find the one the server will not take: send the rest one by one.
                    for (record in batch) {
                        if (!(stillOn() && writes < WRITES_PER_PUSH)) continue
                        writes += 1
                        try {
                            server.pushRecords(listOf(record.syncRecord))
                            ledger.unsent.remove(record.id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            val single = failure(e)
                            if (single == Failure.Refused) {
                                ledger.unsent.remove(record.id)
                            } else {
                                stopped = single
                                break
                            }
                        }
                    }
                } else if (failure == Failure.Refused) {
                    ledger.unsent.removeAll(batch.map { it.id }.toSet())
                } else {
                    stopped = failure
                }
            }
            saveLedger()
        }

        // Tombstones.
        for (id in ledger.removed.keys.sorted()) {
            if (!(stopped == null && writes < WRITES_PER_PUSH && stillOn())) continue
            writes += 1
            try {
                // The tombstone is the server's copy now: a game started here again names it.
                val stamp = server.pushTombstone(id)
                ledger.synced[id] = stamp
                ledger.boards.remove(id)
                ledger.removed.remove(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = failure(e)
                if (failure == Failure.Refused) ledger.removed.remove(id) else stopped = failure
            }
            saveLedger()
        }

        // Games, most recently touched first. Replays (already solved here) stay on this device.
        val solved = store.records.map { it.id }.toSet()
        val queue = ledger.dirty.mapNotNull { store.games[it] }.sortedByDescending { it.updatedAt }.map { it.id }
        ledger.dirty = ledger.dirty.filterTo(LinkedHashSet()) { store.games[it] != null && it !in solved }
        for (id in queue) {
            if (!(stopped == null && writes < WRITES_PER_PUSH && stillOn())) continue
            val game = store.games[id] ?: continue
            if (id !in ledger.dirty || store.records.any { it.id == id }) continue
            if (!game.isWellFormed) {
                ledger.dirty.remove(id)
                continue
            }
            writes += 1
            try {
                val stamp = server.pushGame(game.syncCopy, base = ledger.synced[id])
                ledger.synced[id] = stamp
                ledger.boards[id] = SyncedBoard(game)
                // A move made while the request was out is still to send.
                if (store.games[id]?.updatedAt == game.updatedAt) ledger.dirty.remove(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                when (val failure = failure(e)) {
                    Failure.Refused -> ledger.dirty.remove(id)
                    Failure.Conflict -> conflicted = true
                    else -> stopped = failure
                }
            }
            saveLedger()
        }
        saveLedger()

        if (conflicted && retryConflicts && stopped == null && writes < WRITES_PER_PUSH && stillOn()) {
            // Another device wrote first: take its copies in, then send the merges on their stamps.
            pullThenPush(everything = true, budget = WRITES_PER_PUSH - writes - 1)
            return
        }

        // Out of budget or rate limited: carry on once the server's minute has passed.
        val pending = ledger.unsent.isNotEmpty() || ledger.removed.isNotEmpty() || ledger.dirty.isNotEmpty()
        if (stillOn() && pending && (stopped == Failure.RateLimited || (stopped == null && writes >= WRITES_PER_PUSH))) {
            schedulePush(after = 61.seconds)
        }
    }

    // Scores and stats (`SudokuStore.swift`)

    /** Queue a finished daily solve locally and immediately submit it and sync stats when signed in. */
    suspend fun submitOnline(game: SavedGame, record: SolveRecord, account: Account): ScoreResult? {
        val submission = store.scoreSubmission(game, record)
        if (submission != null) pendingScores.enqueue(submission)
        if (!account.isSignedIn) return null

        var result: ScoreResult? = null
        if (submission != null) {
            try {
                result = account.submit(submission)
                pendingScores.remove(submission.date, submission.difficulty)
            } catch (e: APIError) {
                if (e.code in PendingScoreQueue.PERMANENT_ERRORS) pendingScores.remove(submission.date, submission.difficulty)
                // Otherwise kept queued for retry when back online.
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Kept queued for retry.
            }
        }
        pendingScores.flush(account, store.currentDay)
        account.pushStats(store.remoteStats)
        _syncRevision.value += 1
        return result
    }

    /** Flush any queued offline or guest daily scores and push fresh stats when signed in. Returns how many scores went. */
    suspend fun syncOnline(account: Account): Int {
        if (!account.isSignedIn) return 0
        val sent = pendingScores.flush(account, store.currentDay)
        val pushed = account.pushStats(store.remoteStats)
        if (sent > 0 || pushed) _syncRevision.value += 1
        return sent
    }

    // The app's lifecycle (`SudokuModule.swift`)

    /**
     * Launch, return to the foreground, a time change, and signing in: check the session, then pull
     * and push progress, send queued scores and stats, and take the uploaded photo's version.
     */
    suspend fun syncAccountState(account: Account) {
        account.refresh()
        if (!account.isSignedIn) return
        syncProgress()
        syncOnline(account)
        account.profile?.let { remote -> store.profile.update { it.copy(avatarImageVersion = remote.avatar.imageVersion) } }
    }

    /** Leaving the app: send what changed now. Run it where the system lets it finish (Android: a short-lived job or WorkManager). */
    suspend fun pushInBackground(account: Account) {
        if (!account.isSignedIn) return
        pushProgress()
    }

    /**
     * Follow signing in and out, as iOS's `.onChange(of: account.username)`: signing out stops the
     * pending push; signing in (or switching account) runs [syncAccountState]. The current state is
     * not acted on: call [syncAccountState] at launch yourself. Cancel the job to stop following.
     */
    fun followAccount(account: Account): Job = scope.launch {
        account.state.map { it.username }.distinctUntilChanged().drop(1).collect { name ->
            if (name == null) stopSyncing() else syncAccountState(account)
        }
    }

    companion object {
        /** Most writes one push sends: the server allows 60 a minute, shared with scores and stats. */
        const val WRITES_PER_PUSH = 45
        const val RECORDS_PER_BATCH = 50
    }
}

/** What the server shows on your profile. */
val SudokuStore.remoteStats: RemoteProfile.Stats
    get() = RemoteProfile.Stats(
        solved = records.size,
        streak = currentStreak,
        longestStreak = longestStreak,
        best = RemoteProfile.Stats.Best(
            easy = best(Difficulty.Easy)?.toInt(),
            medium = best(Difficulty.Medium)?.toInt(),
            hard = best(Difficulty.Hard)?.toInt(),
        ),
        trophies = trophies.size,
        stickers = profile.stickers.size,
    )

/** The server score for an on-day daily solve, eligible for the leaderboard; null for anything else. */
fun SudokuStore.scoreSubmission(game: SavedGame, record: SolveRecord): ScoreSubmission? {
    val day = game.kind.day ?: return null
    if (!record.countsForStreak || day < Day(2026, 1, 1)) return null
    return ScoreSubmission(
        date = day.key,
        difficulty = game.difficulty.rawValue,
        seconds = record.seconds.toInt(),
        mistakes = record.mistakes,
        hints = record.hints,
        grid = Board.string(game.board),
        solvedOn = record.solvedOn.key,
    )
}
