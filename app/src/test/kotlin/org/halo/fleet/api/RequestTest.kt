package org.halo.fleet.api

import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.math.BigInteger
import java.util.Collections

class RequestTest {

    private val session = Session(
        (ServerAddress.parse("https://fleet.example.com/api") as ServerAddress.Parsed.Valid).address,
        "0123456789abcdef0123456789abcdef",
    )
    private val sent: MutableList<Request> = Collections.synchronizedList(mutableListOf())
    private val rejected = mutableListOf<Session>()

    private fun api(respond: (Request) -> Response) = FleetApi(
        lazyOf(
            OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain -> respond(chain.request().also { sent += it }) })
                .build(),
        ),
        onTokenRejected = { rejected += it },
    )

    private fun Request.reply(code: Int, body: String = "", revision: String? = null) = Response.Builder()
        .request(this)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("")
        .apply { if (revision != null) header("Read-Revision", revision) }
        .body(body.toResponseBody("application/json".toMediaType()))
        .build()

    private suspend fun failure(block: suspend () -> Unit): ApiError =
        runCatching { block() }.exceptionOrNull() as ApiError

    private fun ApiError.summary() = listOf(status, code, message)

    private fun Request.text() = Buffer().also { body!!.writeTo(it) }.readUtf8()

    @Test
    fun `a poster reads only an authenticated range and learns the full length`() = runTest {
        val api = api { it.reply(206, "abc").newBuilder().header("Content-Range", "bytes 7-9/10").build() }
        val part = api.videoRange(session, "72", 7, 128)
        assertEquals("Bearer ${session.token}", sent.single().header("Authorization"))
        assertEquals("/api/blobs/72", sent.single().url.encodedPath)
        assertEquals("bytes=7-134", sent.single().header("Range"))
        assertEquals(10L, part.total)
        assertEquals("abc", part.bytes.decodeToString())
    }

    @Test
    fun `a poster refuses a full response or a different range`() = runTest {
        for (status in listOf(200, 206)) {
            val api = api { it.reply(status, "abc").newBuilder().header("Content-Range", "bytes 0-2/10").build() }
            assertTrue(runCatching { api.videoRange(session, "72", 4, 3) }.exceptionOrNull() is IOException)
        }
    }

    @Test
    fun `saving a clip streams the authenticated blob into the chosen file`() = runTest {
        val bytes = java.io.ByteArrayOutputStream()
        api { it.reply(200, "abc") }.saveBlob(session, "72", bytes)
        assertEquals("Bearer ${session.token}", sent.single().header("Authorization"))
        assertEquals("/api/blobs/72", sent.single().url.encodedPath)
        assertEquals("abc", bytes.toString())
    }

    @Test
    fun `reads JSON with its revision`() = runTest {
        val response = api { it.reply(200, """{"agents":[]}""", revision = "123456789012345678901234567890123456789") }
            .request(session, "/agents?inbox=unsettled&limit=100")

        assertEquals(buildJsonObject { put("agents", JsonArray(emptyList())) }, response.data)
        assertEquals("123456789012345678901234567890123456789", response.revision)
        val request = sent.single()
        assertEquals("https://fleet.example.com/api/agents?inbox=unsettled&limit=100", request.url.toString())
        assertEquals("Bearer ${session.token}", request.header("Authorization"))
        assertEquals("application/json", request.header("Accept"))
    }

    @Test
    fun `reads an empty body as no data`() = runTest {
        assertEquals(ApiResponse(null, null), api { it.reply(201) }.request(session, "/agents", "POST"))
        assertEquals(0L, sent.single().body!!.contentLength())
    }

    @Test
    fun `sends preconditions and the idempotency key`() = runTest {
        val api = api { it.reply(200, "{}") }
        api.request(session, "/roles/helper", "PUT", buildJsonObject { put("title", "Helper") }, key = "k", version = "7")
        api.request(session, "/roles/new", "PUT", JsonPrimitive(1), create = true)

        val (update, create) = sent
        assertEquals("k", update.header("Idempotency-Key"))
        assertEquals("\"7\"", update.header("If-Match"))
        assertNull(update.header("If-None-Match"))
        assertEquals("application/json", update.body!!.contentType().toString())
        assertEquals("""{"title":"Helper"}""", update.text())
        assertEquals("*", create.header("If-None-Match"))
        assertNull(create.header("If-Match"))
    }

    @Test
    fun `keeps Fleet's error or falls back to the status`() = runTest {
        val conflict = """{"error":{"code":"version_conflict","message":"The role changed"}}"""
        val error = failure { api { it.reply(409, conflict) }.request(session, "/roles/x") }
        assertEquals(listOf(409, "version_conflict", "The role changed"), error.summary())

        val bare = failure { api { it.reply(502, "Bad gateway") }.request(session, "/roles") }
        assertEquals(listOf(502, null, "Request failed (502)."), bare.summary())
    }

    @Test
    fun `signs out only when Fleet requires signing in again`() = runTest {
        val other = """{"error":{"code":"authorization_required","message":"Connect the account"}}"""
        failure { api { it.reply(401, other) }.request(session, "/connections") }
        assertEquals(emptyList<Session>(), rejected)

        val expired = """{"error":{"code":"sign_in_required","message":"A valid admin token is required"}}"""
        failure { api { it.reply(401, expired) }.request(session, "/agents") }
        assertEquals(listOf(session), rejected)
    }

    @Test
    fun `retries a failed write with the same key and payload`() = runTest {
        var attempts = 0
        val api = api { if (++attempts == 1) throw IOException("Connection lost") else it.reply(201) }
        val operation = prepareWrite("/agents", buildJsonObject { put("id", "42") })

        api.write(session, operation)

        assertEquals(2, sent.size)
        assertEquals(sent[0].header("Idempotency-Key"), sent[1].header("Idempotency-Key"))
        assertEquals(operation.key, sent[0].header("Idempotency-Key"))
        assertEquals(sent[0].text(), sent[1].text())
        assertEquals(400L, currentTime)
    }

    @Test
    fun `gives up on a server error after three attempts`() = runTest {
        val error = failure { api { it.reply(503) }.write(session, prepareWrite("/agents", JsonPrimitive(1))) }

        assertEquals(503, error.status)
        assertEquals(3, sent.size)
        assertEquals(1, sent.map { it.header("Idempotency-Key") }.distinct().size)
        assertEquals(400L + 800L, currentTime)
    }

    @Test
    fun `does not retry a write Fleet refused`() = runTest {
        val error = failure { api { it.reply(409) }.write(session, prepareWrite("/agents", JsonPrimitive(1), create = true)) }

        assertEquals(409, error.status)
        assertEquals(1, sent.size)
    }

    @Test
    fun `reads time out after 15 s and each write attempt after 20 s`() = runTest {
        val timeouts = mutableListOf<Long>()
        val api = FleetApi(
            lazyOf(
                OkHttpClient.Builder()
                    .addInterceptor(Interceptor { chain -> chain.request().reply(200).also { timeouts += chain.call().timeout().timeoutNanos() } })
                    .build(),
            ),
        )
        api.request(session, "/roles")
        api.write(session, prepareWrite("/agents", JsonPrimitive(1)))

        assertEquals(listOf(15_000_000_000L, 20_000_000_000L), timeouts)
    }

    @Test
    fun `each upload request times out after 30 s`() = runTest {
        val timeouts = mutableListOf<Pair<String, Long>>()
        val api = FleetApi(
            lazyOf(
                OkHttpClient.Builder()
                    .addInterceptor(
                        Interceptor { chain ->
                            val request = chain.request()
                            timeouts += "${request.method} ${request.url.encodedPath}" to chain.call().timeout().timeoutNanos()
                            when {
                                request.method == "HEAD" -> request.reply(200).newBuilder().header("Upload-Offset", "0").build()
                                request.method == "PATCH" -> request.reply(204).newBuilder().header("Upload-Offset", "4").build()
                                request.url.encodedPath.endsWith("/complete") -> request.reply(200, """{"blob_id": "9"}""")
                                else -> request.reply(201)
                            }
                        },
                    )
                    .build(),
            ),
        )
        val file = AttachmentFile("image.png", "image/png", 4) { ByteArray(4).inputStream() }

        assertEquals("9", api.upload(session, AttachmentUpload(file, "5")))

        assertEquals(listOf("POST /api/uploads", "HEAD /api/uploads/5", "PATCH /api/uploads/5", "POST /api/uploads/5/complete"), timeouts.map { it.first })
        assertTrue(timeouts.all { it.second == 30_000_000_000L })
    }

    @Test
    fun `makes 128-bit decimal IDs`() {
        val ids = List(100) { newId() }
        assertTrue(ids.all { it.matches(Regex("[0-9]+")) && BigInteger(it).bitLength() <= 128 })
        assertEquals(100, ids.distinct().size)
    }
}
