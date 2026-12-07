package org.halo.fleet.ui.roles

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavBackStack
import org.halo.fleet.SignedInSession
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.newagent.NewAgentViewModel
import org.halo.fleet.ui.show

/**
 * The screen of a role destination: the role list, a role's page or the
 * role editor, each loading anew whenever it is shown. Roles open over the
 * screen they were opened from, so back returns there.
 */
@Composable
fun RoleDestination(
    destination: Destination,
    signedIn: SignedInSession,
    newAgent: NewAgentViewModel,
    backStack: NavBackStack<Destination>,
) {
    val back: () -> Unit = { backStack.removeLastOrNull() }
    when (destination) {
        Destination.Roles -> {
            val model = viewModel { RoleListModel(signedIn::read, signedIn.pages) }
            var from by rememberSaveable { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) { model.load() }
            RoleListScreen(
                state = model.state,
                from = from,
                onBack = back,
                onOpenRole = {
                    from = it
                    backStack.add(Destination.Role(it))
                },
                onNewRole = { backStack.add(Destination.EditRole(null)) },
                onRetry = model::load,
            )
        }
        is Destination.Role -> {
            val model = viewModel { RolePageModel(destination.name, signedIn.pages, signedIn::read) }
            LaunchedEffect(Unit) { model.load() }
            val titles by signedIn.roles.titles.collectAsStateWithLifecycle()
            RolePageScreen(
                name = destination.name,
                knownTitle = titles[destination.name],
                state = model.state,
                open = model.open,
                lookups = model.lookups,
                onBack = back,
                onEdit = { backStack.add(Destination.EditRole(destination.name)) },
                onNewAgent = { backStack.newAgentWithRole(destination.name, newAgent) },
                onOpen = model::open,
                onClose = model::close,
                onRetry = model::load,
                onNewRole = { backStack.add(Destination.EditRole(null)) },
            )
        }
        is Destination.EditRole -> {
            val model = viewModel {
                RoleEditorModel(destination.name, signedIn::read, signedIn::write, signedIn.roleDrafts, newAgent::roleChanged)
            }
            LaunchedEffect(model.exit) {
                when (val exit = model.exit) {
                    null -> Unit
                    is EditorExit.Saved -> {
                        signedIn.pages.forget(ROLES_PAGE, rolePage(exit.name))
                        backStack.closeEditor(Destination.Role(exit.name))
                    }
                    EditorExit.Deleted -> {
                        destination.name?.let { signedIn.pages.forget(ROLES_PAGE, rolePage(it)) }
                        backStack.closeEditor(Destination.Roles, deleted = destination.name)
                    }
                    EditorExit.Discarded -> backStack.removeLastOrNull()
                }
            }
            val titles by signedIn.roles.titles.collectAsStateWithLifecycle()
            RoleEditorScreen(
                isNew = destination.name == null,
                name = destination.name.orEmpty(),
                knownTitle = destination.name?.let { titles[it] },
                state = model.state,
                actions = RoleEditorActions(
                    onEdit = model::edit,
                    onSettingsChanged = model::settingsChanged,
                    onShowFields = model::showFields,
                    onSave = model::save,
                    onReload = model::reload,
                    onDiscardRestored = model::discardRestored,
                    onDiscard = model::discard,
                    onConfirmDelete = model::confirmDelete,
                    onDismissDelete = model::dismissDelete,
                    onDelete = model::delete,
                    onRetry = model::retry,
                    onNewRole = { backStack.add(Destination.EditRole(null)) },
                ),
            )
        }
        else -> Unit
    }
}

/** Opens the new-agent page with role [name] chosen, in place of the screens over the list. */
internal fun NavBackStack<Destination>.newAgentWithRole(name: String, newAgent: NewAgentViewModel) {
    newAgent.choose(name)
    show(Destination.NewAgent)
}

/**
 * Leaves the editor for [next]: back to it where it is below, or in the
 * editor's place. A [deleted] role's page goes with the editor.
 */
internal fun NavBackStack<Destination>.closeEditor(next: Destination, deleted: String? = null) {
    removeLastOrNull()
    if (deleted != null && lastOrNull() == Destination.Role(deleted)) removeLastOrNull()
    if (lastOrNull() != next) add(next)
}
