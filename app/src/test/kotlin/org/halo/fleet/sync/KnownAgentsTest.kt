package org.halo.fleet.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Agents seen outside the list keep their newest metadata until they are deleted. */
class KnownAgentsTest {

    @Test
    fun `keeps the newest metadata by version`() {
        val known = KnownAgents()
        known.remember(AgentDetails("5", title = "Check auth", metadataVersion = "3"))
        known.remember(AgentSummary("5", title = "Old title", metadataVersion = "2"))
        assertEquals("Check auth", known["5"]?.title)

        known.remember(AgentSummary("5", title = "Renamed", metadataVersion = "10"))
        assertEquals("Renamed", known["5"]?.title)
    }

    @Test
    fun `forgets deleted agents`() {
        val known = KnownAgents()
        known.remember(AgentDetails("5", metadataVersion = "1"))
        known.remember(AgentDetails("6", metadataVersion = "1"))

        known.forget(listOf("5"))

        assertNull(known["5"])
        assertEquals(setOf("6"), known.state.value.keys)
    }
}
