package org.halo.fleet.stash

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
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
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.ConversationBody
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
                    var showClock by remember { mutableStateOf(false) }
                    var scene by remember { mutableStateOf<Scene?>(null) }
                    var failFirst by remember { mutableStateOf(false) }
                    var idle by remember { mutableStateOf(false) }
                    var emptyQueue by remember { mutableStateOf(false) }
                    val start = scene
                    if (start != null) {
                        BackHandler { scene = null }
                        val scope = rememberCoroutineScope()
                        val flows = remember {
                            examples(idle, typing = start != Scene.First).mapValues { (_, chat) ->
                                if (emptyQueue) chat.queue = emptyList()
                                StashFlow(chat, scope, start, failFirst, showClock)
                            }
                        }
                        val context = LocalContext.current
                        StashDemo(flows, remember { fixtureImages(context) })
                    } else {
                        Column(
                            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Text("Stashed messages", style = MaterialTheme.typography.headlineMedium)
                            Text("Offline demo. Nothing leaves this screen. Back out of the agent list to reset.")
                            DemoSwitch("Show queue button", showClock) { showClock = it }
                            DemoSwitch("Start idle", idle) { idle = it }
                            DemoSwitch("Start without a queue", idle || emptyQueue, enabled = !idle) { emptyQueue = it }
                            DemoSwitch("Fail each kind of write once", failFirst) { failFirst = it }
                            Button({ scene = Scene.Mixed }, Modifier.fillMaxWidth()) { Text(Scene.Mixed.label) }
                            Scene.entries.filterNot { it == Scene.Mixed }.forEach {
                                FilledTonalButton({ scene = it }, Modifier.fillMaxWidth()) { Text(it.label) }
                            }
                            Text("Try Attach media for sample uploads. Hold Send for delivery options.")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DemoSwitch(label: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Switch, onValueChange = change), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, null, enabled = enabled)
    }
}

@Composable
internal fun StashDemo(flows: Map<String, StashFlow>, images: BlobImages, startOnList: Boolean = false) {
    DisposableEffect(images) { onDispose { images.play(null) } }
    val stack = remember {
        NavBackStack<Destination>(Destination.AgentList).apply { if (!startOnList) add(Destination.Agent("1")) }
    }
    val clock = LocalClock.current
    val now = remember { clock.millis() }
    val agents = flows.values.mapIndexed { i, flow ->
        val sample = flow.sample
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
    val roles = mapOf("assistant" to flows.getValue("1").scene.role)
    var section by remember { mutableStateOf(Section.Ready) }
    AgentNavigation(
        backStack = stack, list = list, roleTitles = roles,
        connection = ConnectionState(Connectivity.Stage.Live, null), section = section,
        onChooseSection = { section = it }, onLoadSettled = {}, onRetryConnection = {},
        agentScreen = { agent, chrome ->
            val flow = flows.getValue(agent.id)
            val sample = flow.sample
            AgentScreenContent(
                sample.chat, remember { TraceState() }, agent.id, list.agents, roles, chrome,
                onShowTrace = {}, menu = statusMenu(list.agents[agent.id], null),
            ) {
                WithComposer(true, composer = { FlowComposer(flow, images) }) {
                    val results = remember(sample) {
                        DemoResults { sample.messages.show("Saving files isn’t available in this demo.") }
                    }
                    CompositionLocalProvider(LocalActivityResultRegistryOwner provides results) {
                        ConversationBody(sample.chat, images, false, {}, {}, {})
                    }
                }
            }
        },
    )
}
