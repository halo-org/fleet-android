package org.halo.fleet.ui.back

import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation3.runtime.NavEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * How a page moves when a back gesture is let go of: both the page leaving
 * and the page it reveals carry on from where the gesture left them, frame
 * by frame, with no jump, and the revealed page settles into place.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class BackReleaseTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val backStack = mutableStateListOf(ROOT, BELOW, TOP)
    private lateinit var back: OnBackPressedDispatcher

    @Before
    fun animate() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            BackPreviewNavDisplay(
                backStack = backStack,
                onBack = { backStack.removeAt(backStack.lastIndex) },
                entryDecorators = emptyList(),
                sceneStrategies = emptyList(),
                transitionSpec = { ContentTransform(EnterTransition.None, ExitTransition.None) },
            ) { key ->
                NavEntry(key) { Box(Modifier.fillMaxSize().background(if (key == TOP) Color.Red else Color.Blue).testTag(key)) }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    /** Where a page is drawn, or null where it is not. */
    private fun bounds(tag: String): Rect? = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().singleOrNull()?.boundsInRoot

    /** How a page is drawn in one frame: its scale and how far its middle has moved. */
    private data class Pose(val scale: Float, val shiftX: Float, val shiftY: Float)

    private lateinit var window: Rect

    private fun pose(tag: String): Pose? = bounds(tag)?.let {
        Pose(it.width / window.width, it.center.x - window.center.x, it.center.y - window.center.y)
    }

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    /** A gesture from the left edge to [progress], over [millis], with the time of each event. */
    private fun swipe(progress: Float, millis: Long = 300) {
        window = bounds(TOP)!!
        val start = compose.mainClock.currentTime
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT, start)) }
        frame()
        val steps = 4
        for (step in 1..steps) {
            val event = BackEventCompat(0f, 800f, progress * step / steps, BackEventCompat.EDGE_LEFT, start + millis * step / steps)
            compose.runOnIdle { back.dispatchOnBackProgressed(event) }
            frame()
        }
    }

    /** The poses of the leaving and revealed pages in each frame after release, starting with the last frame of the gesture. */
    private fun release(): List<Pair<Pose?, Pose?>> {
        val frames = mutableListOf(pose(TOP) to pose(BELOW))
        compose.runOnIdle { back.onBackPressed() }
        repeat(40) {
            frame()
            frames += pose(TOP) to pose(BELOW)
        }
        return frames
    }

    /** Asserts both pages move from frame to frame without a jump, the leaving page until it has gone, and the revealed page settles. */
    private fun assertContinuous(frames: List<Pair<Pose?, Pose?>>) {
        val (gestureTop, gestureBelow) = frames[0]
        assertTrue("the revealed page is drawn under the gesture", gestureBelow != null)
        assertTrue("the revealed page starts smaller, ${gestureBelow!!.scale}", gestureBelow.scale < 0.99f)
        assertTrue("the leaving page is still drawn after release", frames[1].first != null)
        val firstMoved = frames.drop(1).first { it != frames[0] }
        assertTrue("the leaving page sets off from where the gesture left it", abs(firstMoved.first!!.shiftX - gestureTop!!.shiftX) <= 0.01f * window.width)
        assertTrue("the revealed page too", abs(firstMoved.second!!.shiftX - gestureBelow.shiftX) <= 0.01f * window.width)
        frames.zipWithNext().forEachIndexed { frame, (before, after) ->
            if (after.first != null) assertNoJump("leaving, frame $frame", before.first!!, after.first!!)
            assertNoJump("revealed, frame $frame", before.second!!, after.second!!)
        }
        assertTrue("the leaving page moves on", gestureTop.shiftX < frames.mapNotNull { it.first }.last().shiftX)
        val settled = frames.last().second!!
        assertEquals(1f, settled.scale, 0.001f)
        assertEquals(0f, settled.shiftX, 0.5f)
        assertEquals(listOf(ROOT, BELOW), backStack.toList())
    }

    /**
     * Within a frame a page moves no further than the system's easing
     * carries it at its fastest, under half of the way in a frame of the
     * 450 ms play-out, nor than a release's bounce shrinks it.
     */
    private fun assertNoJump(what: String, before: Pose, after: Pose) {
        assertTrue("$what: scale jumps from ${before.scale} to ${after.scale}", abs(after.scale - before.scale) <= 0.04f)
        assertTrue("$what: shift jumps from ${before.shiftX} to ${after.shiftX}", abs(after.shiftX - before.shiftX) <= 0.1f * window.width)
    }

    @Test
    fun `released partway, both pages carry on from where the gesture left them`() {
        swipe(progress = 0.3f)
        assertContinuous(release())
    }

    @Test
    fun `a quick swipe released early still plays out smoothly, the pages dipping a little and bouncing back`() {
        swipe(progress = 0.1f, millis = 40)
        val frames = release()
        assertContinuous(frames)
        assertTrue("the revealed page dips", frames.minOf { it.second!!.scale } < frames[0].second!!.scale - 0.01f)
    }

    @Test
    fun `released at the end of the gesture, the pages still settle rather than snap`() {
        swipe(progress = 1f)
        val frames = release()
        assertContinuous(frames)
        assertTrue("the leaving page plays out over several frames", frames.drop(1).take(4).all { it.first != null })
    }

    @Test
    fun `back again while one plays out goes back once more, from where the first went`() {
        swipe(progress = 0.5f)
        compose.runOnIdle { back.onBackPressed() }
        repeat(3) { frame() }
        compose.runOnIdle { back.onBackPressed() }
        repeat(40) { frame() }
        assertEquals(listOf(ROOT), backStack.toList())
    }

    @Test
    fun `a gesture cut short by another that is cancelled goes back once, and the pages settle`() {
        swipe(progress = 0.5f)
        compose.runOnIdle {
            back.onBackPressed()
            back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT))
            back.dispatchOnBackCancelled()
        }
        repeat(40) { frame() }
        assertEquals(listOf(ROOT, BELOW), backStack.toList())
        val below = pose(BELOW)!!
        assertEquals(1f, below.scale, 0.001f)
        assertEquals(0f, below.shiftX, 0.5f)
        assertEquals(null, pose(TOP))
    }
}

private const val ROOT = "root"
private const val TOP = "top"
private const val BELOW = "below"
