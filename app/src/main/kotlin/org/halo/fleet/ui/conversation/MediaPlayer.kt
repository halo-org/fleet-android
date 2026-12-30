package org.halo.fleet.ui.conversation

import android.content.Context
import android.provider.DocumentsContract
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.material3.buttons.PlayPauseButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.halo.fleet.R
import org.halo.fleet.sync.ContentBlock
import java.util.UUID

@Composable
internal fun AudioGroup(files: List<ContentBlock.Attachment>, images: BlobImages, message: String = "") {
    for (file in files) key(file.blobId) { AudioCard(file, images, message = message) }
}

/** Keep the thumbnail in place while the viewer owns playback. */
@Composable
internal fun LoneVideo(file: ContentBlock.Attachment, images: BlobImages, shape: Shape, onClick: () -> Unit) {
    val frame = videoFrame(file.blobId, images)
    val aspect = frame?.let { (it.width.toFloat() / it.height).coerceIn(0.6f, 2f) } ?: (16f / 9f)
    val description = stringResource(R.string.play_media, file.name ?: stringResource(R.string.video_file))
    Box(
        Modifier.widthIn(max = minOf(264.dp, 260.dp * aspect)).fillMaxWidth().aspectRatio(aspect)
            .clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        VideoThumbnail(
            frame,
            Modifier.matchParentSize().clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        )
        Row(Modifier.align(Alignment.BottomEnd), verticalAlignment = Alignment.CenterVertically) {
            SaveMedia(file, images, overlay = true)
        }
    }
}

/** Only a preview opened explicitly from the composer starts immediately. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun AudioCard(
    file: ContentBlock.Attachment,
    images: BlobImages,
    preview: Boolean = false,
    message: String = "",
) {
    val label = file.name ?: stringResource(R.string.audio_file)
    val context = LocalContext.current.applicationContext
    val chat = LocalChatPlayback.current
    val host = chat ?: rememberSaveable { UUID.randomUUID().toString() }
    if (chat == null) PlaybackHost(images, host)
    val owner = PlaybackKey(host, message, file.blobId)
    val current = images.playback?.takeIf { it.owner == owner }
    val playback = current?.takeUnless { it.failed }
    val failed = current?.failed == true
    val play = { startPlayback(context, images, owner) }
    if (preview) LaunchedEffect(owner) { if (current == null) play() }
    Surface(
        modifier = Modifier.widthIn(max = 336.dp).fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (playback == null) {
                    IconButton(onClick = play) {
                        Icon(painterResource(R.drawable.ic_play), stringResource(R.string.play_media, label))
                    }
                } else {
                    PlayPauseButton(playback.player, contentDescription = {
                        stringResource(if (showPlay) R.string.play_media else R.string.pause_media, label)
                    })
                }
                Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    if (failed || file.name != null) Text(
                        stringResource(if (failed) R.string.media_error else R.string.audio_file),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (playback != null) Speed(playback)
                if (!preview) SaveMedia(file, images)
            }
            if (playback != null) Timeline(playback, wave = playback.playing)
        }
    }
}

/** A video reached by swiping waits for a tap. Only tapping its tile starts playback directly. */
@Composable
internal fun GalleryVideo(file: ContentBlock.Attachment, images: BlobImages, host: String, preview: Boolean = false) {
    val context = LocalContext.current.applicationContext
    val label = file.name ?: stringResource(R.string.video_file)
    val owner = PlaybackKey(host, "", file.blobId)
    val current = images.playback?.takeIf { it.owner == owner }
    val playback = current?.takeUnless { it.failed }
    Column(Modifier.fillMaxSize()) {
        val viewport = Modifier.weight(1f).fillMaxWidth()
        if (playback == null) {
            val description = stringResource(R.string.play_media, label)
            VideoThumbnail(
                videoFrame(file.blobId, images),
                viewport.clickable(role = Role.Button) { startPlayback(context, images, owner) }
                    .semantics { contentDescription = description },
                scale = ContentScale.Fit,
            )
        } else Video(playback, viewport)
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (current?.failed == true) stringResource(R.string.media_error) else label,
                Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
            )
            if (playback != null) Speed(playback, Color.White)
            if (!preview) SaveMedia(file, images)
        }
    }
}

internal val LocalChatPlayback = staticCompositionLocalOf<ChatState?> { null }
internal data class PlaybackKey(val host: Any, val message: String, val blobId: String)

/** Chat audio survives scrolling. A gallery or draft owns playback until dismissal. */
@Composable
internal fun PlaybackHost(images: BlobImages, host: Any) {
    val activity = LocalActivity.current
    DisposableEffect(images, host) {
        onDispose {
            if (images.playback?.owner?.host == host && activity?.isChangingConfigurations != true) images.play(null)
        }
    }
    val playback = images.playback?.takeIf { it.owner.host == host } ?: return
    if (host is ChatState) {
        LaunchedEffect(playback, host.timeline, host.pending) {
            val message = playback.owner.message
            val retained = host.timeline.any { item ->
                item.key == message || item is ChatItem.Fold && item.items.any { it.key == message }
            } || host.pending.any { it.key == message }
            if (!retained && images.playback === playback) images.play(null)
        }
    }
    LifecycleStartEffect(playback) {
        onStopOrDispose {
            if (images.playback === playback && activity?.isChangingConfigurations != true) playback.player.pause()
        }
    }
}

internal class Playback(val player: Player, val owner: PlaybackKey, poster: ImageBitmap?) : Player.Listener {
    var poster by mutableStateOf(poster)
        private set
    var seekable by mutableStateOf(player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        private set
    var showSkips by mutableStateOf(canSkip())
        private set
    var playing by mutableStateOf(player.isPlaying)
        private set
    var failed by mutableStateOf(false)
    var loading by mutableStateOf(player.playbackState == Player.STATE_BUFFERING)

    private fun canSkip() = seekable && player.duration > maxOf(player.seekBackIncrement, player.seekForwardIncrement)

    override fun onRenderedFirstFrame() {
        poster = null
    }

    override fun onPlayerError(error: PlaybackException) {
        failed = true
    }

    override fun onEvents(player: Player, events: Player.Events) {
        playing = player.isPlaying
        loading = player.playbackState == Player.STATE_BUFFERING
        seekable = player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
        showSkips = canSkip()
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun startPlayback(context: Context, images: BlobImages, owner: PlaybackKey) {
    val player = ExoPlayer.Builder(context).build()
    val playback = Playback(player, owner, images.cachedVideoFrame(owner.blobId))
    images.play(playback)
    player.addListener(playback)
    player.setAudioAttributes(AudioAttributes.DEFAULT, true)
    player.setHandleAudioBecomingNoisy(true)
    player.setMediaSource(images.mediaSource(owner.blobId))
    player.prepare()
    player.play()
}

internal enum class SaveStatus { Saving, Failed }

@Composable
private fun SaveMedia(file: ContentBlock.Attachment, images: BlobImages, overlay: Boolean = false) {
    val resolver = LocalContext.current.contentResolver
    val scope = images.transfers ?: rememberCoroutineScope()
    val id = file.blobId
    val saving = images.saves[id] == SaveStatus.Saving
    val failed = images.saves[id] == SaveStatus.Failed
    val save = rememberLauncherForActivityResult(CreateDocument(file.mediaType)) { destination ->
        if (destination != null) scope.launch {
            images.saves[id] = SaveStatus.Saving
            try {
                withContext(Dispatchers.IO) {
                    checkNotNull(resolver.openOutputStream(destination)).use { images.save(id, it) }
                }
                images.saves.remove(id)
            } catch (error: Exception) {
                images.saves[id] = SaveStatus.Failed
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { DocumentsContract.deleteDocument(resolver, destination) }
                }
                if (error is CancellationException) throw error
            }
        }
    }
    val scrim = Color.Black.copy(alpha = 0.6f)
    val tint = if (overlay) Color.White else LocalContentColor.current
    if (failed) Text(
        stringResource(R.string.blob_save_failed), style = MaterialTheme.typography.bodySmall, color = tint,
        modifier = Modifier.widthIn(max = 108.dp).then(if (overlay) Modifier.background(scrim, MaterialTheme.shapes.small).padding(4.dp) else Modifier),
    )
    IconButton(enabled = !saving, onClick = {
        val extension = when (file.mediaType) {
            "audio/wav" -> "wav"
            "audio/mp4" -> "m4a"
            "audio/mpeg" -> "mp3"
            else -> "mp4"
        }
        save.launch(file.name?.substringAfterLast('/')?.substringAfterLast('\\') ?: "clip.$extension")
    }) {
        val modifier = if (overlay) Modifier.size(34.dp).background(scrim, CircleShape).padding(7.dp) else Modifier
        if (saving) CircularProgressIndicator(modifier.size(22.dp), strokeWidth = 2.dp, color = tint)
        else Icon(painterResource(R.drawable.ic_download), stringResource(R.string.blob_save), modifier, tint = tint)
    }
}
