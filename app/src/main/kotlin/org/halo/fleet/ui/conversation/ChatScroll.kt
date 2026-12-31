package org.halo.fleet.ui.conversation

import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.withFrameMillis
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.pow

/** A large prepend can put the anchor outside lazy layout's key lookup window. Wait until
 * a drag or fling ends so restoring it by index doesn't cancel the gesture. A new seek
 * changes [run] and must never be delayed. */
@Composable
internal fun <T> ChatScroll.historyWhileScrolling(rows: List<T>, run: Any? = null, start: Int = 0, key: (T) -> String): List<T> {
    val placed = remember(run) { arrayOf(rows) }
    val previous = placed[0]
    if (previous === rows) return rows
    if (!following && list.isScrollInProgress && list.anchorMoves(previous, rows, start, key)) return previous
    SideEffect { placed[0] = rows }
    return rows
}

// A page can fill a gap after an isolated event. Check the actual anchor, including
// readers past this section (e.g. inside the streaming reply), only when the data changes.
private fun <T> LazyListState.anchorMoves(previous: List<T>, rows: List<T>, start: Int, key: (T) -> String): Boolean {
    val index = Snapshot.withoutReadObservation { firstVisibleItemIndex } - start
    if (index >= previous.size) return previous.size != rows.size
    return index >= 0 && key(previous[index]) != rows.getOrNull(index)?.let(key)
}

/** How following moves the view: [by] pixels down, whether it still follows, and whether it glides. */
data class FollowStep(val by: Float, val follow: Boolean, val smooth: Boolean)

/**
 * Where a view that follows new content moves, as Fleet Web's `followPosition`
 * decides. It moves to the end until the newest response would start above
 * the viewport, then stops there so the response reads from its top. Small
 * steps are immediate, like text pushing up as it streams. A large step stays
 * put when the response's start is already comfortably visible, and glides
 * otherwise. It never scrolls back up.
 *
 * [remaining] is how far the end of the content lies below the viewport's
 * bottom, negative once content shrinks. [responseTop] is how far the newest
 * response's top, less a margin, lies below the viewport's top, or null.
 */
fun followStep(remaining: Float, responseTop: Float?, viewport: Float): FollowStep {
    var step = max(0f, remaining)
    var follow = true
    val below = responseTop != null && responseTop >= 0f
    if (below && responseTop < remaining) {
        step = responseTop
        follow = false
    }
    if (step <= viewport / 4) return FollowStep(step, follow, smooth = false)
    if (below && responseTop <= viewport * 2 / 3) return FollowStep(0f, follow = false, smooth = false)
    return FollowStep(step, follow, smooth = true)
}

/** How far a glide has come after [elapsed] of [duration] milliseconds, easing out from 0 to 1. */
fun glideProgress(elapsed: Float, duration: Float = GLIDE_MILLIS): Float {
    val progress = (elapsed / duration).coerceIn(0f, 1f)
    return 1f - (1f - progress).pow(3)
}

/**
 * How far to move on a frame of a glide that has come from progress [before]
 * to [now], with the target [remaining] pixels away. The target may move, as
 * the end of a streaming reply does, and is still reached when time is up.
 */
fun glideStep(remaining: Float, before: Float, now: Float): Float =
    if (now >= 1f || before >= 1f) remaining else remaining * (now - before) / (1f - before)

/**
 * Keeps a chat's end in view while new content arrives, as Fleet Web's
 * scroll rules do, on a [LazyListState] whose items run oldest first.
 *
 * [response] gives the index of the newest response, whose top following
 * stops at. Scrolling up by the reader stops following, and returning to the
 * end, or [toLatest], resumes it.
 */
@Stable
class ChatScroll(
    val list: LazyListState,
    private val scope: CoroutineScope,
    /** Room left above a response that following stops at, in pixels. */
    private val margin: Float,
    /** How far from the end the latest button shows, in pixels. */
    private val latestDistance: Float,
    private val hasNewerPage: () -> Boolean = { false },
    private val response: () -> Int?,
) {
    var following: Boolean by mutableStateOf(true)
        private set

    // After the latest button, following heads for the end and not for a response's top.
    private var seekingEnd = false

    // The reader moved away from the end, or was placed there, rather than following stopping at a response.
    private var readerAway = false

    // The reader stopped following by acting on the chat, as by opening a fold, so it only resumes once they scroll.
    private var held = false
    private var glide: Job? = null
    private var holding = 0
    private var batch: FoldBatch? = null
    private var glideTarget: (() -> Float?)? = null
    private var viewport = 0

    /** Whether to offer the latest button: once following has stopped, away from the end. */
    val showLatest: Boolean by derivedStateOf { hasNewerPage() || !following && distanceFromEnd() > latestDistance }

    /** Room after the content, in whole pixels, that keeps the list's length while folds close. */
    var space: Int by mutableIntStateOf(0)
        private set

    /** Ends a glide and stops following when the reader scrolls. */
    val readerScrolling = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (available.y != 0f) {
                held = false
                batch?.steered = true
            }
            if (glide != null) {
                stopGlide()
                following = false
                seekingEnd = false
                readerAway = true
            } else if (available.y > 1f) {
                following = false
                seekingEnd = false
                readerAway = true
            }
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            stopGlide()
            return Velocity.Zero
        }
    }

    // The animated item in the last layout that following has caught up with.
    private var lastAnimated: LazyListItemInfo? = null

    /**
     * How much of this layout's growth following will scroll by. Place the
     * messages below the item that much higher until [keepFollowing] runs,
     * so they don't dip for a frame. Stop at the same point as any follow.
     */
    internal fun growthStep(): Int {
        val before = lastAnimated ?: return 0
        if (!following || holding > 0 || list.isScrollInProgress && glide == null) return 0
        val item = list.layoutInfo.visibleItemsInfo.find { it.key == before.key } ?: return 0
        val growth = item.size - before.size
        if (growth <= 0) return 0
        val step = followStep(distanceFromEnd(), if (seekingEnd) null else responseTop(), viewportHeight())
        return minOf(growth, step.by.toInt())
    }

    /**
     * Follows new content until cancelled. Call once the view is placed.
     * [animatedItem] names an item already gliding to its new height. Follow
     * its growth in step rather than starting a second glide behind it.
     */
    suspend fun keepFollowing(animatedItem: () -> String? = { null }) {
        snapshotFlow { list.layoutInfo }.collect { info ->
            val growth = growthStep()
            lastAnimated = animatedItem()?.let { key -> info.visibleItemsInfo.find { it.key == key } }
            val resized = info.visibleHeight != viewport
            viewport = info.visibleHeight
            val remaining = distanceFromEnd()
            if (hasNewerPage()) {
                // Reaching a page boundary is not catching up with the conversation.
                following = false
                return@collect
            }
            if (remaining <= END_SLACK && !held) {
                following = true
                seekingEnd = false
                readerAway = false
            }
            // The keyboard and the composer over the view change how much shows: stay at the end without motion,
            // even while new text glides in.
            val takeOver = resized && following && glide != null && holding == 0
            if (takeOver) stopGlide()
            if (growth > 0 && !resized) {
                // Don't cancel a glide already bringing a message into view.
                list.dispatchRawDelta(growth.toFloat())
                return@collect
            }
            if (!following || glide != null || holding > 0 || list.isScrollInProgress && !takeOver) return@collect
            if (resized) {
                if (remaining >= 1f) list.scrollBy(remaining)
                return@collect
            }
            val step = followStep(remaining, if (seekingEnd) null else responseTop(), viewportHeight())
            following = step.follow
            when {
                // Even a new line of text glides in, rather than jumping.
                step.smooth || step.by > PIXEL -> glideTo(if (step.follow) ::followDistance else ::responseTop)
                step.by >= 1f -> list.scrollBy(step.by)
            }
        }
    }

    /** Goes to the end and follows from there, gliding when [smooth]. */
    suspend fun toLatest(smooth: Boolean) {
        batch?.steered = true
        following = true
        seekingEnd = true
        readerAway = false
        held = false
        if (smooth) {
            glideTo(::distanceFromEnd)
        } else {
            stopGlide()
            settleAtEnd()
        }
    }

    private suspend fun settleAtEnd() {
        val last = list.layoutInfo.totalItemsCount - 1
        if (last >= 0) list.scrollToItem(last)
        val remaining = distanceFromEnd()
        if (remaining > 0f) list.scrollBy(remaining)
    }

    /** Places the item at [index] scrolled [offset] pixels past its top, for the reader to go on from. */
    suspend fun place(index: Int, offset: Int) {
        batch?.steered = true
        stopGlide()
        following = false
        seekingEnd = false
        readerAway = true
        list.scrollToItem(index, offset)
    }

    // Revealing a folded target changes the list even when we stay on the same page.
    // That layout must honor the requested index instead of restoring the previous key.
    internal var jumps by mutableIntStateOf(0)
        private set

    internal fun jumpOnLayout(index: Int) {
        stopFollowing()
        jumps++
        list.requestScrollToItem(index)
    }

    /** Stops following and any glide, leaving the view where it is, as when the reader opens a Trace row. */
    fun stopFollowing() {
        batch?.steered = true
        stopGlide()
        following = false
        seekingEnd = false
        readerAway = true
        held = true
    }

    /**
     * Moves the view with a fold that closes by [by] pixels, and gives what
     * to call with each step it closes. Folds that close at the same time
     * move it as one. While following, or gliding to a response, the view
     * heads where following would settle once they have closed: the end, or
     * the newest response's top. Otherwise what follows them keeps its
     * place. Either way the view moves the same share of each step, so it
     * never turns back, and only as far back as it can scroll; what follows
     * rises the rest of the way. [space] meanwhile keeps the list from
     * pulling its end back down, and following waits. Once the reader moves
     * the view, it moves no further with them. Call [releaseFold] when the
     * fold stops.
     */
    fun holdFold(by: Float): (Float) -> Unit {
        holding++
        val closing = batch ?: FoldBatch(heading = following || glide != null).also { batch = it }
        stopGlide()
        closing.by += by
        return { step ->
            if (closing.rate.isNaN()) plan(closing)
            val move = if (closing.steered) 0f else step * closing.rate
            list.dispatchRawDelta(move)
            closing.shrunk += step
            closing.moved += move
            space = max(0f, closing.shrunk + closing.moved - closing.below).roundToInt()
        }
    }

    /** Ends what [holdFold] began. Once no fold is closing, gives up [space], and following settles as planned. */
    fun releaseFold() {
        holding--
        if (holding > 0) return
        batch?.let { closing -> if (!closing.steered) closing.follow?.let { following = it } }
        batch = null
        space = 0
    }

    fun stopGlide() {
        glide?.cancel()
        glide = null
        glideTarget = null
    }

    /** Where the reader is, for opening the conversation there again. */
    fun readingPosition(): ReadingPosition {
        if (following) return ReadingPosition(end = true)
        // A preceding item can still occupy the top padding. Use the key that owns the offset.
        val first = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }
            ?: return ReadingPosition(end = true)
        return ReadingPosition(end = false, key = first.key as? String, offset = list.firstVisibleItemScrollOffset)
    }

    /** Whether the reader, scrolled back from the end, has some of the item with [key] in view. */
    fun inView(key: Any): Boolean {
        if (following || !readerAway) return false
        val info = list.layoutInfo
        return info.visibleItemsInfo.any { item ->
            item.key == key && item.offset + item.size > info.viewportStartOffset + margin && item.offset < info.viewportEndOffset - margin
        }
    }

    /**
     * Where the reader is, with the cursor of the first event in view by
     * [cursorOf] an item's key, for keeping that event in view in another view.
     */
    fun eventPosition(cursorOf: (Any) -> String?): ReadingPosition {
        val position = readingPosition()
        if (position.end) return position
        val info = list.layoutInfo
        val cursor = info.visibleItemsInfo.firstNotNullOfOrNull { item ->
            if (item.index < list.firstVisibleItemIndex || item.offset + item.size <= info.viewportStartOffset) null else cursorOf(item.key)
        }
        return position.copy(cursor = cursor)
    }

    /**
     * Glides toward a target [target] pixels away, in a fixed time. A glide
     * under way takes the new target and keeps its time. The reader
     * scrolling cancels it.
     */
    private fun glideTo(target: () -> Float?) {
        glideTarget = target
        if (glide != null) return
        glide = scope.launch {
            try {
                list.scroll {
                    val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                    var start = withFrameMillis { it }
                    var frame = start
                    var before = 0f
                    var left = 0f
                    while (true) {
                        val previous = frame
                        frame = withFrameMillis { it }
                        val remaining = glideTarget?.invoke() ?: break
                        // Content that arrives as it glides starts a glide of its own, rather than a dash to finish in time.
                        if (remaining - left > PIXEL) {
                            start = previous
                            before = 0f
                        }
                        val now = if (scale == 0f) 1f else glideProgress((frame - start) / scale)
                        left = remaining - scrollBy(glideStep(remaining, before, now))
                        before = now
                        if (now >= 1f) break
                    }
                }
                // An explicit jump may have spent even its final frame using an estimate
                // (uneven items, or a page arriving). Finish against the measured tail.
                if (seekingEnd && following && list.canScrollForward && distanceFromEnd() > END_SLACK) settleAtEnd()
            } finally {
                if (glide === coroutineContext[Job]) {
                    glide = null
                    glideTarget = null
                }
            }
        }
    }

    private fun viewportHeight(): Float = list.layoutInfo.visibleHeight.toFloat()

    /** The height in which items show, above the padding that keeps them clear of what covers the list's bottom. */
    private val LazyListLayoutInfo.visibleHeight: Int get() = viewportSize.height - afterContentPadding + space

    /** How far the end of the content, short of [space], is below the viewport, estimated from item sizes when it is not laid out. */
    fun distanceFromEnd(): Float {
        val info = list.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull() ?: return 0f
        val unseen = info.totalItemsCount - 1 - last.index
        return (last.offset + last.size + info.afterContentPadding - space - info.viewportEndOffset).toFloat() + unseen * averageSize()
    }

    /**
     * How far following goes from here: to the end, unless content that
     * arrives brings the end below the newest response's top, where it then
     * stops following, as it would have had the content come at once.
     */
    private fun followDistance(): Float {
        val end = distanceFromEnd()
        val top = if (seekingEnd) null else responseTop()
        if (top == null || top < 0f || top >= end) return end
        following = false
        glideTarget = ::responseTop
        return top
    }

    /** How far the newest response's top, less [margin], is below the viewport's top, or null without one. */
    private fun responseTop(): Float? {
        val index = response() ?: return null
        val info = list.layoutInfo
        val visible = info.visibleItemsInfo
        val first = visible.firstOrNull() ?: return null
        val item = visible.find { it.index == index }
        val top = when {
            item != null -> item.offset
            index < first.index -> return -1f
            else -> visible.last().let { it.offset + it.size } + (index - visible.last().index - 1) * averageSize().toInt()
        }
        return top - info.viewportStartOffset - margin
    }

    private fun averageSize(): Float {
        val visible = list.layoutInfo.visibleItemsInfo
        return if (visible.isEmpty()) 0f else visible.sumOf { it.size }.toFloat() / visible.size + list.layoutInfo.mainAxisItemSpacing
    }

    /**
     * Folds closing at the same time, and where they take the view: whether
     * it was [heading] for the end or a response as they began, the share of
     * each step it moves, forward when positive, once known, how far the end
     * lay [below] the view then, how far they have [shrunk] and the view has
     * [moved] since, whether following is to [follow] once they have closed,
     * and whether the reader [steered] the view meanwhile.
     */
    private class FoldBatch(val heading: Boolean) {
        var by = 0f
        var rate = Float.NaN
        var below = 0f
        var shrunk = 0f
        var moved = 0f
        var follow: Boolean? = null
        var steered = false
    }

    /** Settles where [closing] takes the view, from where it is as the folds start to close. */
    private fun plan(closing: FoldBatch) {
        val by = closing.by
        if (by <= 0f) {
            closing.rate = 0f
            return
        }
        val room = -list.dispatchRawDelta(-by)
        if (room > 0f) list.dispatchRawDelta(room)
        closing.below = max(0f, distanceFromEnd())
        val end = closing.below - by
        val info = list.layoutInfo
        // Past what is laid out, the end is a guess, which is no reason to move back.
        val guessed = info.visibleItemsInfo.lastOrNull()?.index != info.totalItemsCount - 1
        val target = when {
            !closing.heading -> -by
            end < 0f && guessed -> 0f
            end < 0f || seekingEnd -> end
            else -> followStep(end, responseTop()?.minus(by), viewportHeight()).also { closing.follow = it.follow }.by
        }
        closing.rate = max(target, -room) / by
    }

    private companion object {
        const val END_SLACK = 2f

        /** How far the view's position rounds as it moves, which is no step to glide. */
        const val PIXEL = 1f
    }
}

/**
 * This spec, telling [onMove] whenever it moves the view, as it does when
 * keyboard focus goes to an item out of view. Such moves are the reader's.
 */
fun BringIntoViewSpec.reporting(onMove: () -> Unit): BringIntoViewSpec {
    val spec = this
    return object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
            spec.calculateScrollDistance(offset, size, containerSize).also { if (it != 0f) onMove() }
    }
}

/** How long a glide takes, in milliseconds. */
const val GLIDE_MILLIS = 320f
