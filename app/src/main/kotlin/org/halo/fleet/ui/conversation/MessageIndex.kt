package org.halo.fleet.ui.conversation

import java.math.BigInteger
import java.net.URLEncoder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonNull
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.EventPayload
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.compareDecimal

@Serializable
internal enum class MessageScope(val parameter: String) {
    @SerialName("all") All("&author=all"),
    // Omission is the original input-only contract, including on older servers.
    @SerialName("user") User(""),
    @SerialName("agent") Agent("&author=agent"),
}

/** Positions are relative to the author filter. A response can have several Chat replies. */
@Serializable
internal data class MessagePreview(
    val position: Int,
    val cursor: String,
    val preview: String,
    val author: MessageScope = MessageScope.User,
    val run: Int = 0,
) {
    val key get() = if (run == 0) "event:$cursor" else "event:$cursor:$run"
}

internal fun compareMessage(cursor: String, run: Int, other: String, otherRun: Int): Int =
    if (cursor == other) run.compareTo(otherRun) else compareDecimal(cursor, other)

@Serializable
internal class MessagePage(val total: Int, val messages: List<MessagePreview>) {
    operator fun get(position: Int): MessagePreview? {
        val first = messages.firstOrNull()?.position ?: return null
        return messages.getOrNull(position - first)
    }
}

@Serializable
private class SearchResults(val positions: List<Int>)

/** An older run of events for the same lazy list. Never show the live tail across a gap.
 * At the seam prefer live items, including replies updated while the reader was away. */
internal class HistorySpan(
    val entries: List<Pair<Event, List<ChatItem>>>,
    val before: String?,
    val after: String?,
    val run: Any = Any(),
) {
    val items = foldTurns(entries, gap = after != null)

    fun separated(loadedFrom: String?): Boolean = after != null &&
        (loadedFrom == null || compareDecimal(after, loadedFrom) < 0)

    fun history(live: List<ChatItem>, loadedFrom: String?, start: HistoryStart? = null): List<ChatItem> {
        val boundary = loadedFrom ?: return items
        if (separated(boundary)) return items
        // The index can be ahead of the subscription. Don't replace the requested
        // page with an older tail or leave a partial fold at the live end.
        val last = start?.last ?: live.lastOrNull()?.cursor()
        if (last == null || entries.lastOrNull()?.first?.cursor?.let { compareDecimal(it, last) > 0 } == true) {
            return if (after == null) items else foldTurns(entries)
        }

        // Resume folding at the last completion before the seam. An interruption
        // or refusal may still need a later turn, and the final text and turn_end
        // can be on opposite sides. Keep the already folded rows everywhere else.
        val split = entries.binarySearch { compareDecimal(it.first.cursor, boundary) }.let { if (it < 0) -it - 1 else it }
        val older = entries.subList(0, split)
        val completed = older.indexOfLast { (event, _) ->
            (event.payload as? EventPayload.TurnEnd)?.reason == EventPayload.TurnEnd.COMPLETED
        }
        val tail = older.subList(completed + 1, split)
        val before = tail.firstOrNull()?.first?.cursor ?: boundary
        return buildList {
            for (item in items) {
                if (compareDecimal(item.cursor(), before) >= 0) break
                add(item)
            }
            var resume = boundary
            if (tail.isNotEmpty()) {
                addAll(foldTurns(tail + start?.turn.orEmpty(), laterTurn = start?.laterTurn == true))
                if (start != null) resume = start.resume ?: return@buildList
            }
            // Isolated events before the live range do not establish overlap.
            val index = live.indexOfFirst { compareDecimal(it.cursor(), resume) >= 0 }
            if (index >= 0) addAll(live.subList(index, live.size))
        }
    }
}

private fun ChatItem.cursor() = checkNotNull(eventCursor(if (this is ChatItem.Fold) items.first().key else key))

/** Reads for the message ruler. An older Fleet has only /events, not /message-index. */
internal class MessageIndex(
    agent: String,
    private val read: suspend (String) -> ApiResponse,
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
) {
    private val base = "/agents/$agent"

    private var unsupported = false
    private var inputsOnly = false

    /** Probe only on demand. Remember a missing endpoint for this screen, but not a transient failure. */
    suspend fun open(cursor: String?, scope: MessageScope, limit: Int = PREVIEWS): MessagePage? {
        if (unsupported || inputsOnly && scope != MessageScope.User) return null
        return try {
            page(scope, cursor?.let { "&around=${checked(it)}" }.orEmpty(), limit)
        } catch (error: ApiError) {
            when {
                error.status == 404 -> unsupported = true
                // Format 18 rejects unknown parameters with 400. Never relabel its inputs as All.
                error.status == 400 && scope != MessageScope.User -> inputsOnly = true
                else -> throw error
            }
            null
        }
    }

    /** Around picks the last run at a cursor. An earlier run can fall before
     * the whole returned page. Runs may have gaps, so don't subtract ordinals. */
    suspend fun earlierRun(scope: MessageScope, first: MessagePreview, run: Int): Int {
        var low = (first.position - first.run).coerceAtLeast(1)
        var high = first.position
        while (low < high) {
            val mid = low + (high - low) / 2
            val row = page(scope, "&offset=${mid - 1}", limit = 1).messages.single()
            require(row.position == mid)
            if (compareMessage(row.cursor, row.run, first.cursor, run) < 0) low = mid + 1 else high = mid
        }
        return low
    }

    suspend fun previews(scope: MessageScope, position: Int, query: String): MessagePage {
        val offset = previewRange(position).first - 1
        val highlight = if (query.isEmpty()) "" else "&highlight=${encode(query)}"
        return page(scope, "&offset=$offset$highlight").also { require(it[position] != null) }
    }

    private suspend fun page(scope: MessageScope, parameters: String, limit: Int = PREVIEWS): MessagePage {
        val response = read("$base/message-index?limit=$limit$parameters${scope.parameter}")
        return withContext(decoding) {
            val page = FleetJson.decodeFromJsonElement(MessagePage.serializer(), response.data ?: JsonNull)
            require(page.total >= 0 && page.messages.size <= limit && page.messages.isEmpty() == (page.total == 0))
            var last: MessagePreview? = null
            for (row in page.messages) {
                checked(row.cursor)
                require(row.position in 1..page.total)
                require(row.author != MessageScope.All && (scope == MessageScope.All || scope == row.author))
                require(row.run >= 0 && (row.run == 0 || row.author == MessageScope.Agent))
                last?.let {
                    require(row.position == it.position + 1 && compareMessage(row.cursor, row.run, it.cursor, it.run) > 0)
                    if (row.cursor == it.cursor) require(it.author == MessageScope.Agent)
                }
                last = row
            }
            page
        }
    }

    /** Matches are compact positions, not one network request per result or a list of entire messages. */
    suspend fun search(scope: MessageScope, query: String, total: Int): List<Int> {
        val response = read("$base/message-index?search=${encode(query)}${scope.parameter}")
        return withContext(decoding) {
            val hits = FleetJson.decodeFromJsonElement(SearchResults.serializer(), response.data ?: JsonNull).positions
            require(hits.indices.all { hits[it] > if (it == 0) 0 else hits[it - 1] })
            // Messages appended after the ruler opened don't change its scale under the reader's finger.
            hits.takeWhile { it <= total }
        }
    }

    /** Fleet's `from` is exclusive. Include the selected event, even at zero and beyond Long.MAX_VALUE. */
    suspend fun jump(cursor: String, run: Int = 0): HistorySpan {
        val start = checked(cursor).toBigInteger()
        val from = if (start == BigInteger.ZERO) null else (start - BigInteger.ONE).toString()
        return events(from, backward = false).also {
            val key = if (run == 0) "event:$cursor" else "event:$cursor:$run"
            val first = it.entries.firstOrNull()
            require(first?.first?.cursor == cursor && first.second.any { item ->
                item.key == key && (item is ChatItem.UserMessage || item is ChatItem.AgentReply)
            })
        }
    }

    suspend fun extend(span: HistorySpan, backward: Boolean): HistorySpan {
        val from = if (backward) span.before else span.after
        return events(checkNotNull(from), backward, span)
    }

    private suspend fun events(from: String?, backward: Boolean, span: HistorySpan? = null): HistorySpan {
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
            val page = ordered.filterNot { it.isDeleted }.map { it to chatItems(it) }
            val existing = span?.entries.orEmpty()
            HistorySpan(
                if (backward) page + existing else existing + page,
                run = span?.run ?: Any(),
                before = if (span != null && !backward) span.before else
                    ordered.firstOrNull()?.cursor?.takeUnless { it == "0" || backward && events.size < EVENTS },
                after = if (backward) span?.after else ordered.lastOrNull()?.cursor?.takeIf { events.size == EVENTS },
            )
        }
    }

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8)

    private fun checked(cursor: String): String {
        require(cursor.length in 1..39 && cursor.all { it in '0'..'9' } && (cursor == "0" || cursor.first() != '0'))
        return cursor
    }

    companion object {
        fun previewRange(position: Int): IntRange {
            val start = (position - PREVIEWS / 2).coerceAtLeast(1)
            return start until start + PREVIEWS
        }

        private const val PREVIEWS = 61
        private const val EVENTS = 100
    }
}
