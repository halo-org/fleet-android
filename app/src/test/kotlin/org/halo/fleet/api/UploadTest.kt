package org.halo.fleet.api

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.halo.fleet.session.Session
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import kotlin.concurrent.thread

/**
 * Resumable uploads against a local server that keeps what it accepted, as
 * Fleet does. Ported from Fleet Web's `uploads.test.mjs`.
 */
class UploadTest {

    @Test
    fun `only audio and video can be larger than the image limit`() {
        val size = AttachmentLimits.MAX_TOTAL_BYTES
        assertNull(AttachmentLimits.problem("video/mp4", size))
        assertNull(AttachmentLimits.problem("audio/mp4", size))
        assertTrue(AttachmentLimits.problem("image/png", size) != null)
        assertTrue(AttachmentLimits.problem("audio/wav", size + 1) != null)
        assertTrue(AttachmentLimits.problem("audio/ogg", 10) != null)
    }

    private val server = TestServer()
    private val session = Session(server.address, "0123456789abcdef0123456789abcdef")
    private val api = FleetApi(lazyOf(OkHttpClient()))

    /** An upload store that answers like Fleet, with [override] answering first where it wants to. */
    private inner class Uploads(private val size: Long, val override: (TestServer.Exchange, Uploads) -> Boolean = { _, _ -> false }) {
        var stored = 0L
        val creates: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val chunks: MutableList<Pair<Long, Int>> = Collections.synchronizedList(mutableListOf())
        val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
        var completions = 0

        @Volatile
        private var running = true

        private val worker = thread(isDaemon = true) {
            while (running) {
                val exchange = server.poll(50) ?: continue
                requests += "${exchange.method} ${exchange.path}"
                if (!override(exchange, this)) answer(exchange)
            }
        }

        fun answer(exchange: TestServer.Exchange) {
            when {
                exchange.method == "POST" && exchange.path == "/uploads" -> {
                    creates += exchange.body().decodeToString()
                    exchange.respond(201, "{}")
                }
                exchange.method == "HEAD" -> exchange.respond(200, headers = mapOf("Upload-Offset" to "$stored", "Upload-Length" to "$size"))
                exchange.method == "PATCH" -> {
                    val offset = exchange.headers["upload-offset"]!!.toLong()
                    val body = exchange.body()
                    if (offset != stored) return exchange.respond(409, """{"error":{"code":"conflict","message":"Offset mismatch."}}""")
                    assertEquals("application/offset+octet-stream", exchange.headers["content-type"])
                    chunks += offset to body.size
                    stored += body.size
                    exchange.respond(204, headers = mapOf("Upload-Offset" to "$stored"))
                }
                exchange.method == "POST" -> {
                    exchange.body()
                    completions++
                    assertEquals(size, stored)
                    exchange.respond(200, """{"blob_id":"456"}""")
                }
                exchange.method == "DELETE" -> exchange.respond(204)
                else -> exchange.respond(405)
            }
        }

        fun stop() {
            running = false
            worker.join()
        }
    }

    private fun file(size: Long, type: String = "image/png") = AttachmentFile("image.png", type, size) { ByteArray(size.toInt()) { it.toByte() }.inputStream() }

    @After
    fun close() = server.close()

    @Test
    fun `Markdown references fetch only the authenticated blob path`() = runBlocking {
        val id = requireNotNull(blobReference("fleet://blob/123"))
        val request = async(Dispatchers.IO) { api.blob(session, id) }
        val exchange = server.take()
        exchange.respond(200, "bytes", "application/octet-stream")
        assertEquals("/blobs/123", exchange.path)
        assertEquals("Bearer ${session.token}", exchange.headers["authorization"])
        assertEquals("bytes", request.await().decodeToString())
    }

    @Test
    fun `resumes from the committed offset after a lost chunk acknowledgement`() = runBlocking {
        val size = 1024L * 1024 + 7
        var lost = false
        val uploads = Uploads(size) { exchange, uploads ->
            if (exchange.method != "PATCH" || lost) return@Uploads false
            // The chunk arrives, and the answer is lost on the way back.
            lost = true
            val body = exchange.body()
            uploads.chunks += exchange.headers["upload-offset"]!!.toLong() to body.size
            uploads.stored += body.size
            exchange.end()
            true
        }

        val blob = api.upload(session, AttachmentUpload(file(size), "123"))
        uploads.stop()

        assertEquals("456", blob)
        assertEquals(listOf(0L to 1024 * 1024, 1024L * 1024 to 7), uploads.chunks)
        assertEquals(2, uploads.creates.size)
        assertEquals(uploads.creates[0], uploads.creates[1])
        assertEquals("""{"id":"123","media_type":"image/png","size":1048583}""", uploads.creates[0])
    }

    @Test
    fun `retries an ambiguous completion without uploading the bytes again`() = runBlocking {
        var dropped = false
        val uploads = Uploads(7) { exchange, _ ->
            if (exchange.method != "POST" || !exchange.path.endsWith("/complete") || dropped) return@Uploads false
            dropped = true
            exchange.body()
            exchange.end()
            true
        }

        assertEquals("456", api.upload(session, AttachmentUpload(file(7), "1")))
        uploads.stop()
        assertEquals(1, uploads.chunks.size)
        assertEquals(1, uploads.completions)
        assertEquals(2, uploads.requests.count { it == "POST /uploads/1/complete" })
    }

    @Test
    fun `permanent validation failures are not retried`() = runBlocking {
        val uploads = Uploads(7) { exchange, _ ->
            exchange.body()
            exchange.respond(422, """{"error":{"code":"invalid","message":"Invalid image"}}""")
            true
        }
        val error = runCatching { api.upload(session, AttachmentUpload(file(7), "1")) }.exceptionOrNull()
        uploads.stop()
        assertEquals("Invalid image", error?.message)
        assertEquals(1, uploads.requests.size)
    }

    @Test
    fun `cancellation stops retries and discarding the upload deletes it`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val uploads = Uploads(7) { exchange, _ ->
            if (exchange.method != "POST") return@Uploads false
            exchange.body()
            started.complete(Unit)
            // Never answers, until the client gives up.
            exchange.awaitClientClose(5000)
            true
        }
        val upload = AttachmentUpload(file(7), "1")
        val running = async { api.upload(session, upload) }
        started.await()
        running.cancel()
        runCatching { running.await() }
        api.discardUpload(session, upload.id)
        uploads.stop()
        assertEquals(listOf("POST /uploads", "DELETE /uploads/1"), uploads.requests)
    }

    @Test
    fun `an invalid upload offset fails after every attempt`() = runBlocking {
        val uploads = Uploads(7) { exchange, _ ->
            if (exchange.method != "HEAD") return@Uploads false
            exchange.respond(200, headers = mapOf("Upload-Offset" to "12"))
            true
        }
        val error = runCatching { api.upload(session, AttachmentUpload(file(7), "1")) }.exceptionOrNull()
        uploads.stop()
        assertEquals("The server returned an invalid upload offset.", error?.message)
        assertEquals(3, uploads.creates.size)
    }

    @Test
    fun `a chunk that is not fully accepted fails the upload`() = runBlocking {
        val uploads = Uploads(7) { exchange, _ ->
            if (exchange.method != "PATCH") return@Uploads false
            exchange.body()
            exchange.respond(204, headers = mapOf("Upload-Offset" to "3"))
            true
        }
        val error = runCatching { api.upload(session, AttachmentUpload(file(7), "1")) }.exceptionOrNull()
        uploads.stop()
        assertEquals("The server did not accept the complete chunk.", error?.message)
    }

    @Test
    fun `a completion without a valid blob ID fails the upload`() = runBlocking {
        val uploads = Uploads(7) { exchange, uploads ->
            if (exchange.method != "POST" || !exchange.path.endsWith("/complete")) return@Uploads false
            exchange.body()
            exchange.respond(200, """{"blob_id":"https://example.com/cat.png"}""")
            true
        }
        val error = runCatching { api.upload(session, AttachmentUpload(file(7), "1")) }.exceptionOrNull()
        uploads.stop()
        assertEquals("Invalid attachment reference.", error?.message)
    }

    @Test
    fun `invalid sizes and image types are refused before uploading`() {
        assertEquals("Images must be between 1 byte and 10 MiB.", AttachmentLimits.problem("image/png", 0))
        assertEquals("Images must be between 1 byte and 10 MiB.", AttachmentLimits.problem("image/png", AttachmentLimits.MAX_BYTES + 1))
        assertEquals("Attach a PNG, JPEG, GIF, WebP, WAV, MP3, M4A or MP4 file.", AttachmentLimits.problem("image/svg+xml", 7))
        assertEquals("Attach a PNG, JPEG, GIF, WebP, WAV, MP3, M4A or MP4 file.", AttachmentLimits.problem(null, 7))
        assertNull(AttachmentLimits.problem("image/webp", AttachmentLimits.MAX_BYTES))
        assertTrue(isBlobId("123"))
        assertTrue(!isBlobId("https://example.com/image.png") && !isBlobId("1".repeat(40)) && !isBlobId(""))
    }
}
