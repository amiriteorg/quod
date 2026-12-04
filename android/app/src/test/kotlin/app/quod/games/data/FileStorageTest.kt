package app.quod.games.data

import app.quod.engine.Difficulty
import app.quod.game.InMemoryKeyValueStore
import app.quod.game.SudokuStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileStorageTest {
    @get:Rule val folder = TemporaryFolder()

    private fun storage() = FileStorage(File(folder.root, "Quod"))

    @Test fun writesCreateFoldersAndReadBack() {
        val s = storage()
        s.write("sudoku/games.json", "{}".toByteArray())
        assertArrayEquals("{}".toByteArray(), s.read("sudoku/games.json"))
        assertTrue(File(folder.root, "Quod/sudoku/games.json").isFile)
        assertTrue(s.exists("sudoku/games.json"))
    }

    @Test fun aMissingFileReadsAsNull() {
        assertNull(storage().read("sudoku/records.json"))
        assertFalse(storage().exists("sudoku/records.json"))
    }

    @Test fun overwritingReplacesTheFileAndLeavesNoTemporaryFiles() {
        val s = storage()
        s.write("quod/profile.json", "one".toByteArray())
        s.write("quod/profile.json", "two".toByteArray())
        assertEquals("two", s.read("quod/profile.json")!!.decodeToString())
        assertEquals(listOf("profile.json"), File(folder.root, "Quod/quod").list()!!.toList())
        assertEquals(listOf("profile.json"), s.list("quod"))
    }

    @Test fun moveCopyAndDelete() {
        val s = storage()
        s.write("sudoku/meta.json", "m".toByteArray())
        s.copy("sudoku/meta.json", "sudoku/meta.copy.json")
        s.move("sudoku/meta.json", "sudoku/meta.unreadable.json")
        assertFalse(s.exists("sudoku/meta.json"))
        assertEquals("m", s.read("sudoku/meta.unreadable.json")!!.decodeToString())
        assertEquals(setOf("meta.copy.json", "meta.unreadable.json"), s.list("sudoku").toSet())
        s.delete("sudoku/meta.copy.json")
        s.delete("sudoku/never-there.json")
        assertEquals(listOf("meta.unreadable.json"), s.list("sudoku"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun pathsCannotClimbOutOfTheRoot() {
        storage().write("../escape.json", "x".toByteArray())
    }

    @Test fun theStoreKeepsItsGamesOnDisk() = runBlocking {
        val repository = SudokuRepository(storage(), InMemoryKeyValueStore())
        val game = repository.store.practice(Difficulty.Easy)
        // A fresh process over the same folder sees the same game, in the iOS file layout.
        val again = SudokuStore(storage())
        assertEquals(game.givens, again.games.getValue(game.id).givens)
        assertTrue(File(folder.root, "Quod/sudoku/games.json").isFile)
        assertTrue(File(folder.root, "Quod/sudoku/meta.json").isFile)
    }
}
