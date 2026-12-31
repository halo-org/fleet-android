# Message index for chat navigation

Fleet supports the original user-only endpoint starting with store format
18. **The author parameter below is a proposed extension.** Android uses
`author=all` by default, `author=agent` for Agent, and omits the parameter
for You so it can still use a format 18 server. A 400 on a scoped page
means only You has a global index. A 404 means no global index. Android
labels these fallbacks **Loaded messages only** and does not scan the log.
A complete chat needs no index lookup.

The grip stays still. While visible with incomplete history, it preloads
`?limit=1&around=<cursor>&author=all` so a drag can start on the full scale.
The last loaded message gives a global position and total. Count back by
the number of subsequent loaded messages to locate the visible one when
the ruler opens. Prepending a page doesn't change the reference point.

## Server contract

Extend `GET /agents/{id}/message-index` under the same authentication,
agent visibility, `Cache-Control: no-store` and `Read-Revision` rules as
today. Accept `author` with either a page or a search. Reject other values.

- `user` or omitted: keep the original settled client inputs, including
  legacy inputs without an origin and attachment-only inputs. Preserve the
  original response shape when omitted.
- `agent`: index settled `model_response` text, including commentary that
  Chat folds. One Chat reply is one run of adjacent text blocks, joined
  with two newlines. Any non-text block ends a run. Number runs from zero
  within each event, before skipping empty runs. Never index reasoning,
  tool arguments or results, summaries, attachments or streaming previews.
- `all`: merge those messages in ascending `(event cursor, run)` order.
  Exclude deleted events, pending messages and tool-origin inputs everywhere.

Page totals, offsets, positions and search results are relative to the
requested author, not the whole log. Scoped pages return `author` (`user`
or `agent`) and `run` (zero if absent) on each preview. The event cursor is
not a message number or a revision. It can repeat for different agent runs.

Maintain the mapping from position to cursor, run and searchable text
alongside history. Backfill existing agents, keep changes and deletions
consistent with the event log, and remove the index on agent deletion.
An offset seek should not deserialize all preceding events. No events or
subscription protocol changes are needed.

### Example for server and client tests

Given a user asking “Invoice?” at cursor 7, then a response at cursor 9
with `text("Checking"), tool_call(...), text("Invoice found")`, a request
for `?author=all&around=9&limit=3` returns:

```json
{
  "total": 3,
  "messages": [
    {"position":1,"cursor":"7","author":"user","run":0,"preview":"Invoice?"},
    {"position":2,"cursor":"9","author":"agent","run":0,"preview":"Checking"},
    {"position":3,"cursor":"9","author":"agent","run":1,"preview":"Invoice found"}
  ]
}
```

`?search=invoice&author=all` returns positions `[1,3]`; `&author=agent`
returns `[2]`; omitting `author` returns `[1]`. A one-row page around 9
in All returns position 3. Jump reads the event once and selects `event:9:1`.

### Page

```http
GET /agents/17/message-index?limit=61&around=90000
GET /agents/17/message-index?offset=6616&limit=61&highlight=invoice
```

```json
{
  "total": 24000,
  "messages": [
    {"position":6647,"cursor":"83291","preview":"… preserve new invoices and payments?"}
  ]
}
```

The example elides other rows. `total` counts messages in scope, not matches.
Positions start at **1**; `offset` skips **zero or more** messages. Return
consecutive rows in ascending order, up to `limit`. Without `offset` or
`around`, return the last page. `around` is an inclusive decimal event
cursor: centre on the last message at or before it, or the first when
there is none before it. An empty conversation returns zero and `[]`.

Use bounded plain-text previews (at most 512 characters). For a matching
row, `highlight` moves the excerpt to the matching passage, leaving a little
context before the match. It does **not** filter or reorder the page. Empty
text is fine for media-only inputs. Never return markup for a highlight.

### Search

```http
GET /agents/17/message-index?search=invoice
```

```json
{"positions":[1080,6647,6653,9790,12810,14770,20830]}
```

Return all matching **positions**, strictly increasing, once per message. Use
a case-insensitive literal substring, not a regular expression. No matches
means `[]`. The client form-encodes search and highlight strings (maximum
256 UTF-16 units); these may contain private text. Keep query strings out of
access logs and shared caches. Searches are debounced. The open ruler keeps
its original scale, ignoring later appends until reopened or the author
changes. A reset or event removal invalidates the browsing session.

### Go

Android opens the containing fold if necessary and scrolls to the selected
message’s stable key. For a distant message it reads a page of up to 100
events, starting at that event. For example, cursor `83291` needs
`/agents/17/events?direction=forward&limit=100&from=83290`, since `from`
is exclusive. Cursor zero has no lower bound. The first visible item must
be the requested message. Adjacent pages use the first or last event
cursor, never the message number. As the reader scrolls in either direction,
Android loads those pages into the same chat list, keeping the visible
message in place. It joins the live tail only once the ranges meet, preferring
live items at the overlap. The down arrow skips the gap without loading it.
These reads never move the subscription’s resume revision.

A forward page can stop midway through a turn. While there is a gap,
Chat groups the updates so far under an expandable earlier-messages row.
The count grows as pages arrive. When the ranges meet, Chat folds the
whole turn by its actual ending, even if the final reply and the turn end
are on different pages. An unfinished live turn keeps its messages visible.
