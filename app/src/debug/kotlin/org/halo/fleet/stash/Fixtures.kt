package org.halo.fleet.stash

import android.app.Activity
import android.content.Context
import android.graphics.BitmapFactory
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.halo.fleet.R
import org.halo.fleet.api.AttachmentFile
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.composer.AttachmentRef
import org.halo.fleet.ui.conversation.BlobImages

/** Separate local blob IDs even when the same fixture is picked twice. */
internal enum class Fixture(val filename: String, val type: String, val resource: Int, val detail: String) {
    Map("Sky Trail.jpg", "image/jpeg", R.raw.trail, "Image"),
    Sunset("Overlook.jpg", "image/jpeg", R.raw.overlook, "Image"),
    Audio("Surf.mp3", "audio/mpeg", R.raw.surf, "Audio · 0:08"),
    Video("Walkthrough.mp4", "video/mp4", R.raw.walkthrough, "Video · 0:06");

    val id get() = (ordinal + 1).toString()
    private val image get() = type.startsWith("image/")
    val block get() = if (image) ContentBlock.Image(id) else ContentBlock.Attachment(id, type, filename)
    val ref get() = AttachmentRef(id, filename, 250_000, type.takeUnless { image })
    fun file() = AttachmentFile(filename, type, ref.size) { error("No upload in demo") }

    companion object {
        fun of(id: String) = entries[id.first().digitToInt() - 1]
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun fixtureImages(context: Context, io: CoroutineDispatcher = Dispatchers.IO) = BlobImages(
    fetch = { id -> withContext(io) { context.resources.openRawResource(Fixture.of(id).resource).use { it.readBytes() } } },
    decoding = io,
    poster = { withContext(io) { BitmapFactory.decodeResource(context.resources, R.raw.trail) } },
    mediaSource = { id ->
        val file = Fixture.of(id)
        ProgressiveMediaSource.Factory(DefaultDataSource.Factory(context))
            .createMediaSource(MediaItem.fromUri("android.resource://${context.packageName}/${file.resource}"))
    },
    mediaType = { Fixture.of(it).type },
)

/** Chat's shared players normally launch CreateDocument. Never open a real picker for a fixture. */
internal class DemoResults(private val onSave: () -> Unit) : ActivityResultRegistryOwner {
    override val activityResultRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
        ) {
            dispatchResult(requestCode, Activity.RESULT_CANCELED, null)
            onSave()
        }
    }
}
