package org.halo.fleet.ui.roles

import android.content.ComponentName
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.navigation3.runtime.NavBackStack
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.roles.RoleEdit
import org.halo.fleet.roles.RoleSettings
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.AgentNavigation
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.SampleAgents
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * A role's page in every appearance, beside the agent list on tablets, and
 * the role list and editor on a light phone.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RoleScreenshotTest(private val appearance: Appearance) {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    /** Beside the agent list on tablets. */
    @Test
    fun rolePage() = capture("role_page") {
        val backStack = remember { NavBackStack<Destination>(Destination.AgentList, Destination.Role("reviewer")) }
        AgentNavigation(
            backStack = backStack,
            list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live),
            roleTitles = SampleAgents.roleTitles,
            connection = ConnectionState(Connectivity.Stage.Live, null),
            section = Section.Ready,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            agentScreen = { _, _ -> },
            roleScreen = {
                RolePageScreen(
                    name = "reviewer",
                    state = PageLoad.Loaded(RolePage(SampleRole.reviewerWithNotes)),
                    open = emptyList(),
                    lookups = SampleRole.lookups,
                    onBack = {},
                    onEdit = {},
                    onNewAgent = {},
                    onOpen = {},
                    onClose = {},
                    onRetry = {},
                    onNewRole = {},
                )
            },
        )
    }

    /** What opens from the role's rows: pages of tools and parameters, sheets of details and the prompt. */
    @Test
    fun roleTools() = captureOpen("role_tools", "section:Tools")

    @Test
    fun roleTool() = captureOpen("role_tool", "section:Tools", "tool:read")

    @Test
    fun roleToolkit() = captureOpen("role_toolkit", "section:Toolkits", "toolkit:linear")

    @Test
    fun roleModel() = captureOpen("role_model", "model")

    @Test
    fun roleParameters() = captureOpen("role_parameters", "section:Parameters")

    @Test
    fun roleParameter() = captureOpen("role_parameter", "section:Parameters", "parameter:notes")

    @Test
    fun rolePrompt() = captureOpen("role_prompt", "prompt", also = listOf(Appearance.PhoneDark, Appearance.TabletLight))

    private fun captureOpen(screen: String, vararg open: String, also: List<Appearance> = emptyList()) {
        assumeTrue(appearance == Appearance.PhoneLight || appearance in also)
        captureScreen(screen) {
            RolePageScreen(
                "reviewer",
                PageLoad.Loaded(RolePage(SampleRole.reviewerWithNotes)),
                open.toList(),
                SampleRole.lookups,
                {}, {}, {}, {}, {}, {}, {},
            )
        }
    }

    @Test
    fun roleList() = capture("role_list", only = Appearance.PhoneLight) {
        RoleListScreen(PageLoad.Loaded(sortedRoles(SampleRole.list)), from = null, onBack = {}, onOpenRole = {}, onNewRole = {}, onRetry = {})
    }

    @Test
    fun roleListEmpty() = capture("role_list_empty", only = Appearance.PhoneLight) {
        RoleListScreen(PageLoad.Loaded(emptyList()), from = null, onBack = {}, onOpenRole = {}, onNewRole = {}, onRetry = {})
    }

    /** A hidden role offers no new agent, and has no tools or system prompt to show. */
    @Test
    fun rolePageHidden() = capture("role_page_hidden", only = Appearance.PhoneLight) {
        val role = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"name": "helper", "version": "3", "title": "Helper", "description": "Shares its parent's workspace.", "hidden": true,
                "model": {"name": "sandbox:scripted"}, "workspace": {"name": "agents:parent"}, "system_prompt": ""}""",
        ) as JsonObject
        RolePageScreen("helper", PageLoad.Loaded(RolePage(role)), emptyList(), emptyMap(), {}, {}, {}, {}, {}, {}, {})
    }

    @Test
    fun roleListFailed() = capture("role_list_failed", only = Appearance.PhoneLight) {
        RoleListScreen(PageLoad.Failed(missing = false, "Could not reach Fleet."), from = null, onBack = {}, onOpenRole = {}, onNewRole = {}, onRetry = {})
    }

    @Test
    fun roleNotFound() = capture("role_not_found", only = Appearance.PhoneLight) {
        RolePageScreen("gone", PageLoad.Failed(missing = true, null), emptyList(), emptyMap(), {}, {}, {}, {}, {}, {}, onNewRole = {})
    }

    @Test
    fun roleEditorFields() = capture("role_editor_fields", only = Appearance.PhoneLight, tall = true) {
        RoleEditorScreen(isNew = false, state = PageLoad.Loaded(editing(restored = true)), actions = actions)
    }

    @Test
    fun roleEditorJson() = capture("role_editor_json", only = Appearance.PhoneLight, tall = true) {
        val editing = remember { editing().apply { edit.fields = edit.fields.copy(settings = settings.show(false, edit.fields.settings)) } }
        RoleEditorScreen(isNew = false, state = PageLoad.Loaded(editing), actions = actions)
    }

    /** The editor's overflow menu, a single rounded group. */
    @Test
    fun roleEditorMenu() {
        assumeTrue(appearance == Appearance.PhoneLight || appearance == Appearance.PhoneDark)
        captureScreen("role_editor_menu", before = {
            compose.onNodeWithContentDescription("More options").performClick()
            compose.waitForIdle()
        }) {
            val editing = remember { editing() }
            RoleEditorScreen(isNew = false, state = PageLoad.Loaded(editing), actions = actions)
        }
    }

    /** A choice within a page opens a menu with the chosen option filled and checked. */
    @Test
    fun roleEditorChoice() = captureEditor("role_editor_choice", "Parameters", "effort", "The model’s configuration")

    /** Each setting opens its editor: a dialog for one value, pages for lists, entries and long text. */
    @Test
    fun roleEditorTitle() = captureEditor("role_editor_title", "Title")

    @Test
    fun roleEditorTools() = captureEditor("role_editor_tools", "Tools")

    @Test
    fun roleEditorTool() = captureEditor("role_editor_tool", "Tools", "read")

    @Test
    fun roleEditorParameter() = captureEditor("role_editor_parameter", "Parameters", "effort")

    @Test
    fun roleEditorModel() = captureEditor("role_editor_model", "Model")

    @Test
    fun roleEditorPrompt() {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureScreen("role_editor_prompt") {
            PromptEditor(SampleRole.reviewer["system_prompt"]!!.let { (it as kotlinx.serialization.json.JsonPrimitive).content }, {}, {})
        }
    }

    /** The editor with [rows] tapped in turn, each in what the last opened. */
    private fun captureEditor(screen: String, vararg rows: String) {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureScreen(screen, before = {
            for (row in rows) {
                compose.onAllNodes(hasText(row) and hasClickAction()).onLast().performClick()
                compose.waitForIdle()
            }
        }) {
            val editing = remember { editing() }
            RoleEditorScreen(isNew = false, state = PageLoad.Loaded(editing), actions = actions)
        }
    }

    @Test
    fun roleEditorNew() = capture("role_editor_new", only = Appearance.PhoneLight) {
        val editing = remember {
            val edit = RoleEdit(null, null, write = { ApiResponse(null, null) }, read = { error("No reads") })
            RoleEditing(null, edit, RoleSettings(edit.fields.settings), restored = false)
        }
        RoleEditorScreen(isNew = true, state = PageLoad.Loaded(editing), actions = actions)
    }

    /** Another client saved first: the draft is kept and the current version is to be loaded. */
    @Test
    fun roleEditorConflict() = capture("role_editor_conflict", only = Appearance.PhoneLight) {
        val editing = remember {
            editing(write = { throw ApiError(412, "precondition_failed", "Precondition failed") }).apply {
                edit.fields = edit.fields.copy(description = "Reviews a change and suggests smaller commits.")
                runBlocking { runCatching { edit.save() } }
                message = "Could not load the current role. Your changes are kept. Load it before saving again."
            }
        }
        RoleEditorScreen(isNew = false, state = PageLoad.Loaded(editing), actions = actions)
    }

    /** The delete confirmation after the role changed elsewhere, asking to delete again. */
    @Test
    fun roleDelete() {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureScreen("role_delete") {
            val editing = remember {
                editing().apply {
                    confirmingDelete = true
                    deleteMessage = "This role changed since you opened it. Delete again to delete the current version."
                }
            }
            RoleEditorScreen(isNew = false, state = PageLoad.Loaded(editing), actions = actions)
        }
    }

    private fun editing(
        restored: Boolean = false,
        write: suspend (org.halo.fleet.api.WriteOperation) -> ApiResponse = { ApiResponse(null, null) },
    ): RoleEditing {
        val role: JsonObject = SampleRole.reviewer
        val edit = RoleEdit(role, null, write = write, read = { error("No reads") })
        return RoleEditing(role, edit, RoleSettings(edit.fields.settings), restored)
    }

    private val actions = RoleEditorActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})

    private fun capture(screen: String, only: Appearance? = null, tall: Boolean = false, content: @Composable () -> Unit) {
        assumeTrue(only == null || appearance == only)
        if (tall) RuntimeEnvironment.setQualifiers("+h1300dp")
        captureRoboImage("src/test/screenshots/${screen}_${appearance.fileSuffix}.png") { Themed(content) }
    }

    /** Captures every window, so that dialogs show, after [before] has acted on the screen. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureScreen(screen: String, before: () -> Unit = {}, content: @Composable () -> Unit) {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { Themed(content) } }
            compose.waitForIdle()
            before()
            captureScreenRoboImage("src/test/screenshots/${screen}_${appearance.fileSuffix}.png")
        }
    }

    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
            val scheme = appearance.colorScheme
            val surface = @Composable { Surface(content = content) }
            FleetTheme(scheme, surface)
        }
    }

    private val Appearance.fileSuffix: String
        get() = name.replace(Regex("(?<=.)([A-Z])"), "_$1").lowercase()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }
    }
}
