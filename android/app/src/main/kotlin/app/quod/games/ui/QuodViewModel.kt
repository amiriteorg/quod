package app.quod.games.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.quod.engine.Difficulty
import app.quod.engine.Technique
import app.quod.game.Accomplishment
import app.quod.game.Day
import app.quod.game.GameSession
import app.quod.game.Haptics
import app.quod.game.LessonSession
import app.quod.game.PuzzleKind
import app.quod.game.PuzzleSeed
import app.quod.game.SolveLog
import app.quod.game.SolveRecord
import app.quod.game.SolveStory
import app.quod.game.Sticker
import app.quod.game.SudokuStore
import app.quod.game.Trophy
import app.quod.games.data.OnlineServices
import app.quod.games.data.SudokuRepository
import app.quod.online.ScoreResult
import app.quod.games.ui.play.KeyRouter
import app.quod.games.ui.review.ReviewState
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

    /** Every technique, by level, with its lessons. */
    data object Techniques : Route { override val key = "techniques" }

    /** Create an account or sign in. */
    data object SignIn : Route { override val key = "sign-in" }

    /** Photo, sticker, frame, banner, color, bio, title and showcase. */
    data object EditProfile : Route { override val key = "edit-profile" }

    /** Every sticker, with filters. */
    data object Stickers : Route { override val key = "stickers" }

    data object Blocked : Route { override val key = "blocked" }

    /** Change the password, or delete the account. */
    data class Account(val action: AccountAction) : Route { override val key = "account:${action.name}" }

    val depth: Int get() = if (this == Home) 0 else 1
}

enum class Tab(val title: String) { Today("Today"), Archive("Archive"), Friends("Friends"), Me("Me") }

enum class AccountAction { Password, Delete }

/** A day's board to show on the Friends tab, as the Solved card's rank asks. */
data class BoardFocus(val day: app.quod.game.Day, val difficulty: Difficulty)

/** A modal sheet over whatever is on screen. */
sealed interface Sheet {
    data object Settings : Sheet
    data class TrophyDetail(val trophy: Trophy) : Sheet
    data class AccomplishmentDetail(val accomplishment: Accomplishment) : Sheet
    data class Day(val day: app.quod.game.Day) : Sheet

    /** Another player's card (or your own), from a board, a list or search. */
    data class Player(val username: String) : Sheet

    /** One sticker, large; [equip] offers "Use as avatar" and the showcase (your own stickers). */
    data class StickerDetail(val sticker: Sticker, val equip: Boolean) : Sheet
}

/**
 * A full-height sheet over whatever is on screen, puzzle included, which waits underneath as it was.
 * They stack: a review opens the lesson on its hardest step, and closing that comes back to it.
 */
sealed interface Overlay {
    /** One technique's lesson. It keeps its own place, so turning the phone changes nothing. */
    class Lesson(val session: LessonSession) : Overlay

    /** A finished puzzle, looked back on. */
    class Review(val state: ReviewState) : Overlay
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
 * paused. [scope] defaults to `viewModelScope`; tests pass their own. [online] is the account and
 * sync (null keeps everything on the device, as in tests of the offline game).
 */
class QuodViewModel(
    val repository: SudokuRepository,
    private val saved: SavedStateHandle,
    scope: CoroutineScope? = null,
    val online: OnlineServices? = null,
) : ViewModel() {
    private val scope: CoroutineScope = scope ?: viewModelScope
    val store: SudokuStore get() = repository.store
    val feedback = FeedbackBridge()
    val keys = KeyRouter()

    val routes = mutableStateListOf<Route>(Route.Home)
    var tab by mutableStateOf(Tab.Today)
    var sheet by mutableStateOf<Sheet?>(null)
    val overlays = mutableStateListOf<Overlay>()
    var loading by mutableStateOf(false)
        private set

    /** Today's grids for the Today card's thumbnail, once composed. */
    val previews = mutableStateMapOf<Difficulty, List<Int>>()

    /** How today's solved dailies were filled in, for their pictures. */
    val stories = mutableStateMapOf<Difficulty, SolveStory>()

    /** What each solve on screen earned, by game id, so the Solved card survives rotation. */
    val results = mutableStateMapOf<String, SudokuRepository.Solve>()

    /** The day's rank each daily solve got from the server, by game id, once it answers. */
    val ranks = mutableStateMapOf<String, ScoreResult>()

    /** A board the Friends tab should open on (set by the Solved card's rank), consumed there. */
    var boardFocus by mutableStateOf<BoardFocus?>(null)

    /** Bumped to reload the Friends tab's panels: pull to refresh, a player card closing. */
    var socialRevision by mutableIntStateOf(0)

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

    /** Read how [day]'s solved dailies went in; run again when a solve lands or the day turns. */
    fun loadStories(day: Day) {
        for (difficulty in Difficulty.entries) {
            val story = store.solveLog(PuzzleSeed.id(PuzzleKind.Daily(day), difficulty))?.let(SolveStory::of)
            if (story == null) stories.remove(difficulty) else stories[difficulty] = story
        }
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

    fun openTechniques() = push(Route.Techniques)

    /** The lesson on a technique, over whatever is on screen. */
    fun openLesson(technique: Technique) {
        overlays += Overlay.Lesson(LessonSession(technique, repository.learn) { feedback.play(it) })
    }

    /** Look back on a solve, over whatever is on screen: from [log], or from what the store kept of it. */
    fun openReview(record: SolveRecord, log: SolveLog? = store.solveLog(record.id)): Job {
        val state = ReviewState(record)
        overlays += Overlay.Review(state)
        return scope.launch { state.show(repository.review(record, log)) }
    }

    /** Close [overlay] and anything opened from it. */
    fun close(overlay: Overlay) {
        val at = overlays.indexOf(overlay)
        if (at >= 0) overlays.removeRange(at, overlays.size)
    }

    /** A page over the tabs: sign in, the profile editor, stickers, blocked players, account actions. */
    fun open(route: Route) = push(route)

    /**
     * Record the solve on screen once (`SudokuStore.finish`), then, for a first solve, queue and send
     * its daily score (`submitOnline`); the rank arrives in [ranks].
     */
    fun finish(gameId: String, session: GameSession) {
        if (gameId in results) return
        val game = session.snapshot
        val solve = repository.finish(session)
        results[gameId] = solve
        if (solve.result.isReplay) return
        online?.submitInBackground(game, solve.result.record) { rank -> if (rank != null) ranks[gameId] = rank }
    }

    /** From the Solved card's rank: close the puzzle and show that day's board on the Friends tab. */
    fun showBoard(day: Day, difficulty: Difficulty) {
        boardFocus = BoardFocus(day, difficulty)
        tab = Tab.Friends
        while (routes.size > 1) back()
    }

    /** After a solve or from the menu: the next practice puzzle, or the day's next unsolved daily. */
    fun next(session: GameSession): Job? {
        val game = session.state.value.game
        val source = (routes.last() as? Route.Play)?.source ?: ZoomKeys.DAILY
        return when (val kind = game.kind) {
            is PuzzleKind.Practice -> load(source, replace = true) {
                val current = session.snapshot
                // The store lets go of an untouched puzzle; its screen must not save it back as it closes.
                if (current.isUntouched) session.abandon()
                store.nextPractice(after = current).id
            }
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
