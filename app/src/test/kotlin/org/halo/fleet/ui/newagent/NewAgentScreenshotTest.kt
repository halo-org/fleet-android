package org.halo.fleet.ui.newagent

import android.content.ComponentName
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.navigation3.runtime.NavBackStack
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.form.ChoiceControl
import org.halo.fleet.form.EntriesControl
import org.halo.fleet.form.FieldForm
import org.halo.fleet.form.GroupControl
import org.halo.fleet.ui.composer.ComposerAction
import org.halo.fleet.ui.composer.ComposerBar
import org.halo.fleet.ui.composer.Draft
import org.halo.fleet.ui.composer.ShortMessages
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.form.FieldEditor
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.mutableStateListOf
import org.halo.fleet.form.OptionsControl
import org.halo.fleet.form.TextControl
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.AgentNavigation
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.SampleAgents
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.theme.FleetTheme
import androidx.compose.runtime.CompositionLocalProvider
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
 * The new-agent page in every appearance, and its other states on a light
 * phone. Appearances are those of the app's other screenshots.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NewAgentScreenshotTest(private val appearance: Appearance) {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    /** Beside the agent list on tablets, over it on phones. */
    @Test
    fun newAgent() = capture("new_agent") {
        val backStack = remember { NavBackStack<Destination>(Destination.AgentList, Destination.NewAgent) }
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
            newAgent = { NewAgent(remember { SampleRoles.page(SampleRoles.reviewer, filledForm()) }) },
        )
    }

    /** A role without parameters has no options to offer. */
    @Test
    fun noParameters() = capture("new_agent_no_parameters", only = Appearance.PhoneLight) {
        NewAgent(SampleRoles.page(SampleRoles.assistant))
    }

    @Test
    fun loadingError() = capture("new_agent_failed", only = Appearance.PhoneLight) {
        NewAgent(NewAgentPage.Failed)
    }

    @Test
    fun noRoles() = capture("new_agent_no_roles", only = Appearance.PhoneLight) {
        NewAgent(NewAgentPage.NoRoles)
    }

    @Test
    fun loading() = capture("new_agent_loading", only = Appearance.PhoneLight) {
        NewAgent(NewAgentPage.Loading)
    }

    /** Every kind of parameter as a row of the options: a sheet on phones and a dialog on tablets. */
    @Test
    fun options() {
        assumeTrue(appearance in listOf(Appearance.PhoneLight, Appearance.PhoneDark, Appearance.TabletLight))
        if (appearance != Appearance.TabletLight) RuntimeEnvironment.setQualifiers("+h1400dp")
        captureScreen("new_agent_options") {
            NewAgent(remember { SampleRoles.page(SampleRoles.reviewer, filledForm()) }, optionsOpen = true)
        }
    }

    /** A send stopped by its options: the rows say what is wrong. */
    @Test
    fun validationErrors() {
        assumeTrue(appearance == Appearance.PhoneLight)
        RuntimeEnvironment.setQualifiers("+h1400dp")
        captureScreen("new_agent_problems") {
            NewAgent(
                remember {
                    // Each read stops at the first problem, so they are made from the last field up.
                    val form = SampleRoles.form(SampleRoles.reviewer)
                    val labels = form.control<EntriesControl>("labels")
                    labels.add()
                    labels.add()
                    labels.entries.forEach { it.rename("bug") }
                    form.read()
                    form.text("max_files").edit("900")
                    form.read()
                    SampleRoles.page(SampleRoles.reviewer, form)
                },
                optionsOpen = true,
            )
        }
    }

    /** One value in a dialog, over the options, with its problem. */
    @Test
    fun textDialog() {
        assumeTrue(appearance == Appearance.PhoneLight || appearance == Appearance.PhoneLargeFont)
        captureScreen("new_agent_option_dialog") {
            val form = remember { SampleRoles.form(SampleRoles.reviewer).also { it.text("max_files").edit("900") } }
            NewAgent(SampleRoles.page(SampleRoles.reviewer, form))
            val field = form.fields.single { it.name == "max_files" }
            remember { field.check() }
            FieldEditor(field, onClose = {})
        }
    }

    /** A choice as radio buttons, the default first. */
    @Test
    fun choiceDialog() {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureScreen("new_agent_option_choice") {
            val form = remember { filledForm() }
            NewAgent(SampleRoles.page(SampleRoles.reviewer, form))
            FieldEditor(form.fields.single { it.name == "effort" }, onClose = {})
        }
    }

    /** A list of objects as rows on a page of its own, each opening its own. */
    @Test
    fun entriesPage() {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureScreen("new_agent_option_entries") {
            val form = remember {
                filledForm().also {
                    val reviewers = it.control<EntriesControl>("reviewers")
                    reviewers.add()
                    (reviewers.entries[1].fields[0].control as TextControl).edit("Grace")
                    (reviewers.entries[1].fields[1].control as TextControl).edit("2")
                }
            }
            NewAgent(SampleRoles.page(SampleRoles.reviewer, form))
            FieldEditor(form.fields.single { it.name == "reviewers" }, onClose = {})
        }
    }

    /** The chooser with a search: a sheet on phones and a dialog on tablets. */
    @Test
    fun rolePicker() {
        assumeTrue(appearance == Appearance.PhoneLight || appearance == Appearance.TabletLight)
        val wide = appearance == Appearance.TabletLight
        captureScreen("new_agent_role_picker") {
            NewAgent(SampleRoles.page(SampleRoles.reviewer))
            RolePicker(SampleRoles.all, "reviewer", wide, query = "re", onQueryChange = {}, onChoose = {}, onDismiss = {})
        }
    }

    @Test
    fun rolePickerNoMatch() {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureScreen("new_agent_role_picker_no_match") {
            NewAgent(SampleRoles.page(SampleRoles.reviewer))
            RolePicker(SampleRoles.all, "reviewer", wide = false, query = "deploy", onQueryChange = {}, onChoose = {}, onDismiss = {})
        }
    }

    /** The page with its composer, as the app shows it. */
    @Composable
    private fun NewAgent(page: NewAgentPage, optionsOpen: Boolean = false) {
        NewAgentContent(page, {}, {}, optionsOpen = optionsOpen) { chips ->
            ComposerBar(
                draft = remember { Draft("new", TextFieldState(), mutableStateListOf()) },
                placeholder = "Describe your task…",
                action = ComposerAction.Send(enabled = false, chooseDelivery = false),
                enabled = true,
                sending = false,
                role = null,
                queued = emptyList(),
                messages = remember { ShortMessages() },
                images = SampleConversation.images,
                onSend = { _, _ -> },
                onInterrupt = {},
                onAttach = {},
                onRetry = {},
                onRemove = {},
                chips = chips,
            )
        }
    }

    /** A form with values given in several kinds of field. */
    private fun filledForm(): FieldForm {
        val form = SampleRoles.form(SampleRoles.reviewer)
        form.control<ChoiceControl>("effort").select(1)
        form.text("paths").edit("app/src\nfleet/")
        form.control<OptionsControl>("access").check(0, true)
        form.control<OptionsControl>("access").check(1, true)
        (form.control<GroupControl>("repository").fields[0].control as TextControl).edit("https://github.com/halo-org/fleet")
        form.control<EntriesControl>("reviewers").add()
        (form.control<EntriesControl>("reviewers").entries[0].fields[0].control as TextControl).edit("Ada")
        form.control<EntriesControl>("labels").add()
        form.control<EntriesControl>("labels").entries[0].rename("bug")
        form.text("token").edit("secret-token")
        return form
    }

    private inline fun <reified T> FieldForm.control(name: String) = fields.single { it.name == name }.control as T

    private fun FieldForm.text(name: String) = control<TextControl>(name)

    private fun capture(screen: String, only: Appearance? = null, content: @Composable () -> Unit) {
        assumeTrue(only == null || appearance == only)
        captureRoboImage("src/test/screenshots/${screen}_${appearance.fileSuffix}.png") { Themed(content) }
    }

    /** Captures every window, so that sheets and dialogs show. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureScreen(screen: String, content: @Composable () -> Unit) {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { Themed(content) } }
            compose.waitForIdle()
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
