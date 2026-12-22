package org.halo.fleet.ui.agents

import android.content.ComponentName
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.halo.fleet.R
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.StallReason
import org.halo.fleet.ui.SampleAgents
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Phone-only design study. Only the queue opener is wired up. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NativeInboxScreenshotTest(private val appearance: Appearance) {
    @get:Rule val compose = createEmptyComposeRule()

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        val app = RuntimeEnvironment.getApplication()
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @Test fun grouped() = capture("a_grouped", Layout.Grouped)
    @Test fun groupedEmpty() = capture("a_empty", Layout.Grouped, empty = true)
    @Test fun shortcuts() = capture("b_shortcuts", Layout.Shortcuts)
    @Test fun shortcutsEmpty() = capture("b_empty", Layout.Shortcuts, empty = true)
    @Test fun shortcutsSheet() = capture("b_sheet", Layout.Shortcuts, sheet = true)

    private fun capture(name: String, layout: Layout, empty: Boolean = false, sheet: Boolean = false) {
        val state = sampleInbox(empty)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                        FleetTheme(appearance.colorScheme) { InboxStudy(layout, state) }
                    }
                }
            }
            compose.mainClock.advanceTimeBy(1000)
            if (sheet) compose.onNodeWithText("2 working", substring = true).performClick()
            repeat(2) {
                ShadowLooper.idleMainLooper()
                compose.mainClock.advanceTimeBy(1000)
            }
            val scheme = appearance.name.removePrefix("Phone").lowercase()
            captureScreenRoboImage("src/test/screenshots/native_inbox/${name}_$scheme.png")
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = listOf(Appearance.PhoneLight, Appearance.PhoneDark, Appearance.PhoneWallpaper).map { arrayOf(it) }
    }
}

private enum class Layout { Grouped, Shortcuts }

private fun sampleInbox(empty: Boolean): AgentListState {
    val now = SampleAgents.clock.millis()
    fun agent(id: Int, title: String, role: String, minutes: Int, inbox: String = Inbox.PENDING): RootSummary {
        val since = now - minutes * 60_000L
        return RootSummary(
            id = id.toString(), title = title, role = role, version = "1",
            inbox = inbox, since = since, position = "$inbox:$since:$id",
        )
    }
    val agents = buildList {
        add(agent(1, "Offline drafts", "android", 12, Inbox.BUSY).copy(pinned = 1))
        if (empty) return@buildList
        add(agent(2, "Push delivery", "researcher", 35).copy(pinned = 2))
        add(agent(3, "Reproduce the upload timeout", "server", 18, Inbox.BUSY).copy(
            stalled = StallReason(kind = "model_error"),
        ))
        add(agent(4, "Review the reconnect fix", "reviewer", 3))
        add(agent(5, "Share audio from Files", "android", 14))
        add(agent(6, "Compare storage options", "researcher", 42))
        add(agent(7, "Update the setup guide", "assistant", 96))
        add(agent(8, "Check cursor ordering on resume", "server", 172))
        add(agent(9, "Run the screenshot tests", "android", 4, Inbox.BUSY))
        add(agent(10, "Index the API docs", "researcher", 26, Inbox.BUSY))
        add(agent(11, "Check the nightly build", "assistant", 180, Inbox.SNOOZED).copy(until = now + 7_200_000))
    }
    return AgentListState(AgentList().apply { page(agents) }.snapshot, complete = true, status = SubscriptionStatus.Live)
}

private val roles = SampleAgents.roleTitles + mapOf("android" to "Android developer", "server" to "Backend developer")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun InboxStudy(layout: Layout, state: AgentListState) {
    val ready = remember(state) { agentListContent(state, Section.Ready, roles) }
    val grouped = layout == Layout.Grouped
    var queues by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Inbox") },
                actions = {
                    IconButton(onClick = {}) {
                        Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings))
                    }
                },
            )
        },
        bottomBar = {
            if (grouped) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    QueueButton(ready, grouped, Modifier.fillMaxWidth().navigationBarsPadding()) { queues = true }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    QueueButton(ready, grouped, Modifier.weight(1f)) { queues = true }
                    NewAgentFab()
                }
            }
        },
        floatingActionButton = { if (grouped) NewAgentFab() },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = if (grouped) 88.dp else 8.dp),
        ) {
            item("pinned", "heading") { Heading("Pinned") }
            if (grouped) {
                itemsIndexed(ready.pinned, key = { _, pin -> pin.id }, contentType = { _, _ -> "pin" }) { index, pin ->
                    SegmentedListItem(
                        onClick = {},
                        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        shapes = ListItemDefaults.segmentedShapes(index, ready.pinned.size),
                        modifier = Modifier.padding(horizontal = 8.dp).padding(bottom = ListItemDefaults.SegmentedGap),
                        supportingContent = { PinStatus(pin, pin.roleTitle) },
                        trailingContent = { Text(relativeTimeText(pin.time), style = MaterialTheme.typography.labelMedium) },
                    ) { Text(pin.title, style = MaterialTheme.typography.titleMedium) }
                }
            } else {
                item("shortcuts", "shortcuts") { Shortcuts(ready.pinned) }
            }
            item("ready", "heading") { Heading(stringResource(R.string.section_ready), Modifier.padding(top = 12.dp)) }
            items(ready.agents, key = { it.id }, contentType = { "agent" }) { Agent(it) }
            // Unlike today's combined list, this message only describes the unpinned Ready group.
            if (ready.agents.isEmpty()) item("empty", "empty") {
                Text(
                    "Nothing waiting",
                    Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
    if (queues) QueueSheet(state) { queues = false }
}

@Composable
private fun NewAgentFab() {
    ExtendedFloatingActionButton(
        onClick = {},
        expanded = true,
        icon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
        text = { Text(stringResource(R.string.new_agent)) },
    )
}

@Composable
private fun Heading(label: String, modifier: Modifier = Modifier, icon: Int? = null) {
    Row(
        modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun Agent(row: AgentRowModel) {
    AgentRow(row, selected = false, onClick = {}, modifier = Modifier.padding(horizontal = 8.dp))
}

@Composable
private fun PinStatus(pin: AgentRowModel, detail: String) {
    val working = pin.inbox == Inbox.BUSY
    val status = stringResource(if (working) R.string.section_working else R.string.section_ready)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        StatusDot(if (working) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary, pulsing = false)
        Text("$status · $detail", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Shortcuts(pins: List<AgentRowModel>) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (pin in pins) {
            Surface(
                onClick = {},
                modifier = Modifier.weight(1f, fill = pins.size > 1),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(
                    Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val icon = if (pin.roleTitle == roles["android"]) R.drawable.ic_code else R.drawable.ic_search
                    Icon(painterResource(icon), pin.roleTitle, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(pin.title, style = MaterialTheme.typography.titleSmall)
                        PinStatus(pin, relativeTimeText(pin.time))
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueButton(ready: AgentListContent, grouped: Boolean, modifier: Modifier, open: () -> Unit) {
    val archiveOnly = ready.working == 0 && ready.snoozed == 0
    val text = buildList {
        if (ready.working > 0) add("${ready.working} working")
        if (ready.snoozed > 0) add("${ready.snoozed} snoozed")
        if (grouped || isEmpty()) add(stringResource(R.string.section_settled))
    }.joinToString("  ·  ")
    Row(
        modifier.clickable { if (!archiveOnly) open() }.heightIn(min = 52.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, if (grouped) Alignment.CenterHorizontally else Alignment.Start),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (archiveOnly) {
            Icon(painterResource(R.drawable.ic_archive), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (!grouped) {
            UpIcon()
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (grouped && !archiveOnly) UpIcon()
    }
}

@Composable
private fun UpIcon() {
    Icon(
        painterResource(R.drawable.ic_expand_more), null, Modifier.size(20.dp).rotate(180f),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueSheet(state: AgentListState, dismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
            val working = agentListContent(state, Section.Working, roles).agents
            val snoozed = agentListContent(state, Section.Snoozed, roles).agents
            if (working.isNotEmpty()) {
                Heading("Working · ${working.size}", icon = R.drawable.ic_autorenew)
                working.forEach { Agent(it) }
            }
            if (snoozed.isNotEmpty()) {
                Heading("Snoozed · ${snoozed.size}", Modifier.padding(top = 12.dp), R.drawable.ic_snooze)
                snoozed.forEach { Agent(it) }
            }
            Row(
                Modifier.fillMaxWidth().clickable {}.padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_archive), null)
                Text(stringResource(R.string.section_settled), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Icon(painterResource(R.drawable.ic_chevron_right), null)
            }
        }
    }
}
