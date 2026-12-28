package org.halo.fleet.ui.queue

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.MessageOrigin

/** A queued message with [text], [images] and [others] attachments, sent by tool call [call] when given. */
fun queued(id: String, text: String, images: Int = 0, others: Int = 0, call: String? = null) = QueuedMessage(
    id,
    buildList {
        if (text.isNotEmpty()) add(ContentBlock.Text(text))
        repeat(images) { add(ContentBlock.Image("${it + 1}")) }
        repeat(others) { add(ContentBlock.Unknown("document", buildJsonObject { put("type", "document") })) }
    },
    call?.let { MessageOrigin(MessageOrigin.TOOL_CALL, it) },
)
