package org.halo.fleet.ui.skills

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import org.halo.fleet.R
import org.halo.fleet.ui.FocusWithKeyboard
import org.halo.fleet.ui.conversation.MarkdownBlocks
import org.halo.fleet.ui.form.FocusedPage
import org.halo.fleet.ui.form.PreviewRow
import org.halo.fleet.ui.form.TextValueDialog
import org.halo.fleet.ui.roles.PageLoad
import org.halo.fleet.ui.roles.PageStatus
import org.halo.fleet.ui.roles.RoleContentWidth
import org.halo.fleet.ui.roles.RoleScaffold
import org.halo.fleet.ui.roles.SectionHeading
import org.halo.fleet.ui.scrollableDialog
import org.halo.fleet.ui.trace.monospace

/** What a skill's page does, for its owner to carry out. */
class SkillPageActions(
    val onBack: () -> Unit,
    val onEdit: () -> Unit,
    val onOpenFile: (String) -> Unit,
    val onPickUploads: () -> Unit,
    val onUpload: () -> Unit,
    val onStopUpload: () -> Unit,
    val onNewFile: () -> Unit,
    val onCreateFile: () -> Unit,
    val onStopNewFile: () -> Unit,
    val onAskDelete: () -> Unit,
    val onDelete: () -> Unit,
    val onRetry: () -> Unit,
)

/**
 * A skill's page: its description, a preview of the instructions in its
 * `SKILL.md`, which opens them in full, its other files with their sizes,
 * **Upload files** and **New file**, and **Delete skill** last. **Edit**
 * in the top app bar opens its `SKILL.md`.
 */
@Composable
fun SkillPageScreen(
    name: String,
    state: PageLoad<SkillPage>,
    alert: String?,
    upload: UploadForm?,
    newFile: NewFileForm?,
    deletion: Deletion,
    actions: SkillPageActions,
    modifier: Modifier = Modifier,
    readerOpen: Boolean = false,
) {
    val page = (state as? PageLoad.Loaded)?.value
    var reading by rememberSaveable { mutableStateOf(readerOpen) }
    RoleScaffold(
        title = name,
        onBack = actions.onBack,
        modifier = modifier,
        actions = {
            if (page != null) {
                IconButton(onClick = actions.onEdit) {
                    Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.edit_skill_file))
                }
            }
        },
    ) { padding ->
        if (page == null) {
            val failed = if ((state as? PageLoad.Failed)?.missing == true) R.string.skill_missing else R.string.skill_load_failed
            PageStatus(state, stringResource(failed), actions.onRetry, Modifier.padding(padding))
            return@RoleScaffold
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = RoleContentWidth).fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = padding.calculateTopPadding(),
                    bottom = padding.calculateBottomPadding() + 32.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                item(key = "header", contentType = "header") { Header(page.skill.description, alert) }
                item(key = "instructions:heading", contentType = "heading") { SectionHeading(stringResource(R.string.skill_instructions)) }
                item(key = "instructions", contentType = "preview") {
                    if (page.instructions.isBlank()) {
                        PreviewRow(stringResource(R.string.skill_no_instructions), onClick = null, placeholder = true)
                    } else {
                        PreviewRow(page.preview, onClick = { reading = true })
                    }
                }
                item(key = "files:heading", contentType = "heading") { SectionHeading(stringResource(R.string.skill_files)) }
                if (page.files.isEmpty()) {
                    item(key = "files:empty", contentType = "preview") {
                        PreviewRow(stringResource(R.string.skill_no_files), onClick = null, placeholder = true)
                    }
                }
                itemsIndexed(page.files, key = { _, file -> "file:${file.path}" }, contentType = { _, _ -> "file" }) { index, file ->
                    FileRow(file.path, file.size, index, page.files.size) { actions.onOpenFile(file.path) }
                }
                item(key = "add", contentType = "add") { AddActions(actions) }
                item(key = "delete", contentType = "delete") {
                    QuietDeleteButton(stringResource(R.string.delete_skill), actions.onAskDelete)
                }
            }
        }
    }
    if (page != null && reading) InstructionsReader(page, onClose = { reading = false })
    upload?.let { UploadPage(it, actions) }
    newFile?.let { NewFileDialog(it, actions) }
    if (deletion.confirming) {
        DeletionDialog(
            title = name,
            text = stringResource(R.string.delete_skill_text),
            label = stringResource(R.string.delete_skill),
            deletion = deletion,
            onDelete = actions.onDelete,
        )
    }
}

@Composable
private fun Header(description: String, alert: String?) {
    Column(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (description.isNotEmpty()) {
            Text(description, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        alert?.let { AlertLine(it) }
    }
}

/** A file by its path, with its size at the end. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FileRow(path: String, size: Long, index: Int, count: Int, onClick: () -> Unit) {
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        trailingContent = { Text(fileSize(size), style = MaterialTheme.typography.bodyMedium) },
    ) {
        Text(path, style = MaterialTheme.typography.bodyLarge.monospace())
    }
}

@Composable
private fun AddActions(actions: SkillPageActions) {
    FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = actions.onPickUploads) {
            Icon(painterResource(R.drawable.ic_upload_file), contentDescription = null, Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.upload_files))
        }
        TextButton(onClick = actions.onNewFile) {
            Icon(painterResource(R.drawable.ic_note_add), contentDescription = null, Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.new_file))
        }
    }
}

/** The instructions in full, as Markdown in literal mode, as an agent reads them. */
@Composable
private fun InstructionsReader(page: SkillPage, onClose: () -> Unit) {
    FocusedPage(
        title = stringResource(R.string.skill_instructions),
        onBack = onClose,
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(page.blocks, key = { index, _ -> index }, contentType = { _, block -> block::class }) { _, block ->
                MarkdownBlocks(listOf(block))
            }
        }
    }
}

/**
 * The picked files, each with the path it is uploaded to, which opens a
 * dialog to change it, and **Upload** in the top app bar.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UploadPage(form: UploadForm, actions: SkillPageActions) {
    var editing by remember { mutableStateOf<UploadRow?>(null) }
    FocusedPage(
        title = stringResource(R.string.upload_files),
        onBack = actions.onStopUpload,
        actions = {
            Button(onClick = actions.onUpload, enabled = !form.busy, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.upload))
            }
        },
        bottomBar = { FormStatus(form.status, form.error) },
    ) { padding ->
        val rows = form.rows
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            itemsIndexed(rows, key = { _, row -> row.id }, contentType = { _, _ -> "file" }) { index, row ->
                val size = row.picked.size.takeIf { it >= 0 }?.let { fileSize(it) }
                SegmentedListItem(
                    onClick = { editing = row },
                    enabled = !form.busy,
                    shapes = ListItemDefaults.segmentedShapes(index, rows.size),
                    supportingContent = {
                        Text(listOfNotNull(row.picked.name, size).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                ) {
                    Text(row.path.ifBlank { stringResource(R.string.not_set) }, style = MaterialTheme.typography.bodyLarge.monospace())
                }
            }
        }
    }
    editing?.let { row ->
        TextValueDialog(
            title = stringResource(R.string.file_path),
            value = row.path,
            onConfirm = { row.path = it },
            onDismiss = { editing = null },
            help = row.picked.name,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        )
    }
}

/** How a form's action is going, or why it failed, kept in view above the keyboard. */
@Composable
private fun FormStatus(status: String?, error: String?) {
    if (status == null && error == null) return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .navigationBarsPadding()
                .imePadding()
                .heightIn(max = 144.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            status?.let { StatusLine(it) }
            error?.let { AlertLine(it) }
        }
    }
}

/** A path for a new, empty file, which then opens in its editor. */
@Composable
private fun NewFileDialog(form: NewFileForm, actions: SkillPageActions) {
    val focus = remember { FocusRequester() }
    AlertDialog(
        modifier = Modifier.scrollableDialog(),
        onDismissRequest = actions.onStopNewFile,
        properties = DialogProperties(dismissOnBackPress = !form.busy, dismissOnClickOutside = !form.busy),
        title = { Text(stringResource(R.string.new_file)) },
        text = {
            FocusWithKeyboard(focus)
            OutlinedTextField(
                state = form.path,
                label = { Text(stringResource(R.string.file_path)) },
                placeholder = { Text(stringResource(R.string.file_path_example)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                readOnly = form.busy,
                isError = form.error != null,
                supportingText = form.error?.let { { AlertLine(it) } },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                onKeyboardAction = { actions.onCreateFile() },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = actions.onCreateFile, enabled = !form.busy) { Text(stringResource(R.string.create)) }
        },
        dismissButton = {
            TextButton(onClick = actions.onStopNewFile, enabled = !form.busy) { Text(stringResource(R.string.cancel)) }
        },
    )
}
