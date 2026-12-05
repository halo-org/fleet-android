package org.halo.fleet.ui.trace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.halo.fleet.R

/** Whether Chat and Trace switch by tabs under the top app bar, which phones use to leave the title room. */
@Composable
fun viewTabsWanted(): Boolean {
    val density = LocalDensity.current
    return with(density) { LocalWindowInfo.current.containerSize.width.toDp() } < TABS_MAX_WIDTH
}

/**
 * Chat or Trace, as secondary tabs directly under the top app bar on
 * phones. The indicator slides between them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewTabs(trace: Boolean, onShowTrace: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    SecondaryTabRow(
        selectedTabIndex = if (trace) 1 else 0,
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface,
        divider = { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) },
    ) {
        for (showsTrace in listOf(false, true)) {
            Tab(
                selected = trace == showsTrace,
                onClick = {
                    if (trace != showsTrace) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onShowTrace(showsTrace)
                },
                text = { Text(stringResource(if (showsTrace) R.string.view_trace else R.string.view_chat), maxLines = 1) },
                selectedContentColor = MaterialTheme.colorScheme.primary,
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Chat or Trace, as a pair of connected toggle buttons for the top app bar
 * on wider windows: only their icons, or on wide windows their names too.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ViewSwitch(trace: Boolean, onShowTrace: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val width = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val labelled = width >= LABELLED_MIN_WIDTH && density.fontScale <= LARGE_TEXT
    val colors = ToggleButtonDefaults.colors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val padding = if (labelled) LABELLED else COMPACT
    val haptics = LocalHapticFeedback.current
    Row(modifier.padding(end = 4.dp), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        ToggleButton(
            checked = !trace,
            onCheckedChange = {
                if (trace) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onShowTrace(false)
            },
            shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
            colors = colors,
            contentPadding = padding,
            modifier = Modifier.heightIn(min = 40.dp),
        ) { Label(R.drawable.ic_chat, stringResource(R.string.view_chat), labelled) }
        ToggleButton(
            checked = trace,
            onCheckedChange = {
                if (!trace) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onShowTrace(true)
            },
            shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
            colors = colors,
            contentPadding = padding,
            modifier = Modifier.heightIn(min = 40.dp),
        ) { Label(R.drawable.ic_timeline, stringResource(R.string.view_trace), labelled) }
    }
}

@Composable
private fun Label(icon: Int, text: String, labelled: Boolean) {
    if (labelled) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ToggleButtonDefaults.IconSize))
        Spacer(Modifier.size(ToggleButtonDefaults.IconSpacing))
        Text(text)
    } else {
        Icon(painterResource(icon), contentDescription = text, modifier = Modifier.size(20.dp))
    }
}

private const val LARGE_TEXT = 1.5f
private val TABS_MAX_WIDTH = 600.dp
private val LABELLED_MIN_WIDTH = 840.dp
private val LABELLED = PaddingValues(horizontal = 16.dp)
private val COMPACT = PaddingValues(horizontal = 14.dp)
