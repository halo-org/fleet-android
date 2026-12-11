package org.halo.fleet.ui.conversation

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.back.WindowPages
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.theme.fleetColorScheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The viewer pages through a message's images. A drag turns the page
 * unless the image is zoomed in and has room to pan that way.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageViewerTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var opened by mutableStateOf<OpenedImages?>(null)

    private fun show(start: Int = 0, ids: List<String> = listOf("1", "3", "4")) {
        opened = OpenedImages(ids, start)
        compose.setContent {
            FleetTheme(fleetColorScheme(dark = false)) {
                WindowPages {
                    Box(Modifier.fillMaxSize())
                    opened?.let { ImageViewer(it, SampleConversation.images, onClose = { opened = null }) }
                }
            }
        }
        compose.waitForIdle()
    }

    // A zoomed image measures larger than its page, so each test touches it in one go.
    private fun touch(block: TouchInjectionScope.() -> Unit) {
        compose.onAllNodesWithContentDescription("Attached image").onFirst().performTouchInput(block)
        compose.waitForIdle()
    }

    private fun TouchInjectionScope.zoomIn() =
        pinch(center - Offset(20f, 0f), center - Offset(100f, 0f), center + Offset(20f, 0f), center + Offset(100f, 0f))

    private fun TouchInjectionScope.doubleTap(jitter: Offset) {
        repeat(2) {
            down(center)
            moveBy(jitter)
            up()
            advanceEventTime(50)
        }
        advanceEventTime(1_000)
    }

    @Test
    fun `it opens at the image tapped and says where that is among them`() {
        show(start = 1)
        compose.onNodeWithText("2 of 3").assertExists()
    }

    @Test
    fun `a swipe moves to the next image and back`() {
        show()
        touch { swipeLeft() }
        compose.onNodeWithText("2 of 3").assertExists()
        touch { swipeRight() }
        compose.onNodeWithText("1 of 3").assertExists()
    }

    @Test
    fun `a zoomed image pans under a swipe rather than turning the page`() {
        show()
        touch {
            zoomIn()
            swipeLeft(startX = centerX, endX = centerX - 100f)
        }
        compose.onNodeWithText("1 of 3").assertExists()
    }

    @Test
    fun `a swipe that brings a zoomed image to its edge stops there`() {
        show(start = 1)
        touch {
            zoomIn()
            swipeRight(startX = left, endX = left + width * 3f)
        }
        compose.onNodeWithText("2 of 3").assertExists()
    }

    @Test
    fun `a swipe from a zoomed image's edge turns the page`() {
        show(start = 1)
        touch {
            zoomIn()
            swipeRight(startX = left, endX = left + width * 3f)
            swipeRight()
        }
        compose.onNodeWithText("1 of 3").assertExists()
    }

    @Test
    fun `a zoomed image still narrower than the page lets a swipe turn it`() {
        show(ids = listOf(SampleConversation.NARROW_IMAGE, "1"))
        touch {
            zoomIn()
            swipeLeft()
        }
        compose.onNodeWithText("2 of 2").assertExists()
    }

    @Test
    fun `a double tap zooms in and another zooms out, though the finger moves a little`() {
        show()
        touch {
            doubleTap(jitter = Offset(1f, 0f))
            swipeLeft(startX = centerX, endX = centerX - 100f)
        }
        compose.onNodeWithText("1 of 3").assertExists()
        touch {
            doubleTap(jitter = Offset(1f, 0f))
            swipeLeft()
        }
        compose.onNodeWithText("2 of 3").assertExists()
    }

    @Test
    fun `back in the bar closes the viewer`() {
        show()
        compose.onNodeWithContentDescription("Close image").performClick()
        compose.waitForIdle()
        check(opened == null)
    }

    @Test
    fun `opening the first image again as the viewer closes on another opens at the first`() {
        show()
        touch { swipeLeft() }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Close image").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        opened = OpenedImages(listOf("1", "3", "4"), 0)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("1 of 3").assertExists()
    }
}
