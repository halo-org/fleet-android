# Stashed messages · Android study

## Count only · interactive follow-up to I

Use the [debug activity](#reproduce), not the normal launcher. Pick **Draft,
media & queue** for the working chat. Back through the list to try another
start. Turn on **Start idle** for a chat without a turn or queue. All of the
new starts use the same controls; **Compare with I** swaps just the chip.
The earlier text-only studies are still below them.

| Original I | Bookmark + count |
| --- | --- |
| ![Labeled pill](app/src/test/screenshots/flow_role_i_phone_light.png) | ![Count only](app/src/test/screenshots/flow_role_new_phone_light.png) |

Same draft, queue, 12 saved messages and **Fleet Android developer** role.
In the Pixel 7 renders the role gets about 155 dp instead of 97 dp, measured
across the middle of the chip. Under pressure the spacing tightens, not the
48 dp bookmark target. Long titles still ellipsize. Tap the role for its full
name in the demo. See [320 dp](app/src/test/screenshots/flow_role_narrow_phone_light.png)
and [360 dp at 200%](app/src/test/screenshots/flow_role_large_phone_large_font.png).

- **First bookmark** starts empty. Type or attach something. The outlined
  bookmark with a plus stashes it directly. A filled bookmark **always
  browses**, even when typing. The sheet shows the current draft above the
  saved messages, with a **Stash current draft** action. Hold Send to stash
  directly in either state. Tap Send to steer or start a turn; the clock
  still queues. Open a queued client message to **Stash** it instead.
- **Attach media** picks one fixture at a time. Turn on **Fail this upload
  once** before picking to try retry or removal. Two uploads at a time;
  unfinished or failed uploads block submission, not browsing. Tap a ready
  tile to preview. Try an image without text, or mix images, audio and video.
- Expand a saved message to preview media, **Edit**, **Delete**, **Queue**
  or **Steer**. Idle has **Send now** instead of Queue and Steer. Edit has
  its own text and files, not a send button. Save or cancel returns to the
  same message with the earlier draft restored. Turn on **Fail each kind of
  write once** before entering to exercise inline errors and retries.
- These are **in-memory simulations**. A short delay stands in for add,
  send, queue, move to stash, save, release and delete. The failure switch
  rejects the first of each kind per agent; it doesn't model an unknown
  outcome. Queue reorder and removal are immediate. No server, agent turns,
  background tasks, queue races, real uploads, file export or persistence. Leaving the
  example or recreating the activity resets it. The separate debug composer
  follows ComposerBar and SendButton without opening system pickers. It uses
  the app's draft, attachment slots, tiles, viewers, queue, QueueEdit and
  role chip. Sample images are original illustrative terrain and sunset
  renders; the MP4 zooms the map and the MP3 is synthesized surf noise.
  Names, sizes, durations and blob IDs are fixtures. No external media.

### Native frame guide

`app/src/test/screenshots/flow_*.png` are native-graphics Compose captures,
not device recordings. Each letter follows one activity in order, with
separate clocks for Compose and simulated writes. No system keyboard.

| Frames | Walkthrough |
| --- | --- |
| A01–07 | Idle, first bookmark, confirmation, browse and send |
| B01–05 | Add current photo draft, failed write and retry |
| C01–09 | Edit, add video, save retry, queue retry and restored draft |
| D01–09 | Image only, upload fails, resume, stash, expand and preview |
| E01–04 | Move a queued message with an image to stash (dark) |
| F01–02 / G01–02 | Hold Send while working (wallpaper colors) / idle |
| H01–03 | Audio only, delete confirmation and result |
| I01–03 | Clear an edit, cancel and return to the photo draft |
| J01–03 | Steer with an image, leaving the draft and queue alone |
| role_* / large_sheet / tablet | Role comparison, width, font and dialog checks |

## Earlier studies · A–C

An **offline, text-only debug demo**. Start in the same Offline maps chat
with two saved messages, one queued message and an unsent draft. Choose
**Start idle** to try saving a draft without starting a turn. Back out to
the agent list to see each agent’s bookmark and count, then back again to
reset and try another option. The normal app does not enable the demo.

| Option | At rest | With a draft | Open |
| --- | --- | --- | --- |
| A · Row | ![Counted row](app/src/test/screenshots/stash_row_phone_light.png) | ![Stash from composer](app/src/test/screenshots/stash_rowdraft_phone_light.png) | ![Sheet](app/src/test/screenshots/stash_rowopen_phone_light.png) |
| B · Badge | ![Composer badge](app/src/test/screenshots/stash_badge_phone_light.png) | ![Tap bookmark](app/src/test/screenshots/stash_badgedraft_phone_light.png) | ![Sheet with draft](app/src/test/screenshots/stash_badgesave_phone_light.png) |
| C · Peek | ![Inline preview](app/src/test/screenshots/stash_peek_phone_light.png) | ![Stash from composer](app/src/test/screenshots/stash_peekdraft_phone_light.png) | ![Inline list](app/src/test/screenshots/stash_peekopen_phone_light.png) |

- **Row** and **Peek** have a direct Stash button when typing. **Badge**
  uses that button for the first message; after that tap the bookmark,
  then **Stash current draft**. Peek falls back to the row and sheet
  when the window or keyboard leaves less than 560 dp of height.
- Tap a clock-marked [queued message](app/src/test/screenshots/stash_queue_phone_light.png)
  and choose **Stash** to move it out of the queue.
- Open the stash to edit, delete, queue for the next turn or steer now.
  When idle, steer and queue coincide and there’s just **Send now**.
  Releasing a message leaves the composer draft alone.
- Only the stash flows are modeled. No network or disk storage for the
  sample messages, no uploads, real turns, interrupts or queue races.
  Unrelated controls are not wired up. Recreating the activity resets it.

## Integrated controls · I–M

These options keep stash in the existing composer or replace the queue
itself. No extra row. Turn on **Start without a queue** to keep the agent
working but remove the queued message. Clear the prefilled draft to see the
controls at rest.

| Option | With a queue | Without a queue | Saving a draft |
| --- | --- | --- | --- |
| I · Stash chip | Labeled count beside Assistant | Same chip | Open the chip, then **Stash current draft** |
| J · Pending tray | Two separately tappable counts instead of previews | Stashed count by send | **Stash** with a queue; otherwise open the count |
| K · Queue end cap | Next message, then a separate bookmark count | Bookmark count by send | Same as J |
| L · Message library | One pill opens Messages with both sections; tap the queued preview to manage the queue | Same pill without the clock | Open Messages, then **Stash current draft** |
| M · Draft shelf | Most recent stash preview inside the composer | Same preview | While typing, tap **+ Stash** to save or the count to browse |

### Video frames

Under `app/src/test/screenshots/`, replace `x` with `i`, `j`, `k`, `l` or `m`:

| Frame | File |
| --- | --- |
| With queue | `stash_x_queue_phone_light.png` |
| Without queue | `stash_x_noqueue_phone_light.png` |
| Draft with queue | `stash_x_typing_phone_light.png` |
| Draft without queue | `stash_x_noqueuetyping_phone_light.png` |
| Dark with queue | `stash_x_dark_phone_dark.png` |
| Open from the queued state | `stash_x_open_phone_light.png` |

These are full Pixel 7 native-graphics renders, not device recordings. As
in A–C, light is 1078 × 2399 and dark is 1076 × 2396. Draft frames show
the same text as A–C, without the system keyboard. I, J, K and M open the
same stash sheet. L opens the combined library.

## Reproduce

```sh
./gradlew :app:recordRoborazziDebug --tests '*Stash*ScreenshotTest*'
./gradlew :app:verifyRoborazziDebug --tests '*Stash*ScreenshotTest*'
```

The `stash_*.png` images are native Compose renders under Robolectric.
To explore interactively on a **test device** with no existing Fleet
install (same application ID as Fleet, different signing key):

```sh
./gradlew :app:installDebug
adb shell am start -n org.halo.fleet/.stash.StashActivity
```
