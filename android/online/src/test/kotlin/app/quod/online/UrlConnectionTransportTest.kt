package app.quod.online

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket

/** [UrlConnectionTransport] over real sockets, against the JDK's own HTTP server on loopback. */
class UrlConnectionTransportTest {
    private class Seen(val method: String, val path: String, val query: String?, val headers: Map<String, String?>, val body: ByteArray)

    private val seen = ArrayList<Seen>()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange ->
            val body = exchange.requestBody.readBytes()
            synchronized(seen) {
                seen.add(Seen(
                    exchange.requestMethod, exchange.requestURI.rawPath, exchange.requestURI.rawQuery,
                    listOf("Authorization", "Content-Type", "Accept").associateWith { exchange.requestHeaders.getFirst(it) }, body,
                ))
            }
            val (status, reply) = when (exchange.requestURI.rawPath) {
                "/v1/empty" -> 204 to ByteArray(0)
                "/v1/missing" -> 404 to """{"error":{"code":"not_found","message":"Not found."}}""".encodeToByteArray()
                "/v1/denied" -> 401 to """{"error":{"code":"invalid_credentials","message":"Wrong username or password."}}""".encodeToByteArray()
                "/v1/slow" -> {
                    Thread.sleep(1_500)
                    200 to "{}".encodeToByteArray()
                }
                else -> 200 to """{"echo":${body.size}}""".encodeToByteArray()
            }
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, if (reply.isEmpty()) -1 else reply.size.toLong())
            if (reply.isNotEmpty()) exchange.responseBody.use { it.write(reply) } else exchange.close()
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}/v1"

    @After fun stop() = server.stop(0)

    private fun client(token: String? = "tok") = APIClient(base, UrlConnectionTransport(), token = { token })

    @Test fun everyMethodTheClientUsesGoesOutAsWritten() = runBlocking {
        val client = client()
        for (method in listOf("GET", "POST", "PUT", "PATCH", "DELETE")) {
            val body = if (method == "GET") null else json("""{"a":"b/c"}""")
            client.send(method, "things/a%20b?x=1", Empty.serializer(), body)
        }
        assertEquals(listOf("GET", "POST", "PUT", "PATCH", "DELETE"), seen.map { it.method })
        assertEquals(setOf("/v1/things/a%20b"), seen.map { it.path }.toSet())
        assertEquals(setOf("x=1"), seen.map { it.query }.toSet())
        assertEquals(setOf("Bearer tok"), seen.map { it.headers["Authorization"] }.toSet())
        assertEquals(setOf("application/json"), seen.map { it.headers["Accept"] }.toSet())
        assertNull("A GET has no body and says none", seen[0].headers["Content-Type"])
        for (request in seen.drop(1)) {
            assertEquals(request.method, "application/json", request.headers["Content-Type"])
            assertEquals(request.method, """{"a":"b\/c"}""", request.body.decodeToString())
        }
    }

    @Test fun binaryUploadsGoAsBytes() = runBlocking {
        val bytes = ByteArray(300) { (it * 7).toByte() }
        client().sendBinary("PUT", "me/avatar", bytes, "image/jpeg", Empty.serializer())
        assertEquals("image/jpeg", seen.single().headers["Content-Type"])
        assertArrayEquals(bytes, seen.single().body)
    }

    @Test fun noContentAndErrorBodiesAreRead() = runBlocking {
        assertEquals(Empty, client().send("POST", "empty", Empty.serializer()))
        assertEquals(APIError(404, "not_found", "Not found."), thrown<APIError> { client().send("GET", "missing", Empty.serializer()) })
    }

    /** A wrong password answers a POST with 401: its error body must still be read (the JDK drops it in streaming mode). */
    @Test fun aRefusedPostKeepsItsErrorBody() = runBlocking {
        val error = thrown<APIError> { client(token = null).send("POST", "denied", Empty.serializer(), json("""{"username":"ada","password":"x"}""")) }
        assertEquals(APIError(401, "invalid_credentials", "Wrong username or password."), error)
    }

    @Test fun nobodyListeningIsOffline() = runBlocking {
        val port = ServerSocket(0, 0, InetAddress.getLoopbackAddress()).use { it.localPort }
        val closed = APIClient("http://127.0.0.1:$port/v1", UrlConnectionTransport())
        assertEquals(APIError.offline, thrown<APIError> { closed.send("GET", "health", Empty.serializer()) })
    }

    @Test fun anUnknownHostIsOffline() = runBlocking {
        val nowhere = APIClient("http://quod-test.invalid/v1", UrlConnectionTransport())
        assertEquals(APIError.offline, thrown<APIError> { nowhere.send("GET", "health", Empty.serializer()) })
    }

    @Test fun aTimeoutIsOffline() = runBlocking {
        val transport = UrlConnectionTransport()
        val error = thrown<java.io.IOException> {
            transport.execute(HttpRequest("GET", "$base/slow", emptyMap(), null, timeoutMillis = 200))
        }
        assertEquals(true, APIClient.isOffline(error))
    }
}
