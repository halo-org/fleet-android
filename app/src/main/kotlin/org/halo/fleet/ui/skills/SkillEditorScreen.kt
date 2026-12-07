package org.halo.fleet.ui.skills

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.ui.EmptyState
import org.halo.fleet.ui.form.FocusedContentWidth
import org.halo.fleet.ui.roles.PageLoad
import org.halo.fleet.ui.roles.PageStatus
import org.halo.fleet.ui.trace.monospace
import org.halo.fleet.ui.AfterListToggle

/** What the file editor does, for its owner to carry out. */
class SkillEditorActions(
    val onSave: () -> Unit,
    val onReload: () -> Unit,
    val onDiscard: () -> Unit,
    val onRetry: () -> Unit,
)

/**
 * A skill's file as plain text over the whole window, with Save in the top
 * app bar, or a new skill's `SKILL.md` with its frontmatter to fill in.
 * Closing it or going back with unsaved changes asks before discarding
 * them. The text is kept through a conflict, to save again over the
 * skill's current version.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillEditorScreen(
    path: String,
    create: Boolean,
    state: PageLoad<SkillEditing?>,
    actions: SkillEditorActions,
    modifier: Modifier = Modifier,
) {
    val editing = (state as? PageLoad.Loaded)?.value
    var askingDiscard by rememberSaveable { mutableStateOf(false) }
    // Read through a derived state, so that typing recomposes only the field.
    val changed by remember(editing) { derivedStateOf { editing?.changed == true } }
    val close = { if (changed) askingDiscard = true else actions.onDiscard() }
    BackHandler(enabled = changed) { askingDiscard = true }
    val title = if (create) stringResource(R.string.new_skill) else stringResource(R.string.edit_skill_file_named, path)
    val background = MaterialTheme.colorScheme.surface
    Scaffold(
        modifier = modifier.fillMaxSize().semantics { paneTitle = title },
        containerColor = background,
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    AfterListToggle {
                        IconButton(onClick = close) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.cancel))
                        }
                    }
                },
                actions = { editing?.let { SaveButton(it, create, actions.onSave) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = background, scrolledContainerColor = background),
            )
        },
        bottomBar = { editing?.let { StatusBar(it, actions.onReload) } },
    ) { padding ->
        when {
            state !is PageLoad.Loaded -> {
                val failed = if ((state as? PageLoad.Failed)?.missing == true) R.string.file_missing else R.string.file_load_failed
                PageStatus(state, stringResource(failed), actions.onRetry, Modifier.padding(padding))
            }
            editing == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                EmptyState(R.drawable.ic_error, stringResource(R.string.file_not_text))
            }
            else -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = FocusedContentWidth).fillMaxSize().consumeWindowInsets(padding).imePadding()) {
                    if (create) {
                        Text(
                            stringResource(R.string.skill_template_help),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                    TextField(
                        state = editing.text,
                        readOnly = editing.edit.locked,
                        textStyle = MaterialTheme.typography.bodyMedium.monospace(),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 4.dp)
                            .semantics { contentDescription = path },
                    )
                }
            }
        }
    }
    if (askingDiscard) {
        AlertDialog(
            onDismissRequest = { askingDiscard = false },
            title = { Text(stringResource(R.string.discard_changes_title)) },
            text = { Text(stringResource(R.string.discard_file_text)) },
            confirmButton = {
                TextButton(onClick = {
                    askingDiscard = false
                    actions.onDiscard()
                }) { Text(stringResource(R.string.discard)) }
            },
            dismissButton = { TextButton(onClick = { askingDiscard = false }) { Text(stringResource(R.string.keep_editing)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SaveButton(editing: SkillEditing, create: Boolean, onSave: () -> Unit) {
    val edit = editing.edit
    val label = when {
        edit.saving -> R.string.saving
        edit.operation != null -> R.string.retry_save
        create -> R.string.create_skill
        else -> R.string.save
    }
    Button(
        onClick = onSave,
        enabled = !edit.conflict && !edit.saving,
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.padding(end = 8.dp),
    ) {
        Text(stringResource(label))
    }
}

/** What the last save or reload came to, kept in view above the keyboard, with **Load current version** during a conflict. */
@Composable
private fun StatusBar(editing: SkillEditing, onReload: () -> Unit) {
    val message = editing.message ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Assertive },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
            if (editing.edit.conflict) {
                TextButton(onClick = onReload, enabled = !editing.edit.saving) { Text(stringResource(R.string.load_current_version)) }
            }
        }
    }
}
