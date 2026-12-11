package org.halo.fleet.ui

import android.net.Uri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel

/** Something asked of the app from outside it, such as by a notification, a launcher shortcut or a share. */
sealed interface Request {
    data class OpenAgent(val agent: String) : Request

    data object NewAgent : Request

    /** Content shared to the app: to the [agent] whose shortcut it was shared to, or else for a new agent. */
    data class Share(val agent: String?, val text: String?, val images: List<Uri>) : Request
}

/**
 * The requests made of one screen, by the intents that started it or came
 * to it. A shortcut or a share opens a new screen while another may still
 * be there, so each screen keeps its own, and each request is acted on by
 * the screen it came to, once, in order. They outlive a configuration
 * change, but not the process.
 */
class ScreenRequests : ViewModel() {
    private val pending = Channel<Request>(Channel.UNLIMITED)

    val requests: ReceiveChannel<Request> get() = pending

    fun add(request: Request) {
        pending.trySend(request)
    }
}

/**
 * Hands [requests] to [handle] one at a time while this screen is started.
 * [handle] does not suspend, so a request taken is never lost when the
 * screen stops, and those not yet taken wait for it to start again.
 */
suspend fun Lifecycle.handleWhileStarted(requests: ReceiveChannel<Request>, handle: (Request) -> Unit) {
    repeatOnLifecycle(Lifecycle.State.STARTED) {
        for (request in requests) handle(request)
    }
}
