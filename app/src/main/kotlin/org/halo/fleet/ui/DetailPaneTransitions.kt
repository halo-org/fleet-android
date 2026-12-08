package org.halo.fleet.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.SceneStrategy
import org.halo.fleet.ui.back.BackPart
import org.halo.fleet.ui.back.BackPreviewState
import org.halo.fleet.ui.back.BackScreen
import org.halo.fleet.ui.back.backTransform
import java.util.WeakHashMap

/**
 * Transitions in the detail pane beside the list, where one screen replaces
 * another within the same scene. Going deeper, as from an agent to its role,
 * moves along the shared axis, and back out again moves as a committed back
 * gesture does. A screen unrelated to the last, such as another agent chosen
 * in the list, Settings or the new-agent page, fades through. While [back]
 * previews a gesture on the pane, the screen below, or [placeholder] where
 * that is the list, shows under it, and takes its place when back goes,
 * while the screen leaving plays out over it.
 *
 * The list-detail scene shows only the newest detail entry, so [strategy]
 * gives it stand-ins for the entries marked with [metadata], which all show
 * through one host. The host keeps the screen that is leaving until it has
 * gone, which keeps the entry's state until then, as a leaving scene does.
 */
@Stable
class DetailPaneTransitions(private val back: BackPreviewState, private val placeholder: State<@Composable () -> Unit>) {
    // Each stand-in, with the entry it stands in for.
    private val standIns: MutableMap<NavEntry<Destination>, NavEntry<Destination>> = WeakHashMap()
    private val host = movableContentOf { shown: Shown -> Host(shown) }

    /** [delegate], the list-detail strategy, with the detail pane's screens shown through the host. */
    fun strategy(delegate: SceneStrategy<Destination>): SceneStrategy<Destination> = SceneStrategy { entries ->
        val stack = entries.map { it.contentKey }
        with(delegate) { calculateScene(entries.mapIndexed { index, entry -> standIn(entry, stack, entries.getOrNull(index - 1)) }) }
    }

    /** The pane's content while no detail entry is open. */
    @Composable
    fun Placeholder() {
        host(Shown(null, emptyList(), null))
    }

    /** A stand-in for [entry], showing it on the back stack [stack], the content keys of its entries, over [below]. */
    private fun standIn(entry: NavEntry<Destination>, stack: List<Any>, below: NavEntry<Destination>?): NavEntry<Destination> {
        // The entries of the scene that back returns to are stand-ins already.
        if (entry.metadata[METADATA_KEY] != true || entry in standIns) return entry
        val shownBelow = when {
            below == null -> null
            below.metadata[METADATA_KEY] == true -> Shown(standIns[below] ?: below, stack.subList(0, stack.indexOf(below.contentKey) + 1), null)
            // Back to the list shows the pane's placeholder.
            else -> Shown(null, emptyList(), null)
        }
        val shown = Shown(entry, stack, shownBelow)
        val standIn = NavEntry<Destination>(navEntry = entry, content = { host(shown) })
        standIns[standIn] = entry
        return standIn
    }

    @Composable
    private fun Host(shown: Shown) {
        val transitions = rememberTransitions()
        val state = remember { SeekableTransitionState(shown) }
        val previewing = back.previewing
        // The screen a gesture started on, which shows the one below it until back has taken effect.
        val held = remember(previewing) { shown.takeIf { previewing } }
        val below = shown.below?.takeIf { previewing && shown == held }
        LaunchedEffect(shown, below, previewing) {
            when {
                below != null -> state.seekTo(0f, below)
                state.currentState == shown && state.targetState == shown -> Unit
                // Back has gone to the screen below, which shows in place, though its entry is made anew: the screen leaving
                // stays until it has played out, and then the screen takes its new entry where it is.
                state.targetState.isAgain(shown) -> if (previewing) state.animateTo() else state.snapTo(shown)
                // A cancelled gesture has settled, or the back stack has changed under one: what shows already matches.
                previewing || state.fraction == 0f && state.currentState == shown -> state.snapTo(shown)
                else -> state.animateTo(shown)
            }
            if (previewing && shown != held) back.handedOver()
        }
        val transition = rememberTransition(state, label = "detail pane")
        // Each screen coming in goes over the last, or under it when back reveals it.
        val zIndex = remember { floatArrayOf(0f) }
        transition.AnimatedContent(
            modifier = Modifier.clipToBounds(),
            transitionSpec = {
                if (back.previewing || targetState.isBackFrom(initialState)) {
                    backTransform(--zIndex[0])
                } else {
                    paneTransition(transitions).apply { targetContentZIndex = ++zIndex[0] }
                }
            },
            contentKey = { it.contentKey },
        ) {
            // The parts are the screens' own, as a gesture can take over the pane while a screen is still opening.
            val key = it.contentKey
            BackScreen(
                part = {
                    when {
                        held == null || !back.previewing -> null
                        // Opened again as back takes it away, it is back in place.
                        key == held.contentKey -> BackPart.Leaving.takeIf { shown == held || key != shown.contentKey }
                        key == held.below?.contentKey -> BackPart.Revealed
                        else -> null
                    }
                },
                popping = { transition.targetState.isBackFrom(transition.currentState) },
                preview = { back.preview },
            ) {
                if (it.entry != null) it.entry.Content() else placeholder.value()
            }
        }
    }

    private fun AnimatedContentTransitionScope<Shown>.paneTransition(transitions: Transitions): ContentTransform {
        val from = initialState.stack
        val to = targetState.stack
        return when {
            initialState.entry == null || targetState.entry == null -> transitions.fadeThrough()
            to.size > from.size && to.subList(0, from.size) == from -> transitions.sharedAxisX()
            else -> transitions.fadeThrough()
        }
    }

    /** What the pane shows: [entry] on the back stack [stack] over [below], or with none, the placeholder. */
    private data class Shown(
        val entry: NavEntry<Destination>?,
        val stack: List<Any>,
        val below: Shown?,
    ) {
        val contentKey: Any get() = entry?.contentKey ?: PLACEHOLDER

        /** Whether [other] is this screen with its entry made anew, as when the back stack changes. */
        fun isAgain(other: Shown): Boolean = other.contentKey == contentKey && other.stack == stack

        /** Whether going from [other] to this is going back, to a screen the other was opened over, or to the placeholder from the only screen. */
        fun isBackFrom(other: Shown): Boolean = when {
            other.entry == null -> false
            entry == null -> other.stack.size == 2
            else -> stack.size < other.stack.size && other.stack.subList(0, stack.size) == stack
        }
    }

    companion object {
        /** Marks the entries of the detail pane. */
        val metadata: Map<String, Any> = mapOf(METADATA_KEY to true)
    }
}

private const val METADATA_KEY = "org.halo.fleet.detailPane"
private const val PLACEHOLDER = "placeholder"
