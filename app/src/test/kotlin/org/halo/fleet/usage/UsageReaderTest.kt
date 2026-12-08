package org.halo.fleet.usage

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.FleetApi
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.Collections

/** Reading usage through the app's own client, as Fleet answers it. */
class UsageReaderTest {
    private val session = Session(
        (ServerAddress.parse("https://fleet.example.com/api") as ServerAddress.Parsed.Valid).address,
        "0123456789abcdef0123456789abcdef",
    )
    private val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val newYork = ZoneId.of("America/New_York")

    private fun reader(respond: (Request) -> Pair<Int, String>): UsageReader {
        val client = OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                val request = chain.request()
                seen += request.url.encodedPath.removePrefix("/api") + "?" + request.url.encodedQuery
                val (code, text) = respond(request)
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
                    .body(text.toResponseBody("application/json".toMediaType())).build()
            },
        ).build()
        val api = FleetApi(lazyOf(client))
        return UsageReader(read = { api.request(session, it) })
    }

    private val notFound = 404 to """{"error": {"code": "not_found", "message": "Not found"}}"""

    @Test
    fun `Fleet records usage when an empty range reads, and not when it is missing`() = runTest {
        val present = reader { 200 to "[]" }
        present.find()
        assertEquals(listOf("/usage?from=0&until=0"), seen)
        assertEquals(true, present.available.value)

        val missing = reader { notFound }
        missing.find()
        assertEquals(false, missing.available.value)

        // Another failure says nothing about it, and is asked again later.
        val failing = reader { 500 to """{"error": {"code": "internal_error", "message": "Broken"}}""" }
        val failure = runCatching { failing.find() }.exceptionOrNull()
        assertEquals(500, (failure as ApiError).status)
        assertEquals(false, failing.available.value)
    }

    @Test
    fun `reads Fleet's totals into their bars`() = runTest {
        // Fleet's README example, two days in UTC-5.
        val reader = reader {
            200 to """[
                {"start": 1765170000000, "model": null, "role": "coder", "kind": "compaction", "input": 64000, "output": 2100, "cache_read": 0, "cache_write": 0, "requests": 1},
                {"start": 1765170000000, "model": {"provider_id": "openai", "model_id": "gpt-5"}, "role": "coder", "kind": "model_response", "input": 182000, "output": 9100, "cache_read": 151000, "cache_write": 0, "requests": 41, "later": true},
                {"start": 1765256400000, "model": {"provider_id": "openai", "model_id": "gpt-5"}, "role": "coder", "kind": "model_response", "input": 97000, "output": 4400, "cache_read": 80000, "cache_write": 0, "requests": 23}
            ]"""
        }
        val now = Instant.parse("2025-12-09T15:00:00Z").toEpochMilli()
        val data = reader.read(Period.Week, now, newYork)
        assertEquals(1, seen.size)
        val rows = data.rows!!
        assertEquals(listOf(5, 5, 6), rows.map { it.bucket })
        assertEquals(listOf("", """["openai","gpt-5"]""", """["openai","gpt-5"]"""), rows.map { it.model })
        assertEquals(UsageSum(tokens = 358_600, input = 343_000, output = 15_600, cacheRead = 231_000, calls = 65, compaction = 66_100, compactions = 1), sumRows(rows))
    }

    @Test
    fun `days across a daylight saving change are read together, one request for each offset`() = runTest {
        val first = CompletableDeferred<ApiResponse>()
        val paths = Collections.synchronizedList(mutableListOf<String>())
        val reader = UsageReader(read = { path ->
            paths += path
            if (paths.size == 1) first.await() else ApiResponse(JsonArray(emptyList()), "1")
        })
        val now = Instant.parse("2026-03-10T16:00:00Z").toEpochMilli()
        val reading = async { reader.read(Period.Week, now, newYork) }
        testScheduler.runCurrent()
        // The second is asked before the first is answered.
        assertEquals(2, paths.size)
        assertEquals(listOf("utc_offset=-300", "utc_offset=-240"), paths.map { it.substringAfterLast("&") })
        first.complete(ApiResponse(JsonArray(emptyList()), "1"))
        assertEquals(emptyList<UsageRow>(), reading.await().rows)
    }

    @Test
    fun `a Fleet without usage reads as none recorded`() = runTest {
        val reader = reader { notFound }
        val data = reader.read(Period.Day, Instant.parse("2026-12-08T14:25:00Z").toEpochMilli(), newYork)
        assertNull(data.rows)
        assertEquals(24, data.buckets.size)
    }
}
