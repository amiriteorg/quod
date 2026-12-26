package app.quod.games.data

import app.quod.game.QuodStorage
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/**
 * [disk], written on a thread of its own: a game is saved on every tap, and the tap should not wait
 * for the file to be synced. Writes land in the order they were made. Everything else waits for the
 * writes before it, so a read always returns the last write (`QuodCore/Storage.swift`'s writer queue).
 *
 * A write that fails leaves the previous file whole and goes to [onFailure], on the writer's thread.
 */
class WriteBehindStorage(
    private val disk: QuodStorage,
    private val onFailure: (path: String, cause: Exception) -> Unit = { _, _ -> },
) : QuodStorage {
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "quod-storage").apply { isDaemon = true } }

    override fun write(path: String, data: ByteArray) {
        writer.execute {
            try {
                disk.write(path, data)
            } catch (e: Exception) {
                onFailure(path, e)
            }
        }
    }

    /** Returns once everything written so far is on disk. */
    fun flush() = inTurn { }

    override fun read(path: String): ByteArray? = inTurn { disk.read(path) }
    override fun exists(path: String): Boolean = inTurn { disk.exists(path) }
    override fun delete(path: String) = inTurn { disk.delete(path) }
    override fun move(from: String, to: String) = inTurn { disk.move(from, to) }
    override fun copy(from: String, to: String) = inTurn { disk.copy(from, to) }
    override fun list(folder: String): List<String> = inTurn { disk.list(folder) }

    private fun <T> inTurn(work: () -> T): T = try {
        writer.submit(work).get()
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }
}
