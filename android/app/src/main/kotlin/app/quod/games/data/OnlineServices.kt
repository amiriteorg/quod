package app.quod.games.data

import app.quod.game.QuodClock
import app.quod.game.QuodStorage
import app.quod.game.SavedGame
import app.quod.game.SolveRecord
import app.quod.game.SudokuStore
import app.quod.online.Account
import app.quod.online.ScoreResult
import app.quod.online.SudokuSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The online half of the app, beside the store: the [account] and the [sync] engine, driven by the
 * app's lifecycle as `SudokuRootView` drives them on iOS (SudokuModule.swift).
 *
 * - **Launch and foreground** ([onForeground]), **a time change** ([onTimeChange]) and **the
 *   connection coming back** ([onConnectivity]): check the session, pull and push progress, send
 *   queued scores and stats.
 * - **Background** ([onBackground]): push what changed at once.
 * - **Signing in and out**: followed by [SudokuSync.followAccount].
 *
 * Scores solved offline stay in [SudokuSync.pendingScores] (a file) until one of those runs online.
 * Create it right after the store, on the main thread; [scope] is main-thread and app-lifetime.
 */
class OnlineServices(
    val store: SudokuStore,
    storage: QuodStorage,
    val account: Account,
    private val scope: CoroutineScope,
    clock: QuodClock = QuodClock.system,
) {
    val sync = SudokuSync(store, storage, server = account, scope = scope, clock = clock)

    private val _online = MutableStateFlow(true)

    /** Whether the device has a connection, as far as the system says. Screens show offline states from it. */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    private var accountSync: Job? = null

    init {
        sync.followAccount(account)
    }

    /** Launch, and every return to the foreground. */
    fun onForeground(): Job? {
        store.refreshDay()
        return syncAccountState()
    }

    /** Leaving the app: send what changed now. */
    fun onBackground(): Job = scope.launch { sync.pushInBackground(account) }

    /** The clock or time zone changed: a new day may have begun. */
    fun onTimeChange(): Job? {
        store.refreshDay()
        return syncAccountState()
    }

    /** The system's view of the connection. Coming back online sends what waited for it. */
    fun onConnectivity(available: Boolean): Job? {
        val was = _online.value
        _online.value = available
        return if (available && !was) syncAccountState() else null
    }

    /**
     * Check the session, pull and push, send queued scores and stats. One at a time: a call while
     * one runs is folded into it, so two triggers in a row don't send a queued score twice.
     */
    fun syncAccountState(): Job? {
        if (accountSync?.isActive == true) return accountSync
        val job = scope.launch { sync.syncAccountState(account) }
        accountSync = job
        return job
    }

    /** Pull to refresh on Friends and Me (iOS `.refreshable`). With [progress], what was played on other devices too. */
    suspend fun refresh(progress: Boolean) {
        store.refreshDay()
        if (!account.isSignedIn) return
        account.refresh()
        if (progress) sync.syncProgress()
        sync.syncOnline(account)
    }

    /** A daily solved here for the first time: queue it, send it when signed in, and return the rank. */
    suspend fun submit(game: SavedGame, record: SolveRecord): ScoreResult? = sync.submitOnline(game, record, account)

    /**
     * [submit] in the app's scope, so leaving the screen doesn't cut it short; [onRank] gets the
     * answer (null when not ranked, signed out or offline: the score then waits in the queue).
     */
    fun submitInBackground(game: SavedGame, record: SolveRecord, onRank: (ScoreResult?) -> Unit): Job =
        scope.launch { onRank(submit(game, record)) }
}
