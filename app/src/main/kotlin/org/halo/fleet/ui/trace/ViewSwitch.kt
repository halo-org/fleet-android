package org.halo.fleet.ui.trace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.halo.fleet.R

/**
 * Chat or Trace, as a pair of connected toggle buttons for the top app bar.
 * On phones they show only their icons, to leave the title room, and on
 * wide windows their names beside them.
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
    Row(modifier.padding(end = 4.dp), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        ToggleButton(
            checked = !trace,
            onCheckedChange = { onShowTrace(false) },
            shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
            colors = colors,
            contentPadding = padding,
            modifier = Modifier.heightIn(min = 40.dp),
        ) { Label(R.drawable.ic_chat, stringResource(R.string.view_chat), labelled) }
        ToggleButton(
            checked = trace,
            onCheckedChange = { onShowTrace(true) },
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
private val LABELLED_MIN_WIDTH = 840.dp
private val LABELLED = PaddingValues(horizontal = 16.dp)
private val COMPACT = PaddingValues(horizontal = 14.dp)
