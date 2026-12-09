package org.halo.fleet.ui.back

import android.content.ContentResolver
import android.view.WindowManager
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.currentCompositeKeyHashCode
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.halo.fleet.R

/**
 * Shows the pages over the whole window that [content] opens with
 * [WindowPage], each in a window of its own. They are composed here, with
 * the locals they were opened with, so that a page stays as back takes it
 * away after whatever opened it has let it go. Back goes the moment it
 * commits, as between screens: the page plays out under a fading scrim
 * while [content], which it covered, settles into place and takes touches
 * at once.
 */
@Composable
fun WindowPages(content: @Composable () -> Unit) {
    val host = rememberWindowPageHost()
    WindowPages(host) { Box(Modifier.revealedBy(host), propagateMinConstraints = true) { content() } }
}

/**
 * Shows the pages that [content] opens with [WindowPage] in [host], as the
 * other [WindowPages] does, where the surface they cover is drawn
 * [revealedBy] the host itself, as a sheet's is.
 */
@Composable
fun WindowPages(host: WindowPageHost, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalWindowPages provides host, content = content)
    for (page in host.shown) key(page.key) { PageWindow(page, host) }
}

/** Remembers a [WindowPageHost]. */
@Composable
fun rememberWindowPageHost(): WindowPageHost {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    return remember(scope, resolver) { WindowPageHost(scope, resolver) }
}

/** Draws this surface as what back reveals under the pages of [host] as it takes them away. */
fun Modifier.revealedBy(host: WindowPageHost): Modifier = backReveal { host.over(null)?.preview }

/**
 * A page over the whole window showing [content], such as a focused editor
 * or an image, from when this enters the composition until it leaves.
 * Back, by gesture, key or button, calls [onBack], which should let the
 * page go. Back from the gesture previews it as back between screens does,
 * and where it is opened under [WindowPages], the page then plays out
 * however it was let go. Elsewhere it goes at once. [key] tells pages
 * opened from the same place apart: opened again as it leaves, a page
 * comes back as it was. What opens from the page, such as a sheet, belongs
 * in [content], so that it shows over the page.
 */
@Composable
fun WindowPage(key: Any, onBack: () -> Unit, content: @Composable () -> Unit) {
    val host = LocalWindowPages.current
    val locals = currentCompositionLocalContext
    if (host == null) {
        val scope = rememberCoroutineScope()
        val resolver = LocalContext.current.contentResolver
        val page = remember(scope, resolver) { OpenPage(key, content, onBack, locals, scope, resolver, settle = {}) }
        page.update(content, onBack, locals)
        PageWindow(page, host = null)
        return
    }
    // Where it was opened keeps its key, and so what it saves, the same when the activity is recreated.
    val pageKey = PageKey(currentCompositeKeyHashCode, key)
    val page = remember(host, pageKey) { host.open(pageKey, content, onBack, locals) }
    page.update(content, onBack, locals)
    DisposableEffect(host, page) {
        host.show(page)
        onDispose { page.letGo() }
    }
}

private val LocalWindowPages = staticCompositionLocalOf<WindowPageHost?> { null }

/** Where a page was opened, and what it shows there. */
private data class PageKey(val position: Long, val key: Any)

/** The pages that [WindowPages] shows, lowest first, which stay until they are let go and have played out. */
@Stable
class WindowPageHost internal constructor(private val scope: CoroutineScope, private val resolver: ContentResolver) {
    internal val shown = mutableStateListOf<OpenPage>()

    /** The page for [key]: the one leaving with that key, should there be one, opened again, or else a new one. */
    internal fun open(key: Any, content: @Composable () -> Unit, onBack: () -> Unit, locals: CompositionLocalContext): OpenPage {
        shown.find { it.key == key && !it.open }?.let { leaving ->
            leaving.reopen()
            return leaving
        }
        lateinit var page: OpenPage
        page = OpenPage(key, content, onBack, locals, scope, resolver, settle = { settle(page) })
        return page
    }

    internal fun show(page: OpenPage) {
        if (page !in shown) shown += page
    }

    /** The page over [page], or over what the pages cover where it is null. */
    internal fun over(page: OpenPage?): OpenPage? = shown.getOrNull(if (page == null) 0 else shown.indexOf(page) + 1)

    /** Removes [page] once it has been let go and is not playing out. */
    private fun settle(page: OpenPage) {
        if (!page.open && !page.leaving) shown -= page
    }
}

/**
 * A page [WindowPage] opened: what it shows, while whatever opened it holds
 * it [open], and as back takes it away, [leaving], with the [preview] it
 * is drawn with. [settle] hears when it has played out.
 */
@Stable
internal class OpenPage(
    val key: Any,
    content: @Composable () -> Unit,
    onBack: () -> Unit,
    locals: CompositionLocalContext,
    scope: CoroutineScope,
    resolver: ContentResolver,
    settle: () -> Unit,
) {
    var content by mutableStateOf(content)
    var onBack by mutableStateOf(onBack)
    var locals by mutableStateOf(locals)
    var open by mutableStateOf(true)
        private set
    var leaving by mutableStateOf(false)
    var preview: BackPreview? by mutableStateOf(null)
    val back = PageBack(this, scope, resolver, settle)

    fun update(content: @Composable () -> Unit, onBack: () -> Unit, locals: CompositionLocalContext) {
        this.content = content
        this.onBack = onBack
        this.locals = locals
    }

    /** Hears that whatever opened the page has let it go. */
    fun letGo() {
        open = false
        back.letGo()
    }

    /** Opens the page again as it leaves: it is back in place at once. */
    fun reopen() {
        open = true
        back.rest()
    }
}

/**
 * The window of [page], in [host] where it has one: drawn with the
 * preview of back that takes it away, over a scrim, and revealed by the
 * page over it. As it leaves it is hidden from accessibility services and
 * lets touches and focus through to the windows below.
 */
@Composable
private fun PageWindow(page: OpenPage, host: WindowPageHost?) {
    CompositionLocalProvider(page.locals) {
        val leaving = page.leaving
        Dialog(
            onDismissRequest = { page.onBack() },
            properties = DialogProperties(
                dismissOnBackPress = !leaving,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            val view = LocalView.current
            // The scrim is the page's own, as back between screens draws it, rather than the platform's dim, and sheets
            // opened from the page, which take their look from its theme, draw their own as they do over a screen. The
            // theme is the page's window's own, and set as it composes, before sheets composed with it make theirs.
            remember(view) { view.context.theme.apply { applyStyle(R.style.WindowPage, true) } }
            val window = (view.parent as? DialogWindowProvider)?.window
            DisposableEffect(window, leaving) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                val passing = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                window?.setFlags(if (leaving) passing else 0, passing)
                onDispose {}
            }
            PredictiveBackHandler(enabled = !leaving) { events ->
                val back = page.back
                val followed = back.begin()
                try {
                    events.collect { if (followed) back.move(it) }
                } catch (e: CancellationException) {
                    if (followed) back.cancel()
                    throw e
                }
                if (followed) back.commit()
            }
            val scrim = if (isSystemInDarkTheme()) DARK_SCRIM else LIGHT_SCRIM
            Box(
                Modifier
                    .fillMaxSize()
                    .backPreview(scrim) { page.preview }
                    .backReveal { host?.over(page)?.preview }
                    .then(if (leaving) Modifier.semantics { hideFromAccessibility() } else Modifier),
                propagateMinConstraints = true,
            ) { page.content() }
        }
    }
}

/**
 * Back on [page]: the gesture's preview, and once back goes, the page
 * playing out from where the gesture left it, or from the start without
 * one, as between screens. [settle] hears when it has played out.
 */
internal class PageBack(
    private val page: OpenPage,
    private val scope: CoroutineScope,
    private val resolver: ContentResolver,
    private val settle: () -> Unit,
) {
    private val velocity = GestureVelocity()
    private var motion: Job? = null
    private var animated = true
    private var startY = Float.NaN
    private var last: BackPreview? = null

    /** Starts following a gesture, unless back has already taken the page away and this one came before the page heard. */
    fun begin(): Boolean {
        if (page.leaving) return false
        motion?.cancel()
        animated = animationsOn(resolver)
        startY = Float.NaN
        last = null
        velocity.reset()
        return true
    }

    fun move(event: BackEventCompat) {
        if (startY.isNaN()) startY = event.touchY
        if (!animated) return
        velocity.add(event.progress, event.frameTimeMillis)
        last = BackPreview(event.progress, event.swipeEdge, drag(startY, event.touchY)).also { page.preview = it }
    }

    fun cancel() {
        val from = last ?: return
        motion = scope.launch {
            springBack(from, velocity.current()) { page.preview = it }
            page.preview = null
        }
    }

    /** Goes back at once, the page playing out from where the gesture left it, or without a preview however it is let go. */
    fun commit() {
        if (page.leaving) return
        val from = last
        if (from == null) {
            page.onBack()
            return
        }
        page.leaving = true
        play { playOut(from, velocity.currentEased()) { page.preview = it } }
        page.onBack()
        scope.launch {
            // Back may leave the page open, as to ask first, and then it stays.
            awaitRecomposed()
            if (page.open && page.leaving) rest()
        }
    }

    /** Plays the page out from the start, once whatever opened it has let it go, unless back already plays it out. */
    fun letGo() {
        if (page.leaving) return
        if (!animationsOn(resolver)) {
            settle()
            return
        }
        page.leaving = true
        play { popOut { page.preview = it } }
    }

    /** Puts the page back in place at once. */
    fun rest() {
        motion?.cancel()
        page.leaving = false
        page.preview = null
    }

    private fun play(out: suspend () -> Unit) {
        motion?.cancel()
        motion = scope.launch {
            out()
            page.leaving = false
            settle()
        }
    }
}
