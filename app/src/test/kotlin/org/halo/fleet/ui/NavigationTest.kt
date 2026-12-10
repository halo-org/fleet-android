package org.halo.fleet.ui

import android.os.Looper
import androidx.navigation3.runtime.NavBackStack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.ServerSentEvent
import org.halo.fleet.api.SubscriptionUpdate
import org.halo.fleet.sync.AgentCollection
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.Agents
import org.halo.fleet.sync.AgentsPage
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.KnownAgents
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.Roles
import org.halo.fleet.ui.newagent.LastRole
import org.halo.fleet.ui.newagent.NewAgentPage
import org.halo.fleet.ui.newagent.NewAgentViewModel
import org.halo.fleet.ui.roles.closeEditor
import org.halo.fleet.ui.roles.newAgentWithRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.halo.fleet.sync.RootSummary

/** Where the app goes after creating, settling or deleting something. */
@RunWith(RobolectricTestRunner::class)
class NavigationTest {

    private fun stack(vararg destinations: Destination) = NavBackStack<Destination>(Destination.AgentList, *destinations)

    @Test
    fun `New agent with this role chooses the role and opens the new-agent page in place of the role screens`() {
        val roles = Roles(
            read = { ApiResponse(Json.parseToJsonElement("""[{"name": "writer"}, {"name": "reviewer"}]"""), "1") },
            decoding = Dispatchers.Unconfined,
        )
        runBlocking { roles.load() }
        val newAgent = NewAgentViewModel(roles, LastRole(RuntimeEnvironment.getApplication(), "https://roles.example.com/"))
        val backStack = stack(Destination.Agent("1"), Destination.Role("reviewer"))

        backStack.newAgentWithRole("reviewer", newAgent)

        assertEquals(listOf(Destination.AgentList, Destination.NewAgent), backStack.toList())
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            (newAgent.page(roles.list.value) as? NewAgentPage.Ready)?.let { page ->
                assertEquals("reviewer", page.role.name)
                return
            }
            Thread.sleep(5)
        }
        error("The page did not load")
    }

    @Test
    fun `a saved role opens its page, and a deleted one returns to the role list`() {
        val edited = stack(Destination.Roles, Destination.Role("writer"), Destination.EditRole("writer"))
        edited.closeEditor(Destination.Role("writer"))
        assertEquals(listOf(Destination.AgentList, Destination.Roles, Destination.Role("writer")), edited.toList())

        val created = stack(Destination.Roles, Destination.EditRole(null))
        created.closeEditor(Destination.Role("editor"))
        assertEquals(listOf(Destination.AgentList, Destination.Roles, Destination.Role("editor")), created.toList())

        val deleted = stack(Destination.Roles, Destination.Role("writer"), Destination.EditRole("writer"))
        deleted.closeEditor(Destination.Roles, deleted = "writer")
        assertEquals(listOf(Destination.AgentList, Destination.Roles), deleted.toList())
    }

    @Test
    fun `a created agent opens in place of the new-agent page`() {
        val backStack = stack(Destination.NewAgent)
        backStack.openCreated("7", twoPane = false)
        assertEquals(listOf(Destination.AgentList, Destination.Agent("7")), backStack.toList())

        // Beside the list on a wide window, the page is not on the back stack.
        val beside = stack()
        beside.openCreated("9", twoPane = true)
        assertEquals(listOf(Destination.AgentList, Destination.Agent("9")), beside.toList())

        // Someone who moved on meanwhile stays where they went.
        val moved = stack(Destination.Settings)
        moved.openCreated("8", twoPane = true)
        assertEquals(listOf(Destination.AgentList, Destination.Settings), moved.toList())
        val backToList = stack()
        backToList.openCreated("8", twoPane = false)
        assertEquals(listOf(Destination.AgentList), backToList.toList())
    }

    @Test
    fun `a new agent opens over the list, except beside it on a wide window with nothing open`() {
        val phone = stack()
        phone.showNewAgent(twoPane = false)
        assertEquals(listOf(Destination.AgentList, Destination.NewAgent), phone.toList())

        val tablet = stack()
        tablet.showNewAgent(twoPane = true)
        assertEquals(listOf(Destination.AgentList), tablet.toList())

        val open = stack(Destination.Agent("1"))
        open.showNewAgent(twoPane = true)
        assertEquals(listOf(Destination.AgentList, Destination.NewAgent), open.toList())
    }

    @Test
    fun `settling the open agent opens the next ready one, then a pin, or else the list`() {
        val agents = Agents(
            listOf(
                RootSummary(id = "1", inbox = Inbox.PENDING, position = "pending:1:1"),
                RootSummary(id = "2", inbox = Inbox.PENDING, position = "pending:2:2"),
                RootSummary(id = "3", inbox = Inbox.BUSY, pinned = 5L),
                RootSummary(id = "4", inbox = Inbox.PENDING, pinned = 9L),
            ),
            emptySet(),
        )
        val readyFirst = stack(Destination.Agent("2"))
        readyFirst.leftInbox("2", agents, listShowing = false)
        assertEquals(Destination.Agent("1"), readyFirst.last())

        val pins = Agents(
            listOf(
                RootSummary(id = "2", inbox = Inbox.SETTLED),
                RootSummary(id = "3", inbox = Inbox.BUSY, pinned = 5L),
                RootSummary(id = "4", inbox = Inbox.PENDING, pinned = 9L),
            ),
            emptySet(),
        )
        val pinLast = stack(Destination.Agent("2"))
        pinLast.leftInbox("2", pins, listShowing = false)
        assertEquals(Destination.Agent("4"), pinLast.last())

        val none = Agents(listOf(RootSummary(id = "2", inbox = Inbox.SETTLED)), emptySet())
        val phone = stack(Destination.Agent("2"))
        phone.leftInbox("2", none, listShowing = false)
        assertEquals(listOf(Destination.AgentList), phone.toList())
        val tablet = stack(Destination.Agent("1"), Destination.Agent("2"))
        tablet.leftInbox("2", none, listShowing = true)
        assertEquals(listOf(Destination.AgentList), tablet.toList())

        // An agent no longer on screen moves nothing.
        val elsewhere = stack(Destination.Agent("1"))
        elsewhere.leftInbox("2", agents, listShowing = false)
        assertEquals(Destination.Agent("1"), elsewhere.last())
    }

    @Test
    fun `an agent deleted elsewhere says so, and one this client deleted does not`() {
        val elsewhere = stack(Destination.Agent("1"), Destination.Agent("2"))
        assertTrue(elsewhere.closeRemoved(listOf("1", "2")) { false })
        assertEquals(listOf(Destination.AgentList), elsewhere.toList())

        val here = stack(Destination.Agent("1"))
        assertFalse(here.closeRemoved(listOf("1")) { it == "1" })

        val below = stack(Destination.Agent("1"), Destination.Settings)
        assertFalse(below.closeRemoved(listOf("1")) { false })
        assertEquals(listOf(Destination.AgentList, Destination.Settings), below.toList())
    }

    @Test
    fun `a deleted agent's list of subagents closes with it`() {
        val stack = stack(Destination.Agent("1"), Destination.Subagents("1"))
        assertTrue(stack.closeRemoved(listOf("1")) { false })
        assertEquals(listOf(Destination.AgentList), stack.toList())

        val nested = stack(Destination.Agent("1"), Destination.Subagents("1"), Destination.Agent("2"), Destination.Subagents("2"))
        assertTrue(nested.closeRemoved(listOf("2")) { false })
        assertEquals(listOf(Destination.AgentList, Destination.Agent("1"), Destination.Subagents("1")), nested.toList())

        val scoped = stack(Destination.Agent("1"), Destination.Subagents("1", "call"))
        assertTrue(scoped.closeRemoved(listOf("1")) { false })
        assertEquals(listOf(Destination.AgentList), scoped.toList())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a root deleted elsewhere closes the subagents and lists of them open below it`() = runTest {
        val stream = Channel<SubscriptionUpdate>(Channel.UNLIMITED)
        val known = KnownAgents()
        val agents = AgentCollection(
            backgroundScope,
            read = { ApiResponse(FleetJson.encodeToJsonElement(AgentsPage.serializer(), AgentsPage(listOf(RootSummary(id = "1", role = "lead")))), "10") },
            follow = { _, _ -> stream.receiveAsFlow() },
            known = known,
            decoding = UnconfinedTestDispatcher(testScheduler),
        )
        val stack = stack(
            Destination.Agent("1"),
            Destination.Subagents("1"),
            Destination.Agent("2"),
            Destination.Subagents("2", "call"),
            Destination.Agent("3"),
        )
        val closed = mutableListOf<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            agents.removals.collect { closed += stack.closeRemoved(it) { false } }
        }
        agents.start()
        runCurrent()
        // 2 was opened from the list of 1's subagents, and 3 from the list of 2's.
        agents.merge(ChildSummary(id = "2", parent = AgentParent("1", "a")))
        known.remember(AgentDetails(id = "3", parent = AgentParent("2", "call")))

        // Fleet reports only the root's deletion to the root subscription.
        stream.trySend(ServerSentEvent("update", """{"removed":["1"]}""", "11"))
        runCurrent()

        assertEquals(listOf(true), closed)
        assertEquals(listOf(Destination.AgentList), stack.toList())
    }

    @Test
    fun `an agent restored under a call's subagents opens at that call, rather than the one it was opened at`() {
        assertEquals("b", openingCall(Destination.Agent("1", "a"), subagentsOf = "b"))
        assertEquals("a", openingCall(Destination.Agent("1", "a"), subagentsOf = null))
        assertEquals(null, openingCall(Destination.Agent("1"), subagentsOf = null))
    }

    @Test
    fun `up from a subagent returns to its parent below, and from over its list of subagents to the parent at the call`() {
        val overParent = stack(Destination.Agent("1"), Destination.Agent("2"))
        overParent.openParent(Destination.Agent("1", "call"))
        assertEquals(listOf(Destination.AgentList, Destination.Agent("1")), overParent.toList())

        val overList = stack(Destination.Agent("1"), Destination.Subagents("1"), Destination.Agent("2"))
        overList.openParent(Destination.Agent("1", "call"))
        assertEquals(listOf(Destination.AgentList, Destination.Agent("1", "call")), overList.toList())

        val overCallList = stack(Destination.Agent("1"), Destination.Subagents("1", "call"), Destination.Agent("2"))
        overCallList.openParent(Destination.Agent("1", "call"))
        assertEquals(listOf(Destination.AgentList, Destination.Agent("1", "call")), overCallList.toList())

        val alone = stack(Destination.Agent("2"))
        alone.openParent(Destination.Agent("1", "call"))
        assertEquals(listOf(Destination.AgentList, Destination.Agent("1", "call")), alone.toList())
    }
}
