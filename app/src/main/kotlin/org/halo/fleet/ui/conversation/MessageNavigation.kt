package org.halo.fleet.ui.conversation

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.halo.fleet.sync.compareDecimal

/** State local to one open chat, not part of its cached or saved history. */
@Stable
internal class MessageNavigation(val index: MessageIndex, val moved: () -> Unit) {
    var panel by mutableStateOf<MessageSelection?>(null)
    var generation by mutableIntStateOf(0)
        private set
    var shortcut by mutableIntStateOf(0)

    fun reset() {
        generation++
        shortcut = 0
        panel = null
    }
}

/** A single index read pins the end of a loaded range to the whole conversation.
 * No previews are retained and scrolling within the range needs no further reads. */
internal data class MessageMarker(val end: String, val position: Int, val total: Int)

/** The inputs in the durable timeline. Steering still waiting to be taken in is not an event yet. */
internal class LoadedMessages(history: List<ChatItem>, private val loadedFrom: String? = null) {
    val messages = history.filterIsInstance<ChatItem.UserMessage>()
    // An isolated input from the stream can precede the contiguous history.
    // With only replies in range, keep the same anchor as more replies arrive.
    val lastInput = messages.lastOrNull()?.key?.let(::eventCursor)?.takeIf(::inRange)
    val end = lastInput ?: loadedFrom ?: history.firstNotNullOfOrNull { eventCursor(it.key) }

    private fun inRange(cursor: String) = loadedFrom == null || compareDecimal(cursor, loadedFrom) >= 0

    private fun through(cursor: String?): Int {
        if (cursor == null) return messages.size
        val index = messages.binarySearch { compareDecimal(eventCursor(it.key) ?: "0", cursor) }
        return if (index < 0) -index - 1 else index + 1
    }

    fun position(cursor: String?): Int = if (messages.isEmpty()) 0 else through(cursor).coerceAtLeast(1)

    fun globalPosition(cursor: String?, marker: MessageMarker): Int {
        if (cursor != null && !inRange(cursor)) return 0
        if (marker.end != end || marker.position < messages.size || marker.total == 0) return 0
        // The first visible item may be a reply to an input just outside this page.
        return (marker.position - messages.size + through(cursor)).coerceAtLeast(1)
    }
}

private fun Int.atOrBefore(total: Int): Int = if (total == 0) 0 else (if (this < 0) -this - 1 else this + 1).coerceIn(1, total)

/** The scale stays fixed until dismissal, even if another message arrives or an older page finishes. */
@Stable
internal class MessageSelection(
    private val loaded: LoadedMessages,
    private val anchor: String?,
    val focusSearch: Boolean,
    private val index: MessageIndex?,
) {
    var total by mutableIntStateOf(loaded.messages.size)
        private set
    var position by mutableIntStateOf(loaded.position(anchor))
        private set
    var opening by mutableStateOf(index != null)
        private set
    var limited by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set
    var hits by mutableStateOf(emptyList<Int>())
        private set
    var searching by mutableStateOf(false)
        private set
    var searchFailed by mutableStateOf(false)
        private set
    var previewFailed by mutableStateOf(false)
        private set
    var jumpFailed by mutableStateOf(false)
    var jumping by mutableStateOf(false)
    var retry by mutableIntStateOf(0)
    private var page by mutableStateOf<MessagePage?>(null)
    private var draggedTo: Float? = null
    private var highlight by mutableStateOf("")
    private var localPreview by mutableStateOf<MessagePreview?>(null)

    val preview: MessagePreview?
        get() {
            if (opening || searching || searchFailed || position == 0) return null
            if (page == null) {
                val item = loaded.messages[position - 1]
                // Short local messages are available in the same frame. Only scan long ones off the UI thread.
                if (query.isEmpty() || item.text.length <= 512) {
                    return MessagePreview(position, eventCursor(item.key) ?: return null, excerpt(item.text, query))
                }
                return localPreview?.takeIf { it.position == position }
            }
            return page?.get(position)?.takeIf { highlight == query || query.isNotEmpty() && hits.binarySearch(position) < 0 }
        }

    suspend fun open() {
        if (index == null) return
        try {
            val initial = index.open(anchor)
            currentCoroutineContext().ensureActive()
            if (initial == null) {
                limited = true
                opening = false
                return
            }
            page = initial
            total = initial.total
            val rows = initial.messages
            position = when {
                rows.isEmpty() -> 0
                anchor == null -> total
                else -> rows.first().position - 1 + rows.binarySearch { compareDecimal(it.cursor, anchor) }.atOrBefore(rows.size)
            }
            draggedTo?.let { seek(it) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // An old server or lost connection is not an empty search of the entire conversation.
            limited = true
        }
        opening = false
    }

    fun edit(text: String) {
        if (query == text || jumping) return
        query = text
        hits = emptyList()
        searchFailed = false
        previewFailed = false
        jumpFailed = false
        searching = text.isNotEmpty()
        localPreview = null
    }

    suspend fun search() {
        val text = query
        if (text.isEmpty() || opening || !searching && !searchFailed) return
        searching = true
        searchFailed = false
        try {
            delay(200)
            val matches = if (page != null) {
                checkNotNull(index).search(text, total)
            } else withContext(Dispatchers.Default) {
                buildList {
                    for ((i, item) in loaded.messages.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        if (item.text.contains(text, ignoreCase = true)) add(i + 1)
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            if (query != text) return
            hits = matches
            nearest(position)?.let(::select)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            searchFailed = true
        }
        searching = false
    }

    suspend fun loadPreview() {
        if (preview != null || position == 0 || opening || searching || searchFailed) return
        previewFailed = false
        val at = position
        val text = query
        try {
            if (page == null) {
                val item = loaded.messages[at - 1]
                val excerpt = withContext(Dispatchers.Default) { excerpt(item.text, text) }
                localPreview = MessagePreview(at, checkNotNull(eventCursor(item.key)), excerpt)
            } else {
                // Traversing an uncached region does not issue a request for each tick.
                delay(85)
                val batch = checkNotNull(index).previews(at, text)
                currentCoroutineContext().ensureActive()
                if (position != at || query != text) return
                page = batch
            }
            highlight = text
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            previewFailed = true
        }
    }

    fun seek(fraction: Float, tolerance: Float = 0f) {
        if (opening) draggedTo = fraction
        if (total == 0) return
        val at = 1 + (fraction.coerceIn(0f, 1f) * (total - 1)).roundToInt()
        select(nearest(at)?.takeIf { abs(it - at) <= tolerance * (total - 1) } ?: at)
    }

    private fun nearest(at: Int): Int? {
        val found = hits.binarySearch(at)
        if (found >= 0) return at
        val next = -found - 1
        val left = hits.getOrNull(next - 1) ?: return hits.getOrNull(next)
        val right = hits.getOrNull(next) ?: return left
        return if (at - left <= right - at) left else right
    }

    fun select(at: Int) {
        if (total == 0 || jumping) return
        position = at.coerceIn(1, total)
        previewFailed = false
        jumpFailed = false
    }

    fun step(by: Int) {
        if (query.isEmpty()) return select(position + by)
        if (hits.isEmpty()) return
        val found = hits.binarySearch(position)
        val next = if (found >= 0) found + by else -found - 1 + minOf(0, by)
        select(hits[next.mod(hits.size)])
    }
}

/** Keep text shaping bounded, but preview a hit deep in a long message, not just the opening lines. */
internal fun excerpt(text: String, query: String): String {
    val at = if (query.isEmpty()) 0 else text.indexOf(query, ignoreCase = true).coerceAtLeast(0)
    var start = (at - 30).coerceAtLeast(0)
    if (start > 0 && text[start].isLowSurrogate()) start--
    var end = start + minOf(512, text.length - start)
    if (end > 0 && text[end - 1].isHighSurrogate()) end--
    return (if (start > 0) "… " else "") + text.substring(start, end).replace('\n', ' ')
}
