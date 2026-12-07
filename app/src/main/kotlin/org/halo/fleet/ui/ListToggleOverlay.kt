package org.halo.fleet.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import org.halo.fleet.ui.agents.ListToggleButton

/**
 * Focuses the list toggle where it sits over the start of this screen's top
 * bar, which leaves its navigation slot empty for it, and null elsewhere.
 */
val LocalListToggleFocus = compositionLocalOf<FocusRequester?> { null }

/**
 * The one button that hides and shows the list on a wide window. It stays
 * in the top bars' navigation slot at the window's top start while the panes
 * slide under it, and comes first to keyboards and screen readers.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListToggleOverlay(hidden: Boolean, stalled: Int, focus: FocusRequester, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .windowInsetsPadding(TopAppBarDefaults.windowInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Start))
            .padding(start = BAR_START_PADDING)
            .height(TopAppBarDefaults.TopAppBarExpandedHeight)
            .semantics { traversalIndex = -1f },
        contentAlignment = Alignment.CenterStart,
    ) {
        // Colored as the top bars color their navigation icons.
        CompositionLocalProvider(LocalContentColor provides TopAppBarDefaults.topAppBarColors().navigationIconContentColor) {
            ListToggleButton(hidden, stalled, onClick, Modifier.focusRequester(focus))
        }
    }
}

/**
 * A top bar's navigation icon, after the empty slot that the list toggle
 * covers where it sits over the bar.
 */
@Composable
fun AfterListToggle(navigationIcon: @Composable () -> Unit) {
    if (LocalListToggleFocus.current != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(ListToggleSlotWidth))
            navigationIcon()
        }
    } else {
        navigationIcon()
    }
}

/** The navigation slot the list toggle covers, as wide as the button's touch target. */
val ListToggleSlotWidth = 48.dp

/** Where a top bar's navigation icon starts, as Material's top app bar places it. */
private val BAR_START_PADDING = 4.dp
