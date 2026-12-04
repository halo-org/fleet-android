package org.halo.fleet.ui.conversation

import org.junit.Assert.assertEquals
import org.junit.Test

/** System prompts read as Markdown written by hand, with their tags kept as text. */
class LiteralMarkdownTest {

    @Test
    fun `lines wrapped by hand join their paragraph`() {
        assertEquals(listOf("Review each change and say what it breaks."), texts("Review each change\nand say what it breaks."))
    }

    @Test
    fun `a tag on its own line stands apart and Markdown inside still reads`() {
        val blocks = parseMarkdown("You review code.\n<instructions>\n- Be **brief**\n- Cite lines\n</instructions>\nThanks.", literal = true)

        assertEquals(MarkdownBlock.Paragraph::class, blocks[0]::class)
        assertEquals(MarkdownBlock.Tag("<instructions>"), blocks[1])
        val items = blocks[2] as MarkdownBlock.Items
        assertEquals("Be brief", (items.items[0].blocks.single() as MarkdownBlock.Paragraph).text.text)
        assertEquals(MarkdownBlock.Tag("</instructions>"), blocks[3])
        assertEquals("Thanks.", (blocks[4] as MarkdownBlock.Paragraph).text.text)
    }

    @Test
    fun `tags inside a line stay visible text`() {
        assertEquals(listOf("Answer in <b>bold</b> and <tone value=\"calm\"> words."), texts("Answer in <b>bold</b> and <tone value=\"calm\"> words."))
        assertEquals(listOf("<b>Start</b> here"), texts("<b>Start</b> here"))
    }

    @Test
    fun `autolinks stay links`() {
        val paragraph = parseMarkdown("<https://example.com>", literal = true).single() as MarkdownBlock.Paragraph
        assertEquals("https://example.com", paragraph.text.text)
        assertEquals(
            listOf("https://example.com"),
            paragraph.text.getStringAnnotations(MarkdownTags.URL, 0, paragraph.text.length).map { it.item },
        )
    }

    @Test
    fun `headings rank two below their place`() {
        val headings = parseMarkdown("# Role\n\n## Rules\n\n##### Small", literal = true).map { (it as MarkdownBlock.Heading).level }
        assertEquals(listOf(3, 4, 6), headings)
    }

    @Test
    fun `checkboxes and images keep their marks`() {
        val items = parseMarkdown("- [x] Done\n- [ ] Open", literal = true).single() as MarkdownBlock.Items
        assertEquals(listOf("[x] Done", "[ ] Open"), items.items.map { (it.blocks.first() as MarkdownBlock.Paragraph).text.text })
        assertEquals(listOf(null, null), items.items.map { it.checked })
        assertEquals(listOf("See ![chart](https://example.com/c.png)."), texts("See ![chart](https://example.com/c.png)."))
    }

    @Test
    fun `code blocks keep tag lines as code`() {
        val code = parseMarkdown("```\n<instructions>\n```", literal = true).single() as MarkdownBlock.Code
        assertEquals("<instructions>", code.code)
    }

    @Test
    fun `chat Markdown is unchanged`() {
        assertEquals(1, (parseMarkdown("# Title").single() as MarkdownBlock.Heading).level)
    }

    private fun texts(markdown: String) = parseMarkdown(markdown, literal = true).map { (it as MarkdownBlock.Paragraph).text.text }
}
