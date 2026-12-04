package app.quod.games.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.quod.engine.Difficulty
import app.quod.game.Accomplishment
import app.quod.game.Day
import app.quod.game.GameSession
import app.quod.game.Haptics
import app.quod.game.PuzzleKind
import app.quod.game.SudokuStore
import app.quod.game.Trophy
import app.quod.games.data.SudokuRepository
import app.quod.games.ui.play.KeyRouter
import app.quod.games.ui.state.StoreView
import app.quod.games.ui.theme.Feedback
import app.quod.games.ui.theme.SilentFeedback
import app.quod.games.ui.today.ZoomKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A screen in the stack above the tabs. */
sealed interface Route {
    val key: String

    data object Home : Route { override val key = "home" }

    /** A puzzle, full screen over the tabs; `source` is the card it zooms out of. */
    data class Play(val gameId: String, val source: String) : Route { override val key = "play:$gameId" }

    data object History : Route { override val key = "history" }

    val depth: Int get() = if (this == Home) 0 else 1
}

enum class Tab(val title: String) { Today("Today"), Archive("Archive"), Me("Me") }

/** A modal sheet over whatever is on screen. */
sealed interface Sheet {
    data object Settings : Sheet
    data class TrophyDetail(val trophy: Trophy) : Sheet
    data class AccomplishmentDetail(val accomplishment: Accomplishment) : Sheet
    data class Day(val day: app.quod.game.Day) : Sheet
}

/** Forwards the game's feedback moments to the activity's haptics once attached; silent before and after. */
class FeedbackBridge : Feedback {
    @Volatile var target: Feedback = SilentFeedback
    override fun play(event: Haptics.Event) = target.play(event)
}

/**
 * App state that outlives configuration changes: the [repository] (the `:game` model), the stack of
 * screens, the open sheet, the live game sessions and what each solve earned.
 *
 * The open puzzle is kept in [saved], so after the process is reclaimed the player comes back to it,
 * paused. [scope] defaults to `viewModelScope`; tests pass their own.
 */
class QuodViewModel(
    val repository: SudokuRepository,
    private val saved: SavedStateHandle,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = scope ?: viewModelScope
    val store: SudokuStore get() = repository.store
    val feedback = FeedbackBridge()
    val keys = KeyRouter()

    val routes = mutableStateListOf<Route>(Route.Home)
    var tab by mutableStateOf(Tab.Today)
    var sheet by mutableStateOf<Sheet?>(null)
    var loading by mutableStateOf(false)
        private set

    /** Today's grids for the Today card's thumbnail, once composed. */
    val previews = mutableStateMapOf<Difficulty, List<Int>>()

    /** What each solve on screen earned, by game id, so the Solved card survives rotation. */
    val results = mutableStateMapOf<String, SudokuRepository.Solve>()

    private val sessions = HashMap<String, GameSession>()
    private val pauseOnOpen = HashSet<String>()

    init {
        // Back after the process was reclaimed: reopen the puzzle that was on screen, paused.
        val open = saved.get<String>(OPEN_GAME)
        if (open != null && open in store.games) {
            routes += Route.Play(open, saved.get<String>(OPEN_SOURCE) ?: ZoomKeys.DAILY)
            pauseOnOpen += open
        }
    }

    /** The store as screens read it, at its latest published state. */
    fun view(state: SudokuStore.State = store.state.value): StoreView = StoreView(store, state)

    /** The live session for a game on screen, created on first use. Null once the game is gone. */
    fun session(gameId: String): GameSession? {
        sessions[gameId]?.let { return it }
        val game = store.games[gameId] ?: return null
        val session = repository.session(game) { feedback.play(it) }
        if (pauseOnOpen.remove(gameId)) session.pause()
        sessions[gameId] = session
        return session
    }

    /** Warm and show today's grids (iOS `TodayView.task`). */
    suspend fun loadPreviews(day: Day) {
        store.prefetch(day)
        for (difficulty in Difficulty.entries) previews[difficulty] = repository.dailyGivens(day, difficulty)
    }

    private fun push(route: Route, replace: Boolean = false) {
        val top = routes.last()
        if (replace && top is Route.Play) {
            sessions.remove(top.gameId)
            routes[routes.lastIndex] = route
        } else if (top != route) {
            routes += route
        }
        remember(route)
    }

    private fun remember(route: Route?) {
        val play = route as? Route.Play
        saved[OPEN_GAME] = play?.gameId
        saved[OPEN_SOURCE] = play?.source
    }

    /** Compose (or resume) a game off the main thread, then show it. */
    private fun load(source: String, replace: Boolean = false, open: suspend () -> String): Job? {
        if (loading) return null
        loading = true
        return scope.launch {
            try {
                push(Route.Play(open(), source), replace)
            } finally {
                loading = false
            }
        }
    }

    fun openDaily(day: Day, difficulty: Difficulty, source: String): Job? = load(source) { store.daily(day, difficulty).id }

    fun openPractice(difficulty: Difficulty): Job? = load(ZoomKeys.practice(difficulty)) { store.practice(difficulty).id }

    fun openGame(gameId: String, source: String) = push(Route.Play(gameId, source))

    fun openHistory() = push(Route.History)

    /** Record the solve on screen once (`SudokuStore.finish`). */
    fun finish(gameId: String, session: GameSession) {
        if (gameId !in results) results[gameId] = repository.finish(session)
    }

    /** After a solve or from the menu: the next practice puzzle, or the day's next unsolved daily. */
    fun next(session: GameSession): Job? {
        val game = session.state.value.game
        val source = (routes.last() as? Route.Play)?.source ?: ZoomKeys.DAILY
        return when (val kind = game.kind) {
            is PuzzleKind.Practice -> load(source, replace = true) { store.practice(game.difficulty, fresh = true).id }
            is PuzzleKind.Daily -> {
                val open = Difficulty.entries.firstOrNull { store.status(kind, it) !is SudokuStore.Status.Solved }
                if (open == null) {
                    back()
                    null
                } else {
                    load(source, replace = true) { store.daily(kind.day, open).id }
                }
            }
        }
    }

    fun back() {
        if (routes.size <= 1) return
        val top = routes.removeAt(routes.lastIndex)
        if (top is Route.Play) sessions.remove(top.gameId)
        remember(routes.last())
    }

    private companion object {
        const val OPEN_GAME = "quod.open.game"
        const val OPEN_SOURCE = "quod.open.source"
    }
}
