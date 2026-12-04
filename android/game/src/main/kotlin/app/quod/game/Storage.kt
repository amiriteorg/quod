package app.quod.game

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Where Quod keeps its files. The app implements this, typically over `Context.filesDir/Quod`;
 * nothing in `:game` touches the file system.
 *
 * Paths are relative and `/`-separated, laid out as the iOS app lays out Application Support/Quod:
 * `sudoku/games.json`, `sudoku/records.json`, `sudoku/meta.json`, `quod/profile.json`, `quod/avatar.jpg`.
 *
 * Calls arrive on the caller's thread (the main thread, for the stores). An implementation may write
 * in the background as long as a [read] always returns the last [write].
 */
interface QuodStorage {
    /** The file's bytes, or null when there is no such file. */
    fun read(path: String): ByteArray?

    /** Replace the file atomically, creating its folder if needed. */
    fun write(path: String, data: ByteArray)

    fun exists(path: String): Boolean

    /** Remove the file; nothing happens when it does not exist. */
    fun delete(path: String)

    /** Rename a file; used to set aside one that could not be read. */
    fun move(from: String, to: String)

    fun copy(from: String, to: String)

    /** File names directly inside [folder] (not paths), in any order. */
    fun list(folder: String): List<String>
}

/** A [QuodStorage] in memory: for tests, previews, and a session that should leave no trace. */
class InMemoryStorage : QuodStorage {
    private val files = LinkedHashMap<String, ByteArray>()

    @Synchronized override fun read(path: String): ByteArray? = files[path]?.copyOf()
    @Synchronized override fun write(path: String, data: ByteArray) { files[path] = data.copyOf() }
    @Synchronized override fun exists(path: String): Boolean = path in files
    @Synchronized override fun delete(path: String) { files.remove(path) }
    @Synchronized override fun move(from: String, to: String) { files.remove(from)?.let { files[to] = it } }
    @Synchronized override fun copy(from: String, to: String) { files[from]?.let { files[to] = it.copyOf() } }
    @Synchronized override fun list(folder: String): List<String> {
        val prefix = if (folder.isEmpty() || folder.endsWith("/")) folder else "$folder/"
        return files.keys.filter { it.startsWith(prefix) && '/' !in it.substring(prefix.length) }.map { it.substring(prefix.length) }
    }
}

/**
 * Small typed settings, as `UserDefaults` holds them on iOS. The app implements this, typically
 * over `SharedPreferences` or DataStore, with the same keys (`sudoku.showTimer`, `quod.style`...).
 * Putting null removes the key.
 */
interface KeyValueStore {
    fun getBoolean(key: String): Boolean?
    fun getInt(key: String): Int?
    fun getString(key: String): String?
    fun putBoolean(key: String, value: Boolean?)
    fun putInt(key: String, value: Int?)
    fun putString(key: String, value: String?)
}

class InMemoryKeyValueStore : KeyValueStore {
    private val values = LinkedHashMap<String, Any>()

    @Synchronized override fun getBoolean(key: String): Boolean? = values[key] as? Boolean
    @Synchronized override fun getInt(key: String): Int? = values[key] as? Int
    @Synchronized override fun getString(key: String): String? = values[key] as? String
    @Synchronized override fun putBoolean(key: String, value: Boolean?) = put(key, value)
    @Synchronized override fun putInt(key: String, value: Int?) = put(key, value)
    @Synchronized override fun putString(key: String, value: String?) = put(key, value)

    private fun put(key: String, value: Any?) {
        if (value == null) values.remove(key) else values[key] = value
    }
}

/**
 * A small JSON file per value, under `<namespace>/<name>.json`.
 *
 * Port of `JSONStore` in `QuodCore/Storage.swift`: compact JSON with sorted keys and dates as seconds
 * since 2001 (see [SwiftJson]); a file that will not decode is set aside, never lost to the next save.
 */
class JSONStore<Value>(
    val storage: QuodStorage,
    namespace: String,
    name: String,
    private val serializer: KSerializer<Value>,
    private val clock: QuodClock = QuodClock.system,
    private val json: Json = SwiftJson.storage,
) {
    val path: String = "$namespace/$name.json"
    private val folder: String = namespace
    private val baseName: String = name

    fun load(): Value? {
        val data = storage.read(path) ?: return null
        return try {
            json.decodeFromString(serializer, data.decodeToString())
        } catch (e: Exception) {
            setAside(moving = true)
            null
        }
    }

    fun save(value: Value) {
        storage.write(path, SwiftJson.encode(json, serializer, value).encodeToByteArray())
    }

    /**
     * Keep a file that could not be read in full, rather than losing it to the next save. Each copy
     * gets its own timestamp, so a second failure never deletes the first. A file that yielded
     * nothing moves aside; one that was partly read is copied, since the next save replaces it.
     */
    internal fun setAside(moving: Boolean) {
        val stamp = asideStamp.format(clock.now().truncatedTo(ChronoUnit.SECONDS)).replace(":", "-")
        var aside = "$folder/$baseName.unreadable-$stamp.json"
        var n = 2
        while (storage.exists(aside)) {
            aside = "$folder/$baseName.unreadable-$stamp-$n.json"
            n += 1
        }
        if (moving) storage.move(path, aside) else storage.copy(path, aside)
    }

    /** One element that will not decode (after a downgrade, say) costs that element, not the file. */
    internal fun <E> loadLossyElements(element: KSerializer<E>, fromList: (List<E>) -> Value): Value? {
        val data = storage.read(path) ?: return null
        val text = data.decodeToString()
        try {
            return json.decodeFromString(serializer, text)
        } catch (_: Exception) {
        }
        setAside(moving = false)
        val array = try { json.parseToJsonElement(text) as? JsonArray } catch (_: Exception) { null } ?: return null
        return fromList(array.mapNotNull { runCatching { json.decodeFromJsonElement(element, it) }.getOrNull() })
    }

    internal fun <E> loadLossyEntries(element: KSerializer<E>, fromMap: (Map<String, E>) -> Value): Value? {
        val data = storage.read(path) ?: return null
        val text = data.decodeToString()
        try {
            return json.decodeFromString(serializer, text)
        } catch (_: Exception) {
        }
        setAside(moving = false)
        val obj = try { json.parseToJsonElement(text) as? JsonObject } catch (_: Exception) { null } ?: return null
        val out = LinkedHashMap<String, E>()
        for ((key, value) in obj) runCatching { json.decodeFromJsonElement(element, value) }.getOrNull()?.let { out[key] = it }
        return fromMap(out)
    }

    private companion object {
        val asideStamp: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)
    }
}

/** A store for a list whose bad elements are dropped on load rather than failing the file. */
fun <E> listStore(storage: QuodStorage, namespace: String, name: String, element: KSerializer<E>, clock: QuodClock = QuodClock.system) =
    JSONStore(storage, namespace, name, ListSerializer(element), clock)

/** A store for a string-keyed dictionary whose bad values are dropped on load. */
fun <E> mapStore(storage: QuodStorage, namespace: String, name: String, element: KSerializer<E>, clock: QuodClock = QuodClock.system) =
    JSONStore(storage, namespace, name, MapSerializer(String.serializer(), element), clock)

/** Swift's `JSONStore.loadLossy()` for an array. */
@JvmName("loadLossyList")
fun <E> JSONStore<List<E>>.loadLossy(element: KSerializer<E>): List<E>? =
    loadLossyElements(element, fromList = { it })

/** Swift's `JSONStore.loadLossy()` for a string-keyed dictionary. */
@JvmName("loadLossyMap")
fun <E> JSONStore<Map<String, E>>.loadLossy(element: KSerializer<E>): Map<String, E>? =
    loadLossyEntries(element, fromMap = { it })
