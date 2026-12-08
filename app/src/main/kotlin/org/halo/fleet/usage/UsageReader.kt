package org.halo.fleet.usage

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong

/**
 * A period's usage as read at one moment: its bars in [zone] and the totals
 * in them. [rows] is null when this Fleet does not record usage.
 */
@Immutable
class UsageData(val period: Period, val zone: ZoneId, val buckets: List<Bucket>, val rows: List<UsageRow>?)

/**
 * Reads Fleet's token usage. Fleet reads it on its single store thread, so
 * it is read only when asked, never polled.
 */
class UsageReader(
    private val read: suspend (path: String) -> ApiResponse,
    private val work: CoroutineDispatcher = Dispatchers.Default,
) {
    private val mutableAvailable = MutableStateFlow(false)
    private val asked = AtomicLong()
    private val answered = AtomicLong()

    /** Whether this Fleet records usage, as the latest request to be answered found. */
    val available: StateFlow<Boolean> = mutableAvailable.asStateFlow()

    /** Finds whether this Fleet records usage with an empty range, which a Fleet without `GET /usage` answers with 404. */
    suspend fun find() {
        val request = asked.incrementAndGet()
        val found = try {
            read("/usage?from=0&until=0")
            true
        } catch (e: ApiError) {
            if (e.status != 404) throw e
            false
        }
        publish(request, found)
    }

    /**
     * Says what [request] found, unless it was cancelled or a later request
     * has said already, so an old answer never hides or shows Usage over a
     * newer one.
     */
    private suspend fun publish(request: Long, found: Boolean) {
        currentCoroutineContext().ensureActive()
        if (answered.getAndAccumulate(request, ::maxOf) > request) return
        mutableAvailable.value = found
    }

    /**
     * The usage of [period] at [now] in [zone], read with one request for
     * each offset its days start at, together.
     */
    suspend fun read(period: Period, now: Long, zone: ZoneId): UsageData {
        val request = asked.incrementAndGet()
        val buckets = periodBuckets(period, now, zone)
        val rows = try {
            coroutineScope {
                usageQueries(period, buckets, zone).map { query ->
                    async {
                        val data = read(query.path).data ?: JsonArray(emptyList())
                        withContext(work) { placeTotals(buckets, json.decodeFromJsonElement(totals, data), query.from) }
                    }
                }.awaitAll().flatten()
            }
        } catch (e: ApiError) {
            if (e.status != 404) throw e
            null
        }
        publish(request, rows != null)
        return UsageData(period, zone, buckets, rows)
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val totals = ListSerializer(UsageTotal.serializer())
    }
}
