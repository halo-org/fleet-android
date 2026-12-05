package org.halo.fleet.ui.providers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavBackStack
import org.halo.fleet.R
import org.halo.fleet.providers.ProviderRegistry
import org.halo.fleet.providers.SignIns
import org.halo.fleet.ui.Destination

/**
 * The screen of a provider or plugin destination. Each loads the lists
 * again whenever it is shown, drawing from the last lists meanwhile. Pages
 * open over the page they were opened from, so back returns there.
 */
@Composable
fun ProviderDestination(destination: Destination, registry: ProviderRegistry, signIns: SignIns, backStack: NavBackStack<Destination>) {
    val lists = registry.lists
    val back: () -> Unit = { backStack.removeLastOrNull() }
    when (destination) {
        Destination.Providers -> {
            val model = viewModel { RegistryPageModel(registry) }
            var from by rememberSaveable { mutableStateOf<String?>(null) }
            Opened(model.load)
            ProviderListScreen(
                lists = lists,
                load = model.load,
                from = from,
                onBack = back,
                onOpen = { next ->
                    from = (next as? Destination.Provider)?.name ?: PLUGINS_ROW.takeIf { next == Destination.Plugins }
                    model.load.leaving()
                    backStack.add(next)
                },
                onRetry = model.load::refresh,
            )
        }
        Destination.Plugins -> {
            val model = viewModel { RegistryPageModel(registry) }
            var from by rememberSaveable { mutableStateOf<String?>(null) }
            Opened(model.load)
            PluginListScreen(
                lists = lists,
                load = model.load,
                from = from,
                onBack = back,
                onOpen = { next ->
                    from = (next as? Destination.Plugin)?.name
                    model.load.leaving()
                    backStack.add(next)
                },
                onRetry = model.load::refresh,
            )
        }
        Destination.NewProvider() -> {
            val model = viewModel { RegistryPageModel(registry) }
            Opened(model.load)
            PluginPickerScreen(
                lists = lists,
                load = model.load,
                onBack = back,
                onOpen = {
                    model.load.leaving()
                    backStack.add(it)
                },
                onRetry = model.load::refresh,
            )
        }
        is Destination.Provider -> {
            val model = viewModel { RegistryPageModel(registry, provider = destination.name) }
            Opened(model.load)
            // The provider's errors show here while the page is on screen.
            DisposableEffect(model) {
                val alert: (String?) -> Unit = { model.load.alert = it }
                registry.showing(destination.name, alert)
                onDispose { registry.hidden(alert) }
            }
            Exits(model.exit, backStack, registry, model::exited)
            ProviderPageScreen(
                name = destination.name,
                lists = lists,
                load = model.load,
                removal = model.removal,
                onBack = back,
                onOpen = {
                    model.load.leaving()
                    backStack.add(it)
                },
                onDelete = model::confirmDelete,
                onConfirm = model::remove,
                onDismiss = model::dismiss,
                onRetry = model.load::refresh,
                connections = { provider ->
                    connectionSection(lists?.connections.orEmpty().filter { it.provider == provider.name }, signIns, model::keyField)
                },
            )
        }
        is Destination.Plugin -> {
            val model = viewModel { RegistryPageModel(registry) }
            Opened(model.load)
            Exits(model.exit, backStack, registry, model::exited)
            PluginPageScreen(
                name = destination.name,
                lists = lists,
                load = model.load,
                removal = model.removal,
                onBack = back,
                onOpen = {
                    model.load.leaving()
                    backStack.add(it)
                },
                onRemove = model::confirmRemove,
                onConfirm = model::remove,
                onDismiss = model::dismiss,
                onRetry = model.load::refresh,
            )
        }
        is Destination.EditProvider, is Destination.NewProvider -> {
            val name = (destination as? Destination.EditProvider)?.name
            val plugin = (destination as? Destination.NewProvider)?.plugin
            val model = viewModel { ProviderFormModel(registry, name, plugin) }
            Opened(model.load)
            if (lists != null) LaunchedEffect(lists, model.load.loaded) { model.draw(lists) }
            Exits(model.exit, backStack, registry, model::exited)
            ProviderFormScreen(
                title = formTitle(destination),
                form = model.form,
                missing = model.missing,
                load = model.load,
                onSubmit = model::submit,
                onClose = { backStack.closeForm(model.opener) },
                onRetry = model.load::refresh,
            )
        }
        is Destination.UpgradePlugin, Destination.AddPlugin -> {
            val name = (destination as? Destination.UpgradePlugin)?.name
            val model = viewModel { PluginFormModel(registry, name) }
            Opened(model.load)
            if (lists != null) LaunchedEffect(lists, model.load.loaded) { model.draw(lists) }
            Exits(model.exit, backStack, registry, model::exited)
            PluginFormScreen(
                title = formTitle(destination),
                form = model.form,
                missing = model.missing,
                load = model.load,
                onSubmit = model::submit,
                onClose = { backStack.closeForm(model.opener) },
                onRetry = model.load::refresh,
            )
        }
        else -> Unit
    }
}

@Composable
private fun formTitle(destination: Destination): String = when (destination) {
    is Destination.EditProvider -> stringResource(R.string.edit_provider_named, destination.name)
    is Destination.NewProvider -> stringResource(R.string.add_plugin_provider, destination.plugin.orEmpty())
    is Destination.UpgradePlugin -> stringResource(R.string.upgrade_plugin_named, destination.name)
    else -> stringResource(R.string.add_plugin)
}

/** Shows the page's alert and loads the lists each time the page comes into view. */
@Composable
private fun Opened(load: ListsLoad) {
    LaunchedEffect(load) { load.open() }
}

@Composable
private fun Exits(exit: ProviderExit?, backStack: NavBackStack<Destination>, registry: ProviderRegistry, onExited: () -> Unit) {
    LaunchedEffect(exit) {
        when (exit) {
            null -> return@LaunchedEffect
            is ProviderExit.Leave -> {
                registry.leaveNotice(exit.notice)
                backStack.leave(exit.destination)
            }
            is ProviderExit.Open -> backStack.open(exit.destination)
        }
        onExited()
    }
}

/**
 * Leaves the page on top for [destination]. Going back when the page came
 * from there keeps the history as if the page had not been opened.
 */
fun NavBackStack<Destination>.leave(destination: Destination) {
    if (getOrNull(lastIndex - 1) == destination) removeLastOrNull() else set(lastIndex, destination)
}

/** Closes a form: back to what to add when it was chosen there, and otherwise as [leave] does. */
fun NavBackStack<Destination>.closeForm(opener: Destination) {
    if (getOrNull(lastIndex - 1) == Destination.NewProvider()) removeLastOrNull() else leave(opener)
}

/** Opens [destination] in place of the form on top, and of the choice of what to add that led to it. */
fun NavBackStack<Destination>.open(destination: Destination) {
    set(lastIndex, destination)
    if (getOrNull(lastIndex - 1) == Destination.NewProvider()) removeAt(lastIndex - 1)
}
