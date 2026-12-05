package org.halo.fleet.ui.skills

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import org.halo.fleet.R
import org.halo.fleet.ui.DeleteButton
import java.text.NumberFormat

/** A file's size in decimal units, as Fleet Web gives it: “912 bytes”, “1.2 kB” or “3.4 MB”. */
@Composable
fun fileSize(bytes: Long): String {
    val decimal = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
    return when {
        bytes < 1000 -> pluralStringResource(R.plurals.file_size_bytes, bytes.toInt(), bytes.toInt())
        bytes < 1_000_000 -> stringResource(R.string.file_size_kilobytes, decimal.format(bytes / 1000.0))
        else -> stringResource(R.string.file_size_megabytes, decimal.format(bytes / 1_000_000.0))
    }
}

/** What a write came to, in the error color, announced as it appears. */
@Composable
fun AlertLine(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Assertive },
    )
}

/** How an action is going, announced politely. */
@Composable
fun StatusLine(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** A page's destructive action, last and quiet. */
@Composable
fun QuietDeleteButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = modifier.padding(top = 24.dp),
    ) {
        Text(text)
    }
}

/** Confirms deleting [title], saying what goes with it in [text]. [label] reads “Delete file” or “Delete skill”. */
@Composable
fun DeletionDialog(title: String, text: String, label: String, deletion: Deletion, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = deletion::dismiss,
        properties = DialogProperties(dismissOnBackPress = !deletion.deleting, dismissOnClickOutside = !deletion.deleting),
        title = { Text(stringResource(R.string.delete_skill_title, title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(text)
                deletion.message?.let { AlertLine(it) }
            }
        },
        confirmButton = {
            val shown = when {
                deletion.deleting -> stringResource(R.string.deleting)
                deletion.operation != null -> stringResource(R.string.retry_delete)
                else -> label
            }
            DeleteButton(shown, onDelete, enabled = !deletion.deleting)
        },
        dismissButton = {
            TextButton(onClick = deletion::dismiss, enabled = !deletion.deleting) { Text(stringResource(R.string.cancel)) }
        },
    )
}
