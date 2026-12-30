package org.halo.fleet.api

import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import java.io.IOException
import java.io.OutputStream
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The outcome of checking a server address and admin token with Fleet. */
sealed interface SignInCheck {
    data object Accepted : SignInCheck

    sealed interface Failure : SignInCheck

    data object TokenRejected : Failure

    /** The address answered, but not as a Fleet API. */
    data object NotFleet : Failure

    data class Redirected(val location: String?) : Failure

    data class Unreachable(val reason: Reason) : Failure {
        enum class Reason { UnknownHost, Refused, TimedOut, UntrustedCertificate, Insecure, Other }
    }

    data class ServerError(val status: Int, val message: String?) : Failure
}

/**
 * Talks to a Fleet server. The client is created on first use, off the main
 * thread, since setting up TLS reads the system's certificates.
 *
 * When Fleet answers 401 with `sign_in_required`, [onTokenRejected] hears
 * which session it was. Each emission of [reconnects], such as the device
 * regaining network, makes open subscriptions reconnect at once.
 */
class FleetApi(
    client: Lazy<OkHttpClient>,
    private val onTokenRejected: suspend (Session) -> Unit = {},
    private val reconnects: Flow<Unit> = emptyFlow(),
    private val idleTimeout: Duration = 45.seconds,
) {

    private val client by client

    // Requests are limited by a timeout for the whole call instead.
    private val requestClient by lazy {
        this.client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).writeTimeout(0, TimeUnit.MILLISECONDS).build()
    }

    // Only a failed transport is retryable when polling. Tell OkHttp not to follow up
    // on 408 or 503 immediately, so Fleet's actual error reaches the sign-in card.
    private val pollClient by lazy {
        requestClient.newBuilder().addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (response.code == 408 || response.code == 503) {
                response.newBuilder().header("Retry-After", "1").build()
            } else response
        }.build()
    }

    // Every chunk, heartbeats included, restarts the read timeout.
    private val streamClient by lazy {
        this.client.newBuilder().readTimeout(idleTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS).build()
    }

    /** Asks for the role list, which needs the token and is cheap to answer. */
    suspend fun checkSignIn(server: ServerAddress, token: String): SignInCheck = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(server.endpoint("/roles"))
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .build()
        val response = try {
            client.newCall(request).await()
        } catch (e: IOException) {
            return@withContext SignInCheck.Unreachable(reason(e))
        }
        response.use(::signInCheck)
    }

    /**
     * Sends one request. [path] is below the server address, as Fleet Web
     * writes it, such as `/agents?limit=100`. [version] sends `If-Match` and
     * [create] sends `If-None-Match: *`. [headers] are added as they are.
     *
     * @throws ApiError when Fleet answers with an error status.
     * @throws IOException when there is no answer, which does not mean that
     *   Fleet did not act on the request.
     */
    suspend fun request(
        session: Session,
        path: String,
        method: String = "GET",
        body: JsonElement? = null,
        key: String? = null,
        version: String? = null,
        create: Boolean = false,
        timeout: Duration = READ_TIMEOUT,
        headers: Map<String, String> = emptyMap(),
    ): ApiResponse = send(session, path, method, requestBody(method, body), key, version, create, timeout, headers)

    private suspend fun send(
        session: Session,
        path: String,
        method: String,
        body: RequestBody?,
        key: String?,
        version: String?,
        create: Boolean,
        timeout: Duration,
        headers: Map<String, String> = emptyMap(),
    ): ApiResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(session.server.endpoint(path))
            .header("Authorization", "Bearer ${session.token}")
            .header("Accept", "application/json")
            .apply {
                if (key != null) header("Idempotency-Key", key)
                if (version != null) header("If-Match", "\"$version\"")
                if (create) header("If-None-Match", "*")
                headers.forEach { (name, value) -> header(name, value) }
            }
            .method(method, if (method == "POST" && key == null && body != null) OneShot(body) else body)
            .build()
        val poll = method == "GET" && path.startsWith("/connections/") && "/authorizations/" in path
        val call = (if (poll) pollClient else requestClient).newCall(request)
        call.timeout().timeout(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        call.await().use { response ->
            val text = try {
                call.cancelWith { response.body.string() }
            } catch (e: IOException) {
                ensureActive()
                // Even without its detail body, an error response is an answer from Fleet.
                if (!poll || response.isSuccessful) throw e
                ""
            }
            if (!response.isSuccessful) throw apiError(session, response.code, text)
            ApiResponse(text.ifEmpty { null }?.let(json::parseToJsonElement), response.header("Read-Revision"))
        }
    }

    /**
     * Reads the bytes of the blob [id], such as an image. Fleet limits
     * images to 10 MiB, so anything larger is refused rather than held.
     *
     * @throws ApiError when Fleet answers with an error status.
     * @throws IOException when there is no answer or the blob is too large.
     */
    suspend fun blob(session: Session, id: String): ByteArray {
        require(isBlobId(id))
        return download(session, "/blobs/$id").bytes
    }

    /** Reads media on demand through the same no-redirect HTTP client as other API calls. */
    @androidx.annotation.OptIn(UnstableApi::class)
    fun mediaSource(session: Session, id: String): MediaSource {
        require(isBlobId(id))
        val url = session.server.endpoint("/blobs/$id")
        val http = OkHttpDataSource.Factory { request ->
            require(request.url == url)
            client.newCall(request.newBuilder().header("Authorization", "Bearer ${session.token}").build())
        }
        return ProgressiveMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(url.toString()))
    }

    /** One bounded read for a video thumbnail. Never fall back to downloading the entire clip. */
    internal suspend fun videoRange(session: Session, id: String, start: Long, length: Int): VideoRange = withContext(Dispatchers.IO) {
        require(isBlobId(id))
        val end = start + length - 1
        val request = Request.Builder()
            .url(session.server.endpoint("/blobs/$id"))
            .header("Authorization", "Bearer ${session.token}")
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=$start-$end")
            .build()
        val call = client.newCall(request)
        call.await().use { response ->
            val range = response.header("Content-Range")
            val total = range?.substringAfter('/')?.toLongOrNull() ?: 0L
            val last = minOf(end, total - 1)
            if (response.code != 206 || total !in 1..AttachmentLimits.MAX_TOTAL_BYTES || last < start ||
                range != "bytes $start-$last/$total"
            ) throw IOException("Invalid video range")
            call.cancelWith { VideoRange(total, response.body.source().readByteArray(last - start + 1)) }
        }
    }

    /** Saves the original without holding the whole file in memory. */
    suspend fun saveBlob(session: Session, id: String, output: OutputStream) = withContext(Dispatchers.IO) {
        require(isBlobId(id))
        val request = Request.Builder()
            .url(session.server.endpoint("/blobs/$id"))
            .header("Authorization", "Bearer ${session.token}")
            .build()
        // As with live reads, time out a stalled connection, not a long transfer.
        val call = streamClient.newCall(request)
        call.await().use { response ->
            call.cancelWith {
                if (!response.isSuccessful) throw apiError(session, response.code, response.body.string())
                val length = response.body.contentLength()
                if (length !in 1..AttachmentLimits.MAX_TOTAL_BYTES) throw IOException("Invalid file size")
                response.body.source().let { source ->
                    val buffer = ByteArray(64 * 1024)
                    var remaining = length
                    while (remaining > 0) {
                        val read = source.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                        if (read <= 0) throw IOException("Incomplete file")
                        output.write(buffer, 0, read)
                        remaining -= read
                    }
                }
            }
        }
    }

    /**
     * Reads the bytes at [path], such as a skill's file, with the `ETag`
     * they were read at. Anything over 10 MiB is refused rather than held.
     *
     * @throws ApiError when Fleet answers with an error status.
     * @throws IOException when there is no answer or the file is too large.
     */
    suspend fun download(session: Session, path: String): Download = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(session.server.endpoint(path))
            .header("Authorization", "Bearer ${session.token}")
            .build()
        val call = requestClient.newCall(request)
        call.timeout().timeout(BLOB_TIMEOUT.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        call.await().use { response ->
            call.cancelWith {
                if (!response.isSuccessful) throw apiError(session, response.code, response.body.string())
                val length = response.body.contentLength()
                if (length > MAX_BLOB_BYTES) throw IOException("The file is too large")
                val source = response.body.source()
                if (source.request(MAX_BLOB_BYTES + 1)) throw IOException("The file is too large")
                Download(source.readByteArray(), response.header("ETag"))
            }
        }
    }

    /**
     * Sends one request of an upload, which carries raw bytes rather than
     * JSON, and returns the response's headers. An error status without a
     * message from Fleet reads “Upload failed (<status>).”.
     *
     * @throws ApiError when Fleet answers with an error status.
     * @throws IOException when there is no answer.
     */
    suspend fun transfer(
        session: Session,
        path: String,
        method: String,
        body: RequestBody? = null,
        headers: Map<String, String> = emptyMap(),
        timeout: Duration,
    ): Headers = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(session.server.endpoint(path))
            .header("Authorization", "Bearer ${session.token}")
            .header("Accept", "application/json")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .method(method, body)
            .build()
        val call = requestClient.newCall(request)
        call.timeout().timeout(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        call.await().use { response ->
            val text = call.cancelWith { response.body.string() }
            if (!response.isSuccessful) throw apiError(session, response.code, text, fallback = "Upload failed")
            response.headers
        }
    }

    /**
     * Sends a prepared write, retrying a failure that may be temporary. Every
     * attempt repeats the operation exactly, so Fleet applies it at most once.
     */
    suspend fun write(session: Session, operation: WriteOperation): ApiResponse = retrying {
        with(operation) { request(session, path, method, body, key, version, create, WRITE_TIMEOUT) }
    }

    /** Sends a prepared write of a file's bytes, retrying as [write] does. */
    suspend fun write(session: Session, operation: FileWrite): ApiResponse = retrying {
        with(operation) {
            val body = content?.toRequestBody(OCTET_STREAM) ?: requestBody(method, null)
            send(session, path, method, body, key, version, create, WRITE_TIMEOUT)
        }
    }

    private suspend fun retrying(attempt: suspend () -> ApiResponse): ApiResponse {
        var count = 0
        while (true) {
            try {
                return attempt()
            } catch (e: ApiError) {
                if (count == LAST_WRITE_ATTEMPT || e.status < 500) throw e
            } catch (e: IOException) {
                if (count == LAST_WRITE_ATTEMPT) throw e
            }
            delay(WRITE_RETRY_DELAY * (1 shl count))
            count++
        }
    }

    /**
     * Follows an event stream, reconnecting until the collector stops or Fleet
     * resets it. Each reconnection resumes after the last event with an ID,
     * starting from [after].
     */
    fun subscribe(session: Session, path: String, after: String?): Flow<SubscriptionUpdate> = channelFlow {
        val interruptions = Channel<Unit>(Channel.CONFLATED)
        val listener = launch { reconnects.collect { interruptions.trySend(Unit) } }
        var lastEventId = after
        var wait = FIRST_RETRY_DELAY
        while (true) {
            interruptions.tryReceive()
            send(SubscriptionUpdate.Status(SubscriptionStatus.Connecting))
            val ending = interruptions.unlessReceived {
                stream(
                    session,
                    path,
                    lastEventId,
                    onLive = {
                        wait = FIRST_RETRY_DELAY
                        send(SubscriptionUpdate.Status(SubscriptionStatus.Live))
                    },
                    onEvent = { event ->
                        send(event)
                        if (event.id != null) lastEventId = event.id
                    },
                )
            }
            if (ending is Ending.Reset) send(SubscriptionUpdate.Reset(ending.status))
            if (ending is Ending.Reset || ending == Ending.Stopped) break
            send(SubscriptionUpdate.Status(SubscriptionStatus.Offline))
            if (ending == null) continue
            interruptions.unlessReceived { delay(wait) } ?: continue
            wait = (wait * 2).coerceAtMost(MAX_RETRY_DELAY)
        }
        listener.cancel()
    }

    private suspend fun stream(
        session: Session,
        path: String,
        lastEventId: String?,
        onLive: suspend () -> Unit,
        onEvent: suspend (ServerSentEvent) -> Unit,
    ): Ending = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(session.server.endpoint(path))
            .header("Authorization", "Bearer ${session.token}")
            .header("Accept", "text/event-stream")
            .apply { if (lastEventId != null) header("Last-Event-ID", lastEventId) }
            .build()
        val call = streamClient.newCall(request)
        try {
            call.await().use { response ->
                call.cancelWith {
                    val type = response.body.contentType()
                    when {
                        response.code == 401 -> {
                            apiError(session, response.code, response.body.string())
                            Ending.Stopped
                        }
                        response.code in RESET_STATUSES -> Ending.Reset(response.code)
                        !response.isSuccessful || type?.type != "text" || type.subtype != "event-stream" ->
                            Ending.Dropped
                        else -> {
                            onLive()
                            readEvents(response.body.source(), onEvent)
                            Ending.Dropped
                        }
                    }
                }
            }
        } catch (_: IOException) {
            Ending.Dropped
        }
    }

    /** Reads events until the stream ends, decoding only whole lines so no character is split. */
    private suspend fun readEvents(source: BufferedSource, onEvent: suspend (ServerSentEvent) -> Unit) {
        val events = ArrayList<ServerSentEvent>()
        val parser = ServerSentEventParser(events::add)
        val pending = Buffer()
        while (source.read(pending, CHUNK_BYTES) != -1L) {
            val end = pending.lastLineBreak()
            if (end >= 0) parser.push(pending.readUtf8(end + 1))
            events.forEach { onEvent(it) }
            events.clear()
        }
        parser.push(pending.readUtf8(), final = true)
        events.forEach { onEvent(it) }
    }

    private fun Buffer.lastLineBreak(): Long {
        var index = -1L
        while (true) {
            val next = indexOfElement(LINE_BREAKS, index + 1)
            if (next < 0) return index
            index = next
        }
    }

    /** Runs [block] unless something arrives first, in which case it is cancelled and the result is null. */
    private suspend fun <T> ReceiveChannel<Unit>.unlessReceived(block: suspend () -> T): T? = coroutineScope {
        val work = async { block() }
        select {
            work.onAwait { it }
            onReceive {
                work.cancel()
                null
            }
        }
    }

    private suspend fun apiError(session: Session, status: Int, body: String, fallback: String = "Request failed"): ApiError {
        val detail = try {
            json.decodeFromString<ErrorBody>(body).error
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        if (status == 401 && detail?.code == SIGN_IN_REQUIRED) onTokenRejected(session)
        val message = detail?.message?.takeIf(String::isNotEmpty) ?: "$fallback ($status)."
        return ApiError(status, detail?.code, message)
    }

    // OkHttp can otherwise replay a POST, e.g. an OAuth callback after a 408.
    private class OneShot(private val body: RequestBody) : RequestBody() {
        override fun isOneShot() = true
        override fun contentType() = body.contentType()
        override fun contentLength() = body.contentLength()
        override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
    }

    private fun requestBody(method: String, body: JsonElement?): RequestBody? = when {
        body != null -> json.encodeToString(JsonElement.serializer(), body).encodeToByteArray().toRequestBody(JSON)
        method in METHODS_WITH_BODY -> ByteArray(0).toRequestBody()
        else -> null
    }

    private sealed interface Ending {
        /** The connection failed or ended, and is worth retrying. */
        data object Dropped : Ending

        /** The token was rejected. */
        data object Stopped : Ending

        data class Reset(val status: Int) : Ending
    }

    private fun signInCheck(response: Response): SignInCheck = when {
        response.code == 401 -> SignInCheck.TokenRejected
        response.isRedirect -> SignInCheck.Redirected(response.header("Location"))
        response.code == 404 -> SignInCheck.NotFleet
        response.isSuccessful ->
            if (response.body.contentType()?.subtype == "json") SignInCheck.Accepted else SignInCheck.NotFleet
        else -> SignInCheck.ServerError(response.code, errorMessage(response))
    }

    private fun errorMessage(response: Response): String? = try {
        json.decodeFromString<ErrorBody>(response.peekBody(MAX_ERROR_BYTES).string()).error.message
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun reason(e: IOException): SignInCheck.Unreachable.Reason = when (e) {
        is UnknownHostException -> SignInCheck.Unreachable.Reason.UnknownHost
        is ConnectException -> SignInCheck.Unreachable.Reason.Refused
        is InterruptedIOException -> SignInCheck.Unreachable.Reason.TimedOut
        is SSLPeerUnverifiedException -> SignInCheck.Unreachable.Reason.UntrustedCertificate
        is SSLHandshakeException ->
            if (e.cause is CertificateException) {
                SignInCheck.Unreachable.Reason.UntrustedCertificate
            } else {
                SignInCheck.Unreachable.Reason.Insecure
            }
        is SSLException -> SignInCheck.Unreachable.Reason.Insecure
        else -> SignInCheck.Unreachable.Reason.Other
    }

    @Serializable
    private class ErrorBody(val error: Detail) {
        @Serializable
        class Detail(val code: String? = null, val message: String? = null)
    }

    private companion object {
        const val MAX_ERROR_BYTES = 64L * 1024
        const val SIGN_IN_REQUIRED = "sign_in_required"
        const val LAST_WRITE_ATTEMPT = 2
        const val CHUNK_BYTES = 8192L
        const val MAX_BLOB_BYTES = 10L * 1024 * 1024
        val READ_TIMEOUT = 15.seconds
        val BLOB_TIMEOUT = 30.seconds
        val WRITE_TIMEOUT = 20.seconds
        val WRITE_RETRY_DELAY = 400.milliseconds
        val FIRST_RETRY_DELAY = 500.milliseconds
        val MAX_RETRY_DELAY = 15.seconds
        val RESET_STATUSES = setOf(400, 404, 410)
        val METHODS_WITH_BODY = setOf("POST", "PUT", "PATCH")
        val LINE_BREAKS = "\r\n".encodeUtf8()
        val JSON = "application/json".toMediaType()
        val OCTET_STREAM = "application/octet-stream".toMediaType()
        val json = Json { ignoreUnknownKeys = true }
    }
}
