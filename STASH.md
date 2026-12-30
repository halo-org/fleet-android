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
