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
    var historyReady by mutableStateOf(true)

    fun reset() {
        generation++
        shortcut = 0
        panel = null
    }
}

/** A single index read pins the end of a loaded range to the whole conversation.
 * Scrolling within the range needs no further reads. */
internal data class MessageMarker(val end: String, val position: Int, val total: Int)

/** Search the same text runs as Chat, even when their fold is closed. */
internal class LoadedMessages private constructor(
    private val all: List<LoadedMessage>,
    private val loadedFrom: String?,
    val scope: MessageScope,
) {
    constructor(history: List<ChatItem>, loadedFrom: String? = null) : this(
        buildList {
            for (item in history) {
                if (item is ChatItem.Fold) item.items.mapNotNullTo(this, ::loadedMessage)
                else loadedMessage(item)?.let(::add)
            }
        }, loadedFrom, MessageScope.All,
    )

    fun filtered(scope: MessageScope) = LoadedMessages(all, loadedFrom, scope)

    val messages = if (scope == MessageScope.All) all else all.filter { it.author == scope }
    // An isolated event from the stream can precede the contiguous history.
    val last = messages.lastOrNull()?.cursor?.takeIf(::inRange)
    val end = last ?: loadedFrom

    private fun inRange(cursor: String) = loadedFrom == null || compareDecimal(cursor, loadedFrom) >= 0

    private fun through(cursor: String?, run: Int): Int {
        if (cursor == null) return messages.size
        val index = messages.binarySearch { compareMessage(it.cursor, it.run, cursor, run) }
        return if (index < 0) -index - 1 else index + 1
    }

    fun position(cursor: String?, run: Int): Int = if (messages.isEmpty()) 0 else through(cursor, run).coerceAtLeast(1)

    fun message(position: Int, marker: MessageMarker): LoadedMessage? {
        val offset = marker.position - messages.size
        val item = messages.getOrNull(position - offset - 1) ?: return null
        return item.takeIf { inRange(it.cursor) }
    }

    /** Opening before the marker loads can still pin the range via any shared message. */
    fun marker(page: MessagePage): MessageMarker? {
        val end = last ?: return null
        for (row in page.messages) {
            val i = through(row.cursor, row.run)
            val item = messages.getOrNull(i - 1) ?: continue
            if (!inRange(row.cursor) || item.cursor != row.cursor || item.run != row.run || item.author != row.author) continue
            val remaining = messages.size - i
            if (remaining <= page.total - row.position) return MessageMarker(end, row.position + remaining, page.total)
        }
        return null
    }

    fun globalPosition(cursor: String?, marker: MessageMarker, run: Int = 0): Int {
        if (cursor != null && !inRange(cursor)) return 0
        if (marker.end != end || marker.position < messages.size || marker.total == 0) return 0
        return (marker.position - messages.size + through(cursor, run)).coerceAtLeast(1)
    }
}

internal class LoadedMessage(val cursor: String, val run: Int, val author: MessageScope, val text: String) {
    fun preview(at: Int, query: String) = MessagePreview(at, cursor, excerpt(text, query), author, run)
}

internal fun messageRun(key: String?): Int {
    if (key == null || !key.startsWith("event:")) return 0
    val separator = key.lastIndexOf(':')
    return if (separator <= "event:".length) 0 else key.substring(separator + 1).toIntOrNull() ?: 0
}

private fun loadedMessage(item: ChatItem): LoadedMessage? {
    val cursor = eventCursor(item.key) ?: return null
    return when (item) {
        is ChatItem.UserMessage -> LoadedMessage(cursor, 0, MessageScope.User, item.text)
        is ChatItem.AgentReply -> LoadedMessage(cursor, messageRun(item.key), MessageScope.Agent, item.copyText ?: return null)
        else -> null
    }
}

/** Short-lived view state for one chat and one author filter and live boundary. Never stored on disk. */
internal class MessagePages {
    private class Batch(val page: MessagePage, val highlight: String)
    private var batches by mutableStateOf(emptyList<Batch>())
    var marker by mutableStateOf<MessageMarker?>(null)
        private set

    fun add(page: MessagePage, highlight: String = "") {
        batches = listOf(Batch(page, highlight)) + batches.take(5)
    }

    fun pin(page: MessagePage, anchor: MessageMarker?) {
        marker = anchor
        add(page)
    }

    fun preview(position: Int, query: String): MessagePreview? = batches.firstNotNullOfOrNull { batch ->
        if (batch.highlight == query) batch.page[position] else null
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
    private val pages: MessagePages = MessagePages(),
    private val anchorRun: Int = 0,
    val session: Any = Any(),
) {
    val scope = loaded.scope

    /** Keep the text field and its focus. Cancel reads and discard positions from the old scale. */
    fun filtered(scope: MessageScope): MessageSelection {
        val at = preview
        return MessageSelection(
            loaded.filtered(scope), at?.cursor ?: anchor, focusSearch, index,
            anchorRun = at?.run ?: anchorRun, session = session,
        ).also { it.edit(query) }
    }

    val scale = RulerScale()
    private var marker = pages.marker?.takeIf { index != null && loaded.globalPosition(anchor, it, anchorRun) > 0 }
    var total by mutableIntStateOf(marker?.total ?: loaded.messages.size)
        private set
    var position by mutableIntStateOf(marker?.let { loaded.globalPosition(anchor, it, anchorRun) } ?: loaded.position(anchor, anchorRun))
        private set
    var opening by mutableStateOf(index != null && marker == null)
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
    var target by mutableStateOf<MessagePreview?>(null)
    val jumping get() = target != null
    var retry by mutableIntStateOf(0)
        private set
    private var resolvedPosition = 0
    private var pendingSeek: (() -> Unit)? = null
    private var localPreview by mutableStateOf<MessagePreview?>(null)

    private fun message(at: Int): LoadedMessage? {
        if (index == null || limited) return loaded.messages.getOrNull(at - 1)
        return marker?.let { loaded.message(at, it) }
    }

    val preview: MessagePreview?
        get() {
            if (opening || searchFailed || position == 0) return null
            val item = message(position)
            if (item != null) {
                // Only scan long messages off the UI thread.
                if (query.isEmpty() || item.text.length <= 512) {
                    return item.preview(position, query)
                }
                return localPreview?.takeIf { it.position == position }
            }
            return pages.preview(position, query) ?: if (query.isNotEmpty() && hits.binarySearch(position) < 0) {
                pages.preview(position, "")
            } else null
        }

    suspend fun open() {
        if (index == null || !opening) return
        try {
            val initial = index.open(anchor, scope)
            currentCoroutineContext().ensureActive()
            if (initial == null) {
                limited = true
                finishOpening()
                return
            }
            val pin = loaded.marker(initial)
            val rows = initial.messages
            val at = when {
                rows.isEmpty() -> 0
                anchor == null -> initial.total
                rows.first().cursor == anchor && rows.first().run > anchorRun -> {
                    val local = pin?.let { loaded.globalPosition(anchor, it, anchorRun) }
                    if (local != null && loaded.message(local, pin)?.cursor == anchor) local
                    else index.earlierRun(scope, rows.first(), anchorRun)
                }
                else -> rows.first().position - 1 + rows.binarySearch { compareMessage(it.cursor, it.run, anchor, anchorRun) }.atOrBefore(rows.size)
            }
            currentCoroutineContext().ensureActive()
            marker = pin
            pages.pin(initial, pin)
            total = initial.total
            position = at
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // An old server or lost connection is not an empty search of the entire conversation.
            limited = true
        }
        finishOpening()
    }

    private fun finishOpening() {
        resolvedPosition = position
        opening = false
        pendingSeek?.invoke()
        pendingSeek = null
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

    fun jump(field: String, displayed: MessagePreview?) {
        if (displayed == null || jumping || searching || query != field || preview != displayed) return
        target = displayed
    }

    fun retryRead() {
        previewFailed = false
        if (searchFailed) retry++
    }

    suspend fun search() {
        val text = query
        if (text.isEmpty() || opening || !searching && !searchFailed) return
        searching = true
        searchFailed = false
        try {
            delay(200)
            val matches = if (index != null && !limited) {
                index.search(scope, text, total)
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

    // Positive keys select exact local excerpts. Keep the negative key of an
    // in-flight remote read as long as the new position is in the same page.
    private var pending by mutableStateOf<Int?>(null)

    val previewRequest: Int?
        get() = when {
            opening || searching || searchFailed || previewFailed || position == 0 || preview != null -> null
            message(position) != null -> position
            else -> -(pending?.takeIf { position in MessageIndex.previewRange(it) } ?: position)
        }

    suspend fun loadPreview() {
        if (preview != null || position == 0 || opening || searching || searchFailed) return
        previewFailed = false
        val at = position
        val text = query
        try {
            val item = message(at)
            if (item != null) {
                val excerpt = withContext(Dispatchers.Default) { item.preview(at, text) }
                if (position == at && query == text) {
                    localPreview = excerpt
                }
            } else {
                // Traversing an uncached region does not issue a request for each tick.
                pending = at
                delay(55)
                val batch = checkNotNull(index).previews(scope, at, text)
                currentCoroutineContext().ensureActive()
                if (query == text) pages.add(batch, text)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            previewFailed = true
        } finally {
            if (pending == at) pending = null
        }
    }

    /** A drag that began before the index arrived has no original global position yet. */
    fun cancelSeek(original: Int?) {
        pendingSeek = null
        if (!opening) select(original ?: resolvedPosition)
    }

    fun seek(offset: Float, width: Int, density: Float) {
        // The final count determines the span. Preserve the finger offset, not
        // a fraction of the provisional, possibly much shorter, track.
        if (opening) {
            pendingSeek = { seek(offset, width, density) }
            return
        }
        if (total <= 1) return
        val track = RulerTrack(total, width.toFloat(), density)
        val at = track.positionAt(offset)
        val tolerance = 9f * density / track.span * track.intervals
        select(nearest(at)?.takeIf { abs(it - at) <= tolerance } ?: at)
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
    var start = if (at <= 40) 0 else at - 30
    if (start > 0) {
        // Avoid a clipped first word when a word boundary is nearby.
        start = (start..start + 10).firstOrNull { text[it - 1].isWhitespace() } ?: start
    }
    if (start > 0 && text[start].isLowSurrogate()) start--
    var end = start + minOf(512, text.length - start)
    if (end > 0 && text[end - 1].isHighSurrogate()) end--
    return (if (start > 0) "… " else "") + text.substring(start, end).replace('\n', ' ')
}
