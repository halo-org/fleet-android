package org.halo.fleet.ui.usage

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import org.halo.fleet.R
import org.halo.fleet.ui.EmptyState
import org.halo.fleet.ui.RetryButton
import org.halo.fleet.ui.roles.RoleContentWidth
import org.halo.fleet.ui.roles.RoleScaffold
import org.halo.fleet.ui.roles.SectionHeading
import org.halo.fleet.usage.Dimension
import org.halo.fleet.usage.Period
import org.halo.fleet.usage.Series
import org.halo.fleet.usage.UsageView

/**
 * What Usage shows: the [view] read last, why a read failed as [failure],
 * whether a read is [slow] or [refreshing] for a pull, and the [period],
 * figures and list length chosen.
 */
@Immutable
data class UsageState(
    val view: UsageView?,
    val failure: String?,
    val slow: Boolean,
    val period: Period,
    val exact: Boolean = false,
    val showAll: Boolean = false,
    val refreshing: Boolean = false,
)

/** What Usage does, for its owner to carry out. */
class UsageActions(
    val onBack: () -> Unit,
    val onRefresh: () -> Unit,
    val onPeriod: (Period) -> Unit,
    val onDimension: (Dimension) -> Unit,
    val onChoose: (String) -> Unit,
    val onClearFilter: () -> Unit,
    val onShowAll: () -> Unit,
    val onToggleExact: () -> Unit,
    val onPull: () -> Unit = {},
)

/**
 * Fleet's token usage over a period: its total, a chart of tokens by model
 * or role, the models or roles by tokens, the share of input read from
 * cache and the share spent compacting. Choosing a model or role narrows
 * everything to it.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun UsageScreen(
    state: UsageState,
    actions: UsageActions,
    modifier: Modifier = Modifier,
    selection: BarSelection = remember(state.view) { BarSelection() },
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val hour24 = android.text.format.DateFormat.is24HourFormat(context)
    val format = remember(locale, hour24) { UsageFormat(locale, hour24) }
    val text = rememberUsageText(format)
    val list = rememberLazyListState()
    val focus = remember { UsageFocus() }
    val keyboard = LocalInputModeManager.current
    val shown = remember(actions, keyboard) {
        fun keyed(target: FocusTarget) = target.takeIf { keyboard.inputMode == InputMode.Keyboard }
        UsageActions(
            onBack = actions.onBack,
            onRefresh = actions.onRefresh,
            onPeriod = actions.onPeriod,
            onDimension = actions.onDimension,
            onChoose = {
                actions.onChoose(it)
                // The chosen usage shows above the list, so the page returns to it.
                focus.scroll = true
                focus.pending = keyed(FocusTarget.Clear)
            },
            onClearFilter = {
                actions.onClearFilter()
                focus.pending = keyed(FocusTarget.Dimension)
            },
            onShowAll = {
                actions.onShowAll()
                focus.pending = keyed(FocusTarget.More)
            },
            onToggleExact = actions.onToggleExact,
            onPull = actions.onPull,
        )
    }
    LaunchedEffect(state.view, state.showAll) {
        if (focus.scroll) {
            focus.scroll = false
            if (list.firstVisibleItemIndex > 1) list.animateScrollToItem(1)
        }
        val target = focus.pending ?: return@LaunchedEffect
        focus.pending = null
        withFrameNanos {}
        runCatching { focus.requester(target).requestFocus() }
    }
    val pull = rememberPullToRefreshState()
    RoleScaffold(
        title = stringResource(R.string.usage_title),
        onBack = actions.onBack,
        // Usage is read only when asked, so pulling the page down reads it again, as Refresh does. The pull
        // takes only what the top bar leaves, so a collapsed bar opens first, and the chart keeps only
        // sideways slides, so a pull from it reaches the page too.
        modifier = modifier.pullToRefresh(state.refreshing, pull, onRefresh = actions.onPull),
        actions = {
            IconButton(onClick = actions.onRefresh) {
                Icon(painterResource(R.drawable.ic_refresh), contentDescription = stringResource(R.string.usage_refresh))
            }
        },
    ) { padding ->
        val chart = remember { ChartBounds() }
        Box(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                state = list,
                // The whole height, so a pull can start below a short page.
                modifier = Modifier
                    .widthIn(max = RoleContentWidth)
                    .fillMaxSize()
                    .onGloballyPositioned { chart.list = it.positionInRoot() }
                    .pointerInput(selection) {
                        // A touch anywhere but the chart puts away the bar it shows.
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            if (!chart.keeps(down.position)) selection.choose(null)
                        }
                    },
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = padding.calculateBottomPadding() + 32.dp,
                ),
            ) {
                item(key = "period", contentType = "period") {
                    Choice(
                        label = stringResource(R.string.usage_period),
                        options = Period.entries.map { it to stringResource(it.label) },
                        chosen = state.period,
                        onChoose = actions.onPeriod,
                        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                    )
                }
                usageContent(state, shown, text, selection, chart, focus)
            }
            PullToRefreshDefaults.LoadingIndicator(pull, state.refreshing, Modifier.align(Alignment.TopCenter))
        }
    }
}

/**
 * Where the chart and the total are, to tell a touch on them from one
 * elsewhere: the total switches the figures of the bar shown, so it keeps
 * it.
 */
private class ChartBounds {
    var bounds = Rect.Zero
    var total = Rect.Zero
    var list = Offset.Zero
    val chartFocus = ChartFocus()

    fun keeps(position: Offset): Boolean = bounds.contains(position + list) || total.contains(position + list)
}

/** Where focus goes after a choice that removes the control it was on, when a keyboard moves it. */
private enum class FocusTarget { Clear, Dimension, More }

@Stable
private class UsageFocus {
    val clear = FocusRequester()
    val dimension = FocusRequester()
    val more = FocusRequester()
    var pending: FocusTarget? = null
    var scroll = false

    fun requester(target: FocusTarget) = when (target) {
        FocusTarget.Clear -> clear
        FocusTarget.Dimension -> dimension
        FocusTarget.More -> more
    }
}

private fun LazyListScope.usageContent(state: UsageState, actions: UsageActions, text: UsageText, selection: BarSelection, chart: ChartBounds, focus: UsageFocus) {
    val view = state.view
    when {
        state.failure != null -> item(key = "failure", contentType = "status") {
            EmptyState(
                R.drawable.ic_error,
                stringResource(R.string.usage_failed),
                Modifier.padding(top = 32.dp),
                detail = state.failure,
                action = { RetryButton(actions.onRefresh) },
            )
        }
        view != null && !view.recorded -> item(key = "unrecorded", contentType = "status") {
            EmptyState(R.drawable.ic_bar_chart, stringResource(R.string.usage_unavailable), Modifier.padding(top = 32.dp))
        }
        else -> {
            // While a later read is slow, what it replaces stays and dims.
            val dimmed = state.slow && view != null
            item(key = "summary", contentType = "summary") {
                Summary(state, view, text, dimmed, actions, focus.clear, chart, Modifier.dimmed(dimmed))
            }
            when {
                view == null -> if (state.slow) {
                    item(key = "loading", contentType = "status") {
                        EmptyState(null, stringResource(R.string.loading), Modifier.padding(top = 32.dp))
                    }
                }
                // A period without usage says so, with nothing below, not even the chart.
                view.sum == null -> item(key = "none", contentType = "status") {
                    val chosen = view.chosen
                    EmptyState(
                        R.drawable.ic_bar_chart,
                        stringResource(R.string.usage_none),
                        Modifier.dimmed(dimmed).padding(top = 32.dp),
                        detail = if (chosen != null && view.filter != null) {
                            stringResource(R.string.usage_none_for, text.label(view.filter.dimension, chosen))
                        } else {
                            stringResource(R.string.usage_none_detail)
                        },
                    )
                }
                else -> {
                    item(key = "tokens", contentType = "heading") {
                        TokensHeading(view, actions, focus.dimension, Modifier.dimmed(dimmed))
                    }
                    item(key = "chart", contentType = "chart") {
                        ChartCard(state, view, text, selection, chart, Modifier.dimmed(dimmed).zIndex(1f))
                    }
                    breakdown(state, view, actions, text, dimmed, focus.more)
                    cache(view, state.exact, text, selection, dimmed)
                }
            }
        }
    }
}

@Composable
private fun Modifier.dimmed(dimmed: Boolean): Modifier {
    val alpha by animateFloatAsState(if (dimmed) 0.5f else 1f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "dimmed")
    return graphicsLayer { this.alpha = alpha }
}

/**
 * The period and its total, with the chosen model or role to clear. The
 * total is tapped to switch between short and exact figures.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Summary(
    state: UsageState,
    view: UsageView?,
    text: UsageText,
    loading: Boolean,
    actions: UsageActions,
    clearFocus: FocusRequester,
    chart: ChartBounds,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val series = seriesColors()
    Column(modifier.fillMaxWidth().padding(top = 12.dp, start = 4.dp, end = 4.dp)) {
        FlowRow(
            Modifier.fillMaxWidth().heightIn(min = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text.periodTitle(view?.period ?: state.period), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
            val chosen = view?.chosen
            if (chosen != null && view.filter != null) {
                val name = text.label(view.filter.dimension, chosen)
                val clear = stringResource(R.string.usage_clear_filter, name)
                // A selected input chip with a close icon, as Material shows an applied filter and Subagents shows its call.
                InputChip(
                    selected = true,
                    onClick = actions.onClearFilter,
                    label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Swatch(series.of(chosen.slot)) },
                    trailingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = null, Modifier.size(InputChipDefaults.IconSize)) },
                    // Heard as what choosing it does, rather than as a selected checkbox.
                    modifier = Modifier.widthIn(max = 280.dp).focusRequester(clearFocus).clearAndSetSemantics {
                        contentDescription = clear
                        role = Role.Button
                        onClick { actions.onClearFilter(); true }
                    },
                )
            }
            if (loading) {
                Text(
                    stringResource(R.string.loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        val sum = view?.sum ?: return@Column
        val figure = MaterialTheme.typography.displaySmallEmphasized.copy(fontFeatureSettings = "tnum")
        val line = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
        val format = text.format
        val exact = state.exact
        val calls = text.calls(sum.calls, exact)
        val spoken = text.tokens(sum.tokens, text.spoken(sum.tokens, exact)) + ". " +
            stringResource(R.string.usage_figures_spoken, text.spoken(sum.input, exact), text.spoken(sum.output, exact), calls)
        val toggle = stringResource(if (exact) R.string.usage_show_short else R.string.usage_show_exact)
        Column(
            Modifier
                .fillMaxWidth()
                .onGloballyPositioned { chart.total = it.boundsInRoot() }
                .clickable(onClickLabel = toggle, role = Role.Button, onClick = actions.onToggleExact)
                .clearAndSetSemantics {
                    contentDescription = spoken
                    role = Role.Button
                    onClick(toggle) { actions.onToggleExact(); true }
                },
        ) {
            // The unit goes under a figure too long to leave it room, which shrinks only if it cannot fit a line.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.Bottom) {
                Text(
                    format.figure(sum.tokens, exact),
                    style = figure,
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = figure.fontSize),
                )
                Text(
                    text.tokenUnit(sum.tokens),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            Text(
                stringResource(R.string.usage_figures, format.figure(sum.input, exact), format.figure(sum.output, exact), calls),
                style = line,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** “Tokens”, with the choice of models or roles while nothing is chosen. */
@Composable
private fun TokensHeading(view: UsageView, actions: UsageActions, chosenFocus: FocusRequester, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.usage_tokens_heading),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (view.filter == null) {
            Choice(
                label = stringResource(R.string.usage_by),
                options = listOf(Dimension.Model to stringResource(R.string.usage_by_model), Dimension.Role to stringResource(R.string.usage_by_role)),
                chosen = view.by,
                onChoose = actions.onDimension,
                compact = true,
                chosenFocus = chosenFocus,
            )
        }
    }
}

/** The chart in its card. */
@Composable
private fun ChartCard(state: UsageState, view: UsageView, text: UsageText, selection: BarSelection, chart: ChartBounds, modifier: Modifier) {
    val scale = rememberChartScale(view.scale, text.format)
    BoxWithConstraints(modifier.fillMaxWidth().onGloballyPositioned { chart.bounds = it.boundsInRoot() }) {
        TokenChart(
            view = view,
            selection = selection,
            focus = chart.chartFocus,
            scale = scale,
            text = text,
            colors = seriesColors(),
            exact = state.exact,
            plotHeight = if (maxWidth >= 560.dp) 200.dp else 180.dp,
        )
    }
}

/** The models or roles by tokens. Choosing one shows only its usage. */
private fun LazyListScope.breakdown(state: UsageState, view: UsageView, actions: UsageActions, text: UsageText, dimmed: Boolean, moreFocus: FocusRequester) {
    val series = view.series
    val limit = if (state.showAll || series.size <= LONG_LIST) series.size else SHORT_LIST
    val shown = series.take(limit)
    item(key = "list-heading", contentType = "heading") {
        val chosen = view.chosen
        val heading = when {
            chosen == null || view.filter == null -> stringResource(if (view.by == Dimension.Model) R.string.usage_models else R.string.usage_roles)
            view.by == Dimension.Model -> stringResource(R.string.usage_models_used_by, text.label(view.filter.dimension, chosen))
            else -> stringResource(R.string.usage_roles_using, text.label(view.filter.dimension, chosen))
        }
        SectionHeading(heading, Modifier.dimmed(dimmed))
    }
    itemsIndexed(shown, key = { _, it -> "row:${view.by}:${it.key}" }, contentType = { _, _ -> "row" }) { index, item ->
        Box(Modifier.dimmed(dimmed).padding(top = if (index > 0) ListItemDefaults.SegmentedGap else 0.dp)) {
            // Show all leaves focus on the first row it adds.
            val focus = when {
                !state.showAll || index != SHORT_LIST -> Modifier
                // A row that cannot be chosen takes focus only to keep the keyboard's place.
                view.filter != null -> Modifier.focusRequester(moreFocus).focusable()
                else -> Modifier.focusRequester(moreFocus)
            }
            SeriesRow(view, item, index, shown.size, state.exact, text, if (view.filter == null) actions.onChoose else null, focus)
        }
    }
    if (limit < series.size) {
        item(key = "more", contentType = "more") {
            TextButton(onClick = actions.onShowAll, modifier = Modifier.dimmed(dimmed).padding(top = 8.dp)) {
                Text(stringResource(R.string.usage_show_all, series.size))
            }
        }
    }
}

/** A model or role with its tokens and share of the period, in its chart color. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun SeriesRow(view: UsageView, series: Series, index: Int, count: Int, exact: Boolean, text: UsageText, onChoose: ((String) -> Unit)?, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val color = seriesColors().of(series.slot)
    val total = view.sum?.tokens ?: 0
    val share = if (total > 0) series.tokens.toDouble() / total else 0.0
    val name = text.name(view.by, series.name)
    val label = text.label(view.by, series)
    val value = text.format.figure(series.tokens, exact)
    val shareText = text.format.share(share)
    val spoken = stringResource(R.string.usage_row_spoken, label, text.tokens(series.tokens, text.spoken(series.tokens, exact)), shareText)
    val action = stringResource(R.string.usage_row_action, label)
    val body = MaterialTheme.typography.bodyLarge
    val line = with(LocalDensity.current) { body.lineHeight.toDp() }
    val content: @Composable () -> Unit = {
        Column(Modifier.clearAndSetSemantics {}) {
            NameAndFigures(
                name = {
                    Text(
                        buildAnnotatedString {
                            append(name)
                            series.name.detail?.let { detail ->
                                append(" ")
                                withStyle(SpanStyle(color = colors.onSurfaceVariant)) { append(detail) }
                            }
                        },
                        style = body,
                    )
                },
                figures = {
                    // The share goes under a value too long to leave it room.
                    FlowRow(horizontalArrangement = Arrangement.End, itemVerticalAlignment = Alignment.Bottom) {
                        Text(value, style = body.copy(fontFeatureSettings = "tnum"))
                        Text(
                            shareText,
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            modifier = Modifier.widthIn(min = 56.dp).padding(start = 8.dp, bottom = 1.dp),
                        )
                    }
                },
            )
            Meter(share, color, Modifier.padding(top = 8.dp))
        }
    }
    val leading: @Composable () -> Unit = {
        Box(Modifier.height(line), contentAlignment = Alignment.Center) { Swatch(color, size = 12.dp) }
    }
    val shapes = ListItemDefaults.segmentedShapes(index, count)
    val semantics = modifier.semantics(mergeDescendants = true) { contentDescription = spoken }
    if (onChoose == null) {
        SegmentedListItem(shapes = shapes, modifier = semantics, leadingContent = leading, verticalAlignment = Alignment.Top, content = content)
    } else {
        SegmentedListItem(
            onClick = { onChoose(series.key) },
            shapes = shapes,
            modifier = semantics.semantics { onClick(action) { onChoose(series.key); true } },
            leadingContent = leading,
            verticalAlignment = Alignment.Top,
            content = content,
        )
    }
}

/**
 * A name with figures at the end of its first line. The name wraps beside
 * them between its words, and where they would leave it too little room,
 * as with large text, they move under it.
 */
@Composable
private fun NameAndFigures(name: @Composable () -> Unit, figures: @Composable () -> Unit) {
    Layout(listOf(name, figures)) { (names, figure), constraints ->
        val width = constraints.maxWidth
        val gap = 12.dp.roundToPx()
        val figures = figure.first().measure(Constraints(maxWidth = width))
        val room = width - gap - figures.width
        val whole = names.first().maxIntrinsicWidth(Constraints.Infinity)
        // The name may wrap beside the figures between its words, but not within one.
        val word = names.first().minIntrinsicWidth(Constraints.Infinity)
        val beside = whole <= room || (word <= room && figures.width + gap <= width * 0.55f)
        if (beside) {
            val text = names.first().measure(Constraints(maxWidth = room))
            val shift = (text[FirstBaseline] - figures[FirstBaseline]).coerceAtLeast(0)
            layout(width, maxOf(text.height, shift + figures.height)) {
                text.placeRelative(0, 0)
                figures.placeRelative(width - figures.width, shift)
            }
        } else {
            val text = names.first().measure(Constraints(maxWidth = width))
            layout(width, text.height + figures.height) {
                text.placeRelative(0, 0)
                figures.placeRelative(width - figures.width, text.height)
            }
        }
    }
}

/** A thin bar filled to [share] in [color]. */
@Composable
private fun Meter(share: Double, color: Color, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .background(track, RoundedCornerShape(2.dp))
            .clearAndSetSemantics {},
    ) {
        Box(Modifier.fillMaxWidth(share.toFloat().coerceIn(0f, 1f)).height(4.dp).background(color, RoundedCornerShape(2.dp)))
    }
}

/** The share of input read from cache over the period and in each bar, and the share spent compacting. */
@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.cache(view: UsageView, exact: Boolean, text: UsageText, selection: BarSelection, dimmed: Boolean) {
    val sum = view.sum ?: return
    item(key = "cache-heading", contentType = "heading") {
        SectionHeading(stringResource(R.string.usage_cache), Modifier.dimmed(dimmed))
    }
    item(key = "cache", contentType = "cache") {
        val colors = MaterialTheme.colorScheme
        val share = sum.cacheShare
        val scale = rememberChartScale(view.scale, text.format)
        Column(
            Modifier
                .dimmed(dimmed)
                .fillMaxWidth()
                .background(cardColor(), CardShape)
                .padding(horizontal = ChartPadding, vertical = 16.dp),
        ) {
            if (share == null) {
                Text(stringResource(R.string.usage_no_input), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                return@Column
            }
            val figure = text.format.share(share)
            val sentence = stringResource(R.string.usage_cache_share, figure)
            val at = sentence.indexOf(figure)
            Text(
                buildAnnotatedString {
                    val strong = MaterialTheme.typography.headlineSmall.toSpanStyle().copy(fontFeatureSettings = "tnum", color = colors.onSurface)
                    if (at < 0) {
                        append(sentence)
                    } else {
                        append(sentence.substring(0, at))
                        withStyle(strong) { append(figure) }
                        append(sentence.substring(at + figure.length))
                    }
                },
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
            )
            val trend = text.trendLabel(view)
            CacheTrend(
                view,
                selection,
                scale.gutter,
                Modifier.padding(top = 12.dp).semantics {
                    contentDescription = trend
                    role = Role.Image
                },
            )
            Text(
                stringResource(R.string.usage_cache_tokens, text.format.figure(sum.cacheRead, exact), text.format.figure(sum.input, exact)),
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
    item(key = "compaction", contentType = "compaction") {
        val colors = MaterialTheme.colorScheme
        val share = sum.compactionShare
        Column(
            Modifier
                .dimmed(dimmed)
                .padding(top = 12.dp)
                .fillMaxWidth()
                .background(cardColor(), CardShape)
                .padding(horizontal = ChartPadding, vertical = 16.dp)
                .semantics(mergeDescendants = true) {},
        ) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.usage_compaction), style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        sum.compactions == 0L -> stringResource(R.string.usage_compaction_none)
                        share == null -> ""
                        else -> stringResource(R.string.usage_compaction_share, text.format.share(share))
                    },
                    style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                )
            }
            if (sum.compactions > 0) {
                Text(
                    stringResource(
                        R.string.usage_compaction_note,
                        text.tokens(sum.compaction, text.format.figure(sum.compaction, exact)),
                        text.compactions(sum.compactions, exact),
                    ),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/**
 * A choice of one of [options], as connected toggle buttons, read by
 * TalkBack as radio buttons in a group named [label]. [compact] ones fit
 * beside a heading. The others share the width they are given, and where
 * their labels cannot fit side by side, as with large text on a small
 * phone, they make two rows.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun <T> Choice(
    label: String,
    options: List<Pair<T, String>>,
    chosen: T,
    onChoose: (T) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    chosenFocus: FocusRequester? = null,
) {
    val colors = ToggleButtonDefaults.colors(containerColor = cardColor())
    val padding = if (compact) 14.dp else 12.dp
    val gap = ButtonGroupDefaults.ConnectedSpaceBetween
    @Composable
    fun RowScope.Button(index: Int, first: Boolean, last: Boolean) {
        val (value, text) = options[index]
        ToggleButton(
            checked = value == chosen,
            onCheckedChange = { onChoose(value) },
            shapes = when {
                first -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                last -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            },
            colors = colors,
            contentPadding = PaddingValues(horizontal = padding),
            modifier = (if (compact) Modifier.heightIn(min = 36.dp) else Modifier.weight(1f))
                .then(if (value == chosen && chosenFocus != null) Modifier.focusRequester(chosenFocus) else Modifier)
                .semantics { role = Role.RadioButton },
        ) {
            Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val group = modifier.selectableGroup().semantics { contentDescription = label }
    if (compact) {
        Row(group, horizontalArrangement = Arrangement.spacedBy(gap)) {
            options.indices.forEach { Button(it, first = it == 0, last = it == options.lastIndex) }
        }
        return
    }
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    BoxWithConstraints(group) {
        val widest = remember(options, style, measurer) { options.maxOf { measurer.measure(it.second, style).size.width } }
        val needed = with(LocalDensity.current) { (widest.toDp() + padding * 2 + 8.dp) * options.size + gap * (options.size - 1) }
        val rows = if (needed <= maxWidth || options.size < 4) listOf(options.indices.toList()) else options.indices.chunked((options.size + 1) / 2)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { Button(it, first = it == row.first(), last = it == row.last()) }
                }
            }
        }
    }
}

/** Lists longer than this show [SHORT_LIST] rows until Show all. */
private const val LONG_LIST = 10
private const val SHORT_LIST = 8

private val Period.label: Int
    get() = when (this) {
        Period.Day -> R.string.usage_day
        Period.Week -> R.string.usage_week
        Period.Month -> R.string.usage_month
        Period.Year -> R.string.usage_year
    }
