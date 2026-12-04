package app.quod.games.data

import app.quod.game.QuodStorage
import java.io.File
import java.io.IOException

/**
 * Quod's files on the device: `filesDir/Quod`, laid out as the iPhone app lays out
 * Application Support/Quod (`sudoku/games.json`, `sudoku/records.json`, `quod/profile.json`...).
 *
 * Writes go to a temporary file beside the target and are renamed over it, so a crash mid-write
 * leaves the previous file whole. Paths are relative and `/`-separated; anything that would climb
 * out of the root is refused.
 */
class FileStorage(private val root: File) : QuodStorage {
    private fun file(path: String): File {
        val target = File(root, path).canonicalFile
        val base = root.canonicalFile
        require(target.path == base.path || target.path.startsWith(base.path + File.separator)) { "Path outside storage: $path" }
        return target
    }

    override fun read(path: String): ByteArray? {
        val f = file(path)
        return if (f.isFile) f.readBytes() else null
    }

    override fun write(path: String, data: ByteArray) {
        val target = file(path)
        val folder = target.parentFile ?: throw IOException("No folder for $path")
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create $folder")
        val temp = File.createTempFile(".${target.name}.", ".tmp", folder)
        try {
            temp.outputStream().use { out ->
                out.write(data)
                out.fd.sync()
            }
            if (!temp.renameTo(target)) {
                // Some file systems will not rename over an existing file.
                target.delete()
                if (!temp.renameTo(target)) throw IOException("Cannot replace $path")
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    override fun exists(path: String): Boolean = file(path).exists()

    override fun delete(path: String) {
        file(path).delete()
    }

    override fun move(from: String, to: String) {
        val source = file(from)
        if (!source.exists()) return
        val target = file(to)
        target.parentFile?.mkdirs()
        if (!source.renameTo(target)) {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
    }

    override fun copy(from: String, to: String) {
        val source = file(from)
        if (!source.isFile) return
        val target = file(to)
        target.parentFile?.mkdirs()
        source.copyTo(target, overwrite = true)
    }

    override fun list(folder: String): List<String> =
        file(folder).listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }?.map { it.name } ?: emptyList()
}
