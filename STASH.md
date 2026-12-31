# Stashed messages · Android study

An **offline, text-only debug demo**. Start in the same Offline maps chat
with two saved messages, one queued message and an unsent draft. Choose
**Start idle** to try saving a draft without starting a turn. Turn off
**Include queued message** or **Include draft** to compare the layouts
while the agent is working. Back out to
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

## D–H · Above the composer

All five open the same sheet. The no-queue views keep the agent working,
the two saved messages and the same conversation. Only the queue changes.

| Option | One queued | No queue | With a draft |
| --- | --- | --- | --- |
| D · Leading count | ![Leading count, one queued](app/src/test/screenshots/stash_d_queue_phone_light.png) | ![Leading count, none queued](app/src/test/screenshots/stash_d_noqueue_phone_light.png) | ![Leading count, typing](app/src/test/screenshots/stash_d_typing_phone_light.png) |
| E · Small pill | ![Small pill, one queued](app/src/test/screenshots/stash_e_queue_phone_light.png) | ![Small pill, none queued](app/src/test/screenshots/stash_e_noqueue_phone_light.png) | ![Small pill, typing](app/src/test/screenshots/stash_e_typing_phone_light.png) |
| F · Inset header | ![Inset header, one queued](app/src/test/screenshots/stash_f_queue_phone_light.png) | ![Inset header, none queued](app/src/test/screenshots/stash_f_noqueue_phone_light.png) | ![Inset header, typing](app/src/test/screenshots/stash_f_typing_phone_light.png) |
| G · Folder tab | ![Folder tab, one queued](app/src/test/screenshots/stash_g_queue_phone_light.png) | ![Folder tab, none queued](app/src/test/screenshots/stash_g_noqueue_phone_light.png) | ![Folder tab, typing](app/src/test/screenshots/stash_g_typing_phone_light.png) |
| H · Centered label | ![Centered label, one queued](app/src/test/screenshots/stash_h_queue_phone_light.png) | ![Centered label, none queued](app/src/test/screenshots/stash_h_noqueue_phone_light.png) | ![Centered label, typing](app/src/test/screenshots/stash_h_typing_phone_light.png) |

- **D** lines up the bookmark and text with the queued message. **E**
  gives the label a pill of its own. **H** centers it between two rules.
- **F** puts both the count and **Stash draft** in the composer's header.
  When nothing is stashed, the first save still lives beside send.
- **G** shares a line with one queued message. Two or more use the usual
  scrollable stack above the tab. The bookmark stays put without a queue.

For each of `d`, `e`, `f`, `g`, `h`, the files under `app/src/test/screenshots/`
start with `stash_<letter>_` and end in:

| State | Suffix |
| --- | --- |
| At rest, one / none queued | `queue_phone_light.png` / `noqueue_phone_light.png` |
| Draft, one / none queued | `typing_phone_light.png` / `typing_noqueue_phone_light.png` |
| Dark, one / none queued | `queue_phone_dark.png` / `noqueue_phone_dark.png` |
| Open, one queued | `open_phone_light.png` |
| Large text at 360 dp, draft and queue | `typing_phone_large_font.png` |
| Wallpaper palette, no queue | `noqueue_phone_wallpaper.png` |
| Tablet, one queued | `queue_tablet_light.png` |

The five open frames are captured by tapping each control. The sheet
covers the composer, so the settled images look the same. Draft frames
show the sample text, not a system keyboard.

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
