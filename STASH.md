# Stashed messages · Android study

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
./gradlew :app:recordRoborazziDebug --tests '*StashScreenshotTest'
./gradlew :app:verifyRoborazziDebug --tests '*StashScreenshotTest'
```

The `stash_*.png` images are native Compose renders under Robolectric.
To explore interactively on a **test device** with no existing Fleet
install (same application ID as Fleet, different signing key):

```sh
./gradlew :app:installDebug
adb shell am start -n org.halo.fleet/.stash.StashActivity
```
