package org.halo.fleet.ui.conversation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.math.BigInteger
import java.net.URLEncoder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonNull
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.compareDecimal

/** One-based positions count only settled user messages. Cursors, not positions, identify them. */
@Serializable
internal data class MessagePreview(val position: Int, val cursor: String, val preview: String)

@Serializable
internal class MessagePage(val total: Int, val messages: List<MessagePreview>) {
    operator fun get(position: Int): MessagePreview? {
        val first = messages.firstOrNull()?.position ?: return null
        return messages.getOrNull(position - first)
    }
}

@Serializable
private class SearchResults(val positions: List<Int>)

/** A contiguous piece of the event log, never merged into the live tail or used to resume its subscription. */
internal class ReadingWindow(val items: List<ChatItem>, before: String?, after: String?, val hasEvents: Boolean = true) {
    var before by mutableStateOf(before)
        private set
    var after by mutableStateOf(after)
        private set

    fun exhausted(backward: Boolean) {
        if (backward) before = null else after = null
    }
}

/** Reads for the message ruler. An older Fleet has only /events, not /message-index. */
internal class MessageIndex(
    agent: String,
    private val read: suspend (String) -> ApiResponse,
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
) {
    private val base = "/agents/$agent"

    private var unsupported = false

    /** Probe only on demand. Remember a missing endpoint for this screen, but not a transient failure. */
    suspend fun open(cursor: String?): MessagePage? {
        if (unsupported) return null
        return try {
            page(cursor?.let { "&around=${checked(it)}" }.orEmpty())
        } catch (error: ApiError) {
            if (error.status != 404) throw error
            unsupported = true
            null
        }
    }

    suspend fun previews(position: Int, query: String): MessagePage {
        val offset = (position - 1 - PREVIEWS / 2).coerceAtLeast(0)
        val highlight = if (query.isEmpty()) "" else "&highlight=${encode(query)}"
        return page("&offset=$offset$highlight").also { require(it[position] != null) }
    }

    private suspend fun page(parameters: String): MessagePage {
        val response = read("$base/message-index?limit=$PREVIEWS$parameters")
        return withContext(decoding) {
            val page = FleetJson.decodeFromJsonElement(MessagePage.serializer(), response.data ?: JsonNull)
            require(page.total >= 0 && page.messages.size <= PREVIEWS && page.messages.isEmpty() == (page.total == 0))
            var last: MessagePreview? = null
            for (row in page.messages) {
                checked(row.cursor)
                require(row.position in 1..page.total)
                last?.let { require(row.position == it.position + 1 && compareDecimal(row.cursor, it.cursor) > 0) }
                last = row
            }
            page
        }
    }

    /** Matches are compact positions, not one network request per result or a list of entire messages. */
    suspend fun search(query: String, total: Int): List<Int> {
        val response = read("$base/message-index?search=${encode(query)}")
        return withContext(decoding) {
            val hits = FleetJson.decodeFromJsonElement(SearchResults.serializer(), response.data ?: JsonNull).positions
            require(hits.indices.all { hits[it] > if (it == 0) 0 else hits[it - 1] })
            // Messages appended after the ruler opened don't change its scale under the reader's finger.
            hits.takeWhile { it <= total }
        }
    }

    /** Fleet's `from` is exclusive. Include the selected event, even at zero and beyond Long.MAX_VALUE. */
    suspend fun jump(cursor: String): ReadingWindow {
        val start = checked(cursor).toBigInteger()
        val from = if (start == BigInteger.ZERO) null else (start - BigInteger.ONE).toString()
        return window(from, backward = false).also {
            require(it.items.firstOrNull()?.let { item -> item is ChatItem.UserMessage && item.key == "event:$cursor" } == true)
        }
    }

    suspend fun window(from: String?, backward: Boolean): ReadingWindow {
        val direction = if (backward) "backward" else "forward"
        val bound = from?.let { "&from=${checked(it)}" }.orEmpty()
        val response = read("$base/events?direction=$direction&limit=$EVENTS$bound")
        return withContext(decoding) {
            val events = FleetJson.decodeFromJsonElement(ListSerializer(Event.serializer()), response.data ?: JsonNull)
            require(events.size <= EVENTS)
            val ordered = if (backward) events.asReversed() else events
            for ((index, event) in ordered.withIndex()) {
                checked(event.cursor)
                if (index > 0) require(compareDecimal(event.cursor, ordered[index - 1].cursor) > 0)
                if (from != null) require(if (backward) compareDecimal(event.cursor, from) < 0 else compareDecimal(event.cursor, from) > 0)
            }
            val history = foldTurns(ordered.filterNot { it.isDeleted }.map { it to chatItems(it) })
            ReadingWindow(
                history,
                hasEvents = events.isNotEmpty(),
                before = ordered.firstOrNull()?.cursor?.takeUnless { it == "0" || backward && events.size < EVENTS },
                after = ordered.lastOrNull()?.cursor?.takeUnless { !backward && events.size < EVENTS },
            )
        }
    }

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8)

    private fun checked(cursor: String): String {
        require(cursor.length in 1..39 && cursor.all { it in '0'..'9' } && (cursor == "0" || cursor.first() != '0'))
        return cursor
    }

    private companion object {
        const val PREVIEWS = 61
        const val EVENTS = 100
    }
}
