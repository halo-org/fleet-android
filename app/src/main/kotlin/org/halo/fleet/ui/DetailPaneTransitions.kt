package org.halo.fleet.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.Stable
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.SceneStrategy
import org.halo.fleet.ui.back.BackPreviewState
import java.util.Collections
import java.util.WeakHashMap

/**
 * Transitions in the detail pane beside the list, where one screen replaces
 * another within the same scene. Going deeper, as from an agent to its role,
 * and back out again move along the shared axis. A screen unrelated to the
 * last, such as another agent chosen in the list, Settings or the new-agent
 * page, fades through. A back gesture previewed on the pane by [back] has
 * already shown the change, so it takes none.
 *
 * The list-detail scene shows only the newest detail entry, so [strategy]
 * gives it stand-ins for the entries marked with [metadata], which all show
 * through one host. The host keeps the screen that is leaving until it has
 * gone, which keeps the entry's state until then, as a leaving scene does.
 */
@Stable
class DetailPaneTransitions(private val back: BackPreviewState) {
    private val standIns: MutableSet<NavEntry<Destination>> = Collections.newSetFromMap(WeakHashMap())
    private val host = movableContentOf { shown: Shown -> Host(shown) }

    /** [delegate], the list-detail strategy, with the detail pane's screens shown through the host. */
    fun strategy(delegate: SceneStrategy<Destination>): SceneStrategy<Destination> = SceneStrategy { entries ->
        val stack = entries.map { it.contentKey }
        with(delegate) { calculateScene(entries.map { standIn(it, stack) }) }
    }

    /** The pane's content while no detail entry is open. */
    @Composable
    fun Placeholder(content: @Composable () -> Unit) {
        host(Shown(null, emptyList(), rememberUpdatedState(content)))
    }

    /** A stand-in for [entry], showing it on the back stack [stack], the content keys of its entries. */
    private fun standIn(entry: NavEntry<Destination>, stack: List<Any>): NavEntry<Destination> {
        // The entries of the scene that back returns to are stand-ins already.
        if (entry.metadata[METADATA_KEY] != true || entry in standIns) return entry
        val standIn = NavEntry<Destination>(navEntry = entry, content = { host(Shown(entry, stack, null)) })
        standIns += standIn
        return standIn
    }

    @Composable
    private fun Host(shown: Shown) {
        val transitions = rememberTransitions()
        AnimatedContent(
            targetState = shown,
            modifier = Modifier.clipToBounds(),
            transitionSpec = { if (back.preview != null) Transitions.None else paneTransition(transitions) },
            contentKey = { it.entry?.contentKey ?: PLACEHOLDER },
            label = "detail pane",
        ) {
            if (it.entry != null) it.entry.Content() else it.placeholder?.value?.invoke()
        }
    }

    private fun AnimatedContentTransitionScope<Shown>.paneTransition(transitions: Transitions): ContentTransform {
        val from = initialState.stack
        val to = targetState.stack
        return when {
            initialState.entry == null || targetState.entry == null -> transitions.fadeThrough()
            to.size > from.size && to.subList(0, from.size) == from -> transitions.sharedAxisX(forward = true)
            to.size < from.size && from.subList(0, to.size) == to -> transitions.sharedAxisX(forward = false)
            else -> transitions.fadeThrough()
        }
    }

    /** What the pane shows: [entry] on the back stack [stack], or with none, [placeholder]. */
    private data class Shown(
        val entry: NavEntry<Destination>?,
        val stack: List<Any>,
        val placeholder: State<@Composable () -> Unit>?,
    )

    companion object {
        /** Marks the entries of the detail pane. */
        val metadata: Map<String, Any> = mapOf(METADATA_KEY to true)
    }
}

private const val METADATA_KEY = "org.halo.fleet.detailPane"
private const val PLACEHOLDER = "placeholder"
