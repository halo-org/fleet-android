package org.halo.fleet.ui

import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Each screen acts on the requests that came to it, once and in order, while it is started. */
@RunWith(RobolectricTestRunner::class)
class RequestsTest {

    private val scope = CoroutineScope(Dispatchers.Main)

    private class Screen(scope: CoroutineScope) : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.CREATED }
        val requests = ScreenRequests()
        val handled = mutableListOf<Request>()

        init {
            scope.launch { lifecycle.handleWhileStarted(requests.requests) { handled += it } }
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @After
    fun cancel() = scope.cancel()

    @Test
    fun aRequestWaitsForItsOwnScreenToStartWhateverElseIsInView() {
        val behind = Screen(scope).apply { lifecycle.currentState = Lifecycle.State.STARTED }
        val shown = Screen(scope)
        idle()

        // A shortcut's request arrives before the new screen it started has started.
        shown.requests.add(Request.OpenAgent("7"))
        idle()
        assertEquals(emptyList<Request>(), shown.handled)

        shown.lifecycle.currentState = Lifecycle.State.STARTED
        idle()
        assertEquals(listOf(Request.OpenAgent("7")), shown.handled)
        assertEquals(emptyList<Request>(), behind.handled)
    }

    @Test
    fun requestsMadeWhileStoppedAreEachHandledOnceInOrder() {
        val screen = Screen(scope).apply { lifecycle.currentState = Lifecycle.State.STARTED }
        idle()
        screen.requests.add(Request.NewAgent)
        idle()

        screen.lifecycle.currentState = Lifecycle.State.CREATED
        val share = Request.Share(agent = null, text = "https://example.com", images = emptyList())
        screen.requests.add(share)
        screen.requests.add(share)
        idle()
        screen.lifecycle.currentState = Lifecycle.State.STARTED
        idle()

        assertEquals(listOf(Request.NewAgent, share, share), screen.handled)
    }
}
