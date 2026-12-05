package org.halo.fleet.ui.newagent

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.halo.fleet.R
import org.halo.fleet.sync.RoleSummary
import org.halo.fleet.ui.form.FieldList

/**
 * The new-agent page, following [viewModel]. [composer] goes below the role
 * and its parameters, and [roleFocus] focuses the role button.
 */
@Composable
fun NewAgentPane(
    viewModel: NewAgentViewModel,
    roleFocus: FocusRequester = remember { FocusRequester() },
    composer: @Composable () -> Unit = {},
) {
    val list by viewModel.roleList.collectAsStateWithLifecycle()
    NewAgentContent(
        page = viewModel.page(list),
        onChoose = viewModel::choose,
        onRetry = viewModel::retry,
        roleFocus = roleFocus,
        composer = composer,
    )
}

/**
 * The chosen role, its parameters and the composer. On phones the role and
 * parameters scroll above the composer. On wider panes they sit together in
 * the middle.
 */
@Composable
fun NewAgentContent(
    page: NewAgentPage,
    onChoose: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    roleFocus: FocusRequester = remember { FocusRequester() },
    composer: @Composable () -> Unit = {},
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // Closing the chooser returns keyboard focus to the role button, once the chooser's window has gone.
    var refocus by remember { mutableStateOf(false) }
    if (refocus) {
        LaunchedEffect(Unit) {
            withFrameNanos {}
            runCatching { roleFocus.requestFocus() }
            refocus = false
        }
    }
    BoxWithConstraints(modifier.fillMaxSize().imePadding()) {
        val wide = maxWidth >= WideMinWidth
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Short content sits in the middle of the space above the composer.
            BoxWithConstraints(Modifier.weight(1f, fill = !wide).widthIn(max = MaxContentWidth)) {
                val viewport = if (wide) 0.dp else maxHeight
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .fillMaxWidth()
                        .heightIn(min = viewport)
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PageBody(page, roleFocus, onOpenPicker = { picking = true }, onRetry = onRetry)
                }
            }
            Box(Modifier.widthIn(max = MaxContentWidth).fillMaxWidth()) { composer() }
        }
        if (picking && page is NewAgentPage.Ready) {
            RolePicker(
                roles = page.offered,
                selected = page.role.name,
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
    }
}

private val WideMinWidth = 600.dp
private val MaxContentWidth = 640.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PageBody(page: NewAgentPage, roleFocus: FocusRequester, onOpenPicker: () -> Unit, onRetry: () -> Unit) {
    when (page) {
        NewAgentPage.Loading -> {
            LoadingIndicator()
            Spacer(Modifier.height(12.dp))
            Notice(stringResource(R.string.roles_loading))
        }
        NewAgentPage.Failed -> {
            Notice(stringResource(R.string.roles_failed))
            TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
        NewAgentPage.NoRoles -> Notice(stringResource(R.string.roles_none))
        is NewAgentPage.Ready -> {
            RoleButton(page.role, onOpenPicker, Modifier.focusRequester(roleFocus))
            FieldList(page.form, Modifier.fillMaxWidth().padding(top = 24.dp), color = MaterialTheme.colorScheme.surfaceContainer)
        }
    }
}

@Composable
private fun Notice(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

/**
 * The chosen role's title, large, with a tonal chevron that says it can be
 * changed, and its description below. The whole of it opens the role chooser.
 */
@Composable
private fun RoleButton(role: RoleSummary, onClick: () -> Unit, modifier: Modifier) {
    val label = stringResource(R.string.change_role, role.label)
    Column(
        modifier
            .clip(MaterialTheme.shapes.extraLarge)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = label
                this.role = Role.Button
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                role.label,
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f, fill = false),
            )
            Box(
                Modifier
                    .size(32.dp)
                    .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_expand_more),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        role.description?.ifEmpty { null }?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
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
