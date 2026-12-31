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
    fun `an early run before the centered page uses its marker or seeks by position`() = runTest {
        val replies = (0..63).map {
            val key = if (it == 0) "event:9" else "event:9:$it"
            ChatItem.AgentReply(key, emptyList(), "Run $it")
        }
        val service = index { path ->
            val runs = if ("around=" in path) 3..63 else {
                val offset = path.substringAfter("offset=").substringBefore('&').toInt()
                offset..offset
            }
            val rows = runs.joinToString { """{"position":${it + 1},"cursor":"9","run":$it,"author":"agent","preview":"Run $it"}""" }
            """{"total":64,"messages":[$rows]}"""
        }
        val panel = MessageSelection(LoadedMessages(replies), "9", false, service)
        panel.open()
        assertEquals("event:9", panel.preview?.key)
        assertEquals(1, paths.size)
        val remote = MessageSelection(LoadedMessages(emptyList()), "9", false, service, anchorRun = 1)
        remote.open()
        assertEquals(2, remote.position)
    }

    @Test
    fun `every author is explicit on both the opening page and the search`() = runTest {
        for ((scope, name) in listOf(MessageScope.User to "user", MessageScope.Agent to "agent", MessageScope.All to "all")) {
            val service = index { path ->
                if ("search=" in path) """{"positions":[1]}""" else {
                    val author = if (scope == MessageScope.Agent) "agent" else "user"
                    """{"total":4,"messages":[{"position":4,"cursor":"18","author":"$author","preview":"Last"}]}"""
                }
            }
            val panel = MessageSelection(loaded.filtered(scope), "18", true, service)
            panel.open()
            panel.edit("invoice")
            panel.search()
            assertEquals(listOf(1), panel.hits)
            assertEquals(4, panel.total)
            assertEquals("/agents/17/message-index?limit=61&around=18&author=$name", paths[paths.size - 2])
            assertEquals("/agents/17/message-index?search=invoice&author=$name", paths.last())
        }
    }

    @Test
    fun `unlabelled messages cannot establish a conversation scale`() = runTest {
        val service = index { """{"total":1,"messages":[{"position":1,"cursor":"8","preview":"The invoice"}]}""" }
        val panel = MessageSelection(loaded, "8", false, service)
        panel.open()
        assertTrue(panel.openFailed)
        assertNull(panel.preview)
    }

    @Test
    fun `scope changes reanchor by cursor and run with independent positions and highlights`() = runTest {
        val service = index { path ->
            when (path.substringAfter('?')) {
                "limit=61&around=9&author=all" -> """{"total":12,"messages":[
                    {"position":5,"cursor":"9","author":"agent","preview":"First"},
                    {"position":6,"cursor":"9","run":1,"author":"agent","preview":"Second"}]}"""
                "limit=61&around=9&author=agent" -> """{"total":7,"messages":[
                    {"position":3,"cursor":"9","run":1,"author":"agent","preview":"Second"}]}"""
                "search=fee&author=agent" -> """{"positions":[5]}"""
                "limit=61&offset=0&highlight=fee&author=agent" -> """{"total":7,"messages":[
                    {"position":5,"cursor":"12","run":2,"author":"agent","preview":"A fee"}]}"""
                else -> error(path)
            }
        }
        val all = MessageSelection(loaded, "9", false, service)
        all.open()
        assertEquals(5, all.position)
        all.select(6)
        val replies = all.filtered(MessageScope.Agent)
        replies.open()
        assertEquals(3, replies.position)
        assertEquals("event:9:1", replies.preview?.key)
        replies.edit("fee")
        replies.search()
        replies.loadPreview()
        assertEquals("event:12:2", replies.preview?.key)
        assertEquals("A fee", replies.preview?.preview)
        replies.edit("")
        assertEquals(MessageScope.Agent, replies.scope)
        assertEquals(5, replies.position)
        assertEquals(7, replies.total)
    }

    @Test
    fun `a distant jump validates a later run even if commentary starts the page`() = runTest {
        val service = index { """[
            {"cursor":"30","payload":{"type":"model_response","output":[
                {"type":"text","text":"Checking"},{"type":"reasoning"},{"type":"text","text":"Details"}]}},
            {"cursor":"31","payload":{"type":"model_response","output":[{"type":"text","text":"Answer"}]}},
            {"cursor":"32","payload":{"type":"turn_end","reason":"completed"}}
        ]""" }
        val fold = service.jump("30", 1).items.first() as ChatItem.Fold
        assertEquals("event:30:1", fold.items.last().key)
        assertTrue(runCatching { service.jump("30", 2) }.isFailure)
    }

    @Test
    fun `reply-only pages keep a stable anchor and ignore an earlier isolated input`() {
        val sparse = ChatItem.UserMessage("event:50", "Isolated", emptyList())
        val marker = MessageMarker("400", 3, 3)
        for (last in 490..494) {
            val replies = listOf(400, 450, last).map { ChatItem.AgentReply("event:$it", emptyList(), "Reply") }
            for (history in listOf(replies, listOf(sparse) + replies)) {
                val loaded = LoadedMessages(history, loadedFrom = "400").filtered(MessageScope.User)
                assertNull(loaded.last)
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
        assertNull(panel.target?.cursor)
        panel.select(2)
        panel.jump("", displayed)
        assertNull(panel.target?.cursor)
        panel.jump("", panel.preview)
        assertEquals("15", panel.target?.cursor)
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
    fun `failed index reads never expose partial previews or search the loaded range`() = runTest {
        for (status in listOf(400, 404, 503)) {
            val service = index { throw ApiError(status, null, "Unavailable") }
            val panel = MessageSelection(loaded, null, true, service)
            panel.edit("invoice")
            panel.open()
            panel.search()
            panel.loadPreview()
            assertTrue(panel.openFailed)
            assertEquals(0, panel.total)
            assertNull(panel.preview)
            assertNull(panel.previewRequest)
            assertTrue(panel.hits.isEmpty())
        }
        assertEquals(List(3) { "/agents/17/message-index?limit=61&author=all" }, paths)
    }

    @Test
    fun `one page serves nearby ticks including nonmatches and the scale stays fixed as new messages arrive`() = runTest {
        val service = index { path ->
            when (path) {
                "/agents/17/message-index?limit=61&around=90000&author=all" ->
                    """{"total":24000,"messages":[{"position":18360,"cursor":"89999","author":"user","preview":"Now"}]}"""
                "/agents/17/message-index?search=a%26b%2B&author=all" -> """{"positions":[6647,6653,24001]}"""
                "/agents/17/message-index?limit=61&offset=6622&highlight=a%26b%2B&author=all" ->
                    """{"total":24001,"messages":[{"position":6652,"cursor":"7500","author":"user","preview":"before"},
                        {"position":6653,"cursor":"7600","author":"user","preview":"… a&b+"}]}"""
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
        val service = index { """{"total":5,"messages":[{"position":3,"cursor":"8","author":"user","preview":"The invoice"}]}""" }
        val selection = MessageSelection(loaded, "8", false, service)
        selection.seek(offset = 32f, width = 252, density = 1f)
        selection.open()
        assertEquals(4, selection.position)
    }

    @Test
    fun `opening before the marker arrives pins the loaded range by a shared input`() = runTest {
        val service = index { """{"total":216,"messages":[{"position":214,"cursor":"8","author":"user","preview":"The invoice"}]}""" }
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
                "highlight=invoice" in path -> """{"total":216,"messages":[{"position":12,"cursor":"4","author":"user","preview":"… invoice"}]}"""
                "offset=0" in path -> """{"total":216,"messages":[{"position":12,"cursor":"4","author":"user","preview":"First"}]}"""
                "offset=52" in path -> """{"total":216,"messages":[{"position":83,"cursor":"5","author":"user","preview":"Second"}]}"""
                else -> error(path)
            }
        }
        val pages = MessagePages()
        val last = MessagePreview(216, "18", "Last", MessageScope.User)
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
    fun `a cancelled index read is not an opening failure`() = runTest {
        val selection = MessageSelection(loaded, null, false, index { throw CancellationException() })
        assertTrue(runCatching { selection.open() }.exceptionOrNull() is CancellationException)
        assertFalse(selection.openFailed)
        assertTrue(selection.opening)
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
