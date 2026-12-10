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
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.days

/**
 * Takes one photo with the system camera, which needs no camera
 * permission, and gives it to [onTaken]. The camera writes it to the app's
 * cache, so it stays out of the gallery. The photo's address is kept across
 * the app being stopped while the camera is open. Returns null when no
 * camera app is installed.
 */
@Composable
fun rememberCameraCapture(onTaken: (Uri) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val available = remember(context) { Intent(MediaStore.ACTION_IMAGE_CAPTURE).resolveActivity(context.packageManager) != null }
    var pending by rememberSaveable { mutableStateOf<Uri?>(null) }
    val currentOnTaken by rememberUpdatedState(onTaken)
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val photo = pending
        pending = null
        if (taken && photo != null) currentOnTaken(photo)
    }
    val scope = rememberCoroutineScope()
    if (!available) return null
    return {
        scope.launch {
            val photo = withContext(Dispatchers.IO) { newPhoto(context) }
            pending = photo
            try {
                camera.launch(photo)
            } catch (_: ActivityNotFoundException) {
                pending = null
            }
        }
    }
}

/** A new file for a photo, after clearing those old enough to have been sent or dropped. */
private fun newPhoto(context: Context): Uri {
    val folder = File(context.cacheDir, "camera").apply { mkdirs() }
    val old = System.currentTimeMillis() - KEPT_FOR.inWholeMilliseconds
    folder.listFiles()?.filter { it.lastModified() < old }?.forEach(File::delete)
    return FileProvider.getUriForFile(context, "${context.packageName}.files", File(folder, "${UUID.randomUUID()}.jpg"))
}

private val KEPT_FOR = 2.days
