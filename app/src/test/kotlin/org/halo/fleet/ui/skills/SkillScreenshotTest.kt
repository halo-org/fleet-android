package org.halo.fleet.ui.skills

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.navigation3.runtime.NavBackStack
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.MainScope
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.Download
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.skills.FileEdit
import org.halo.fleet.skills.Skill
import org.halo.fleet.skills.SkillFile
import org.halo.fleet.skills.SkillStore
import org.halo.fleet.skills.SkillSummary
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.AgentNavigation
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.SampleAgents
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.roles.PageLoad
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
 * A skill's page in every appearance, beside the agent list on tablets,
 * and the skill list, files, editor and forms on a light phone.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkillScreenshotTest(private val appearance: Appearance) {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @Test
    fun skillPage() = capture("skill_page") {
        val backStack = remember { NavBackStack<Destination>(Destination.AgentList, Destination.Skill("pdf")) }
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
            skillScreen = { Page() },
        )
    }

    @Composable
    private fun Page(upload: UploadForm? = null, deletion: Deletion = remember { Deletion(store, MainScope()) }, readerOpen: Boolean = false) {
        SkillPageScreen(
            name = "pdf",
            state = PageLoad.Loaded(page),
            alert = null,
            upload = upload,
            newFile = null,
            deletion = deletion,
            actions = pageActions,
            readerOpen = readerOpen,
        )
    }

    @Test
    fun skillList() = capture("skill_list", only = Appearance.PhoneLight) {
        SkillListScreen(PageLoad.Loaded(skills), from = null, alert = null, importing = null, actions = listActions)
    }

    @Test
    fun skillListEmpty() = capture("skill_list_empty", only = Appearance.PhoneLight) {
        SkillListScreen(PageLoad.Loaded(emptyList()), from = null, alert = null, importing = null, actions = listActions)
    }

    @Test
    fun skillImportError() = capture("skill_import_error", only = Appearance.PhoneLight) {
        SkillListScreen(
            PageLoad.Loaded(skills),
            from = null,
            alert = "Imported SKILL.md, scripts/extract.py to pdf. Could not import assets/template.docx. Files can be at most 10 MiB.",
            importing = null,
            actions = listActions,
        )
    }

    @Test
    fun skillFileText() = capture("skill_file_text", only = Appearance.PhoneLight) {
        val text = "import sys\nfrom pypdf import PdfReader\n\n\ndef extract(path):\n    reader = PdfReader(path)\n" +
            "    return \"\\n\".join(page.extract_text() for page in reader.pages)\n\n\nif __name__ == \"__main__\":\n    print(extract(sys.argv[1]))\n"
        SkillFileScreen(
            name = "pdf",
            path = "scripts/extract.py",
            state = PageLoad.Loaded(fileView(text.encodeToByteArray(), "7") { null }),
            alert = null,
            deletion = remember { Deletion(store, MainScope()) },
            onBack = {}, onEdit = {}, onAskDelete = {}, onDelete = {}, onRetry = {},
        )
    }

    @Test
    fun skillFileImage() = capture("skill_file_image", only = Appearance.PhoneLight) {
        val image = remember {
            val bitmap = Bitmap.createBitmap(480, 300, Bitmap.Config.ARGB_8888)
            val paint = Paint().apply { shader = LinearGradient(0f, 0f, 480f, 300f, Color.rgb(0x1e, 0x6a, 0xd6), Color.rgb(0x7d, 0xd3, 0xa8), Shader.TileMode.CLAMP) }
            Canvas(bitmap).drawRect(0f, 0f, 480f, 300f, paint)
            bitmap.asImageBitmap()
        }
        SkillFileScreen(
            name = "pdf",
            path = "assets/diagram.png",
            state = PageLoad.Loaded(FileView.Image(image, 48_213, "7")),
            alert = null,
            deletion = remember { Deletion(store, MainScope()) },
            onBack = {}, onEdit = {}, onAskDelete = {}, onDelete = {}, onRetry = {},
        )
    }

    @Test
    fun skillEditor() = capture("skill_editor", only = Appearance.PhoneLight) {
        val editing = remember { SkillEditing(FileEdit("pdf", "SKILL.md", SKILL_TEXT, "7", create = false, store)) }
        SkillEditorScreen("SKILL.md", create = false, state = PageLoad.Loaded(editing), actions = editorActions)
    }

    @Test
    fun skillEditorNew() = capture("skill_editor_new", only = Appearance.PhoneLight) {
        val editing = remember { SkillEditing(FileEdit("pdf", "SKILL.md", "---\nname: pdf\ndescription: \n---\n\n", null, create = true, store)) }
        SkillEditorScreen("SKILL.md", create = true, state = PageLoad.Loaded(editing), actions = editorActions)
    }

    /** Another client changed the skill: the text is kept, to save over the current version. */
    @Test
    fun skillEditorConflict() = capture("skill_editor_conflict", only = Appearance.PhoneLight) {
        val editing = remember {
            SkillEditing(FileEdit("pdf", "SKILL.md", SKILL_TEXT, "7", create = false, store)).apply {
                message = "This skill changed while you were editing. Your changes are kept. Save again to replace the file, or cancel to keep the current version."
            }
        }
        SkillEditorScreen("SKILL.md", create = false, state = PageLoad.Loaded(editing), actions = editorActions)
    }

    @Test
    fun skillUpload() {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureScreen("skill_upload") {
            val form = remember {
                UploadForm(listOf(PickedFile("REFERENCE.md", 4810) { ByteArray(0) }, PickedFile("template.docx", 23_400) { ByteArray(0) })).apply {
                    rows[0].path = "references/REFERENCE.md"
                    error = "Could not confirm that references/REFERENCE.md was uploaded. Upload again to retry it."
                }
            }
            Page(upload = form)
        }
    }

    @Test
    fun skillInstructions() {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureScreen("skill_instructions") { Page(readerOpen = true) }
    }

    @Test
    fun skillDelete() {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureScreen("skill_delete") { Page(deletion = remember { Deletion(store, MainScope()).apply { ask() } }) }
    }

    @Test
    fun skillName() {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureScreen("skill_name") {
            val naming = remember { SkillNaming(store, MainScope()).apply { name.edit { append("pdf") } } }
            SkillListScreen(PageLoad.Loaded(skills), from = null, alert = null, importing = null, actions = listActions)
            SkillNameDialog(naming, onDismiss = {})
        }
    }

    private val store = SkillStore(
        read = { ApiResponse(null, null) },
        download = { Download(ByteArray(0), null) },
        write = { ApiResponse(null, null) },
    )

    private val page = SkillPage(
        Skill(
            name = "pdf",
            version = "7",
            description = "Extracts text and tables from PDF files. Use when working with PDFs.",
            files = listOf(
                SkillFile("SKILL.md", 186),
                SkillFile("assets/template.docx", 23_400),
                SkillFile("references/REFERENCE.md", 4810),
                SkillFile("scripts/extract.py", 912),
            ),
        ),
        SKILL_TEXT,
    )

    private val skills = listOf(
        SkillSummary("changelog", "3", "Writes release notes from merged changes. Use before tagging a release."),
        SkillSummary("pdf", "7", "Extracts text and tables from PDF files. Use when working with PDFs."),
        SkillSummary("review-checklist", "12", "What to check in a code review, from tests to naming."),
    )

    private val listActions = SkillListActions({}, {}, {}, {}, {})
    private val pageActions = SkillPageActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
    private val editorActions = SkillEditorActions({}, {}, {}, {})

    private fun capture(screen: String, only: Appearance? = null, content: @Composable () -> Unit) {
        assumeTrue(only == null || appearance == only)
        captureRoboImage("src/test/screenshots/${screen}_${appearance.fileSuffix}.png") { Themed(content) }
    }

    /** Captures every window, so that dialogs and pages over the screen show. */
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
            FleetTheme(appearance.colorScheme) { Surface(content = content) }
        }
    }

    private val Appearance.fileSuffix: String
        get() = name.replace(Regex("(?<=.)([A-Z])"), "_$1").lowercase()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }

        const val SKILL_TEXT = "---\nname: pdf\ndescription: Extracts text and tables from PDF files. Use when working with PDFs.\n---\n\n" +
            "# PDF\n\nRun `scripts/extract.py` with the file to get its text, and read `references/REFERENCE.md` for forms.\n\n" +
            "<rules>\nKeep the page numbers.\n</rules>\n\n## Tables\n\n- Read each table row by row.\n- Keep headers with their columns.\n\n" +
            "### Example\n\n    python scripts/extract.py form.pdf\n"
    }
}
