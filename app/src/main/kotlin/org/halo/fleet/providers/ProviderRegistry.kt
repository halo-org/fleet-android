package org.halo.fleet.providers

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Runs [load] and passes its result to [apply], ignoring results overtaken by
 * a later run. Callers of overlapping runs all settle when the latest run
 * does, so each continues with the newest result. Use it from one thread.
 */
class Latest<T>(private val scope: CoroutineScope, private val load: suspend () -> T, private val apply: (T) -> Unit) {
    private var newest = 0
    private var pending: CompletableDeferred<T>? = null

    suspend fun run(): T {
        val run = ++newest
        val done = pending ?: CompletableDeferred<T>().also { pending = it }
        scope.launch {
            val result = try {
                Result.success(load())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (run != newest) return@launch
            pending = null
            result.fold(
                onSuccess = {
                    apply(it)
                    done.complete(it)
                },
                onFailure = { done.completeExceptionally(it) },
            )
        }
        return done.await()
    }
}

/**
 * The provider and plugin lists every provider page draws from, kept for the
 * session so a page opens with the last lists while newer ones load. Use it
 * from the main thread.
 */
@Stable
class ProviderRegistry(private val scope: CoroutineScope, val send: Send) {

    /** The newest lists, or null until they first load. */
    var lists: RegistryLists? by mutableStateOf(null)
        private set

    private val latest = Latest(scope, { loadLists(send) }, { lists = it })

    private var notice: String? = null
    private val failures = HashMap<String, Alert>()
    private var shown: ShownPage? = null

    /** Reads the lists again. Overlapping refreshes all end with the newest lists. */
    suspend fun refresh(): RegistryLists = latest.run()

    /** Refreshes in the background, for when nothing waits on the result. */
    fun refreshLater() {
        scope.launch { runCatching { refresh() } }
    }

    /** Runs [block] for the session rather than for a page, so a write outlives leaving the page it started on. */
    fun launch(block: suspend CoroutineScope.() -> Unit) = scope.launch(block = block)

    /** Leaves [message] for the next page that opens. */
    fun leaveNotice(message: String?) {
        notice = message
    }

    /**
     * Keeps an error that belongs to the provider [name]'s page until that
     * page next opens. Null clears it.
     */
    fun keepFailure(name: String, message: String?, attempt: String? = null) {
        if (message == null) failures.remove(name) else failures[name] = Alert(message, attempt)
    }

    /**
     * Notes that the provider [name]'s page is on screen, and that [alert]
     * shows its errors until [hidden] is called with the same [alert].
     */
    fun showing(name: String, alert: (String?) -> Unit) {
        shown = ShownPage(name, alert)
    }

    fun hidden(alert: (String?) -> Unit) {
        if (shown?.alert === alert) shown = null
    }

    /**
     * Shows an error of the provider [name] on its page, or keeps it for when
     * the page next opens. Null clears it.
     */
    fun showFailure(name: String, message: String?, attempt: String? = null) {
        val page = shown
        if (page?.provider == name) {
            page.current = message?.let { Alert(it, attempt) }
            page.alert(message)
        } else keepFailure(name, message, attempt)
    }

    /** A successful poll supersedes a lost callback response, not a newer notice or error. */
    fun clearAttemptFailure(name: String, attempt: String) {
        if (current(name)?.attempt == attempt) showFailure(name, null)
    }

    /** A secondary refresh must not replace the outcome of a sign-in. */
    fun refreshFailed(name: String, message: String) {
        if (current(name) == null) showFailure(name, message)
    }

    private fun current(name: String): Alert? = shown?.takeIf { it.provider == name }?.current ?: failures[name]

    private class Alert(val message: String, val attempt: String?)

    private class ShownPage(val provider: String, val alert: (String?) -> Unit) {
        var current: Alert? = null
    }

    /**
     * What an opening page shows first: the notice left for it, or for the
     * provider [name]'s page, the error kept for it. Both are taken.
     */
    fun takeAlert(provider: String? = null): String? {
        val failure = provider?.let(failures::remove)
        val alert = notice?.let { Alert(it, null) } ?: failure
        notice = null
        if (alert != null && shown?.provider == provider) shown?.current = alert
        return alert?.message
    }
}
