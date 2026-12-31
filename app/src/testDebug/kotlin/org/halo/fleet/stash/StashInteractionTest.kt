package org.halo.fleet.stash

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.conversation.ChatItem
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class StashInteractionTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var flow: StashFlow
    private lateinit var inputMode: InputModeManager

    private fun show(idle: Boolean = false, scene: Scene = Scene.Mixed) {
        val samples = examples(idle = idle, typing = true)
        val media = fixtureImages(RuntimeEnvironment.getApplication(), Dispatchers.Unconfined)
        compose.setContent {
            val scope = rememberCoroutineScope()
            inputMode = LocalInputModeManager.current
            flow = remember { StashFlow(samples.getValue("1"), scope, scene) }
            FleetTheme { StashDemo(mapOf("1" to flow), media) }
        }
    }

    @Test fun `saving released audio stays inside the demo`() {
        show()
        compose.onNodeWithContentDescription("Browse stash", substring = true).performClick()
        compose.onNodeWithText("Surf.mp3").performClick()
        compose.onNodeWithText("Steer").performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithContentDescription("Save file").performClick()
        compose.onNodeWithText("Saving files isn’t available in this demo.").assertIsDisplayed()
    }

    @Test fun `Escape from the draft closes the held delivery menu without sending`() {
        show()
        val draft = compose.onNode(hasSetTextAction())
        draft.performClick()
        compose.onNodeWithContentDescription("Send now.", substring = true).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithText("Stash").assertIsDisplayed()
        draft.performKeyInput { pressKey(Key.Escape) }
        compose.onNodeWithText("Stash").assertDoesNotExist()
        compose.onNodeWithText(DRAFT).assertIsDisplayed()
    }

    private val send get() = compose.onNodeWithContentDescription("Send now.", substring = true)

    @Test fun `tap steers and Alt Enter queues without a clock button`() {
        show()
        compose.onNodeWithContentDescription("Queue for the next turn").assertDoesNotExist()
        val draft = compose.onNode(hasSetTextAction())
        draft.performClick()
        draft.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.Enter) } }
        compose.mainClock.advanceTimeBy(1000)
        assertEquals(DRAFT, flow.queue.last().text)
        draft.performTextInput("Follow up")
        send.performClick()
        compose.mainClock.advanceTimeBy(1000)
        assertEquals("Follow up", (flow.sample.chat.history.last() as ChatItem.UserMessage).text)
    }

    @Test fun `plain hold leaves all three choices open and TalkBack can stash`() {
        show()
        val actions = send.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Steer", "Queue", "Stash"), actions.map { it.label })
        send.performTouchInput { longClick() }
        compose.onNodeWithText("Queue").assertIsDisplayed()
        compose.runOnIdle { actions.last().action() }
        compose.mainClock.advanceTimeBy(1000)
        assertEquals(DRAFT, flow.sample.stash.first().text)
        assertFalse(flow.hasDraft)
    }

    @Test fun `holding and sliding up one option stashes on release`() {
        show()
        send.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("Stash").assertIsDisplayed()
        send.performTouchInput {
            moveBy(Offset(0f, -68.dp.toPx()))
            up()
        }
        compose.mainClock.advanceTimeBy(1000)
        assertEquals(DRAFT, flow.sample.stash.first().text)
        assertFalse(flow.hasDraft)
    }

    @Test fun `idle offers Send and Stash on Shift F10 and as accessibility actions`() {
        show(idle = true)
        val actions = send.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Send", "Stash"), actions.map { it.label })
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        send.requestFocus().assertIsFocused()
        send.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F10) } }
        compose.onNodeWithText("Queue").assertDoesNotExist()
        compose.onNodeWithText("Stash").performClick()
        compose.mainClock.advanceTimeBy(1000)
        assertFalse(flow.sample.busy)
        assertEquals(DRAFT, flow.sample.stash.first().text)
    }

    @Test fun `dragging a queue row by its handle reorders and stash has no move actions`() {
        show(scene = Scene.Pair)
        val initial = flow.queue
        compose.onNodeWithContentDescription("Queued: 1 image", substring = true).performClick()
        val row = compose.onNodeWithText("Overlook.jpg")
        row.performClick()
        compose.mainClock.autoAdvance = false
        row.performTouchInput { down(centerRight + Offset(24.dp.toPx(), 0f)) }
        repeat(8) {
            row.performTouchInput { moveBy(Offset(0f, 10.dp.toPx())) }
            compose.mainClock.advanceTimeByFrame()
        }
        row.performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(initial[1], flow.queue[2])
        compose.runOnIdle { flow.open(Panel.Stash) }
        assertFalse(row.fetchSemanticsNode().config.contains(SemanticsActions.CustomActions))
        row.performClick()
        compose.onNodeWithContentDescription("Move up").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w740dp-h320dp-land-xxhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `lifting on Send never chooses an overlapping large text menu item`() {
        RuntimeEnvironment.setFontScale(2f)
        show(scene = Scene.Twelve)
        send.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1000)
        send.performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1000)
        assertTrue(flow.hasDraft)
        compose.onNodeWithText("Queue").assertExists()
    }

    private fun openWithKeyboard() {
        show(scene = Scene.Pair)
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithContentDescription("Queued: 1 image", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        // The modal sheet has its own input mode, independent of the activity.
        val root = compose.onNodeWithText("Overlook.jpg").fetchSemanticsNode().root as ViewRootForTest
        compose.runOnIdle { root.view.requestFocusFromTouch() }
    }

    @Test fun `Alt Up moves the focused queued message and stops at the top`() {
        openWithKeyboard()
        val second = flow.queue[1]
        val row = compose.onNodeWithText("Overlook.jpg").requestFocus()
        repeat(2) {
            row.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionUp) } }
            row.assertIsFocused()
            assertEquals(second, flow.queue.first())
        }
    }

    @Test fun `focus follows the other move button at the end and the next message after removal`() {
        openWithKeyboard()
        compose.onNodeWithContentDescription("Move up").requestFocus().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithContentDescription("Move down").assertIsFocused()
        compose.onNodeWithContentDescription("Move down").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Remove").requestFocus().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNode(hasText("Remove") and hasAnyAncestor(hasAnyDescendant(hasText("Remove queued message?"))))
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("Surf.mp3").assertIsFocused()
    }

    @Test fun `holding an expanded row at the bottom scrolls to the end`() = dragToEnd(12)

    @Test fun `one fast drag to the bottom scrolls to the end`() = dragToEnd(1)

    private fun dragToEnd(steps: Int) {
        show(scene = Scene.Pair)
        val first = flow.queue.first()
        compose.runOnIdle {
            val chat = flow.sample
            chat.queue += List(11) { chat.message(listOf(ContentBlock.Text("Trail $it"))) }
            flow.open(Panel.Queue, first.id)
        }
        val row = compose.onNodeWithText(TRAIL)
        val viewport = compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText(TRAIL)))
            .fetchSemanticsNode().boundsInRoot
        val distance = viewport.bottom - row.fetchSemanticsNode().boundsInRoot.center.y
        compose.mainClock.autoAdvance = false
        row.performTouchInput {
            down(centerRight + Offset(24.dp.toPx(), 0f))
        }
        repeat(steps) {
            row.performTouchInput { moveBy(Offset(0f, (distance - 4.dp.toPx()) / steps)) }
            compose.mainClock.advanceTimeByFrame()
        }
        repeat(240) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        row.performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(flow.queue.lastIndex, flow.queue.indexOf(first))
    }
}
