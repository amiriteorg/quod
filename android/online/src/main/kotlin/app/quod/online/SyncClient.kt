package app.quod.online

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One finished puzzle as `/me/records` and `/me/sync` carry it (docs/API.md "Sync"): the
 * millisecond-based record shape, not the app's own [app.quod.game.SolveRecord].
 */
@Serializable
data class SyncRecord(
    /** The puzzle id, `daily:2026-12-02:medium` or `practice:hard:14`. */
    val id: String,
    val seconds: Double,
    val mistakes: Int,
    val hints: Int,
    val usedNotes: Boolean,
    /** The player's local day, `YYYY-MM-DD`. */
    val solvedOn: String,
    /** Milliseconds since 1970. For one puzzle, the earliest finish is the one kept. */
    val finishedAt: Long,
    val style: String,
    val appearance: String,
)

/** A game as the server last saw it: a state, or a tombstone for a game finished or abandoned. */
data class SyncGame<State>(
    val id: String,
    /** Null for a tombstone, and for a state this version of the app cannot read. */
    val state: State?,
    val deleted: Boolean,
    /** The server's change stamp for this write. */
    val updatedAt: Long,
)

/** What changed on the server since a cursor. */
data class SyncPage<State>(
    /** Send this back as `since` next time. */
    val cursor: Long,
    /** Everything the server holds, not only the changes: upload whatever it lacks. */
    val full: Boolean,
    val games: List<SyncGame<State>>,
    val records: List<SyncRecord>,
) {
    companion object {
        /**
         * Decodes a page as Swift's `SyncPage.init(from:)` does: a missing `full` is false; one game
         * or record this app cannot read costs that entry, not the page; a game state it cannot read
         * keeps its entry with a null state, so the app keeps its own copy.
         */
        fun <State> deserializer(state: DeserializationStrategy<State>): DeserializationStrategy<SyncPage<State>> =
            SyncPageDeserializer(state)
    }
}

private class SyncPageDeserializer<State>(private val state: DeserializationStrategy<State>) : DeserializationStrategy<SyncPage<State>> {
    override val descriptor: SerialDescriptor = JsonObject.serializer().descriptor

    override fun deserialize(decoder: Decoder): SyncPage<State> {
        val json = (decoder as? JsonDecoder ?: throw SerializationException("SyncPage is JSON only")).json
        val page = decoder.decodeJsonElement() as? JsonObject ?: throw SerializationException("A sync page is an object")
        val cursor = strictLong(page["cursor"]) ?: throw SerializationException("No cursor")
        val full = when (val raw = page["full"]) {
            null, JsonNull -> false
            else -> strictBoolean(raw) ?: throw SerializationException("full is not a Boolean")
        }
        val games = page["games"] as? JsonArray ?: throw SerializationException("No games")
        val records = page["records"] as? JsonArray ?: throw SerializationException("No records")
        return SyncPage(
            cursor = cursor,
            full = full,
            games = games.mapNotNull { entry ->
                val game = entry as? JsonObject ?: return@mapNotNull null
                val id = strictString(game["id"]) ?: return@mapNotNull null
                val deleted = strictBoolean(game["deleted"]) ?: return@mapNotNull null
                val updatedAt = strictLong(game["updatedAt"]) ?: return@mapNotNull null
                // A state from a newer app that this one cannot read is skipped, not fatal to the page.
                val decoded = if (deleted) null else game["state"]?.takeIf { it != JsonNull }?.let { raw ->
                    runCatching { json.decodeFromJsonElement(state, raw) }.getOrNull()
                }
                SyncGame(id, decoded, deleted, updatedAt)
            },
            records = records.mapNotNull { runCatching { json.decodeFromJsonElement(SyncRecord.serializer(), it) }.getOrNull() },
        )
    }
}

private fun strictString(element: JsonElement?): String? = (element as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun strictBoolean(element: JsonElement?): Boolean? =
    (element as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()

private fun strictLong(element: JsonElement?): Long? {
    val primitive = (element as? JsonPrimitive)?.takeIf { !it.isString && it != JsonNull } ?: return null
    primitive.content.toLongOrNull()?.let { return it }
    // `JSONDecoder` takes a whole number written as a double, such as 42.0.
    val double = primitive.content.toDoubleOrNull() ?: return null
    return if (double % 1.0 == 0.0 && double >= Long.MIN_VALUE && double <= Long.MAX_VALUE) double.toLong() else null
}

@Serializable
private data class GameStamp(val id: String, val updatedAt: Long)

@Serializable
private data class RecordsUpload(val records: List<SyncRecord>)

// The four sync calls (`SyncClient.swift`). Callers check `isSignedIn`; signed out, the server
// answers `unauthorized`.

/** Everything changed since [since]; null asks for everything. */
suspend fun <State> Account.syncChanges(since: Long?, state: DeserializationStrategy<State>): SyncPage<State> =
    client.send("GET", if (since != null) "me/sync?since=$since" else "me/sync", SyncPage.deserializer(state))

/**
 * Store a game in progress over the server copy stamped [base], the latest this device has seen
 * (null: none). Returns the new stamp; throws [APIError] `conflict` if the server holds another copy.
 * `base` goes as `null`, not left out, when this device has seen no copy.
 */
suspend fun <State> Account.uploadGame(id: String, state: State, stateSerializer: SerializationStrategy<State>, base: Long?): Long {
    val body = jsonObjectOf(
        "state" to APIClient.json.encodeToJsonElement(stateSerializer, state),
        "base" to (base?.let(::JsonPrimitive) ?: JsonNull),
    )
    return client.send("PUT", "me/games/${id.pathSegment}", GameStamp.serializer(), body).updatedAt
}

/** Leave a tombstone, so the game goes from your other devices too. Returns its stamp. */
suspend fun Account.deleteGame(id: String): Long =
    client.send("DELETE", "me/games/${id.pathSegment}", GameStamp.serializer()).updatedAt

/** Add finished solves, at most 50 at a time; the server keeps the earliest of each puzzle. */
suspend fun Account.uploadRecords(records: List<SyncRecord>) {
    client.send("POST", "me/records", RecordsUpload(records), RecordsUpload.serializer(), Empty.serializer())
}
