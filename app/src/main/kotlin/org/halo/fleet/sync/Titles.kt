package org.halo.fleet.sync

/**
 * The title to show for an agent: its own title, or its role's title and the
 * last six digits of its ID. Pass the [newestMetadata] of the agent's feeds.
 */
fun agentTitle(agent: AgentMetadata, roleTitle: String = agent.role): String =
    agent.title?.takeIf(String::isNotEmpty) ?: "$roleTitle · ${agent.id.takeLast(6)}"

/** The longest title Fleet Web gives a new agent, in code points. */
const val MAX_TITLE_LENGTH = 100

/**
 * [text] on one line, as Fleet Web writes titles: runs of whitespace and
 * control characters become single spaces, the ends are trimmed, and broken
 * surrogates become U+FFFD.
 */
fun oneLine(text: String): String {
    val line = StringBuilder(text.length)
    var gap = false
    var index = 0
    while (index < text.length) {
        val raw = text.codePointAt(index)
        index += Character.charCount(raw)
        val point = if (raw in Char.MIN_SURROGATE.code..Char.MAX_SURROGATE.code) REPLACEMENT else raw
        if (isJsSpace(point) || Character.getType(point) == Character.CONTROL.toInt()) {
            gap = true
        } else {
            if (gap && line.isNotEmpty()) line.append(' ')
            gap = false
            line.appendCodePoint(point)
        }
    }
    return line.toString()
}

/**
 * The title for a new agent from its first message: the message on one line
 * and cut to [MAX_TITLE_LENGTH] code points, or [fallback] when that leaves
 * nothing, such as “Image” for an image-only message.
 */
fun initialTitle(text: String, fallback: String): String {
    val line = oneLine(text)
    val end = if (line.codePointCount(0, line.length) > MAX_TITLE_LENGTH) line.offsetByCodePoints(0, MAX_TITLE_LENGTH) else line.length
    return line.substring(0, end).trimEnd(' ').ifEmpty { fallback }
}

/** JavaScript's `\s`: Unicode spaces, line terminators and the byte order mark. */
private fun isJsSpace(point: Int): Boolean =
    point in 0x09..0x0D || point == 0x20 || point == 0xA0 || point == 0x1680 || point in 0x2000..0x200A ||
        point == 0x2028 || point == 0x2029 || point == 0x202F || point == 0x205F || point == 0x3000 || point == 0xFEFF

private const val REPLACEMENT = 0xFFFD
