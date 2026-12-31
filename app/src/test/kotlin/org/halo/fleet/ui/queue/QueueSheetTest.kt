package org.halo.fleet.ui.queue

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.activity.ComponentActivity
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.WithComposer
import org.halo.fleet.ui.composer.AgentComposer
import org.halo.fleet.ui.composer.Composer
import org.halo.fleet.ui.composer.DraftStore
import org.halo.fleet.ui.composer.AttachmentRef
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.conversation.TurnState
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Opening, reordering, removing and editing queued messages, as Fleet Web's queue view does. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class QueueSheetTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val writes = mutableListOf<WriteOperation>()
    private var answer: suspend (WriteOperation) -> ApiResponse = { ApiResponse(null, null) }
    private val composer by lazy {
        Composer(
            scope,
            DraftStore(File(folder.root, "drafts.json"), scope),
            write = { error("Editing must not send a new message") },
            upload = { _, _ -> "42" },
            discardUpload = {},
            isDeleted = { false },
            removals = emptyFlow(),
        )
    }
    private val queues by lazy {
        MessageQueues(
            scope,
            write = { operation ->
                writes += operation
                answer(operation).also { make(operation) }
            },
            // The confirming read finds Fleet as the test left it.
            read = { ApiResponse(JsonArray(emptyList()), "0") },
            messages = composer.messages,
            onRead = { _, _ -> },
            removals = emptyFlow(),
        )
    }

    /** The queue as Fleet reports it. */
    private val chat = ChatState(load = LoadState.Ready).apply {
        queued = listOf(
            queued("1", "Then update the changelog"),
            queued("2", "Compare these", images = 2),
            queued("3", "The nightly build failed", call = "watch"),
        )
    }
    private var fleet: List<QueuedMessage>
        get() = chat.queued
        set(value) { chat.queued = value }

    @After
    fun stop() = scope.cancel()

    /** Makes a change as Fleet does, which reports the queue as it then is. */
    private fun make(operation: WriteOperation) {
        val id = operation.path.split("/")[4]
        val stashed = operation.path.startsWith("/agents/7/stash/")
        val list = if (stashed) chat.stash!! else fleet
        val message = list.single { it.id == id }
        val body = operation.body as? JsonObject
        val updated = when {
            operation.method == "DELETE" || operation.path.endsWith("/send") -> list - message
            operation.path.endsWith("/stash") -> {
                chat.stash = listOf(message.copy(id = body!!.getValue("id").jsonPrimitive.content)) + chat.stash!!
                list - message
            }
            operation.path.endsWith("/content") -> list.map {
                if (it.id == id) it.edited(body!!["content"]!!.jsonArray.map { block -> FleetJson.decodeFromJsonElement(ContentBlock.serializer(), block) }) else it
            }
            else -> {
                val before = body!!["before"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
                val rest = fleet - message
                val at = if (before == null) rest.size else rest.indexOfFirst { it.id == before }
                rest.take(at) + message + rest.drop(at)
            }
        }
        if (stashed) chat.stash = updated else fleet = updated
    }

    private val showingTrace = mutableStateOf(false)

    private fun show(editable: Boolean = true, trace: Boolean = false) {
        showingTrace.value = trace
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                AgentComposer(composer, "7", chat, known = editable, role = null, SampleConversation.images, queues, trace = showingTrace.value)
            }
        }
        compose.waitForIdle()
    }

    private fun stackLine(text: String) = compose.onNodeWithContentDescription(text, substring = true)

    private fun open(text: String) {
        stackLine(text).performClick()
        compose.waitForIdle()
    }

    private fun confirmRemoval() {
        compose.onNodeWithText("Remove queued message?").assertExists()
        compose.onAllNodesWithText("Remove").onLast().performClick()
    }

    @Test
    fun `queue offers Stash only with support and only for client messages`() {
        show(trace = true)
        open("Queued: Then update")
        compose.onNodeWithText("Stash").assertDoesNotExist()
        chat.stash = emptyList()
        compose.onNodeWithContentDescription("Browse stash", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Stash").assertExists()
        compose.onNodeWithText("The nightly build failed").performClick()
        compose.onNodeWithText("Stash").assertDoesNotExist()
        compose.onNodeWithText("Then update the changelog").performClick()
        compose.onNodeWithText("Stash").performClick()
        compose.waitForIdle()
        assertEquals("/agents/7/messages/1/stash", writes.single().path)
        compose.onNodeWithContentDescription("Browse stash, 1 stashed message").assertExists()
    }

    @Test
    fun `stash edits and releases leave an unrelated draft and its files alone`() {
        chat.stash = listOf(queued("8", "For later", images = 2))
        show()
        compose.onNode(hasSetTextAction()).performTextReplacement("My draft")
        compose.runOnIdle { composer.attachments.restore("7", listOf(AttachmentRef("9", "draft.png", 123))) }
        compose.onNodeWithContentDescription("Browse stash, 1 stashed message").performClick()
        compose.onNodeWithText("For later").performClick()
        compose.onNodeWithContentDescription("Move up").assertDoesNotExist()
        compose.onNodeWithText("Send now").assertExists()
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithText("Edit stashed message").assertExists()
        compose.onNodeWithContentDescription("Remove Image 1").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Edited")
        chat.load = LoadState.Failed(notFound = false)
        compose.onNodeWithText("Edit stashed message").assertExists()
        compose.onNodeWithText("Edited").assertExists()
        chat.load = LoadState.Ready
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Stashed messages").assertExists()
        compose.onNodeWithText("Edited").assertExists()
        assertEquals("/agents/7/stash/8/content", writes.single().path)
        assertEquals(listOf(ContentBlock.Text("Edited"), ContentBlock.Image("2")), chat.stash!!.single().content)
        chat.turn = TurnState(interruptible = true)
        compose.onNodeWithText("Steer").assertExists()
        compose.onNodeWithText("Queue").performClick()
        compose.onNodeWithText("Stashed messages").assertDoesNotExist()
        compose.onNodeWithContentDescription("Browse stash, 1 stashed message").assertDoesNotExist()
        compose.onNodeWithText("My draft").assertExists()
        compose.onNodeWithContentDescription("Remove draft.png").assertExists()
        assertEquals("/agents/7/stash/8/send", writes.last().path)
        assertEquals("queue", writes.last().body!!.jsonObject.getValue("mode").jsonPrimitive.content)
    }

    @Test
    fun `mixed media are previewable in a queued message`() {
        fleet = listOf(QueuedMessage("19", listOf(
            ContentBlock.Text("Preview these"), ContentBlock.Image("1"),
            ContentBlock.Attachment("80", "audio/mp4", "Meeting.m4a"),
            ContentBlock.Attachment("81", "video/mp4", "Screen.mp4"),
        )))
        show()
        open("Queued: Preview these")
        compose.onNodeWithContentDescription("Preview Image").assertExists()
        compose.onNodeWithContentDescription("Preview Meeting.m4a").assertExists()
        compose.onNodeWithContentDescription("Preview Screen.mp4").assertExists()
    }

    private val moves get() = writes.filter { it.path.endsWith("/moves") }.map { it.path.split("/")[4] to (it.body as JsonObject)["before"].let { before -> if (before is JsonNull) null else before?.jsonPrimitive?.content } }

    @Test
    fun `chat moves past a visible message but not the task behind it`() {
        fleet = listOf(fleet[0], queued("4", "Build started", call = "watch"), fleet[1], fleet[2])
        show()
        stackLine("Queued from a background task").assertDoesNotExist()
        open("Queued: Then update")
        compose.onNodeWithText("Background task").assertDoesNotExist()
        compose.onNodeWithContentDescription("Move down").performClick()
        compose.onNodeWithContentDescription("Move down").assertIsNotEnabled()
        assertEquals(listOf("1" to "3"), moves)
        assertEquals(listOf("4", "2", "1", "3"), fleet.map { it.id })

        fleet = fleet.filter { it.fromTask }
        compose.onNodeWithText("Queued messages").assertDoesNotExist()
        stackLine("Queued from a background task").assertDoesNotExist()
    }

    @Test
    fun `moving the top line from the keyboard stops before hidden messages`() {
        show()
        val line = stackLine("Queued: Then update")
        line.requestFocus()
        line.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionDown) } }
        compose.waitForIdle()
        assertEquals(listOf("1" to "3"), moves)
    }

    @Test
    fun `Trace keeps a tool-only queue editable`() {
        fleet = fleet.takeLast(1)
        show(trace = true)
        open("Queued from a background task: The nightly build failed")
        compose.onNodeWithText("Edit").assertExists()
        compose.onNodeWithText("Remove").performClick()
        confirmRemoval()
        compose.waitForIdle()
        assertEquals("/agents/7/messages/3", writes.single().path)
        assertTrue(fleet.isEmpty())
    }

    @Test
    fun `a tool edit waits in Trace and a failed save is recoverable there`() {
        val gate = CompletableDeferred<ApiResponse>()
        answer = { gate.await() }
        show(trace = true)
        open("Queued from a background task")
        compose.onNodeWithText("Edit").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Edited task")
        compose.onNodeWithText("Save").performClick()
        showingTrace.value = false
        compose.onNodeWithText("Edited task").assertDoesNotExist()
        compose.onNodeWithText("Edit queued message").assertDoesNotExist()
        gate.completeExceptionally(IOException("Connection lost"))
        compose.onNodeWithText("Review the edit in Trace.", substring = true).assertExists()

        showingTrace.value = true
        compose.onNodeWithText("Edited task").assertExists()
        answer = { ApiResponse(null, null) }
        compose.onNodeWithText("Retry").performClick()
        compose.waitForIdle()
        assertEquals(2, writes.size)
        assertEquals(writes.first(), writes.last())
    }

    @Test
    fun `each line in Trace says whose it is`() {
        show(trace = true)
        stackLine("Queued: Then update the changelog").assertExists()
        stackLine("Queued: Compare these, 2 images").assertExists()
        stackLine("Queued from a background task: The nightly build failed").assertExists()
    }

    @Test
    fun `a line opens the queue with its message whole and its actions`() {
        show(trace = true)
        open("Queued: Compare these")
        compose.onNodeWithText("Queued messages").assertExists()
        compose.onNodeWithText("Edit").assertExists()
        compose.onNodeWithText("Remove").assertExists()
        compose.onNodeWithContentDescription("Move up").assertIsEnabled()
        compose.onNodeWithContentDescription("Move down").assertIsEnabled()
        // A background task's message is marked in the queue too.
        compose.onNodeWithText("Background task").assertExists()
    }

    @Test
    fun `move buttons move a message one place, at once, and stop at the ends`() {
        show(trace = true)
        open("Queued: Then update")
        compose.onNodeWithContentDescription("Move up").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Move down").performClick()
        compose.waitForIdle()
        assertEquals(listOf("1" to "3"), moves)
        compose.onNodeWithContentDescription("Move down").performClick()
        compose.waitForIdle()
        assertEquals(listOf("1" to "3", "1" to null), moves)
        compose.onNodeWithContentDescription("Move down").assertIsNotEnabled()
    }

    @Test
    fun `screen readers move a message with actions, without dragging`() {
        show(trace = true)
        open("Queued: Compare these")
        val row = compose.onNodeWithText("Compare these").fetchSemanticsNode().let { node ->
            generateSequence(node) { it.parent }.first { it.config.getOrNull(SemanticsActions.CustomActions) != null }
        }
        val actions = row.config[SemanticsActions.CustomActions]
        assertEquals(listOf("Move up", "Move down"), actions.map { it.label })
        compose.runOnUiThread { actions.first { it.label == "Move up" }.action() }
        compose.waitForIdle()
        assertEquals(listOf("2" to "1"), moves)
    }

    /** Drags message [text] by its handle [by] pixels in [steps] moves, while [meanwhile] happens halfway. */
    private fun drag(text: String, by: Float, steps: Int = 10, meanwhile: () -> Unit = {}) {
        val row = compose.onNodeWithText(text)
        // The list scrolls at its edges for as long as a message is held, so time moves a frame at a time meanwhile.
        compose.mainClock.autoAdvance = false
        row.performTouchInput { down(centerRight + Offset(24.dp.toPx() + 4f, 0f)) }
        repeat(steps) { step ->
            if (step == steps / 2) meanwhile()
            row.performTouchInput { moveBy(Offset(0f, by / steps)) }
            repeat(2) { compose.mainClock.advanceTimeByFrame() }
        }
        row.performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    private fun bounds(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    @Test
    fun `dragging a message by its handle moves it before the message it was dropped above`() {
        fleet = fleet + queued("4", "Then tag the release")
        show(trace = true)
        open("Queued: Then update")
        // Closed again, so that every row is one line high.
        compose.onNodeWithText("Then update the changelog").performClick()
        compose.waitForIdle()
        // Past the middle of the third row, and not of the fourth.
        drag("Then update the changelog", passing("Then update the changelog", "The nightly build failed", "Then tag the release"))
        assertEquals(listOf("1" to "4"), moves)
        assertEquals(listOf("2", "3", "1", "4"), fleet.map { it.id })
    }

    /** How far [text]'s bottom edge goes to pass the middle of [past], and not of [next]. */
    private fun passing(text: String, past: String, next: String): Float {
        val third = bounds(past)
        return (third.center.y + bounds(next).top) / 2 + third.height / 2 - bounds(text).bottom
    }

    @Test
    fun `a chat drag uses the full queue when a task arrives during the drag`() {
        fleet = fleet.take(2) + queued("4", "Then tag the release")
        show()
        open("Queued: Then update")
        compose.onNodeWithText("Then update the changelog").performClick()
        compose.waitForIdle()
        val distance = passing("Then update the changelog", "Compare these", "Then tag the release")
        drag("Then update the changelog", distance) {
            fleet = fleet.take(2) + queued("3", "Build started", call = "watch") + fleet.last()
        }
        assertEquals(listOf("1" to "3"), moves)
        assertEquals(listOf("2", "1", "3", "4"), fleet.map { it.id })
    }

    @Test
    fun `one quick drag past several messages moves it past them all`() {
        fleet = fleet + queued("4", "Then tag the release")
        show(trace = true)
        open("Queued: Then update")
        compose.onNodeWithText("Then update the changelog").performClick()
        compose.waitForIdle()
        drag("Then update the changelog", passing("Then update the changelog", "The nightly build failed", "Then tag the release"), steps = 1)
        assertEquals(listOf("1" to "4"), moves)
    }

    @Test
    fun `a message that arrives during a drag can be passed, and the move names it`() {
        show(trace = true)
        open("Queued: Then update")
        compose.onNodeWithText("Then update the changelog").performClick()
        compose.waitForIdle()
        val distance = bounds("The nightly build failed").bottom - bounds("Then update the changelog").bottom + 400f
        drag("Then update the changelog", distance) { fleet = fleet + queued("4", "Then tag the release") }
        // One move, after the messages it passed, wherever the new one ended up.
        assertEquals("1", moves.single().first)
        val order = fleet.map { it.id }
        assertEquals(listOf("2", "3"), order.take(2))
        assertEquals(setOf("1", "4"), order.drop(2).toSet())
    }

    @Test
    fun `a drag that leaves a message where it was moves nothing, even when Fleet reorders meanwhile`() {
        show()
        open("Queued: Then update")
        compose.onNodeWithText("Then update the changelog").performClick()
        compose.waitForIdle()
        drag("Then update the changelog", 20f) { fleet = listOf(fleet[1], fleet[0], fleet[2]) }
        assertTrue(moves.isEmpty())
    }

    @Test
    fun `a removal dims the message until Fleet answers, and then it leaves`() {
        val gate = CompletableDeferred<ApiResponse>()
        answer = { gate.await() }
        show()
        open("Queued: Then update")
        compose.onNodeWithText("Remove").performClick()
        confirmRemoval()
        compose.waitForIdle()
        assertEquals("DELETE", writes.single().method)
        val line = stackLine("Queued: Then update").fetchSemanticsNode()
        assertEquals("Removing", line.config.getOrNull(SemanticsProperties.StateDescription))
        gate.complete(ApiResponse(null, null))
        compose.waitForIdle()
        stackLine("Queued: Then update").assertDoesNotExist()
    }

    @Test
    fun `an edit changes the text, keeps the images and shows at once`() {
        show()
        open("Queued: Compare these")
        compose.onNodeWithText("Edit").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Edit queued message").assertExists()
        compose.onNodeWithContentDescription("Remove Image 2").assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("Compare these two")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()

        val edit = writes.single()
        assertEquals("/agents/7/messages/2/content", edit.path)
        val content = (edit.body as JsonObject)["content"]!!.jsonArray.map { it.jsonObject["type"]!!.jsonPrimitive.content }
        assertEquals(listOf("text", "image", "image"), content)
        compose.onNodeWithText("Edit queued message").assertDoesNotExist()
        stackLine("Queued: Compare these two, 2 images").assertExists()
    }

    @Test
    fun `Edit replaces the composer until Escape and never changes the draft`() {
        show()
        val field = compose.onNode(hasSetTextAction())
        field.performTextReplacement("My draft")
        compose.runOnIdle { composer.attachments.restore("7", listOf(AttachmentRef("3", "draft.png", 123))) }
        open("Queued: Compare these")
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithText("Queued messages").assertDoesNotExist()
        compose.onNodeWithText("My draft").assertDoesNotExist()
        compose.onNodeWithContentDescription("Remove draft.png").assertDoesNotExist()
        compose.onNodeWithContentDescription("Send message").assertDoesNotExist()
        field.assertIsFocused().performTextReplacement("Different text")
        compose.onNodeWithContentDescription("Remove Image 1").performClick()
        field.performKeyInput { pressKey(Key.Escape) }
        compose.onNodeWithText("My draft").assertExists()
        compose.onNodeWithContentDescription("Remove draft.png").assertExists()
        stackLine("Queued: Compare these, 2 images").assertExists()
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `removing one image is a change even without typing and Ctrl Enter saves it`() {
        show()
        open("Queued: Compare these")
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithContentDescription("Remove Image 1").performClick()
        compose.onNode(hasSetTextAction()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        stackLine("Queued: Compare these, 1 image").assertExists()
        assertEquals(listOf(ContentBlock.Text("Compare these"), ContentBlock.Image("2")), fleet[1].content)
        assertEquals("/agents/7/messages/2/content", writes.single().path)
    }

    @Test
    fun `an empty edit cannot save and back returns to the composer`() {
        show()
        open("Queued: Compare these")
        compose.onNodeWithText("Edit").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement(" ")
        compose.onNodeWithText("Save").assertIsEnabled()
        compose.onNodeWithContentDescription("Remove Image 1").performClick()
        compose.onNodeWithContentDescription("Remove Image 2").performClick()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        stackLine("Queued: Compare these, 2 images").assertExists()
        assertTrue(writes.isEmpty())
    }

    @Test
    @Config(qualifiers = "w360dp-h300dp-xxhdpi")
    fun `a failed edit with attachments leaves the field and Retry usable at large text`() {
        answer = { throw IOException("Connection lost") }
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                FleetTheme(lightColorScheme()) {
                    WithComposer(true, composer = {
                        AgentComposer(composer, "7", chat, known = true, role = null, SampleConversation.images, queues, trace = false)
                    }) { Box(Modifier.fillMaxSize()) }
                }
            }
        }
        open("Queued: Compare these")
        compose.onNodeWithText("Edit").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Updated")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Could not confirm the edit. Retry to confirm it.").assertExists()
        compose.onNode(hasSetTextAction()).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Retry").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(40.dp)
    }

    @Test
    fun `an edit whose result is uncertain says so, and Retry repeats it exactly`() {
        var fail = true
        answer = { if (fail) throw IOException("Connection lost") else ApiResponse(null, null) }
        show()
        open("Queued: Then update")
        compose.onNodeWithText("Edit").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextReplacement("Then update the docs")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Could not confirm the edit. Retry to confirm it.").assertExists()
        // The composer says it, not a short message too.
        assertNull(composer.messages.current)

        fail = false
        compose.onNodeWithText("Retry").performClick()
        compose.waitForIdle()
        assertEquals(2, writes.size)
        assertEquals(writes[0], writes[1])
        compose.onNodeWithText("Edit queued message").assertDoesNotExist()
    }

    @Test
    fun `changing the images after an uncertain save sends a new request`() {
        answer = { throw IOException("Connection lost") }
        show()
        open("Queued: Compare these")
        compose.onNodeWithText("Edit").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Compare these two")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Retry").assertExists()
        compose.onNodeWithContentDescription("Remove Image 1").performClick()
        answer = { ApiResponse(null, null) }
        compose.onNodeWithText("Save").performClick()
        stackLine("Queued: Compare these two, 1 image").assertExists()
        assertEquals(2, writes.size)
        assertNotEquals(writes[0].key, writes[1].key)
    }

    @Test
    fun `a failed move says so with Retry in reach, even in a long queue, which repeats it`() {
        var fail = true
        answer = { if (fail) throw IOException("Connection lost") else ApiResponse(null, null) }
        fleet = (1..30).map { queued("$it", "Queued message $it") }
        show()
        open("Queued: Queued message 30")
        compose.onNodeWithContentDescription("Move up").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Could not confirm the move. Retry to confirm it.").assertIsDisplayed()
        fail = false
        compose.onNodeWithText("Retry").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(2, writes.size)
        assertEquals(writes[0], writes[1])
    }

    @Test
    fun `a move button that reaches an end gives focus to the other one`() {
        fleet = fleet.take(2)
        show()
        open("Queued: Then update")
        val down = compose.onNodeWithContentDescription("Move down")
        down.requestFocus()
        down.performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Move up").assertIsFocused()
    }

    @Test
    fun `a focused message being removed keeps focus until it leaves, and then its neighbour takes it`() {
        val gate = CompletableDeferred<ApiResponse>()
        answer = { gate.await() }
        show(trace = true)
        open("Queued: Compare these")
        val remove = compose.onNodeWithText("Remove")
        remove.requestFocus()
        remove.performClick()
        confirmRemoval()
        compose.waitForIdle()
        compose.onNodeWithText("Compare these").assertIsFocused()
        gate.complete(ApiResponse(null, null))
        compose.waitForIdle()
        compose.onNodeWithText("The nightly build failed").assertIsFocused()
    }

    @Test
    fun `Escape closes the queue`() {
        show()
        open("Queued: Then update")
        val line = compose.onNodeWithText("Then update the changelog")
        line.requestFocus()
        line.performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
        compose.onNodeWithText("Queued messages").assertDoesNotExist()
    }

    @Test
    fun `cancelling an edit gives up its uncertain save, even after typing`() {
        answer = { throw IOException("Connection lost") }
        show()
        open("Queued: Then update")
        compose.onNodeWithText("Edit").performClick()
        compose.waitForIdle()
        val field = compose.onNode(hasSetTextAction())
        field.performTextReplacement("Then update the docs")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        field.performTextReplacement("Then update the docs and the changelog")
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertNull(queues.of("7").failed(QueueChangeKind.Edit, "1"))
    }

    @Test
    fun `an edit whose message leaves while it saves ends once the save fails`() {
        val gate = CompletableDeferred<ApiResponse>()
        answer = { gate.await() }
        show()
        open("Queued: Then update")
        compose.onNodeWithText("Edit").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextReplacement("Then update the docs")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        fleet = fleet.drop(1)
        compose.waitForIdle()
        compose.onNodeWithText("Edit queued message").assertExists()
        gate.completeExceptionally(IOException("Connection lost"))
        compose.waitForIdle()
        compose.onNodeWithText("Edit queued message").assertDoesNotExist()
    }

    @Test
    fun `a message whose turn starts leaves its edit`() {
        show()
        open("Queued: Then update")
        compose.onNodeWithText("Edit").performClick()
        compose.waitForIdle()
        fleet = fleet.drop(1)
        compose.waitForIdle()
        compose.onNodeWithText("Edit queued message").assertDoesNotExist()
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `a subagent's queue opens but can't be changed`() {
        show(editable = false)
        open("Queued: Compare these")
        compose.onNodeWithText("A subagent’s queued messages can’t be changed.").assertExists()
        compose.onNodeWithText("Edit").assertDoesNotExist()
        compose.onNodeWithContentDescription("Move down").assertDoesNotExist()
    }
}
