package app.quod.online

import app.quod.game.SwiftJson
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.net.UnknownHostException

/**
 * An error the API returned, or a transport failure mapped to the same shape. Equal by status,
 * code and message, as Swift's `APIError`. Branch on [code]; show [friendlyMessage].
 */
class APIError(val status: Int, val code: String, override val message: String) : Exception(message) {
    /** Plain words for the codes a person can do something about; the server's message otherwise. */
    val friendlyMessage: String
        get() = when (code) {
            "username_taken" -> "That username is taken."
            "invalid_username" -> "Usernames are 3–20 letters, numbers, _ or ."
            "weak_password" -> "Use at least 8 characters."
            "invalid_credentials" -> "That username and password don’t match."
            "rate_limited" -> "Too many tries. Wait a minute and try again."
            "unauthorized" -> "Your session ended. Sign in again."
            "invalid_image" -> "Pick a smaller JPEG, PNG or WebP photo."
            "payload_too_large" -> "That photo is too large. Try another one."
            "offline" -> OFFLINE_MESSAGE
            else -> message.ifEmpty { "Something went wrong." }
        }

    override fun equals(other: Any?): Boolean =
        other is APIError && other.status == status && other.code == code && other.message == message

    override fun hashCode(): Int = (status * 31 + code.hashCode()) * 31 + message.hashCode()

    override fun toString(): String = "APIError(status=$status, code=$code, message=$message)"

    companion object {
        const val OFFLINE_MESSAGE = "You’re offline. Try again when you have a connection."

        /** No connection: the host could not be found or reached, or the request timed out or was cut off. */
        val offline: APIError get() = APIError(0, "offline", OFFLINE_MESSAGE)
    }
}

/** No body, or a 204. Any answer decodes as it, as Swift's `Empty`. */
@Serializable(with = EmptySerializer::class)
data object Empty

internal object EmptySerializer : KSerializer<Empty> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("app.quod.online.Empty")
    override fun serialize(encoder: Encoder, value: Empty) = encoder.beginStructure(descriptor).endStructure(descriptor)
    override fun deserialize(decoder: Decoder): Empty = Empty
}

/**
 * A thin JSON client for `api.quod.app/v1`. Port of `APIClient.swift`.
 *
 * - [base] is the API root, `https://api.quod.app/v1` unless a test or debug build says otherwise.
 * - [token] is read for every request; when it gives one, the request carries `Authorization: Bearer`.
 * - Bodies are encoded as the iOS client's `JSONEncoder` writes them (sorted keys, `/` escaped,
 *   no nils unless a body spells them out) through [SwiftJson]; answers are decoded leniently about
 *   unknown keys, as `JSONDecoder` is.
 */
class APIClient(
    val base: String = DEFAULT_BASE,
    val transport: HttpTransport = UrlConnectionTransport(),
    val token: () -> String? = { null },
) {
    /**
     * Send a request and decode the answer; [Empty] takes any answer, including a 204.
     *
     * [path] is relative to [base], may carry a query, and is used as written: it must already be
     * percent-encoded. Escape anything a person typed with [pathSegment] (or, for a query value,
     * [queryValue]), and only that, so nothing is escaped twice.
     *
     * Throws [APIError] for an error answer or no connection; other transport failures ([IOException])
     * and undecodable answers (`SerializationException`) pass through.
     */
    suspend fun <R> send(method: String, path: String, response: DeserializationStrategy<R>, body: JsonElement? = null): R {
        val headers = LinkedHashMap<String, String>()
        headers["Accept"] = "application/json"
        token()?.let { headers["Authorization"] = "Bearer $it" }
        var bytes: ByteArray? = null
        if (body != null) {
            headers["Content-Type"] = "application/json"
            bytes = encodeBody(body).encodeToByteArray()
        }
        return perform(HttpRequest(method, url(path), headers, bytes, timeoutMillis = 20_000), response)
    }

    /** [send] with a typed body, encoded as Swift's `JSONEncoder` would. */
    suspend fun <B, R> send(
        method: String,
        path: String,
        body: B,
        bodySerializer: SerializationStrategy<B>,
        response: DeserializationStrategy<R>,
    ): R = send(method, path, response, json.encodeToJsonElement(bodySerializer, body))

    /** Upload raw binary data (such as a compressed JPEG avatar) and decode a JSON answer. */
    suspend fun <R> sendBinary(method: String, path: String, data: ByteArray, contentType: String, response: DeserializationStrategy<R>): R {
        val headers = LinkedHashMap<String, String>()
        headers["Accept"] = "application/json"
        headers["Content-Type"] = contentType
        token()?.let { headers["Authorization"] = "Bearer $it" }
        return perform(HttpRequest(method, url(path), headers, data, timeoutMillis = 30_000), response)
    }

    private fun url(path: String): String {
        val root = if (base.endsWith("/")) base.dropLast(1) else base
        val url = root + "/" + path.dropWhile { it == '/' }
        try {
            URI(url).toURL()
        } catch (_: URISyntaxException) {
            throw APIError(0, "bad_request", "That request could not be made.")
        } catch (_: IllegalArgumentException) {
            throw APIError(0, "bad_request", "That request could not be made.")
        } catch (_: java.net.MalformedURLException) {
            throw APIError(0, "bad_request", "That request could not be made.")
        }
        return url
    }

    private suspend fun <R> perform(request: HttpRequest, response: DeserializationStrategy<R>): R {
        val answer = try {
            transport.execute(request)
        } catch (e: IOException) {
            if (isOffline(e)) throw APIError.offline
            throw e
        }
        if (answer.status !in 200..299) {
            val envelope = runCatching { json.decodeFromString(ErrorEnvelope.serializer(), answer.body.decodeToString()) }.getOrNull()
            if (envelope != null) throw APIError(answer.status, envelope.error.code, envelope.error.message)
            throw APIError(answer.status, "http_${answer.status}", localizedStatus(answer.status))
        }
        @Suppress("UNCHECKED_CAST")
        if (response === EmptySerializer || response === Empty.serializer()) return Empty as R
        return json.decodeFromString(response, answer.body.decodeToString())
    }

    @Serializable
    internal data class ErrorEnvelope(val error: Body) {
        @Serializable
        data class Body(val code: String, val message: String)
    }

    companion object {
        const val DEFAULT_BASE = "https://api.quod.app/v1"

        /** Bodies and answers: Swift's `JSONEncoder`/`JSONDecoder` with default dates (seconds since 2001). */
        val json: Json = SwiftJson.storage

        /** A body as Swift's `APIClient.encoder` writes it: compact, sorted keys, `/` escaped. */
        fun encodeBody(body: JsonElement): String = SwiftJson.encode(json, JsonElement.serializer(), body)

        /** The transport failures URLSession reports as no connection, which Swift maps to `offline`. */
        internal fun isOffline(error: IOException): Boolean =
            error is UnknownHostException || // cannotFindHost
                error is ConnectException || // cannotConnectToHost (refused), and no route
                error is NoRouteToHostException ||
                error is SocketTimeoutException || // timedOut
                error is SocketException || // networkConnectionLost (reset, broken pipe)
                error is EOFException // the connection ended mid-answer

        /** Foundation's `HTTPURLResponse.localizedString(forStatusCode:)`. */
        internal fun localizedStatus(status: Int): String = statusText[status] ?: when (status) {
            in 100..199 -> "informational"
            in 200..299 -> "success"
            in 300..399 -> "redirected"
            in 400..499 -> "client error"
            in 500..599 -> "server error"
            else -> "server error"
        }

        private val statusText = mapOf(
            100 to "continue", 101 to "switching protocols", 200 to "no error", 201 to "created", 202 to "accepted",
            203 to "non-authoritative information", 204 to "no content", 205 to "reset content", 206 to "partial content",
            300 to "multiple choices", 301 to "moved permanently", 302 to "found", 303 to "see other", 304 to "not modified",
            305 to "use proxy", 307 to "temporarily redirected", 400 to "bad request", 401 to "unauthorized",
            402 to "payment required", 403 to "forbidden", 404 to "not found", 405 to "method not allowed",
            406 to "unacceptable", 407 to "proxy authentication required", 408 to "request timed out", 409 to "conflict",
            410 to "no longer exists", 411 to "length required", 412 to "precondition failed", 413 to "request too large",
            414 to "requested URL too long", 415 to "unsupported media type", 416 to "requested range not satisfiable",
            417 to "expectation failed", 500 to "internal server error", 501 to "unimplemented", 502 to "bad gateway",
            503 to "service unavailable", 504 to "gateway timed out", 505 to "unsupported version",
        )
    }
}

/** The body of a request that has one, for building bodies by hand (explicit `null`s). */
internal fun jsonObjectOf(vararg pairs: Pair<String, JsonElement>): JsonObject = JsonObject(linkedMapOf(*pairs))

// Percent-encoding, as Foundation's CharacterSets do it: anything outside the set goes as %XX of
// its UTF-8 bytes, in upper case.

private const val ALPHANUMERICS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

/** `.urlPathAllowed` without `/`, `?` and `#`. */
private val PATH_SEGMENT_ALLOWED = (ALPHANUMERICS + "!$&'()*+,-.:;=@_~").toSet()

/** `.urlQueryAllowed`. */
private val QUERY_ALLOWED = (ALPHANUMERICS + "!$&'()*+,-./:;=?@_~").toSet()

private val ALPHANUMERICS_ALLOWED = ALPHANUMERICS.toSet()

internal fun percentEncode(text: String, allowed: Set<Char>): String {
    val out = StringBuilder()
    for (byte in text.encodeToByteArray()) {
        val ch = (byte.toInt() and 0xFF).toChar()
        if (byte >= 0 && ch in allowed) out.append(ch) else out.append('%').append(String.format(java.util.Locale.ROOT, "%02X", byte.toInt() and 0xFF))
    }
    return out.toString()
}

/** One path segment, such as a username, percent-encoded (Swift's `String.pathSegment`). */
val String.pathSegment: String get() = percentEncode(this, PATH_SEGMENT_ALLOWED)

/** A query value with Foundation's `.urlQueryAllowed`. */
val String.queryValue: String get() = percentEncode(this, QUERY_ALLOWED)

/** Everything but ASCII letters and digits escaped: Swift's search query, `.alphanumerics`. */
internal val String.alphanumericEscaped: String get() = percentEncode(this, ALPHANUMERICS_ALLOWED)
