package org.halo.fleet.homelab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.text.font.FontWeight.Companion.Medium
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

class HomeLabActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            Gallery { dark ->
                val bars = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                enableEdgeToEdge(bars, bars)
            }
        }
    }
}

enum class Section(val icon: Int) {
    Ready(R.drawable.ic_inbox), Working(R.drawable.ic_autorenew),
    Snoozed(R.drawable.ic_snooze), Settled(R.drawable.ic_archive),
}

data class Agent(val name: String, val role: String, val time: String, val exchange: Pair<String, String>? = null)

val pip = Agent("Pip", "Coordinator", "12m", "Check the launch plan against the calendar." to "I’ll start with the milestone dates.")
val inky = Agent("Inky", "Illustrator", "5m", "Try a warmer sky for the poster." to "I have a peach version and a gold one. Which should I refine?")
val tasks = listOf(
    Agent("Review offline sync", "Android developer", "2m", "Check the retry path." to "The offline tests pass. There’s one reconnect case worth a look."),
    Agent("Polish the app icon", "Designer", "18m", "How does it look at small sizes?" to "The solid mark reads better at 24 dp. I’d keep the gradient for larger sizes."),
    Agent("Draft release notes", "Writer", "1h", "Lead with the new player." to "The draft opens with inline playback, then covers fixes and known issues."),
)
private val working = listOf(Agent("Measure startup time", "Android developer", "8m"), Agent("Check contrast", "Designer", "24m"))
private val snoozed = Agent("Follow up on translations", "Writer", "in 3h")
private val settled = Agent("Clean up old builds", "Developer", "1d")

// Newest moves first. The two pins are fixtures, never part of these buckets.
data class Inbox(val done: List<String> = emptyList(), val later: List<String> = emptyList()) {
    val ready = tasks.filterNot { it.name in done || it.name in later }
    private fun moved(names: List<String>, time: String) = names.map { name -> tasks.first { it.name == name }.copy(time = time) }
    fun rows(section: Section) = when (section) {
        Section.Ready -> ready
        Section.Working -> working
        Section.Snoozed -> moved(later, "in 1h") + snoozed
        Section.Settled -> moved(done, "now") + settled
    }
}

enum class Design(val title: String, val paper: Color, val ink: Color, val muted: Color, val accent: Color, val panel: Color) {
    A("Editorial", Color(0xFFFBF9F3), Color(0xFF182C25), Color(0xFF59665E), Color(0xFF1A5947), Color(0xFFE4ECE0)),
    B("Cast", Color(0xFFFFFDFA), Color(0xFF1E1B32), Color(0xFF666279), Color(0xFF4936CB), Color(0xFFECE7FF)),
    C("Coordinator", Color(0xFF10152C), Color(0xFFFFF8EF), Color(0xFFB7BDD9), Color(0xFFFFD397), Color(0xFF232B4B)),
    D("Triage", Color(0xFF141514), Color(0xFFF4F4EB), Color(0xFFB8BBB3), Color(0xFFD6FB69), Color(0xFF262825));
    val dark get() = this == C || this == D
}

val LocalDesign = staticCompositionLocalOf { Design.A }

@Composable
fun Gallery(start: Design = Design.A, cleared: Boolean = false, controls: Boolean = true, onBars: (Boolean) -> Unit = {}) {
    var design by rememberSaveable { mutableStateOf(start) }
    var showLab by rememberSaveable { mutableStateOf(controls) }
    var section by rememberSaveable { mutableStateOf(Section.Ready) }
    var done by rememberSaveable { mutableStateOf(if (cleared) tasks.map { it.name } else emptyList()) }
    var later by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val inbox = Inbox(done, later)
    var preview by remember { mutableStateOf<Agent?>(null) }
    var settings by remember { mutableStateOf(false) }
    var newAgent by remember { mutableStateOf(false) }
    LaunchedEffect(design.dark) { onBars(design.dark) }
    BackHandler(enabled = section != Section.Ready) { section = Section.Ready }
    val scheme = if (design.dark) darkColorScheme() else lightColorScheme()
    CompositionLocalProvider(LocalDesign provides design) {
        MaterialTheme(scheme.copy(primary = design.accent, onPrimary = design.paper, surface = design.paper, onSurface = design.ink)) {
            val open: (Agent) -> Unit = { preview = it }
            val move: (Agent, Boolean) -> Unit = { agent, snooze ->
                if (snooze) later = listOf(agent.name) + later else done = listOf(agent.name) + done
                preview = null
            }
            val home = Home(inbox.ready, open, move, { settings = true }, { newAgent = true })
            val scroll = key(design, section) { rememberScrollState() }
            val scope = rememberCoroutineScope()
            Column(Modifier.fillMaxSize().background(design.paper).safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = 540.dp).fillMaxSize()) {
                    if (showLab) LabBar(inbox.ready.isEmpty(), { design = it; section = Section.Ready }, {
                        if (inbox.ready.isEmpty()) {
                            done = emptyList()
                            later = emptyList()
                        } else done = inbox.ready.map { it.name } + done
                        section = Section.Ready
                        scope.launch { scroll.scrollTo(0) }
                    }, { showLab = false })
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
                        if (section != Section.Ready) {
                            Masthead(home, section.name)
                            inbox.rows(section).forEach { AgentLine(it, open) }
                        } else when (design) {
                            Design.A -> Editorial(home)
                            Design.B -> Cast(home)
                            Design.C -> Coordinator(home)
                            Design.D -> Triage(home)
                        }
                    }
                    Sections(section, inbox) {
                        if (section == it) scope.launch { scroll.animateScrollTo(0) } else section = it
                    }
                }
            }
            preview?.let { agent ->
                SampleChat(agent, section, home) { preview = null }
            }
            if (settings || newAgent) AlertDialog(
                onDismissRequest = { settings = false; newAgent = false },
                title = { Text(if (newAgent) "New agent" else "Home Lab · ${design.title}") },
                text = { Text(if (newAgent) "Creation stops here in the prototype. No server is connected." else "A · Editorial\nB · Cast\nC · Coordinator\nD · Triage\n\nTap a row for a sample chat. Clear queue moves only the three unpinned tasks. The gear brings back the lab controls.") },
                dismissButton = { TextButton({ settings = false; newAgent = false }) { Text("Close") } },
                confirmButton = {
                    if (settings) Button({ showLab = !showLab; settings = false }) { Text(if (showLab) "Hide controls" else "Show controls") }
                },
            )
        }
    }
}

data class Home(val queue: List<Agent>, val open: (Agent) -> Unit, val move: (Agent, Boolean) -> Unit, val settings: () -> Unit, val create: () -> Unit)

@Composable
private fun LabBar(empty: Boolean, select: (Design) -> Unit, toggle: () -> Unit, hide: () -> Unit) {
    val d = LocalDesign.current
    Row(Modifier.fillMaxWidth().background(d.ink.copy(alpha = .07f)), verticalAlignment = Alignment.CenterVertically) {
        Design.entries.forEach { option ->
            val active = d == option
            Box(Modifier.weight(1f).heightIn(min = 48.dp).selectable(active, role = Role.Tab) { select(option) }
                .semantics { contentDescription = option.title }, contentAlignment = Alignment.Center) {
                Text(option.name, Modifier.background(if (active) d.ink else Color.Transparent, CircleShape).padding(horizontal = 11.dp, vertical = 5.dp),
                    color = if (active) d.paper else d.ink, fontWeight = Bold, fontFamily = FontFamily.Monospace)
            }
        }
        TextButton(toggle) { Text(if (empty) "Refill" else "Clear queue") }
        IconButton(hide) { Glyph(R.drawable.ic_close, "Hide controls, restore in settings") }
    }
}

@Composable
private fun Sections(section: Section, inbox: Inbox, choose: (Section) -> Unit) {
    val d = LocalDesign.current
    HorizontalDivider(color = d.muted.copy(alpha = .18f))
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Section.entries.forEach { s ->
            val active = s == section
            val tint = if (active) d.accent else d.muted
            Column(Modifier.weight(1f).selectable(active, role = Role.Tab) { choose(s) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.background(if (active) d.panel else Color.Transparent, CircleShape).padding(horizontal = 16.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Glyph(s.icon, tint = tint, size = 22)
                    if (s == Section.Working || s == Section.Snoozed) {
                        Text(" ${inbox.rows(s).size}", color = tint, fontWeight = Bold, fontSize = 13.sp)
                    }
                }
                Text(s.name, color = tint, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = if (active) Bold else Medium)
            }
        }
    }
}

@Composable
fun Glyph(id: Int, label: String? = null, tint: Color = LocalDesign.current.ink, size: Int = 24) {
    Icon(painterResource(id), contentDescription = label, tint = tint, modifier = Modifier.size(size.dp))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SampleChat(agent: Agent, section: Section, home: Home, close: () -> Unit) {
    val d = LocalDesign.current
    val status = when (agent) { pip -> "Working"; inky -> "Ready"; else -> section.name }
    ModalBottomSheet(
        onDismissRequest = close,
        containerColor = d.paper,
        contentColor = d.ink,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (d != Design.A && (agent == pip || agent == inky)) {
                    Portrait(agent, Modifier.size(68.dp))
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(agent.name, style = MaterialTheme.typography.headlineSmall, fontWeight = Bold)
                    Text("${agent.role}  ·  $status  ·  ${agent.time}", color = d.muted, fontSize = 14.sp)
                }
                IconButton(close) { Glyph(R.drawable.ic_close, "Close") }
            }
            agent.exchange?.let { (prompt, reply) ->
                Text(prompt, Modifier.align(Alignment.End).background(d.panel, RoundedCornerShape(18.dp)).padding(14.dp))
                Text(reply)
            }
            Text(if (agent.exchange == null) "Sample agent" else "Sample chat · read only", color = d.muted, fontSize = 13.sp)
            if (agent in home.queue) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton({ home.move(agent, true) }, Modifier.weight(1f).heightIn(min = 50.dp)) { Text("Snooze 1h") }
                Button({ home.move(agent, false) }, Modifier.weight(1f).heightIn(min = 50.dp)) { Text("Settle") }
            }
        }
    }
}
