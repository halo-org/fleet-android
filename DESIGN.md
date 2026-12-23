# Designing configuration screens

Roles, providers, plugins and the new-agent page configure things. They
should feel like Android Settings or a calendar event editor: calm, scannable,
and detailed only where you ask for detail.

- **Summary first.** A page opens with what matters at a glance: a title, a
  line of description and a few key facts. Detail sits one tap away, in a
  focused sub-screen, sheet or dialog.
- **Settings rows, not forms.** Each setting is a row: its label, and its
  current value summarised in one line (Model · openai:gpt-6, Tools · 7).
  Tapping it opens a focused editor: a dialog for one value, a sheet or
  dialog for a choice, a full-screen page for long text, JSON or a list.
  A switch can stay in its row.
- **Few, clearly titled groups.** Group related rows under short headings.
  Rare and advanced settings go last, or into an overflow menu.
- **Show values, not empty boxes.** A default is a value (“Default: High”),
  and an unset setting says “Not set”. Say each piece of helper text once,
  in the editor rather than on every row.
- **Never dump long content inline.** System prompts, configuration JSON and
  schemas show a two or three line preview that opens the whole.
- **One primary action** per screen, in a consistent place: the top app bar
  for Save, a filled button under the header for the page's main action.
  Destructive actions come last, quiet, and confirm first.
- **Typography and spacing carry hierarchy**, not borders and boxes. Use
  segmented groups of rows on a container background, headings in the
  primary color, and no field outlines on summary screens.
- **Problems lead to their place.** A row with a problem says it in the
  error color, and the editor it opens focuses the field at fault.

The workspace row opens a backend picker, then that backend's configuration
as settings rows. **Done** applies the selection. Roles also offer a shared
ID and **No workspace**. Provider access is a high-risk choice, read-only
after creation, separate from the checklist of backends for role tools.

# Long lists

Some lists can hold thousands of things, such as an agent's subagents.

- **One list, divided by subheadings.** Parts of one list by state, such
  as live and ended subagents, follow each other in a single list rather
  than tabs, so there is no tab to switch and a row that changes state
  moves within it. A quiet subheading starts each later part, and shows
  only while that part has rows.
- **Pages load on demand.** A list reads its newest page first and offers
  **Load more** at its end, disabled while a page loads, as Settled does.
  Nothing reads every page ahead, and nothing loads by itself as the
  reader scrolls, so the end of the list stays still and reachable.
  The first page of the next part follows the last page of the one
  before at once, even with rows in view, since nothing else would reach
  it. Only a list left with no rows, as its rows move to a part not yet
  read, reads its next page by itself rather than show **Load more**
  alone.
- **Follow only what is shown.** A long list follows its own stream of
  changes, narrowed as the list is, only while it shows and the app is in
  the foreground, and resumes where it was when it shows again. Nothing
  else follows those things, so a busy list costs nothing while no screen
  shows it, and however deep the back stack, the open streams are the
  agent list's, the screen's and the few conversations kept live.
- **Counts only where the server keeps them.** Without a count from Fleet,
  labels and menu items show none rather than counting what happens to be
  loaded.
- **Lead to long lists rather than embed them.** Where something relates
  to a long list, such as a tool call to the agents it created, it shows
  Fleet's count and one way to the list, the same whatever the count,
  rather than rows of the list: a row with the list's name, the count and
  a chevron, as a settings row leads on.
- **A narrowed list says so.** A list narrowed to part of itself, such as
  one call's subagents, keeps its title and names what narrows it under
  its top bar, as its source names it, in a selected input chip with a close
  icon, as Material shows an applied filter. Removing the chip shows the
  whole list in the narrowed one's place, so back still leads where it
  did.
