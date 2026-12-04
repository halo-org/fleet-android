package org.halo.fleet.notifications

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentNoticeTest {

    private fun read(json: String) = readNotice(json.encodeToByteArray())

    @Test
    fun readsFleetsMessage() {
        val notice = read(
            """{"web_push":8030,"notification":{"title":"Fix the build","body":"The build passes again.",""" +
                """"navigate":"https://fleet.example/#agent/123","tag":"agent-123"}}""",
        )
        assertEquals(AgentNotice("Fix the build", "The build passes again.", "123"), notice)
    }

    @Test
    fun theAgentComesFromNavigateWithoutATag() {
        assertEquals("1", read("""{"web_push":8030,"notification":{"title":"T","navigate":"/#agent/1"}}""").agent)
        assertEquals("42", read("""{"web_push":8030,"notification":{"title":"T","navigate":"https://x/#agent/42?view=trace"}}""").agent)
    }

    @Test
    fun aMissingBodyIsEmpty() {
        assertEquals("", read("""{"web_push":8030,"notification":{"title":"T","navigate":"/#agent/1","tag":"agent-1"}}""").body)
    }

    @Test
    fun otherLinksNameNoAgent() {
        val notice = read("""{"web_push":8030,"notification":{"title":"T","navigate":"https://evil.example/agent/1","tag":"agent-1x"}}""")
        assertEquals(AgentNotice("T", "", null), notice)
    }

    @Test
    fun anythingElseIsTheGeneralNotification() {
        for (message in listOf(
            """{"notification":{"title":"T","navigate":"/#agent/1"}}""",
            """{"web_push":8031,"notification":{"title":"T","navigate":"/#agent/1"}}""",
            """{"web_push":8030,"notification":{"title":7,"navigate":"/#agent/1"}}""",
            """{"web_push":8030,"notification":{"title":"T"}}""",
            """{"web_push":8030}""",
            "[]",
            "not json",
        )) {
            assertEquals(message, AgentNotice.General, read(message))
        }
        assertEquals(AgentNotice.General, readNotice(null))
        assertEquals(AgentNotice.General, readNotice(byteArrayOf(0xff.toByte(), 0xfe.toByte())))
        assertEquals(AgentNotice("Fleet", "An agent finished", null), AgentNotice.General)
    }
}
