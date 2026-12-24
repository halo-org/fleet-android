package org.halo.fleet.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import kotlinx.coroutines.Dispatchers
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.ChatItem
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ChatStatus
import org.halo.fleet.ui.conversation.GalleryItem
import org.halo.fleet.ui.conversation.Indicator
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.conversation.MarkerKind
import org.halo.fleet.ui.conversation.ReadingPosition
import org.halo.fleet.ui.conversation.parseMarkdown
import java.io.ByteArrayOutputStream

/** Conversations with something of everything the chat shows, for screenshots. */
object SampleConversation {

    const val BROKEN_IMAGE = "999"
    const val NARROW_IMAGE = "998"

    /**
     * Images drawn on the spot: a wide one for “1”, a square, a wide and a
     * tall one in other colours for “3” to “5”, a narrow one, and a tall one for anything else.
     */
    val images = BlobImages(
        fetch = { id ->
            if (id == BROKEN_IMAGE) error("No such blob")
            when (id) {
                "1" -> image(640, 400)
                "3" -> image(500, 500, 0xFF3F8F7A.toInt(), 0xFFD6E86B.toInt())
                "4" -> image(800, 450, 0xFF8E4E9E.toInt(), 0xFFF0A3A3.toInt())
                "5" -> image(400, 640, 0xFF2E4F6E.toInt(), 0xFF8FD3E8.toInt())
                NARROW_IMAGE -> image(60, 600)
                else -> image(360, 560)
            }
        },
        poster = { id ->
            when (id) {
                "81" -> gradient(360, 560, 0xFFB66078.toInt(), 0xFFFFD495.toInt())
                "82" -> gradient(640, 360, 0xFF21666C.toInt(), 0xFFBAD875.toInt())
                else -> null
            }
        },
        decoding = Dispatchers.Unconfined,
    )

    private const val REPLY = """## Deploy notes

The release is **ready**, with two changes and one *small* fix:

1. Faster startup on a cold boot
2. Retries for `fetch` calls

- [x] Migrations checked
- [ ] Changelog updated

```kotlin
fun main() = println("Deploying build 2.4.1 to production with the new config")
```

| Service | Region | Status |
|---|---|:---:|
| api | eu-west | ok |
| web | us-east | `degraded` |

> Deploy after 18:00 to avoid peak traffic.

See [the runbook](https://example.com/runbook) for details. <b>Raw HTML</b> stays text.

---

That's all."""

    private const val LONG_REPLY = """# Rollout plan

We can ship 2.4 this week. The risky part is the billing migration, so it goes last and stays behind a flag until the numbers look right.

The other two changes are small and already ran on staging for two days without a single error.

## Order of changes

1. Deploy the API with the new retry policy.
   - Watch the error rate for an hour.
   - Roll back if it rises above 0.5%.
2. Turn on the cold-boot cache for 10% of devices.
3. Run the billing migration in the evening window.

### Before each step

- Dashboards are green
- On-call knows the plan
  - Primary: Ana
  - Secondary: Raj

Turn the flag on with:

```sh
fleet flags set billing.v2 --percent 10
```

> If anything looks off, stop and page the on-call engineer before going on.

## After the release

Close the tracking issue and post a short summary in the release channel, with anything that surprised us so the next rollout goes more smoothly."""

    private fun reply(cursor: String, text: String) =
        ChatItem.AgentReply("event:$cursor", parseMarkdown(text), copyText = text)

    private fun user(cursor: String, text: String, vararg images: String) =
        ChatItem.UserMessage("event:$cursor", text, images.map(::GalleryItem))

    /** A finished exchange with Markdown and images, read from its top. */
    fun markdown() = ChatState(
        load = LoadState.Ready,
        history = listOf(
            user("1", "Can you summarise the deploy notes and check the build?", "1"),
            reply("2", REPLY),
            ChatItem.ToolImages("event:4", listOf("2", BROKEN_IMAGE).map(::GalleryItem)),
            user("5", "Thanks!"),
        ),
        restore = ReadingPosition(end = false, key = "event:1"),
    )

    /** A background task's message among the user's, and the agent's answer to it. */
    fun task() = ChatState(
        load = LoadState.Ready,
        history = listOf(
            user("1", "Watch the nightly build and tell me if it fails."),
            reply("2", "I'm watching it, and I'll tell you if it fails."),
            ChatItem.TaskMessage("event:5", "The nightly build failed: :app:lintDebug found 2 unused strings.", emptyList()),
            reply("6", "The nightly build failed on lint: two strings are unused. Shall I remove them?"),
        ),
    )

    /** Messages with one, two and three images, the latest in view. */
    fun pictures() = ChatState(
        load = LoadState.Ready,
        history = listOf(
            user("1", "The settings screen crashes when I open it.", "2"),
            reply("2", "Thanks. Can you send the screens just before it?"),
            user("3", "", "3", "4"),
            user("4", "And these are from the tablet.", "5", "1", "3"),
        ),
    )

    fun blobReply() = ChatState(
        load = LoadState.Ready,
        history = listOf(
            reply("1", "Latest build: ![Chart](fleet://blob/4) [Open chart](fleet://blob/4)\n\n![Old build](fleet://blob/999)"),
        ),
    )

    fun videos(): ChatState {
        fun video(id: String) = GalleryItem(id, ContentBlock.Attachment(id, "video/mp4", "Clip $id.mp4"))
        return ChatState(
            load = LoadState.Ready,
            history = listOf(
                ChatItem.UserMessage("event:1", "", listOf(video("81"), video("82"))),
                ChatItem.UserMessage("event:2", "Can you compare these?", listOf(GalleryItem("1"), video("82"), GalleryItem("4"))),
                ChatItem.ToolImages("event:3", listOf(video("82"), GalleryItem("5"), GalleryItem("4"), video("81"), GalleryItem("3"))),
            ),
        )
    }

    /** Six images in one message, and two from a tool, the latest in view. */
    fun collage() = ChatState(
        load = LoadState.Ready,
        history = listOf(
            user("1", "Here is every step, in order.", "1", "3", "4", "5", "2", "3"),
            reply("2", "I'll compare them with the build from yesterday."),
            ChatItem.ToolImages("event:3", listOf("4", "5").map(::GalleryItem)),
        ),
    )

    /** A long, varied reply between short messages, read from its top, for the rhythm of text. */
    fun reading() = ChatState(
        load = LoadState.Ready,
        history = listOf(
            user("1", "How should we roll out 2.4?"),
            reply("2", LONG_REPLY),
            user("3", "Sounds good. Go ahead with the first step."),
            reply("4", "Deploying the API now. I'll report the error rate in an hour."),
        ),
        restore = ReadingPosition(end = false, key = "event:1"),
    )

    /** Two finished turns, read from the top, with the first turn's earlier messages folded and the second's open. */
    fun folded() = ChatState(
        load = LoadState.Ready,
        history = listOf(
            user("1", "Why does the release build fail?"),
            ChatItem.Fold(
                "fold:5",
                listOf(reply("2", "I'll check the CI configuration first."), reply("4", "The release step pins an older toolchain.")),
            ),
            reply("5", "The release step pins Rust 1.84, but the flake needs 1.86. Updating the pin fixes it."),
            user("6", "Update it and run the tests."),
            ChatItem.Fold(
                "fold:10",
                listOf(reply("7", "Updated the pin in `release.yml`."), reply("9", "Running the tests now.")),
            ),
            reply("10", "Done. All **214** tests pass."),
        ),
        restore = ReadingPosition(end = false, key = "event:1"),
    ).apply { folds = setOf("fold:10") }

    /** A response streaming in after a steering message, at the conversation's end. */
    fun streaming() = ChatState(
        load = LoadState.Ready,
        history = listOf(
            user("1", "Check the staging logs for errors since this morning."),
            reply("2", "I'll start with the API service."),
            ChatItem.Marker("event:3", MarkerKind.Interrupted),
            user("4", "Look at the worker queue too."),
        ),
        preview = listOf(
            ChatItem.AgentReply(
                ChatItem.PREVIEW,
                parseMarkdown("Found **3 errors** in the worker queue so far:\n\n- `timeout` after 30 s\n- a missing"),
                copyText = null,
            ),
        ),
        pending = listOf(ChatItem.UserMessage("message:9", "And the cron jobs, please.", emptyList())),
    )

    fun refused() = ChatState(
        load = LoadState.Ready,
        history = listOf(
            user("1", "Can you check this file?"),
            ChatItem.Refusal("event:2", "The model declined this request. Try asking about a different file."),
        ),
    )

    /** Compaction under way after an earlier one finished. */
    fun compacting() = ChatState(
        load = LoadState.Ready,
        history = listOf(
            user("1", "Keep going with the migration."),
            reply("2", "Moved 40 of 120 tables so far."),
            ChatItem.Marker("event:3", MarkerKind.Compacted),
            reply("4", "Moved 80 of 120 tables."),
        ),
        status = ChatStatus(indicator = Indicator.Compacting),
    )

    /** Work running on after the turn, with nothing else to say. */
    fun background() = ChatState(
        load = LoadState.Ready,
        history = listOf(
            user("1", "Start the nightly benchmarks and tell me when they finish."),
            reply("2", "Started them in the background. I'll report back when they finish."),
        ),
        status = ChatStatus(background = true),
    )

    /** The agent working with no reply yet. */
    fun working() = ChatState(
        load = LoadState.Ready,
        history = listOf(user("1", "Index the design docs.")),
        status = ChatStatus(indicator = Indicator.Working),
    )

    private fun image(width: Int, height: Int, from: Int = 0xFF5B7DB1.toInt(), to: Int = 0xFFE7B76B.toInt()): ByteArray {
        val bitmap = gradient(width, height, from, to)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    internal fun gradient(width: Int, height: Int, from: Int, to: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), from, to, Shader.TileMode.CLAMP)
        }
        Canvas(bitmap).drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        return bitmap
    }
}
