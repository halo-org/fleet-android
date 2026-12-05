package org.halo.fleet.api

import org.junit.Assert.assertEquals
import org.junit.Test

class ServerSentEventParserTest {

    private val events = mutableListOf<ServerSentEvent>()
    private val parser = ServerSentEventParser(events::add)

    @Test
    fun `parses fragmented lines and preserves raw preview text`() {
        val text = ": heartbeat\r\nid: 123\r\nevent: update\r\ndata: {\"events\":[]}\r\n\r\n" +
            "event: preview_text\ndata:  hello\ndata: world\ndata: \n\n"
        text.forEach { parser.push(it.toString()) }

        assertEquals(
            listOf(
                ServerSentEvent("update", """{"events":[]}""", "123"),
                ServerSentEvent("preview_text", " hello\nworld\n", null),
            ),
            events,
        )
    }

    @Test
    fun `does not dispatch an incomplete revision batch`() {
        parser.push("id: 9\nevent: update\ndata: {\"events\":[]}", final = true)

        assertEquals(emptyList<ServerSentEvent>(), events)
    }

    @Test
    fun `ends lines at a lone carriage return once the next piece shows it is not CRLF`() {
        parser.push("data: a\r")
        parser.push("\r")
        assertEquals(emptyList<ServerSentEvent>(), events)
        parser.push("data: b\r\r", final = true)

        assertEquals(listOf(ServerSentEvent("message", "a", null), ServerSentEvent("message", "b", null)), events)
    }

    @Test
    fun `a blank line without data sends nothing and starts a fresh event`() {
        parser.push("id: 3\nevent: update\n\ndata: x\n\n")

        assertEquals(listOf(ServerSentEvent("message", "x", null)), events)
    }

    @Test
    fun `ignores an id containing NUL and resets the type after each event`() {
        parser.push("id: 4\u00005\nevent: update\ndata\n\ndata: x\n\n")

        assertEquals(listOf(ServerSentEvent("update", "", null), ServerSentEvent("message", "x", null)), events)
    }
}
