# Parity with Fleet Web

Each item is a behavior of Fleet Web (`fleet-web/`) that the Android app must have. The list follows fleet-web at 6cb2f96. An item is checked only when it is implemented, tested where it can be tested (unit or screenshot test), and verified on a build. The Android note after an item explains how the app adapts it. Where Fleet Web's README and its code disagree, the code wins, and the item says so. Quoted strings are Fleet Web's wording and should be kept unless a note says otherwise.

## Sign-in and session

- [x] A sign-in screen titled “Sign in to Fleet” asks for the admin token in a password field and has a **Sign in** button — Android: it also asks for the Fleet API base URL. The token is sent as `Authorization: Bearer` on every request, with no cookie session and no `POST /session` (tested, screenshot)
- [x] A rejected token (401) shows “That token is not valid.” — Android: check it with an authenticated read such as `GET /roles` before saving (tested, screenshot)
- [x] Any other sign-in failure, including a network error, shows “Could not sign in. Try again.” — Android: since the app connects directly, it says what went wrong instead: an unknown host, a refused or timed-out connection, an untrusted certificate, an address that is not a Fleet API or that redirects, or Fleet's own error message (tested)
- [x] A successful sign-in opens the app at its start (the new-agent page) — Android: it opens the agent list, the app's home, with **New agent** at hand. On windows wide enough for two panes, the new-agent page shows beside the list whenever nothing else is open, without being on the back stack, so a phone-sized window still shows the list alone. It does not take focus or raise the keyboard, and back from a screen beside the list returns to it (tested: an accepted token becomes the session; the signed-in app's back stack starts at the list; the page beside the list on a tablet and not on a phone; screenshots)
- [x] The server address must be HTTPS. Cleartext HTTP is allowed only after an explicit choice and only for a local address — Android: this is required by the Android brief, not by Fleet Web. HTTPS is assumed, typing `http://` is the choice, and it is refused outside this device and local networks (private, shared and link-local addresses, names without dots, and `.local`, `.lan`, `.home.arpa`, `.internal` and `.ts.net`). Off this device the form warns that the token is not encrypted (tested, screenshot)
- [x] The token and server address survive restarts — Android: the token is encrypted with an Android Keystore key and never logged or put in backups. Backups are off, `Session` prints no token, and the address and sealed token survive a new process (tested with a stand-in cipher, since Keystore runs only on a device) (device: sign in, force-stop Fleet in system settings and open it again; it opens signed in, on the agent list)
- [x] Any response with HTTP 401 and error code `sign_in_required` returns to the sign-in screen (tested) — Android: the sign-in form keeps the address and says “Fleet no longer accepts the saved token. Enter a new one.”
- [x] A 401 with any other code, such as `authorization_required` from a provider connection, is shown as an ordinary error and does not sign out (tested in `api.test.mjs`) (tested)
- [x] A 401 on a subscription goes to sign-in and ends that subscription without retrying (tested)
- [x] **Sign out** under Settings first turns off notifications for this device (unsubscribe, then `DELETE /notifications/devices/{id}`) and continues even if that fails — Android: it then forgets the stored token and returns to sign-in. There is no `DELETE /session`. It asks “Sign out?” first, and waits at most 10 s for Fleet (tested: the removal, and going on when Fleet fails)
- [x] Signing out leaves local drafts, draft image references and the unconfirmed send in place (Fleet Web does not clear them) — Android: keep them scoped to the server address they belong to. They are kept in a file named for the server address, which signing out does not touch, and signing out keeps the address for the sign-in form (tested)

## Connection, sync and reconnection

### Requests

- [x] Every request sends `Accept: application/json`, and sends `Content-Type: application/json` when it has a body (tested)
- [x] Error responses take their message from `error.message` in the JSON body, or fall back to “Request failed (<status>).”, and keep the status and `error.code` (tested)
- [x] An empty successful body (such as 201 or 204) reads as no data rather than as an error (tested)
- [x] Every read records the response's `Read-Revision` header with its data (tested)
- [x] Reads time out after 15 s (tested)
- [x] IDs the client creates (agent IDs, message IDs, upload IDs, notification device IDs) are random 128-bit numbers written in decimal (tested) — Android: all four come from `newId`, as Fleet Web's from a random UUID
- [x] Cursors, revisions and versions are compared as arbitrary-precision integers, never as floating-point numbers (tested with 39-digit values)

### Server-Sent Events framing

- [x] SSE lines may end in `\r\n`, `\n` or `\r`. A `\r` at the end of a chunk waits for the next chunk before the line is ended (tested with input fed one character at a time)
- [x] Lines that start with `:` are comments, such as heartbeats, and are ignored (tested)
- [x] `field: value` drops a single leading space from the value. A line without a colon is a field with an empty value (tested)
- [x] Several `data` lines are joined with `\n`, and preview text keeps its leading spaces and trailing newlines (tested)
- [x] `event` sets the event type, which defaults to `message`. `id` sets the event ID unless the value contains NUL (tested)
- [x] A blank line sends the event only when it has data, then resets the type and ID (tested)
- [x] An event cut off at the end of a stream is never sent, so a partial revision batch is never applied (tested)
- [x] The resume point advances only after an event with an `id` has been handled (tested) — Android: after it is passed on, in order, to the subscription's owner

### Resumable subscriptions

- [x] A subscription asks for `Accept: text/event-stream` and sends `Last-Event-ID` with the last applied revision when there is one (tested)
- [x] A successful response that is not `text/event-stream` counts as a failed connection and is retried (tested)
- [x] Each reconnect resumes from the last event ID received, not from the revision it first started at (tested)
- [x] Reconnection waits 500 ms first, doubles the wait after each failure up to 15 s, and goes back to 500 ms once a stream connects (tested)
- [x] A stream that receives no bytes for 45 s, heartbeats included, is dropped and reconnected (tested: a heartbeat at 30 s pushes the timeout back)
- [x] A subscription reconnects at once when the app returns to the foreground (tested) — Android: on the lifecycle ON_START of the screen that owns it (tested: the agent list stops at ON_STOP of the activity and resumes from its last revision at ON_START)
- [x] A subscription reconnects at once when the device regains network — Android: use the ConnectivityManager network callback — the list reconnects with a fresh grace period; the network callback needs a check on a phone
- [x] HTTP 400, 404 or 410 on a subscription is a reset: the client stops retrying and reports the status to whoever owns the subscription (tested with 404)
- [x] Cancelling a subscription, for example by navigating away, stops it and its retry timer straight away — Android: tie it to a coroutine scope that is cancelled with the screen or ViewModel (tested: the connection closes when its collector stops)

### Read revisions and merging

- [x] Each resource map keeps a revision for every record and a floor. A snapshot sets the floor to its revision, and an update at or below the floor is ignored, so a replayed update cannot bring back a resource that the snapshot no longer has (tested)
- [x] An update older than a record's own revision is ignored. Deletions are kept as tombstones with their revision (tested)
- [x] The agent collection merges list pages by each summary's `version`, so an older page cannot replace a newer update (tested)
- [x] A collection update merges `agents` and applies `removed` as tombstones at that revision (tested)
- [x] Deleted agent IDs are kept for the whole session and are never shown again, even if a later page, update or rebuilt list includes them (tested)
- [x] A summary whose `parent.agent` was deleted is itself treated as deleted, so late subagent summaries do not appear (tested)
- [x] Deleting an agent locally removes its known subagents recursively, and reports only the IDs that were newly removed (tested)
- [x] Conversation events merge by cursor. A history page records the range it covers (from its oldest cursor up to the cursor it was loaded before) with its read revision, and an update older than that page for an event inside the range is ignored. Later edits and deletions are kept (tested)
- [x] An event with `status: "deleted"` removes that event (tested)
- [x] Agent metadata (`agent`) and `activity` are each replaced only by an update whose revision is at least the one already held (tested)
- [x] Pending messages and pending tool calls are snapshot maps. A record whose status is no longer `pending` is removed (tested)
- [x] A message stops being pending once an `input` event with its `message_id` is loaded, even if the message update has not arrived yet (tested)
- [x] Pending messages are ordered by `position` (tested)
- [x] Metadata from the collection and from the agent's own stream is reconciled by `metadata_version`, not by collection version or read revision (tested)
- [x] An explicit `title: null` with a newer metadata version clears the title (tested)
- [x] Activity can arrive before metadata during start-up without being lost (tested)
- [x] Preview text never enters the durable event store (tested)

### Agent collection

- [x] The list loads `GET /agents?inbox=unsettled&direction=backward&limit=100` and then follows `next` with `&from=<next>` until every unsettled page has loaded (tested)
- [x] The collection subscription `/agents/subscription` starts after the first page, from the first page's revision, and handles only `update` events (tested)
- [x] When the list is rebuilt (on reconnect or retry), the deleted IDs are kept and the subscription resumes from the last applied collection revision, so deletions made in the meantime are learned (tested, and against the sandbox)
- [x] A reset of the collection subscription (400/404/410) reloads the list from scratch without resuming (tested)
- [x] A failure while loading list pages retries the whole list after 5 s (tested)
- [x] Collection updates re-render the open conversation when the agent is stalled, because a stalled subagent's summary carries the notice's reason. Before halo-org/fleet-web#60 they also re-rendered an open Trace, whose agent links read subagent summaries; Trace has none now (tested: a stall below gains the subagent's reason once its summary is read, and against the sandbox)

### Conversation streams

- [x] Opening an agent reads `GET /agents/{id}`, `/events?direction=backward&limit=100`, `/messages`, `/activity` and `/tool-calls` in parallel (tested, and against the sandbox)
- [x] The agent subscription `/agents/{id}/subscription` starts after the smallest of those five read revisions and handles `update` events (tested)
- [x] The preview subscription `/agents/{id}/preview/subscription` starts without `Last-Event-ID` and handles `preview`, `preview_block` and `preview_text` (tested, and against the sandbox)
- [x] When the preview stream goes offline, the preview is cleared (tested)
- [x] A 404 reset of the agent subscription means the agent was deleted: its tree is removed locally and the view leaves it (tested, and against the sandbox) — Android: the tree leaves the collection, whose removals close the agent screen
- [x] Any other reset of the agent subscription reloads the conversation from scratch (tested) — Android: the old conversation stays in view until the new one has loaded
- [x] At most three subscriptions are open: the collection stream always, plus the open agent's state and preview streams. Navigating away cancels the agent's two streams — Android: deliberately more, within fixed bounds, so that moving between agents is instant. HTTP/2 carries every stream on one connection, so a few more cost little. The open agent's two streams run between ON_START and ON_STOP or leaving its screen, as before. The session keeps the merged conversations of up to 8 agents and 20,000 loaded events in all (`ConversationCache`), forgetting the least recently viewed first but never an open or live one. While the app is in the foreground, the state streams (never the preview streams) of the 2 most recently viewed agents that are not on screen keep running. All of them stop in the background and resume after the revision each holds. Opening a cached agent shows it at once and resumes its state stream after that revision, with a fresh preview stream; a 400 or 410 reads it again while the cached conversation stays in view, a 404 deletes it, and deleted agents are forgotten (tested: leaving an agent closes its preview stream and hands its state stream to the cache; reopening, updates while live, resets, both limits, deletion and the foreground; and against the sandbox)
- [x] Subagent child pages (`GET /agents?parent={id}&limit=100&from=…`) merge into the same collection by summary version. As of halo-org/fleet-web#60, only the search for a stalled subagent's reason reads them, along stalled branches (tested)
- [x] A root agent's summary has `inbox`, `until` and `pinned`; a subagent's has `parent` and `state` (`working`, `idle` or `ended`) instead, and `since` is when it entered that state. Nothing reads a subagent's inbox, snooze or pin — Android: `AgentSummary` is a sealed type of `RootSummary` and `ChildSummary`, chosen by whether `parent` is sent, so inbox, snooze and pin code takes only root summaries. A state the app does not know reads as idle (tested)

### Connection status

- [x] The connection counts as live only when the collection stream is live and, once a conversation has loaded, its state stream is live too (tested, including a closing conversation's late report)
- [x] A device that reports no network counts as down even while streams look open (tested)
- [x] An interruption shorter than 4 s shows nothing (tested)
- [x] From 4 s the status reads “Reconnecting…”, or “Connecting…” if the app has never connected (tested, screenshot)
- [x] From 15 s it reads “Can’t reach Fleet. Retrying…” (tested). README disagrees: it says “Can’t reach Fleet” with Retry (screenshot)
- [x] At 15 s and beyond, a **Retry now** button appears only while the collection stream is not live. It reconnects the list and reloads the open conversation if that has not loaded (tested) — Android: shown for the list and reconnects it (screenshot). It and a regained network reload a conversation that has not loaded (tested)
- [x] Without network, once the 4 s grace period ends the status reads “You’re offline. Waiting for network…” (tested). README calls it “You’re offline” (screenshot)
- [x] Repeated reconnect attempts do not restart the timing of an outage that is still going on (tested)
- [x] Returning to the foreground, or regaining network, starts a new 4 s grace period (tested) — Android: ConnectionStatus restarts it on ON_START and on a new default network
- [x] The status is a small pill below the header. Quiet stages show a spinner and alert stages show a dot (screenshot) — Android: under the top app bar, with **Retry now** as a text button. Connecting and reconnecting are a quiet line with a small spinner and no container; lost and offline keep the pill
- [x] When the status clears after a problem was shown, screen readers hear “Reconnected” once — Android: a polite live region on a hairline node, since screen readers leave out nodes without size (tested: it says “Reconnected” for 3 s) (device: with TalkBack on, turn on airplane mode until the pill shows, then turn it off; TalkBack says “Reconnected” once)
- [x] On a phone, while the drawer is open the pill moves into the drawer below its header — Android: on phone layouts, show it on whichever screen is visible, including the agent list (screenshot) — Android: the list pane shows it, and a screen over the list shows it while the list is hidden
- [x] Errors that need the user, such as a conversation failing to load, show at once in the same place and replace connection messages — Android: a conversation that fails to load says so at once in place of the conversation, with **Retry** (screenshot), and the pill goes on reporting the connection above it
- [x] A conversation that is still loading after 1 s shows “Loading…”. This gives way to the lost and offline messages (tested, screenshot) — Android: in place of the conversation, hidden while the pill reports Fleet lost or offline. A conversation cached this session shows at once without loading, even while a reset reads it again (tested)
- [x] If the status's button had focus and disappears, focus moves to a nearby control (tested) — Android: to Settings in the list, or to the way back over it

## Writes

- [x] Each write is prepared once with a random `Idempotency-Key`. Retries reuse the same key, method, path, body and preconditions (tested)
- [x] Updates send `If-Match: "<version>"` and creates send `If-None-Match: *` where the API requires them (tested)
- [x] A write tries up to 3 times, with a 20 s timeout per try and waits of 400 ms and then 800 ms. A response below 500 is not retried (tested)
- [x] A request that failed with no response, or with a 5xx, is uncertain: the client keeps the exact operation so a manual retry repeats it, and never treats it as rejected (tested for sends, resumes, renames, deletions and roles)
- [x] A 4xx response is certain: the operation is dropped and a new attempt gets a new key (tested)
- [x] The latest unconfirmed send (new agent or message) is stored with its fingerprint, agent ID and exact operation, and survives restarts — Android: in app-private storage, written before the request starts (tested, also across a new process)
- [x] Retrying the unconfirmed send repeats it with the same IDs and key, so Fleet cannot create a duplicate (tested, and against the sandbox)
- [x] A plain send (with no delivery choice) retries the unconfirmed send in its original mode (tested)
- [x] Sending a different message while one is unconfirmed is blocked with “An earlier send is still unconfirmed. Retry it before sending a different message.” and a **Restore** action (tested) — Android: a snackbar
- [x] **Restore** puts back the unconfirmed message's text and images (and, for a new agent, its role and parameters) and opens the agent or new-agent page it belongs to (tested: the text and images go back into the draft, and the new-agent page takes back its role and parameters)
- [x] A send that fails with a 4xx other than 409 clears the unconfirmed send. A 409 keeps it (tested)
- [x] An unconfirmed send to an agent that turns out not to exist (404 on load) is dropped (tested)
- [x] Interrupts (`POST /agents/{id}/interrupts`), resumes, inbox changes, pins, titles and roles use idempotent writes (tested, and against the sandbox) — Android: stopping background work too
- [x] Agent deletion uses the same retry policy but sends no `Idempotency-Key`, relying on DELETE being idempotent (tested, and against the sandbox). README says that writes reuse idempotency keys — Android: a `WriteOperation` without a key
- [x] Provider, plugin and connection writes (`PUT`/`DELETE /providers/…`, `/plugins/…`, `/connections/…/credential`, previews, OAuth starts and callbacks) are sent once, without an idempotency key or automatic retry. README does not mention this exception (tested: they carry no key, and go through the single request rather than the retrying write)
- [x] Writes are never replayed automatically after an app restart or update. Only the user can retry them (tested: a new process reads the unconfirmed send back and sends nothing until the user retries)

## Agent list

- [x] The agent list shows root agents only. Subagents never appear in any section or among the pins, including when they arrive through live updates (tested) — Android: the list pane of a list-detail layout. It sits beside the conversation on wide screens and is a separate screen on phones (screenshot of the two-pane layout)
- [x] Pinned agents are shown first, then a divider, then the Ready agents (screenshot) — Android: at the top on the plain background, each with a small pin before its time and “pinned” in its state for TalkBack, then a thin inset divider and no heading; no tint, which would read as selected (tested, screenshot)
- [x] An agent is pinned when `pinned` is not null and its inbox is `pending` or `busy`. Pins are ordered by their `pinned` value, then by ID (tested)
- [x] A snoozed or settled pin leaves the pins, and a snoozed pin returns to the top when it wakes (tested)
- [x] Pins are hidden while another section is being shown (tested, screenshot)
- [x] **Working**, **Snoozed** and **Settled** sit at the foot of the list in a fixed order. Working and Snoozed show their counts and Settled has no count (screenshot) — Android: a Material 3 navigation bar at the foot of the list pane, with **Ready** first, an icon and a name for each, and the counts as badges. On a phone, where the list is the home screen, its top app bar is titled “Agents” in every section; beside the open screen on wide windows it has no title, as the bar names the section. TalkBack hears “Agents”, or the section's name, as the pane's title (tested, screenshot)
- [x] Choosing a section lists its agents instead of the Ready ones and marks the section as selected. Choosing it again returns to Ready. The section buttons never move (screenshot) — Android: as in any navigation bar, the chosen item reads as selected, choosing it again scrolls its list to the top, and Ready is chosen with its own item or with back, which returns to Ready before leaving the list (tested, screenshot)
- [x] Each visit starts with Ready — Android: each app launch — the choice survives rotation and process death, not a new launch
- [x] Within a section, agents are ordered by the second part of `position` (`<inbox>:<order>:<id>`), then by ID: descending for Ready, Working and Settled, and ascending for Snoozed (tested)
- [x] Stalled roots that need attention move to the top of Ready from whichever section they are in, newest `since` first then by ID descending, and return to their section once the stall clears. Pinned stalled agents stay among the pins (tested)
- [x] The Ready empty state says nothing while agents are pinned, while unsettled pages are still loading, or while there are no unsettled agents and Settled has not loaded (tested)
- [x] Once everything has loaded, an empty Ready list says “Nothing waiting for you”, or “No agents yet” when there are no root agents at all, settled ones included (tested, screenshot)
- [x] When no unsettled agents exist, the first Settled page is loaded automatically to decide between those two texts. README says that Settled loads only when first listed (tested)
- [x] Empty sections say “No working agents”, “No snoozed agents” and “No settled agents”. Settled says “Loading…” while it loads (tested, screenshot) — Android: after a failed first read Settled says nothing rather than “No settled agents”
- [x] Settled agents load when Settled is first shown, with `GET /agents?inbox=settled&direction=backward&limit=100`. **Load more** fetches the next page and is disabled while loading (tested, screenshot)
- [x] A failed Settled load shows “Could not load settled agents.” with **Retry** (tested, screenshot) — Android: inline in Settled, or in Ready while it decides the empty text, instead of a toast
- [x] Each row shows the agent's title on the first line, with the time beside it. The second line has a state dot and then, in order of priority: “Stalled”, “Waiting until <time>”, “Interrupting…” while an interrupt is pending, or the role's title (screenshot)
- [x] The time is how long the agent has been in its state (`since`), or how long until it wakes (`until`) when snoozed (tested)
- [x] Relative times read “now” under a minute, then `Nm`, `Nh` (under 24 h) and `Nd`. Future times read `in Nm`, `in Nh` and `in Nd`, rounded up (tested)
- [x] The full local date and time of a row's timestamp is available — Android: in the row's content description or a long-press tooltip — Android: the time's content description gives the full date and time, which TalkBack reads with the row (tested)
- [x] Relative times and deadline days refresh every 60 s, including the change of day at midnight (tested) — Android: each visible label waits exactly until its wording can change, and a deadline until local midnight, only while the app is started
- [x] The state dot's color reflects the inbox state (pending, busy, snoozed, settled) or stalled (screenshot) — Android: primary for ready, pulsing tertiary for working, outline for snoozed, secondary for settled and error for stalled. The dot shows only where it tells something the section does not: on stalled rows and on rows whose state differs from the section's, such as a working pin among the ready agents. Every row still states its state to screen readers
- [x] The open agent's row is marked as current — Android: selected state in the list pane, and the selected semantics (screenshot of the two-pane layout)
- [x] Rows are keyed by agent ID, so focus and scroll position survive updates — Android: LazyColumn keys and content types, with animateItem
- [x] If a focused row moves to a section that is not showing, focus moves to that section's button — Android: to its item in the navigation bar, Ready included; a row that is deleted takes focus nowhere, as on the web (tested)
- [x] While any agent is marked stalled, the control that shows the list gets a red dot and reads “Open sidebar, N stalled” — Android: a small badge with the count on the navigation affordance when the list pane is hidden (a dot with large text), with a content description that gives the count (screenshot) — Android: the back button of a screen over the list reads “Back to agents, N stalled”
- [x] The list can be hidden on large screens with Ctrl/⌘ B, and that choice is kept across launches — Android: a hide-list-pane control on expanded layouts, with the shortcut on hardware keyboards — Android: one toggle over the top bars' navigation slot at the window's top start, which stays put while the panes slide under it: **Hide agent list**, and while hidden **Show agent list** (with the stalled count, as “Back to agents” has), its icon crossfading between the two. A screen's own way back, such as a subagent's, follows it while the list is hidden (tested: one toggle in one place before, during and after the slide; keyboard order; screenshots); Ctrl+B does the same, kept in app-private preferences. With only the list open, it shows anyway (tested: the keys; screenshot of the button)
- [x] Settings and New agent are reachable from the list — Android: from the list pane's top bar or a FAB — Android: **New agent** is an extended floating action button above the navigation bar, which shrinks to its icon once the list scrolls, and Settings is the gear in the top app bar, alone in a compact bar on phones. Where the new-agent page already shows beside the list, **New agent** focuses its composer instead of opening another (tested, screenshot)
- [x] An agent deleted here or elsewhere leaves the list at once and never comes back (tested, and against the sandbox) — Android: an open agent screen closes too

## New agent

- [x] The new-agent page shows the selected role's title and description, the role's parameter fields, and the composer below them — Android: a new chat: the title and description sit quietly in the middle above the composer, the role is a chip in the composer's row of actions, and the parameters open from an **Options** chip there (a tune icon with how many are set, and a dot while a required one is missing) as settings rows in a sheet on phones and a dialog on larger screens. Each row sums up its value in a line and opens its editor (screenshots: `new_agent_*`, `new_agent_options_*`)
- [x] Roles come from `GET /roles`. Roles that are hidden or have an `error` are not offered. Role titles are taken from every listed role, hidden ones included — Android: `Roles.list` and `RoleList.Loaded.offered` (tested)
- [x] While roles load, the page shows “Loading roles…”. A failure shows “Could not load roles.” with **Retry**, and an empty list shows “No roles available.” — Android: Retry reads the roles again (tested); all three states (screenshot)
- [x] The initially selected role is the last role used to create an agent, if it is still offered, or else the first role — Android: kept per server address in app-private preferences (tested). Remembering it after a create is the composer's: it calls `NewAgentViewModel.created(role)`
- [x] The role button reads “Change role: <title>” for assistive technology and opens a role chooser titled “Choose a role” — Android: the role chip in the composer; the chooser is a modal bottom sheet on phones and a dialog on larger screens (screenshot of both). A swipe down that begins with the roles scrolled stops at their top, and only a new swipe closes the sheet (tested). TalkBack's reading needs a check on a phone
- [x] The chooser sorts roles by title (or by name when there is no title), using locale order — Android: `java.text.Collator` for the default locale (tested)
- [x] Each option shows its title, its name too when the title differs from the name ignoring case, and its description. The selected role is marked with a check — Android: the selected option is also tinted (tested, screenshot)
- [x] The search field (“Search roles…”) matches every whitespace-separated term, ignoring case, against name, title and description (tested)
- [x] With no match, the chooser says “No matching roles” (screenshot)
- [x] The chooser supports arrow keys, Home, End and Enter (which picks the first or selected match), and typing a character returns to search — Android: with a hardware keyboard. Down and Up move between options (Up from the search field goes to the last), Home and End go to the ends from an option, a printable character typed on an option goes into the search field with the caret after it, and Enter in the field picks the selected match or the first (tested)
- [x] The search field is focused on open only with a fine pointer — Android: do not open the IME automatically on touch devices; implemented as focusing it only when a hardware keyboard is attached (device: on a phone, open the role chooser; the on-screen keyboard stays down until the field is tapped. With a keyboard attached, typing searches at once)
- [x] Choosing a role closes the chooser, shows that role's parameters and returns focus to the role button — Android: once the sheet or dialog has gone, focus goes back to the role chip, which takes it only with a keyboard (tested)
- [x] Each role keeps its own parameter form during the session, so switching roles and back keeps the values entered — Android: forms live in `NewAgentViewModel`, which survives configuration changes, for as long as the session (tested)
- [x] Saving or deleting a role refreshes the role list and discards that role's form — Android: `NewAgentViewModel.roleChanged`, called by the role editor (tested)
- [x] **New agent with this role** on a role page selects the role and opens the new-agent page — Android: the button reads **New agent** under the role's title, and TalkBack reads “New agent with this role”. The new-agent page takes the place of the role screens over the list (tested)
- [x] Sending without a selected role focuses the role picker instead of sending — Android: a role is always selected once roles have loaded, and send stays disabled until then. If `newAgent()` still returns `NoRole`, the send reports `NeedsRole` and sends nothing (tested), and the composer focuses the role chip
- [x] Parameter values that fail to read block the send and report the first field with a problem — Android: `newAgent()` returns `Invalid`, the composer sends nothing and the options open (tested). The row of the field at fault, or of the group or list it is in, says the problem in the error color and takes focus (tested), and its editor focuses the field
- [x] On a successful create, the app remembers the role and opens the new agent at `#agent/<id>` — Android: navigates to it, replacing the new-agent destination in the back stack, and the new agent's composer takes focus if the new-agent one had it — Android: the composer reports the created agent and its role (tested), the role is remembered per server (tested), and the agent opens in the new-agent page's place, or beside the list where the page showed there, unless the reader has moved on meanwhile (tested)

### Parameter controls from schema

- [x] A field's label is the definition's `title`, else the schema's `title`, else its name. Its description is the definition's or the schema's `description` (tested)
- [x] The type is the single type other than `null`. A type that also allows null keeps the control of its type (tested, also here)
- [x] A schema with `enum`, or with `oneOf` whose entries all have `const`, is a choice. It uses option titles, or the const as text — Android: a row that opens a dialog of radio buttons, where choosing closes it; inside a page, such as a role's parameter target, an exposed dropdown menu (tested, screenshot)
- [x] A choice has a first option “Default”, or “Default: <title>” when the definition has a default. Picking it leaves the value unset (tested)
- [x] A saved choice that is no longer among the options is added, shown as JSON (tested)
- [x] A boolean is a switch. Left unset it shows the default, which is off when the schema gives none, and it always sends what it shows — Android: the whole row toggles it (tested)
- [x] An array with `uniqueItems` whose items are a choice uses a checkbox for each option, unless the saved value cannot be shown in option order, in which case it uses JSON — Android: a row that opens a dialog of checkboxes; inside a page, filter chips (tested, screenshot)
- [x] An array of strings, integers or numbers (not nullable and not choices) uses a multi-line field with one item per line (“One to a line”). Blank lines are skipped and items are trimmed. A saved list that would not read back unchanged uses JSON (tested)
- [x] A number line that does not parse fails with “Line N is not a whole number.” or “Line N is not a number.” (tested)
- [x] An object whose schema names properties and sets `additionalProperties: false` is a group with a field for each property. Required properties come first, and saved keys the schema does not name keep their own fields (tested, screenshot)
- [x] An array whose items are such objects is a list of entries, each with its fields, a remove button (“Remove <title> N”), and **Add** (“Add to <title>”) — Android: a page with a row for each entry, named by its first value, that opens a page of its fields with a quiet **Remove** (read “Remove <title> N”) at the end. **Add** opens the new entry (tested, screenshot)
- [x] An object with no `properties` whose `additionalProperties` is such an object is a set of named entries, each with a “Name” field. Missing names fail with “Enter a name.” and repeated names with “This name is used twice.” (tested, screenshot)
- [x] Removing an entry renumbers the rest and moves focus to the next entry's remove button, or to **Add** after the last one — Android: removing closes the entry's page, and the form asks for focus on the next entry's row or on Add (tested); the focus move itself needs a check with TalkBack or a keyboard
- [x] A string, integer or number uses a single field. Numbers get a numeric keyboard and honor `minimum`, `maximum` and `multipleOf` (integer step 1). Strings honor `minLength`, `maxLength` and `pattern` — Android: the messages are the app's, since Fleet Web uses the browser's, such as “Enter 500 or less.” and “Match the requested format.” (tested). Integers get the number keyboard and numbers the decimal one; whether it offers a minus sign depends on the keyboard
- [x] A `writeOnly` string is a password field. The formats `email`, `uri`, `date` and `time` get matching inputs — Android: keyboard types and date and time pickers, with a show/hide button, email and URI keyboards, and Material date and time pickers. Input kinds and checks are tested (device: in a role with `date` and `time` parameters, tap each field; the Material date and time pickers open and fill the field)
- [x] A string with a `text/*` `contentMediaType`, or whose saved value or default contains line breaks, uses a multi-line field (tested, screenshot) — Android: on a page of its own, as do lists of lines and JSON, while one-line values open in a dialog with Cancel, which puts back what the field held, and OK, which checks the value first (tested, screenshot)
- [x] An empty field's placeholder is the schema's default when that is a string or number, else “Not set”, or nothing when the field is required (tested)
- [x] An emptied nullable field sends `null` — Android: an emptied string field that cannot be null sends `""`, and an emptied number that cannot be null fails with “Enter a number.”, as in Fleet Web (tested)
- [x] Anything else, or a value the control could not show faithfully, uses a JSON field with the placeholder “JSON list”, “JSON object” or “JSON”, and errors “Enter valid JSON.”, “Enter a JSON object.” or “Enter a JSON array.” (tested)
- [x] When the definition's default would need a different control from the saved value, the field uses JSON (tested)
- [x] **Reset** (“Reset <title>”) appears only after a change and never on required fields. It returns the field to the default and leaves the value out (tested) — Android: in a dialog's buttons, a page's overflow menu, or beside a field within a page
- [x] Required fields show “Required” while they are missing and fail with “Enter a value.”. A required list may be emptied on purpose (tested, screenshot)
- [x] Under each field, a hint says what an empty field stands for: “Role default”, “Default”, “Not set”, “Empty list” or “Empty” (tested) — Android: within editors. A settings row shows the value it stands for instead, such as “Default: High”, “Default: 50”, “Not set”, “Required”, “Empty” or “Empty list”, and hides secrets (tested)
- [x] Only fields that were given a value are sent. A saved value that was not edited is sent exactly as it was (tested; also against the sandbox, which accepted an agent with every kind of parameter)
- [x] A field error is reported once on the field at fault and focuses it. Fields around it only add their names (“<title>: <message>”, and “<list title> N: …” inside entries) (tested, screenshot) — Android: the rows that lead to it show it too (tested)
- [x] A number field that is not finite fails with “Enter a number.” (tested)

## Conversation

### Loading and errors

- [x] Opening an agent already known to be deleted shows “This agent was deleted.” (tested, screenshot)
- [x] A 404 while loading shows “This agent could not be found.”, or “This agent was deleted.” if it is among the deleted IDs. Other failures show “Could not load this conversation.”. Both have **Retry**, except the deleted case (tested, screenshot) — Android: in place of the conversation
- [x] The composer stays in place while a conversation loads and cannot be used until Fleet says whether the agent takes messages — Android: the field and **Attach images** are disabled until the agent's metadata or summary is known (tested), and send until the conversation has loaded (tested)
- [x] The header shows the agent's title as soon as it is known, falling back to “Agent · <last 6 digits of ID>” — Android: the title is the newer of the collection summary and the agent's own metadata, and the fallback shows until either is known (tested). The web's “<title> · Fleet” tab title has no Android counterpart: the task keeps the app's name, and the screen's pane title gives TalkBack the agent's title as it opens
- [x] **Trace** in the header appears once the agent's metadata is known and shows whether it is on (screenshot) — Android: Trace is a secondary view. **Show trace** (or **Show chat** while in Trace) is a quiet item near the end of the agent's overflow menu, above **Delete agent…**, in the menu on every window size; a subagent's overflow offers only this item and, once it has subagents, **Subagents**. The bar has no line under the title: Trace is plain from its content. TalkBack hears “Showing trace” or “Showing chat”, and system back returns to chat before leaving the agent, Trace dimming with the gesture and crossfading to chat on release. The top bar's back arrow, “Back to chat” in Trace, does the same as system back, closing open details first (tested) (device: open Trace from the menu, swipe back slowly and cancel, then complete; Trace dims in place without shrinking, chat crossfades in, and a second back leaves the agent)
- [x] A conversation with nothing to show (no events, pending messages, work, background calls or stall) says “No messages yet” (tested, screenshot) — Android: a stall counts while the agent's activity reports one, until the stall notice exists

### Chat rendering

- [x] Chat shows `input` events as the user's messages, with their text and images (tested, screenshot)
- [x] In a user message, non-text blocks other than images are shown as `[type]` (tested)
- [x] Chat shows `model_response` events as agent replies, rendering only their text blocks as Markdown. A reply with no text shows nothing (tested, screenshot)
- [x] A finished reply has **Copy response**, which copies its text blocks joined by blank lines (tested, screenshot) — Android: the button shows, quietly, under every finished reply, so nothing moves when a newer reply arrives. A long-press on any finished reply gives a tick and a small menu with **Copy** and **Select text**, which shows the reply full screen to select from; screen readers get “Copy response” and “Select text” as actions on the reply (tested). A right click opens the same menu at the pointer, without the tick (tested) (device: long-press an earlier reply; a tick is felt, and **Copy** puts its text on the clipboard. Right-click it with a mouse; the menu opens at the pointer)
- [x] Chat shows a `tool_result` only when it has images, as an agent message labeled “Tool images” (tested, screenshot)
- [x] A `tool_call_detached` event shows nothing in chat, not even its images (tested)
- [x] A `compaction` event shows a small “Context compacted” marker (tested, screenshot) — Android: centred quiet text without lines or an icon, as is “Interrupted"
- [x] A `turn_end` with reason `interrupted` shows a small “Interrupted” marker. Other turn ends show nothing (tested, screenshot)
- [x] Tool calls, reasoning, models and subagents are never shown in chat (tested, and against the sandbox)
- [x] Messages that arrive live at the end rise into place (140 ms, 6 px). History, earlier pages and replacements appear without animation (tested: which messages rise) — Android: the motion follows the system animator scale; needs a look on a phone
- [x] A message that replaces its preview or pending bubble does not animate as new (tested)
- [x] Rendered messages are keyed by cursor and re-rendered only when their content changes — Android: LazyColumn keys and content types, with stable item models (tested: items of unchanged events are reused, and streamed text recomposes no other item)

### Markdown

- [x] Agent text renders as Markdown without line-break conversion (`breaks: false`) (tested) — Android: commonmark-java with GitHub tables, strikethrough, autolinks and task lists, drawn natively
- [x] Rendered Markdown keeps one spacing scale — Android only: body text at 1.5× line height; 12 sp between paragraphs; 24, 20 and 16 sp above headings by level and 8 sp below; 6 sp between list items, with each list's markers in one column as wide as its widest marker; 16 sp around code, tables, quotes and rules; nothing before the first block or after the last. The scale is in sp so it grows with the text, and messages sit 24 sp apart (screenshot: `agent_reading` at phone, tablet and 200% font)
- [x] Rendered Markdown is sanitized: no raw HTML, images, inputs, forms, buttons, video, audio or styles, and no `style`, `id` or `name` attributes — Android: render Markdown natively, never as HTML in a WebView. Model output is untrusted (tested) — Android: raw HTML is shown as literal text in place of DOMPurify, and Markdown images are dropped as DOMPurify drops them
- [x] Links open outside the app, without a referrer — Android: only `http`, `https` and `mailto` open, in the browser or a Custom Tab, never inside the app's process (tested: which links become links) — Android: an ACTION_VIEW intent in the browsable category; opening needs a check on a phone
- [x] Each code block has **Copy code** (screenshot)
- [x] Copy buttons show a check and “Copied” for 1.5 s. When copying is unavailable they say “Copy unavailable. Select the text to copy it.” — Android: the system clipboard, keeping the in-app confirmation (Android 13+ also shows its own) (tested: the clipboard gets the text, and the button reads “Copied” with a check for 1.5 s)
- [x] Code blocks and tables scroll sideways without blocking vertical scrolling of the conversation — Android: each on its own horizontal scroll state inside the list (tested: a sideways swipe scrolls a wide code block and an upward swipe on it scrolls the list)
- [x] Text in messages can be selected — Android: one SelectionContainer per message (tested: a long-press on a reply selects a word and shows its handles)

### Images

- [x] Image blocks (`{type: "image", blob_id}`) in user messages, tool results and Trace load from `/blobs/{id}`. Only IDs of 1 to 39 digits are accepted, and others are skipped (tested) — Android: authenticated with the Bearer header, decoded off the main thread and downsampled — Android status: chat and Trace share the blob ID check (tested: blob IDs, Trace detail images). Animated GIF and WebP images play as `AnimatedImageDrawable`s, and hold their first frame when the system removes animations (device: send an animated GIF; it plays in chat, in Trace and full size)
- [x] Images load lazily, are described as “Attached image”, and show “Image unavailable” when they fail (screenshot) — Android: fetched as their item is composed, decoded with ImageDecoder off the main thread, downsampled, and kept in a 32 MB memory cache
- [x] Tapping an image opens it full size — Android: an in-app viewer rather than a browser tab: a full-screen dialog that zooms with a pinch around the fingers or a double tap, pans without leaving the image's edges, and follows predictive back (device: open an image in chat, pinch and pan it, double-tap in and out, then swipe back slowly and cancel, then complete; the image shrinks with the gesture and closes)
- [x] An image finishing loading while following keeps the view at the end — Android: following reacts to any layout change (tested: an item that grows at the end keeps the end in view)

### Older history

- [x] When the first page has 100 events, **Load earlier** appears at the top of the conversation (tested) — Android: earlier history loads by itself as the top comes into view, with a progress pill
- [x] **Load earlier** fetches `/events?direction=backward&limit=100&from=<oldest cursor>` and is disabled while loading (tested)
- [x] Loading earlier history keeps the reader's place: it keeps the same Trace row in view, or keeps the distance from the bottom in chat (tested: the list keeps the item in view, even at the very top) — Android: chat and Trace are both LazyColumns keyed by row; tested in chat
- [x] Loading earlier history stops any glide in progress — Android: chat and Trace stop the glide when their oldest item changes, and a stopped glide leaves the view where it was (tested)
- [x] Earlier results can finish background calls but never start them, and the chat hint hides if none remain (tested)
- [x] A failure shows “Could not load earlier messages.” with **Retry** (tested, screenshot) — Android: in the pill over the top of the chat, not a toast
- [x] Pages merge into a sparse history by cursor. Calls and results outside the loaded history stay visible and join up when earlier history loads (tested)

### Previews and streaming

- [x] A `preview` event replaces the preview when its status is `streaming` or `compacting`, and clears it otherwise. It also clears the current block
- [x] A `preview_block` event (only while streaming) selects the block at `index`. With a `type`, it starts that block fresh (empty `text`, `input` and `content`), replacing any block with the same index (tested)
- [x] A `preview_text` event appends raw text to the selected block: to `input` for `tool_call` blocks (partial JSON), to `content` for `provider_tool_call` blocks, and to `text` otherwise (tested)
- [x] `preview_block` and `preview_text` are ignored while compacting (tested)
- [x] A preview is discarded once a loaded event has a cursor after the preview's `input_cursor` and is a `model_response`, `compaction` or `turn_end`, or is of any type while compacting. This holds whether the event comes from a page or an update, and whichever stream arrives first (tested)
- [x] A compacting preview survives a stale interrupt update and ends only with a later `preview` that clears it (tested)
- [x] Chat shows the streaming preview's text blocks, sorted by index, as an agent reply in progress (“Agent response in progress”), without a copy button (tested, screenshot)
- [x] Streaming appends text without recomposing the whole conversation — Android: only the preview item recomposes for each token (tested: composition counts while 20 tokens arrive)
- [x] Trace never shows a preview that a committed event has made obsolete (tested)

### Working indicator and compaction

- [x] The agent counts as working when its turn is `active`, a synchronous tool call is pending, a preview exists, or an interrupt is pending. Async calls alone do not count (tested)
- [x] The indicator reads “Interrupting…” while an interrupt is pending, “Compacting context…” while compacting, and otherwise “Working…” (tested, screenshot)
- [x] In Trace, the indicator names running synchronous tools: “Running <tool>…” for one and “Running N tools…” for several (tested)
- [x] The indicator hides while the activity is already visible (a preview in chat, or a streaming, generating or running synchronous row in Trace), unless an interrupt is pending or the agent is compacting (tested)
- [x] A call Fleet reports pending and async does not count as a running synchronous row, even when it was made synchronous and then detached (tested)
- [x] “Compacting context…” shows in both chat and Trace, including while the next message is still pending (tested; screenshot in chat)
- [x] A stall notice takes the indicator's place — Android: the indicator hides while the activity reports a stall (tested), and the stall notice shows above the composer (screenshot)

### Pending messages

- [x] Steering messages that are not consumed yet appear at once at the end of the chat as the user's messages, with images, keyed by message ID so they stay in place (live ones rise in) (tested, screenshot)
- [x] In Trace, pending steering messages show as “Pending” lines with up to 400 characters of text (tested, screenshot)

### Scrolling and following

- [x] A conversation opens following its end (tested)
- [x] While following, new content keeps the end in view until the newest response would start above the viewport. The view then stops at the top of that response (16 px above it) and stops following (tested)
- [x] A step of up to a quarter of the viewport height is applied at once. A larger step glides, or stays put when the response's start is already within two thirds of the viewport (tested)
- [x] Following never scrolls back up when content shrinks (tested)
- [x] A glide eases out (cubic) and reaches its target, even a moving one such as a streaming reply, in 320 ms (tested)
- [x] Scrolling by the reader, or focus moving the view, ends a glide and leaves the view where they put it — Android: the reader's scrolling and flinging end a glide, and so does keyboard focus bringing an item into view, which chat and Trace hear through their `BringIntoViewSpec` (tested)
- [x] Scrolling up by more than 1 px stops following. Coming within 2 px of the end resumes it — Android: through nested scrolling (tested)
- [x] Opening a Trace row stops following and any glide (tested) — Android: selecting a row, which opens its details, stops following
- [x] The latest button (“Scroll to latest”) shows when the view is more than 80 px from the end, and glides to the end and resumes following — Android: a small floating button 80 dp from the end (screenshot; tested: it goes to the end and new content follows)
- [x] Sending a message glides to the end and resumes following — Android: a send that starts asks chat or Trace, whichever shows, to glide to its end and follow (tested)
- [x] When the keyboard or composer resizes the view, a following view stays pinned to the end without animation — Android: IME insets with `imePadding`; a resized following view jumps to its end (device: at the end of a long conversation, tap the composer; the last message stays just above the keyboard as it rises, without a glide)
- [x] With reduced motion, glides become instant jumps — Android: glides follow the animator duration scale, and a scale of 0 jumps (tested)

### Reading position

- [x] Leaving an agent remembers, for the session, its mode (chat or Trace), its open Trace rows (Android: the selected row, whose details open again), how much history was loaded, whether it was at the end, its scroll offset and the anchor element at the top (tested). As of halo-org/fleet-web#60 it keeps no focused subagent link, since Trace has none, but the call whose **Subagents** had focus (below)
- [x] Returning to the agent reloads its data, loads history back to the remembered oldest cursor, reopens the same rows and restores the position (tested)
- [x] A conversation left at its end reopens at its end, including anything new (tested)
- [x] Focus returns to **Subagents** in a call's details on coming back from the call's Subagents page, as of halo-org/fleet-web#60, where Fleet Web returned focus to the subagent link it was on before. Fleet Web loads earlier history first if the call has left the loaded history meanwhile — Android: in the details pane and the details sheet, also when the window changed between them meanwhile, in place of the first focus the details would otherwise take (tested)
- [x] After a restore, focus goes to the header title if it is nowhere else — Android: once chat or Trace is placed, keyboard focus goes to the top app bar's first control when nothing in the app has focus; TalkBack announces the screen's pane title (device: with a keyboard on a phone, open an agent from the list with Enter; its back button is focused. With TalkBack, the agent's title is spoken as it opens)

## Composer

- [x] The composer is a multi-line field with a 200,000 character limit. Its placeholder is “Describe your task…” on the new-agent page and “Send a message…” in an agent (screenshot) — Android: up to eight lines, then it scrolls
- [x] Drafts are saved per agent (and for the new-agent page) on every change and when the app goes to the background, and are kept across restarts — Android: in app-private storage, written off the main thread (tested: every change is saved, so going to the background loses nothing)
- [x] An emptied draft is removed (tested)
- [x] A draft is restored when its agent is opened (tested: a new process reads drafts back)
- [x] Subagents have no composer, and their drafts are neither shown nor saved — Android: the agent screen shows no composer for a subagent (`isSubagent`), in chat or Trace, so no draft is made (screenshot of a subagent)
- [x] A deleted agent's draft is removed (tested)
- [x] The composer shows the agent's role title as a link to its role page, from the agent's metadata or else its list summary — Android: a chip beside the composer's actions that opens the role page over the agent, with the click label “Open role” (tested, screenshot)
- [x] Sending trims the text. Text, images or both may be sent, so image-only messages work (tested, and against the sandbox)
- [x] Sending is blocked while another send is in progress, while uploads are unfinished, in a subagent, or before the agent has loaded (tested) — Android: a subagent has no composer, and send is disabled until the conversation has loaded
- [x] A new agent is created with `POST /agents` and `{id, role, parameters, title, message: {id, mode, content}}`. The title is the first message on one line: whitespace and control characters collapse to single spaces, the line is trimmed, and it is cut to 100 characters (code points). It falls back to “Image” for an image-only message and “Message” otherwise (tested)
- [x] A message to an existing agent is sent with `POST /agents/{id}/messages` and `{id, mode, content}`, where the content is a text block followed by image blocks (tested)
- [x] On success, the draft is cleared only if it still holds the sent text, the attachments that were sent are removed, and the unconfirmed send is cleared (tested)
- [x] On failure the composer shows “<error message> Your draft is kept.” with **Retry**. Nothing is shown if the agent has been deleted in the meantime (tested, screenshot) — Android: a snackbar. Network failures read “Could not reach Fleet.” or “Fleet did not answer in time.”
- [x] Short messages appear as one at a time at the composer, with a dismiss button (“Dismiss notification”). They hide after 6.5 s, or 12 s when they have an action, and any about a deleted agent are removed — Android: a Snackbar with matching durations (tested, screenshot) — Android: floating above the composer, and longer when accessibility settings ask for more time

### Keyboard

- [x] Ctrl/⌘ Enter sends (tested)
- [x] Alt Enter queues for the next turn (when queueing is available) (tested) — Android: otherwise it sends
- [x] Enter sends with a fine pointer and inserts a newline on touch devices. Shift Enter always inserts a newline. Nothing is sent while an IME is composing — Android: the soft keyboard's Enter inserts a newline. Hardware-keyboard Enter sends (tested) — Android: telling a hardware keyboard from the on-screen one needs a check on a phone
- [x] Pressing send keeps the on-screen keyboard open when the composer had focus — Android: sending never disables the field or takes its focus, and a created agent's composer takes focus (device: type a message with the on-screen keyboard and press send, in an agent and on the new-agent page; the keyboard stays up)

### Steering, queueing and interrupting

- [x] A message sent while the agent works steers the current turn (`mode: "steer"`). A plain send uses steer (tested, and against the sandbox)
- [x] While the agent is interruptible and the message can be sent, a clock button beside send (“Queue for the next turn (Alt Enter)”) sends with `mode: "queue"` (screenshot, and queueing against the sandbox) — Android: a tonal icon button labeled “Queue for the next turn”
- [x] Holding the send button for 400 ms (canceled by moving more than 10 px) opens a delivery menu with **Steer** (“Join the current turn”) and **Queue** (“Send after this turn”). The menu can be chosen by sliding onto an option and releasing, or by releasing and then tapping — Android: long-press on send, with the platform's long-press timeout and touch slop and a long-press haptic, and slide-and-release onto an option, which ticks as the finger reaches each one. The menu opens right above send, on its end edge, even with the keyboard up (tested, screenshot) (device: while an agent works, hold send; a tick is felt and the menu opens. Slide onto Queue and release, then try again releasing first and tapping Steer)
- [x] Right-clicking send, or pressing the context-menu key, opens the same menu — Android: a right click with a mouse, trackpad or stylus button opens it without sending, and the context-menu key or Shift+F10 on hardware keyboards. A right click never sends or interrupts, even when there is no menu (tested) (device: while an agent works, right-click send with a mouse, then focus send and press the menu key and Shift+F10; each opens the menu)
- [x] Send describes itself as “Send now. Hold for steer or queue.” while the choice is available — Android: in its content description and with an accessibility custom action for each option (tested)
- [x] Escape or a tap outside closes the delivery menu, and focus returns to the composer if it had focus — Android: Escape, back and a tap outside close it; a menu opened by touch does not take focus, so the keyboard stays up (device: open the menu with the keyboard up and tap outside; the menu closes and the keyboard stays. With a hardware keyboard, open it with Shift+F10 and press Escape; focus is back in the field)
- [x] Queued messages stack above the composer as single lines with a clock, showing up to 400 characters of text, and “1 image” or “N images” and “1 attachment” or “N attachments” for other blocks, until their turn starts (tested, screenshot) — Android: beyond three and a half lines, or with less room, the stack scrolls, showing the newest by the composer and fading the half line above (tested, screenshot `composer_queued_many`)
- [x] With an empty composer, no attachments and an interruptible agent (an active turn or a pending synchronous tool call), send becomes **Interrupt agent** with a stop icon (tested, screenshot)
- [x] Interrupt shows “Interrupting…” and is disabled while an interrupt is pending, whether from this client or from activity. Typing switches back to send, and clearing the field switches back to interrupt (tested, screenshot)
- [x] A pending interrupt does not block sending content (tested)
- [x] Interrupting sends `POST /agents/{id}/interrupts` with `{"include_async_tool_calls": false}`, which leaves async calls running. A failure shows its message (tested, and against the sandbox)
- [x] Send is disabled with no content, while sending or while uploads are pending. Images make the composer send rather than interrupt, even while they upload (tested)

### Image attachments

- [x] Images can be attached with a button (“Attach images”), by pasting, or by dropping onto the composer — Android: the system photo picker, pasting image content from the clipboard or keyboard (rich content receiver), drag and drop on large screens, and images shared to the app (opening the new-agent page, or attaching to the one beside the list), all read as streams through the content resolver (device: attach with the button, paste a copied image, insert a GIF from the keyboard, drag an image from Files on a tablet, and share an image from Photos; each becomes a tile that uploads)
- [x] Only PNG, JPEG, GIF and WebP are accepted: “Attach a PNG, JPEG, GIF, or WebP image.” (tested)
- [x] Each image must be between 1 byte and 10 MiB: “Images must be between 1 byte and 10 MiB.” (tested)
- [x] A message can have at most 20 images (“You can attach up to 20 images.”) and 40 MiB in total (“Images can total up to 40 MiB per message.”) (tested)
- [x] Two uploads run at a time, and the rest queue (tested)
- [x] An upload creates `POST /uploads` with `{id, media_type, size}`, reads the accepted offset with `HEAD /uploads/{id}`, sends 1 MiB `PATCH` chunks with `Content-Type: application/offset+octet-stream` and `Upload-Offset`, then calls `POST /uploads/{id}/complete` and gets a `blob_id` (tested against a local server, and against the sandbox)
- [x] Each upload request times out after 30 s (tested)
- [x] An upload tries 3 times. Retries happen after network errors, 5xx and 409. They resume from the server's accepted offset (from `HEAD`) and keep the same upload ID, so lost acknowledgements and an uncertain completion do not resend bytes (tested)
- [x] An `Upload-Offset` that is missing, not a whole number or larger than the file fails the upload with “The server returned an invalid upload offset.”. A chunk that is not fully accepted fails with “The server did not accept the complete chunk.” (tested)
- [x] Validation failures (4xx other than 409) are not retried (tested)
- [x] An invalid `blob_id` from completion fails the upload (tested)
- [x] Each tile shows a preview and “Uploading N%” while uploading, the error when the upload failed, or the image's name once ready (screenshot) — Android: a rounded thumbnail of the picked file, or Fleet's copy for a restored image, with a progress ring and percentage over it while uploading, an error mark that retries it with the error in words below the row, and the name as its description
- [x] A failed tile has **Retry** (the same upload resumes) and every tile has a remove button (“Remove <name>”) (tested, screenshot)
- [x] Removing an image cancels its upload and sends `DELETE /uploads/{id}` (tested)
- [x] Attaching and the attachment tiles are disabled while sending (tested)
- [x] Completed image references (type, blob ID, name, size) are saved with the draft and survive restarts. Image bytes are never written to storage — Android: keep only references. Unfinished uploads keep their source only while the app process lives, or by URI permission (tested)
- [x] Restored references show as ready, using the server's copy (tested)
- [x] A deleted agent's saved images are forgotten and their uploads canceled (tested)

## Trace

### Row model

- [x] Trace is a compact timeline built from events, pending tool calls, the preview and activity, and, as of halo-org/fleet-web#60, Fleet's count of the agents each call created in place of child summaries. It never changes the stored events (tested)
- [x] Each `model_response` block becomes its own row in block order: text, reasoning, tool call, provider tool call, or an unknown block shown with its type (tested)
- [x] An empty `model_response` shows “No visible output” (tested)
- [x] An `input` row shows the message text, or “Empty message” (tested, screenshot)
- [x] A `turn_end` row shows “Turn completed”, or “Interrupted” with a stop symbol (tested, screenshot)
- [x] A `compaction` row shows “Context compacted” and “Through event <last_event> · N retained inputs”. It does not replay retained inputs or pending calls as new activity (tested)
- [x] Unknown event types show their type and stay inspectable as JSON (tested)
- [x] Row keys stay stable: `tool:<call id>`, `provider:<call_id>`, `event:<cursor>:<index>` and `event:<cursor>`. Preview rows are keyed `preview:<input cursor>:<index>`, and the committed row takes over that preview row's open state (tested) — Android: its selection, so open details stay open as the response commits
- [x] Every row has a kind label: “Your message”, “Agent response”, “Reasoning”, “Tool call”, “Provider tool”, “Context compacted”, “Turn ended” or “Event” (tested: in rows' accessible names)
- [x] A text row's summary is the text on one line, or “Writing…” while streaming, or “Empty response” (tested)
- [x] A reasoning row uses `content` or `text`, and starts collapsed. Its summary is “Thinking…” while streaming with no text, “Reasoning hidden by provider” when only redacted content exists, or “No reasoning text” (tested)
- [x] A provider tool row shows the tool's name, its content as the summary, and the status “Running on provider” while streaming or “Ran on provider” otherwise. It never waits for a Fleet result (tested)
- [x] Summaries collapse whitespace and are cut to 240 characters with “…” (tested)

### Tool calls and results

- [x] Each tool call has its own row, and its result attaches to it when it arrives (tested)
- [x] A tool row's status is “Completed”, “Tool error” (`is_error`), “Preparing call” (generating in the preview), “Running” (pending), “Stopping”, or “Result unavailable” when there is no result and no pending record. A call is never shown as running without a pending record (tested)
- [x] A loaded result takes precedence over a stale pending snapshot (tested)
- [x] A call is “Stopping” when the call itself has an interrupt pending, or when the turn has one and the call is synchronous or the interrupt includes async calls (tested)
- [x] The same tool row (same key) carries through the preview, pending and result stages (tested)
- [x] A result whose call is outside the loaded history shows as a row at the result's place, named from the pending record when there is one. It moves to the call's place when earlier history loads, without changing identity (tested)
- [x] Pending synchronous calls outside the loaded history show without invented arguments: “Call <id> · earlier call not loaded”. Pending async calls outside it appear only in the running list (tested)
- [x] Deleting a call keeps its result visible as an orphan (tested)
- [x] A tool row's outcome is the result summary: its text on one line, or a short summary of structured output (“Empty”, “Empty list”, “Empty text”, or `name value` pairs), or “Tool returned an error”, or “No output”. Errors are prefixed “Error · ” (tested)
- [x] A tool row's argument summary uses the first of `command`, `cmd`, `path`, `file_path`, `filename`, `query`, `url`, `pattern` or `title`. Otherwise it lists up to 12 `name value` pairs separated by “ · ”. JSON strings are parsed, and partial JSON is shown as written (tested)
- [x] A row with no familiar argument is summarized by its names and values (tested: “role helper · prompt Check it · images empty list”)

### Toolkit aliases

- [x] A call to a toolkit's tool is labeled `<toolkit> · <tool>` everywhere: preview, history, orphan results, pending rows and the running list (tested)

### Expansion details

- [x] Rows expand inline to show details, which are built only when first opened — Android: rows stay dense single lines and never expand. Tapping one selects it, highlights it and opens its details: in a bottom sheet on phones and narrow windows, which starts partway up, drags to full height, scrolls inside and closes with back (a swipe down that begins with the details scrolled stops at their top, and only a new swipe moves the sheet, as the system's sheets do; tested); or in a pane beside Trace, with **Close details**, wherever the agent's screen is at least 720 dp wide. Where the agent list leaves too little room, it steps aside while the pane shows, and **Show agent list** closes the details. Back closes the pane before it leaves Trace. Details are built only while open, another row replaces them, and they close when their row goes (tested, screenshots of the phone sheet and the tablet's three panes)
- [x] A tool row's details show Arguments (“Arguments · generating” while streaming), with “Not in the loaded history. Load earlier messages to see them.” when unknown and “Waiting for arguments…” while empty (tested, screenshot)
- [x] Results show as “Result”, or “Error” for errors, with “No output” when empty. Structured output shows as its own “Structured output” section (tested, screenshot)
- [x] Without a result, details say “Running…”, “Stopping…” or “Result unavailable” (tested)
- [x] Other rows show their content under their kind label. Input, response and reasoning text keep its line breaks as prose. Provider tool rows say “Running on provider…” while streaming, or “No readable content from provider” (tested)
- [x] A tool's text output is shown as the tool wrote it, in a monospaced block (screenshot) — Android: wrapped rather than scrolled sideways, so a huge line cannot exceed layout limits
- [x] Text over 12,000 characters shows an excerpt with “Show all N characters” (with a thousands separator), and focus moves to the full text — Android: the excerpt is all that is laid out until asked for; the button passes keyboard focus to the full text (tested)
- [x] Copy controls are “Copy arguments”, “Copy result”, “Copy structured output” and “Copy content”. Copying always gives the full content, and JSON for structured values (tested: what each section copies, and that the button puts it on the clipboard)
- [x] A metadata line shows “Call <id>”, “Async”, “Provider call <id>”, the model ID from provenance, and “Events <cursors>”, separated by “ · ” (screenshot)
- [x] **Raw events** shows the row's event and result exactly as received, as pretty JSON, under the title “Events <cursors>” — Android: a full-screen dialog with selectable monospaced text and **Copy events** (tested)
- [x] Streamed argument text appends in place, so any selection is kept — Android: the row and its text keep their place in composition as the text grows, so a selection's offsets stay valid (device: open a tool row's details while its arguments stream, select part of them, and watch the selection stay as text arrives)

### Argument and structured value views

- [x] Objects passed as arguments, and structured output, read as named values. Short values come first and sit beside their names. Longer text, lists and records go below (tested, screenshot)
- [x] A value counts as long when it is text over 80 characters or containing a newline, a non-empty object, a list of more than 12 items, a list with non-scalar items, or a list whose items joined with “, ” exceed 80 characters (tested)
- [x] Short lists of scalars show as separate items. Text that is empty or has leading or trailing spaces is quoted. Non-string scalars use the code face, so `5` and `"5"` look different (tested, screenshot)
- [x] Empty lists read “Empty list” and empty objects read “Empty” (tested)
- [x] Lists and records show their first 50 rows, then “Show more (N left)”, which reveals 500 more each time and moves focus to the first revealed row (tested)
- [x] Layout stops after 1000 rows per value, or deeper than 4 levels, and the rest is shown as JSON (tested: depth; the row budget follows Fleet Web's code)
- [x] Long text inside values uses the same 12,000-character excerpt rule (tested)
- [x] Copying still gives the value's JSON (tested)

### Turn markers, open rows and focus

- [x] Turn ends and compactions are small markers in Trace (screenshot)
- [x] Open rows stay open through live updates, through switching between chat and Trace, and when leaving and returning to the agent (tested) — Android: the selected row stays selected, and its details follow live updates, such as a result arriving, without closing. They hide with chat and show again with Trace
- [x] Rows are keyed so focus stays on the same row as updates arrive — Android: the LazyColumn is keyed by row (tested: the selected row's details follow updates) (device: with TalkBack, put focus on a running tool row and let it finish; focus stays on that row)
- [x] A row's accessible name joins its kind, name, status, summary, subagent count and outcome, as “… · 3 subagents · …” as of halo-org/fleet-web#60 — Android: merged semantics on the row header (tested)

### Subagent links

These items follow halo-org/fleet-web#60 as merged at 461d7c6, which, with halo-org/fleet#84, replaces Trace's links to the agents each call created with Fleet's count of them and a way to the call's subagents. Trace reads no subagents at all, so an agent with thousands opens Trace as quickly as one with none.

- [x] Opening Trace reads no subagents: no `GET /agents?parent=<id>` when Trace opens, when it shows again or when a stream starts afresh, and no “Could not load all subagents.” (tested: the reads made while Trace opens and switches)
- [x] Each tool call's count of the agents it created comes from Fleet, never from counting collection updates or child summaries: `subagents` on pending and resolved records of `GET /agents/{id}/tool-calls` and of the agent's subscription, and the `subagents` map beside each settled `model_response` in `GET /agents/{id}/events` pages. Events of the subscription carry none and change none. Zero is left out everywhere. For each call the count read at the highest revision wins, the `Read-Revision` of a tool calls read or events page against the `id` of the subscription update that changed the call — Android: `Conversation` keeps each call's count with its revision beside the tool call records, so a count survives the call resolving, and publishes a new snapshot only when a count changes (tested: tool calls reads, updates and pages in either order, a resolved call, a call outside loaded history, a page that leaves a call out, stream events)
- [x] A tool row whose call created agents shows “1 subagent” or “N subagents” where the agent count showed, live while the call runs and final once it resolves, for calls in loaded history, calls whose history loads later, and running calls outside it. Matching is by call ID only (tested, screenshot) — Android: a small tonal label before the outcome, whose background reaches past its text without taking room, so a row is as tall before a count arrives as after and never jumps (tested: the row's bounds with no count, one, and twelve)
- [x] A call's details offer **Subagents** when its count is above zero, which opens the Subagents page for that call, and list no agents. There is no shortcut to a lone subagent, so every count leads the same way — Android: a row at the top of the details, as a settings row leads on, with the tree icon, “Subagents”, the count and a chevron, where Fleet Web has a text link with the icon and a chevron there. Screen readers hear “Subagents” with the action “Show the 3 subagents this call created”, Fleet Web's tooltip (tested, screenshots `trace_details_subagents_*`)
- [x] Async calls still running are listed at the end of Trace without their agents, each with its count when above zero, in the same words and style as its Trace row and in the entry's accessible name, also for a call outside the loaded history — Android: the count after the call's name and arguments, which give way to it on a narrow window (tested, screenshot `trace_end`)
- [x] An older Fleet sends no counts, so every count reads as zero and Trace shows nothing about subagents; nothing falls back to reading children (tested)
- [x] An agent link's status is its stall status, else “Interrupting…” while an interrupt is pending and the child has not ended, else by the child's `state` “Working”, “Idle” or “Ended”, followed by “ · <relative time>” since it entered that state when not stalled, so an ended agent says when it ended. A stall reason is added on its own line. A child whose creating call is closing stays “Working” or “Idle” with “Interrupting…” until its work stops, and then reads “Ended”, though a closed scope can leave its interrupt pending, as of halo-org/fleet-web#59. As of halo-org/fleet-web#60 these links are the Subagents page's rows only, since Trace has none (tested, screenshot)
- [x] An agent link's dot is stalled, working, idle or ended, and only a working child's dot pulses, as of halo-org/fleet-web#59 (tested) — Android: on the Subagents screen's rows, tertiary for working, primary for idle, error for stalled and a quiet outline-variant dot for ended; a working subagent's dot pulses, as in the agent list
- [x] An agent link names the agent's role title after its title, except for an untitled agent, which is already named after its role. Either keeps its full width while the other has room to give. The link reads “<title> · <role> · <status> · <reason>”, and is drawn again once role titles load — Android: on the Subagents screen's rows, as in the agent list, the role follows the state under the title; role titles are state, so rows follow them (tested, screenshot)
- [x] Opening a subagent shows its ordinary conversation and Trace at any depth, without stacking panels or embedding transcripts — Android: push the child's destination onto the back stack (screenshot of a subagent over its parent). As of halo-org/fleet-web#60 subagents open from Trace through a call's Subagents screen, and back from that screen returns to its parent as it was left, on every window size: Trace with the row still selected and its details still open, in their sheet on a phone or their pane beside Trace. The phone's details sheet is part of its agent's screen rather than a window of its own: it leaves with the screen when the call's Subagents screen opens over it, shows under that screen, set back with its own, as a back gesture previews the parent, and is where it was left, at the same height and scroll, once back has gone, without opening again. Only the top screen's sheet takes back and focus, and the screen under an open sheet is hidden from TalkBack and closed to keyboard focus, as under a modal window. (tested: from the sheet and the pane, the sheet shown mid-gesture and kept in place through the play-out; screenshot mid-gesture) (device: from Trace, open a call's Subagents and then a subagent, then swipe back twice; the first returns to the list, the second to the agent at its call's details)
- [x] A subagent's role title stands at the bottom of its conversation, where the composer would be, and opens its role page. Back returns to the subagent — Android: a quiet chip like the composer's, with the click label “Open role”, in chat and Trace; the role page opens over the subagent, so the predictive back gesture returns to it (tested, screenshot) (device: open a subagent, tap its role at the bottom, then swipe back; the subagent is back where it was)
- [x] A subagent has no composer, status menu, title editor or inbox controls (tested: `statusMenu` is null for a subagent from either feed; screenshot of a subagent without a composer) — Android: renaming and inbox controls live only in the status menu. Its overflow offers **Show trace** or **Show chat**, and **Subagents** once it has subagents of its own
- [x] The header of a subagent shows a back link with the parent's title (“Back to the creating call in <name>”, read as “Back to <name>'s trace”), which opens the parent at `?call=<call id>` — Android: an up affordance to the parent's call. The system back gesture returns along the back stack — Android status: up with “Back to <name>’s trace”, the title alone in the bar (screenshot); up returns to the parent entry when it is below, or replaces the subagent with the parent at the call.
- [x] A nested subagent's parent is named by its title: from the agent list's summary when the list holds it, or else from its metadata as last seen, newest by `metadata_version`. Without a summary, the parent is read once with `GET /agents/{parent}` for each view and each rebuild of the list, since its title may have changed unseen. Until then, or if the read fails, it is named “Parent agent · <last 6 digits of ID>”. A deleted agent is forgotten — Android: `KnownAgents` in the signed-in session; an open conversation keeps its own metadata there as it changes, rather than when it is left (tested)

### Parent link back to the creating call

- [x] Opening an agent with a target call opens it in Trace with that call's row expanded, loading earlier history until the call is found (tested) — Android: with that call selected and its details open
- [x] The view scrolls to the call's row, leaving room for the status pill (44 px), and focuses the row — Android: Trace opens at the row with focus on it (tested); the pill sits above the list, so needs no room
- [x] Remembered state is restored on the way back: expanded rows, loaded history and the reading position, while the data reloads (tested) — Android: the selected row and its details

### Chat and Trace position mapping

- [x] Switching between chat and Trace keeps the same event in view. When the reader was partway through a long message, the other view starts at that message (tested)
- [x] Switching back without scrolling in between returns to the exact earlier position (tested)
- [x] A reader at the end stays at the end in the other view (tested)
- [x] Only the reader's own scrolling (touch, wheel, keys, pointer) counts as moving — Android: user-input nested scrolling, which includes the wheel, and focus bringing an item into view, as keys do (tested)

## Subagents

These items follow Fleet Web's Subagents page, at `#agent/<id>/subagents`, as halo-org/fleet-web#59 merged it at 723adf7 rather than the 6cb2f96 the rest of this list follows. Chat stays as quiet as before: nothing about subagents shows there.

- [x] An agent's status menu has **Subagents** only when the agent has at least one subagent, decided by `GET /agents?parent=<id>&limit=1` as the agent opens and kept current by collection updates, or, as of halo-org/fleet-web#60, by one of its calls counting a subagent. An agent without subagents shows nothing new anywhere, and the item has no count — Android: in the overflow menu's group with **Show trace**, after it, as a quiet item with a tree icon, where Fleet Web puts it at the top of the status menu. The answer is kept with the cached conversation, since an agent never loses its subagents while it exists, so opening the agent again shows the item at once; until a read says so, each opening asks again, and so does a fresh start of the collection stream, which drops an answer still on its way. A deleted agent is not asked (tested: the read, an update for this agent and one for another, a call's count; screenshot `status_menu_subagents`)
- [x] A subagent has no status menu, so one with subagents of its own has a **Subagents** link in its header beside Trace, by the same rule, at every depth. Back returns focus to it — Android: a subagent keeps its overflow menu, so **Subagents** is there, after **Show trace**, as for a root agent, and back returns to the subagent as it was left (tested: a subagent's menu with and without it)
- [x] **Subagents** opens a screen of its own, titled “Subagents” under a link back to the agent that names it (“Back to <name>”), over the agent: a destination in navigation, with predictive back, not a sheet over the conversation. Back returns to the agent — Android: `Destination.Subagents`, in the detail pane of the list-detail layout like the agent it belongs to, so on a wide window it takes the agent's place beside the list and back previews the agent within the pane; on a phone it is a full screen over the agent. The top bar has the title “Subagents” alone, as every bar does, and its back arrow reads “Back to <agent title>”, following a rename (tested; screenshots `subagents_live_*`) (device: open Subagents from an agent's ⋮, swipe back slowly, cancel, then complete; the agent shows behind and returns)
- [x] Two views, **Live** and **Ended**, with no counts. Live lists working subagents and then idle ones, Ended lists ended ones, each newest first — Android: Material 3 fixed primary tabs under the top bar, where Fleet Web has a pill switch, as two peer views of the same list; choosing one crossfades the rows in place, as the agent list's sections do, and each view keeps its own scroll position. Tabs are not swiped, and back leaves the screen rather than switching views (tested: membership and order; screenshots)
- [x] Each row shows the title (an untitled subagent is named “<role title> · <last 6 digits of ID>”, as each client names untitled agents, with the role shown only beside a title), its state with how long it has been in it (“Working · 5m”, “Idle · 2h”, “Ended · 3d”), and the stall mark and reason in Trace's wording, with stalls below as Trace counts them. Fleet Web uses Trace's rows — Android: rows like the agent list's, with the title and the time in the state on the first line, a dot with the state and role under it, and a stall's reason last; a working subagent's dot pulses, as in the agent list. Screen readers hear Trace's wording (screenshot: working, idle, stalled, waiting, interrupting and stalled-below rows)
- [x] Tapping a row opens the subagent's ordinary conversation. Back returns to the list with the same view, the same pages and the same scroll position — Android: the subagent opens over the list on the back stack. The list's model lives as long as its back-stack entry, and the view and scroll positions are saved state, so they survive configuration changes and process death; after process death the screen reads again as many pages of each state as it had, then shows them together, so the scroll position lands where it was, and keeps that number through a failed read. A subagent's up arrow, “Back to <name>'s trace”, closes the list and shows the parent at the creating call in place of the parent's screen under it, rather than opening the parent again over them. Fleet Web also keeps each agent's page for the session, so opening **Subagents** again from the menu returns to the view and place it was left at; on Android each opening from the menu starts afresh on Live (tested: pages read again after process death and after a failure; the place and keyboard focus kept while they are read; up from a subagent over the list) (device: scroll Live down a few pages, open a subagent, rotate, go back; the same rows are in view)
- [x] Pages load on demand, 100 at a time, newest first: Live reads `GET /agents?parent=<id>&state=working&direction=backward&limit=100`, following `next` with `&from=<next>`, and then `state=idle` the same way; the first idle page follows the last working page at once. Ended reads `state=ended` only once it is first shown. Nothing reads every page ahead — Android: **Load more** at the end of the list, a tonal button disabled while a page loads, as for Settled agents (tested, and against the sandbox: Live and Ended by state, newest first)
- [x] Collection updates for this agent's subagents apply at once: a new subagent appears in its view, and one that moves between working, idle and ended moves between the views, keeping one row each. Updates merge by summary version, so an older page cannot undo a newer update, and removed subagents leave and stay gone — Android: rows are keyed by ID with Material item motion, so moves fade and slide. While the reader is not scrolling, the row at the top of the view stays where it is however many rows come or go above it, and a view at its very top stays there as new subagents arrive. A state shows subagents only as far down as its pages have reached, so an update about one further down waits for its page rather than showing out of order. An update changes only the summaries it names, and a view's list of rows is built again only when a row within its reach changes; the LazyColumn then composes only rows that are on screen and changed. When the collection stream starts afresh after a revision newer than the pages read, while a page is on its way, or after Fleet refused to resume, the pages read so far are read again into a new list, which replaces the old one once read, with the first idle page after the last working one as Live reads them; nothing more is read into the old list meanwhile. The collection hands each update on as it applies it, so stopping cannot fall between the two (tested: including a reader's row with 300 rows gone above it, a restart during a read, a refused resume to a lower revision, and an update beyond the pages leaving the view's list as it was)
- [x] While a read takes more than a second with no rows to show, the view says “Loading…”. Empty views say “No live subagents” or “No ended subagents”. A failed read says “Could not load subagents.” with **Retry**, keeping the rows loaded. A view left with no rows while more follow, as when every row loaded has moved to the other view, reads its next page by itself rather than show **Load more** alone, once each time it empties; a failure stops it at **Retry** (tested) — Android: it reads on after each read that leaves the view empty, however quickly that read ends. While the pages are read again after the collection stream starts afresh, the view waits without “Loading…”. “Loading…” and the empty text show as the empty states elsewhere, with a tree or archive icon; the failure in its place with **Retry** when nothing has loaded, and otherwise as a line with **Retry** at the end of the rows, like Settled's (tested, screenshots)
- [x] Deleting the agent closes its Subagents screen as it closes its conversation, with “This agent was deleted.” when someone else deleted it (tested) — Android: a screen restored after process death whose agent is not known reads the agent once, and a 404 removes it as a deleted agent's stream does, where Fleet Web, opening the page of an agent it never knew, says “This agent could not be found.” in place. Fleet Web also reads the agent again whenever it rebuilds the collection, as after a reconnect, to catch a deletion it missed. Android resumes the collection stream after the last revision, so a resumed stream misses no deletion; only after Fleet refuses to resume does it read the agent again, and a 404 then closes the screen the same way. An empty list of subagents never counts as deleted (tested)
- [x] Screen readers hear the page as “Subagents”, the views as tabs with their selected state, and each row as one link, “<title> · <role> · <state> · <reason>”, with the tooltip “Open <title>” — Android: the pane title is “Subagents of <agent title>”, where Fleet Web's page title is “Subagents · Fleet” and its header link names the agent. “Subagents” is a heading, as titles are on other screens, and each row has the click label “Open <title>”, with Material tabs and the agent link's merged semantics (device: with TalkBack, open Subagents, move between Live and Ended and through a few rows)
- [x] As of halo-org/fleet-web#60 as merged at 461d7c6, a call's **Subagents** opens the same page for only the subagents that call created, at `#agent/<id>/subagents?call=<call id>`, with the same Live and Ended views, paging, loading, empty and failed states and live updates. Its reads add `&call=<call id>` after `parent=<id>` in each `GET /agents?parent=<id>` scan, with the same order and positions, and collection updates apply only to subagents whose `parent` names this agent and call. Back returns to Trace with the call's details as they were — Android: `Destination.Subagents` with the call, a back-stack entry of its own beside the screen of all subagents, each with its own pages, view and places, kept through process death. Fleet Web keeps the agent's page and each call's page for the session, so opening a call's page again returns to its view and place; on Android each opening from a call's details starts afresh on Live, as from the menu (tested: requests, membership, live updates, reads after a fresh start and after process death; screenshots `subagents_call_*`)
- [x] The scoped page says what it is scoped to: it names the call as its Trace row does, its tool with the toolkit alias and its arguments, after “Created by”, and a call this client has not seen in the conversation, as on a page opened in a new tab, by its ID. The name is kept with the page, so a reload or Back shows it again. **All subagents** opens the agent's own page, and the header leads back to the call in Trace, as of halo-org/fleet-web#60 — Android: the bar keeps its title, “Subagents”, alone, and the call is named in a chip under the tabs, where Fleet Web has a “Created by …” line above them and an **All subagents** link beside them. The chip is a selected input chip, as Material shows a filter that is applied and can be removed, with the call's icon, its name and arguments on one line cut short with an ellipsis, and a close icon. Choosing it replaces the call's screen with the agent's whole list, so back still returns to the call's details, where Fleet Web's link adds a page to the history and Back returns to the call's page. The name is the one Trace last drew this session, kept with the screen's saved state, so it comes back after process death. A call this session has not drawn, as when the agent's conversation has left the session's cache, is named “Call <call id>”, where Fleet Web reads “Created by call <call id>”. After process death, back from the call's subagents, or from all subagents that the chip put in their place, opens the agent at the call's details again. Fleet Web's header link reads “Back to the creating call in <name>”, heard as “Back to <name>'s trace”; Android's back arrow reads “Back to <agent title>”, as on the screen of all subagents. TalkBack hears the pane as “Subagents of <agent title> created by <call>”, and the chip as a button, “Created by <call>”, with the action “Show all subagents” (tested; screenshots `subagents_call_*`, `subagents_call_unknown_phone_light`) (device: with TalkBack, open a call's subagents from its details, then the chip)
- [x] It stays smooth with thousands of rows — Android: a LazyColumn keyed by ID with content types, rows that skip when their summary is unchanged, and no per-row work on a collection update beyond the rows it names (tested: 2,000 subagents paged in and 1,000 moves read back in well under a second on the JVM; 2,000 rows scrolled to the middle while rows change above the reader) (device: Load more until a few thousand subagents show, then fling through them while some change state)

## Async tool calls and background work

- [x] Async calls can outlive their turn. They are left out of the working indicator and out of the interrupt button's condition (tested)
- [x] Async calls stay pending across turn boundaries and resolve in place (tested, and against the sandbox)
- [x] Once the turn ends, chat shows only a quiet “Running in background” line while async calls run (tested, screenshot)
- [x] Trace lists running async calls at its end under “Running in background”, including calls older than the loaded history (tested, screenshot)
- [x] The running list includes calls that Fleet reports as pending and async with no loaded result, ordered with unloaded calls first, then by cursor and block index (tested)
- [x] A call leaves the list as soon as Fleet reports it resolved or its result loads (tested, and against the sandbox)
- [x] Each entry shows the tool's name and its argument summary, or “No arguments”, or “Earlier call not loaded”. As of halo-org/fleet-web#60 the summary always shows, since entries no longer list agents whose titles could repeat it (screenshot) — Android: the name and summary share one line that gives way to the count
- [x] As of halo-org/fleet-web#60, an entry lists no agents. It shows its call's count instead (see Subagent links), and the call's details lead to the agents (tested, screenshot `trace_end`)
- [x] Each entry links to the original call (“Show call”). When the call is loaded, it opens in place and is focused. Otherwise the app navigates and loads history until the call is found — Android: the call's row comes into view, selected, with its details open, loading earlier history first when it is not loaded, without navigating (tested)
- [x] Focus is kept when entries update. If the focused entry leaves, focus moves to the next link or to the header — Android: entries are keyed; a finished entry passes focus to the first one still running, or to the top app bar (tested)
- [x] **Stop background work** in the status menu sends `POST /agents/{id}/interrupts` with `{"include_async_tool_calls": true}`, which also stops any running turn (tested)
- [x] **Stop background work** is offered only while async calls run, the activity's interrupt does not already include them, and no stop is pending from this client (tested, screenshot) — Android: not from a long-press in the list, where the agent's calls are not loaded
- [x] While stopping, interrupt shows as pending and repeat requests are blocked (tested)
- [x] Notifications are sent even when async calls are still running (server behavior), so nothing in the app should assume a finished agent has no work — Android: notifications show what Fleet sends, and background calls show from Fleet's pending records whatever the turn or inbox (tested: an ended turn still shows its running calls)

### Detached tool calls

- [x] A `tool_call_detached` event (`call_id` and an `output` shaped like a tool result's) belongs to its call's row in Trace, not a row of its own. Only a call's first detach counts. A compaction's `tool_call_detached` model input is read like any other (tested)
- [x] Until its result, a detached call looks like a running async call: “Running”, and listed under “Running in background”, since Fleet reports it pending with `is_async` (tested)
- [x] Its details show Arguments, then “Continued in background” (“Continued in background with error” for an error) with the interim output rendered like a result, including images, and “Continued in background · Structured output” (or “Continued in background with error · Structured output”) for structured output, then Result: “Running…” before the result and the real output after it. The row's outcome is the result's summary (tested) — Android: copied with “Copy background output” and “Copy structured background output”
- [x] The row's events and **Raw events** include the detach event, between the call and its result (tested)
- [x] A detach or result whose call is not in the loaded history makes one row between them, not two (tested)

## Stalls

### Reasons

- [x] Stall reasons are built from `kind` and named fields. Fleet sends no text (tested). The wording for each kind (tested, every kind):
- [x] `role_not_found`: Role “<role>” doesn’t exist.
- [x] `model_not_found`: Role “<role>” uses model “<model>”, which doesn’t exist.
- [x] `tool_not_found`: Role “<role>” uses tool “<tool>”, which doesn’t exist.
- [x] `toolkit_not_found`: Role “<role>” uses toolkit “<toolkit>”, which doesn’t exist.
- [x] `invalid_model_parameters`, `invalid_tool_parameters`, `invalid_toolkit_parameters` and `invalid_extension_parameters`: Role “<role>” can’t apply the agent’s parameters to its model / tools / toolkits / extensions.
- [x] `model_error`, `tool_error` and `toolkit_error`: Model / Tool / Toolkit “<name>” can’t be used until its connection or settings are fixed. With a deadline: … is unavailable until <time>.
- [x] `tools_error`: Role “<role>” can’t load its tools and toolkits until a connection or settings are fixed. With a deadline: … until <time>.
- [x] `unknown_tool_error`: A call to unknown tool “<toolkit · alias>” can’t be answered until its tool provider is fixed. With a deadline: … until <time>. The toolkit is named when present (tested)
- [x] Unknown kinds, or reasons missing a required string field, give no detail (tested)

### Notices

- [x] An agent counts as stalled when its activity has `stalled` or `stalled_descendants > 0`. Without these fields, no notice shows (tested)
- [x] The notice replaces the working indicator in chat and Trace with a title, a reason and **Retry** (screenshot) — Android: a quiet tonal surface above the composer, or at the foot of a subagent's screen, the same in chat and Trace. It announces itself politely
- [x] Notice titles: “This agent can’t continue.”, “This agent and N subagent(s) can’t continue.”, “A subagent can’t continue.” and “N subagents can’t continue.” (tested, screenshot)
- [x] The agent's own reason comes first. For a stall below it, the notice starts general and gains the found subagent's reason once the search finds one (tested, and against the sandbox)
- [x] The subagent search goes breadth first from the agent, listing children only along branches whose `stalled_descendants > 0`, and returns the first `stalled` agent (tested, and against the sandbox)
- [x] A search that races with a cleared stall finds nothing, and a failed search keeps the general line (tested)
- [x] The search runs again whenever the activity revision or the collection changes. While it runs, a previously found agent keeps its place only if Fleet still reports it stalled — Android: in `ConversationModel`, by activity revision and collection generation (tested: a new activity revision finds a subagent that stalled since)
- [x] A subagent's notice leaves when Fleet reports its stall cleared, and returns if it stalls again (tested, and against the sandbox)

### Deadlines

- [x] `stalled_until` is the deadline when it is a number that forms a valid date. Otherwise the stall needs someone (tested) — Android: a number outside the date range or a value that is not a number is no deadline
- [x] Deadlines show in the device's locale and time zone as hours and minutes, with a short month and day when the deadline is not today (tested: “14:05”, “5 Dec, 17:30”) — Android: `DateTimeFormatter` with the device locale and 12/24-hour setting — Android: ICU skeletons through `DateFormat.getBestDateTimePattern`, so en-GB in UTC reads “4 Dec, 04:10” where the web says “4:10”
- [x] The agent's own stall with a deadline reads “This agent is waiting until <time>.”, without the red dot. Its reason uses the “until then” wording (tested, screenshot)
- [x] An agent waiting with stalls below it reads “This agent is waiting until <time>, and N subagent(s) can’t continue.” (tested)
- [x] A lone stalled subagent with a deadline reads “A subagent is waiting until <time>.” (tested)
- [x] With several stalled subagents, the title stays “N subagents can’t continue.” and the found subagent's reason carries its time, or reads “One is waiting until <time>.” (tested)
- [x] With a deadline, the button reads **Retry now**, and Fleet resumes the agent by itself at the deadline (screenshot)

### Retry

- [x] **Retry** sends `POST /agents/{id}/resumes` with `{}`, then reads `/agents/{id}/activity` and merges it like any update (tested, and against the sandbox)
- [x] While a retry settles, the notice stays in place with “Retrying…” and the button disabled. A second press sends nothing (tested, screenshot)
- [x] A retry is reported once the activity revision passes the retry's revision (or reaches the confirmed revision read after the 202) (tested)
- [x] For the agent's own stall, the retry settles once the conversation moves on (a new event, or streamed output that differs from what was streaming before) or once no work remains (no active turn, pending tools or unconsumed messages). Output that was already streaming is not progress (tested)
- [x] For a stall below, the retry settles as soon as Fleet reports the stall cleared (tested)
- [x] If the agent stalls again, the notice offers Retry once more (tested, and against the sandbox)
- [x] An uncertain resume keeps its idempotency key until the activity revision changes. A rejected one drops it (tested)
- [x] A reload that reads a revision earlier than the retry's forgets the retry (tested)
- [x] A failed retry shows “Could not confirm the retry. Try again.” when the result is uncertain, or the error message otherwise (tested) — Android: a snackbar about the agent
- [x] Sending the agent a message or stopping it also clears its own stall (server behavior). The notice follows activity — Android: the notice is derived from the merged activity only
- [x] When the notice disappears while it has focus, focus moves to the header. If the stall returns before the conversation moves on, focus goes back to Retry — Android: Retry keeps focus while it reads “Retrying…”, looking and reading as disabled (tested)

### List marks and counts

- [x] A root is marked when it is stalled without a deadline, or has `stalled_descendants > 0`. Stalls below always mark their root, because Fleet does not say whether they have deadlines (tested)
- [x] A root whose only stall is its own with a deadline is not marked. It keeps its place and dot, shows “Waiting until <time>” in place of its role, and is not counted (tested, screenshot)
- [x] A cleared stall unmarks its root until it stalls again (tested)
- [x] The open agent's root stays marked while its notice holds through a retry, so the mark does not flicker (tested) — Android: the conversation reports its root to `SignedInSession.holdStall`, and the list passes it to `stalledRoots`
- [x] Marked rows show a red dot and “Stalled” in place of the role, and lead Ready (see Agent list) (tested, screenshot)
- [x] The Subagents page's rows show “Stalled”, “Waiting until <time>” (with “ · N stalled below” when there are stalls below), “Subagent stalled” or “N subagents stalled”, with the reason, as Trace's agent links did before halo-org/fleet-web#60 (tested, screenshot)
- [x] A settled agent that stalled before launch shows once Settled is opened (tested)

## Status menu

- [x] A status button in the header shows the agent's inbox state with a dot and a label: “Ready”, “Working”, “Snoozed” or “Settled”, or “More” when the state is unknown (tested, screenshot) — Android: the top app bar shows the title alone; the menu has the agent's state and when a snooze ends. TalkBack hears the state (“Ready”, “Working”, “Snoozed” or “Settled”) with the title. Pinning shows in the list and the menu, not the bar. There is no dot. The actions sit behind the bar's overflow button, with **Show trace** above **Delete agent…**. They open as a Material 3 Expressive menu anchored to the button on every window size, its groups in rounded sections with small gaps between them. A long-press on a list row opens the same menu at the press, or at the row's end when a keyboard or TalkBack opened it, with the platform's long-press tick. A right click opens it at the pointer without the tick and does not open the agent, and the context-menu key or Shift+F10 opens it from a focused row (tested). With the state unknown the bar shows none, and the overflow offers **Rename…** alone
- [x] Its accessible label adds “until <date>” for snoozed agents and “, pinned” for pinned ones. Its tooltip is “Until <date>”, “Change status” or “Agent actions” — Android: the bar shows no state; the menu labels its inbox group with when a snooze ends, and TalkBack hears the state with the title (tested), and the overflow button is “Agent actions” with the web's tooltip
- [x] It is hidden for subagents and while nothing is known about the agent (tested) — Android: a subagent's overflow button stays, offering only **Show trace** or **Show chat**, and **Subagents** once it has subagents (tested)
- [x] It opens only once the agent is known, for root agents, and while no inbox or pin write is in progress (tested) — Android: the overflow button is disabled, and a long-press or right click on its row does nothing, while a write runs
- [x] A snoozed agent's menu starts with a note: “Until <month day, time>” (screenshot) — Android: the label heading the group that wakes it
- [x] **Rename…** shows whenever the agent's metadata is known (tested) — Android: from the list, the summary's title and metadata version stand in
- [x] **Pin** or **Unpin** shows when the summary is known and the agent is not settled (tested, screenshot) — Android: **Pin**, or **Unpin** with a crossed-out pin while the agent is pinned: an action to take, not a checked item, so nothing in the menu is highlighted (screenshot `status_menu_pinned_*`)
- [x] **Restore** (“Wake now” for snoozed agents) and **Settle** show for idle agents, hiding the option for the current state. They are hidden while the agent is busy (tested, screenshot)
- [x] **Snooze** has **For an hour**, **For three hours**, **Until tomorrow morning** (9:00 the next day, local time) and **Choose a time…** (tested, screenshot) — Android: **Snooze** is one item that turns the menu in place to these choices, below a **Snooze** row with a back arrow that turns it back, the menu keeping one size for both pages while the turn moves along Material's shared horizontal axis: the old page slides 30 dp toward the start as it fades out, then the new one slides in from the end as it fades in, and back reverses it, about a third of a second (tested, screenshots `status_menu_snooze_*`, `status_menu_snooze_turning_*`)
- [x] **Choose a time…** opens a dialog titled “Snooze” with an “Until” date and time field. It starts at the next full hour and cannot be earlier than now. **Snooze agent** checks the time, and a time not in the future shows “Choose a time in the future.” (tested, screenshot) — Android: date and time buttons that open Material date and time pickers, with earlier days not selectable. The pickers need a look on a phone
- [x] **Stop background work** is offered as described under Async tool calls (tested, screenshot)
- [x] **Delete agent…** is last, styled as dangerous, and offered for any root agent in the list, working ones included (tested, screenshot)
- [x] Separators appear only between groups that are shown (screenshot) — Android: gaps between rounded groups, and empty groups left out. **Delete agent…** is a group of its own in the error color
- [x] Inbox changes send `PUT /agents/{id}/inbox` with `{state}`, plus `until` in Unix milliseconds when snoozing, and `If-Match` the summary's `version` (tested, and against the sandbox)
- [x] A 412 inbox conflict shows “This agent changed. Review its state and try again.”. Other errors show their message, in the snooze dialog when it is open (tested, and against the sandbox) — Android: a snackbar otherwise
- [x] Settling or snoozing the open agent opens the next Ready agent (pins first, then Ready order), or the new-agent page if there is none — Android: with no Ready agent a phone returns to the list while a two-pane layout shows the new-agent page (tested)
- [x] Settling unpins the agent (server behavior). The list reflects it (against the sandbox)
- [x] Pinning sends `PUT /agents/{id}/pinned` with `{pinned: true|false}` and `If-Match` the newest `metadata_version` (tested, and against the sandbox)
- [x] A 412 pin conflict shows “This agent changed.” with **Retry** (tested) — Android: a snackbar whose Retry uses the summary as it is by then
- [x] Dialogs cannot be dismissed while their write is in flight (tested) — Android: back, a tap outside and Cancel do nothing then
- [x] Choosing a menu item closes the menu and returns focus to the status button — Android: closing the menu in any way asks for focus on the button, or on the row a long-press opened it from, once it has gone, which they take only with a keyboard (device: with a keyboard on a tablet, open the agent actions with Enter, choose Pin with Enter; the menu closes and the actions button is focused)
- [x] The menu supports arrow keys, Home and End, and Escape or Tab closes it. It closes if its layout changes between sheet and popup — Android: opened from a keyboard it starts on its first item; arrow keys move by focus search, Right on **Snooze** turns to its choices and Left turns back, Home and End go to the ends of the page showing, Tab and Escape close it (tested). There is one form of the menu, so nothing changes with the window's size
- [x] If the focused item becomes hidden, the menu closes and focus returns to the status button (tested: the menu closes)
- [x] A settled agent opened by its address before Settled has loaded shows **More**, with only **Rename…** (tested) — Android: no state subtitle, and the overflow offers **Rename…** alone

## Titles

- [x] An agent's title is its `title`, or “<role title> · <last 6 digits of ID>” (tested)
- [x] The newest title is chosen between the collection summary and the agent's own metadata by `metadata_version` (tested)
- [x] **Rename…** opens “Rename agent” with a title field (100 characters at most) and the help text “Leave blank to use the role and agent ID.”. The field starts with the current title selected (tested, screenshot) — Android: a Material 3 dialog whose field takes focus, so the keyboard opens with the title selected
- [x] **Clear** empties the field. **Cancel** closes the dialog. **Save title** saves (screenshot) — Android: the keyboard's Done action saves too
- [x] Saving sends `PUT /agents/{id}/title` with `{"title": "<one line>"}`, or `{"title": null}` when blank, with `If-Match` the `metadata_version` and an idempotency key. Fleet answers 204 (tested, and against the sandbox)
- [x] The saved title is one trimmed line, with whitespace and control characters collapsed (tested, and against the sandbox)
- [x] A title longer than 100 characters is refused: “Titles can have at most 100 characters.” (tested)
- [x] While saving, the button reads “Saving…” and the field is disabled (tested)
- [x] After an uncertain failure, the field is locked, the button reads “Retry save”, and the message reads “Could not confirm the change. Your draft is kept; retry this save to confirm it.”. The retry uses the same key, body and precondition (tested)
- [x] Changing the text of an unconfirmed edit is refused: “Retry the unconfirmed edit before changing its title.” (tested)
- [x] On 412, the current title is loaded automatically and the message reads “The title changed elsewhere to “<title>” (or no title). Your draft is kept. Review it, then save again.”. The draft is kept (tested, screenshot, and against the sandbox)
- [x] When that load fails, the message reads “Could not load the current title. Your draft is kept. Load it before saving again.”, and **Load current title** appears with save blocked (tested, screenshot)
- [x] After a conflict, a new save uses the new version and a new key (tested, and against the sandbox)
- [x] Other errors show “<message> Your draft is kept.” (tested)
- [x] After saving, the agent is read again and merged by revision, rather than the title being set locally (tested) — Android: `AgentActions.reads`, which the open conversation merges as an update at the read's revision
- [x] The dialog cannot be closed while saving (tested)
- [x] Older title labels stored only in the browser are not used or uploaded — Android: the app never kept titles of its own

## Deletion

- [x] **Delete agent…** opens a confirmation titled “Delete <title>?” with Cancel focused. Its text is “The agent, its subagents and their history are permanently deleted.”, followed by “Its running work will be stopped.” when the agent is working (busy, active turn or pending tools). The text updates live (screenshot) — Android: a Material 3 dialog that reads the agent's state as it changes; from a long-press in the list, working means busy. Fleet's `DELETE /agents/{id}` takes no precondition, so there is no second confirmation for an agent that changed
- [x] The confirm button reads “Delete agent”, “Deleting…” while sending, or “Retry delete” after an uncertain failure (tested)
- [x] Deletion sends `DELETE /agents/{id}` and allows one request at a time. A second press sends nothing (tested)
- [x] A deletion survives its dialog closing, and reopening the dialog shows its state rather than sending again (tested)
- [x] An uncertain failure shows “Could not confirm the deletion. Retry to confirm it.”, and the retry repeats the same request (tested)
- [x] A 403 shows “Subagents can’t be deleted on their own. Delete the agent that created it.” (tested)
- [x] The dialog cannot be dismissed while the deletion is pending (tested)
- [x] The agent stays listed until Fleet confirms the deletion, or until the collection reports it removed (tested, and against the sandbox)
- [x] A deleted agent and its subagents leave the list and the open view. The view returns to the new-agent page without keeping a back-stack entry for the deleted agent, and focus moves to the header so typing does not carry into the new-agent draft (tested, and against the sandbox) — Android: every back-stack entry of the deleted agents goes, which shows the list on a phone, as back would
- [x] An agent deleted elsewhere shows “This agent was deleted.”, unless this client had asked to delete it — Android: a short message when the agent on screen is removed and this client did not ask (`AgentActions.requestedDeletion`) (tested)
- [x] Deleting removes the agent's draft, images, unconfirmed send, reading position, retry, interrupt and stop state, pending messages about it, and its notification — Android: the composer forgets drafts, images, the unconfirmed send, interrupts, stops and messages (tested); `SignedInSession.agentsRemoved` forgets reading positions and dialogs and dismisses the notification (tested); a retry ends with the conversation's screen
- [x] Deleted IDs are never reused, and stale pages and updates never restore them (tested)

## Roles

- [x] **Roles** is reached from Settings, from the role title in the composer, or at the bottom of a subagent's conversation — Android: a destination with predictive back, from the Roles row in Settings, the composer's role chip and a subagent's role chip (tested), and from a Roles action in the new-agent page's top app bar
- [x] The role list shows every role, hidden ones included, sorted by title or name. Each entry shows the title, the name in code when the title differs (ignoring case), a “Hidden” badge and the description — Android: segmented list items, sorted with the device language's collator, with the name small and quiet beside the title, a quiet badge and the description in one line (tested, screenshot)
- [x] An empty role list says “No roles are defined.” (screenshot)
- [x] A slow load shows “Loading…” after 500 ms. Failures show “Could not load roles.”, “The role <name> could not be found.” (404) or “This role could not be loaded.”, with the error detail (except for 404) and **Retry** (except for 404) — Android: a reload keeps the page in view, and the list and pages loaded earlier this session show at once on the next visit while they load again, unless the role is now missing (tested, screenshot)
- [x] Opening a role that does not exist, or its editor, offers **New role** instead of **Edit** or **Retry**, since a missing role cannot be loaded or edited. Only a role by name can be missing: the list failing to load is always retried (tested in `role-editor.test.mjs`) — Android: a tonal **New role** button in Retry's place, which opens a blank new-role editor over the page; the page has no Edit action until a role loads (tested, screenshot)
- [x] Returning to the list from a role focuses that role's entry — Android: the list scrolls to the entry and requests focus on it, which shows only with a keyboard (device: with a keyboard, open a role low in the role list with Enter, press Escape; the list is back where it was with that role focused)
- [x] The role list header has **New role** and a role page header has **Edit** — Android: **New role** is an extended floating action button, and **Edit** a pencil action in the top app bar (screenshot)
- [x] A role page (`GET /roles/{name}`) shows the title, the name in code, a “Hidden” badge, the description, and **New agent with this role** (not for hidden roles) — Android: the title and name in a large top app bar, then the description and the page's one filled button (screenshot, hidden role too)
- [x] The **Model** section shows the model name, a count (“1 setting” or “N settings”) and its configuration on opening — Android: the first row under **Setup**, which sums up the name and count and opens a sheet with the configuration (screenshot)
- [x] The **Tools** section shows each tool by alias alone (or “No tools”), with a settings count, and opens to its provider tool name and configuration — Android: a **Tools** row lists the aliases and opens a page of tools, each with its provider tool name and settings count, and each opens a sheet of its details (tested, screenshot)
- [x] The **Toolkits** section is shown only when the role has toolkits, with the same layout — Android: a row, page and sheets like Tools (tested, screenshot)
- [x] A tool or toolkit the role hides from the model is marked **Hidden** beside its alias — Android: the badge hidden roles have (tested, screenshot)
- [x] The **Workspace** section is shown when set, with its name, ID and configuration — Android: a row that opens a sheet (screenshot)
- [x] The **Parameters** section shows each parameter by title or name, with its target path (such as `tools.<alias>.<path>`) and current value, shortened to 48 characters when long — Android: a **Parameters** row lists them and opens a page where each shows that, and what it accepts in words (tested, screenshot)
- [x] An opened parameter shows its description, its name when it has a title, “Accepts” with the schema in words or “Schema” with the full schema, and the full value when long — Android: in a sheet, with where it points as “Sets” (tested, screenshot)
- [x] Schemas are put in words such as “Text”, “On or off”, “Whole number, 1 to 20”, “Whole number, 0 or more, optional. Default 65536”, “One of Low, High. Default High”, “Web address, up to 200 characters”, “List of text, optional”, “Any of read, write”, “List, each one of read, write”, “JSON object” and “Any value”. A schema with rules that have no such words is shown in full (tested)
- [x] The **Compaction** section shows Threshold and Instructions when set — Android: a row that sums them up and opens a sheet (screenshot)
- [x] The **System prompt** section has **Copy system prompt**, which copies the prompt exactly as written, or says “No system prompt” — Android: its first three lines under the heading open a full-screen reader with **Copy system prompt** in its top app bar (screenshot)
- [x] The system prompt renders as Markdown in literal mode: hand-wrapped lines join their paragraph, and tags such as `<instructions>` stay visible text. A tag on its own line stands apart as its own paragraph, while autolinks stay links — Android: `parseMarkdown(literal = true)`, a block to a list item of the reader (tested, screenshot)
- [x] In literal mode, headings rank two levels below their place, task checkboxes show as `[x]` or `[ ]`, and images show as their Markdown text (tested)
- [x] Tool and toolkit details are fetched with `GET /providers/{provider}/tools` when a row is first opened, once per provider per visit (tested) — Android: when its details first open; a visit lasts while the role page is in the back stack
- [x] While details load, the row shows “Loading…” (Android: the details sheet does). A failure shows “Could not load tools.”, an unknown provider (404 `provider_not_found`) shows “No provider named <p>.”, and a tool the provider does not offer shows “Not offered by its provider.” (tested)
- [x] A server without the route (other 404s), or a name without `provider:item`, opens to the configuration alone (tested)
- [x] A name splits at its first colon into provider and item (tested)
- [x] An opened tool shows the provider's description, then a Title fact when the title says more than the alias (comparing without case, spaces, `_` or `-`), then its configuration (screenshot)
- [x] An opened toolkit lists its tools by alias, with the tool's name when that differs, and the title or the first line of the description (tested) — Android: an arrow between alias and name, read as “runs” (screenshot)
- [x] Agents using a deleted role stall on their next turn. Recreating the role and retrying recovers them (server behavior, shown in the delete text) (screenshot of the delete text)

## Role editor

- [x] The editor opens from **New role** (title “New role”) or a role's **Edit** (title “Edit <title>”) — Android: a full-screen editor with Close, Save and an overflow menu in its top app bar (screenshot)
- [x] Fields: Name (new roles only: “Letters, digits, - and _. It cannot be changed later.”), Title (100 characters at most), Description (2000 characters at most), Hidden switch (“Hidden roles stay usable by name but are not offered for new agents.”) and System prompt (multi-line) — Android: rows under **Basics**: Name, Title and Description open dialogs, the Name's help in its dialog, and Hidden switches in its row. The system prompt's first lines, under their own heading, open a full-screen page to write on (screenshot)
- [x] Settings have fields for Model (Name “provider:model”, Configuration), Tools and Toolkits by alias (Name, Hidden “Not offered to the model. Other tools of the role can still call it.”, Configuration), Workspace (Name, ID matching `[0-9]{1,39}`, Configuration), Parameters by name (Title, Description, Target, Schema) and Compaction (Threshold 0 to 4294967295, Instructions). Every setting Fleet stores has a field (tested) — Android: a row for each under **Setup**, summed up in a line, that opens a page of its fields (screenshot)
- [x] A Target has Sets (“The model’s configuration”, “A tool’s configuration”, “A toolkit’s configuration”, “The workspace”), Tool, Toolkit and Path (one key per line) (tested)
- [x] Provider configurations and parameter schemas are JSON fields, because Fleet does not describe their shape (tested)
- [x] Tools, toolkits and parameters are entries with **Add** and a remove button, using the parameter controls described under New agent — Android: a page of rows, each opening a page of its fields with **Remove** at the end (screenshot)
- [x] **Edit as JSON** shows model, tools, toolkits, workspace, parameters and compaction as one JSON object, and **Edit as fields** returns — Android: **Edit as JSON** and **Edit as fields** in the overflow menu. The JSON shows as a “Settings as JSON” row with a preview, which opens a full-screen editor, and opens at once on switching (tested, screenshot)
- [x] The switch happens only once the other view can show what the current one holds. Otherwise the error is shown (“The settings cannot be shown as fields. …”) and nothing is dropped (tested)
- [x] Settings must be a JSON object (“Settings are not valid JSON. …”, “Settings must be a JSON object.”) and must not repeat a plain field (“Remove “<field>” from settings.”) (tested)
- [x] Saving needs a model name (“Model: Name: Enter a value.”). A parameter target that sets a tool or toolkit must name it (“Parameters <name>: Target: Enter the tool it sets.”) and keeps only that alias (tested)
- [x] The title is saved as one line. Blank titles and descriptions are left out, and `hidden` is sent only when true (tested)
- [x] The role name must match `^[\w-]+$`: “Enter a role name.” or “Role names may contain only ASCII letters, digits, - and _.” (tested)
- [x] Creating sends `PUT /roles/{name}` with `If-None-Match: *`. A 412 means “A role with this name already exists. Choose another name.” (tested) — also against the sandbox
- [x] Updating sends `PUT /roles/{name}` with `If-Match` the version. On 412, the current version is loaded automatically, the draft is kept, and the message reads “This role changed while you were editing. Your changes are kept. Save again to replace it, or cancel to keep the current version.” (tested) — also against the sandbox
- [x] When that load fails, the message reads “Could not load the current role. Your changes are kept. Load it before saving again.”, with **Load current version**, and saving is blocked. A 404 reads “This role was deleted while you were editing.” — Android: the message and **Load current version** stay in view above the keyboard (tested, screenshot)
- [x] Save reads “Save” or “Create role”, then “Saving…”, then “Retry save” after an uncertain failure, which keeps the exact operation and shows “Could not confirm the save. Your changes are kept. Retry to confirm it.” (tested, screenshot)
- [x] The fields are disabled while saving, deleting, or while an unconfirmed operation is held — Android: the lock is tested; the rows are disabled, so they are dimmed and take no touches or focus (device: start a save offline, then try to tap and Tab into the rows; nothing opens until it settles)
- [x] After saving, the draft is discarded, the role list and picker refresh, and the role's page opens (tested)
- [x] Drafts are kept per role (or for a new role) until saved or canceled, and survive restarts — Android: in app-private storage (tested)
- [x] A draft is stored only when something differs from the loaded role. Settings that were only reordered are not a change (tested)
- [x] A draft keeps the settings as they last were complete while a field is still being filled in (tested)
- [x] A draft keeps the version it was editing, so saving after a restart still detects conflicts (tested)
- [x] A restored draft shows “Unsaved changes were restored.” with **Discard**, which reloads the role (tested, screenshot)
- [x] **Cancel** discards the draft and returns to the role page, or to the list for a new role — Android: so does back from the editor. Close and back ask “Discard changes?” when something is unsaved (Josh's brief), and leave at once otherwise; leaving another way, such as opening an agent beside it, keeps the draft. Discarding is tested (device: edit a role, then swipe back slowly; the predictive animation starts and “Discard changes?” asks before leaving)
- [x] **Delete role** (editing only) asks for confirmation: “Delete <title>?” and “Agents with this role stall on their next turn. To recover a stalled agent, recreate <name> and resume it.” — Android: **Delete role** is a quiet text button at the end of the editor (screenshot)
- [x] Deleting sends `DELETE /roles/{name}` with `If-Match` the loaded version. The button reads “Delete role”, then “Deleting…”, then “Retry delete” after an uncertain failure, which keeps the same key and version (tested, also against the sandbox; screenshot)
- [x] A 412 on delete reads the current role. If it is gone (404), the deletion counts as done. Otherwise only the delete precondition moves to the new version, and the message reads “This role changed since you opened it. Delete again to delete the current version.” (tested) — also against the sandbox
- [x] When that check fails, the message reads “Could not check the current role. Try again.” (tested)
- [x] A successful delete discards the draft, refreshes the picker and returns to the role list (tested)
- [x] The editor focuses Save, or **Load current version** during a conflict, when focus is lost — Android: when a row loses focus because the form locked, focus goes to Save, or to **Load current version** during a conflict, once it can take it (tested)

## Skills

### List

- [x] **Skills**, under Settings, lists the skills stored in Fleet (`GET /skills`) by name with their descriptions, sorted by name (tested, screenshot) — Android: a destination with predictive back, beside the agent list on wide screens. Segmented list items sorted with the device language's collator, the description in two lines
- [x] A slow load shows “Loading…” after 500 ms. A failure shows “Could not load skills.” with the detail and **Retry**. A 404 from `/skills` says “This Fleet doesn’t store skills.” (tested) — Android: the role list's loading and failure states, and a reload keeps the list in view. The list and skill pages show at once on later visits, as role pages do
- [x] An empty list says “No skills yet.” (screenshot)
- [x] **New skill** in the list's header asks for a name: “Name”, with “Up to 64 letters, digits, - and _. It cannot be changed later.” and **Continue** — Android: an extended floating action button opens a dialog with the help, the field and **Continue** (“Checking…” while asked) (screenshot)
- [x] A name must match `^[\w-]+$` and be at most 64 characters: “Skill names have up to 64 ASCII letters, digits, - and _.” A name in use reads “A skill named <name> already exists.”, checked with `GET /skills/{name}`, where only `skill_not_found` means it is free. Another 404 reads “This Fleet doesn’t store skills.” A name changed while it was checked is checked again when sent (tested)
- [x] A free name opens a new `SKILL.md` with frontmatter to fill in: `---`, `name: <name>`, `description: `, `---` (tested) — Android: the full-screen editor over the list
- [x] Returning to the list from a skill focuses that skill's entry — Android: the list scrolls to the entry and requests focus on it, as Roles does (device: with a keyboard, open a skill low in the list with Enter, press Escape; that skill is focused)

### Skill and file pages

- [x] A skill's page (`GET /skills/{name}` and `GET /skills/{name}/SKILL.md` together) shows its name, its description, the instructions in its `SKILL.md` as Markdown without the frontmatter, and its other files with their sizes (tested, screenshot) — Android: the name in a large top app bar, the description under it, then **Instructions** and **Files** sections
- [x] The instructions render as Markdown in literal mode, as a system prompt does, or say “No instructions” (screenshot) — Android: their first three lines as a preview row that opens a full-screen reader (screenshot)
- [x] Frontmatter is a first line `---` up to the next line `---`, with `\r\n` or `\n`. Text without it is all instructions (tested)
- [x] Files other than `SKILL.md` are listed by path with their size, or “No other files”, and each opens its page (screenshot) — Android: segmented rows, the path in monospace and the size at the end
- [x] Sizes are in decimal units with up to one decimal: “912 bytes”, “4.8 kB”, “1.2 MB” (screenshot) — Android: “1 byte” and “<n> bytes” from plurals, and the device's number format
- [x] Failures show “Could not load this skill.” or “Could not load this file.” with the detail and **Retry**. A 404 shows “This skill could not be found.” or “This file could not be found.” without Retry (tested)
- [x] A file's page is titled by its path with its size, and shows UTF-8 as text, PNG, JPEG, GIF and WebP images as images, and other files by their size alone: “This file isn’t text or an image, so it isn’t shown.” An empty file says “This file is empty.” (tested, screenshot) — Android: the size as the top app bar's subtitle. Text is monospace, selectable and laid out in chunks of lines as it scrolls. Images are decoded off the main thread at most 2048 px on a side, with the path as their description, and show their first frame
- [x] Images are recognised by their first bytes before text, since a small image can also be UTF-8. Text is strict UTF-8 and keeps a byte order mark (tested)
- [x] File reads keep the skill's version from the `ETag` (tested) — Android: refused over 10 MiB, the most a skill file can be
- [x] A skill's page header has **Edit**, which opens its `SKILL.md`. A text file's page has **Edit**, which opens that file. Other files have none (screenshot) — Android: a pencil action read as “Edit” in the top app bar
- [x] Each page has its own address, and back leaves forms for the page they came from (tested) — Android: destinations for the list, a skill, a file and the editor, with predictive back. Paths are kept whole, and names and paths go into Fleet's API one percent-encoded segment at a time (tested)
- [x] Names and paths with `.` or `..` between slashes are refused before anything is sent: “Names and paths can’t have . or .. between slashes.” (tested) — Android: OkHttp, like a browser, would resolve them to another address

### Editing

- [x] **Edit** opens a skill's `SKILL.md`, or the text file on screen, as plain text, titled “Edit <path>”. A new skill's is titled “New skill” and says “Its frontmatter names the skill and describes what it does and when to use it.” A file that is not text says “This file isn’t text, so it can’t be edited here.” (tested, screenshot) — Android: a full-screen editor with Close and Save in its top app bar and the text in monospace on the whole window, above the keyboard, with no autocorrection
- [x] Saving sends `PUT /skills/{name}/{path}` with the text as `application/octet-stream`, an `Idempotency-Key`, and `If-Match` the version it was read at, or `If-None-Match: *` for a new skill (tested, also against the sandbox)
- [x] Fleet checks each file as it is saved, and its message says why it refused one (tested against the sandbox)
- [x] Save reads “Save” or “Create skill”, then “Saving…”, then “Retry save” after an uncertain failure, which keeps the exact request and says “Could not confirm the save. Your changes are kept. Retry to confirm it.” The text cannot change while that request is held (tested, screenshot)
- [x] A 412 when creating reads “A skill named <name> already exists.” (tested)
- [x] A 412 when editing loads the skill's current version and keeps the text: “This skill changed while you were editing. Your changes are kept. Save again to replace the file, or cancel to keep the current version.” If that load fails: “Could not load the current skill. Your changes are kept. Load it before saving again.” with **Load current version**, or “This skill was deleted while you were editing.” (tested, also against the sandbox; screenshot) — Android: the message and **Load current version** stay in view above the keyboard, as in the role editor
- [x] After saving, a new skill opens its page in place of the editor, and an edit returns to the page it came from: the skill for `SKILL.md`, the file otherwise (tested) — Android: the editor closes back to that page where it is below, and otherwise takes the editor's place
- [x] A form is discarded when you leave it — Android: Close and back ask “Discard changes?” (“Your unsaved changes to this file will be lost.”) when the text changed, and leave at once otherwise (device: edit a file, change it and swipe back slowly; the predictive animation starts and “Discard changes?” asks)

### Files

- [x] **Upload files** adds or replaces files at the paths given, which start as their names (tested) — Android: the system document picker (several at once, no storage permission), then a full-screen **Upload files** page with a row for each file, its path in monospace over its name and size. A row opens a dialog to change the path, and **Upload** is in the top app bar (screenshot)
- [x] Every file needs a path: “Enter a path for each file.” Uploading reads “Uploading <n> of <total>…” (tested)
- [x] Files leave the form as they are uploaded. A failure lists those uploaded: “Uploaded <paths>. Could not upload <path>. <message>” (tested)
- [x] An upload whose result is uncertain is repeated as it was, unless its path changes: “Could not confirm that <path> was uploaded. Upload again to retry it.” (tested)
- [x] Closing the form after some files were uploaded shows them on the skill's page (tested)
- [x] **New file** asks for a path (“references/notes.md” as its placeholder) and adds an empty file there with **Create**, unless the skill has one: “<path> already exists in this skill.” An empty path reads “Enter a path.” The new file opens in the editor (tested, also against the sandbox) — Android: a dialog with the path field and its problem
- [x] A new file whose result is uncertain says “Could not confirm that <path> was created. Create it again to retry.”, and creating it again repeats the request, unless the path changed (tested)
- [x] Files are written one at a time, each at the version read with `GET /skills/{name}` just before it, since Fleet does not return the version a write gives a skill (tested, also against the sandbox)
- [x] Files other than `SKILL.md` have **Delete file** (screenshot) — Android: a quiet text button in the error color at the end of the file's page
- [x] Skills have **Delete skill** (screenshot) — Android: a quiet text button in the error color at the end of the skill's page
- [x] Deleting asks first: “Delete <path or name>?”, with “It is removed from <name>.” or “Its files are deleted too, and agents can no longer load it.” (screenshot)
- [x] Deleting sends `DELETE` with `If-Match` the version the page loaded and an `Idempotency-Key`. The button reads “Deleting…”, then “Retry delete” after an uncertain failure with “Could not confirm the deletion. Retry to confirm it.”, which keeps the same key and version (tested, also against the sandbox)
- [x] A 412 closes the confirmation and shows the page again with “This skill changed since it was loaded. Check the file before deleting it.” or “… Check it before deleting it.” (tested)
- [x] A deleted file returns to its skill, and a deleted skill to the list (tested) — Android: the page closes back to it where it is below, and otherwise takes its place

### Import from zip

- [x] **Import from zip** creates a skill from a zip archive with its files at the top level or in a single folder, leaving out macOS's `__MACOSX` folder (tested) — Android: a text button at the end of the list opens the system document picker for a `.zip`. The archive is read off the main thread, refusing one over 64 MiB (“The archive is larger than 64 MiB, more than a skill can hold.”) rather than holding it
- [x] The archive is read on the device from its central directory. Entries may be stored or deflated and are checked against their CRC-32 and size, and inflating stops once a file holds more than it said: “This zip archive is damaged.” (tested) — Android: `java.util.zip`'s `Inflater` and `CRC32`, with no new dependency
- [x] Encrypted (“Encrypted zip archives can’t be imported.”) and ZIP64 (“ZIP64 archives can’t be imported.”) archives, names that are not UTF-8 (“The archive has a file name that is not UTF-8.”), other compression (“<path> is compressed in a way that can’t be read. Use deflate or none.”) and files that are not zip archives (“This file is not a zip archive.”) are refused (tested)
- [x] The end of the central directory is found past a comment that looks like it (tested)
- [x] Skills beyond Fleet's limits are refused before anything is written: “The archive has no SKILL.md at its top level or in a single folder.”, “The archive has more than one <path>.”, “A skill can have at most 256 files.”, “<path> is larger than 10 MiB, the most a skill file can be.” and “The files add up to more than 40 MiB, the most a skill can hold.” (tested)
- [x] The skill's name comes from the `name` line of the `SKILL.md` frontmatter, unquoted and without a comment, or “SKILL.md has no name in its frontmatter.” (tested)
- [x] `SKILL.md` is written first with `If-None-Match: *`, so an existing skill of that name is left as it is: “A skill named <name> already exists.” (tested)
- [x] Importing reads “Importing <name>: <n> of <total> files…”, and opens the new skill when done (tested) — Android: “Reading the archive…” first, announced politely under the button
- [x] If a file fails, the files before it stay in the new skill and the error names them: “Imported <paths> to <name>. Could not import <path>. <message>”, or “… Could not confirm that <path> was imported.” The list reloads to show the skill (tested, screenshot)

## Providers and plugins

### List

- [x] **Providers**, under Settings, loads `GET /providers`, `GET /connections` and `GET /plugins` together — Android: loaded together (tested, also against the sandbox), from the Providers row in Settings (tested) and a Providers action in the new-agent page's top app bar
- [x] A 404 from `/plugins` makes the pages read-only, with no management actions (tested). Other plugin failures show “Could not load plugins. <message>” and still list the providers (tested, screenshot)
- [x] Providers are grouped under the plugin they use. Groups with providers come first, then unused plugins, each by name. Providers Fleet could not read form a last group named “Unknown plugin” (tested, screenshot) — Android: the grouping is tested, and shows on the Plugins page, where each plugin lists its providers. The provider list is one list by name, sorted with the device language's collator (tested), each line starting with the kind of provider: its plugin's name, or the title its schema gives (tested). Providers Fleet could not read say only “Failed to load” (screenshot)
- [x] Within a group, a bundled plugin comes before an installed one of the same name (tested)
- [x] Each plugin's name links to its page. A plugin that failed to load has a failed dot, with “failed to load” for screen readers (screenshot) — Android: a **Plugins** row ends the provider list and opens the Plugins page, which says once “Plugins are installed code. Each provider is a configured plugin.” and lists each plugin with “Bundled” or “Installed” and how many providers use it. A failed plugin is led by an error mark and its line starts “Failed to load”, which screen readers read with the row. A provider page's Plugin row opens its plugin (screenshot)
- [x] When managed, a **+** beside a loaded plugin (“Add <plugin> provider”) adds a provider of that plugin (screenshot) — Android: **Add provider**, a floating button over the provider list, asks “What do you want to add?” with a row for each loaded plugin: its schema's title or its name, and what its schema says of it or else “Bundled” or “Installed” (tested, screenshot). A plugin page has **Add provider**, read as “Add <plugin> provider”. Fleet does not report what a plugin gives agents (models, tools or workspaces), so rows do not say it
- [x] Each provider row shows its name and a status line (tested) — Android: a segmented list item led by a quiet round mark: a key when it needs a sign-in, an error mark when it failed, and only a failure in the error color (screenshot)
- [x] “Failed to load”, with a failed dot (tested, screenshot)
- [x] “Asks for more access” or “Not signed in” (prefixed with the connection title when there are several), with a sign-in dot (tested, screenshot)
- [x] “N connected”, “Signed in as <email>”, “Connected”, “Not connected”, or nothing (tested, screenshot)
- [x] With no providers, the list says “No providers configured.” (screenshot)
- [x] When managed, **Add plugin** comes at the end of the list (screenshot) — Android: **Add plugin** is the Plugins page's floating button, and ends the choice of what to add
- [x] Lists refresh without clearing text being typed or moving focus. A refresh overtaken by a newer one continues with the newest result (tested) — Android: forms hold their state in the page's ViewModel and are drawn once, so a refresh leaves them as they are
- [x] A slow load shows “Loading…” after 500 ms. A first-load failure shows “Could not load providers.” with the detail and **Retry**. A failure after the first load shows as an alert line (tested)

### Pages and navigation

- [x] Each page has its own route: list, provider, edit provider, new provider (optionally for a plugin), plugin, upgrade plugin and add plugin (tested) — Android: navigation destinations with predictive back, beside the agent list on wide screens, and one more for the Plugins page. A new provider without a plugin is the choice of what to add
- [x] Page titles are “Providers”, “<name>”, “Edit <name>”, “Add provider”, “<plugin>”, “Upgrade <plugin>” and “Add plugin” (screenshot) — Android: adding a provider is titled “What do you want to add?”, then “Add <plugin> provider”. The Plugins page is “Plugins”, and reviews over a form are “Review access”, “Review plugin” and “Review upgrade”
- [x] Back leaves forms and returns to the page they came from. Leaving to the page you came from pops history instead of pushing — Android: leaving pops back when the page below is the one left for, and otherwise takes the form's place (tested); forms ask “Discard changes?” before back or Close discards something entered (device: open Edit on a provider, change a field and swipe back slowly; the predictive animation shows the provider page and “Discard changes?” asks first). A form chosen on “What do you want to add?” closes back to it, and the provider it creates opens in place of both (tested)
- [x] A form is discarded when you leave it. Sign-ins in progress continue on other pages (tested) — Android: a form lives in its destination's ViewModel and goes with it, while its write runs for the session and finishes. Sign-ins run in `SignIns`, which lasts for the session, and a provider page shows the attempts in progress when it opens again
- [x] Returning to the list focuses the entry you came from — Android: the list scrolls to the provider or the Plugins row and requests focus on it, as Roles does, and the Plugins page does the same for a plugin (device: with a keyboard, open a provider low in the list with Enter, press Escape; that provider is focused)
- [x] Missing pages say “This provider could not be found.”, “This plugin could not be found.”, “This Fleet can’t change plugins or providers.”, “This provider can’t be edited.”, “<plugin> isn’t loaded, so it can’t have new providers.” or “Only installed plugins can be upgraded.” (tested, screenshot)
- [x] A form drawn before Fleet turned out not to manage plugins is disabled with “This Fleet can’t change plugins or providers.” (tested)

### Provider page

- [x] The header shows the provider's name and “Plugin <link>” when readable, then “Failed to load: <error>” (or “Failed to load.”) when it failed (screenshot) — Android: the name in a large top app bar with its status line below it, and the plugin as the first row under **Setup**, which opens it
- [x] A **Sign-in** section shows its connection cards, and is hidden when there are none (screenshot) — Android: first, between the header and **Setup**
- [x] **Configuration** lists values by key, as text, lists and named rows. Values nested too deep are shown as JSON (screenshot) — Android: a Configuration row sums the values up in two lines, by the titles the schema gives them, and opens the provider's form. When the provider can't be edited here, it opens a page of the values in `ValueView`, as in Trace
- [x] **Access** lists the granted capabilities in plain words, marked “(high risk)” where it applies, or “No access” (tested, screenshot) — Android: an Access row sums them up in a few words, such as “1 web address · Sign-ins · Writes roles · 1 directory” (tested), with a warning icon read as “Includes high-risk access” when any is high risk. It opens a page of the lines (screenshot)
- [x] When managed and readable, the header has **Edit**. When managed, the page has **Delete provider** (screenshot) — Android: **Edit** is a pencil action in the top app bar, and **Delete provider** a quiet text button at the end
- [x] **Delete provider** confirms with “Delete <name>?” and “Its saved sign-ins are deleted too. Roles that use it stop working until it is recreated.”, then sends `DELETE /providers/{name}` with `If-Match` the version. The button reads “Deleting…” while sending (tested, screenshot, and against the sandbox) — Android: an M3 dialog that cannot be dismissed while it sends
- [x] A 412 closes the confirmation, refreshes the lists and shows “<name> changed elsewhere. Check it before deleting it.”, adding “ Could not load the current version. …” if the refresh fails. Other errors show in the dialog (tested, screenshot)
- [x] After deleting, the app returns to the provider list (tested)
- [x] A provider's errors show only on its own page, and are kept until that page next opens (tested) — Android: the page on screen registers with `ProviderRegistry.showing`, and other providers' errors wait in `keepFailure` until their page opens

### Plugin page

- [x] The header shows the plugin's name and “Installed” or “Bundled”, then its load failure (screenshot) — Android: “Installed” or “Bundled” as the top app bar's subtitle
- [x] **Providers** lists its providers with status, or “No providers”, and has **Add provider** when the plugin is loaded (screenshot) — Android: **Add provider** is the page's filled button, under the header
- [x] **Component** shows the Address, SHA-256 and “Can use” (its imports, or “Nothing”) (screenshot) — Android: rows: the address and the SHA-256, shortened to its first 12 and last 8 characters, each with Copy for the whole, and “Can use” as a count of interfaces that opens the list
- [x] An installed plugin shadowed by a bundled one is shown under “Installed, not used” with its own details (screenshot)
- [x] **Remove plugin** is offered for installed plugins that no provider uses, and for shadowed installed plugins (screenshot) — Android: a quiet text button after the plugin's rows. A removed plugin returns to the Plugins page (tested)
- [x] **Remove plugin** confirms with “Remove <name>?” and “Providers can no longer be created from it.”, then sends `DELETE /plugins/{name}` with `If-Match`. The button reads “Removing…”. A 412 shows “<name> changed elsewhere. Check it before removing it.” (tested, screenshot)
- [x] An installed plugin's header has **Upgrade** when managed (screenshot) — Android: an upgrade action in the top app bar

### Add and upgrade plugin

- [x] The add form asks for a Name (letters, digits, - and _, which cannot be changed later) and an Address (“https://… or oci://…”, “An HTTP or HTTPS URL, or an oci:// reference.”) (screenshot) — Android: rows that open dialogs with the help; the Address row shows “https://… or oci://…” until set
- [x] The upgrade form asks for the Address only, prefilled with the current one (tested, screenshot)
- [x] The address must match `^(https?|oci)://\S+$`: “Enter an HTTP or HTTPS URL, or an oci:// reference.”. The name must be valid: “Enter a plugin name of letters, digits, - and _.” (tested)
- [x] **Check** (“Checking…”) sends `POST /plugin-previews` with `{url, name?}` and shows the SHA-256 and the imports under “Can use” (or “Nothing.”) (tested, screenshot) — Android: **Check** in the top app bar opens “Review plugin” or “Review upgrade” over the form, with **Install** or **Upgrade** in its top app bar, the SHA-256 row with Copy and “Can use” as a count that opens the list. Back returns to the form, and **Check** reopens the same result until something changes
- [x] An upgrade lists providers before the preview, so that a provider changed after it was listed fails the upgrade (tested)
- [x] An upgrade says “This is the installed component.” when the hash is unchanged (tested)
- [x] An upgrade shows changed imports (“Can now use”, “Can no longer use”, or “No change in what the code can use.”) (screenshot) — Android: rows with counts that open the lists
- [x] For each provider, an upgrade shows “Fails with this version: <error>”, or “The new version does not describe what it needs.”, or the change in what it needs (“Now needs”, “No longer needs”, “No change in what it needs.”), or “It needs no access.” for a new one (tested, screenshot) — Android: a row for each provider sums it up, the failure in the error color, and opens a page with the whole
- [x] When an upgrade would change a readable provider's grant, or it newly needs workspaces that were not chosen, the form offers “Update this provider’s access” (tested, screenshot) — Android: a switch on the provider's page, and its row then says “Access will be updated”
- [x] Checking that box shows the access changes and directory and workspace choices, which start from the provider's existing choices (tested, screenshot) — Android: the choices are rows, as in the access review. A directory still to choose opens that provider's page and its row says so
- [x] An upgrade replaces only the chosen providers' capabilities, at their listed version, and never sends their config (tested)
- [x] Any edit invalidates the check result. Submit is disabled for 600 ms after a check, so a second tap cannot install (tested)
- [x] **Install** (“Installing…”) sends `PUT /plugins/{name}` with `{url, sha256}` and `If-None-Match: *`. **Upgrade** (“Upgrading…”) sends `PUT` with `If-Match`, adding `providers` only when some were chosen (tested) — Android: sent once without an idempotency key, as Fleet Web does; the preconditions guard them
- [x] Install errors: 412 reads “A plugin named <name> already exists. Nothing was changed.”, and other 4xx read “<message>\nNothing was changed.” (tested)
- [x] A 412 on upgrade reloads the plugin and shows “<message>\nNothing was changed.”, or leaves the page if the plugin was removed elsewhere (“<name> was removed elsewhere.”) (tested) — Android: for the Plugins page
- [x] A 5xx or network error reads “<message> The change may still have been made. Check before trying again.” (tested)
- [x] A new plugin opens on its page (tested)

### Provider form

- [x] The new-provider form asks for a Name (letters, digits, - and _: “Enter a provider name of letters, digits, - and _.”) and a Plugin chosen among loaded plugins, defaulting to the chosen plugin. With no loaded plugins it says “No plugins are loaded.” and cannot submit (tested, screenshot) — Android: the plugin is chosen first, on “What do you want to add?”, which says “No plugins are loaded.” with nothing to choose. The form's Name row opens a dialog with the help, and its Plugin row shows the plugin chosen
- [x] The edit form shows the plugin as fixed text (screenshot) — Android: a Plugin row that is read, not set
- [x] The configuration form follows the plugin's schema, with the same controls and rules as role parameters, or a single JSON “Configuration” field when the plugin describes no properties (tested, screenshot) — Android: the shared settings rows, each with its value in a line and opening a focused editor: required settings under **Configuration**, the rest under **Optional**; with a shadowed installed plugin, the schema of the bundled one in use (screenshot)
- [x] A value that may also be null has the control of its type (tested)
- [x] A switch left unset shows its default, which is off when the schema gives none (tested, screenshot)
- [x] An empty field shows the schema's default as its placeholder, and emptying a saved value saves null (tested, screenshot)
- [x] A list of text or numbers is written one item per line. Reset leaves it unset and out of the config, while emptied it is saved as an empty list, and the field says which (tested in the shared fields, screenshot)
- [x] An object that takes only the properties its schema names has a field for each. A list of such objects has entries with **Add** and remove, and objects by name have a name on each entry (tested in the shared fields, screenshot)
- [x] A saved value that was not edited is sent exactly as it was (tested)
- [x] Required fields say “Required” and are asked for before the review (tested, screenshot)
- [x] Only values with no schema to lay them out, or saved values that the fields could not show unchanged, keep a JSON field (tested)
- [x] Saved keys the schema does not name keep their own fields (tested)
- [x] When the saved configuration cannot be read, the form says “The saved configuration can’t be shown. Enter it again.” and requires JSON (“Enter the configuration as JSON, or {} for none.”) (tested)
- [x] Each setting is a row with its label and description beside its control, or below it on a phone (screenshot) — Android: each setting is a row with its label and its value in a line, and its description is in the editor it opens, as in the role editor
- [x] Each form keeps its error and actions in view at the end — Android: the action is in the top app bar, as in the role editor, and the error in a bar above the keyboard (screenshot)
- [x] Secret (`writeOnly`) fields start empty, with the hint “Leave empty to keep the saved value.”. Left empty, they are left out of the config so Fleet keeps the saved secret (tested, screenshot) — Android: the hint is in the secret's dialog, and its row says “Unchanged”, “Changed” or “Will be removed”, never the value
- [x] **Remove saved value** beside a secret, when editing, disables the field and sends `null`, which removes it (tested, screenshot) — Android: a **Remove saved value** button in the secret's dialog, read as “Remove saved value of <title>”, which dims the field and keeps touches and focus out. **Keep saved value** undoes it, and Cancel puts both back
- [x] A new provider's secrets are read like any other field (tested)
- [x] Changing the plugin rebuilds the configuration fields (tested) — Android: the plugin is chosen before the form, so choosing another opens a new form

### Access review

- [x] **Review access** (“Checking…”) sends `POST /provider-previews` with `{plugin, config, name?}` and shows the access the requirements need. Any later edit other than the name invalidates the review (tested, also against the sandbox) — Android: the review opens as a page over the form, with **Create** or **Save** in its top app bar. Back returns to the form, and **Review access** reopens the same review until it is invalidated (screenshot)
- [x] Without requirements, the review says “The plugin does not describe what it needs.” and starts from the current grant (or nothing for a new provider) (tested)
- [x] Access lines use these words, one per grant (tested):
- [x] `blobs` reads “Read and create attachments” and `workers` reads “Keep private workers between calls” (tested)
- [x] `credentials` reads “Read saved sign-ins for this provider” (tested)
- [x] `agents` reads “Create agents, message them and read their history” (tested)
- [x] `tool_calls` reads “Read and cancel the agent’s other tool calls” (tested)
- [x] `http` origins read “Send requests to <origin>” (tested)
- [x] `filesystem` mounts read “Mount <host_path or ‘a directory’>[ read-only] at <guest_path>” (tested)
- [x] `process` entries read “Run: <program args…>” with “(in <cwd>, setting <env>, with Fleet’s environment)” and shell-style quoting, and `process: true` reads “Run any program on the server” (high risk) (tested)
- [x] `workspaces` read “Use workspaces from <name>”, or “Use workspaces” (tested)
- [x] `roles: "read"` reads “Read roles”, and `roles: true` reads “Read and write roles” (high risk) (tested)
- [x] `skills: "read"` reads “Read skills”, and `skills: true` reads “Read and write skills” (high risk), since agents follow the skills they load (tested) — Android: an Access row sums them up as “Reads skills” or “Writes skills”, the second marked high risk (tested)
- [x] Running any program, writing roles or skills and managing plugins and providers are the high-risk grants, and `skills: false` lists nothing (tested)
- [x] `registry: "read"` reads “View plugins and providers”, and `registry: true` reads “Manage plugins and providers, with full control of Fleet” (high risk) (tested)
- [x] Unknown capabilities read “<key>: <JSON>”, and false, null and empty values are skipped (tested)
- [x] High-risk lines are marked “(high risk)” and styled as a caution (tested, screenshot) — Android: in the error color with a warning icon
- [x] Editing also lists “Added access” and “Removed access”, or “No change to access.” (tested, screenshot)
- [x] Each mount that needs a host directory has a field, “Directory for <guest path>” (“Server directory”, “[Read-only. ]A path on the server, relative to Fleet’s config directory.”) (screenshot) — Android: a row under **Choices**, with the path or “Not set”, that opens a dialog for a path on Fleet's server, not a device folder picker, with the help in it
- [x] Workspace requirements offer “Workspaces from” checkboxes of provider names, or “No providers to choose from.” (tested, screenshot) — Android: a row naming the chosen providers, or “None chosen”, that opens a dialog of checkboxes
- [x] An empty grant is left out of what is sent, and grants are compared by what they allow, ignoring order and empty grants (tested)
- [x] **Edit as JSON** holds the exact capabilities that will be granted and stays in step with the choice fields both ways. Bad JSON reads “Access is not valid JSON. …” or “Access must be a JSON object.” (tested, screenshot) — Android: **Edit as JSON** in the review's overflow menu opens a full-screen editor with the problem above the text. While the JSON can't be read, an “Access as JSON” row says why in the review and opens it (screenshot). “Access is not valid JSON.” is followed by the parser's own first line, as Settings in the role editor
- [x] A mount without a directory blocks saving with “Choose a server directory for <guest path>.”, which focuses its field or the JSON (tested) — Android: its row takes focus and says so in the error color (tested, screenshot)
- [x] After the review, the submit button reads **Create** or **Save** (“Saving…”), and is disabled for 600 ms after the review appears (tested, screenshot) — Android: in the review page's top app bar
- [x] Saving sends `PUT /providers/{name}` with `{plugin, config, capabilities}`, using `If-None-Match: *` to create or `If-Match` the version to edit (tested, also against the sandbox) — Android: sent once without an idempotency key, as Fleet Web does. Fleet takes the same create again as a replay, so only a different body under a taken name reads as taken
- [x] A 412 when creating reads “A provider named <name> already exists.” (tested, also against the sandbox)
- [x] A 412 when editing reloads the lists and shows the form again with “This provider changed elsewhere and was reloaded. Review it and save again.”, or leaves with “<name> changed elsewhere and can’t be read.” or “<name> was deleted elsewhere.” (tested)
- [x] A new provider opens on its own page, ready to sign in. An edit returns to the page it came from (tested)

## Connections and OAuth sign-in

- [x] Each connection card shows the connection's title, the account (its email, “Connected” or “Not connected”) and its description (screenshot) — Android: a card led by a round mark, a check when signed in and a key when it needs a sign-in, as the provider list's marks
- [x] A connected card has **Manage connection** (only for `https://` URLs, opened outside the app) and **Sign out** (screenshot) — Android: at the end of the card, below any sign-in it asks for
- [x] **Sign out** sends `DELETE /connections/{id}/credential` and refreshes. If `revocation_confirmed` is false it says “Signed out locally. Remote revocation could not be confirmed. You can disconnect the app in your provider’s settings.” (tested) — Android: it also ends a sign-in in progress, as Fleet Web does
- [x] Sign-in choices: API-key methods, plus OAuth methods unless `available` is false. With no choice left, an unconnected card says “No sign-in offered.” (tested, screenshot) — Android: the provider list's “Not signed in” uses the same choices
- [x] A connected card with `requested_scopes` says “This service asked for more access.” and offers its OAuth methods. A single method is titled “Grant access”. The current sign-in stays until the new one completes (tested, screenshot)
- [x] Sign-in methods are shown as equal choices in one row (screenshot) — Android: OAuth methods are tonal buttons in a row that wraps, and API keys are fields below them
- [x] An API-key method is a password field (placeholder: the method title, read as “<connection> API key”) with **Save** (“Save <method>”). It sends `PUT /connections/{id}/credential` with `{method, key}`, clears the field only if it still holds the sent value, and refreshes (tested, screenshot) — Android: the method title is the field's label, and **Save** is enabled once something is typed
- [x] An OAuth method button starts `POST /connections/{id}/authorizations` with `{method}`. While starting a resource method, the button reads “Connecting…”, and all of the card's sign-in buttons are disabled during the attempt (tested, screenshot)
- [x] A resource method refreshes the connections before starting, so Fleet can discover its sign-in server (tested)
- [x] Once started, the card says “Sign in at <issuer host> to connect <resource host>.” when an issuer and resource are known, or otherwise “Complete sign-in in the browser.” (tested), with **Open sign-in page**, which is focused for resource methods — Android: the text and button in a panel with a loading indicator (tested, screenshot); the button requests focus when a resource's attempt starts (device: with a keyboard, start a resource sign-in with Enter; **Open sign-in page** is focused)
- [x] Non-resource methods open the sign-in page straight away — Android: `attempt.url` opens with `ACTION_VIEW` in the user's default browser, never a WebView or Custom Tabs, and only `http` and `https` addresses open (tested that the page is opened once and a failed start opens nothing) (device: start an OAuth sign-in; the default browser opens at the provider's page)
- [x] The app polls `GET /connections/{id}/authorizations/{attempt}` every second, with a 40 s timeout per request, for up to 11 minutes. `failed` shows its error or “Sign-in failed. Please try again.”, and running out of time shows “Sign-in expired. Please try again.” (tested) — Android: polling runs for the session, not the page
- [x] On completion or failure, the attempt is cleared, the buttons are re-enabled and the lists refresh (tested)
- [x] When an attempt returns to a loopback address (or names none), the card says “If the sign-in page can’t reach Fleet, paste the address it finished on here.”, with a URL field (“Sign-in page address”) and **Finish sign-in** (tested, screenshot) — Android: the field has a **Paste** action that takes the clipboard's text
- [x] **Finish sign-in** sends `POST /connections/{id}/authorizations/{attempt}/callback` with `{url}` and clears the field if unchanged. Polling then reports the outcome (tested, also against the sandbox)
- [x] What the callback page does, finishing a sign-in from the address it ended on, is covered by the paste form — Android: the app cannot receive `127.0.0.1` redirects or pass its own `redirect_uri`. It always sends no `redirect_uri`, so Fleet listens itself or uses its public callback, and relies on the paste form. Returning to the app fills an empty field from the clipboard when it holds a plain HTTP loopback address whose `state` is the attempt (the system shows its paste notice). While such an attempt waits, Fleet appears in the share sheet for text as “Finish sign-in” (an activity alias turned on only then), and a shared address fills the field of the attempt it names, or the only one waiting, and opens its provider's page. The matching is tested and the sandbox run pastes the address its sign-in page redirected to. No Fleet change is needed: an app-claimed redirect would need Fleet to accept a non-loopback redirect URI for registered clients, and is not built (device: finish a loopback sign-in in the browser, copy the failed page's address and return to Fleet; the field fills. Then share the address from the browser to “Finish sign-in”; the provider's page opens with it filled)
- [x] The callback page's messages have Android equivalents for the paste flow: success is shown by polling, and a failed callback shows Fleet's error or “Sign-in failed.” (tested) — Android: a refused address shows Fleet's error on the provider's page and stays in the field. A callback Fleet records as failed is reported by polling, with Fleet's error or “Sign-in failed. Please try again.”
- [x] Attempts in progress continue while the user moves to other pages. Errors belong to the provider's page (tested)
- [x] Redraws keep the text in the key and address fields, and the focused control with its caret (tested) — Android: key fields live in the provider page's ViewModel, keyed by connection and method, and address fields with their attempt for the session; cards are lazy items keyed by connection, so a refresh keeps their controls and focus

## Notifications

- [x] Settings has a **Notify when agents finish** switch, with the hint “In this browser” — Android: “On this device”. Shown only when a push transport is available — Android: UnifiedPush is always built in, so the switch always shows, and without a distributor it explains what is missing (screenshot)
- [x] Turning the switch on asks for notification permission only then — Android: `POST_NOTIFICATIONS` (device: on a fresh install, open Settings; no prompt shows. Turn on **Notify when agents finish**; the system asks then)
- [x] Denied permission hides the switch and says “Notifications are blocked. Allow them for this site in your browser settings.” — Android: “Notifications are blocked. Allow them for Fleet in system settings.”, with a link to the app's notification settings — Android: the switch stays in place, disabled, and the state is read again on each resume (tested, screenshot)
- [x] Turning on reads `GET /notifications` for the VAPID public key (base64url), subscribes with it, then registers the device — Android: UnifiedPush behind a `PushTransport` interface, with AND_3 broadcasts implemented in the app, P-256 `p256dh` and `auth` keys, the private key in Android Keystore, and `aes128gcm` (RFC 8291) decrypted in the app. Without a distributor, it explains that one is needed. The order of requests and the decryption are tested (RFC 8291's example), and the no-distributor note is in a screenshot (device: with a distributor such as ntfy installed, turn notifications on, let an agent finish with the app in the background; a notification arrives)
- [x] Registration sends `PUT /notifications/devices/{id}` with `{transport: "web_push", label, endpoint, keys: {p256dh, auth}}`. The ID is a random 128-bit decimal, created once per device and reused — Android: it sends `Origin` as the server's own origin, which Fleet uses to name itself to the push service and to link to agents (tested, also against a local server)
- [x] The label names the browser and platform, such as “Chrome on Android” (tested) — Android: “Fleet on <device model>” or “Fleet on Android” (tested)
- [x] A subscription whose server key differs from the one Fleet now reports is dropped and replaced (tested) — Android: each hourly resync passes Fleet's current key to the transport (tested), and UnifiedPush unregisters and registers anew with new keys when it differs from the one it holds (device: change Fleet's VAPID key, reopen the app after an hour or more; notifications still arrive)
- [x] A failure to turn on shows “Notifications could not be turned on. <message>” and leaves the device unsubscribed. A server without the endpoints reports this error (tested, screenshot)
- [x] Turning off unsubscribes, sends `DELETE /notifications/devices/{id}` and forgets the device ID (tested)
- [x] On each return to the foreground, the state is resynced. Without a subscription or permission, the app unsubscribes and removes the device. With both, it re-registers at most once an hour (tested) — Android: also when the distributor ends the subscription or gives a new endpoint
- [x] Switch changes are serialized, and the switch shows busy until the queue drains (tested, screenshot) — Android: the switch is disabled and reads “Updating”
- [x] Payloads use Declarative Web Push (`web_push: 8030`) with `notification.title`, `body`, `navigate` and `tag`. A message that cannot be read shows a general notification, “Fleet” with “An agent finished” (tested)
- [x] Each agent has at most one notification, tagged `agent-<id>`. A later one replaces it — Android: use the tag as the notification tag or ID (tested) — Android: in a “Finished agents” channel
- [x] No notification is shown while that agent is open and visible (tested) — Android: the agent on top of the back stack while the app is started
- [x] Selecting a notification opens that agent in the existing app, or starts the app — Android: a PendingIntent to the agent destination, reading the agent from `tag` or the `#agent/<id>` in `navigate` and never following other URLs (tested); a single-top activity opens it over the list (device: tap a notification with the app closed and again with it open on another screen; each opens the agent, and back returns to the list)
- [x] Opening an agent, or returning to the app with it open, closes its notification (tested)
- [x] Deleting an agent closes its notification — Android: do it in `SignedInSession.agentsRemoved`, which hears every removal (tested) — Android: so does settling it, here or elsewhere
- [x] Delivery is at least once, so a repeat after a server restart is replaced by tag rather than doubled (tested)
- [x] Interrupted turns do not notify, and turns that complete with queued messages do not either (server behavior) — Android: nothing to do in the app
- [x] Sign-out removes this device from Fleet. Other devices keep their subscriptions (tested)

## Settings

- [x] Settings is reached from the gear at the foot of the agent list — Android: a settings destination from the list pane — Android: the gear in the list pane's top app bar; Settings opens beside the list on wide screens (screenshot)
- [x] Settings has rows for **Roles**, **Skills**, **Providers**, **Notify when agents finish**, the keyboard shortcuts and **Sign out** (screenshot) — Android: grouped rows with icons and short hints, and the server's address
- [x] The **Skills** row shows only when Fleet has `GET /skills` (Fleet #76). Fleet is asked when the app starts and again each time Settings opens while the row is hidden (tested) — Android: asked when Settings opens until a list succeeds, and kept for the session; a 404 from `GET /skills` hides the row (tested, screenshot)
- [x] During a connection problem other than being offline, Settings explains that Fleet is unreachable — Android: name the configured server address and suggest checking it, rather than the web's port 1337 and FLEET_API_URL wording (screenshot)
- [x] Choosing Roles, Skills or Providers closes Settings and opens that page — Android: they open over Settings, so back returns to it (tested: the rows open their pages)
- [x] The server address and token can be changed — Android: an addition required by direct connection. Changing the server signs out first: the Server row asks “Change server?” and signs out, and the sign-in form keeps the address to edit, also after a restart (tested)

## Errors, offline and loading states

- [x] Write failures show their message briefly (toasts or snackbars) and never block the view (tested: 6.5 s, or 12 s with an action; screenshot) — Android: a short message above the composer
- [x] View load failures show in the status area at once, with **Retry** — Android: in place of the page that failed: conversations, role pages and provider pages (screenshot)
- [x] Role and provider pages show “Loading…” only after 500 ms, and conversations only after 1 s (tested) — Android: conversations, the role list, role pages, skills and skill pages loaded earlier this session show at once and refresh behind, and provider pages keep the session's lists (tested)
- [x] Without a connection, drafts, attachment references and the unconfirmed send stay available, but nothing is sent until Fleet is reachable — Android: a send that gets no answer keeps its draft and exact request until the user retries it (tested)
- [x] API responses, credentials, model streams and writes are never cached for offline use — Android: no HTTP cache for API calls — the OkHttp client has no cache, and the agent list, cached conversations and pages live in memory for the session
- [x] Errors use Fleet's own messages where available, and keep the user's draft wherever a write fails (tested)
- [x] Toasts and snackbars about an agent go with it when it is deleted — Android: messages about an agent carry its ID, and the composer and the status menu drop them, with their dialogs, when it is removed (tested)

## Keyboard shortcuts

- [x] Ctrl/⌘ Shift O starts a new agent — Android: Ctrl+Shift+O on hardware keyboards, and Android's usual Ctrl+N, which focus the composer where the new-agent page shows beside the list (tested: the keys; the activity hears Ctrl shortcuts no control handled)
- [x] Ctrl/⌘ B shows or hides the list — Android: Ctrl+B on expanded layouts, where **Hide agent list** and **Show agent list** do the same. On compact layouts it goes back to or forward from the list (tested: the keys) (device: with a keyboard on a tablet, press Ctrl+B twice; the list hides and returns. On a phone in an agent, Ctrl+B shows the list and again returns to the agent)
- [x] Ctrl/⌘ Enter sends a message (tested) — Android: Ctrl+Enter, or plain Enter, on a hardware keyboard
- [x] Alt Enter queues for the next turn (tested)
- [x] Escape closes the open dialog or menu first, then the drawer — Android: Escape and the back key follow the same order, since Android turns an unhandled Escape into Back, which closes dialogs and menus first (device: on a phone with a keyboard, open an agent's actions and press Escape twice; the menu closes, then the agent returns to the list)
- [x] Settings lists these shortcuts: “New agent”, “Show or hide the sidebar”, “Send a message” and “Queue for the next turn” — Android: also register them with the Keyboard Shortcuts Helper (Meta+/) — Android: “Show or hide the agent list”, in a dialog with each shortcut's keys (screenshot); the system helper's list needs a check with a keyboard
- [x] Tab stays within the open drawer on phones — Android: phones show one screen at a time, so there is nothing else to tab to (device: on a phone with a keyboard, press Tab repeatedly on the agent list; focus cycles through the list's controls only)
- [x] Shortcuts are ignored while a dialog or menu is open — Android: dialogs, sheets and menus are windows of their own, whose keys do not reach the activity's shortcuts. A Trace row's details sheet on a phone is part of the agent's screen, like the details pane, so shortcuts still work while it is open, as they do in Fleet Web with a row's details expanded (device: open Rename… and press Ctrl+Shift+O; nothing happens behind the dialog)

## Accessibility and motion

- [x] Every icon-only control has a label: “New agent”, “Settings”, “Trace” (on Android a labelled menu item, **Show trace**), “Scroll to latest”, “Attach images”, “Send message”, “Interrupt agent”, “Queue for the next turn”, “Close …”, “Remove <name>”, “Copy …” and “Dismiss notification” — Android: content descriptions, with Material's 48 dp touch targets (tested: every control on the list, a conversation, Trace, Settings and sign-in has a label, the collapsed **New agent** button included)
- [x] Messages announce themselves as “Your message”, “Agent response” and “Agent response in progress” — Android: semantics on each message (tested)
- [x] Status, stall notices, the working indicator and attachment progress are announced politely, and form errors are announced as alerts — Android: liveRegion semantics: polite for the connection pill, “Reconnected”, stall notices, the working indicator, attachments, “Loading…” and Settings' notification state; assertive for sign-in, dialog, role editor and parameter errors (device: with TalkBack, lose the network, send to a stalled agent, attach an image and submit a bad token, and hear each once)
- [x] Toggle and pressed states are exposed for Trace and the list sections, and expanded states for menus and rows (tested) — Android: Trace is a menu item named for what it does, **Show trace** or **Show chat**, and TalkBack hears “Showing trace” or “Showing chat” as it changes; the list's sections are toggle buttons, the open agent's row is selected, Trace rows offer **Show details** and the one whose details are open is selected, and role page rows and the agent actions button say “Expanded” or “Collapsed”
- [x] Focus moves to the page heading when a page opens, unless the user moved it. On returning to a list, focus goes to the item they came from — Android: each page has a pane title, which TalkBack announces as it opens, and its visible title is a heading; an agent's screen gives the top app bar focus once placed when nothing has it. Coming back to the agent or role list with a keyboard focuses the row left (tested: the titles are headings and pane titles) (device: with TalkBack, open Settings and hear its name; with a keyboard, open an agent from the list on a phone, go back and see its row focused)
- [x] Focus is never lost when a focused control disappears. It moves to the nearest sensible control — Android: done for the connection's **Retry now**, a list row that moves to another section, the stall notice, a finished running call, **Show all** and **Show more**, the agent menu, the role chooser and the role editor (tested), Trace details (opening them moves focus into them and closing gives it back to the row; tested), and the composer's queue button; elsewhere Compose moves focus on (device: with a keyboard, focus a running call's **Show call** in Trace and let the call finish, then press Tab; focus continues from the next call or the top bar)
- [x] After a tap, click or swipe, the control that receives focus draws no focus ring until a key is pressed — Android: the platform default for touch mode (device: tap a button, see no focus ring; press Tab and see one)
- [x] Rows and buttons respond visibly when pressed — Android: Material ripples, and the send button squares its corners (device: press and hold an agent row, a Trace row and send; each shows a ripple, and send squares its corners while held)
- [x] Menus and dialogs open and close in about a tenth of a second (0.12 s), and sheets and the drawer in about a quarter (0.24 s) — Android: Material 3 Expressive motion instead of fixed times (device: open and close the agent actions menu, turn it to **Snooze** and back, and open Rename… and the role chooser sheet on a phone; each moves quickly and smoothly with Material's motion, without stutter)
- [x] New messages rise in over 140 ms, removed elements fade over 100 ms, the composer moves between pages over 220 ms, and the docked list slides over 180 ms — Android: new messages rise over 140 ms; the rest follows Material motion. Screens change with Material's transition patterns, timed by the theme's motion springs, rather than Navigation 3's default 700 ms crossfade. Going deeper, as from the list to an agent, an agent to its role or Settings to Roles, uses the shared axis: the new screen slides 30 dp in from the end side (the left in right-to-left layouts) as the old one slides toward the start, the old one fading out in about 90 ms before the new one fades in, so they never show through each other. Back out without a gesture moves as a released back gesture does (see predictive back). Peer screens fade through: the old content fades out, then the new fades in from 92 % size. That covers a screen that replaces another, such as the next agent, a notification's agent or a just-created agent replacing the new-agent page. Beside the list on wide windows the detail pane alone moves, along the shared axis going deeper, as back does going back, and fading through to another agent chosen in the list, Settings or the new-agent page. The list's sections, and chat and Trace, are views of one screen rather than pages, so only the switching content (the rows; the chat or Trace) crossfades in place over the theme's fast effects spring, about 150 ms, with no scale or slide; the navigation bar, top bar, New agent and the composer stay still, a new section opens at its top, and Chat and Trace keep the same event in view. After a back gesture the screens carry on from its preview rather than taking a second transition. Sign-in and the signed-in app, menus, dialogs and sheets keep their fades (tested: offsets, scale and fade mid-transition on a phone and in the pane, right-to-left, sections and chat and Trace crossfading at full size, no second transition after a gesture, and changes at once with animations removed; screenshots mid-transition) (device: watch a reply arrive at the end of a chat; it rises a few pixels into place. Open Settings from the list, then Roles, and go back with the back button; the page leaves as a released back gesture does)
- [x] A sheet follows a downward drag from its top, or from content scrolled to its top. It closes when released past a third of its height or flicked (faster than 0.5 px/ms) — Android: Material bottom sheets (device: drag the role chooser sheet down slowly; released before a third it settles back, past a third it closes. A quick flick down closes it from anywhere)
- [x] A tap outside a dialog closes it unless an action is pending — Android: dialogs keep themselves open while their write runs (device: in airplane mode, rename an agent and tap outside the dialog while it says “Saving…”; it stays open until the save settles)
- [x] The phone drawer follows the finger and settles by projected position, so a flick opens or closes it (velocity over 0.3 px/ms) — Android: on phones the list is its own screen. Predictive back matches the system's default cross-activity back animation (AOSP `DefaultCrossActivityBackAnimation`, which apps get between activities since Android 15) rather than Navigation 3's default, which shrinks the screen evenly toward the middle with square corners, so Fleet's pages go back as other apps' do. The gesture's progress is eased as the system eases it (cubic 0.1, 0.1, 0, 1). Both screens shrink to 90 % with rounded corners (the display's own radius). The leaving screen moves right to keep 8 dp from the window's right edge, or shrinks in place when the swipe started at the right edge (a button's preview, with no edge, moves as from the left). The screen below waits 96 dp to the left, whichever the edge, under a black scrim of 20 % in the light theme and 80 % in the dark one, and both follow the finger up or down, eased, by at most what keeps 8 dp from the top and bottom. On release both carry on from exactly where the gesture left them over 450 ms, with Material's emphasized easing over the system animator's default accelerate-decelerate time: the leaving screen grows back to full size as it moves 96 dp further right, fading out in about the first 130 ms, while the screen below slides to full size in place and the scrim clears. The release's speed briefly shrinks both a little more and lets them bounce back on a low, slightly bouncy spring, at least a little for a quick flick early in the gesture. Cancelling springs the gesture back as the system's does (critically damped, medium stiffness). The system also smooths each gesture event with a spring before drawing; Fleet draws them as they come. Navigation 3 would play a committed gesture out from where it stopped, leaving nothing after a long swipe, so NavDisplay follows the gesture through a dispatcher of the app's own that holds it until back has played out. Back without a gesture (the top bar's arrow, a key or three-button navigation) plays the same 450 ms release from the start. Beside the list on wide windows the detail pane alone does this, over the screen below in the pane or the new-agent page. Full-window pages (a role's system prompt and its tools, toolkits and parameters, editors, images and raw events) go back the same way over the screen or sheet they opened from: back takes effect on release, the page plays out under its own scrim (not the platform's dialog dim) as what it covered settles into place and takes touches at once, and a page opened again as it leaves comes back as it was. Trace's details pane leaves the same way, closing once it has played out. Back from a section other than Ready, and from Trace to chat, switches a view in place rather than closing a page: during the gesture the rows or Trace only dim with its progress, eased, to 60 % opacity at the end, with no shrink, shift, corners or scrim; cancelling brightens them again, and completing crossfades to Ready or chat as a tap does, starting from the dimmed view (tested: scale, side and cancel on a phone and in the pane; the release frame by frame, from 10 %, 30 % and the end of a gesture, with no jump in either screen and the screen below settling to full size, in the pane too; a role's system prompt let go at once by the gesture and the button, the scrim fading and the role page settling frame by frame and taking a tap at once; the easing, fade, bounce and scrim; back without a gesture starting with the screen below to the left; for sections and Trace, no scale, shift or corner clip, dimming, cancel and commit; screenshots mid-gesture from either edge and on a tablet) (device: on a phone, swipe back from an agent slowly from each edge, side by side with a page of Settings; the two should look the same. Cancel and both return; complete, slowly and with a quick flick, and both carry on without a jump as the list slides into place)
- [x] Reduced motion turns off every animation, including scroll glides, apart from a sheet following the finger that drags it — Android: honor the system “Remove animations” setting (animator duration scale 0). Compose's animations follow the scale, and so do the app's scroll glides and the working dot's pulse, and the predictive back previews, where back takes effect on release without one (tested: a glide jumps at scale 0; the screenshots are taken at scale 0)
- [x] High-contrast modes keep focus indicators visible — Android: honor high-contrast text and keep contrast in dynamic color (device: turn on high-contrast text and the highest contrast level, then look at the list, a chat and Trace with a keyboard; text is legible and focus rings stay visible)
- [x] Text scales with the system font size without clipping or losing controls — Android: test at 200 % (screenshot: every screen at 200 %, checked for clipping)
- [x] The app follows the device's light or dark appearance — Android: with Material You dynamic color, which every Android version the app runs on provides, so it needs no fallback palette. Screenshots, which have no wallpaper, use Fleet Web's own neutral colors as a Material scheme (screenshot: light, dark and a wallpaper scheme)

## Updates and install

- [x] The app has regular, adaptive and monochrome launcher icons — Android: an adaptive icon with a monochrome layer for themed icons (tested, screenshot)
- [x] A **New agent** launcher shortcut opens the new-agent page — Android: a static app shortcut with a wallpaper-colored adaptive icon (tested: it sends the action the app handles; screenshot)
- [x] The app opens full screen, follows the device appearance and leaves room for system bars and cutouts — Android: edge-to-edge with correct insets (screenshot: phone and tablet screens under painted system bars)
- [x] Scroll areas keep overscroll effects to themselves and do not trigger pull-to-refresh — Android: the platform's stretch overscroll on each scrolling container only; nothing sets its own overscroll or pull-to-refresh (device: drag past the top and bottom of the agent list, a chat and Trace; each stretches on its own, and nothing refreshes or moves the screen around it)
- [x] Drafts and unconfirmed sends survive app updates, and updates never replay writes — Android: they live in app-private files, which updates keep, and are only sent again by the user (tested: a new process sends nothing by itself)

## Not applicable

- Service worker and offline shell caching: Android ships its code in the APK, so there is no app shell to cache or version.
- Install prompt and the **Install app** row in Settings: the app is installed from an APK, not from a browser.
- **Update** button, the 30-minute and on-visibility version checks, and the dot on the sidebar button: updates come through the APK installer.
- The Node server's static file serving, ETags, gzip and Content-Security-Policy: there is no web server in the app.
- The Node server's `/api` proxy and its cross-origin check: the app calls Fleet directly with a Bearer token.
- Cookie session, `login.html` redirects and `DELETE /session`: replaced by the stored Bearer token (see Sign-in and session).
- `callback.html` and `fleet-oauth:<state>` local storage: the app cannot receive loopback redirects, and the paste form covers finishing a sign-in (see Connections and OAuth sign-in).
- Passing a loopback `redirect_uri` when opened at `http://127.0.0.1`: only works for a browser on the Fleet machine or behind an SSH tunnel.
- Opening a blank popup before starting OAuth to dodge popup blockers: Android opens the URL once the attempt exists.
- Service worker `showing` and `navigate` messages between windows: the app checks its own foreground state and navigates in-process.
- Safari and iOS rules (Add to Home Screen first, declarative push shown by the browser even while the agent is open, Apple touch icon): not Android.
- Web app manifest `theme_color` and `background_color`, `theme-color` meta tags and WebAPK colors: replaced by the app theme and splash screen.
- Restricting pinch and double-tap zoom in the installed app: native views do not zoom like pages.
- The “Skip to message” link: there is no page tab order to skip in a Compose screen. The composer is reachable directly.
- Shared localStorage between several open windows (removing only one agent's entries): the app has one process and one store.
- Browser-specific code-block sideways-scroll workarounds and the `transition-behavior` fallback: these are CSS details.
- The “Copy unavailable” case for insecure origins: the Android clipboard is always available. A failure path is still kept.
