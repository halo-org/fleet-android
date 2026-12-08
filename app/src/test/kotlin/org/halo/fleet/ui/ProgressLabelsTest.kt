package org.halo.fleet.ui

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.roles.RoleEdit
import org.halo.fleet.roles.RoleSettings
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.ui.actions.RenameDialog
import org.halo.fleet.ui.actions.TitleEdit
import org.halo.fleet.ui.roles.PageLoad
import org.halo.fleet.ui.roles.RoleEditing
import org.halo.fleet.ui.roles.RoleEditorActions
import org.halo.fleet.ui.roles.RoleEditorScreen
import org.halo.fleet.ui.roles.SampleRole
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import org.halo.fleet.sync.RootSummary

/** Buttons that say a write is under way, and offer to retry one that went unconfirmed. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h2400dp")
class ProgressLabelsTest {

    @get:Rule
    val compose = createComposeRule()

    /** Writes that wait until the test answers them. */
    private val answers = ArrayDeque<CompletableDeferred<ApiResponse>>()
    private val write: suspend (WriteOperation) -> ApiResponse = { CompletableDeferred<ApiResponse>().also(answers::addLast).await() }

    private fun button(label: String) = compose.onNode(hasText(label) and hasClickAction())
    private val field = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)

    @Test
    fun `a rename says Saving while it saves, with the title locked, and Retry save once unconfirmed`() {
        val edit = TitleEdit(RootSummary(id = "1234567", role = "assistant", title = "Original", metadataVersion = "5"))
        compose.setContent {
            val scope = rememberCoroutineScope()
            FleetTheme(lightColorScheme()) {
                // As the agent's actions do, around each write.
                RenameDialog(
                    edit,
                    onSave = {
                        edit.saving = true
                        scope.launch {
                            runCatching { edit.save(write) }
                            edit.saving = false
                        }
                    },
                    onReload = {},
                    onDismiss = {},
                )
            }
        }

        button("Save title").performClick()
        compose.waitForIdle()
        button("Saving…").assertIsNotEnabled()
        compose.onNode(field).assertIsNotEnabled()

        answers.removeFirst().completeExceptionally(IOException("reset"))
        compose.waitForIdle()
        button("Retry save").assertIsEnabled()
        compose.onNode(field).assertIsNotEnabled()
    }

    @Test
    fun `focus lost to a row that locks while saving goes to Save`() {
        val role = SampleRole.reviewer
        val edit = RoleEdit(role, null, write = write, read = { error("No reads") })
        val editing = RoleEditing(role, edit, RoleSettings(edit.fields.settings), restored = false)
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            FleetTheme(lightColorScheme()) {
                RoleEditorScreen(isNew = false, state = PageLoad.Loaded(editing), actions = RoleEditorActions({ edit.fields = it }, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}))
            }
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        val title = compose.onNode(hasText("Title") and hasClickAction())
        title.performSemanticsAction(SemanticsActions.RequestFocus)
        title.assertIsFocused()

        edit.fields = edit.fields.copy(description = "Reviews quickly.")
        edit.saving = true
        compose.waitForIdle()
        edit.saving = false
        compose.waitForIdle()

        button("Save").assertIsFocused()
    }

    @Test
    fun `the role editor says Saving and Deleting, and Retry after an unconfirmed write`() {
        val role = SampleRole.reviewer
        val edit = RoleEdit(role, null, write = write, read = { error("No reads") })
        val editing = RoleEditing(role, edit, RoleSettings(edit.fields.settings), restored = false)
        compose.setContent {
            val scope = rememberCoroutineScope()
            FleetTheme(lightColorScheme()) {
                RoleEditorScreen(
                    isNew = false,
                    state = PageLoad.Loaded(editing),
                    actions = RoleEditorActions(
                        onEdit = { edit.fields = it },
                        onSettingsChanged = {},
                        onShowFields = {},
                        // As the editor's model does, around each write.
                        onSave = {
                            edit.saving = true
                            scope.launch {
                                runCatching { edit.save() }
                                edit.saving = false
                            }
                        },
                        onReload = {},
                        onDiscardRestored = {},
                        onDiscard = {},
                        onConfirmDelete = { editing.confirmingDelete = true },
                        onDismissDelete = { editing.confirmingDelete = false },
                        onDelete = {
                            edit.deleting = true
                            scope.launch {
                                runCatching { edit.delete() }
                                edit.deleting = false
                            }
                        },
                        onRetry = {},
                    ),
                )
            }
        }

        edit.fields = edit.fields.copy(description = "Reviews quickly.")
        button("Save").performClick()
        compose.waitForIdle()
        button("Saving…").assertIsNotEnabled()
        answers.removeFirst().completeExceptionally(IOException("reset"))
        compose.waitForIdle()
        button("Retry save").assertIsEnabled()

        editing.confirmingDelete = true
        compose.waitForIdle()
        // The dialog's button comes after the editor's own.
        compose.onAllNodes(hasText("Delete role") and hasClickAction()).onLast().performClick()
        compose.waitForIdle()
        compose.onAllNodes(hasText("Deleting…") and hasClickAction()).assertAll(isNotEnabled())
        answers.removeFirst().completeExceptionally(IOException("reset"))
        compose.waitForIdle()
        compose.onAllNodes(hasText("Retry delete") and hasClickAction()).onLast().assertIsEnabled()
    }
}
