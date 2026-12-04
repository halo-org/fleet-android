package org.halo.fleet.sync

import org.junit.Assert.assertEquals
import org.junit.Test

/** Ported from Fleet Web's `titles.test.mjs`. */
class TitlesTest {

    @Test
    fun `titles fall back to the role's title and the end of the ID`() {
        val agent = AgentDetails(id = "1234567", role = "assistant", title = null, metadataVersion = "5")
        assertEquals("New", agentTitle(agent.copy(title = "New")))
        assertEquals("assistant · 234567", agentTitle(agent))
        assertEquals("Assistant · 234567", agentTitle(agent, "Assistant"))
        assertEquals("Assistant · 234567", agentTitle(agent.copy(title = ""), "Assistant"))
    }
}
