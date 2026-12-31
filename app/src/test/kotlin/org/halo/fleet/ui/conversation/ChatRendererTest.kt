package org.halo.fleet.ui.conversation

import androidx.compose.ui.text.AnnotatedString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.halo.fleet.sync.Activity
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentUpdate
import org.halo.fleet.sync.Conversation
import org.halo.fleet.sync.ConversationState
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.EventPayload
import org.halo.fleet.sync.MessageRecord
import org.halo.fleet.sync.Preview
import org.halo.fleet.sync.PreviewBlock
import org.halo.fleet.sync.PreviewEvent
import org.halo.fleet.sync.RecordStatus
import org.halo.fleet.sync.StallReason
import org.halo.fleet.sync.ToolCallRecord
import org.halo.fleet.sync.Turn
import org.halo.fleet.sync.deleted
import org.halo.fleet.sync.event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the chat shows of events, previews and activity, as Fleet Web's render.js does. */
class ChatRendererTest {

    @Test
    fun `mixed attachments show one player per blob without placeholder text`() {
        val audio = buildJsonObject {
            put("type", "attachment")
            put("media_type", "audio/mpeg")
            put("blob_id", "77")
            put("name", "call.mp3")
        }
        val item = chatItems(input("1", image("7"), audio, audio)).single() as ChatItem.UserMessage
        assertEquals("", item.text)
        assertEquals("77", item.audio.single().blobId)
    }

    @Test
    fun `a collage keeps photos and videos in attachment order without duplicates`() {
        fun attachment(id: String, type: String) = buildJsonObject {
            put("type", "attachment")
            put("media_type", type)
            put("blob_id", id)
            put("name", "File $id")
        }
        val clip = attachment("9", "video/mp4")
        val item = chatItems(input(
            "1", clip, image("3"), attachment("7", "audio/mp4"), clip, attachment("03", "video/mp4"),
            attachment("8", "image/jpeg"), image("8"), attachment("2", "video/mp4"),
        )).single() as ChatItem.UserMessage
        assertEquals(listOf("9", "3", "8", "2"), item.gallery.map { it.id })
        assertEquals(listOf("File 9", "File 2"), item.gallery.mapNotNull { it.video?.name })
        assertEquals("7", item.audio.single().blobId)
        assertEquals("", item.text)
    }

    private fun payload(cursor: String, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): Event = Event.from(
        buildJsonObject {
            put("status", Event.SETTLED)
            put("cursor", cursor)
            putJsonObject("payload", build)
        },
    )

    private fun text(text: String) = buildJsonObject {
        put("type", "text")
        put("text", text)
    }

    private fun image(id: String) = buildJsonObject {
        put("type", "image")
        put("blob_id", id)
    }

    private fun input(cursor: String, vararg content: JsonObject) = payload(cursor) {
        put("type", "input")
        put("message_id", cursor)
        putJsonArray("content") { content.forEach { add(it) } }
    }

    private fun task(cursor: String, call: String, vararg content: JsonObject) = payload(cursor) {
        put("type", "input")
        put("message_id", cursor)
        putJsonArray("content") { content.forEach { add(it) } }
        putJsonObject("origin") {
            put("type", "tool_call")
            put("call_id", call)
        }
    }

    private fun reply(cursor: String, vararg output: JsonObject) = payload(cursor) {
        put("type", "model_response")
        putJsonArray("output") { output.forEach { add(it) } }
    }

    private fun state(
        events: List<Event> = emptyList(),
        activity: Activity = Activity(),
        messages: List<MessageRecord> = emptyList(),
        tools: List<ToolCallRecord> = emptyList(),
    ) = ConversationState(null, activity, events, messages, tools)

    private fun streaming(cursor: String, vararg texts: String) = Preview(
        Preview.STREAMING,
        cursor,
        texts.mapIndexed { index, text -> PreviewBlock(index, "text", text = text) }.reversed(),
    )

    private val reasoning = buildJsonObject {
        put("type", "reasoning")
        put("content", "Hidden")
    }

    private val call = buildJsonObject {
        put("type", "tool_call")
        put("id", "c1")
        put("tool", "read")
        putJsonObject("input") {}
    }

    @Test
    fun `user messages show their text, images and other blocks by type`() {
        val document = buildJsonObject { put("type", "document") }
        val items = chatItems(input("1", text("Look"), image("42"), document, image("not-a-blob")))
        assertEquals(listOf(ChatItem.UserMessage("event:1", "Look\n\n[document]", listOf(GalleryItem("42")))), items)
    }

    @Test
    fun `tool inputs including attachments stay in Trace but client and legacy messages show in chat`() {
        assertTrue(chatItems(task("1", "watch", text("Build failed"), image("42"))).isEmpty())
        val client = payload("2") {
            put("type", "input")
            putJsonArray("content") { add(text("Mine")) }
            putJsonObject("origin") { put("type", "client") }
        }
        assertEquals(listOf(ChatItem.UserMessage("event:2", "Mine", emptyList())), chatItems(client))
        assertEquals(listOf(ChatItem.UserMessage("event:3", "Old", emptyList())), chatItems(input("3", text("Old"))))
    }

    @Test
    fun `tool inputs neither split a fold nor hide replies`() {
        val events = listOf(
            task("1", "watch", text("Build failed")),
            reply("2", text("Looking."), call),
            task("3", "watch", text("Build restarted")),
            reply("4", text("Fixed.")),
            turnEnd("5"),
            task("6", "watch", text("Build passed")),
        )
        val history = ChatRenderer().render(state(events), null).history
        assertEquals(listOf("fold:4" to listOf("event:2"), "event:4"), keys(history))
    }

    private fun media(cursor: String, callId: String) = payload(cursor) {
        put("type", "tool_result")
        put("call_id", callId)
        putJsonObject("output") { putJsonArray("content") { add(image(cursor)) } }
    }

    @Test
    fun `updates stay through yields and streaming then fold together before the final reply`() {
        val renderer = ChatRenderer()
        val first = listOf(reply("1", text("Watching."), call), media("2", "c1"))
        val live = renderer.render(state(first), null)
        val yielded = first + turnEnd("3", "tool_requested")
        val idle = renderer.render(state(yielded), null, streaming("1", "Partial"))
        assertTrue(idle.preview.isEmpty())
        assertEquals(listOf("event:1", "event:2"), keys(idle.history))
        assertSame(live.history.first(), idle.history.first())
        assertSame(live.history.last(), idle.history.last())

        val events = yielded + listOf(
            task("4", "watch", text("Update")), reply("5", text("Checking."), call), event("6", "tool_result"),
            turnEnd("7", "tool_requested"), task("8", "watch", text("Done")),
        )
        val next = renderer.render(state(events), streaming("8", "All"))
        assertTrue(next.preview.single().streaming)
        val updates = listOf("event:1", "event:2", "event:5")
        assertEquals(updates, keys(next.history))

        val done = renderer.render(state(events + reply("9", text("All clear.")) + turnEnd("10")), null)
        assertEquals(listOf("fold:9" to updates, "event:9"), keys(done.history))
    }

    @Test
    fun `user messages and compactions split folds across yields`() {
        val events = listOf(
            reply("1", text("Watching."), call), media("2", "c1"), turnEnd("3", "tool_requested"),
            input("4", text("Check again")), reply("5", text("Checking.")), event("6", "compaction"),
            reply("7", text("Done.")), turnEnd("8"),
        )
        assertEquals(
            listOf("fold:4" to listOf("event:1", "event:2"), "event:4", "fold:6" to listOf("event:5"), "event:6", "event:7"),
            keys(ChatRenderer().render(state(events), null).history),
        )
    }

    @Test
    fun `a textless completion cannot use a yielded response as its final reply`() {
        val events = listOf(reply("1", text("Starting.")), reply("2", text("Waiting."), call), turnEnd("3", "tool_requested"))
        for (next in listOf(task("4", "watch"), reply("4", reasoning))) {
            val chat = ChatRenderer().render(state(events + next + turnEnd("5")), null)
            assertEquals(listOf("event:1", "event:2"), keys(chat.history))
        }
    }

    @Test
    fun `paging back extends a fold across a yield without losing earlier tool media`() {
        val renderer = ChatRenderer()
        val page = listOf(media("5", "export"), media("6", "c1"), turnEnd("7", "tool_requested"))
        assertEquals(listOf("event:5", "event:6"), keys(renderer.render(state(page), null).history))
        val older = listOf(reply("1", text("Earlier.")), turnEnd("2"), reply("3", text("Checking."), call))
        val events = older + page + reply("8", text("Done.")) + turnEnd("9")
        val partial = ConversationState(null, Activity(), events.drop(2), emptyList(), emptyList(), loadedFrom = "5")
        assertEquals(listOf("event:3", "fold:8" to listOf("event:5", "event:6"), "event:8"), keys(renderer.render(partial, null).history))
        val full = renderer.render(state(events), null)
        assertEquals(listOf("event:1", "fold:8" to listOf("event:3", "event:5", "event:6"), "event:8"), keys(full.history))
    }

    @Test
    fun `chat stays empty until a visible message arrives`() {
        val steer = MessageRecord(
            RecordStatus.PENDING,
            "m1",
            position = "1",
            mode = "steer",
            content = listOf(org.halo.fleet.sync.ContentBlock.Text("Deploy finished")),
            origin = org.halo.fleet.sync.MessageOrigin(org.halo.fleet.sync.MessageOrigin.TOOL_CALL, "watch"),
        )
        val renderer = ChatRenderer()
        val messages = listOf(steer, steer.copy(id = "m2", mode = "queue"))
        val chat = renderer.render(state(listOf(task("1", "watch", text("Deploy started"))), messages = messages), null)
        assertTrue(chat.pending.isEmpty())
        assertTrue(chat.status.empty)

        val mixed = renderer.render(state(messages = messages + steer.copy(id = "m3", origin = null)), null)
        assertEquals(listOf(ChatItem.UserMessage("message:m3", "Deploy finished", emptyList())), mixed.pending)
        assertFalse(mixed.status.empty)
    }

    @Test
    fun `replies show each run of their text, and nothing without text`() {
        val items = chatItems(reply("2", reasoning, text("First"), text("Second"), call, text("Third")))
        assertEquals(listOf("event:2", "event:2:1"), items.map { it.key })
        assertEquals(listOf("First\n\nSecond", "Third"), items.map { (it as ChatItem.AgentReply).copyText })
        assertEquals(emptyList<ChatItem>(), chatItems(reply("3", reasoning, call)))
    }

    @Test
    fun `a reply containing only a remote Markdown image shows its alt text`() {
        val source = "![Build chart](https://example.com/chart.png)"
        val item = chatItems(reply("1", text(source))).single() as ChatItem.AgentReply
        assertEquals(listOf(MarkdownBlock.Paragraph(AnnotatedString("Build chart"))), item.blocks)
        assertEquals(source, item.copyText)
    }

    @Test
    fun `tool results show only their images`() {
        fun result(vararg content: JsonObject) = payload("4") {
            put("type", "tool_result")
            put("call_id", "c1")
            putJsonObject("output") { putJsonArray("content") { content.forEach { add(it) } } }
        }
        assertEquals(listOf(ChatItem.ToolImages("event:4", listOf(GalleryItem("7")))), chatItems(result(text("ok"), image("7"), image("7"))))
        assertEquals(emptyList<ChatItem>(), chatItems(result(text("ok"))))
    }

    @Test
    fun `a detached call shows nothing, not even its images`() {
        val detach = payload("4") {
            put("type", "tool_call_detached")
            put("call_id", "c1")
            putJsonObject("output") { putJsonArray("content") { add(text("Running in the background.")); add(image("7")) } }
        }
        assertEquals(emptyList<ChatItem>(), chatItems(detach))
    }

    @Test
    fun `compactions and interruptions are markers, and completed turns show nothing`() {
        assertEquals(listOf(ChatItem.Marker("event:5", MarkerKind.Compacted)), chatItems(event("5", "compaction")))
        val interrupted = payload("6") {
            put("type", "turn_end")
            put("reason", "interrupted")
        }
        assertEquals(listOf(ChatItem.Marker("event:6", MarkerKind.Interrupted)), chatItems(interrupted))
        val completed = payload("7") {
            put("type", "turn_end")
            put("reason", "completed")
        }
        for (event in listOf(completed, deleted("8"), event("9", "something_new"))) {
            assertEquals(emptyList<ChatItem>(), chatItems(event))
        }
    }

    @Test
    fun `a refusal replaces the preview and stays outside the fold on the next turn`() {
        val refusal = payload("3") {
            put("type", "turn_end")
            put("reason", "refused")
            put("message", "Request declined.")
        }
        val events = listOf(input("1", text("Check this")), reply("2", text("Checking."), call), refusal)
        val renderer = ChatRenderer()
        val chat = renderer.render(state(events), streaming("2", "Partial"))
        assertTrue(chat.preview.isEmpty())
        assertEquals(ChatItem.Refusal("event:3", "Request declined."), chat.history.last())
        assertEquals(listOf("event:1", "event:2", "event:3"), keys(chat.history))

        val next = renderer.render(state(events + input("4", text("Something else"))), null)
        assertEquals(listOf("event:1", "fold:3" to listOf("event:2"), "event:3", "event:4"), keys(next.history))
    }

    private fun turnEnd(cursor: String, reason: String = "completed") = payload(cursor) {
        put("type", "turn_end")
        put("reason", reason)
    }

    private fun keys(items: List<ChatItem>): List<Any> =
        items.map { item -> if (item is ChatItem.Fold) item.key to item.items.map { it.key } else item.key }

    private fun span(events: List<Event>) =
        HistorySpan(events.map { it to chatItems(it) }, before = null, after = events.last().cursor)

    @Test
    fun `prepending commentary keeps the selected child in an open provisional fold`() {
        val earlier = reply("1", text("Starting"), call)
        val selected = reply("2", text("Checking"), call)
        val chat = ChatState().apply { this.earlier = span(listOf(selected)) }
        chat.toggleFold("fold:event:2")
        chat.earlier = span(listOf(earlier, selected))
        assertEquals(setOf("fold:event:1"), chat.folds)
        assertEquals("event:2", chat.showing(chat.timeline).last().key)
    }

    @Test
    fun `an open partial fold stays open as its count grows and the final reply arrives`() {
        val events = listOf(
            input("1", text("Start")), reply("2", text("Checking."), call), turnEnd("3", "tool_requested"),
            media("4", "result"), reply("5", text("Done.")), turnEnd("6"),
        )
        val chat = ChatState().apply { earlier = span(events.take(3)) }
        val partial = chat.timeline.last() as ChatItem.Fold
        chat.toggleFold(partial.key)
        chat.earlier = span(events.take(4))
        assertEquals(partial.key, chat.timeline.last().key)
        chat.earlier = span(events)
        assertEquals(setOf("fold:5"), chat.folds)
        assertEquals(listOf("event:1", "fold:5", "event:2", "event:4", "event:5"), chat.showing(chat.timeline).map { it.key })
    }

    @Test
    fun `a live turn spanning the join waits to fold while its earlier commentary is being read`() {
        val working = listOf(input("1", text("Start")), reply("2", text("Checking."), call), event("3", "tool_result"))
        val chat = ChatState().apply {
            loadedFrom = "3"
            earlier = span(working)
        }
        fun show(vararg events: Event) {
            val live = ChatRenderer().render(state(listOf(working.last()) + events), null)
            chat.showHistory(live.history, live.start)
        }
        show()
        assertEquals(listOf("event:1", "event:2"), keys(chat.timeline))
        chat.reading = { it == "event:2" }
        val final = reply("4", text("Done."))
        show(final, turnEnd("5"))
        assertEquals(listOf("event:1", "event:2", "event:4"), keys(chat.timeline))
        chat.reading = { false }
        show(final, turnEnd("5"), input("6", text("More")))
        assertEquals(listOf("event:1", "fold:4", "event:4", "event:6"), chat.timeline.map { it.key })
    }

    @Test
    fun `a new jump drops the reading exemption from the previous viewport`() {
        val chat = ChatState()
        val update = reply("3", text("Checking."), call)
        chat.showHistory(chatItems(update), from = "3")
        chat.reading = { it == "event:3" }
        val live = ChatRenderer().render(state(listOf(update, reply("4", text("Done.")), turnEnd("5"))), null)
        chat.showHistory(live.history, live.start)
        assertEquals(listOf("event:3", "event:4"), keys(chat.timeline))
        val page = span(listOf(input("1", text("Start")), reply("2", text("Looking."), call), update))
        val target = chat.timelineFor(page)
        chat.earlier = page
        assertEquals(target, chat.timeline)
        assertEquals(listOf("event:1", "fold:4", "event:4"), chat.timeline.map { it.key })
    }

    @Test
    fun `an open partial fold survives live paging before or after the answer arrives`() {
        val events = listOf(input("1", text("Start")), reply("2", text("Checking."), call),
            reply("3", text("Looking."), call), reply("4", text("Done.")), turnEnd("5"))
        for (complete in listOf(false, true)) {
            val chat = ChatState().apply {
                loadedFrom = "4"
                earlier = span(events.take(3))
            }
            chat.toggleFold(chat.timeline.last().key)
            chat.reading = { it == "event:2" }
            fun show(length: Int) {
                val live = ChatRenderer().render(state(events.subList(2, length)), null)
                chat.showHistory(live.history, live.start, from = "3")
            }
            if (!complete) show(3)
            show(5)
            assertEquals(setOf("fold:4"), chat.folds)
            assertEquals(listOf("event:1", "fold:4", "event:2", "event:3", "event:4"), chat.showing(chat.timeline).map { it.key })
        }
    }

    @Test
    fun `a gap alone cannot supersede an interruption or refusal`() {
        for (reason in listOf("interrupted", "refused")) {
            val events = listOf(input("1", text("Start")), reply("2", text("Working."), call),
                turnEnd("3", reason), event("4", "tool_result"))
            assertEquals(listOf("event:1", "event:2", "event:3"), keys(span(events).items))
        }
    }

    @Test
    fun `a jump meeting live history folds exactly as one continuous page at every seam`() {
        val events = listOf(
            input("1", text("Start")), reply("2", text("Working."), call), turnEnd("3", "tool_requested"),
            media("4", "result"), input("5", text("More")), reply("6", text("Looking."), call),
            reply("7", text("Found it.")), turnEnd("8"), reply("9", text("Next.")), turnEnd("10", "interrupted"),
            input("11", text("Continue")), reply("12", text("Checking."), call),
        )
        for (length in 2..events.size) {
            val loaded = events.take(length)
            val expected = keys(ChatRenderer().render(state(loaded), null).history)
            for (seam in 1 until length) {
                val live = ChatRenderer().render(state(loaded.drop(seam)), null)
                val page = span(loaded.take(seam + 1))
                assertEquals("$length events, seam at $seam", expected,
                    keys(page.history(live.history, events[seam].cursor, live.start)))
            }
        }
    }

    @Test
    fun `a completed turn folds the messages before its final reply`() {
        val events = listOf(
            input("1", text("Fix the build")),
            reply("2", text("Reading the config."), call),
            event("3", "tool_result"),
            input("4", text("Check the flake too")),
            reply("5", text("Checking the flake."), call),
            reply("6", text("Done.")),
            turnEnd("7"),
        )
        val history = ChatRenderer().render(state(events), null).history
        assertEquals(
            listOf("event:1", "fold:4" to listOf("event:2"), "event:4", "fold:6" to listOf("event:5"), "event:6"),
            keys(history),
        )
    }

    @Test
    fun `each run of text is a reply, and only the turn's last stays out of the fold`() {
        val search = buildJsonObject {
            put("type", "provider_tool_call")
            put("call_id", "s")
            put("name", "web_search")
        }
        val response = reply("2", search, text("Search 1."), search, text("Search 2."), search, text("Found it."))
        val history = ChatRenderer().render(state(listOf(input("1", text("Find it")), response, turnEnd("3"))), null).history
        assertEquals(listOf("event:1", "fold:2" to listOf("event:2", "event:2:1"), "event:2:2"), keys(history))

        val preview = Preview(
            Preview.STREAMING,
            "1",
            listOf(PreviewBlock(0, "text", text = "Search 1."), PreviewBlock(1, "provider_tool_call"), PreviewBlock(2, "text", text = "Found")),
        )
        assertEquals(listOf(ChatItem.PREVIEW, "preview:1"), previewReplies(preview).map { it.key })
        // A run another block follows can be copied while the rest streams.
        assertEquals(listOf("Search 1.", null), previewReplies(preview).map { it.copyText })
    }

    @Test
    fun `only the text still streaming has its Markdown completed for display`() {
        val source = "**bold"
        val preview = streaming("1", source, source)
        assertEquals(parseMarkdown(source) + parseMarkdown("**bold**"), previewReplies(preview).single().blocks)
        val ended = preview.copy(output = preview.output + PreviewBlock(2, "provider_tool_call"))
        assertEquals(parseMarkdown(source) + parseMarkdown(source), previewReplies(ended).single().blocks)
        assertEquals("$source\n\n$source", previewReplies(ended).single().copyText)
    }

    @Test
    fun `events before the loaded history belong to no turn`() {
        val events = listOf(reply("2", text("Earlier.")), reply("201", text("Reading."), call), reply("202", text("Done.")), turnEnd("203"))
        val history = ChatRenderer().render(ConversationState(null, Activity(), events, emptyList(), emptyList(), loadedFrom = "201"), null).history
        assertEquals(listOf("event:2", "fold:202" to listOf("event:201"), "event:202"), keys(history))
    }

    @Test
    fun `an interrupted turn folds up to its marker once another turn begins`() {
        val interrupted = listOf(
            input("1", text("Fix the build")),
            reply("2", text("Reading the file."), call),
            event("3", "tool_result"),
            reply("4", text("Checking the tests."), call),
            turnEnd("5", "interrupted"),
        )
        // A call that outlived the turn does not begin another.
        val waiting = ChatRenderer().render(state(interrupted + event("6", "tool_result")), null).history
        assertTrue(waiting.none { it is ChatItem.Fold })

        val history = ChatRenderer().render(state(interrupted + event("6", "tool_result") + input("7", text("Try again"))), null).history
        assertEquals(listOf("event:1", "fold:5" to listOf("event:2", "event:4"), "event:5", "event:7"), keys(history))

        // A response or compaction begins one too, whether or not it shows anything.
        for (next in listOf(event("7", EventPayload.MODEL_RESPONSE), event("7", EventPayload.COMPACTION))) {
            assertEquals("fold:5", ChatRenderer().render(state(interrupted + next), null).history[1].key)
        }
    }

    @Test
    fun `turns that did not complete with a shown reply keep their messages`() {
        val working = listOf(input("1", text("Fix the build")), reply("2", text("Reading the config."), call))
        val interrupted = working + turnEnd("3", "interrupted")
        val silent = working + reply("3", reasoning) + turnEnd("4")
        val blank = working + reply("3", text(" \n ")) + turnEnd("4")
        for (events in listOf(working, interrupted, silent, blank)) {
            val history = ChatRenderer().render(state(events), null).history
            assertEquals(events.flatMap { chatItems(it) }.map { it.key }, keys(history))
        }
    }

    @Test
    fun `items of unchanged events are reused`() {
        val renderer = ChatRenderer()
        val first = input("1", text("Hi"))
        val one = renderer.render(state(listOf(first)), null)
        val two = renderer.render(state(listOf(first, reply("2", text("Hello")))), null)
        assertSame(one.history[0], two.history[0])
        // A preview token leaves the history list itself alone.
        val three = renderer.render(state(listOf(first, reply("2", text("Hello")))), streaming("2", "More"))
        assertEquals(two.history, three.history)
    }

    @Test
    fun `the preview shows its text blocks in order, until an event answers it`() {
        val renderer = ChatRenderer()
        val preview = streaming("1", "One", "Two")
        val shown = renderer.render(state(listOf(input("1"))), preview).preview.single()
        assertEquals(listOf("One", "Two"), shown.blocks.map { (it as MarkdownBlock.Paragraph).text.text })
        assertTrue(shown.streaming)

        // The reply may arrive on its stream before the preview's stream says so.
        val answered = renderer.render(state(listOf(input("1"), reply("2", text("One Two")))), preview)
        assertTrue(answered.preview.isEmpty())
    }

    @Test
    fun `a preview without text shows the working indicator instead`() {
        val renderer = ChatRenderer()
        val thinking = Preview(Preview.STREAMING, "1", listOf(PreviewBlock(0, "reasoning", text = "Hmm")))
        val chat = renderer.render(state(listOf(input("1"))), thinking)
        assertTrue(chat.preview.isEmpty())
        assertEquals(Indicator.Working, chat.status.indicator)
    }

    @Test
    fun `a reply in progress stays until its response arrives, whichever stream comes first`() {
        val log = Conversation()
        val renderer = ChatRenderer()
        val renders = ArrayList<RenderedChat>()
        val render = { log.view.value.let { renders += renderer.render(it.state, it.preview, it.ended) } }
        log.update(AgentUpdate(activity = Activity(turn = Turn.ACTIVE), events = listOf(input("1", text("Hi")))), "10")
        log.previewEvent(PreviewEvent.Replace(Preview(Preview.STREAMING, "1", listOf(PreviewBlock(0, "text", text = "Hello there")))))
        render()

        log.previewEvent(PreviewEvent.Replace(Preview(Preview.IDLE)))
        render()
        log.update(AgentUpdate(activity = Activity(turn = Turn.ACTIVE)), "11")
        render()
        log.update(AgentUpdate(activity = Activity(), events = listOf(reply("2", text("Hello there")), turnEnd("3"))), "12")
        render()

        for (chat in renders) {
            assertEquals(1, chat.preview.size + chat.history.count { it.key == "event:2" })
            assertNull(chat.status.indicator)
            assertFalse("event:2" in chat.rising)
        }
    }

    @Test
    fun `a run of text that has ended leaves the indicator to show the work after it`() {
        val renderer = ChatRenderer()
        val searching = Preview(Preview.STREAMING, "1", listOf(PreviewBlock(0, "text", text = "Search 1."), PreviewBlock(1, "provider_tool_call")))
        assertEquals(Indicator.Working, renderer.render(state(listOf(input("1"))), searching).status.indicator)

        val writing = searching.copy(output = searching.output + PreviewBlock(2, "text", text = "Found"))
        assertNull(renderer.render(state(listOf(input("1"))), writing).status.indicator)
    }

    @Test
    fun `the indicator says what the agent is doing, unless the preview shows it`() {
        val renderer = ChatRenderer()
        val active = Activity(turn = Turn.ACTIVE)
        assertEquals(Indicator.Working, renderer.render(state(activity = active), null).status.indicator)
        assertNull(renderer.render(state(activity = active), streaming("0", "Hi")).status.indicator)
        assertEquals(
            Indicator.Interrupting,
            renderer.render(state(activity = active.copy(interruptPending = true)), streaming("0", "Hi")).status.indicator,
        )
        assertEquals(Indicator.Compacting, renderer.render(state(), Preview(Preview.COMPACTING, "0")).status.indicator)
        val sync = ToolCallRecord(RecordStatus.PENDING, "c1", tool = "read")
        assertEquals(Indicator.Working, renderer.render(state(tools = listOf(sync)), null).status.indicator)
        // A stall notice takes the indicator's place.
        val stalled = active.copy(stalled = StallReason("model_error"))
        assertNull(renderer.render(state(activity = stalled), null).status.indicator)
    }

    @Test
    fun `async calls after the turn run in the background until their results load`() {
        val renderer = ChatRenderer()
        val async = ToolCallRecord(RecordStatus.PENDING, "c1", tool = "watch", isAsync = true)
        val running = renderer.render(state(listOf(input("1")), tools = listOf(async)), null).status
        assertEquals(ChatStatus(background = true), running)

        val busy = renderer.render(state(listOf(input("1")), Activity(turn = Turn.ACTIVE), tools = listOf(async)), null).status
        assertEquals(ChatStatus(indicator = Indicator.Working), busy)

        val result = payload("2") {
            put("type", "tool_result")
            put("call_id", "c1")
            putJsonObject("output") { putJsonArray("content") {} }
        }
        assertEquals(ChatStatus(), renderer.render(state(listOf(input("1"), result), tools = listOf(async)), null).status)
    }

    @Test
    fun `async calls alone leave nothing to interrupt, and a synchronous call or an active turn does`() {
        val agent = AgentDetails(id = "7")
        val async = ToolCallRecord(RecordStatus.PENDING, "c1", tool = "watch", isAsync = true)
        val sync = ToolCallRecord(RecordStatus.PENDING, "c2", tool = "read")
        fun interruptible(activity: Activity, tools: List<ToolCallRecord>) =
            ChatRenderer().render(ConversationState(agent, activity, listOf(input("1")), emptyList(), tools), null).turn.interruptible

        assertFalse(interruptible(Activity(), listOf(async)))
        assertTrue(interruptible(Activity(), listOf(async, sync)))
        assertTrue(interruptible(Activity(turn = Turn.ACTIVE), listOf(async)))
    }

    @Test
    fun `an empty conversation says so`() {
        assertEquals(ChatStatus(empty = true), ChatRenderer().render(state(), null).status)
        val message = MessageRecord(RecordStatus.PENDING, "m1", position = "1", mode = "queue")
        assertEquals(ChatStatus(), ChatRenderer().render(state(messages = listOf(message)), null).status)
    }

    @Test
    fun `steering messages show at once, and queued ones wait by the composer`() {
        val steer = MessageRecord(RecordStatus.PENDING, "m1", position = "1", mode = "steer", content = listOf())
        val queue = MessageRecord(RecordStatus.PENDING, "m2", position = "2", mode = "queue")
        val chat = ChatRenderer().render(state(messages = listOf(steer, queue)), null)
        assertEquals(listOf("message:m1"), chat.pending.map { it.key })
    }

    @Test
    fun `new messages at the end rise in, but not what replaces a preview or pending message`() {
        val renderer = ChatRenderer()
        val first = input("1", text("Hi"))
        renderer.render(state(listOf(first)), null)
        assertEquals(setOf("event:2"), renderer.render(state(listOf(first, reply("2", text("Yo")))), null).rising)

        renderer.render(state(listOf(first)), streaming("1", "Yo"))
        assertEquals(emptySet<String>(), renderer.render(state(listOf(first, reply("2", text("Yo")))), null).rising)
    }
}
