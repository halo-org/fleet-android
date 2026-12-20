package org.halo.fleet.ui.conversation

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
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
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.SilenceMediaSource
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.back.WindowPages
import org.halo.fleet.ui.composer.Attachment
import org.halo.fleet.ui.composer.AttachmentStatus
import org.halo.fleet.ui.composer.AttachmentTiles
import org.halo.fleet.ui.sampleMedia
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.theme.fleetColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    private var opened by mutableStateOf<OpenedGallery?>(null)

    private fun show(start: Int = 0, ids: List<String> = listOf("1", "3", "4")) {
        opened = OpenedGallery(ids.map(::GalleryItem), start)
        compose.setContent {
            FleetTheme(fleetColorScheme(dark = false)) {
                WindowPages {
                    Box(Modifier.fillMaxSize())
                    opened?.let { GalleryViewer(it, SampleConversation.images, onClose = { opened = null }) }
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
    fun `short clips have no skip buttons and progress follows successive frames within a second`() {
        val file = ContentBlock.Attachment("8", "video/mp4", "Clip.mp4")
        var position = 200L
        val images = sampleMedia(file, "gallery", playing = true, short = true) { position }
        compose.mainClock.autoAdvance = false
        compose.setContent { GalleryVideo(file, images, "gallery") }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithContentDescription("Skip", substring = true).assertDoesNotExist()
        compose.onNodeWithText("0:01").assertExists()
        val seek = compose.onNodeWithContentDescription("Seek")
        // Each frame presents the position sampled on the preceding one.
        repeat(5) {
            val expected = position / 1000f
            position += 16L
            compose.mainClock.advanceTimeByFrame()
            val value = seek.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
            assertEquals(expected, value, 0.001f)
        }
    }

    @Test
    fun `controls hide during playback and a tap shows them again`() {
        val file = ContentBlock.Attachment("8", "video/mp4", "Clip.mp4")
        val images = sampleMedia(file, "gallery", playing = true)
        compose.mainClock.autoAdvance = false
        compose.setContent { GalleryVideo(file, images, "gallery") }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithContentDescription("Skip back 5 seconds").assertExists()
        compose.onNodeWithContentDescription("Skip forward 15 seconds").assertExists()
        compose.onNodeWithContentDescription("Seek").assertExists()
        compose.mainClock.advanceTimeBy(4_000)
        compose.onNodeWithContentDescription("Seek").assertDoesNotExist()
        compose.onNodeWithContentDescription("Show playback controls").performClick()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithContentDescription("Seek").assertExists()
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test
    fun `a lone video opens the viewer directly and closing it stops playback`() {
        val file = ContentBlock.Attachment("8", "video/mp4", "Clip.mp4")
        val images = BlobImages(
            fetch = { error("Not an image") },
            mediaSource = { SilenceMediaSource.Factory().setDurationUs(60_000_000).createMediaSource() },
        )
        compose.setContent {
            FleetTheme(fleetColorScheme(dark = false)) {
                WindowPages {
                    Gallery(listOf(GalleryItem("8", file)), images, MaterialTheme.shapes.large) { opened = it }
                    opened?.let { GalleryViewer(it, images, onClose = { opened = null }) }
                }
            }
        }
        compose.runOnIdle { check(images.playback == null) }
        compose.onNodeWithContentDescription("Play Clip.mp4").performClick()
        val playback = compose.runOnIdle { checkNotNull(images.playback).also { it.player.pause() } }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(4_000)
        compose.onNodeWithContentDescription("Hide playback controls").performTouchInput { click(Offset(20f, 20f)) }
        compose.onNodeWithContentDescription("Seek").assertDoesNotExist()
        compose.onNodeWithContentDescription("Show playback controls").performClick()
        compose.onNodeWithContentDescription("Seek").assertExists()
        compose.onNodeWithContentDescription("Playback speed").performClick()
        compose.runOnIdle {
            assertEquals(opened?.key, playback.owner.host)
            assertEquals(1.25f, playback.player.playbackParameters.speed)
        }
        compose.onNodeWithContentDescription("Close player").performClick()
        compose.runOnIdle { check(images.playback == null) }
        compose.onNodeWithContentDescription("Play Clip.mp4").assertExists()
        compose.onNodeWithContentDescription("Seek").assertDoesNotExist()
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test
    fun `a draft video opens in the same viewer without a save action`() {
        val file = Attachment("Clip.mp4", 1024, null, null, AttachmentStatus.Ready("8"), "video/mp4")
        val images = BlobImages(
            fetch = { error("Not an image") },
            mediaSource = { SilenceMediaSource.Factory().setDurationUs(60_000_000).createMediaSource() },
        )
        compose.setContent {
            WindowPages { AttachmentTiles(listOf(file), images, enabled = true, onRetry = {}, onRemove = {}) }
        }
        compose.onNodeWithContentDescription("Play Clip.mp4").performClick()
        compose.runOnIdle { assertEquals("8", images.playback?.owner?.blobId) }
        compose.onNodeWithContentDescription("Save file").assertDoesNotExist()
        compose.onNodeWithContentDescription("Close player").performClick()
        compose.runOnIdle { check(images.playback == null) }
    }

    @Test
    fun `a video link shows a full size poster and waits for play`() {
        val images = BlobImages(fetch = { error("Not an image") }, mediaType = { "video/mp4" })
        val gallery = OpenedGallery(listOf(GalleryItem("8")), 0, link = true)
        compose.setContent { GalleryViewer(gallery, images, onClose = {}) }
        compose.onNodeWithContentDescription("Close player").assertExists()
        compose.onNodeWithContentDescription("Play Video").assertExists()
        compose.onNodeWithContentDescription("Save file").assertExists()
        compose.runOnIdle { check(images.playback == null) }
    }

    @Test
    fun `restoring a gallery keeps its page and leaves a swiped-to video stopped`() {
        val items = listOf(GalleryItem("1"), GalleryItem("8", ContentBlock.Attachment("8", "video/mp4", "Clip.mp4")))
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            FleetTheme(fleetColorScheme(dark = false)) {
                WindowPages {
                    var viewing by rememberGallery()
                    Gallery(items, SampleConversation.images, MaterialTheme.shapes.large, { viewing = it })
                    viewing?.let { GalleryViewer(it, SampleConversation.images, onClose = { viewing = null }) }
                }
            }
        }
        compose.onNodeWithContentDescription("Image 1 of 2").performClick()
        touch { swipeLeft() }
        compose.onNodeWithText("2 of 2").assertExists()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("2 of 2").assertExists()
        compose.onNodeWithContentDescription("Play Clip.mp4").assertExists()
    }

    @Test
    fun `swiping from an image to a video leaves it ready to play even without a poster`() {
        val items = listOf(GalleryItem("1"), GalleryItem("8", ContentBlock.Attachment("8", "video/mp4", "Bird.mp4")))
        val images = BlobImages(fetch = { error("No image") }, poster = { error("No thumbnail") })
        compose.setContent {
            FleetTheme(fleetColorScheme(dark = false)) {
                WindowPages {
                    Gallery(items, images, MaterialTheme.shapes.large, { opened = it })
                    opened?.let { GalleryViewer(it, images, onClose = { opened = null }) }
                }
            }
        }
        compose.onNodeWithContentDescription("Image 1 of 2").performClick()
        compose.onNodeWithText("Image unavailable").performTouchInput { swipeLeft(startX = centerX, endX = -1000f) }
        compose.onNodeWithText("2 of 2").assertExists()
        compose.onNodeWithContentDescription("Play Bird.mp4").assertExists()
        compose.onNodeWithContentDescription("Save file").assertExists()
        compose.runOnIdle { check(images.playback == null) }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `a tap plays the chosen video and swiping away stops it without playing its neighbour`() {
        val items = listOf("7", "8").map { GalleryItem(it, ContentBlock.Attachment(it, "video/mp4", "$it.mp4")) }
        val images = BlobImages(
            fetch = { error("Not an image") },
            mediaSource = { SilenceMediaSource.Factory().setDurationUs(60_000_000).createMediaSource() },
        )
        compose.setContent {
            FleetTheme(fleetColorScheme(dark = false)) {
                WindowPages {
                    Gallery(items, images, MaterialTheme.shapes.large, { opened = it })
                    opened?.let { GalleryViewer(it, images, onClose = { opened = null }) }
                }
            }
        }
        compose.onNodeWithContentDescription("Video 2 of 2").performClick()
        compose.onNodeWithText("2 of 2").assertExists()
        val player = compose.runOnIdle {
            val playback = checkNotNull(images.playback)
            assertEquals("8", playback.owner.blobId)
            playback.player.also { it.pause() }
        }
        compose.waitUntilExactlyOneExists(hasContentDescription("Seek") and isEnabled(), 5_000)
        val before = compose.runOnIdle { player.currentPosition }
        val seek = compose.onNodeWithContentDescription("Seek")
        seek.performTouchInput {
            down(Offset(width * 0.15f, centerY))
            moveTo(center)
            moveTo(Offset(width * 0.8f, centerY))
        }
        compose.runOnIdle { assertEquals(before, player.currentPosition) }
        seek.performTouchInput { up() }
        compose.runOnIdle { assertTrue(player.currentPosition in 40_000L..55_000L) }
        compose.onNodeWithText("2 of 2").assertExists()
        compose.onNodeWithText("8.mp4").performTouchInput { swipeRight(startX = centerX, endX = 1400f) }
        compose.onNodeWithText("1 of 2").assertExists()
        compose.runOnIdle { check(images.playback == null) }
        compose.onNodeWithContentDescription("Play 7.mp4").performClick()
        compose.runOnIdle { check(images.playback?.owner?.blobId == "7") }
        compose.onNodeWithContentDescription("Close player").performClick()
        compose.runOnIdle { check(images.playback == null) }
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
        opened = OpenedGallery(listOf("1", "3", "4").map(::GalleryItem), 0)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("1 of 3").assertExists()
    }
}
