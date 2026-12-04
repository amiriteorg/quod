package app.quod.games.ui.social

import app.quod.game.InMemoryKeyValueStore
import app.quod.online.Account
import app.quod.online.HttpRequest
import app.quod.online.HttpResponse
import app.quod.online.HttpTransport
import app.quod.online.MemoryTokenStore
import java.net.ConnectException
import java.net.URI

/**
 * A fake api.quod.app behind `:online`'s [HttpTransport]: routes answer with canned JSON, and the
 * whole API can be taken offline. No socket is opened.
 */
class FakeApi : HttpTransport {
    class Seen(val method: String, val path: String, val query: String?, val body: String?, val contentType: String?)

    private val routes = HashMap<String, () -> HttpResponse>()
    val seen = ArrayList<Seen>()
    var offline = false

    fun on(method: String, path: String, status: Int = 200, body: String = "{}") {
        routes["$method $path"] = { HttpResponse(status, body.encodeToByteArray()) }
    }

    fun error(method: String, path: String, status: Int, code: String, message: String = "Server says no.") =
        on(method, path, status, """{"error":{"code":"$code","message":"$message"}}""")

    /** "POST /v1/auth/register" for each request, in order. */
    val calls: List<String> get() = seen.map { "${it.method} ${it.path}" }

    override suspend fun execute(request: HttpRequest): HttpResponse {
        if (offline) throw ConnectException("offline")
        val uri = URI(request.url)
        seen += Seen(request.method, uri.rawPath, uri.rawQuery, request.body?.let { if (request.headers["Content-Type"] == "application/json") it.decodeToString() else null }, request.headers["Content-Type"])
        val route = routes["${request.method} ${uri.rawPath}"]
            ?: return HttpResponse(404, """{"error":{"code":"not_found","message":"No route ${request.method} ${uri.rawPath}"}}""".encodeToByteArray())
        return route()
    }

    fun account(token: String? = null): Account = Account(MemoryTokenStore(token), InMemoryKeyValueStore(), base = BASE, transport = this)

    companion object {
        const val BASE = "https://api.test/v1"

        fun profile(
            username: String = "ada",
            sticker: String = "pencil",
            color: String = "tangerine",
            title: String? = null,
            imageVersion: String? = null,
            showcase: List<String> = emptyList(),
            banner: String? = null,
            bio: String? = null,
        ): String {
            fun str(v: String?) = v?.let { "\"$it\"" } ?: "null"
            return """{"username":"$username","avatar":{"sticker":"$sticker","color":"$color","imageVersion":${str(imageVersion)}},"title":${str(title)},""" +
                """"showcase":[${showcase.joinToString(",") { "\"$it\"" }}],"tint":"$color","banner":${str(banner)},"bio":${str(bio)},""" +
                """"stats":{"solved":3,"streak":2,"longestStreak":4,"best":{"easy":151},"trophies":1,"stickers":4},"joined":"2026-12-02"}"""
        }

        fun session(token: String, profile: String = profile()) = """{"token":"$token","profile":$profile}"""

        fun entry(rank: Int, username: String, seconds: Int, mistakes: Int = 0) =
            """{"rank":$rank,"username":"$username","avatar":{"sticker":"pencil","color":"ocean"},"tint":"ocean","seconds":$seconds,"mistakes":$mistakes}"""
    }
}
