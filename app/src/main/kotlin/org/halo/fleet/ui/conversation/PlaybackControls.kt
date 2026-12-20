package org.halo.fleet.ui.conversation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.media3.ui.compose.material3.Player as MaterialPlayer
import androidx.media3.ui.compose.material3.PlayerDefaults
import androidx.media3.ui.compose.material3.R as Media3R
import androidx.media3.ui.compose.material3.buttons.PlayPauseButton
import androidx.media3.ui.compose.material3.buttons.SeekBackButton
import androidx.media3.ui.compose.material3.buttons.SeekForwardButton
import androidx.media3.ui.compose.state.rememberPlayPauseButtonState
import androidx.media3.ui.compose.state.rememberPlaybackSpeedState
import androidx.media3.ui.compose.state.rememberProgressStateWithTickInterval
import kotlinx.coroutines.delay
import org.halo.fleet.R

private val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
private val scrim = Color.Black.copy(alpha = 0.60f)
private val timelineShade = Brush.verticalGradient(
    0f to Color.Transparent, 0.75f to Color.Black.copy(alpha = 0.72f), 1f to Color.Black.copy(alpha = 0.92f),
)

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun Speed(playback: Playback, tint: Color = MaterialTheme.colorScheme.primary) {
    if (playback.loading) CircularProgressIndicator(Modifier.size(18.dp), color = tint, strokeWidth = 2.dp)
    val speed = stringResource(R.string.media_speed)
    val state = rememberPlaybackSpeedState(playback.player)
    val label = state.playbackSpeed.toString().removeSuffix(".0") + "×"
    TextButton(
        onClick = { state.updatePlaybackSpeed(speeds.firstOrNull { it > state.playbackSpeed } ?: speeds.first()) },
        enabled = state.isEnabled,
        modifier = Modifier.semantics { contentDescription = speed; stateDescription = label },
        colors = ButtonDefaults.textButtonColors(contentColor = tint),
    ) { Text(label, maxLines = 1) }
}

@androidx.annotation.OptIn(UnstableApi::class, ExperimentalApi::class)
@Composable
internal fun Video(playback: Playback, modifier: Modifier) {
    val showPlay = rememberPlayPauseButtonState(playback.player).showPlay
    var visible by remember(playback, showPlay) { mutableStateOf(true) }
    val interactions = remember(playback) { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val dragging by interactions.collectIsDraggedAsState()
    var focused by remember { mutableStateOf(false) }
    var skips by remember { mutableIntStateOf(0) }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(playback, showPlay, visible, pressed, dragging, focused, skips) {
        if (!showPlay && visible && !pressed && !dragging && !focused) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(3_000, containsIcons = true, containsText = true, containsControls = true) ?: 3_000)
            visible = false
        }
    }
    val toggle = stringResource(if (visible) R.string.media_hide_controls else R.string.media_show_controls)
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        MaterialPlayer(
            player = playback.player,
            modifier = modifier.background(Color.Black).onFocusChanged { focused = it.hasFocus }.focusGroup(),
            // Keep the video clipped to its card and moving with pager and back gestures.
            surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            shutter = { playback.poster?.let { Image(it, null, Modifier.fillMaxSize()) } },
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
                val skip = Modifier.size(48.dp).background(scrim, CircleShape)
                PlayerDefaults.CenterControls(
                    player, show,
                    horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                    backSecondary = {}, forwardSecondary = {},
                    back = {
                        if (playback.showSkips) SeekBackButton(
                            it, skip,
                            contentDescription = {
                                val seconds = (seekBackAmountMs / 1000).toInt()
                                pluralStringResource(Media3R.plurals.seek_back_by_amount_button, seconds, seconds)
                            },
                            onClick = { onClick(); skips++ },
                        )
                    },
                    central = { PlayPauseButton(it, Modifier.size(64.dp).background(scrim, CircleShape), iconSize = 40.dp) },
                    forward = {
                        if (playback.showSkips) SeekForwardButton(
                            it, skip,
                            contentDescription = {
                                val seconds = (seekForwardAmountMs / 1000).toInt()
                                pluralStringResource(Media3R.plurals.seek_forward_by_amount_button, seconds, seconds)
                            },
                            onClick = { onClick(); skips++ },
                        )
                    },
                )
            },
            bottomControls = { _, show ->
                AnimatedVisibility(show, enter = fadeIn(), exit = fadeOut()) {
                    Timeline(playback, Modifier.background(timelineShade).padding(top = 48.dp), Color.White, interactions)
                }
            },
            errorOverlay = null,
        )
    }
}

/** The same scrubber in chat, the gallery and full screen. Only its colors change. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun Timeline(
    playback: Playback,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    interactions: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val player = playback.player
    val progress = rememberProgressStateWithTickInterval(player, tickIntervalMs = 0)
    val duration = progress.durationMs.coerceAtLeast(0L)
    val enabled = playback.seekable && duration > 0L
    val slider = remember(player) {
        SliderState(if (duration > 0L) progress.currentPositionMs.toFloat() / duration else 0f)
    }
    var scrubbing by remember(player) { mutableStateOf(false) }
    // Media3 ticks with display frames. Only the slider follows the clock at that rate;
    // while scrubbing, the finger owns it and we issue a single seek on release.
    LaunchedEffect(progress, duration) {
        if (duration == 0L) slider.value = 0f
        else snapshotFlow { progress.currentPositionMs }.collect { position ->
            if (!scrubbing) slider.value = position.toFloat() / duration
        }
    }
    val seconds by remember(progress, duration) {
        derivedStateOf { (if (scrubbing) (slider.value * duration).toLong() else progress.currentPositionMs) / 1000 }
    }
    val total = mediaTime(duration)
    val elapsed = mediaTime(seconds * 1000).padStart(total.length, '0')
    val style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
    val seek = stringResource(R.string.media_seek)
    Row(
        modifier.fillMaxWidth().padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(elapsed, style = style, maxLines = 1)
        Slider(
            state = slider,
            onValueChange = { scrubbing = true; slider.value = it },
            onValueChangeFinished = {
                if (scrubbing && enabled) player.seekTo((slider.value * duration).toLong())
                scrubbing = false
            },
            modifier = Modifier.weight(1f)
                // Until the slider can take the gesture, keep a horizontal drag off the gallery pager.
                .draggable(rememberDraggableState {}, Orientation.Horizontal, enabled = !enabled)
                .semantics { contentDescription = seek; stateDescription = "$elapsed / $total" },
            enabled = enabled,
            interactionSource = interactions,
            // Leave room for the handle at each endpoint, including in the slider's hit testing.
            thumb = { Spacer(Modifier.width(12.dp)) },
            track = { SeekTrack(it, interactions, enabled, tint) },
        )
        Text(total, style = style, maxLines = 1)
    }
}

/** Draw both on a single centerline, without rounding the handle's position to whole pixels. */
@Composable
private fun SeekTrack(slider: SliderState, interactions: MutableInteractionSource, enabled: Boolean, tint: Color) {
    val pressed by interactions.collectIsPressedAsState()
    val dragged by interactions.collectIsDraggedAsState()
    val focused by interactions.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (pressed || dragged || focused) 1.4f else 1f, label = "Seek thumb")
    Canvas(Modifier.fillMaxWidth().height(48.dp)) {
        val rtl = layoutDirection == LayoutDirection.Rtl
        val start = center.copy(x = if (rtl) size.width else 0f)
        val end = center.copy(x = if (rtl) 0f else size.width)
        val stroke = 3.dp.toPx()
        drawLine(tint.copy(alpha = 0.36f), start, end, stroke, StrokeCap.Round)
        val handle = start + (end - start) * slider.value
        if (slider.value > 0f) drawLine(tint, start, handle, stroke, StrokeCap.Round)
        if (enabled) drawCircle(tint, 6.dp.toPx() * scale, handle)
    }
}

internal fun mediaTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
