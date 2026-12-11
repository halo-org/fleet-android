package org.halo.fleet.ui.conversation

import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Scroll glides follow the system's animator duration scale, which “Remove animations” sets to 0. */
@RunWith(RobolectricTestRunner::class)
class GlideTest {

    @get:Rule
    val compose = createComposeRule()

    private class Scale(override val scaleFactor: Float) : MotionDurationScale

    private fun glide(scale: Float): Float {
        lateinit var scroll: ChatScroll
        lateinit var scope: CoroutineScope
        compose.setContent {
            val list = rememberLazyListState()
            scope = rememberCoroutineScope { Scale(scale) }
            scroll = remember { ChatScroll(list, scope, margin = 0f, latestDistance = 0f, response = { null }) }
            LazyColumn(state = list, modifier = Modifier.height(400.dp)) {
                items(100) { Text("Row $it", Modifier.height(50.dp)) }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { scope.launch { scroll.toLatest(smooth = true) } }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        return compose.runOnIdle { scroll.distanceFromEnd() }
    }

    @Test
    fun `a stopped glide leaves the view where it was`() {
        lateinit var scroll: ChatScroll
        lateinit var scope: CoroutineScope
        compose.setContent {
            val list = rememberLazyListState()
            scope = rememberCoroutineScope { Scale(1f) }
            scroll = remember { ChatScroll(list, scope, margin = 0f, latestDistance = 0f, response = { null }) }
            LazyColumn(state = list, modifier = Modifier.height(400.dp)) {
                items(100) { Text("Row $it", Modifier.height(50.dp)) }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { scope.launch { scroll.toLatest(smooth = true) } }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()

        compose.runOnUiThread { scroll.stopGlide() }
        val stopped = compose.runOnIdle { scroll.distanceFromEnd() }
        compose.mainClock.advanceTimeBy(500)

        assertEquals(stopped, compose.runOnIdle { scroll.distanceFromEnd() }, 0.5f)
        assertTrue(stopped > 100f)
    }

    @Test
    fun `focus that moves the view stops following, and focus already in view does not`() {
        var moved = 0
        val spec = object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = if (offset < 0f) offset else 0f
        }.reporting { moved++ }

        assertEquals(0f, spec.calculateScrollDistance(10f, 50f, 400f))
        assertEquals(0, moved)
        assertEquals(-20f, spec.calculateScrollDistance(-20f, 50f, 400f))
        assertEquals(1, moved)
    }

    @Test
    fun `content that arrives as a glide ends glides in too`() {
        lateinit var scroll: ChatScroll
        lateinit var scope: CoroutineScope
        val rows = mutableIntStateOf(100)
        compose.setContent {
            val list = rememberLazyListState()
            scope = rememberCoroutineScope { Scale(1f) }
            scroll = remember { ChatScroll(list, scope, margin = 0f, latestDistance = 0f, stepLimit = 10f, response = { null }) }
            LazyColumn(state = list, modifier = Modifier.height(400.dp)) {
                items(rows.intValue) { Text("Row $it", Modifier.height(50.dp)) }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { scope.launch { scroll.toLatest(smooth = true) } }
        repeat(18) { compose.mainClock.advanceTimeByFrame() }

        compose.runOnIdle { rows.intValue += 3 }
        val left = (1..40).map {
            compose.mainClock.advanceTimeByFrame()
            compose.runOnIdle { scroll.distanceFromEnd() }
        }

        val grown = left.first()
        assertTrue("$left", left.zipWithNext { before, after -> before - after }.max() < grown / 2)
        assertEquals(0f, left.last(), 1f)
    }

    @Test
    fun `with animations removed, going to the latest jumps there`() {
        assertEquals(0f, glide(scale = 0f), 1f)
    }

    @Test
    fun `with animations on, going to the latest glides there`() {
        assertTrue(glide(scale = 1f) > 100f)
    }
}
