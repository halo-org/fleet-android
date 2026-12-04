package org.halo.fleet.ui.trace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.halo.fleet.R

/**
 * Chat or Trace, as a pair of connected toggle buttons for the top app bar.
 * With large text they show only their icons, to leave the title room.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ViewSwitch(trace: Boolean, onShowTrace: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val compact = LocalDensity.current.fontScale > LARGE_TEXT
    Row(modifier.padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        ToggleButton(
            checked = !trace,
            onCheckedChange = { onShowTrace(false) },
            shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
            contentPadding = if (compact) COMPACT else PADDING,
        ) { Label(R.drawable.ic_chat, stringResource(R.string.view_chat), compact) }
        ToggleButton(
            checked = trace,
            onCheckedChange = { onShowTrace(true) },
            shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
            contentPadding = if (compact) COMPACT else PADDING,
        ) { Label(R.drawable.ic_timeline, stringResource(R.string.view_trace), compact) }
    }
}

@Composable
private fun Label(icon: Int, text: String, compact: Boolean) {
    if (compact) Icon(painterResource(icon), contentDescription = text, modifier = Modifier.size(20.dp)) else Text(text)
}

private const val LARGE_TEXT = 1.5f
private val PADDING = PaddingValues(horizontal = 14.dp)
private val COMPACT = PaddingValues(horizontal = 12.dp)
