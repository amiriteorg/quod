package app.quod.games.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.quod.games.data.SettingsStore
import app.quod.games.ui.play.PlayKeys
import app.quod.games.ui.sample.SampleSudokuRepository
import app.quod.games.ui.state.Accomplishment
import app.quod.games.ui.state.Appearance
import app.quod.games.ui.state.BoardStyle
import app.quod.games.ui.state.SolveResult
import app.quod.games.ui.state.Difficulty
import app.quod.games.ui.state.Feedback
import app.quod.games.ui.state.GameController
import app.quod.games.ui.state.HapticEvent
import app.quod.games.ui.state.PuzzleKind
import app.quod.games.ui.state.PuzzleStatus
import app.quod.games.ui.state.SudokuRepository
import app.quod.games.ui.state.Trophy
import app.quod.games.ui.theme.SilentFeedback
import app.quod.games.ui.today.ZoomKeys
import kotlinx.coroutines.launch
import java.time.LocalDate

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
    data class Day(val date: LocalDate) : Sheet
}

/** Forwards haptics to the activity's view once it is attached; silent before and after. */
class FeedbackBridge : Feedback {
    @Volatile var target: Feedback = SilentFeedback
    override fun play(event: HapticEvent) = target.play(event)
}

/**
 * App state that outlives configuration changes: the repository boundary, settings, the stack of
 * screens, the open sheet, and the live game sessions. Swap [store] for the `:game` adapter to wire
 * the real model in; nothing else here changes.
 */
class QuodViewModel(app: Application) : AndroidViewModel(app) {
    val settings = SettingsStore(app)
    val store: SudokuRepository = SampleSudokuRepository()
    val feedback = FeedbackBridge()
    val keys = PlayKeys()

    val routes = mutableStateListOf<Route>(Route.Home)
    var tab by mutableStateOf(Tab.Today)
    var sheet by mutableStateOf<Sheet?>(null)
    var loading by mutableStateOf(false)
        private set

    private val sessions = HashMap<String, GameController>()

    /** What each solve on screen earned, by game id, so the Solved card survives rotation. */
    val results = mutableStateMapOf<String, SolveResult>()

    fun finish(gameId: String, game: GameController, style: BoardStyle, appearance: Appearance) {
        if (gameId !in results) results[gameId] = store.finish(game, style, appearance)
    }

    fun session(gameId: String): GameController? =
        sessions[gameId] ?: store.session(gameId, feedback) { settings.play.value }?.also { sessions[gameId] = it }

    private fun load(source: String, replace: Boolean = false, id: suspend () -> String) {
        if (loading) return
        loading = true
        viewModelScope.launch {
            val gameId = id()
            loading = false
            val route = Route.Play(gameId, source)
            if (replace && routes.last() is Route.Play) {
                sessions.remove((routes.last() as Route.Play).gameId)
                routes[routes.lastIndex] = route
            } else if (routes.last() != route) {
                routes += route
            }
        }
    }

    fun openDaily(day: LocalDate, difficulty: Difficulty, source: String) = load(source) { store.daily(day, difficulty) }

    fun openPractice(difficulty: Difficulty) = load(ZoomKeys.practice(difficulty)) { store.practice(difficulty) }

    fun openGame(gameId: String, source: String) {
        if (routes.last() != Route.Play(gameId, source)) routes += Route.Play(gameId, source)
    }

    fun openHistory() {
        routes += Route.History
    }

    /** After a solve or from the menu: the next practice puzzle, or the day's next unsolved daily. */
    fun next(current: GameController) {
        val s = current.state.value
        val source = (routes.last() as? Route.Play)?.source ?: ZoomKeys.DAILY
        when (val kind = s.kind) {
            is PuzzleKind.Practice -> load(source, replace = true) { store.practice(s.difficulty, fresh = true) }
            is PuzzleKind.Daily -> {
                val open = Difficulty.entries.firstOrNull { store.state.value.status(kind, it) !is PuzzleStatus.Solved }
                if (open == null) back() else load(source, replace = true) { store.daily(kind.date, open) }
            }
        }
    }

    fun back() {
        if (routes.size <= 1) return
        val top = routes.removeAt(routes.lastIndex)
        if (top is Route.Play) sessions.remove(top.gameId)
    }
}
