# Stash and queue · Android prototype

Hold **Send** for delivery choices. Tap as usual to send when idle or steer
while working. With **Show queue button** off (the default), the clock is
still on queued previews, not beside Send. The tradeoff is a longer gesture
and a less visible shortcut in return for room for the role and a single
place for delivery choices.

[Clock vs hold](docs/stash/composer.png) · [Menus](docs/stash/menus.png) ·
[Queue vs stash](docs/stash/lists.png) · [Media and edits](docs/stash/media.png) ·
[Expanded rows at phone width](docs/stash/expanded.png)

## Try it

Launch the offline debug activity directly, not the normal launcher. Use a
test device without a Fleet install: the application ID is the same but the
signing key may differ. Back out through the unmodified agent list to reset.

```sh
./gradlew :app:installDebug
adb shell am start -n org.halo.fleet/.stash.StashActivity
```

- **12 stashed · long role**: compare both settings of **Show queue button**
  with the same draft, queue and role. On the Pixel 7 render, removing the
  clock lets “Fleet Android developer” fit in full. It still truncates in
  narrower windows or with large text. Tap the role to read its full name.
- **First bookmark**: type or attach a file. There is no empty bookmark.
  Hold Send, slide to **Stash** and release, or lift and tap **Stash**.
  The bookmark with a count only opens the stash. Neither sheet shows the
  draft. Try **Start idle** for Send / Stash instead of Steer / Queue / Stash.
  Right click, Shift+F10 or the menu key on Send opens the same menu. Each
  option is also a TalkBack action. Alt+Enter in the field queues while
  working and sends while idle.
- **Matching queue & stash**: tap a queue preview to open that row, or tap
  the bookmark to browse. Both lists start with the same four examples.
  Expand or collapse by tapping a row. Preview attachments, **Edit** in the
  composer or **Remove** with confirmation. Save or cancel returns to that
  row and restores the separate draft, including files. In the queue, drag
  by the grip or use move buttons, Alt+Up/Down or accessibility actions.
  **Stash** moves a client message out of the queue. The stash has no
  reorder; **Queue** or **Steer** releases a message, or **Send now** if idle.
- **Draft, media & queue**: try **Attach media** in a draft or edit. Select
  **Fail this upload once** before picking a sample to try retry or removal.
  Two files upload at a time. Pending and failed files block submission of
  that draft or edit. Turn on **Fail each kind of write once** before the
  example to try inline retry without losing the source.

This is an in-memory study, not a new wire mode. The debug activity shares
one message sheet, row, media viewer and editor between both lists. It uses
Fleet's `QueuedStack`, `QueueReorder`, `QueueEdit`, attachment slots, tiles
and viewers with local fixtures. Its composer and send menu simulate the
app without device pickers. The original illustrative terrain, sunset, map
zoom and synthesized surf are bundled; sizes, IDs and durations are samples.
Reordering is immediate. Writes and uploads simulate delays and definitive
failures, not uncertain results, queue races or reconnects. No network,
persistence, real turns, interrupts, file export or background tasks.

## Native frames

`app/src/test/screenshots/flow_*.png` are Robolectric native-graphics Compose
captures, not device recordings. The system keyboard is not rendered. The
boards above crop the corresponding frames and add labels outside the UI.

| Frame stems after `flow_` | What to compare |
| --- | --- |
| `role_clock_phone_light`, `role_hold_phone_light` | Typing, same long role and count |
| `role_menu`, `role_slide`, `role_queued_phone_light` | Hold, slide to Queue, release |
| `queue_` and `stash_` + `closed`, `open`, `image`, `audio`, `video`, `edit_phone_light` | Same messages and editor, queue first on the boards |
| `a01`–`a07`, `b01`–`b05` | First bookmark and idle Send now; photo draft and write retry |
| `c01`–`c09`, `d01`–`d09` | Add video to an edit, retry save and queue; image-only upload retry, stash and viewer |
| `e01`–`e04`, `f01`–`f02`, `g01`–`g02` | Queue to stash with retry (dark); working menu (wallpaper scheme) and idle menu |
| `h01`–`h03`, `i01`–`i03`, `j01`–`j03` | Remove audio, cancel an edit, steer with an image |
| `agents_phone_light`, `role_narrow`, `role_large`, `large_sheet`, `tablet` | Agent list, 320 dp, 360 dp at 200%, tablet dialog |

```sh
./gradlew :app:recordRoborazziDebug --tests '*StashFlowScreenshotTest*'
./gradlew :app:verifyRoborazziDebug --tests '*StashFlowScreenshotTest*'
```
