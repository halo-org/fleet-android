package org.halo.fleet.ui.skills

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavBackStack
import kotlinx.coroutines.launch
import org.halo.fleet.skills.SKILL_FILE
import org.halo.fleet.skills.SkillStore
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.roles.PageCache
import org.halo.fleet.ui.roles.closeEditor

/**
 * The screen of a skill destination: the skill list, a skill's page, a
 * file's page or the file editor, each loading anew whenever it is shown.
 * Files are picked with the system's document picker, which needs no
 * storage permission.
 */
@Composable
fun SkillDestination(destination: Destination, store: SkillStore, pages: PageCache, backStack: NavBackStack<Destination>) {
    val back: () -> Unit = { backStack.removeLastOrNull() }
    val resolver = LocalContext.current.contentResolver
    when (destination) {
        Destination.Skills -> {
            val model = viewModel { SkillListModel(store, pages = pages) }
            var from by rememberSaveable { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) { model.load() }
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) model.import { archiveBytes(resolver, uri) }
            }
            LaunchedEffect(model.imported) {
                val name = model.imported ?: return@LaunchedEffect
                model.importShown()
                from = name
                backStack.add(Destination.Skill(name))
            }
            val naming = model.naming
            LaunchedEffect(naming?.chosen) {
                val name = naming?.chosen ?: return@LaunchedEffect
                model.stopNaming()
                backStack.add(Destination.EditSkillFile(name, SKILL_FILE, create = true))
            }
            SkillListScreen(
                state = model.state,
                from = from,
                alert = model.alert,
                importing = model.importing,
                actions = SkillListActions(
                    onBack = back,
                    onOpen = {
                        from = it
                        backStack.add(Destination.Skill(it))
                    },
                    onNewSkill = model::startNaming,
                    onImport = { picker.launch(ZIP_TYPES) },
                    onRetry = model::load,
                ),
            )
            naming?.let { SkillNameDialog(it, onDismiss = model::stopNaming) }
        }
        is Destination.Skill -> {
            val name = destination.name
            val model = viewModel { SkillPageModel(name, store, pages = pages) }
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) { model.load() }
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                if (uris.isNotEmpty()) scope.launch { model.startUpload(pickedFiles(resolver, uris)) }
            }
            LaunchedEffect(model.created) {
                val path = model.created ?: return@LaunchedEffect
                model.createdShown()
                backStack.add(Destination.EditSkillFile(name, path))
            }
            LaunchedEffect(model.deletion.done) {
                if (!model.deletion.done) return@LaunchedEffect
                pages.forget(SKILLS_PAGE, skillPage(name))
                backStack.closeEditor(Destination.Skills)
            }
            SkillPageScreen(
                name = name,
                state = model.state,
                alert = model.alert,
                upload = model.upload,
                newFile = model.newFile,
                deletion = model.deletion,
                actions = SkillPageActions(
                    onBack = back,
                    onEdit = { backStack.add(Destination.EditSkillFile(name, SKILL_FILE)) },
                    onOpenFile = { backStack.add(Destination.SkillFile(name, it)) },
                    onPickUploads = { picker.launch(arrayOf("*/*")) },
                    onUpload = model::upload,
                    onStopUpload = model::stopUpload,
                    onNewFile = model::startNewFile,
                    onCreateFile = model::createFile,
                    onStopNewFile = model::stopNewFile,
                    onAskDelete = model.deletion::ask,
                    onDelete = model::delete,
                    onRetry = model::load,
                ),
            )
        }
        is Destination.SkillFile -> {
            val model = viewModel { SkillFileModel(destination.name, destination.path, store, ::decodeImage) }
            LaunchedEffect(Unit) { model.load() }
            LaunchedEffect(model.deletion.done) {
                if (model.deletion.done) backStack.closeEditor(Destination.Skill(destination.name))
            }
            SkillFileScreen(
                name = destination.name,
                path = destination.path,
                state = model.state,
                alert = model.alert,
                deletion = model.deletion,
                onBack = back,
                onEdit = { backStack.add(Destination.EditSkillFile(destination.name, destination.path)) },
                onAskDelete = model.deletion::ask,
                onDelete = model::delete,
                onRetry = model::load,
            )
        }
        is Destination.EditSkillFile -> {
            val model = viewModel { SkillEditorModel(destination.name, destination.path, destination.create, store) }
            LaunchedEffect(model.exit) {
                when (model.exit) {
                    null -> Unit
                    EditorExit.Saved -> backStack.closeEditor(destination.saved())
                    EditorExit.Discarded -> back()
                }
            }
            SkillEditorScreen(
                path = destination.path,
                create = destination.create,
                state = model.state,
                actions = SkillEditorActions(
                    onSave = model::save,
                    onReload = model::reload,
                    onDiscard = model::discard,
                    onRetry = model::retry,
                ),
            )
        }
        else -> Unit
    }
}

/** The page a saved file returns to: the skill for its `SKILL.md` or a new skill, and the file otherwise. */
internal fun Destination.EditSkillFile.saved(): Destination =
    if (create || path == SKILL_FILE) Destination.Skill(name) else Destination.SkillFile(name, path)

private val ZIP_TYPES = arrayOf("application/zip", "application/x-zip-compressed")
