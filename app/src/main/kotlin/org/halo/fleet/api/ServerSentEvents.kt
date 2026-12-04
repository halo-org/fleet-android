package org.halo.fleet.api

/** One server-sent event. [type] is `message` unless the stream named it. */
data class ServerSentEvent(val type: String, val data: String, val id: String?) : SubscriptionUpdate

/**
 * Splits text from an event stream into events, as browsers do. Text may
 * arrive in pieces of any size. An event is only dispatched once the blank
 * line that ends it has arrived, so a stream that breaks off never delivers
 * part of one.
 */
class ServerSentEventParser(private val onEvent: (ServerSentEvent) -> Unit) {
    private val buffer = StringBuilder()
    private val data = mutableListOf<String>()
    private var type = DEFAULT_TYPE
    private var id: String? = null

    /** Adds the next piece of the stream. [final] marks its end, so a trailing `\r` ends a line. */
    fun push(chunk: String, final: Boolean = false) {
        buffer.append(chunk)
        var start = 0
        while (true) {
            val end = buffer.indexOfAny(LINE_BREAKS, start)
            if (end < 0) break
            // A CR at the end may be the first half of a CRLF still on its way.
            if (!final && buffer[end] == '\r' && end == buffer.lastIndex) break
            val line = buffer.substring(start, end)
            start = if (buffer.startsWith("\r\n", end)) end + 2 else end + 1
            line(line)
        }
        buffer.deleteRange(0, start)
    }

    private fun line(line: String) {
        if (line.isEmpty()) {
            if (data.isNotEmpty()) onEvent(ServerSentEvent(type, data.joinToString("\n"), id))
            data.clear()
            type = DEFAULT_TYPE
            id = null
            return
        }
        if (line.startsWith(':')) return
        val colon = line.indexOf(':')
        val field = if (colon < 0) line else line.substring(0, colon)
        val value = if (colon < 0) "" else line.substring(colon + 1).removePrefix(" ")
        when (field) {
            "data" -> data += value
            "event" -> type = value.ifEmpty { DEFAULT_TYPE }
            "id" -> if ('\u0000' !in value) id = value
        }
    }

    private companion object {
        const val DEFAULT_TYPE = "message"
        val LINE_BREAKS = charArrayOf('\r', '\n')
    }
}
