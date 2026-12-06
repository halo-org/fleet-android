package org.halo.fleet.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import org.halo.fleet.sync.RoleSummary
import org.halo.fleet.ui.newagent.RolePicker
import org.halo.fleet.ui.trace.TraceState
import org.halo.fleet.ui.trace.WithTraceDetails
import org.halo.fleet.ui.trace.input
import org.halo.fleet.ui.trace.traceRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A swipe down that begins with a sheet's content scrolled stops at the
 * content's start, and only a new swipe from there moves the sheet.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class SheetCatchPointTest {

    @get:Rule
    val compose = createComposeRule()

    private var closed = false

    private val roles = (1..40).map { RoleSummary("role$it", "Role ${it.toString().padStart(2, '0')}") }

    private fun showRolePicker(selected: String) {
        compose.setContent {
            MaterialTheme {
                var open by remember { mutableStateOf(true) }
                if (open) {
                    RolePicker(roles, selected, wide = false, query = "", onQueryChange = {}, onChoose = {}, onDismiss = {
                        open = false
                        closed = true
                    })
                }
            }
        }
        compose.waitForIdle()
    }

    private fun showTraceDetails() {
        val trace = TraceState().apply {
            showing = true
            rows = traceRows(listOf(input("1", (1..200).joinToString("\n") { "Line $it" })))
            selected = "event:1"
        }
        compose.setContent {
            MaterialTheme {
                WithTraceDetails(trace, SampleConversation.images, emptyMap(), onOpenAgent = {}, onClose = { closed = true }) {
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        compose.waitForIdle()
    }

    private val content: SemanticsNodeInteraction
        get() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))

    private val scrolled: Float
        get() = content.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private val top: Float
        get() = content.fetchSemanticsNode().boundsInRoot.top

    private fun flingDown() {
        content.performTouchInput { swipeDown(startY = top + 10f, endY = bottom - 10f, durationMillis = 80) }
        compose.waitForIdle()
    }

    @Test
    fun `a fling down in a scrolled role list stops at its start, and the next one closes the sheet`() {
        showRolePicker(selected = "role8")
        assertTrue(scrolled > 0f)
        val opened = top

        flingDown()
        assertFalse(closed)
        assertEquals(0f, scrolled)
        assertEquals(opened, top)

        flingDown()
        assertTrue(closed)
    }

    @Test
    fun `a fling down in a role list at its start closes the sheet`() {
        showRolePicker(selected = "role1")
        assertEquals(0f, scrolled)
        flingDown()
        assertTrue(closed)
    }

    @Test
    fun `a fling down in scrolled Trace details stops at their start, and the next one moves the sheet`() {
        showTraceDetails()
        content.performTouchInput { swipeUp(startY = bottom - 10f, endY = top + 10f, durationMillis = 600) }
        compose.waitForIdle()
        content.performTouchInput { swipeUp(startY = centerY + 150f, endY = centerY - 150f, durationMillis = 600) }
        compose.waitForIdle()
        assertTrue(scrolled > 0f)
        val expanded = top

        flingDown()
        assertFalse(closed)
        assertEquals(0f, scrolled)
        assertEquals(expanded, top)

        flingDown()
        assertTrue(closed || top > expanded)
    }
}
