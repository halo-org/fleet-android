package org.halo.fleet.ui.form

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.halo.fleet.R
import org.halo.fleet.api.failureMessage
import org.halo.fleet.form.WorkspaceDraft
import org.halo.fleet.form.FormRead
import org.halo.fleet.providers.WorkspaceList
import org.halo.fleet.providers.WorkspaceOption
import org.halo.fleet.roles.string

/** Choose a backend first, then review its configuration before applying it. */
@Composable
fun WorkspaceEditor(draft: WorkspaceDraft, list: WorkspaceList, current: JsonObject?, role: Boolean, onClose: () -> Unit, onApply: (JsonObject?) -> Unit) {
    var options by remember { mutableStateOf<List<WorkspaceOption>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(list) {
        options = try {
            list()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = failureMessage(e)
            emptyList()
        }
    }
    val title = stringResource(if (role) R.string.workspace_editor else R.string.provider_workspace)
    FocusedPage(title, onBack = onClose) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp)) {
            failure?.let { Text(stringResource(R.string.workspace_list_failed, it), color = MaterialTheme.colorScheme.error) }
            val available = options
            if (available == null) {
                Text(stringResource(R.string.loading))
            } else {
                val count = available.size + if (role) 2 else 1
                available.forEachIndexed { index, option ->
                    SummaryRow(option.name, option.extensions.string("fleet.description"), index, count, onClick = {
                        draft.start(option, current?.takeIf { it.string("name") == option.name }, role)
                    })
                }
                val custom = current?.string("name")?.takeIf { name -> available.none { it.name == name } }
                SummaryRow(stringResource(R.string.workspace_other), custom, available.size, count, onClick = {
                    draft.start(null, current?.takeIf { custom != null }, role)
                })
                if (role) SummaryRow(stringResource(R.string.workspace_clear), null, count - 1, count, onClick = { onApply(null) })
            }
        }
    }
    draft.form?.let { form ->
        val name = draft.name
        FocusedPage(
            title = name ?: stringResource(R.string.workspace_other),
            onBack = draft::close,
            actions = {
                Button(onClick = {
                    val result = form.read() as? FormRead.Values ?: return@Button
                    draft.close()
                    onApply(if (name == null) result.values else JsonObject(result.values + ("name" to JsonPrimitive(name))))
                }) { Text(stringResource(R.string.done)) }
            },
        ) { padding ->
            FieldSettingRows(form, Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp))
        }
    }
}
