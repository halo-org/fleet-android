package org.halo.fleet.ui.composer

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.halo.fleet.api.AttachmentFile
import org.halo.fleet.api.AttachmentLimits
import org.halo.fleet.api.AttachmentUpload
import org.halo.fleet.api.failureMessage
import java.util.concurrent.atomic.AtomicLong

/** Where an attachment stands. */
@Immutable
sealed interface AttachmentStatus {
    /** Waiting for one of the two uploads that run at a time. */
    data object Queued : AttachmentStatus

    data class Uploading(val progress: Float) : AttachmentStatus

    data class Failed(val message: String) : AttachmentStatus

    data class Ready(val blobId: String) : AttachmentStatus
}

/**
 * A file attached to a draft. One picked on this device keeps its
 * [upload], and so its source, only while the app runs. One restored from a
 * saved draft is already on Fleet.
 */
@Stable
class Attachment internal constructor(
    val name: String,
    val size: Long,
    /** Where the bytes come from, such as a content URI, to preview them. */
    val source: String?,
    internal val upload: AttachmentUpload?,
    status: AttachmentStatus,
    val mediaType: String? = upload?.file?.mediaType?.takeUnless { it in AttachmentLimits.images },
    val filename: String? = name,
) {
    var status: AttachmentStatus by mutableStateOf(status)
        internal set

    internal var job: Job? = null

    /** Tells this attachment from others, even two of the same file. */
    val key: Long = keys.incrementAndGet()

    val blobId: String? get() = (status as? AttachmentStatus.Ready)?.blobId

    val ref: AttachmentRef? get() = blobId?.let { AttachmentRef(it, filename, size, mediaType) }

    private companion object {
        val keys = AtomicLong()
    }
}

/**
 * The attachments attached to each draft, uploaded two at a time in the order
 * they were added. Uploads go on while their draft is not on screen, and
 * stop when the file is removed or its agent deleted.
 *
 * Use it from the main thread, where [scope] runs. [upload] returns the blob
 * ID and reports progress from any thread. [notify] hears validation
 * problems, and [changed] hears every change worth saving.
 */
class Attachments(
    private val scope: CoroutineScope,
    private val upload: suspend (AttachmentUpload, onProgress: (Float) -> Unit) -> String,
    private val discard: suspend (uploadId: String) -> Unit,
    private val notify: (String) -> Unit,
    private val changed: () -> Unit,
    private val retained: (blobId: String) -> Boolean = { false },
) {
    private val drafts = HashMap<String, SnapshotStateList<Attachment>>()
    private val running = Semaphore(PARALLEL_UPLOADS)

    /** The attachments of draft [key], in the order they were added. */
    fun of(key: String): List<Attachment> = list(key)

    /** Whether any file of [key] is not uploaded yet. */
    fun pending(key: String): Boolean = drafts[key]?.any { it.blobId == null } == true

    /** The uploaded attachments of [key]. */
    fun ready(key: String): List<AttachmentRef> = drafts[key].orEmpty().mapNotNull { it.ref }

    /** The uploaded attachments of every draft, which are all that is saved. */
    fun saved(): Map<String, List<AttachmentRef>> =
        drafts.mapValues { (_, images) -> images.mapNotNull { it.ref } }.filterValues { it.isNotEmpty() }

    /**
     * Attaches [files] to [key] and queues their uploads. Files beyond Fleet's
     * limits are left out, and [notify] says why, as Fleet Web does.
     */
    fun add(key: String, files: List<AttachmentFile>) {
        add(list(key), files)
        changed()
    }

    /** A queue edit shares the upload slots and limits but never enters the saved drafts. */
    internal fun add(images: MutableList<Attachment>, files: List<AttachmentFile>) {
        for (file in files) {
            if (images.size >= AttachmentLimits.MAX_COUNT) {
                notify("You can attach up to ${AttachmentLimits.MAX_COUNT} files.")
                break
            }
            if (file.size > AttachmentLimits.MAX_TOTAL_BYTES - images.sumOf { it.size }) {
                notify("Attachments can total up to 40 MiB per message.")
                continue
            }
            AttachmentLimits.problem(file.mediaType, file.size)?.let {
                notify(it)
                continue
            }
            val attachment = Attachment(file.name ?: "Attachment", file.size, file.source, AttachmentUpload(file), AttachmentStatus.Queued, filename = file.name)
            images += attachment
            start(attachment)
        }
    }

    /** Uploads a failed file again. Fleet keeps what it already has under the same upload ID. */
    fun retry(attachment: Attachment) {
        if (attachment.status !is AttachmentStatus.Failed || attachment.upload == null) return
        attachment.status = AttachmentStatus.Queued
        start(attachment)
    }

    /** Removes a file, stopping its upload and discarding what Fleet holds of it. */
    fun remove(key: String, attachment: Attachment) {
        if (drafts[key]?.remove(attachment) != true) return
        release(attachment)
        changed()
    }

    /** Puts back saved attachments, which are already on Fleet. */
    fun restore(key: String, images: List<AttachmentRef>) {
        val list = list(key)
        list.forEach(::release)
        list.clear()
        images.mapTo(list) {
            Attachment(it.name ?: "Attachment", it.size, null, null, AttachmentStatus.Ready(it.blobId), it.mediaType, it.name)
        }
        changed()
    }

    /** Removes the attachments that were sent, keeping any added since. */
    fun clear(key: String, sent: List<AttachmentRef>) {
        val ids = sent.mapTo(HashSet()) { it.blobId }
        drafts[key]?.removeAll { it.blobId in ids }
        changed()
    }

    /** Drops a draft's attachments, for an agent that no longer exists. */
    fun forget(key: String) {
        val images = drafts.remove(key) ?: return
        images.forEach(::release)
        changed()
    }

    private fun list(key: String): SnapshotStateList<Attachment> = drafts.getOrPut(key) { mutableStateListOf() }

    private fun start(attachment: Attachment) {
        val upload = attachment.upload ?: return
        attachment.job = scope.launch {
            running.withPermit {
                attachment.status = AttachmentStatus.Uploading(0f)
                try {
                    val blob = upload(upload) { progress ->
                        scope.launch {
                            if (attachment.status is AttachmentStatus.Uploading) attachment.status = AttachmentStatus.Uploading(progress)
                        }
                    }
                    attachment.status = AttachmentStatus.Ready(blob)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    attachment.status = AttachmentStatus.Failed(failureMessage(e))
                }
            }
            changed()
        }
    }

    internal fun release(attachment: Attachment) {
        attachment.job?.cancel()
        if (attachment.blobId?.let(retained) == true) return
        val upload = attachment.upload ?: return
        scope.launch {
            try {
                discard(upload.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Fleet reclaims unfinished uploads after a day.
            }
        }
    }

    private companion object {
        const val PARALLEL_UPLOADS = 2
    }
}
