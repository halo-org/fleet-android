@file:OptIn(ExperimentalMaterial3Api::class)

package org.halo.fleet.nativelab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.halo.fleet.ui.theme.FleetTheme

class NativeLabActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { FleetTheme { NativeLab() } }
    }
}

private enum class Panel { Settings, Queues, Create }

@Composable
fun NativeLab() {
    var agents by rememberSaveable { mutableStateOf<List<Agent>>(sample().toList()) }
    var compact by rememberSaveable { mutableStateOf(false) }
    var statusLine by rememberSaveable { mutableStateOf(false) }
    var settled by rememberSaveable { mutableStateOf(false) }
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    var selected by rememberSaveable { mutableStateOf<Agent?>(null) }
    val inbox = remember(agents) { Inbox(agents) }
    val scroll = rememberLazyListState()
    val open: (Agent) -> Unit = { selected = it }
    val dismiss = { panel = null }
    val showSettled = { panel = null; settled = true }

    BackHandler(enabled = settled) { settled = false }
    AnimatedContent(settled, label = "Settled") { archive ->
        if (archive) {
            Settled(inbox.settled, open) { settled = false }
        } else {
            InboxScreen(
                inbox, scroll, compact, statusLine,
                settings = { panel = Panel.Settings },
                queues = { if (inbox.noQueues) showSettled() else panel = Panel.Queues },
                create = { panel = Panel.Create },
                open = open,
            )
        }
    }
    when (panel) {
        Panel.Settings -> LabSheet(dismiss) {
            fun load(rows: List<Agent>) {
                agents = rows.toList()
                scroll.requestScrollToItem(0)
                dismiss()
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(end = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Heading("Layout")
                    TextButton(onClick = dismiss) { Text("Done") }
                }
                Option("Compact pins", compact) { compact = it }
                Option("Separate status line", statusLine) { statusLine = it }
                Heading("Sample data", Modifier.padding(top = 12.dp))
                Action("Long list") { load(sample(long = true)) }
                Action("Clear Ready") { load(agents.map { if (it.needsAttention) it.settle() else it }) }
                Action("Only a working pin") { load(sample().filter { it.pin == 1 || it.status == Status.Settled }) }
                Action("Empty both queues") {
                    load(agents.map { if (it.status == Status.Working || it.status == Status.Snoozed) it.settle() else it })
                }
                Action("Reset sample") { load(sample()) }
            }
        }
        Panel.Queues -> QueueSheet(inbox, open, showSettled, dismiss)
        Panel.Create -> NewAgent(dismiss) { title ->
            val next = Agent(agents.maxOf { it.id } + 1, title, "Assistant", 0, Status.Working)
            agents = listOf(next) + agents
            panel = Panel.Queues
        }
        null -> Unit
    }
    selected?.let { agent ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(agent.title) },
            text = { Text("${agent.status} · ${agent.role} · ${agent.time}") },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("Close") } },
            confirmButton = {
                TextButton(onClick = {
                    agents = listOf(agent.advance()) + (agents - agent)
                    selected = null
                    if (panel == Panel.Queues) dismiss()
                    if (agent.status != Status.Ready) scroll.requestScrollToItem(0)
                }) { Text(agent.status.action) }
            },
        )
    }
}

@Composable
private fun Option(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = change)
            .padding(horizontal = 24.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun Action(label: String, click: () -> Unit) {
    Text(label, Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = click).padding(horizontal = 24.dp, vertical = 16.dp))
}

@Composable
private fun Settled(agents: List<Agent>, open: (Agent) -> Unit, back: () -> Unit) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Settled") },
            navigationIcon = {
                IconButton(onClick = back) { Icon(painterResource(R.drawable.ic_arrow_back), "Back to inbox") }
            },
        )
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            items(agents, key = { it.id }, contentType = { "agent" }) { AgentRow(it, open) }
            if (agents.isEmpty()) item("empty", "empty") { Text("No settled agents", Modifier.padding(24.dp)) }
        }
    }
}

@Composable
private fun NewAgent(dismiss: () -> Unit, start: (String) -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("New agent") },
        text = {
            OutlinedTextField(
                value = title, onValueChange = { title = it.take(100) }, singleLine = true,
                label = { Text("Sample task") },
            )
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = { start(title.trim()) }, enabled = title.isNotBlank()) { Text("Start") } },
    )
}
