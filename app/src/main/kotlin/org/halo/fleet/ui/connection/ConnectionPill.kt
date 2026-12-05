package org.halo.fleet.ui.connection

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.halo.fleet.R
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity

/** What the pill says, and whether it offers **Retry now**. */
@Stable
data class ConnectionPillState(val problem: Connectivity.Problem, val retry: Boolean)

/**
 * The pill for [connection]: quiet problems show a spinner and serious ones a
 * dot. **Retry now** shows once Fleet has been unreachable for a while and
 * the collection stream is not live.
 */
fun connectionPill(connection: ConnectionState, listLive: Boolean): ConnectionPillState? {
    val problem = connection.problem ?: return null
    return ConnectionPillState(problem, retry = connection.stage == Connectivity.Stage.Lost && !listLive)
}

/**
 * A small pill under the top app bar that says what is wrong with the
 * connection. Once a problem it showed is over and the connection is [live],
 * screen readers hear “Reconnected”. When **Retry now** goes away while it
 * has keyboard focus, focus moves to [nearbyFocus].
 */
@Composable
fun ConnectionPill(
    state: ConnectionPillState?,
    live: Boolean,
    onRetry: () -> Unit,
    nearbyFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    var shown by remember { mutableStateOf(state) }
    if (state != null) shown = state
    var reported by remember { mutableStateOf(false) }
    var reconnected by remember { mutableStateOf(false) }
    LaunchedEffect(state == null, live) {
        if (state != null) {
            reported = true
            reconnected = false
        } else if (reported && live) {
            reported = false
            reconnected = true
            delay(ANNOUNCEMENT_MILLIS)
            reconnected = false
        }
    }
    val retryShown = state?.retry == true
    var retryFocused by remember { mutableStateOf(false) }
    LaunchedEffect(retryShown) {
        if (!retryShown && retryFocused) {
            retryFocused = false
            nearbyFocus.requestFocus()
        }
    }
    val announcement = stringResource(R.string.reconnected)
    Column(modifier.fillMaxWidth()) {
        AnimatedVisibility(
            visible = state != null,
            modifier = Modifier.align(Alignment.CenterHorizontally),
            enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) +
                expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec(), expandFrom = Alignment.Top),
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
                shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec(), shrinkTowards = Alignment.Top),
        ) {
            shown?.let { Pill(it, onRetry, onRetryFocused = { focused -> if (retryShown) retryFocused = focused }) }
        }
        // Screen readers leave out nodes without size, so the announcement takes a hairline.
        Box(
            Modifier
                .fillMaxWidth()
                .height(with(LocalDensity.current) { 1.toDp() })
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                    if (reconnected) contentDescription = announcement
                },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Pill(state: ConnectionPillState, onRetry: () -> Unit, onRetryFocused: (Boolean) -> Unit) {
    val quiet = state.problem == Connectivity.Problem.Connecting || state.problem == Connectivity.Problem.Reconnecting
    // Connecting and reconnecting usually pass by themselves, so they are a quiet line rather than a pill.
    Surface(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = if (quiet) 0.dp else 4.dp),
        shape = CircleShape,
        color = if (quiet) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (quiet) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            Modifier
                .heightIn(min = if (quiet) 28.dp else 36.dp)
                .padding(start = if (quiet) 0.dp else 14.dp, end = if (state.retry) 4.dp else if (quiet) 0.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (quiet) 6.dp else 10.dp),
        ) {
            if (quiet) {
                LoadingIndicator(Modifier.size(20.dp))
            } else {
                // Fleet out of reach is a problem; the phone being offline is only a state.
                val dot = if (state.problem == Connectivity.Problem.Lost) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline
                Box(Modifier.size(8.dp).background(dot, CircleShape))
            }
            Text(
                stringResource(state.problem.message),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(vertical = if (quiet) 4.dp else 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                style = if (quiet) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
            )
            if (state.retry) {
                TextButton(onClick = onRetry, modifier = Modifier.onFocusChanged { onRetryFocused(it.isFocused) }) {
                    Text(stringResource(R.string.retry_now))
                }
            }
        }
    }
}

private const val ANNOUNCEMENT_MILLIS = 3_000L
