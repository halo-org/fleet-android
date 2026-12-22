package org.halo.fleet.quietnav

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class QuietNavActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            Study { dark ->
                val style = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                enableEdgeToEdge(style, style)
            }
        }
    }
}

private val paper = lightColorScheme(
    primary = Color(0xFFA03924), surface = Color(0xFFFFFAF3), onSurface = Color(0xFF312623),
    onSurfaceVariant = Color(0xFF78665D), outlineVariant = Color(0xFFEADFD5),
    surfaceContainerHigh = Color(0xFFFFEFE1), error = Color(0xFFBA2418),
)
private val daylight = lightColorScheme(
    primary = Color(0xFF4845BB), surface = Color(0xFFFAFAFF), onSurface = Color(0xFF1C1D32),
    onSurfaceVariant = Color(0xFF606377), outlineVariant = Color(0xFFE1E1EE),
    surfaceContainerHigh = Color(0xFFF0EFFF), error = Color(0xFFB52F29),
)
private val night = darkColorScheme(
    primary = Color(0xFF9AE8D2), onPrimary = Color(0xFF0A342E), surface = Color(0xFF10191C),
    onSurface = Color(0xFFEFF6F5), onSurfaceVariant = Color(0xFFABBDBD),
    outlineVariant = Color(0xFF2F4042), surfaceContainerHigh = Color(0xFF203337), error = Color(0xFFFF9987),
)

val colors: ColorScheme @Composable get() = MaterialTheme.colorScheme

@Composable
fun Study(start: Layout = Layout.Inline, fixture: Sample = Sample.Today, bars: (Boolean) -> Unit = {}) {
    var layout by rememberSaveable { mutableStateOf(start) }
    var sample by rememberSaveable { mutableStateOf(fixture) }
    var created by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Agent?>(null) }
    val inbox = remember(sample, created) { Inbox(sample, created) }
    val palette = when (layout) {
        Layout.Inline -> paper
        Layout.Ambient -> daylight
        Layout.Peek -> night
    }
    LaunchedEffect(layout) { bars(layout == Layout.Peek) }
    MaterialTheme(colorScheme = palette) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                key(layout, sample) {
                    Box(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
                        Home(layout, inbox, { settings = true }, { creating = true }, { preview = it })
                    }
                }
            }
        }
        if (settings) {
            StudySheet(layout, sample, { layout = it }, { sample = it; created = emptyList() }) { settings = false }
        }
        if (creating) NewAgentDialog({ creating = false }) {
            created = listOf(it) + created
            creating = false
        }
        preview?.let { agent ->
            val status = when {
                agent.stalled -> "Stalled · Sign in to the provider to resume."
                agent == pip || agent in inbox.working -> "Working"
                agent in inbox.rows(Queue.Snoozed) -> "Snoozed"
                agent in inbox.rows(Queue.Settled) -> "Settled"
                else -> "Ready"
            }
            AlertDialog(
                onDismissRequest = { preview = null },
                title = { Text(agent.title) },
                text = { Text("${agent.role} · ${agent.time}\n$status") },
                confirmButton = { TextButton({ preview = null }) { Text("Close") } },
            )
        }
    }
}

@Composable
private fun NewAgentDialog(close: () -> Unit, create: (String) -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("New agent") },
        text = {
            OutlinedTextField(title, { title = it.take(80) }, singleLine = true, label = { Text("Task") },
                supportingText = { Text("Adds a simulated agent to Working.") })
        },
        confirmButton = { TextButton({ create(title.trim()) }, enabled = title.isNotBlank()) { Text("Start") } },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudySheet(layout: Layout, sample: Sample, choose: (Layout) -> Unit, load: (Sample) -> Unit, close: () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = colors.surface) {
        LazyColumn(contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)) {
            item {
                Text("Navigation", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Column(Modifier.selectableGroup()) {
                    Layout.entries.forEach { Choice(it.label, layout == it) { choose(it); close() } }
                }
            }
            item {
                Text("Sample inbox", Modifier.padding(top = 16.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Column(Modifier.selectableGroup()) {
                    Sample.entries.forEach { Choice(it.label, sample == it) { load(it); close() } }
                }
                Text("Choosing a sample resets local tasks.", color = colors.onSurfaceVariant, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = choose).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 17.sp)
        if (selected) Icon(painterResource(R.drawable.ic_check), null, tint = colors.primary)
    }
}

@Composable
fun NewAgent(create: () -> Unit, compact: Boolean = false) {
    Surface(onClick = create, color = colors.primary, shape = RoundedCornerShape(18.dp)) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = if (compact) 16.dp else 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_add), if (compact) "New agent" else null, Modifier.size(24.dp))
            if (!compact) Text("New agent", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
        }
    }
}
