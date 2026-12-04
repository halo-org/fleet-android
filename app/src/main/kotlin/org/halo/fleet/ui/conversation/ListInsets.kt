package org.halo.fleet.ui.conversation

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.onConsumedWindowInsetsChanged
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

/**
 * The keyboard and navigation bar below a list that scrolls behind them,
 * less what something around it already keeps clear of, such as the
 * composer below. Apply [modifier] to the list's container.
 */
@Stable
internal class ListInsets {
    private var consumed by mutableStateOf(WindowInsets(0, 0, 0, 0))

    val modifier = Modifier.onConsumedWindowInsetsChanged { consumed = it }

    @Composable
    fun bottom(): Dp = WindowInsets.safeDrawing.exclude(consumed).only(WindowInsetsSides.Bottom).asPaddingValues().calculateBottomPadding()
}
