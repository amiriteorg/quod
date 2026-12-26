package app.quod.games.data

import app.quod.engine.Difficulty
import app.quod.game.InMemoryKeyValueStore
import app.quod.game.InMemoryStorage
import app.quod.game.QuodStorage
import app.quod.game.SudokuStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class WriteBehindStorageTest {
    @get:Rule val folder = TemporaryFolder()

    /** A disk whose writes wait for [open], and which says what reached it, and on which thread. */
    private class SlowDisk(private val files: InMemoryStorage = InMemoryStorage()) : QuodStorage by files {
        val open = CountDownLatch(1)
        val written = ArrayList<String>()
        val threads = HashSet<Thread>()
        var failing = false

        override fun write(path: String, data: ByteArray) {
            assertTrue(open.await(5, TimeUnit.SECONDS))
            if (failing) throw IOException("No space left on device")
            written += "$path=${data.decodeToString()}"
            threads += Thread.currentThread()
            files.write(path, data)
        }
    }

    @Test fun aWriteDoesNotWaitForTheDisk() {
        val disk = SlowDisk()
        val storage = WriteBehindStorage(disk)
        storage.write("sudoku/games.json", "one".toByteArray())
        assertTrue("came back before the disk took it", disk.written.isEmpty())
        disk.open.countDown()
        storage.flush()
        assertEquals(listOf("sudoku/games.json=one"), disk.written)
        assertFalse("not on the caller's thread", Thread.currentThread() in disk.threads)
    }

    @Test fun whatWasWrittenIsThereToReadInOrder() {
        val disk = SlowDisk().apply { open.countDown() }
        val storage = WriteBehindStorage(disk)
        storage.write("a.json", "one".toByteArray())
        storage.write("a.json", "two".toByteArray())
        assertEquals("two", storage.read("a.json")!!.decodeToString())
        storage.write("a.json", "three".toByteArray())
        storage.move("a.json", "b.json")
        assertFalse(storage.exists("a.json"))
        assertEquals("three", storage.read("b.json")!!.decodeToString())
        storage.write("a.json", "four".toByteArray())
        storage.delete("a.json")
        assertNull(storage.read("a.json"))
        assertEquals(listOf("a.json=one", "a.json=two", "a.json=three", "a.json=four"), disk.written)
    }

    @Test fun aFullDiskIsReportedAndTheNextWriteStillGoesThrough() {
        val disk = SlowDisk().apply { open.countDown(); failing = true }
        val failures = ArrayList<String>()
        val storage = WriteBehindStorage(disk) { path, _ -> failures += path }
        storage.write("a.json", "one".toByteArray())
        storage.flush()
        assertEquals(listOf("a.json"), failures)
        disk.failing = false
        storage.write("a.json", "two".toByteArray())
        assertEquals("two", storage.read("a.json")!!.decodeToString())
    }

    @Test fun whatTheDiskRefusesIsStillTheCallersToKnow() {
        val storage = WriteBehindStorage(FileStorage(File(folder.root, "Quod")))
        try {
            storage.read("../escape.json")
            throw AssertionError("read outside the storage")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test fun everyMoveIsOnDiskOnceFlushed() = runBlocking {
        val root = File(folder.root, "Quod")
        val storage = WriteBehindStorage(FileStorage(root))
        val repository = SudokuRepository(storage, InMemoryKeyValueStore())
        val game = repository.store.practice(Difficulty.Easy)
        val session = repository.session(game) { }
        val cell = game.givens.indexOf(0)
        session.select(cell)
        session.enter(game.solution[cell])
        storage.flush()
        // Read past the writer, as the next launch would.
        assertEquals(game.solution[cell], SudokuStore(FileStorage(root)).games.getValue(game.id).values[cell])
    }
}
