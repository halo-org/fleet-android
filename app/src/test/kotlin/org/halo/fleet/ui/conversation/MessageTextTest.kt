package org.halo.fleet.ui.conversation

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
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
    fun `code without a language starts at the top, with Copy beside its first line`() {
        show { MarkdownBlocks(parseMarkdown("### Example\n\n    cache(config)")) }

        val code = compose.onNodeWithText("cache(config)").getUnclippedBoundsInRoot()
        val copy = compose.onNodeWithContentDescription("Copy code").getUnclippedBoundsInRoot()
        assertTrue("Copy is beside the code", copy.left >= code.right)
        assertTrue("the code starts beside Copy, not below it", code.top < copy.bottom)
    }

    @Test
    fun `Copy goes below code too narrow to share a row with it`() {
        show { Box(Modifier.width(44.dp)) { MarkdownBlocks(parseMarkdown("    cache(config)")) } }

        val code = compose.onNodeWithText("cache(config)").getUnclippedBoundsInRoot()
        val copy = compose.onNodeWithContentDescription("Copy code").getUnclippedBoundsInRoot()
        assertEquals(44.dp, code.right - code.left)
        assertTrue("Copy is below the code", copy.top >= code.bottom)
    }

    private fun finished(key: String, text: String) = ChatItem.AgentReply(key, parseMarkdown(text), copyText = text)

    private fun clip() = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text

    @Test
    fun `every finished reply shows its copy button`() {
        show {
            Column {
                ChatItemView(finished("event:1", "Earlier notes"), images, onOpenImage = {})
                ChatItemView(finished("event:2", "Latest notes"), images, onOpenImage = {})
            }
        }

        val buttons = compose.onAllNodesWithContentDescription("Copy response")
        assertEquals(2, buttons.fetchSemanticsNodes().size)
        buttons[0].performClick()
        compose.waitForIdle()
        assertEquals("Earlier notes", clip())
    }

    @Test
    fun `a long-press copies any reply`() {
        show { ChatItemView(finished("event:1", "Earlier **notes**"), images, onOpenImage = {}) }

        compose.onNodeWithText("Earlier notes").performTouchInput { longClick() }
        compose.onNodeWithText("Copy").performClick()
        compose.waitForIdle()

        assertEquals("Earlier **notes**", clip())
        compose.onNodeWithText("Copy").assertDoesNotExist()
    }

    @Test
    fun `a reply's menu fades out where it opened`() {
        show { ChatItemView(finished("event:1", "Earlier notes"), images, onOpenImage = {}) }
        compose.onNodeWithText("Earlier notes").performTouchInput { longClick(center) }
        compose.waitForIdle()
        val opened = compose.onNodeWithText("Copy").fetchSemanticsNode().positionOnScreen

        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Copy").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        assertEquals(opened, compose.onNodeWithText("Copy").fetchSemanticsNode().positionOnScreen)
        compose.mainClock.autoAdvance = true
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `a right click opens a reply's menu at the pointer, without a tick`() {
        val haptics = mutableListOf<HapticFeedbackType>()
        show {
            CompositionLocalProvider(
                LocalHapticFeedback provides object : HapticFeedback {
                    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                        haptics += hapticFeedbackType
                    }
                },
            ) {
                ChatItemView(finished("event:1", "Earlier notes"), images, onOpenImage = {})
            }
        }

        compose.onNodeWithText("Earlier notes").performMouseInput { rightClick(Offset(40f, 10f)) }
        compose.onNodeWithText("Select text").assertExists()
        compose.onNodeWithText("Copy").performClick()
        compose.waitForIdle()

        assertEquals("Earlier notes", clip())
        assertEquals(emptyList<HapticFeedbackType>(), haptics)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `screen readers can copy a reply as an action on it`() {
        show { ChatItemView(finished("event:1", "Earlier notes"), images, onOpenImage = {}) }

        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
            .performCustomAccessibilityActionWithLabel("Copy response")
        compose.waitForIdle()

        assertEquals("Earlier notes", clip())
    }

    @Test
    fun `Select text shows the reply on its own to select from`() {
        show { ChatItemView(finished("event:1", "Deploy notes for the release"), images, onOpenImage = {}) }

        compose.onNodeWithText("Deploy notes for the release").performTouchInput { longClick() }
        compose.onNodeWithText("Select text").performClick()
        compose.waitForIdle()
        val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size

        compose.onAllNodesWithText("Deploy notes for the release")[1].performTouchInput { longClick() }
        compose.waitForIdle()

        // A selected word shows a handle at each end, each in a popup of its own.
        assertEquals(roots + 2, compose.onAllNodes(isRoot()).fetchSemanticsNodes().size)
    }
}
