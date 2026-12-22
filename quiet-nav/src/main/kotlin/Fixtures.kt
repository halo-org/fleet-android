package org.halo.fleet.quietnav

enum class Layout(val label: String) { Inline("Inline"), Ambient("Ambient"), Peek("Bottom peek") }
enum class Sample(val label: String) { Today("Today"), Long("Long lists"), Empty("Empty Ready") }
enum class Queue { Working, Snoozed, Settled }

data class Agent(
    val title: String,
    val role: String,
    val time: String,
    val icon: Int,
    val stalled: Boolean = false,
)

val pip = Agent("Pip", "Coordinator", "12m", R.drawable.ic_push_pin_filled)
val inky = Agent("Inky", "Illustrator", "5m", R.drawable.ic_push_pin_filled)

private val waiting = listOf(
    Agent("Review offline sync", "Android developer", "2m", R.drawable.ic_warning, stalled = true),
    Agent("Polish the app icon", "Designer", "18m", R.drawable.ic_edit),
    Agent("Draft release notes", "Writer", "1h", R.drawable.ic_menu_book),
)
private val active = listOf(
    Agent("Measure startup time", "Android developer", "8m", R.drawable.ic_code),
    Agent("Check contrast", "Designer", "24m", R.drawable.ic_photo_library),
)
private val later = listOf(Agent("Follow up on translations", "Writer", "in 3h", R.drawable.ic_menu_book))
private val archive = listOf(
    Agent("Clean up old builds", "Developer", "1d", R.drawable.ic_code),
    Agent("Export store artwork", "Designer", "2d", R.drawable.ic_photo_library),
    Agent("Update the changelog", "Writer", "4d", R.drawable.ic_edit),
)

private val backlog = listOf(
    "Test audio playback", "Update the quick start", "Audit app permissions", "Review the color palette",
    "Fix keyboard shortcuts", "Check offline drafts", "Tighten chat spacing", "Edit sign-in copy",
    "Trace memory use", "Refresh screenshots", "Test the share sheet", "Proofread the FAQ",
    "Check dark mode", "Revisit button labels", "Measure upload speed", "Review the roadmap",
    "Verify role defaults", "Sort saved searches", "Redraw toolbar icons", "Plan the next release",
).mapIndexed { index, title ->
    val (role, icon) = when (index) {
        1, 7, 11, 13, 15, 19 -> "Writer" to R.drawable.ic_edit
        3, 6, 9, 12, 18 -> "Designer" to R.drawable.ic_photo_library
        else -> "Developer" to R.drawable.ic_code
    }
    Agent(title, role, "${index + 2}h", icon)
}

// Like Fleet's section lists, these are disjoint. Pip is a busy pin, not a third Working row.
class Inbox(sample: Sample, created: List<String>) {
    val pins = if (sample == Sample.Empty) emptyList() else listOf(pip, inky)
    val ready = when (sample) {
        Sample.Today -> waiting
        Sample.Long -> waiting + backlog
        Sample.Empty -> emptyList()
    }
    val working = created.map { Agent(it, "Developer", "now", R.drawable.ic_code) } + active +
        if (sample == Sample.Long) List(22) { Agent("Test build ${412 - it}", "Developer", "${it + 1}h", R.drawable.ic_code) } else emptyList()

    fun rows(queue: Queue) = when (queue) {
        Queue.Working -> working
        Queue.Snoozed -> later
        Queue.Settled -> archive
    }
}
