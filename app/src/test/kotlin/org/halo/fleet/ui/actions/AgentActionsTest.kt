package org.halo.fleet.ui.actions

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.composer.ShortMessages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import org.halo.fleet.sync.RootSummary

/** The status menu's writes and dialogs against a fake Fleet that answers each request as told. */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentActionsTest {

    private val writes = mutableListOf<WriteOperation>()
    private val answers = ArrayDeque<suspend () -> ApiResponse>()
    private val reads = mutableListOf<String>()
    private var readAnswer: () -> ApiResponse = { ApiResponse(agentJson("Read back", "9"), "60") }
    private val removed = mutableListOf<String>()
    private val messages = ShortMessages()
    private var summaries = mapOf<String, AgentSummary>()

    private fun agentJson(title: String?, version: String) = buildJsonObject {
        put("id", "7")
        put("role", "assistant")
        put("title", title)
        put("metadata_version", version)
    }

    private fun TestScope.actions() = AgentActions(
        backgroundScope,
        write = { operation ->
            writes += operation
            (answers.removeFirstOrNull() ?: { ApiResponse(null, null) })()
        },
        read = { path ->
            reads += path
            readAnswer()
        },
        removeTree = { removed += it },
        summaries = { summaries[it] },
        messages = messages,
    )

    private val ready = RootSummary(id = "7", role = "assistant", title = "Draft", inbox = Inbox.PENDING, version = "30", metadataVersion = "5")

    private val WriteOperation.json get() = body as JsonObject

    @Test
    fun `inbox changes send the state with the summary's version, and settling moves on`() = runTest {
        val actions = actions()
        val left = mutableListOf<LeftInbox>()
        backgroundScope.launch { actions.left.collect { left += it } }
        runCurrent()

        actions.setInbox(ready, Inbox.SETTLED)
        runCurrent()

        val sent = writes.single()
        assertEquals("/agents/7/inbox", sent.path)
        assertEquals("PUT", sent.method)
        assertEquals("30", sent.version)
        assertEquals(buildJsonObject { put("state", "settled") }, sent.body)
        assertEquals(listOf(LeftInbox("7")), left)
        assertFalse(actions.writing)
    }

    @Test
    fun `changing a snoozed or settled agent stays put, but snoozing a ready pin moves on`() = runTest {
        val actions = actions()
        val left = mutableListOf<LeftInbox>()
        backgroundScope.launch { actions.left.collect { left += it } }
        val snoozed = ready.copy(inbox = Inbox.SNOOZED)
        val settled = ready.copy(inbox = Inbox.SETTLED)

        actions.setInbox(snoozed, Inbox.SNOOZED, until = 5_000)
        runCurrent()
        actions.setInbox(snoozed, Inbox.SETTLED)
        runCurrent()
        actions.setInbox(settled, Inbox.SNOOZED, until = 5_000)
        runCurrent()
        assertTrue(left.isEmpty())

        actions.setInbox(ready.copy(pinned = 1L), Inbox.SNOOZED, until = 5_000)
        runCurrent()
        assertEquals(listOf(LeftInbox("7")), left)
    }

    @Test
    fun `snoozing sends when to wake, and only one inbox or pin write runs at a time`() = runTest {
        val answer = CompletableDeferred<ApiResponse>()
        answers += { answer.await() }
        val actions = actions()

        actions.snooze(ready, SnoozeChoice.Hour, now = 1_000, zone = java.time.ZoneOffset.UTC)
        runCurrent()
        assertTrue(actions.writing)
        actions.setPinned(ready, null, pinned = true)
        actions.setInbox(ready, Inbox.SETTLED)
        runCurrent()

        assertEquals(1, writes.size)
        assertEquals(JsonPrimitive(3_601_000L), writes.single().json["until"])
        answer.complete(ApiResponse(null, null))
        runCurrent()
        assertFalse(actions.writing)
    }

    @Test
    fun `an inbox conflict asks for a review, in the snooze dialog when it is open`() = runTest {
        val actions = actions()
        answers += { throw ApiError(412, null, "Precondition failed") }
        actions.setInbox(ready, Inbox.SETTLED)
        runCurrent()
        assertEquals("This agent changed. Review its state and try again.", messages.current?.text)
        assertEquals("7", messages.current?.agent)

        actions.openSnooze("7")
        answers += { throw ApiError(412, null, "Precondition failed") }
        actions.snoozeUntil(ready, until = 5_000, now = 1_000)
        runCurrent()
        assertEquals("This agent changed. Review its state and try again.", actions.snoozeMessage)
        assertEquals(ActionDialog.Snooze("7"), actions.dialog)
    }

    @Test
    fun `a chosen time must be in the future, and a snooze closes its dialog`() = runTest {
        val actions = actions()
        actions.openSnooze("7")

        actions.snoozeUntil(ready, until = 1_000, now = 1_000)
        assertEquals("Choose a time in the future.", actions.snoozeMessage)
        assertTrue(writes.isEmpty())

        actions.snoozeUntil(ready, until = 2_000, now = 1_000)
        runCurrent()
        assertNull(actions.dialog)
    }

    @Test
    fun `pins check the newest metadata version, and a conflict offers a retry with the current one`() = runTest {
        val actions = actions()
        answers += { throw ApiError(412, null, "Precondition failed") }

        actions.setPinned(ready, AgentDetails(id = "7", metadataVersion = "6"), pinned = true)
        runCurrent()

        assertEquals("/agents/7/pinned", writes[0].path)
        assertEquals("6", writes[0].version)
        assertEquals(buildJsonObject { put("pinned", true) }, writes[0].body)
        val message = messages.current!!
        assertEquals("This agent changed.", message.text)
        assertEquals("Retry", message.action?.label)

        summaries = mapOf("7" to ready.copy(metadataVersion = "8"))
        message.action!!.run()
        runCurrent()
        assertEquals("8", writes[1].version)
        assertTrue(writes[1].key != writes[0].key)
    }

    @Test
    fun `a renamed agent is read again rather than titled here`() = runTest {
        val actions = actions()
        val published = mutableListOf<AgentRead>()
        backgroundScope.launch { actions.reads.collect { published += it } }
        actions.openRename(ready)
        actions.rename!!.field.setTextAndPlaceCursorAtEnd("Weekly review")

        actions.saveTitle()
        runCurrent()

        assertNull(actions.dialog)
        assertNull(actions.rename)
        assertEquals(listOf("/agents/7"), reads)
        assertEquals("Read back", published.single().agent.title)
        assertEquals("60", published.single().revision)
    }

    @Test
    fun `a rename conflict reads the current title for review and keeps the draft`() = runTest {
        val actions = actions()
        answers += { throw ApiError(412, null, "Precondition failed") }
        readAnswer = { ApiResponse(agentJson("Other client", "7"), "50") }
        actions.openRename(ready)
        val edit = actions.rename!!
        edit.field.setTextAndPlaceCursorAtEnd("My draft")

        actions.saveTitle()
        runCurrent()

        assertSame(edit, actions.rename)
        assertEquals("The title changed elsewhere to “Other client”. Your draft is kept. Review it, then save again.", edit.message)
        assertEquals("My draft", edit.field.text.toString())
        assertFalse(edit.conflict)
        assertEquals("7", edit.version)
    }

    @Test
    fun `a conflict whose title cannot be read blocks saving until it loads`() = runTest {
        val actions = actions()
        answers += { throw ApiError(412, null, "Precondition failed") }
        readAnswer = { throw IOException("unreachable") }
        actions.openRename(ready)
        val edit = actions.rename!!

        actions.saveTitle()
        runCurrent()
        assertTrue(edit.conflict)
        assertEquals("Could not load the current title. Your draft is kept. Load it before saving again.", edit.message)
        actions.saveTitle()
        runCurrent()
        assertEquals(1, writes.size)

        readAnswer = { ApiResponse(agentJson(null, "8"), "51") }
        actions.reloadTitle()
        runCurrent()
        assertFalse(edit.conflict)
        assertEquals("The title changed elsewhere to no title. Your draft is kept. Review it, then save again.", edit.message)
    }

    @Test
    fun `an unconfirmed rename keeps the dialog for a retry, which cannot be closed while saving`() = runTest {
        val actions = actions()
        val answer = CompletableDeferred<ApiResponse>()
        answers += { answer.await() }
        actions.openRename(ready)

        actions.saveTitle()
        runCurrent()
        actions.dismiss()
        assertTrue(actions.busy)
        assertEquals(ActionDialog.Rename("7"), actions.dialog)

        answer.completeExceptionally(IOException("Connection lost"))
        runCurrent()
        assertEquals("Could not confirm the change. Your draft is kept; retry this save to confirm it.", actions.rename?.message)
        assertTrue(actions.rename?.operation != null)
    }

    @Test
    fun `other rename failures keep the draft and say why`() = runTest {
        val actions = actions()
        answers += { throw ApiError(400, null, "Title is invalid.") }
        actions.openRename(ready)

        actions.saveTitle()
        runCurrent()

        assertEquals("Title is invalid. Your draft is kept.", actions.rename?.message)
    }

    @Test
    fun `a deletion outlives its dialog and the agent leaves once Fleet confirms`() = runTest {
        val actions = actions()
        val answer = CompletableDeferred<ApiResponse>()
        answers += { answer.await() }
        actions.confirmDelete("7")

        actions.delete("7")
        runCurrent()
        actions.dismiss()
        assertEquals(ActionDialog.Delete("7"), actions.dialog)
        actions.delete("7")
        runCurrent()
        assertEquals(1, writes.size)
        assertTrue(actions.requestedDeletion("7"))
        assertTrue(removed.isEmpty())

        answer.complete(ApiResponse(null, null))
        runCurrent()
        assertEquals(listOf("7"), removed)
    }

    @Test
    fun `an uncertain deletion says so in its dialog, or briefly once the dialog has closed`() = runTest {
        val actions = actions()
        answers += { throw IOException("Connection lost") }
        actions.confirmDelete("7")

        actions.delete("7")
        runCurrent()
        val deletion = actions.deletion("7")!!
        assertEquals("Could not confirm the deletion. Retry to confirm it.", deletion.message)
        assertEquals(DeleteLabel.Retry, deletion.label)

        actions.dismiss()
        actions.confirmDelete("7")
        assertSame(deletion, actions.deletion("7"))
        assertNull(deletion.message)
        actions.dismiss()
        answers += { throw ApiError(403, null, "Forbidden") }
        actions.delete("7")
        runCurrent()
        assertEquals("Subagents can’t be deleted on their own. Delete the agent that created it.", messages.current?.text)
        assertNull(actions.deletion("7"))
    }

    @Test
    fun `deleted agents take their dialogs and deletions with them`() = runTest {
        val actions = actions()
        actions.openRename(ready)

        actions.forget(listOf("7"))

        assertNull(actions.dialog)
        assertNull(actions.rename)
    }
}
