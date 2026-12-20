package org.halo.fleet.ui.conversation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.SampleAudio
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AudioTimelineTest {
    private val motion = object : MotionDurationScale {
        override var scaleFactor by mutableFloatStateOf(1f)
    }

    @get:Rule
    val compose = createComposeRule(ComposeUiTestConfig(effectContext = motion))

    // The sample player holds a fixed position. Only the wave should change between frames.
    private fun trackMoves(): Boolean {
        val seek = compose.onNodeWithContentDescription("Seek")
        // The amplitude transition starts on the first draw after a press or a release.
        compose.mainClock.advanceTimeBy(64)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(600)
        val before = seek.captureToImage().asAndroidBitmap()
        compose.mainClock.advanceTimeBy(300)
        return !before.sameAs(seek.captureToImage().asAndroidBitmap())
    }

    @Test
    fun `playing audio animates except when held or motion is disabled`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { SampleAudio(ContentBlock.Attachment("1", "audio/mp4", "Note.m4a"), playing = true) }
        assertTrue(trackMoves())
        val seek = compose.onNodeWithContentDescription("Seek")
        seek.performTouchInput { down(center) }
        assertFalse(trackMoves())
        seek.performTouchInput { cancel() }
        assertTrue(trackMoves())
        motion.scaleFactor = 0f
        assertFalse(trackMoves())
    }
}
