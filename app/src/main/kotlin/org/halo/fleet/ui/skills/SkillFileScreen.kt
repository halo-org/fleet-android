package org.halo.fleet.ui.skills

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.skills.SKILL_FILE
import org.halo.fleet.ui.roles.PageLoad
import org.halo.fleet.ui.roles.PageStatus
import org.halo.fleet.ui.roles.RoleContentWidth
import org.halo.fleet.ui.roles.RoleScaffold
import org.halo.fleet.ui.trace.monospace

/**
 * A file of a skill: UTF-8 as text, images as images, and other files by
 * their size alone. A text file has **Edit** in the top app bar, and any
 * file but `SKILL.md` has **Delete file** last.
 */
@Composable
fun SkillFileScreen(
    name: String,
    path: String,
    state: PageLoad<FileView>,
    alert: String?,
    deletion: Deletion,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onAskDelete: () -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = (state as? PageLoad.Loaded)?.value
    val editable = view is FileView.Text || (view is FileView.Other && view.empty)
    RoleScaffold(
        title = path,
        subtitle = view?.let { fileSize(it.size.toLong()) },
        subtitleCode = false,
        onBack = onBack,
        modifier = modifier,
        actions = {
            if (editable) {
                IconButton(onClick = onEdit) {
                    Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.edit_skill_file))
                }
            }
        },
    ) { padding ->
        if (view == null) {
            val failed = if ((state as? PageLoad.Failed)?.missing == true) R.string.file_missing else R.string.file_load_failed
            PageStatus(state, stringResource(failed), onRetry, Modifier.padding(padding))
            return@RoleScaffold
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = RoleContentWidth).fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 32.dp,
                ),
            ) {
                alert?.let { item(key = "alert", contentType = "alert") { AlertLine(it, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 16.dp)) } }
                content(view, path)
                if (path != SKILL_FILE) {
                    item(key = "delete", contentType = "delete") { QuietDeleteButton(stringResource(R.string.delete_file), onAskDelete) }
                }
            }
        }
    }
    if (deletion.confirming) {
        DeletionDialog(
            title = path,
            text = stringResource(R.string.delete_file_text, name),
            label = stringResource(R.string.delete_file),
            deletion = deletion,
            onDelete = onDelete,
        )
    }
}

/** Text in chunks of lines on a card, laid out as they scroll into view, or the image, or why there is neither. */
private fun LazyListScope.content(view: FileView, path: String) {
    when (view) {
        is FileView.Text -> itemsIndexed(view.chunks, key = { index, _ -> "text:$index" }, contentType = { _, _ -> "text" }) { index, chunk ->
            val last = view.chunks.lastIndex
            val shape = RoundedCornerShape(
                topStart = if (index == 0) CORNER else 0.dp,
                topEnd = if (index == 0) CORNER else 0.dp,
                bottomStart = if (index == last) CORNER else 0.dp,
                bottomEnd = if (index == last) CORNER else 0.dp,
            )
            Surface(shape = shape, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                SelectionContainer {
                    Text(
                        chunk,
                        style = MaterialTheme.typography.bodyMedium.monospace(),
                        modifier = Modifier.padding(
                            start = 16.dp,
                            end = 16.dp,
                            top = if (index == 0) 16.dp else 0.dp,
                            bottom = if (index == last) 16.dp else 0.dp,
                        ),
                    )
                }
            }
        }
        is FileView.Image -> item(key = "image", contentType = "image") {
            val bitmap = view.bitmap
            if (bitmap == null) {
                Note(stringResource(R.string.file_not_shown))
            } else {
                Image(
                    bitmap,
                    contentDescription = path,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.clip(RoundedCornerShape(CORNER)),
                )
            }
        }
        is FileView.Other -> item(key = "note", contentType = "note") {
            Note(stringResource(if (view.empty) R.string.file_empty else R.string.file_not_shown))
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
    )
}

private val CORNER = 16.dp
