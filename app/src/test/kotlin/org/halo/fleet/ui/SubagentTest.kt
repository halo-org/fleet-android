package org.halo.fleet.ui

import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.Agents
import org.halo.fleet.ui.conversation.ChatState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.ChildSummary

/** Whether an agent is a subagent, which decides that it has no composer. */
class SubagentTest {

    private val parent = AgentParent("root", "call_1")
    private val noAgents = Agents(emptyList(), emptySet())

    @Test
    fun `an agent without a parent is not a subagent`() {
        assertFalse(isSubagent(noAgents, ChatState(), "a"))
        assertFalse(isSubagent(Agents(listOf(RootSummary("a")), emptySet()), ChatState(metadata = AgentDetails("a")), "a"))
    }

    @Test
    fun `either the list or the agent's own metadata can tell of its parent`() {
        assertTrue(isSubagent(Agents(listOf(ChildSummary("a", parent = parent)), emptySet()), ChatState(), "a"))
        assertTrue(isSubagent(noAgents, ChatState(metadata = AgentDetails("a", parent = parent)), "a"))
    }
}
