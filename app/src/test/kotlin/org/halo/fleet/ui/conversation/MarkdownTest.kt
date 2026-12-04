package org.halo.fleet.ui.conversation

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Markdown parsed into the blocks the chat draws. */
class MarkdownTest {

    private fun only(markdown: String): MarkdownBlock = parseMarkdown(markdown).single()

    private fun paragraph(markdown: String): AnnotatedString = (only(markdown) as MarkdownBlock.Paragraph).text

    private fun AnnotatedString.urls() = getStringAnnotations(MarkdownTags.URL, 0, length).map { text.substring(it.start, it.end) to it.item }

    @Test
    fun `paragraphs join soft line breaks with spaces, as without the breaks option`() {
        val blocks = parseMarkdown("One\ntwo  \nthree\n\nNext")
        assertEquals(listOf("One two\nthree", "Next"), blocks.map { (it as MarkdownBlock.Paragraph).text.text })
    }

    @Test
    fun `headings keep their level`() {
        assertEquals(listOf(1, 3), parseMarkdown("# Top\n\n### Third").map { (it as MarkdownBlock.Heading).level })
    }

    @Test
    fun `emphasis, strong, strikethrough and code are styled spans`() {
        val text = paragraph("*a* **b** ~~c~~ `d`")
        assertEquals("a b c d", text.text)
        val styles = text.spanStyles.associate { text.text.substring(it.start, it.end) to it.item }
        assertEquals(FontStyle.Italic, styles["a"]?.fontStyle)
        assertEquals(FontWeight.Bold, styles["b"]?.fontWeight)
        assertEquals(TextDecoration.LineThrough, styles["c"]?.textDecoration)
        assertEquals(FontFamily.Monospace, styles["d"]?.fontFamily)
        assertEquals(listOf("d"), text.getStringAnnotations(MarkdownTags.CODE, 0, text.length).map { text.text.substring(it.start, it.end) })
    }

    @Test
    fun `fenced and indented code keep their text and language`() {
        assertEquals(MarkdownBlock.Code("val x = 1\n  y", "kotlin"), only("```kotlin\nval x = 1\n  y\n```"))
        assertEquals(MarkdownBlock.Code("plain", null), only("    plain"))
    }

    @Test
    fun `block quotes hold blocks`() {
        val quote = only("> Quoted **text**\n>\n> - item") as MarkdownBlock.Quote
        assertEquals(2, quote.blocks.size)
        assertTrue(quote.blocks[1] is MarkdownBlock.Items)
    }

    @Test
    fun `lists are numbered from their start or bulleted, and can nest`() {
        val numbered = only("3. three\n4. four") as MarkdownBlock.Items
        assertEquals(3, numbered.start)
        assertEquals(2, numbered.items.size)

        val bulleted = only("- one\n  - nested") as MarkdownBlock.Items
        assertEquals(null, bulleted.start)
        assertTrue(bulleted.items.single().blocks.last() is MarkdownBlock.Items)
    }

    @Test
    fun `task list items carry their check`() {
        val tasks = only("- [x] done\n- [ ] open\n- plain") as MarkdownBlock.Items
        assertEquals(listOf(true, false, null), tasks.items.map { it.checked })
        assertEquals("done", (tasks.items[0].blocks.single() as MarkdownBlock.Paragraph).text.text)
    }

    @Test
    fun `tables keep their header, cells and alignment`() {
        val table = only("| a | b |\n|:-:|--:|\n| 1 | **2** |\n| 3 |") as MarkdownBlock.Table
        assertEquals(2, table.columns)
        assertEquals(listOf(listOf("a", "b"), listOf("1", "2"), listOf("3", "")), table.rows.map { row -> row.map { it.text.text } })
        assertTrue(table.rows[0].all { it.header })
        assertFalse(table.rows[1][0].header)
        assertEquals(listOf(MarkdownBlock.Alignment.Center, MarkdownBlock.Alignment.End), table.rows[1].map { it.alignment })
    }

    @Test
    fun `thematic breaks are rules`() {
        assertEquals(listOf("a", MarkdownBlock.Rule, "b"), parseMarkdown("a\n\n---\n\nb").map { (it as? MarkdownBlock.Paragraph)?.text?.text ?: it })
    }

    @Test
    fun `web and email links become links, and nothing else does`() {
        val text = paragraph(
            "[site](https://example.com) [mail](mailto:a@example.com) [app](intent://x) [js](javascript:alert(1)) [file](/etc/passwd)",
        )
        assertEquals(listOf("site" to "https://example.com", "mail" to "mailto:a@example.com"), text.urls())
        assertEquals("site mail app js file", text.text)
    }

    @Test
    fun `bare addresses link themselves`() {
        assertEquals(listOf("https://example.com/a" to "https://example.com/a"), paragraph("See https://example.com/a now").urls())
    }

    @Test
    fun `raw HTML stays literal text and images are dropped`() {
        assertEquals("<b>bold</b> and ", paragraph("<b>bold</b> and ![alt](https://example.com/x.png)").text)
        assertEquals("<div onclick=\"x()\">\nblock\n</div>", paragraph("<div onclick=\"x()\">\nblock\n</div>").text)
    }
}
