package org.halo.fleet.ui.actions

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.newId
import org.halo.fleet.api.prepareWrite
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.halo.fleet.sync.AgentCollection
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.AgentsPage
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.ui.composer.ShortMessages
import org.halo.fleet.ui.conversation.ConversationModel
import org.halo.fleet.ui.conversation.ReadingPositions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * The status menu's actions and the stall notice against a running Fleet
 * sandbox. Set FLEET_SANDBOX_URL and FLEET_SANDBOX_TOKEN to run it.
 */
class ActionsSandboxTest {

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")
    private val api = FleetApi(lazyOf(OkHttpClient()))
    private val session by lazy {
        Session((ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
    }

    private suspend fun create(role: String, title: String, steps: JsonArray): String {
        val id = newId()
        val script = buildJsonObject { put("steps", steps) }
        api.write(
            session,
            prepareWrite(
                "/agents",
                buildJsonObject {
                    put("id", id)
                    put("role", role)
                    putJsonObject("parameters") {}
                    put("title", title)
                    putJsonObject("message") {
                        put("id", newId())
                        put("mode", "steer")
                        putJsonArray("content") {
                            addJsonObject {
                                put("type", "text")
                                put("text", script.toString())
                            }
                        }
                    }
                },
            ),
        )
        return id
    }

    private suspend fun summary(id: String): RootSummary? {
        for (inbox in listOf("unsettled", "settled")) {
            var next: String? = null
            do {
                val from = next?.let { "&from=${java.net.URLEncoder.encode(it, Charsets.UTF_8)}" }.orEmpty()
                val page = FleetJson.decodeFromJsonElement(
                    AgentsPage.serializer(),
                    api.request(session, "/agents?inbox=$inbox&direction=backward&limit=100$from").data ?: JsonNull,
                )
                page.agents.firstOrNull { it.id == id }?.let { return it as RootSummary }
                next = page.next
            } while (next != null)
        }
        return null
    }

    private suspend fun details(id: String) =
        FleetJson.decodeFromJsonElement(AgentDetails.serializer(), api.request(session, "/agents/$id").data ?: JsonNull)

    private suspend fun until(condition: suspend () -> Boolean) = withTimeout(20.seconds) {
        while (!condition()) delay(100)
    }

    @Test
    fun `a stalled subagent is found, retried and stalls again, and deleting the root takes it along`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val role = "android-stall-${newId().takeLast(8)}"
        api.write(
            session,
            prepareWrite(
                "/roles/$role",
                buildJsonObject {
                    putJsonObject("model") { put("name", "sandbox:scripted") }
                    putJsonObject("tools") { putJsonObject("missing") { put("name", "tools:missing") } }
                    put("system_prompt", "Follow the script in the latest message.")
                },
                method = "PUT",
                create = true,
            ),
        )
        val root = create(
            "assistant",
            "Android stall test",
            buildJsonArray {
                addJsonObject {
                    putJsonArray("tool_calls") {
                        addJsonObject {
                            put("tool", "delegate")
                            putJsonObject("input") {
                                put("role", role)
                                put("title", "Stalled child")
                                put("prompt", """{"steps":[{"text":"Never runs."}]}""")
                            }
                        }
                    }
                }
                addJsonObject { put("text", "Done.") }
            },
        )
        val scope = CoroutineScope(coroutineContext + Job())
        val agents = AgentCollection(scope, read = { api.request(session, it) }, follow = { path, after -> api.subscribe(session, path, after) })
        val held = mutableListOf<String?>()
        val model = ConversationModel(
            agent = root,
            call = null,
            read = { api.request(session, it) },
            follow = { path, after -> api.subscribe(session, path, after) },
            agents = agents,
            positions = ReadingPositions(),
            onStreamStatus = {},
            retries = MutableSharedFlow(),
            scope = scope,
            write = { api.write(session, it) },
            onStallHeld = { held += it },
        )
        val actions = AgentActions(
            scope,
            write = { api.write(session, it) },
            read = { api.request(session, it) },
            removeTree = { agents.deleteTree(it, null) },
            summaries = { agents.state.value.agents[it] },
            messages = ShortMessages(),
        )
        try {
            model.start()
            until { model.chat.stall?.notice?.reason != null }
            val notice = model.chat.stall!!.notice!!
            assertFalse(notice.own)
            assertEquals(1L, notice.below)
            assertEquals("tool_not_found", notice.reason?.kind)
            assertEquals(role, notice.reason?.role)
            assertEquals(root, held.last())

            model.retryStall()
            assertTrue(model.chat.stall!!.retrying)
            // The subagent stalls again on the same missing tool, and the notice offers Retry once more.
            until { model.chat.stall?.retrying == false }
            assertEquals("tool_not_found", model.chat.stall?.notice?.reason?.kind)

            actions.confirmDelete(root)
            actions.delete(root)
            until { agents.isDeleted(root) }
            assertEquals(404, runCatching { details(root) }.exceptionOrNull().let { (it as ApiError).status })
            val child = agents.state.value.agents.all.firstOrNull { it.parent?.agent == root }
            assertNull(child)
        } finally {
            model.stop()
            scope.cancel()
            runCatching { api.write(session, WriteOperation("/agents/$root", "DELETE", null, null, false, null)) }
            runCatching {
                val version = api.request(session, "/roles/$role").data?.let { (it as JsonObject)["version"]?.jsonPrimitive?.content }
                api.write(session, prepareWrite("/roles/$role", null, method = "DELETE", version = version))
            }
        }
    }

    @Test
    fun `renames with conflicts, pins, and moves an idle agent between inboxes`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val id = create("assistant", "Android actions test", buildJsonArray { addJsonObject { put("text", "Done.") } })
        val scope = CoroutineScope(coroutineContext + Job())
        val messages = ShortMessages()
        val actions = AgentActions(
            scope,
            write = { api.write(session, it) },
            read = { api.request(session, it) },
            removeTree = {},
            summaries = { null },
            messages = messages,
        )
        try {
            until { summary(id)?.inbox == Inbox.PENDING }
            val stale = summary(id)!!

            actions.openRename(stale)
            actions.rename!!.field.setTextAndPlaceCursorAtEnd("  Renamed\n from Android  ")
            actions.saveTitle()
            until { actions.rename == null }
            assertEquals("Renamed from Android", details(id).title)

            // A second edit from the version read before the first one conflicts, keeps its draft and reads the current title.
            actions.openRename(stale)
            val edit = actions.rename!!
            edit.field.setTextAndPlaceCursorAtEnd("My draft")
            actions.saveTitle()
            until { edit.message != null }
            assertEquals("The title changed elsewhere to “Renamed from Android”. Your draft is kept. Review it, then save again.", edit.message)
            actions.saveTitle()
            until { actions.rename == null }
            assertEquals("My draft", details(id).title)
            actions.dismiss()

            actions.setPinned(summary(id)!!, details(id), pinned = true)
            until { !actions.writing }
            assertNotNull(details(id).pinned)

            actions.setInbox(summary(id)!!, Inbox.SETTLED)
            until { summary(id)?.inbox == Inbox.SETTLED }
            // Settling unpins.
            assertNull(details(id).pinned)
            actions.setInbox(summary(id)!!, Inbox.PENDING)
            until { summary(id)?.inbox == Inbox.PENDING }
            val now = System.currentTimeMillis()
            actions.snooze(summary(id)!!, SnoozeChoice.Hour, now, java.time.ZoneId.systemDefault())
            until { summary(id)?.inbox == Inbox.SNOOZED }
            assertEquals(now + 3_600_000, summary(id)?.until)

            // A write from an older version is refused, and says so.
            actions.setInbox(stale, Inbox.SETTLED)
            until { messages.current != null }
            assertEquals("This agent changed. Review its state and try again.", messages.current?.text)
        } finally {
            scope.cancel()
            runCatching { api.write(session, WriteOperation("/agents/$id", "DELETE", null, null, false, null)) }
        }
    }
}
