package org.halo.fleet.ui.trace

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.halo.fleet.R
import org.halo.fleet.sync.Event
import org.halo.fleet.ui.conversation.CopyButton

/** A row's events exactly as Fleet sent them, as selectable JSON over the whole window. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RawEventsDialog(events: List<Event>, onClose: () -> Unit) {
    val title = stringResource(R.string.trace_events, events.joinToString(", ") { it.cursor })
    // Events can be large, so their JSON is written off the main thread.
    val json by produceState<String?>(null, events) { value = withContext(Dispatchers.Default) { rawEventsJson(events) } }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.close_event))
                        }
                    },
                    actions = {
                        json?.let { text -> CopyButton({ text }, stringResource(R.string.trace_copy_events), iconSize = 24.dp) }
                    },
                )
            },
        ) { padding ->
            SelectionContainer(
                Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
            ) {
                Text(
                    json.orEmpty(),
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodySmall.monospace(),
                )
            }
        }
    }
}
