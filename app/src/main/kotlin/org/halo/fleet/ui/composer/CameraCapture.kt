package org.halo.fleet.ui.composer

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.halo.fleet.api.AttachmentLimits
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.days

/** Captures into Fleet's private cache. The destination outlives recreation while the camera is open. */
@Composable
fun rememberCameraCapture(video: Boolean, onTaken: (Uri) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val action = if (video) MediaStore.ACTION_VIDEO_CAPTURE else MediaStore.ACTION_IMAGE_CAPTURE
    val available = remember(context, action) { Intent(action).resolveActivity(context.packageManager) != null }
    val contract = remember(video) {
        if (video) object : ActivityResultContracts.CaptureVideo() {
            override fun createIntent(context: Context, input: Uri): Intent =
                super.createIntent(context, input).putExtra(MediaStore.EXTRA_SIZE_LIMIT, AttachmentLimits.MAX_TOTAL_BYTES)
        } else ActivityResultContracts.TakePicture()
    }
    var pending by rememberSaveable { mutableStateOf<Uri?>(null) }
    val currentOnTaken by rememberUpdatedState(onTaken)
    val camera = rememberLauncherForActivityResult(contract) { taken ->
        val destination = pending
        pending = null
        if (taken && destination != null) currentOnTaken(destination)
    }
    val scope = rememberCoroutineScope()
    if (!available) return null
    return {
        scope.launch {
            val destination = withContext(Dispatchers.IO) { newCapture(context, if (video) "mp4" else "jpg") }
            pending = destination
            try {
                camera.launch(destination)
            } catch (_: ActivityNotFoundException) {
                pending = null
            }
        }
    }
}

/** A new file for a capture, after clearing those old enough to have been sent or dropped. */
private fun newCapture(context: Context, extension: String): Uri {
    val folder = File(context.cacheDir, "camera").apply { mkdirs() }
    val old = System.currentTimeMillis() - KEPT_FOR.inWholeMilliseconds
    folder.listFiles()?.filter { it.lastModified() < old }?.forEach(File::delete)
    val file = File(folder, "${UUID.randomUUID()}.$extension")
    val name = if (extension == "mp4") "Video.mp4" else "Photo.jpg"
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file, name)
}

private val KEPT_FOR = 2.days
