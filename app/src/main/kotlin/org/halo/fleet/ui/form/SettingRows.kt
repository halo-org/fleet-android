package org.halo.fleet.ui.form

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import org.halo.fleet.R
import org.halo.fleet.ui.toggled

/**
 * A setting as a row of a group: its [label], and its [summary] in as many
 * as [summaryLines] lines below it. Tapping it does [onClick], which opens
 * the setting's editor. A [problem] takes the summary's place in the error
 * color, and is announced. Rows [index] of [count] read as one group.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SummaryRow(
    label: String,
    summary: String?,
    index: Int,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    summaryLines: Int = 1,
    summaryStyle: TextStyle? = null,
    problem: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.surface,
) {
    val supporting: (@Composable () -> Unit)? = when {
        problem != null -> {
            {
                Text(
                    problem,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
        }
        !summary.isNullOrEmpty() -> {
            {
                Text(
                    summary,
                    maxLines = summaryLines,
                    overflow = TextOverflow.Ellipsis,
                    style = summaryStyle ?: MaterialTheme.typography.bodyMedium,
                )
            }
        }
        else -> null
    }
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
        colors = ListItemDefaults.segmentedColors(containerColor = containerColor),
        supportingContent = supporting,
        leadingContent = leading,
        trailingContent = trailing,
    ) {
        Text(label)
    }
}

/**
 * The first [lines] lines of long text, such as a prompt, as a row of its
 * own under a heading that names it. Tapping it opens the whole.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PreviewRow(
    text: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    lines: Int = 3,
    style: TextStyle? = null,
    placeholder: Boolean = false,
) {
    val shapes = ListItemDefaults.segmentedShapes(0, 1)
    val content: @Composable () -> Unit = {
        Text(
            text,
            style = style ?: MaterialTheme.typography.bodyMedium,
            color = if (placeholder) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
            maxLines = lines,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (onClick == null) {
        SegmentedListItem(shapes = shapes, modifier = modifier.fillMaxWidth(), content = content)
    } else {
        SegmentedListItem(onClick = onClick, shapes = shapes, enabled = enabled, modifier = modifier.fillMaxWidth(), content = content)
    }
}

/**
 * A fact that is read rather than set, such as an address: its [label],
 * and its [value] in as many as [lines] lines, with [trailing] beside it,
 * such as Copy. Rows [index] of [count] read as one group.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FactRow(
    label: String,
    value: String,
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    lines: Int = 1,
    valueStyle: TextStyle? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    SegmentedListItem(
        shapes = ListItemDefaults.segmentedShapes(index, count),
        modifier = modifier.fillMaxWidth(),
        supportingContent = {
            Text(value, maxLines = lines, overflow = TextOverflow.Ellipsis, style = valueStyle ?: MaterialTheme.typography.bodyMedium)
        },
        trailingContent = trailing,
    ) {
        Text(label)
    }
}

/** A setting that is on or off, with its switch in its row. The whole row toggles it, as in system settings. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.surface,
) {
    val haptics = LocalHapticFeedback.current
    SegmentedListItem(
        onClick = {
            haptics.toggled(!checked)
            onCheckedChange(!checked)
        },
        shapes = ListItemDefaults.segmentedShapes(index, count),
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                role = Role.Switch
                toggleableState = ToggleableState(checked)
            },
        colors = ListItemDefaults.segmentedColors(containerColor = containerColor),
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
    ) {
        Text(label)
    }
}

/**
 * A focused editor or reader over the whole window, with a top app bar
 * titled [title] that leads back, its [actions] and [bottomBar]. Back closes it,
 * following the predictive back gesture. The content is centered at most
 * [maxWidth] wide on large screens, on [containerColor].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusedPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        var back by remember { mutableFloatStateOf(0f) }
        PredictiveBackHandler { progress ->
            try {
                progress.collect { back = it.progress }
                onBack()
            } catch (e: CancellationException) {
                back = 0f
                throw e
            }
        }
        Scaffold(
            modifier = modifier
                .fillMaxSize()
                .graphicsLayer {
                    val scale = 1f - back * 0.1f
                    scaleX = scale
                    scaleY = scale
                    alpha = 1f - back * 0.3f
                }
                .semantics { paneTitle = title },
            containerColor = containerColor,
            topBar = {
                TopAppBar(
                    title = {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.navigate_back))
                        }
                    },
                    actions = actions,
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = containerColor, scrolledContainerColor = containerColor),
                )
            },
            bottomBar = bottomBar,
        ) { padding ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = FocusedContentWidth).fillMaxWidth()) { content(padding) }
            }
        }
    }
}

/** How wide a focused page's content grows on large screens. */
val FocusedContentWidth = 720.dp
