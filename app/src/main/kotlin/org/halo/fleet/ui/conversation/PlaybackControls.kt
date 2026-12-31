package org.halo.fleet.ui.conversation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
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

private val handleSize = DpSize(4.dp, 26.dp)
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
            // Keep the video moving with pager and back gestures.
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
                    Timeline(playback, Modifier.background(timelineShade).padding(top = 48.dp), Color.White, interactions = interactions)
                }
            },
            errorOverlay = null,
        )
    }
}

/** Audio and video share a Material slider. Only the played part of active audio moves in a wave. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun Timeline(
    playback: Playback,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    wave: Boolean = false,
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
    Layout(modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp), content = {
        Text(elapsed, style = style, maxLines = 1)
        Slider(
            state = slider,
            onValueChange = { scrubbing = true; slider.value = it },
            onValueChangeFinished = {
                if (scrubbing && enabled) player.seekTo((slider.value * duration).toLong())
                scrubbing = false
            },
            modifier = Modifier
                // Until the slider can take the gesture, keep a horizontal drag off the gallery pager.
                .draggable(rememberDraggableState {}, Orientation.Horizontal, enabled = !enabled)
                .semantics { contentDescription = seek; stateDescription = "$elapsed / $total" },
            enabled = enabled,
            interactionSource = interactions,
            // Reserve the same space for hit testing even before seeking is available.
            thumb = { Spacer(Modifier.size(handleSize)) },
            track = { SeekTrack(it, interactions, tint, enabled, wave && !scrubbing) },
        )
        Text(total, style = style, maxLines = 1)
    }) { children, constraints ->
        val width = constraints.maxWidth
        val gap = 8.dp.roundToPx()
        val label = constraints.copy(minWidth = 0, minHeight = 0, maxWidth = width / 2)
        val start = children[0].measure(label)
        val end = children[2].measure(label)
        val room = width - start.width - end.width - 2 * gap
        // Only move the times below the track when it would lose its touch target.
        val below = room < 48.dp.roundToPx()
        val track = children[1].measure(Constraints.fixedWidth(if (below) width else room))
        val labels = maxOf(start.height, end.height)
        val height = if (below) track.height + labels else maxOf(track.height, labels)
        layout(width, height) {
            start.placeRelative(0, if (below) track.height else (height - start.height) / 2)
            track.placeRelative(if (below) 0 else start.width + gap, if (below) 0 else (height - track.height) / 2)
            end.placeRelative(width - end.width, if (below) track.height else (height - end.height) / 2)
        }
    }
}

@Composable
private fun SeekTrack(slider: SliderState, interactions: MutableInteractionSource, tint: Color, enabled: Boolean, wave: Boolean) {
    val pressed by interactions.collectIsPressedAsState()
    val dragged by interactions.collectIsDraggedAsState()
    val motion = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    val moving = wave && !pressed && !dragged && motion?.scaleFactor != 0f
    val stroke = with(LocalDensity.current) { Stroke(3.dp.toPx(), cap = StrokeCap.Round) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var trackWidth by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxWidth().height(48.dp).onSizeChanged { trackWidth = it.width }, contentAlignment = Alignment.Center) {
        // The slider already exposes the position and seek action to accessibility services.
        LinearWavyProgressIndicator(
            progress = { slider.value },
            modifier = Modifier.fillMaxWidth().height(10.dp).clearAndSetSemantics {},
            color = tint,
            trackColor = tint.copy(alpha = 0.36f),
            stroke = stroke,
            trackStroke = stroke,
            gapSize = 0.dp,
            stopSize = 0.dp,
            amplitude = { if (moving) 1f else 0f },
            wavelength = 22.dp,
            waveSpeed = if (moving) 18.dp else 0.dp,
        )
        // Slider rounds its thumb slot to whole pixels. Move the Material thumb with the
        // track instead, using the same unrounded fraction without animating the clock.
        if (enabled) SliderDefaults.Thumb(
            interactionSource = interactions,
            modifier = Modifier.align(Alignment.CenterStart).graphicsLayer {
                val offset = slider.value * trackWidth - size.width / 2f
                translationX = if (rtl) -offset else offset
            },
            colors = SliderDefaults.colors(thumbColor = tint),
            thumbSize = handleSize,
        )
    }
}

internal fun mediaTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
