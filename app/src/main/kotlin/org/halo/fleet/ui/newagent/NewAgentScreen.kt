package org.halo.fleet.ui.newagent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.halo.fleet.R
import org.halo.fleet.form.FieldForm
import org.halo.fleet.sync.RoleSummary
import org.halo.fleet.ui.EmptyState
import org.halo.fleet.ui.RetryButton

/**
 * The new-agent page, following [viewModel]. [composer] is given the role
 * and options chips to show in its row of actions, and [roleFocus] focuses
 * the role chip.
 */
@Composable
fun NewAgentPane(
    viewModel: NewAgentViewModel,
    roleFocus: FocusRequester = remember { FocusRequester() },
    composer: @Composable (chips: @Composable RowScope.() -> Unit) -> Unit = {},
) {
    val list by viewModel.roleList.collectAsStateWithLifecycle()
    NewAgentContent(
        page = viewModel.page(list),
        onChoose = viewModel::choose,
        onRetry = viewModel::retry,
        optionsOpen = viewModel.optionsOpen,
        onShowOptions = viewModel::showOptions,
        roleFocus = roleFocus,
        composer = composer,
    )
}

/**
 * A new chat: the chosen role's title and description in the middle of the
 * page, and the composer below, whose row of actions holds the role, which
 * opens the role chooser, and the role's options, which open in a sheet.
 * On wider panes the role and composer sit together in the middle.
 */
@Composable
fun NewAgentContent(
    page: NewAgentPage,
    onChoose: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    optionsOpen: Boolean = false,
    onShowOptions: (Boolean) -> Unit = {},
    roleFocus: FocusRequester = remember { FocusRequester() },
    composer: @Composable (chips: @Composable RowScope.() -> Unit) -> Unit = { chips -> Row { chips() } },
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // Closing the chooser returns keyboard focus to the role chip, once the chooser's window has gone.
    var refocus by remember { mutableStateOf(false) }
    if (refocus) {
        LaunchedEffect(Unit) {
            withFrameNanos {}
            runCatching { roleFocus.requestFocus() }
            refocus = false
        }
    }
    val ready = page as? NewAgentPage.Ready
    BoxWithConstraints(modifier.fillMaxSize().imePadding()) {
        val wide = maxWidth >= WideMinWidth
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The greeting sits in the middle of the space above the composer.
            BoxWithConstraints(Modifier.weight(1f, fill = !wide).widthIn(max = MaxContentWidth)) {
                val viewport = if (wide) 0.dp else maxHeight
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .fillMaxWidth()
                        .heightIn(min = viewport)
                        .padding(horizontal = 24.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PageBody(page, onRetry)
                }
            }
            Box(Modifier.widthIn(max = MaxContentWidth).fillMaxWidth()) {
                composer {
                    if (ready != null) {
                        val options = ready.form.fields.isNotEmpty()
                        // Leave the Options touch target and the 4 dp gap before it.
                        val room = if (!options) Modifier else Modifier.layout { child, constraints ->
                            val chip = child.measure(constraints.offset(horizontal = -52.dp.roundToPx()))
                            layout(chip.width, chip.height) { chip.place(0, 0) }
                        }
                        RoleChooserChip(ready.role, onClick = { picking = true }, room.focusRequester(roleFocus))
                        if (options) OptionsChip(ready.form, onClick = { onShowOptions(true) })
                    }
                }
            }
        }
        if (picking && ready != null) {
            RolePicker(
                roles = ready.offered,
                selected = ready.role.name,
                wide = wide,
                query = query,
                onQueryChange = { query = it },
                onChoose = onChoose,
                onDismiss = {
                    picking = false
                    query = ""
                    refocus = true
                },
            )
        }
        if (optionsOpen && ready != null && ready.form.fields.isNotEmpty()) {
            OptionsSheet(ready.role, ready.form, wide, onDismiss = { onShowOptions(false) })
        }
    }
}

private val WideMinWidth = 600.dp
private val MaxContentWidth = 640.dp

@Composable
private fun PageBody(page: NewAgentPage, onRetry: () -> Unit) {
    when (page) {
        NewAgentPage.Loading -> EmptyState(null, stringResource(R.string.roles_loading))
        NewAgentPage.Failed -> EmptyState(R.drawable.ic_error, stringResource(R.string.roles_failed), action = { RetryButton(onRetry) })
        NewAgentPage.NoRoles -> EmptyState(R.drawable.ic_badge, stringResource(R.string.roles_none))
        is NewAgentPage.Ready -> Greeting(page.role)
    }
}

/** The chosen role's title and what it does, quietly centered, as a new chat greets. */
@Composable
private fun Greeting(role: RoleSummary) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            role.label,
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        role.description?.ifEmpty { null }?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                // Large text gets more lines, so the description says as much.
                maxLines = if (LocalDensity.current.fontScale > 1.3f) 6 else 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 480.dp),
            )
        }
    }
}

/** The chosen role by its title, with a chevron that says it can be changed. It opens the role chooser. */
@Composable
private fun RoleChooserChip(role: RoleSummary, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.change_role, role.label)
    ComposerChip(
        onClick = onClick,
        modifier = modifier
            .widthIn(max = 220.dp)
            .semantics {
                contentDescription = label
                this.role = Role.Button
            },
    ) {
        Text(
            role.label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, modifier = Modifier.size(18.dp))
    }
}

/**
 * The role's options: a tune icon with how many are set, and a dot while a
 * required one is missing. It opens the options sheet.
 */
@Composable
private fun OptionsChip(form: FieldForm, onClick: () -> Unit) {
    val set = form.fields.count { it.changed }
    val missing = form.fields.any { it.missing }
    val label = stringResource(R.string.new_agent_options)
    val state = when {
        missing -> stringResource(R.string.new_agent_options_missing)
        set > 0 -> pluralStringResource(R.plurals.new_agent_options_set, set, set)
        else -> ""
    }
    ComposerChip(
        onClick = onClick,
        modifier = Modifier.semantics {
            contentDescription = label
            if (state.isNotEmpty()) stateDescription = state
            role = Role.Button
        },
    ) {
        Box {
            Icon(painterResource(R.drawable.ic_tune), contentDescription = null, modifier = Modifier.size(18.dp))
            if (missing) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 0.dp)
                        .size(7.dp)
                        .background(MaterialTheme.colorScheme.error, CircleShape),
                )
            }
        }
        if (set > 0) Text(set.toString(), style = MaterialTheme.typography.labelLarge)
    }
}

/** A small tonal pill in the composer's row of actions, read only as [modifier]'s semantics say. */
@Composable
private fun ComposerChip(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    ) {
        Row(
            Modifier
                .heightIn(min = 32.dp)
                .padding(horizontal = 12.dp)
                .clearAndSetSemantics {},
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}
