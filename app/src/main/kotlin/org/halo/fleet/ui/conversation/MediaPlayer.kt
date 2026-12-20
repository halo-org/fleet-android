package org.halo.fleet.ui.conversation

import android.content.Context
import android.provider.DocumentsContract
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.media3.ui.compose.material3.Player as MaterialPlayer
import androidx.media3.ui.compose.material3.PlayerDefaults
import androidx.media3.ui.compose.material3.buttons.PlayPauseButton
import androidx.media3.ui.compose.material3.buttons.PlaybackSpeedToggleButton
import androidx.media3.ui.compose.material3.indicator.ProgressSlider
import androidx.media3.ui.compose.state.rememberPlayPauseButtonState
import androidx.media3.ui.compose.state.rememberPlaybackSpeedState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.halo.fleet.R
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.back.WindowPage
import java.util.UUID

@Composable
internal fun AudioGroup(files: List<ContentBlock.Attachment>, images: BlobImages, message: String = "") {
    for (file in files) key(file.blobId) { MediaCard(file, images, message = message) }
}

/** Inline audio and video. Only a preview opened explicitly from the composer starts immediately. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun MediaCard(
    file: ContentBlock.Attachment,
    images: BlobImages,
    preview: Boolean = false,
    message: String = "",
    shape: Shape = MaterialTheme.shapes.large,
) {
    val video = file.mediaType == "video/mp4"
    val label = file.name ?: stringResource(if (video) R.string.video_file else R.string.audio_file)
    val context = LocalContext.current.applicationContext
    val chat = LocalChatPlayback.current
    val host = chat ?: rememberSaveable { UUID.randomUUID().toString() }
    if (chat == null) PlaybackHost(images, host)
    val owner = PlaybackKey(host, message, file.blobId)
    val current = images.playback?.takeIf { it.owner == owner }
    val playback = current?.takeUnless { it.failed }
    val failed = current?.failed == true
    val expanded = playback?.expanded == true
    val play = { startPlayback(context, images, owner, label) }
    if (preview) LaunchedEffect(owner) { if (current == null) play() }
    if (video && current == null && !preview) {
        val frame = videoFrame(file.blobId, images)
        val aspect = frame?.let { (it.width.toFloat() / it.height).coerceIn(0.6f, 2f) } ?: (16f / 9f)
        val description = stringResource(R.string.play_media, label)
        Box(
            Modifier.widthIn(max = minOf(264.dp, 260.dp * aspect)).fillMaxWidth().aspectRatio(aspect)
                .clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            VideoThumbnail(
                frame,
                Modifier.matchParentSize().clickable(role = Role.Button, onClick = play).semantics { contentDescription = description },
            )
            Row(
                Modifier.align(Alignment.BottomEnd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SaveMedia(file, images, overlay = true)
            }
        }
        return
    }
    Surface(
        modifier = Modifier.widthIn(max = 336.dp).fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(6.dp)) {
            if (video && playback != null && !expanded) {
                Video(playback, Modifier.fillMaxWidth().height(184.dp).clip(MaterialTheme.shapes.medium))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (playback == null) {
                    IconButton(onClick = play) {
                        Icon(painterResource(R.drawable.ic_play), stringResource(R.string.play_media, label))
                    }
                } else if (!video) {
                    PlayPauseButton(playback.player, contentDescription = {
                        stringResource(if (showPlay) R.string.play_media else R.string.pause_media, label)
                    })
                }
                Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    val description = if (failed) R.string.media_error else if (video) R.string.video_file else R.string.audio_file
                    if (failed || file.name != null) Text(
                        stringResource(description),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (playback != null && !expanded) Speed(playback)
                if (video && playback != null) {
                    IconButton(onClick = { playback.expanded = true }) {
                        Icon(painterResource(R.drawable.ic_fullscreen), stringResource(R.string.media_fullscreen))
                    }
                }
                if (!preview) SaveMedia(file, images)
            }
            if (!video && playback != null) Timeline(playback.player, visible = true, background = MaterialTheme.colorScheme.surfaceContainerHigh)
        }
    }
}

/** A video reached by swiping waits for a tap. Only tapping its tile starts playback directly. */
@Composable
internal fun GalleryVideo(file: ContentBlock.Attachment, images: BlobImages, host: String) {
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
                viewport.clickable(role = Role.Button) { startPlayback(context, images, owner, label) }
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
            SaveMedia(file, images)
        }
    }
}

internal val LocalChatPlayback = staticCompositionLocalOf<ChatState?> { null }
internal data class PlaybackKey(val host: Any, val message: String, val blobId: String)

/** The conversation owns playback across scrolling and rotation. A preview owns it until dismissal. */
@Composable
internal fun PlaybackHost(images: BlobImages, host: Any) {
    val activity = LocalActivity.current
    DisposableEffect(images, host) {
        onDispose {
            if (images.playback?.owner?.host == host && activity?.isChangingConfigurations != true) images.play(null)
        }
    }
    val playback = images.playback?.takeIf { it.owner.host == host } ?: return
    LifecycleStartEffect(playback) {
        onStopOrDispose {
            if (images.playback === playback && activity?.isChangingConfigurations != true) playback.player.pause()
        }
    }
    if (playback.expanded) WindowPage(key = playback.owner, onBack = { playback.expanded = false }) {
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { playback.expanded = false }) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.media_close), tint = Color.White)
                }
                Text(playback.label, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Speed(playback, Color.White)
            }
            Video(playback, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

/** One player follows the item between inline and full-screen views. */
internal class Playback(val player: Player, val owner: PlaybackKey, val label: String) : Player.Listener {
    var expanded by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var loading by mutableStateOf(player.playbackState == Player.STATE_BUFFERING)

    override fun onPlayerError(error: PlaybackException) {
        failed = true
        expanded = false
    }

    override fun onEvents(player: Player, events: Player.Events) {
        loading = player.playbackState == Player.STATE_BUFFERING
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun startPlayback(context: Context, images: BlobImages, owner: PlaybackKey, label: String) {
    val player = ExoPlayer.Builder(context).build()
    val playback = Playback(player, owner, label)
    images.play(playback)
    player.addListener(playback)
    player.setAudioAttributes(AudioAttributes.DEFAULT, true)
    player.setHandleAudioBecomingNoisy(true)
    player.setMediaSource(images.mediaSource(owner.blobId))
    player.prepare()
    player.play()
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun Speed(playback: Playback, tint: Color = MaterialTheme.colorScheme.primary) {
    if (playback.loading) CircularProgressIndicator(Modifier.size(18.dp), color = tint, strokeWidth = 2.dp)
    val speed = stringResource(R.string.media_speed)
    val state = rememberPlaybackSpeedState(playback.player)
    PlaybackSpeedToggleButton(
        playback.player,
        Modifier.semantics {
            contentDescription = speed
            stateDescription = "${state.playbackSpeed}×"
        },
        colors = ButtonDefaults.textButtonColors(contentColor = tint),
    )
}

/** Media3 supplies the player and controls. Its Compose host decides when to show them. */
@androidx.annotation.OptIn(UnstableApi::class, ExperimentalApi::class)
@Composable
private fun Video(playback: Playback, modifier: Modifier) {
    val showPlay = rememberPlayPauseButtonState(playback.player).showPlay
    var visible by remember(playback, showPlay) { mutableStateOf(true) }
    val interactions = remember { MutableInteractionSource() }
    val dragging by interactions.collectIsDraggedAsState()
    var focused by remember { mutableStateOf(false) }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(playback, showPlay, visible, dragging, focused) {
        if (!showPlay && visible && !dragging && !focused) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(3_000, containsIcons = true, containsText = true, containsControls = true) ?: 3_000)
            visible = false
        }
    }
    val toggle = stringResource(if (visible) R.string.media_hide_controls else R.string.media_show_controls)
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSecondaryContainer) {
        MaterialPlayer(
            player = playback.player,
            modifier = modifier.background(Color.Black).onFocusChanged { focused = it.hasFocus }.focusGroup(),
            // Keep the video clipped to its card and moving with pager and back gestures.
            surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            showControls = visible,
            // A sibling behind the controls keeps their time labels separate for TalkBack.
            topControls = { _, _ ->
                Box(
                    Modifier.fillMaxSize()
                        .clickable(interactionSource = null, indication = null, role = Role.Button) { visible = !visible }
                        .semantics { contentDescription = toggle },
                )
            },
            centerControls = { player, show ->
                // A Fleet attachment is one clip, not a playlist.
                PlayerDefaults.CenterControls(player, show, Modifier.padding(bottom = 40.dp), backSecondary = {}, forwardSecondary = {})
            },
            bottomControls = { player, show -> Timeline(player, show, interactions) },
            errorOverlay = null,
        )
    }
}

@androidx.annotation.OptIn(UnstableApi::class, ExperimentalApi::class)
@Composable
private fun Timeline(
    player: Player?,
    visible: Boolean,
    interactions: MutableInteractionSource = remember { MutableInteractionSource() },
    background: Color = MaterialTheme.colorScheme.background.copy(alpha = 0.85f),
) {
    val seek = stringResource(R.string.media_seek)
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        PlayerDefaults.BottomControls(
            player, visible,
            modifier = Modifier.background(background),
            progressSlider = { ProgressSlider(it, Modifier.semantics { contentDescription = seek }, interactionSource = interactions) },
        )
    }
}

internal fun mediaTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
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
