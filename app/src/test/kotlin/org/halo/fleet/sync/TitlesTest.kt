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

    @Test
    fun `a new agent is titled with its first message on one line`() {
        assertEquals("Fix the build and run the tests", initialTitle("  Fix the build\n\tand  run the tests\r\n", "Message"))
        assertEquals("a b c", initialTitle("a\u0000b\u00A0\u2028c\uFEFF", "Message"))
        assertEquals("Message", initialTitle(" \n\t", "Message"))
        assertEquals("Image", initialTitle("", "Image"))
    }

    @Test
    fun `a new agent's title is cut to 100 code points`() {
        val faces = "😀".repeat(120)
        assertEquals("😀".repeat(100), initialTitle(faces, "Message"))
        // A space left at the cut is dropped.
        assertEquals("x".repeat(99), initialTitle("x".repeat(99) + " " + "y".repeat(10), "Message"))
    }

    @Test
    fun `broken surrogates become replacement characters`() {
        assertEquals("a\uFFFDb", oneLine("a\uD800b"))
    }
}
