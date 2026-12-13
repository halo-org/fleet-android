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
    fun `only Markdown images and links with canonical Fleet references name blobs`() {
        val text = paragraph("![chart](fleet://blob/12) [view](fleet://blob/34) fleet://blob/56")
        assertEquals("chart view fleet://blob/56", text.text)
        assertEquals("12", text.getStringAnnotations(MarkdownTags.IMAGE, 0, text.length).single().item)
        assertEquals("34", text.getStringAnnotations(MarkdownTags.BLOB, 0, text.length).single().item)
        assertTrue(text.urls().isEmpty())
        val image = paragraph("![](fleet://blob/340282366920938463463374607431768211455)")
        assertEquals(1, image.getStringAnnotations(MarkdownTags.IMAGE, 0, image.length).size)
    }

    @Test
    fun `invalid references cannot trigger image downloads or leave Fleet`() {
        for (id in listOf("", "01", "+1", "1/", "1?x", "1#x", "340282366920938463463374607431768211456")) {
            val uri = "fleet://blob/$id"
            assertEquals(AnnotatedString("chart view"), paragraph("![chart]($uri) [view]($uri)"))
        }
        assertEquals(AnnotatedString("one two"), paragraph("![one](data:image/png;base64,AA) ![two](12)"))
        assertEquals(AnnotatedString("<img src='fleet://blob/1'>"), paragraph("<img src='fleet://blob/1'>"))
    }

    @Test
    fun `blocked images keep only plain alt text even with nested links and images`() {
        val alt = "**Map** `of` [town](https://example.com) [key](fleet://blob/1) ![pin](fleet://blob/2)"
        assertEquals(AnnotatedString("Map of town key pin"), paragraph("![$alt](https://example.com/map.png)"))
    }

    @Test
    fun `a surrounding link does not make blocked image text clickable`() {
        val image = "![chart](https://example.com/chart.png)"
        assertEquals(AnnotatedString("chart"), paragraph("[$image](fleet://blob/1)"))
        val linked = paragraph("[See $image here](https://example.com)")
        assertEquals("See chart here", linked.text)
        assertEquals(listOf("See ", " here"), linked.urls().map { it.first })
    }

    @Test
    fun `bare addresses link themselves`() {
        assertEquals(listOf("https://example.com/a" to "https://example.com/a"), paragraph("See https://example.com/a now").urls())
    }

    @Test
    fun `streaming text closes the marks it leaves open and drops those with nothing after them`() {
        assertEquals("Some **bold and *both***", streamingMarkdown("Some **bold and *both"))
        assertEquals("Use `val x`", streamingMarkdown("Use `val x"))
        assertEquals("2*3 is ~~six~~", streamingMarkdown("2*3 is ~~six"))
        assertEquals("Then", streamingMarkdown("Then **"))
        assertEquals("Step ~~x~~", streamingMarkdown("Step ~~x~"))
        assertEquals("这是**重要**", streamingMarkdown("这是**重要**"))
        assertEquals("soft **line\nwrap**", streamingMarkdown("soft **line\nwrap"))
        assertEquals("soft **line\nwrap**", streamingMarkdown("soft **line\nwrap**"))
    }

    @Test
    fun `a streaming link shows as its text until its address is complete`() {
        assertEquals("See Fleet", streamingMarkdown("See [Fleet](https://git"))
        assertEquals("See Fleet", streamingMarkdown("See [Fleet"))
        assertEquals("See", streamingMarkdown("See ![diagram](https://"))
        assertEquals("call items[0]", streamingMarkdown("call items[0]"))
        assertEquals("See [1] and `[a](b`", streamingMarkdown("See [1] and `[a](b`"))
    }

    @Test
    fun `a streaming line of marks alone waits for the words after them`() {
        assertEquals("Title", streamingMarkdown("Title\n-"))
        assertEquals("The answer is:\n\n42", streamingMarkdown("The answer is:\n\n42"))
        val log = "=".repeat(100) + " 3 passed"
        assertEquals(log, streamingMarkdown(log))
        assertEquals("Intro\n", streamingMarkdown("Intro\n\n- "))
        assertEquals("Intro\n", streamingMarkdown("Intro\n\n```kot"))
    }

    @Test
    fun `streaming code stays as written until its fence closes`() {
        assertEquals("```kotlin\nval a = **b", streamingMarkdown("```kotlin\nval a = **b"))
        assertEquals("```\ncode", streamingMarkdown("```\ncode\n``"))
        for (source in listOf("> ```kotlin\n> val x = **y", "- ```kotlin\n  items[0]", "    **kwargs")) {
            assertEquals(source, streamingMarkdown(source))
        }
    }

    @Test
    fun `a streaming table shows from its header row`() {
        val cells = { markdown: String -> (only(streamingMarkdown(markdown)) as MarkdownBlock.Table).rows.map { row -> row.map { it.text.text } } }
        assertEquals(listOf(listOf("Name")), cells("| Name"))
        assertEquals(listOf(listOf("Name", "Ty")), cells("| Name | Ty"))
        assertEquals(listOf(listOf("a", "b")), cells("| a | b |\n|--"))
        assertEquals(listOf(listOf("a", "b")), cells("| a | b |\n|---|---|\n|"))
        assertEquals(listOf(listOf("a", "b"), listOf("1", "two")), cells("| a | b |\n|---|---|\n| 1 | **two"))
    }

    @Test
    fun `a table stays a table through each character of its delimiter and first row`() {
        val header = "| Name | Count |"
        val rest = "\n| :-- | --: |\n| Tea | 2 |"
        for (end in 0..rest.length) {
            val source = header + rest.take(end)
            val table = only(streamingMarkdown(source)) as MarkdownBlock.Table
            assertEquals(source, listOf("Name", "Count"), table.rows.first().map { it.text.text })
        }
    }

    @Test
    fun `a table streaming in a list stays inside the item`() {
        for (source in listOf("- Step:\n\n  | a | b", "1. Step:\n\n   | a | b |\n   |--")) {
            val list = only(streamingMarkdown(source)) as MarkdownBlock.Items
            assertTrue(list.items.single().blocks.last() is MarkdownBlock.Table)
        }
    }

    @Test
    fun `raw HTML stays literal text beside a blocked image`() {
        assertEquals(AnnotatedString("<b>bold</b> and alt"), paragraph("<b>bold</b> and ![alt](https://example.com/x.png)"))
        assertEquals("<div onclick=\"x()\">\nblock\n</div>", paragraph("<div onclick=\"x()\">\nblock\n</div>").text)
    }
}
