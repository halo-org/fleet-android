package org.halo.fleet.ui.newagent

import org.halo.fleet.sync.RoleSummary
import java.text.Collator

/** Roles in the order the chooser lists them: by title, or by name without one, in locale order. */
fun chooserOrder(roles: List<RoleSummary>, collator: Collator = Collator.getInstance()): List<RoleSummary> =
    roles.sortedWith(compareBy(collator) { it.label })

private val whitespace = Regex("\\s+")

/** The roles that match every word of [query], ignoring case, in their name, title or description. */
fun List<RoleSummary>.matching(query: String): List<RoleSummary> {
    val terms = query.trim().lowercase().split(whitespace)
    return filter { role ->
        val text = listOfNotNull(role.name, role.title, role.description).joinToString(" ").lowercase()
        terms.all { it in text }
    }
}

/** Whether the chooser shows the role's name too, since its title is more than the name. */
val RoleSummary.showsName: Boolean
    get() = !title.isNullOrEmpty() && !title.equals(name, ignoreCase = true)
