package org.halo.fleet.ui.usage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import org.halo.fleet.usage.UsageReader

/**
 * The Usage destination. It reads the period when it opens, when the
 * period changes, on Refresh and on a pull, and never on its own, since
 * Fleet reads usage on its single store thread.
 */
@Composable
fun UsageRoute(reader: UsageReader, choices: UsageChoices, onBack: () -> Unit) {
    val model = viewModel { UsageScreenModel(reader, choices).apply { open() } }
    val actions = remember(model, onBack) {
        UsageActions(
            onBack = onBack,
            onRefresh = model::load,
            onPull = model::pull,
            onPeriod = model::choosePeriod,
            onDimension = model::chooseDimension,
            onChoose = model::choose,
            onClearFilter = model::clearFilter,
            onShowAll = model::showAll,
            onToggleExact = model::toggleExact,
        )
    }
    UsageScreen(
        state = UsageState(
            view = model.view,
            failure = model.failure,
            slow = model.slow,
            refreshing = model.refreshing,
            period = choices.period,
            exact = choices.exact,
            showAll = choices.showAll,
        ),
        actions = actions,
    )
}
