package app.quod.online

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.URL

/** One HTTP request as [APIClient] makes it. [url] is absolute and already percent-encoded. */
class HttpRequest(
    val method: String,
    val url: String,
    /** Header name → value, as sent. */
    val headers: Map<String, String>,
    /** Null for no body. */
    val body: ByteArray?,
    /** How long the connection may sit idle, as URLRequest's `timeoutInterval`. */
    val timeoutMillis: Int,
)

/** The status and body of an answer. Header names are lowercased. */
class HttpResponse(
    val status: Int,
    val body: ByteArray,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Where [APIClient] sends its requests: URLSession's part on iOS. [UrlConnectionTransport] in the
 * app; a stub in tests.
 *
 * An answer with any status is a [HttpResponse]. A request that gets no answer throws an
 * [IOException]; [APIClient] reads the ones that mean "no connection" (unknown host, refused,
 * timed out, connection lost) as [APIError.offline] and lets the others through.
 */
fun interface HttpTransport {
    suspend fun execute(request: HttpRequest): HttpResponse
}

/**
 * A [HttpTransport] over `java.net.HttpURLConnection`, for Android and the desktop JVM alike. Each
 * request blocks a thread of [dispatcher] (IO by default) and resumes the caller where it was.
 *
 * Android's `HttpURLConnection` takes PATCH (it is OkHttp underneath). Desktop JDKs refuse it, so
 * there the method is set by reflection, which needs `--add-opens java.base/java.net=ALL-UNNAMED`
 * (and `java.base/sun.net.www.protocol.https` for https); without that a PATCH throws the JDK's
 * [ProtocolException].
 */
class UrlConnectionTransport(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : HttpTransport {
    override suspend fun execute(request: HttpRequest): HttpResponse = withContext(dispatcher) {
        val connection = URL(request.url).openConnection() as HttpURLConnection
        try {
            setMethod(connection, request.method)
            connection.connectTimeout = request.timeoutMillis
            connection.readTimeout = request.timeoutMillis
            connection.useCaches = false
            connection.instanceFollowRedirects = true
            for ((name, value) in request.headers) connection.setRequestProperty(name, value)
            val body = request.body
            if (body != null) {
                // Buffered, not streamed (bodies are at most 256 KB): in streaming mode the JDK
                // answers a 401 with HttpRetryException and loses its error body.
                connection.doOutput = true
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            val headers = connection.headerFields.entries
                .filter { it.key != null }
                .associate { (name, values) -> name.lowercase() to values.joinToString(", ") }
            HttpResponse(status, bytes, headers)
        } finally {
            connection.disconnect()
        }
    }

    private fun setMethod(connection: HttpURLConnection, method: String) {
        try {
            connection.requestMethod = method
        } catch (refused: ProtocolException) {
            if (!forceMethod(connection, method)) throw refused
        }
    }

    /** The desktop JDK's way round its fixed method list: write the field `setRequestMethod` would. */
    private fun forceMethod(connection: HttpURLConnection, method: String): Boolean = try {
        val field = HttpURLConnection::class.java.getDeclaredField("method").apply { isAccessible = true }
        field.set(connection, method)
        // HTTPS wraps the connection that does the work in a `delegate`.
        val delegate = generateSequence<Class<*>>(connection.javaClass) { it.superclass }
            .mapNotNull { type -> type.declaredFields.firstOrNull { it.name == "delegate" } }
            .firstOrNull()
            ?.apply { isAccessible = true }
            ?.get(connection)
        if (delegate is HttpURLConnection) field.set(delegate, method)
        true
    } catch (_: Exception) {
        false
    }
}
