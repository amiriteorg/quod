package app.quod.online

import app.quod.game.QuodClock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.net.URI
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/** One request as the stub server saw it. */
class SeenRequest(
    val method: String,
    /** Percent-encoded, as sent: `/v1/users/Ada%20Lovelace`. */
    val path: String,
    val query: String?,
    val authorization: String?,
    val contentType: String?,
    val accept: String?,
    val body: ByteArray?,
) {
    /** The body as a JSON object, for comparing with [json]. */
    val json: JsonObject? get() = body?.let { runCatching { Json.parseToJsonElement(it.decodeToString()) as? JsonObject }.getOrNull() }
}

/** What the stub answers for a route. */
sealed interface StubReply {
    data class Json(val status: Int, val text: String) : StubReply
    data class Empty(val status: Int) : StubReply
    data class Fail(val error: IOException) : StubReply

    companion object {
        fun error(status: Int, code: String, message: String = "Server says no."): StubReply =
            Json(status, """{"error":{"code":"$code","message":"$message"}}""")
    }
}

/**
 * A fake API behind [HttpTransport], so no test opens a socket. Port of `StubServer.swift`: each
 * server answers on its own made-up host, and any other host is not found.
 */
class StubServer : HttpTransport {
    val host = "stub-${UUID.randomUUID().toString().lowercase()}.invalid"
    val base: String get() = "https://$host/v1"

    private val routes = HashMap<String, StubReply>()
    private val log = ArrayList<SeenRequest>()

    /** Answer `method path` (path without the query) with [reply]. Later calls replace earlier ones. */
    @Synchronized fun on(method: String, path: String, reply: StubReply) {
        routes["$method $path"] = reply
    }

    val requests: List<SeenRequest> @Synchronized get() = log.toList()

    /** "POST /v1/auth/login" for each request, in order. */
    val calls: List<String> get() = requests.map { "${it.method} ${it.path}" }

    override suspend fun execute(request: HttpRequest): HttpResponse {
        val uri = URI(request.url)
        if (uri.host != host) throw UnknownHostException(uri.host)
        val seen = SeenRequest(
            method = request.method,
            path = uri.rawPath,
            query = uri.rawQuery,
            authorization = request.headers["Authorization"],
            contentType = request.headers["Content-Type"],
            accept = request.headers["Accept"],
            body = request.body,
        )
        val reply = synchronized(this) {
            log.add(seen)
            routes["${seen.method} ${seen.path}"] ?: StubReply.error(404, "not_found", "No stub for ${seen.method} ${seen.path}")
        }
        return when (reply) {
            is StubReply.Json -> HttpResponse(reply.status, reply.text.encodeToByteArray(), mapOf("content-type" to "application/json"))
            is StubReply.Empty -> HttpResponse(reply.status, ByteArray(0))
            is StubReply.Fail -> throw reply.error
        }
    }
}

/** Bodies shaped like docs/API.md. */
object Fixture {
    fun profile(username: String = "ada", sticker: String = "pencil", color: String = "tangerine", title: String? = "purist"): String {
        val t = title?.let { "\"$it\"" } ?: "null"
        return """
        {"username":"$username","avatar":{"sticker":"$sticker","color":"$color"},"title":$t,
         "showcase":["habit","crown"],"tint":"ocean",
         "stats":{"solved":42,"streak":6,"longestStreak":11,"best":{"easy":151,"medium":402,"hard":null},"trophies":9,"stickers":7},
         "joined":"2026-12-02"}
        """.trimIndent()
    }

    fun session(token: String, profile: String = profile()): String = """{"token":"$token","profile":$profile}"""

    fun me(profile: String = profile(), blocked: List<String> = emptyList()): String =
        """{"profile":$profile,"blocked":[${blocked.joinToString(",") { "\"$it\"" }}]}"""
}

/** Parse JSON text, for comparing a body with what was expected. */
fun json(text: String): JsonElement = Json.parseToJsonElement(text)

/** A clock the test moves by hand. */
class TestClock(
    var instant: Instant = Instant.parse("2026-12-02T09:00:00Z"),
    var zoneId: ZoneId = ZoneOffset.UTC,
) : QuodClock {
    override fun now(): Instant = instant
    override fun zone(): ZoneId = zoneId
}
