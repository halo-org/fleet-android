package org.halo.fleet.ui.conversation

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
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
    fun `with animations removed, going to the latest jumps there`() {
        assertEquals(0f, glide(scale = 0f), 1f)
    }

    @Test
    fun `with animations on, going to the latest glides there`() {
        assertTrue(glide(scale = 1f) > 100f)
    }
}
