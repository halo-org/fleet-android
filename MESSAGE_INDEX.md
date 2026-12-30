# Message index for chat navigation

Fleet supports this endpoint starting with store format 18. It is not
required for sign-in or opening an agent. A 404 limits that screen to the
already loaded messages. With all history loaded, Android needs no extra
endpoint. Neither path scans the event log to populate the ruler.

The grip stays still. While visible with incomplete history, it preloads
`?limit=1&around=<cursor>` so a drag can start on the full scale without
waiting for a lookup. The last loaded client input gives a global position
and total. For a page containing only replies, anchor at the start of the
contiguous range, not at a stray input outside it. Count back by the
number of subsequent loaded inputs to locate the visible one when the
ruler opens. Prepending a page doesn't change the reference point.

## Server contract

Expose `GET /agents/{id}/message-index` under the same authentication,
agent visibility and `Read-Revision` rules as `GET /agents/{id}/events`.
An event cursor orders history; it is **not** a user message number or a
revision. Count one settled `input` event with client origin (including a
legacy input without an origin) as one message. Include attachment-only
inputs. Exclude tool-origin inputs, queued or pending messages, deleted
events, agent replies, summaries and tools. Use the same order as chat,
oldest first.

Maintain the mapping from position to cursor and searchable text alongside
history. Backfill existing agents, keep changes and deletions consistent
with the event log, and remove the index on agent deletion. An offset seek
should not deserialize all preceding events. Search only the user's text,
not tool arguments, attachment bodies or model responses. No changes to the
events or subscription protocols are needed.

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

The example elides other rows. `total` counts all messages, not matches.
Positions start at **1**; `offset` skips **zero or more** messages. Return
consecutive rows in ascending order, up to `limit`. Without `offset` or
`around`, return the last page. `around` is an inclusive decimal event
cursor: centre on the last input at or before it, or the first input when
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

Return all matching **positions**, strictly increasing, once per input. Use
a case-insensitive literal substring, not a regular expression. No matches
means `[]`. The client form-encodes search and highlight strings (maximum
256 UTF-16 units); these may contain private text. Keep query strings out of
access logs and shared caches. Searches are debounced. The open ruler keeps
its original scale, ignoring later appends until reopened. A reset or event
removal invalidates the browsing session.

### Go

If the input is in the loaded list, Android scrolls to its stable key. For a
distant input it reads a page of up to 100 events, starting at
that input. For example, cursor `83291` needs
`/agents/17/events?direction=forward&limit=100&from=83290`, since `from`
is exclusive. Cursor zero has no lower bound. The first visible item must
be the requested user input. Adjacent pages use the first or last event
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
