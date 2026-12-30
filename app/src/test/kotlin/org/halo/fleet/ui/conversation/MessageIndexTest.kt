package org.halo.fleet.ui.conversation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.input
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageIndexTest {
    private val loaded = LoadedMessages(listOf(
        ChatItem.UserMessage("event:8", "The invoice", emptyList()),
        ChatItem.Marker("event:9", MarkerKind.Compacted),
        ChatItem.UserMessage("event:15", "Any changes?", emptyList()),
        ChatItem.UserMessage("event:18", "text ".repeat(500) + "INVOICE 7", emptyList()),
    ))
    private val paths = mutableListOf<String>()
    private fun index(response: (String) -> String) = MessageIndex("17", { path ->
        paths += path
        ApiResponse(FleetJson.parseToJsonElement(response(path)), "700")
    }, Dispatchers.Unconfined)

    @Test
    fun `reply-only pages keep a stable anchor and ignore an earlier isolated input`() {
        val sparse = ChatItem.UserMessage("event:50", "Isolated", emptyList())
        val marker = MessageMarker("400", 3, 3)
        for (last in 490..494) {
            val replies = listOf(400, 450, last).map { ChatItem.AgentReply("event:$it", emptyList(), "Reply") }
            for (history in listOf(replies, listOf(sparse) + replies)) {
                val loaded = LoadedMessages(history, loadedFrom = "400")
                assertNull(loaded.lastInput)
                assertEquals("400", loaded.end)
                assertEquals(3, loaded.globalPosition("450", marker))
                assertEquals(0, loaded.globalPosition("50", marker))
            }
        }
    }

    @Test
    fun `progress counts client inputs not intervening events or the size of the page`() {
        val marker = MessageMarker("18", 43, 216)
        assertEquals(40, loaded.globalPosition("7", marker))
        assertEquals(41, loaded.globalPosition("9", marker))
        assertEquals(42, loaded.globalPosition("15", marker))
        assertEquals(43, loaded.globalPosition("18", marker))
        assertEquals(0, loaded.globalPosition("15", marker.copy(end = "901")))
    }

    @Test
    fun `a lone live event outside the loaded range cannot hide or duplicate a sought page`() {
        val live = listOf(50, 400, 500).map { ChatItem.UserMessage("event:$it", "Live $it", emptyList()) }
        val events = (100..199).map { input("$it").let { event -> event to chatItems(event) } }
        val page = HistorySpan(events, "100", "199")
        assertTrue(page.separated("400"))
        assertEquals("event:100", page.history(live, "400").first().key)
        val joined = HistorySpan(events, "100", "411").history(live, "400")
        assertEquals(page.items + live.drop(1), joined)
    }

    @Test
    fun `a jump ahead of the subscription stays visible while live history catches up`() {
        val event = input("501")
        val page = HistorySpan(listOf(event to chatItems(event)), "501", null)
        val live = listOf(ChatItem.UserMessage("event:500", "Live", emptyList()))
        assertEquals("event:501", page.history(live, "400").single().key)
        assertEquals(live + page.items, page.history(live + page.items, "400"))
    }

    @Test
    fun `a complete chat searches locally and clears the query without resetting position`() = runTest {
        val selection = MessageSelection(loaded, "17", false, null)
        assertEquals(2, selection.position)
        selection.edit("invoice")
        selection.search()
        assertEquals(listOf(1, 3), selection.hits)
        assertEquals(1, selection.position)
        selection.step(-1)
        selection.loadPreview()
        assertTrue(selection.preview!!.preview.contains("INVOICE 7"))
        selection.edit("")
        assertEquals(3, selection.position)
        selection.step(-1)
        selection.loadPreview()
        assertEquals("15", selection.preview!!.cursor)
    }

    @Test
    fun `jump accepts only the preview and query still displayed`() {
        val panel = MessageSelection(loaded, "8", true, null)
        val displayed = panel.preview
        panel.jump("invoice", displayed)
        assertNull(panel.jumpCursor)
        panel.select(2)
        panel.jump("", displayed)
        assertNull(panel.jumpCursor)
        panel.jump("", panel.preview)
        assertEquals("15", panel.jumpCursor)
    }

    @Test
    fun `a late local excerpt cannot replace a new query`() = runTest {
        val panel = MessageSelection(loaded, "18", true, null)
        panel.edit("text")
        panel.search()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { panel.loadPreview() }
        panel.edit("invoice")
        first.join()
        panel.search()
        panel.loadPreview()
        assertTrue(panel.preview!!.preview.contains("INVOICE 7"))
    }

    @Test
    fun `a server without the index explicitly narrows search and never walks the event log`() = runTest {
        val selection = MessageSelection(loaded, null, true, index { throw ApiError(404, null, "Not found") })
        selection.open()
        assertTrue(selection.limited)
        selection.edit("change")
        selection.search()
        selection.loadPreview()
        assertEquals("15", selection.preview!!.cursor)
        assertEquals(listOf("/agents/17/message-index?limit=61"), paths)
    }

    @Test
    fun `one page serves nearby ticks including nonmatches and the scale stays fixed as new messages arrive`() = runTest {
        val service = index { path ->
            when (path) {
                "/agents/17/message-index?limit=61&around=90000" ->
                    """{"total":24000,"messages":[{"position":18360,"cursor":"89999","preview":"Now"}]}"""
                "/agents/17/message-index?search=a%26b%2B" -> """{"positions":[6647,6653,24001]}"""
                "/agents/17/message-index?limit=61&offset=6622&highlight=a%26b%2B" ->
                    """{"total":24001,"messages":[{"position":6652,"cursor":"7500","preview":"before"},
                        {"position":6653,"cursor":"7600","preview":"… a&b+"}]}"""
                else -> error(path)
            }
        }
        val selection = MessageSelection(loaded, "90000", true, service)
        selection.open()
        assertEquals(18360, selection.position)
        selection.edit("a&b+")
        selection.search()
        assertEquals(listOf(6647, 6653), selection.hits)
        selection.loadPreview()
        assertEquals("7600", selection.preview!!.cursor)
        selection.select(6652)
        selection.loadPreview()
        assertEquals("before", selection.preview!!.preview)
        assertEquals(24000, selection.total)
        selection.step(-1)
        assertEquals(6647, selection.position)
        assertNull(selection.preview)
        assertEquals(3, paths.size)
    }

    @Test
    fun `an early drag uses the final compact span rather than the loaded message count`() = runTest {
        val service = index { """{"total":5,"messages":[{"position":3,"cursor":"8","preview":"The invoice"}]}""" }
        val selection = MessageSelection(loaded, "8", false, service)
        selection.seek(offset = 32f, width = 252, density = 1f)
        selection.open()
        assertEquals(4, selection.position)
    }

    @Test
    fun `opening before the marker arrives pins the loaded range by a shared input`() = runTest {
        val service = index { """{"total":216,"messages":[{"position":214,"cursor":"8","preview":"The invoice"}]}""" }
        val pages = MessagePages()
        MessageSelection(loaded, "9", false, service, pages).open()
        val next = MessageSelection(loaded, "15", false, service, pages)
        next.open()
        assertEquals(215, next.position)
        assertEquals("Any changes?", next.preview?.preview)
        assertEquals(1, paths.size)
    }

    @Test
    fun `reopening and revisiting remote pages reuses previews without mixing highlights`() = runTest {
        val service = index { path ->
            when {
                "search=invoice" in path -> """{"positions":[12]}"""
                "highlight=invoice" in path -> """{"total":216,"messages":[{"position":12,"cursor":"4","preview":"… invoice"}]}"""
                "offset=0" in path -> """{"total":216,"messages":[{"position":12,"cursor":"4","preview":"First"}]}"""
                "offset=52" in path -> """{"total":216,"messages":[{"position":83,"cursor":"5","preview":"Second"}]}"""
                else -> error(path)
            }
        }
        val pages = MessagePages()
        val last = MessagePreview(216, "18", "Last")
        pages.pin(MessagePage(216, listOf(last)), MessageMarker("18", 216, 216))
        repeat(2) {
            val panel = MessageSelection(loaded, "15", false, service, pages)
            assertFalse(panel.opening)
            panel.open()
            assertEquals("Any changes?", panel.preview?.preview)
            for ((at, expected) in listOf(12 to "First", 83 to "Second", 12 to "First")) {
                panel.select(at)
                panel.loadPreview()
                assertEquals(expected, panel.preview?.preview)
            }
            panel.edit("invoice")
            panel.search()
            panel.loadPreview()
            assertEquals("… invoice", panel.preview?.preview)
            panel.edit("")
            assertEquals("First", panel.preview?.preview)
        }
        assertEquals(3, paths.count { "offset=" in it })
    }

    @Test
    fun `a cancelled index read does not switch to partial search`() = runTest {
        val selection = MessageSelection(loaded, null, false, index { throw CancellationException() })
        assertTrue(runCatching { selection.open() }.exceptionOrNull() is CancellationException)
        assertFalse(selection.limited)
    }

    @Test
    fun `jump includes the selected input without truncating its cursor or fetching intervening events`() = runTest {
        val cursor = "18446744073709551616"
        val service = index { """[{"cursor":"$cursor","payload":{"type":"input","content":[{"type":"text","text":"Here"}]}}]""" }
        val result = service.jump(cursor)
        assertEquals("/agents/17/events?direction=forward&limit=100&from=18446744073709551615", paths.single())
        assertEquals("Here", (result.items.single() as ChatItem.UserMessage).text)
        assertEquals(cursor, result.before)
        assertNull(result.after)
    }

    @Test
    fun `the first event has no lower bound and a missing target cannot silently jump elsewhere`() = runTest {
        val service = index { """[{"cursor":"1","payload":{"type":"input","content":[]}}]""" }
        assertTrue(runCatching { service.jump("0") }.isFailure)
        assertEquals("/agents/17/events?direction=forward&limit=100", paths.single())
        assertTrue(runCatching { service.jump("1&until=4") }.isFailure)
        assertEquals(1, paths.size)
    }
}
