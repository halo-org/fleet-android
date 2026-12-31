package org.halo.fleet.stash

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import org.halo.fleet.R
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.ui.AgentNavigation
import org.halo.fleet.ui.AgentScreenContent
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.WithComposer
import org.halo.fleet.ui.actions.statusMenu
import org.halo.fleet.ui.agents.LocalAgentMarker
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.composer.ComposerBar
import org.halo.fleet.ui.composer.composerAction
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.queue.QueueSheet
import org.halo.fleet.ui.queue.QueuedMessage
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.trace.TraceState

/** Launch directly with adb. Back from the list resets the example. */
class StashActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FleetTheme {
                Surface(Modifier.fillMaxSize()) {
                    var selected by remember { mutableStateOf<Layout?>(null) }
                    var idle by remember { mutableStateOf(false) }
                    var queued by remember { mutableStateOf(true) }
                    var typing by remember { mutableStateOf(true) }
                    val layout = selected
                    if (layout == null) {
                        Column(
                            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Stashed messages", style = MaterialTheme.typography.headlineMedium)
                            Text("Text-only demo. Nothing is sent or saved. Back out of the agent list to reset.")
                            SampleOption("Start idle", idle) { idle = it }
                            if (!idle) SampleOption("Include queued message", queued) { queued = it }
                            SampleOption("Include draft", typing) { typing = it }
                            Layout.entries.forEach {
                                FilledTonalButton({ selected = it }, Modifier.fillMaxWidth()) { Text(it.label) }
                            }
                        }
                    } else {
                        BackHandler { selected = null }
                        StashDemo(layout, remember { examples(idle, typing, queued) })
                    }
                }
            }
        }
    }
}

@Composable
private fun SampleOption(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.toggleable(checked, role = Role.Switch, onValueChange = change).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
internal fun StashDemo(layout: Layout, samples: Map<String, SampleChat>, startOnList: Boolean = false) {
    val stack = remember {
        NavBackStack<Destination>(Destination.AgentList).apply { if (!startOnList) add(Destination.Agent("1")) }
    }
    val clock = LocalClock.current
    val now = remember { clock.millis() }
    val agents = samples.values.mapIndexed { i, sample ->
        RootSummary(
            id = sample.id, title = sample.title, role = "assistant", version = "1",
            inbox = if (sample.busy) Inbox.BUSY else Inbox.PENDING,
            since = now - listOf(2, 8, 42, 60, 180)[i] * 60_000L, position = sample.id,
            pinned = if (i == 0) 1 else null,
        )
    }
    val list = remember(agents) {
        AgentListState(AgentList().apply { page(agents) }.snapshot, complete = true, status = SubscriptionStatus.Live)
    }
    val roles = mapOf("assistant" to "Assistant")
    var section by remember { mutableStateOf(Section.Ready) }
    CompositionLocalProvider(LocalAgentMarker provides { id -> StashMarker(samples.getValue(id).stash.size) }) {
        AgentNavigation(
            backStack = stack, list = list, roleTitles = roles,
            connection = ConnectionState(Connectivity.Stage.Live, null), section = section,
            onChooseSection = { section = it }, onLoadSettled = {}, onRetryConnection = {},
            agentScreen = { agent, chrome ->
                val sample = samples.getValue(agent.id)
                val images = remember { BlobImages(fetch = { error("No media") }) }
                AgentScreenContent(
                    sample.chat, remember { TraceState() }, agent.id, list.agents, roles, chrome,
                    onShowTrace = {}, menu = statusMenu(list.agents[agent.id], null),
                ) {
                    WithComposer(true, composer = { DemoComposer(sample, layout, images) }) {
                        ConversationBody(sample.chat, images, false, {}, {}, {})
                    }
                }
            },
        )
    }
}

@Composable
private fun DemoComposer(sample: SampleChat, layout: Layout, images: BlobImages) {
    var showing by remember(sample) { mutableStateOf(false) }
    var queueOpen by remember(sample) { mutableStateOf(false) }
    var expanded by remember(sample) { mutableStateOf<String?>(null) }
    var editing by remember(sample) { mutableStateOf<QueuedMessage?>(null) }
    val density = LocalDensity.current
    val usableHeight = LocalWindowInfo.current.containerSize.height - WindowInsets.ime.getBottom(density)
    val inline = layout == Layout.Peek && with(density) { usableHeight.toDp() >= 560.dp }
    val hasDraft = sample.draft.text.text.isNotBlank()
    val wide = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() >= 600.dp }
    val dismiss = { showing = false }
    val stashDraft = {
        sample.stashDraft()
        dismiss()
    }
    val open = { showing = true }
    val openQueue = { id: String -> expanded = id; queueOpen = true }
    val count = sample.stash.size
    // A single queued message fits beside the tab. Longer queues keep the usual scrollable stack.
    val besideTab = if (layout == Layout.Tab && count > 0) sample.queue.singleOrNull() else null
    val panel = @Composable {
        StashList(sample, inline, onEdit = { editing = it }, onClose = dismiss)
    }
    BackHandler(inline && showing, dismiss)
    ComposerBar(
        draft = sample.draft, placeholder = "Send a message…",
        action = composerAction(sample.draft.text.text, false, true, sample.busy, false, false),
        enabled = true, sending = false, role = "Assistant", queued = if (besideTab == null) sample.queue else emptyList(),
        messages = sample.messages, images = images,
        onSend = { mode, _ -> sample.send(mode) },
        onInterrupt = { sample.messages.show("Interrupt isn’t part of this demo.") },
        onAttach = { sample.messages.show("Text only in this demo.") }, onRemove = {}, onRetry = {},
        onOpenQueued = openQueue,
        belowQueue = {
            if (count > 0) when (layout) {
                Layout.Row, Layout.Peek -> StashRow(
                    sample.stash, inline, showing, sample.queue.isNotEmpty(), onToggle = { showing = !showing }, panel,
                )
                Layout.Badge -> Unit
                Layout.Rule -> LeadingCount(count, open)
                Layout.Pill -> StashPill(count, open)
                Layout.Header -> StashHeader(count, open, if (hasDraft) stashDraft else null)
                Layout.Tab -> StashTab(count, open, besideTab, openQueue)
                Layout.Divider -> CenteredCount(count, open)
            }
        },
        beforeDelivery = {
            when {
                layout == Layout.Badge && count > 0 -> StashBadge(count, open)
                !hasDraft || (layout == Layout.Header && count > 0) -> Unit
                layout == Layout.Row || layout == Layout.Badge || layout == Layout.Peek -> StashButton(stashDraft)
                else -> DraftAction(stashDraft)
            }
        },
    )
    if (showing && !inline) {
        StashSheet(wide, dismiss, if (hasDraft) stashDraft else null, panel)
    }
    if (queueOpen && sample.queue.isNotEmpty()) {
        QueueSheet(
            sample.queue, true, expanded, wide, sample.messages,
            onExpand = { expanded = it }, onEdit = { editing = it },
            onRemove = { id ->
                sample.queue = sample.queue.filterNot { it.id == id }
                if (sample.queue.isEmpty()) queueOpen = false
            },
            onMove = { id, before ->
                val item = sample.queue.first { it.id == id }
                sample.queue = (sample.queue - item).toMutableList().apply {
                    add(if (before == null) size else indexOfFirst { it.id == before }, item)
                }
            },
            onDismiss = { queueOpen = false },
            extraAction = { item -> StashButton { sample.stashQueued(item); queueOpen = false; dismiss() } },
        )
    }
    editing?.let { item ->
        EditDialog(item, item in sample.stash, { sample.edit(item, it) }, { editing = null })
    }
}

@Composable
internal fun StashButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(painterResource(R.drawable.ic_stash), null, Modifier.size(18.dp))
        Text("Stash", Modifier.padding(start = 6.dp), maxLines = 1)
    }
}
