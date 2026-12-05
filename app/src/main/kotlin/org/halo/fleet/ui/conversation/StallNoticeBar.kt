package org.halo.fleet.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.sync.StallStatus
import org.halo.fleet.ui.agents.deadlineText
import org.halo.fleet.ui.stallNoticeText

/**
 * The quiet notice that an agent, or something below it, cannot continue:
 * a title, the reason that leads, and **Retry**, or **Retry now** when
 * everything stalled waits for a deadline, which also leaves out the red
 * dot. While a retry settles it stays in place and says so.
 */
@Composable
fun StallNoticeBar(stall: StallStatus, onRetry: () -> Unit, modifier: Modifier = Modifier, retryFocus: FocusRequester = remember { FocusRequester() }) {
    val notice = stall.notice ?: return
    val deadline = notice.until?.let { deadlineText(it) }
    val text = stallNoticeText(LocalResources.current, notice) { deadline.orEmpty() }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        // With large text, the button goes under the words rather than squeezing them.
        val stacked = LocalDensity.current.fontScale > LARGE_TEXT
        // While a retry settles the button looks and reads as disabled, but keeps keyboard focus.
        val colors = ButtonDefaults.filledTonalButtonColors().let {
            if (stall.retrying) it.copy(containerColor = it.disabledContainerColor, contentColor = it.disabledContentColor) else it
        }
        val button = @Composable {
            FilledTonalButton(
                onClick = { if (!stall.retrying) onRetry() },
                colors = colors,
                modifier = Modifier.focusRequester(retryFocus).semantics { if (stall.retrying) disabled() },
            ) {
                Text(
                    stringResource(
                        when {
                            stall.retrying -> R.string.stall_retrying
                            notice.waiting -> R.string.stall_retry_now
                            else -> R.string.retry
                        },
                    ),
                )
            }
        }
        val words = @Composable { modifier: Modifier ->
            Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!notice.waiting) {
                    // Centered on the title's first line.
                    Box(Modifier.padding(top = 6.dp).size(8.dp).background(MaterialTheme.colorScheme.error, CircleShape))
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(text.title, style = MaterialTheme.typography.titleSmall)
                    text.reason?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (stacked) {
            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                words(Modifier.fillMaxWidth())
                button()
            }
        } else {
            Row(
                Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                words(Modifier.weight(1f))
                button()
            }
        }
    }
}

private const val LARGE_TEXT = 1.3f
