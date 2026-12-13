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
import org.halo.fleet.api.ImageFile
import org.halo.fleet.api.ImageLimits
import org.halo.fleet.api.ImageUpload
import org.halo.fleet.api.failureMessage
import java.util.concurrent.atomic.AtomicLong

/** Where an attached image stands. */
@Immutable
sealed interface AttachmentStatus {
    /** Waiting for one of the two uploads that run at a time. */
    data object Queued : AttachmentStatus

    data class Uploading(val progress: Float) : AttachmentStatus

    data class Failed(val message: String) : AttachmentStatus

    data class Ready(val blobId: String) : AttachmentStatus
}

/**
 * An image attached to a draft. One picked on this device keeps its
 * [upload], and so its source, only while the app runs. One restored from a
 * saved draft is already on Fleet.
 */
@Stable
class Attachment internal constructor(
    val name: String,
    val size: Long,
    /** Where the bytes come from, such as a content URI, to preview them. */
    val source: String?,
    internal val upload: ImageUpload?,
    status: AttachmentStatus,
) {
    var status: AttachmentStatus by mutableStateOf(status)
        internal set

    internal var job: Job? = null

    /** Tells this attachment from others, even two of the same image. */
    val key: Long = keys.incrementAndGet()

    val blobId: String? get() = (status as? AttachmentStatus.Ready)?.blobId

    val ref: ImageRef? get() = blobId?.let { ImageRef(it, name, size) }

    private companion object {
        val keys = AtomicLong()
    }
}

/**
 * The images attached to each draft, uploaded two at a time in the order
 * they were added. Uploads go on while their draft is not on screen, and
 * stop when the image is removed or its agent deleted.
 *
 * Use it from the main thread, where [scope] runs. [upload] returns the blob
 * ID and reports progress from any thread. [notify] hears validation
 * problems, and [changed] hears every change worth saving.
 */
class Attachments(
    private val scope: CoroutineScope,
    private val upload: suspend (ImageUpload, onProgress: (Float) -> Unit) -> String,
    private val discard: suspend (uploadId: String) -> Unit,
    private val notify: (String) -> Unit,
    private val changed: () -> Unit,
    private val retained: (blobId: String) -> Boolean = { false },
) {
    private val drafts = HashMap<String, SnapshotStateList<Attachment>>()
    private val running = Semaphore(PARALLEL_UPLOADS)

    /** The images of draft [key], in the order they were added. */
    fun of(key: String): List<Attachment> = list(key)

    /** Whether any image of [key] is not uploaded yet. */
    fun pending(key: String): Boolean = drafts[key]?.any { it.blobId == null } == true

    /** The uploaded images of [key]. */
    fun ready(key: String): List<ImageRef> = drafts[key].orEmpty().mapNotNull { it.ref }

    /** The uploaded images of every draft, which are all that is saved. */
    fun saved(): Map<String, List<ImageRef>> =
        drafts.mapValues { (_, images) -> images.mapNotNull { it.ref } }.filterValues { it.isNotEmpty() }

    /**
     * Attaches [files] to [key] and queues their uploads. Files beyond Fleet's
     * limits are left out, and [notify] says why, as Fleet Web does.
     */
    fun add(key: String, files: List<ImageFile>) {
        add(list(key), files)
        changed()
    }

    /** A queue edit shares the upload slots and limits but never enters the saved drafts. */
    internal fun add(images: MutableList<Attachment>, files: List<ImageFile>) {
        for (file in files) {
            if (images.size >= ImageLimits.MAX_COUNT) {
                notify("You can attach up to ${ImageLimits.MAX_COUNT} images.")
                break
            }
            if (images.sumOf { it.size } + file.size > ImageLimits.MAX_TOTAL_BYTES) {
                notify("Images can total up to 40 MiB per message.")
                continue
            }
            ImageLimits.problem(file.mediaType, file.size)?.let {
                notify(it)
                continue
            }
            val attachment = Attachment(file.name, file.size, file.source, ImageUpload(file), AttachmentStatus.Queued)
            images += attachment
            start(attachment)
        }
    }

    /** Uploads a failed image again. Fleet keeps what it already has under the same upload ID. */
    fun retry(attachment: Attachment) {
        if (attachment.status !is AttachmentStatus.Failed || attachment.upload == null) return
        attachment.status = AttachmentStatus.Queued
        start(attachment)
    }

    /** Removes an image, stopping its upload and discarding what Fleet holds of it. */
    fun remove(key: String, attachment: Attachment) {
        if (drafts[key]?.remove(attachment) != true) return
        release(attachment)
        changed()
    }

    /** Puts back saved images, which are already on Fleet. */
    fun restore(key: String, images: List<ImageRef>) {
        val list = list(key)
        list.forEach(::release)
        list.clear()
        images.mapTo(list) { Attachment(it.name, it.size, source = null, upload = null, AttachmentStatus.Ready(it.blobId)) }
        changed()
    }

    /** Removes the images that were sent, keeping any added since. */
    fun clear(key: String, sent: List<ImageRef>) {
        val ids = sent.mapTo(HashSet()) { it.blobId }
        drafts[key]?.removeAll { it.blobId in ids }
        changed()
    }

    /** Drops a draft's images, for an agent that no longer exists. */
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
