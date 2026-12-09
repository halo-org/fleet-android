package org.halo.fleet.ui.newagent

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.form.FieldForm
import org.halo.fleet.sync.RoleSummary
import org.halo.fleet.ui.form.FieldSettingRows
import org.halo.fleet.ui.back.WindowPages
import org.halo.fleet.ui.back.rememberWindowPageHost
import org.halo.fleet.ui.back.revealedBy
import org.halo.fleet.ui.sheetCatchPoint

/**
 * The role's parameters as settings rows, each opening its editor: a sheet
 * on phones and a dialog on larger screens. What is set stays set when it
 * closes, for the next send.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptionsSheet(role: RoleSummary, form: FieldForm, wide: Boolean, onDismiss: () -> Unit) {
    val title = stringResource(R.string.new_agent_options_for, role.label)
    // The pages its rows open reveal it, rather than the screen under it, as back takes them away.
    val pages = rememberWindowPageHost()
    if (wide) {
        BasicAlertDialog(onDismissRequest = onDismiss, modifier = Modifier.semantics { paneTitle = title }.revealedBy(pages)) {
            WindowPages(pages) {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.heightIn(max = 640.dp),
                ) {
                    Column {
                        Row(Modifier.padding(start = 24.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            OptionsTitle(role, Modifier.weight(1f))
                            IconButton(onClick = onDismiss) {
                                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close_options))
                            }
                        }
                        OptionRows(form, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp))
                    }
                }
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            modifier = Modifier.semantics { paneTitle = title }.revealedBy(pages),
        ) {
            WindowPages(pages) {
                OptionsTitle(role, Modifier.padding(horizontal = 24.dp))
                OptionRows(form, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp))
            }
        }
    }
}

@Composable
private fun OptionsTitle(role: RoleSummary, modifier: Modifier) {
    Column(modifier) {
        Text(
            stringResource(R.string.new_agent_options),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            role.label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun OptionRows(form: FieldForm, modifier: Modifier) {
    val scroll = rememberScrollState()
    FieldSettingRows(
        form,
        modifier.fillMaxWidth().sheetCatchPoint(scroll).verticalScroll(scroll),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}
