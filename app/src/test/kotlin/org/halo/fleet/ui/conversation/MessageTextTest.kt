package org.halo.fleet.ui.conversation

import android.content.ClipboardManager
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Copying, selecting and scrolling the text of messages. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h800dp")
class MessageTextTest {

    @get:Rule
    val compose = createComposeRule()

    private val images = BlobImages(fetch = { error("No images") }, decoding = Dispatchers.Unconfined)

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { FleetTheme(lightColorScheme(), content) }
        compose.waitForIdle()
    }

    @Test
    fun `copying says Copied with a check for a second and a half`() {
        show { CopyButton({ "fun main() = Unit" }, "Copy code") }
        compose.mainClock.autoAdvance = false

        compose.onNodeWithContentDescription("Copy code").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithContentDescription("Copied").assertExists()
        val clipboard = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)
        assertEquals("fun main() = Unit", clipboard.primaryClip?.getItemAt(0)?.text)

        compose.mainClock.advanceTimeBy(1_400)
        compose.onNodeWithContentDescription("Copied").assertExists()
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithContentDescription("Copy code").assertExists()
    }

    @Test
    fun `a wide code block scrolls sideways on its own, and up and down with the conversation`() {
        val wide = "val line = \"" + "x".repeat(300) + "\""
        show {
            LazyColumn(Modifier.height(600.dp)) {
                item { MarkdownBlocks(parseMarkdown("```\n$wide\n```")) }
                items(40) { Text("Row $it", Modifier.height(48.dp)) }
            }
        }
        val code = compose.onNodeWithText(wide)
        fun scrolled() = code.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].value()
        assertEquals(0f, scrolled())
        val top = code.getUnclippedBoundsInRoot().top

        code.performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertTrue("the code scrolled sideways", scrolled() > 0f)
        assertEquals(top, code.getUnclippedBoundsInRoot().top)

        val row = compose.onNodeWithText("Row 2").getUnclippedBoundsInRoot()
        code.performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertTrue(compose.onNodeWithText("Row 2").getUnclippedBoundsInRoot().top < row.top)
    }

    @Test
    fun `a reply's text can be selected`() {
        show { ChatItemView(ChatItem.AgentReply("event:1", parseMarkdown("Deploy notes for the release"), copyText = null), images, onOpenImage = {}) }
        assertEquals(1, compose.onAllNodes(isRoot()).fetchSemanticsNodes().size)

        compose.onNodeWithText("Deploy notes for the release").performTouchInput { longClick() }
        compose.waitForIdle()

        // A selected word shows a handle at each end, each in a popup of its own.
        assertEquals(3, compose.onAllNodes(isRoot()).fetchSemanticsNodes().size)
    }
}
