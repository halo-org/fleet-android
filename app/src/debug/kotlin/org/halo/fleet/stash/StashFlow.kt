package org.halo.fleet.stash

import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.halo.fleet.api.AttachmentFile
import org.halo.fleet.api.UploadProblem
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.MessageOrigin
import org.halo.fleet.ui.composer.*
import org.halo.fleet.ui.queue.QueueView
import org.halo.fleet.ui.queue.QueueEdit
import org.halo.fleet.ui.queue.QueuedMessage
import org.halo.fleet.ui.queue.moveBefore
import kotlin.time.Duration.Companion.seconds

internal enum class Scene(val label: String, val role: String) {
    First("First bookmark", "Code reviewer"),
    Mixed("Draft, media & queue", "Release manager"),
    Twelve("12 stashed · long role", "Fleet Android developer"),
    Pair("Matching queue & stash", "Release manager"),
}

internal const val TRAIL = "Check the missing tiles on Sky Trail.\n\nZoom in at Coast Camp, switch to airplane mode and follow the loop back to Bear Valley."
internal const val CLIP = "Compare the zoom animation with this recording."
internal enum class Panel { Stash, Queue, Picker }
internal enum class Write { Stash, Move, Send, Queue, Save, Release, Remove }

/** No session. Writes settle after a short pause; a simulated failure is a definitive rejection. */
internal class StashFlow(
    val sample: SampleChat,
    private val scope: CoroutineScope,
    val scene: Scene,
    private val failFirst: Boolean = false,
    val showClock: Boolean = false,
) {
    private val failures = mutableSetOf<Write>()
    private val failUploads = mutableSetOf<AttachmentFile>()
    private val resumed = mutableSetOf<String>()
    private var next = 10
    val uploads = Attachments(scope, upload = { upload, progress ->
        val file = Fixture.entries.first { it.filename == upload.file.name }
        val retry = resumed.remove(upload.id)
        val fail = failUploads.remove(upload.file)
        for (step in (if (retry) 12 else 1)..20) {
            delay(180)
            progress(step / 20f)
            if (step == 12 && fail) {
                resumed += upload.id
                throw UploadProblem("Upload stopped. Tap the arrow to retry.")
            }
        }
        file.id + next++
    }, discard = {}, notify = { sample.messages.show(it) }, changed = {})
    val draft = Draft(sample.id, sample.draft.text, uploads.of(sample.id))
    var edit by mutableStateOf<QueueEdit?>(null)
        private set
    var panel by mutableStateOf<Panel?>(null)
        private set
    var expanded by mutableStateOf<String?>(null)
        private set
    var pending by mutableStateOf<Write?>(null)
        private set
    var failed by mutableStateOf<Write?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var releaseMode by mutableStateOf(Delivery.Steer)
        private set
    private var returnTo = Panel.Stash
    val queue get() = QueueView(sample.queue, trace = false).visible
    val original get() = (if (returnTo == Panel.Stash) sample.stash else sample.queue).find { it.id == edit?.id }
    val editingStash get() = returnTo == Panel.Stash
    val locked get() = pending != null
    val hasDraft get() = draft.text.text.isNotBlank() || draft.images.isNotEmpty()
    val ready get() = !locked && edit == null && hasDraft && !uploads.pending(sample.id)

    init {
        if (sample.id == "1") {
            if (scene == Scene.First) {
                sample.stash = emptyList()
            } else {
                sample.stash = buildList {
                    add(sample.message(listOf(ContentBlock.Text(TRAIL), Fixture.Map.block)))
                    add(sample.message(listOf(Fixture.Audio.block)))
                    add(sample.message(listOf(ContentBlock.Text(CLIP), Fixture.Video.block)))
                    if (scene == Scene.Pair) add(1, sample.message(listOf(Fixture.Sunset.block)))
                    if (scene == Scene.Twelve) {
                        listOf(FIRST_STASH, "Try a slow connection.", "Check the scale bar.", "Update the legend.",
                            "Show the file size.", "Explain how to clear old maps.", "Test in dark mode.",
                            "Add a trail marker.", "Check battery use.").forEach { add(sample.message(listOf(ContentBlock.Text(it)))) }
                    }
                }
                if (scene == Scene.Mixed || scene == Scene.Pair) uploads.restore(sample.id, listOf(Fixture.Sunset.ref))
            }
            sample.queue = if (scene == Scene.Pair && sample.queue.isNotEmpty()) {
                sample.stash.map { sample.message(it.content).copy(origin = MessageOrigin()) }
            } else sample.queue.map { it.copy(content = it.content + Fixture.Map.block, origin = MessageOrigin()) }
        }
    }

    fun dismiss() {
        // A modal sheet can finish its swipe while a simulated write is in flight.
        if (locked) panel = null else open(null)
    }

    fun clearFailure() {
        failed = null
        error = null
    }

    fun open(destination: Panel?, id: String? = null) {
        if (locked) return
        panel = destination
        expanded = id
        clearFailure()
        sample.messages.current?.let(sample.messages::dismiss)
    }

    fun attach(fixture: Fixture, fail: Boolean) {
        if (locked) return
        open(null)
        val file = fixture.file()
        if (fail) failUploads += file
        val editor = edit
        if (editor == null) uploads.add(sample.id, listOf(file)) else scope.launch { editor.attach { listOf(file) } }
    }

    private fun write(kind: Write, problem: String, success: () -> Unit) {
        if (locked) return
        clearFailure()
        val source = panel
        pending = kind
        scope.launch {
            delay(550)
            pending = null
            if (failFirst && failures.add(kind)) {
                panel = source
                failed = kind
                error = problem
            } else success()
        }
    }

    private fun finish(text: String) {
        open(null)
        sample.messages.show(ShortMessage(text, duration = 3.seconds))
    }

    /** A null destination saves the draft without delivering it. */
    fun submit(destination: Delivery?) {
        if (!ready) return
        val text = draft.text.text.toString()
        val files = uploads.ready(sample.id)
        val item = sample.message(buildList {
            if (text.isNotBlank()) add(ContentBlock.Text(if (destination == null) text else text.trim()))
            files.forEach {
                add(if (it.mediaType == null) ContentBlock.Image(it.blobId) else ContentBlock.Attachment(it.blobId, it.mediaType, it.name))
            }
        })
        val kind = when (destination) {
            null -> Write.Stash
            Delivery.Queue -> Write.Queue
            Delivery.Steer -> Write.Send
        }
        write(kind, "Couldn’t ${kind.name.lowercase()} it. Draft kept.") {
            if (destination == null) {
                sample.stash = listOf(item) + sample.stash
                finish("Message stashed")
            } else sample.deliver(item, destination)
            if (draft.text.text.toString() == text) draft.text.clearText()
            uploads.clear(sample.id, files)
        }
    }

    fun stashQueued(item: QueuedMessage) {
        if (item.fromTask || item !in sample.queue) return
        write(Write.Move, "Couldn’t stash it. Still queued.") {
            sample.stashQueued(item)
            finish("Moved to stash")
        }
    }

    fun move(id: String, before: String?) {
        if (locked) return
        val item = sample.queue.find { it.id == id } ?: return
        val target = QueueView(sample.queue, trace = false).moveTarget(id, before)
        sample.queue = (sample.queue - item).toMutableList().apply {
            add(if (target == null) size else indexOfFirst { it.id == target }, item)
        }
    }

    fun step(id: String, by: Int) {
        val ids = queue.map { it.id }
        val target = ids.indexOf(id) + by
        if (target in ids.indices) move(id, moveBefore(ids, id, target))
    }

    fun release(item: QueuedMessage, mode: Delivery) {
        if (locked || item !in sample.stash || edit != null) return
        releaseMode = mode
        val verb = if (mode == Delivery.Queue) "queue" else "send"
        write(Write.Release, "Couldn’t $verb it. Still stashed.") {
            sample.release(item, mode)
            finish(if (mode == Delivery.Queue) "Queued for next turn" else "Message sent")
        }
    }

    fun remove(item: QueuedMessage) {
        if (edit != null) return
        val queued = panel == Panel.Queue
        if (item !in (if (queued) queue else sample.stash)) return
        write(Write.Remove, "Couldn’t remove the message.") {
            if (queued) sample.queue = sample.queue - item else sample.stash = sample.stash - item
            open(panel.takeUnless { if (queued) queue.isEmpty() else sample.stash.isEmpty() })
        }
    }

    fun startEdit(item: QueuedMessage) {
        if (locked || edit != null) return
        returnTo = panel ?: return
        edit = QueueEdit(sample.id, item, uploads)
        open(null)
    }

    fun save() {
        val editor = edit ?: return
        val item = original ?: return
        if (locked || !editor.canSave(item)) return
        val updated = editor.content(item) ?: return endEdit()
        write(Write.Save, "Couldn’t save changes. Original kept.") {
            val replacement = item.edited(updated)
            fun List<QueuedMessage>.replace() = map { if (it.id == item.id) replacement else it }
            if (editingStash) sample.stash = sample.stash.replace() else sample.queue = sample.queue.replace()
            endEdit()
        }
    }

    fun endEdit() {
        if (locked) return
        val editor = edit ?: return
        editor.close()
        edit = null
        open(returnTo, editor.id)
    }
}
