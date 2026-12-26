package app.quod.games.ui

import androidx.lifecycle.SavedStateHandle
import app.quod.engine.Board
import app.quod.engine.Difficulty
import app.quod.engine.Technique
import app.quod.game.Day
import app.quod.game.GameSession
import app.quod.game.Haptics
import app.quod.game.InMemoryKeyValueStore
import app.quod.game.InMemoryStorage
import app.quod.game.KeyValueStore
import app.quod.game.PuzzleKind
import app.quod.game.QuodClock
import app.quod.game.QuodStorage
import app.quod.game.SudokuStore
import app.quod.games.data.SudokuRepository
import app.quod.games.ui.theme.Feedback
import app.quod.games.ui.today.ZoomKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class QuodViewModelTest {
    private val today = Day(2026, 12, 1)

    /** 9am on the first fixture day, in UTC, until a test moves it. */
    private var now = Instant.parse("2026-12-01T09:00:00Z")
    private val clock = object : QuodClock {
        override fun now(): Instant = this@QuodViewModelTest.now
        override fun zone(): ZoneId = ZoneOffset.UTC
    }

    private fun repository(storage: QuodStorage = InMemoryStorage(), keyValues: KeyValueStore = InMemoryKeyValueStore()) =
        SudokuRepository(storage, keyValues, clock)

    private fun CoroutineScope.viewModel(repository: SudokuRepository = repository(), saved: SavedStateHandle = SavedStateHandle()) =
        QuodViewModel(repository, saved, this)

    private val open: QuodViewModel.() -> String = { (routes.last() as Route.Play).gameId }

    /** The server's dailies (android/engine fixtures): date and level to puzzle, solution, hardest technique. */
    private fun fixture(date: String, level: String): Triple<String, String, String> {
        val file = File("../engine/src/test/resources/fixtures/dailies.json")
        assertTrue("fixture missing at ${file.absolutePath}", file.isFile)
        val entry = Json.parseToJsonElement(file.readText()).jsonObject.getValue("entries").jsonArray
            .map { it.jsonObject }
            .first { it.getValue("date").jsonPrimitive.content == date && it.getValue("difficulty").jsonPrimitive.content == level }
        return Triple(
            entry.getValue("puzzle").jsonPrimitive.content,
            entry.getValue("solution").jsonPrimitive.content,
            entry.getValue("hardest").jsonPrimitive.content,
        )
    }

    private fun solve(session: GameSession) {
        val game = session.state.value.game
        for (i in 0 until 81) if (game.givens[i] == 0) {
            session.select(i)
            session.enter(game.solution[i])
        }
    }

    @Test fun todaysDailyIsTheServersGrid() = runBlocking {
        val vm = viewModel()
        vm.openDaily(today, Difficulty.Easy, ZoomKeys.DAILY)!!.join()
        assertEquals("daily:2026-12-01:easy", vm.open())
        val game = vm.store.games.getValue(vm.open())
        val (puzzle, solution, _) = fixture("2026-12-01", "easy")
        assertEquals(puzzle, Board.string(game.givens))
        assertEquals(solution, Board.string(game.solution))
        vm.loadPreviews(today)
        assertEquals(game.givens, vm.previews[Difficulty.Easy])
    }

    @Test fun aLessonOpensOverThePuzzleAndLeavesItWaiting() = runBlocking {
        val storage = InMemoryStorage()
        val vm = viewModel(repository(storage))
        vm.openDaily(today, Difficulty.Easy, ZoomKeys.DAILY)!!.join()
        val session = vm.session(vm.open())
        vm.openLesson(Technique.NakedPair)
        vm.openLesson(Technique.XWing)
        assertEquals("the puzzle is still the screen underneath", session, vm.session(vm.open()))

        val first = vm.overlays.first() as Overlay.Lesson
        for (cell in first.session.state.value.lesson.answer) first.session.tap(cell)
        assertEquals(1, vm.repository.learn.progress.foundCount(Technique.NakedPair))
        assertEquals("kept on the device", 1, repository(storage).learn.progress.foundCount(Technique.NakedPair))

        vm.close(first)
        assertTrue("closing a sheet closes what was opened from it", vm.overlays.isEmpty())
    }

    @Test fun aSolvedDailyIsRecordedAndSurvivesARestart() = runBlocking {
        val storage = InMemoryStorage()
        val keyValues = InMemoryKeyValueStore()
        val vm = viewModel(repository(storage, keyValues))
        vm.openDaily(today, Difficulty.Medium, ZoomKeys.DAILY)!!.join()
        val id = vm.open()
        val events = ArrayList<Haptics.Event>()
        vm.feedback.target = Feedback { events += it }
        val session = vm.session(id)!!
        solve(session)
        assertTrue(session.state.value.isSolved)
        assertEquals(Haptics.Event.Solved, events.last())

        vm.finish(id, session)
        vm.finish(id, session) // Recorded once, however often the screen asks.
        val solve = vm.results.getValue(id)
        assertEquals(1, vm.store.records.size)
        assertEquals(Technique.of(fixture("2026-12-01", "medium").third), solve.hardest)
        assertTrue(solve.hasNext)
        assertEquals(1, solve.result.streak)
        assertTrue(solve.result.earned.any { it.id == "first" })

        val view = vm.view()
        assertEquals(SudokuStore.Status.Solved(solve.result.record.seconds), view.status(PuzzleKind.Daily(today), Difficulty.Medium))
        assertEquals(1, view.currentStreak)
        assertEquals(setOf(Difficulty.Medium), view.dailiesSolved(today))

        // A new process over the same files and settings.
        val again = viewModel(repository(storage, keyValues))
        assertEquals(1, again.store.records.size)
        assertEquals(1, again.view().currentStreak)
        assertTrue(again.view().status(PuzzleKind.Daily(today), Difficulty.Medium) is SudokuStore.Status.Solved)
        assertTrue(again.view().trophies.containsKey("first"))
    }

    @Test fun aSolveIsLookedBackOnFromItsLogAlsoAfterARestart() = runBlocking {
        val storage = InMemoryStorage()
        val vm = viewModel(repository(storage))
        vm.openDaily(today, Difficulty.Medium, ZoomKeys.DAILY)!!.join()
        val session = vm.session(vm.open())!!
        solve(session)
        vm.finish(vm.open(), session)
        val solve = vm.results.getValue(vm.open())
        val (puzzle, solution, hardest) = fixture("2026-12-01", "medium")
        assertEquals(puzzle, Board.string(solve.givens))

        val again = viewModel(repository(storage))
        again.openReview(again.store.records.single()).join()
        val state = (again.overlays.single() as Overlay.Review).state
        val review = state.review!!
        val story = review.story!!
        assertEquals(puzzle, Board.string(story.board(0)))
        assertEquals("one move per empty cell", puzzle.count { it == '0' || it == '.' }, story.events.size)
        assertEquals(solution, Board.string(story.board(state.position)))
        assertEquals(Technique.of(hardest), review.hardest)
        assertNull("no pause worth saying in a solve this quick", review.pause)

        again.loadStories(today)
        assertEquals(setOf(Difficulty.Medium), again.stories.keys)
        again.loadStories(Day(2026, 12, 2))
        assertTrue("another day has pictures of its own", again.stories.isEmpty())
    }

    @Test fun aSolveWithoutALogStillShowsItsFinishedGrid() = runBlocking {
        val vm = viewModel()
        vm.openDaily(today, Difficulty.Easy, ZoomKeys.DAILY)!!.join()
        val session = vm.session(vm.open())!!
        solve(session)
        vm.finish(vm.open(), session)
        vm.openReview(vm.store.records.single(), log = null).join()
        val state = (vm.overlays.single() as Overlay.Review).state
        val (puzzle, solution, hardest) = fixture("2026-12-01", "easy")
        assertNull(state.review!!.story)
        assertEquals(puzzle, Board.string(state.review!!.givens))
        assertEquals(solution, Board.string(state.review!!.solution))
        assertEquals(Technique.of(hardest), state.review!!.hardest)
    }

    @Test fun nextGoesToTheDaysNextUnsolvedDaily() = runBlocking {
        val vm = viewModel()
        vm.openDaily(today, Difficulty.Easy, ZoomKeys.DAILY)!!.join()
        val session = vm.session(vm.open())!!
        solve(session)
        vm.finish(vm.open(), session)
        vm.next(session)!!.join()
        assertEquals("daily:2026-12-01:medium", vm.open())
        assertEquals(2, vm.routes.size) // Replaced in place, not stacked.
    }

    @Test fun nextPracticeOpensAFreshNumberInPlace() = runBlocking {
        val vm = viewModel()
        vm.openPractice(Difficulty.Hard)!!.join()
        assertEquals("practice:hard:1", vm.open())
        val session = vm.session(vm.open())!!
        session.select(session.state.value.game.givens.indexOf(0))
        session.enter(1) // Touched, so "New puzzle" moves on.
        vm.next(session)!!.join()
        assertEquals("practice:hard:2", vm.open())
        assertEquals(2, vm.routes.size)
    }

    @Test fun newPuzzleFromAnUntouchedOneIsAnotherOne() = runBlocking {
        val vm = viewModel()
        vm.openPractice(Difficulty.Easy)!!.join()
        val first = vm.open()
        val session = vm.session(first)!!
        vm.next(session)!!.join()
        assertEquals("The untouched puzzle must not come straight back", "practice:easy:2", vm.open())
        // The screen it was on stops its clock as it closes.
        session.setActive(false)
        assertFalse("It is not left behind as in progress", first in vm.store.games)
    }

    @Test fun continueOffersTheOlderGameWhileTodaysIsTheLatest() = runBlocking {
        val vm = viewModel()
        for (day in listOf(today.adding(-2), today)) {
            now = now.plusSeconds(60)
            vm.openDaily(day, Difficulty.Easy, ZoomKeys.DAILY)!!.join()
            val session = vm.session(vm.open())!!
            val cell = session.state.value.game.givens.indexOf(0)
            session.select(cell)
            session.enter(session.state.value.game.solution[cell])
            vm.back()
        }
        val open = vm.view().latestInProgress
        assertEquals(today, open?.kind?.day)
        assertEquals("daily:2026-11-29:easy", vm.view().continued?.id)
    }

    @Test fun thePuzzleOnScreenComesBackPausedAfterTheProcessIsReclaimed() = runBlocking {
        val storage = InMemoryStorage()
        val saved = SavedStateHandle()
        val vm = viewModel(repository(storage), saved)
        vm.openDaily(today, Difficulty.Hard, ZoomKeys.DAILY)!!.join()
        val id = vm.open()
        val session = vm.session(id)!!
        val cell = session.state.value.game.givens.indexOf(0)
        session.select(cell)
        session.enter(session.state.value.game.solution[cell])

        val restored = viewModel(repository(storage), saved)
        assertEquals(Route.Play(id, ZoomKeys.DAILY), restored.routes.last())
        val back = restored.session(id)!!.state.value
        assertTrue(back.isPaused)
        assertEquals(back.game.solution[cell], back.game.values[cell])
    }

    @Test fun backLeavesThePuzzleAndForgetsIt() = runBlocking {
        val saved = SavedStateHandle()
        val vm = viewModel(saved = saved)
        vm.openDaily(today, Difficulty.Easy, ZoomKeys.DAILY)!!.join()
        vm.back()
        assertEquals(listOf<Route>(Route.Home), vm.routes.toList())
        assertNull(saved.get<String>("quod.open.game"))
        assertEquals(1, viewModel(saved = saved).routes.size)
    }

    @Test fun settingsAreTheSharedObjects() = runBlocking {
        val keyValues = InMemoryKeyValueStore()
        val vm = viewModel(repository(keyValues = keyValues))
        vm.repository.settings.style = app.quod.game.BoardStyle.Book
        vm.repository.prefs.checkMistakes = false
        assertEquals("book", keyValues.getString("quod.style"))
        assertEquals(false, keyValues.getBoolean("sudoku.checkMistakes"))
        // Conflict marks follow "Mark mistakes" until chosen, as on iOS.
        assertTrue(vm.repository.prefs.state.value.highlightConflicts)
    }

    @Test fun theExportCarriesSolvesAndSettings() = runBlocking {
        val vm = viewModel()
        vm.openDaily(today, Difficulty.Easy, ZoomKeys.DAILY)!!.join()
        val session = vm.session(vm.open())!!
        solve(session)
        vm.finish(vm.open(), session)
        val export = vm.repository.export("1.0.0")
        assertEquals(1, export.sudoku.records.size)
        assertEquals("Quod data 2026-12-01.json", export.fileName(ZoneOffset.UTC))
        val text = export.encoded()
        assertTrue(text.contains("\"format\" : \"quod.export\""))
        assertNotNull(app.quod.game.QuodExport.decode(text))
        assertFalse(vm.store.games.containsKey(session.state.value.game.id))
    }
}
