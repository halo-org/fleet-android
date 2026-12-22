# Quiet Nav · one inbox, three ways to reach the rest

A standalone Android phone study. These are native Compose screens, captured
with Roborazzi's Pixel 7 profile. The sliders at the top right open the study
controls, just as they do in the APK. Tap a picture for full size.

| 1 · Inline | 2 · Ambient | 3 · Bottom peek |
| --- | --- | --- |
| [![Ready](screenshots/1-inline.png)](screenshots/1-inline.png) | [![Inbox](screenshots/2-ambient.png)](screenshots/2-ambient.png) | [![Peek](screenshots/3-peek.png)](screenshots/3-peek.png) |
| [![Working expanded](screenshots/1-inline-working.png)](screenshots/1-inline-working.png) | [![Sections](screenshots/2-ambient-sections.png)](screenshots/2-ambient-sections.png) | [![Activity](screenshots/3-peek-open.png)](screenshots/3-peek-open.png) |
| [![End of Ready](screenshots/1-long.png)](screenshots/1-long.png) | [![Sticky sentence](screenshots/2-long.png)](screenshots/2-long.png) | [![Persistent peek](screenshots/3-long.png)](screenshots/3-long.png) |

1. **Inline** keeps everything in reading order. Expand Working, Snoozed or
   Settled in place, including several at once. The tradeoff is distance: try
   **Long lists** and use the down arrow to skip to the disclosures.
2. **Ambient** gives the list the most space. Tap the whole sentence under
   Inbox, then a section. The sentence stays in reach as you scroll. Settled
   gets a direct shortcut too, even with [nothing waiting](screenshots/2-empty.png).
   [Open Settled](screenshots/2-settled.png) to see the archive.
3. **Bottom peek** puts the background lists one tap or upward drag away.
   New agent travels with the handle, and Settled stays at the foot even with
   [24 working](screenshots/3-long-open.png). Collapse Working to get to
   Snoozed faster. Tap the heading, drag down or go back to Ready.

## Try it

Under **Actions → Quiet Nav debug APK** on `prototype/quiet-nav`, download
`quiet-nav-debug.apk` from the run's artifacts. Open it on Android 17+.
**Quiet Nav** (`org.halo.fleet.quietnav`) installs alongside Fleet and Home Lab.
Each runner uses a fresh debug key; switching builds may require uninstalling
**Quiet Nav only**. The branch workflow uses no release signing secrets.

- Tap the **sliders** to change layout without changing the agents. Choose
  **Today**, **Long lists** or **Empty Ready** to reset the sample.
- Pip is a working pin, Inky a ready pin. Neither is counted again. The stalled
  agent leads the three waiting items. Scroll past it and tap **1 stalled** to
  get back. Settled has no count.
- Tap a row for its details. **New agent** adds a simulated Working row. No
  sign-in, networking, real chat, persistence to disk, live updates or ticking
  clocks. The palettes and illustrations are fixed for comparison. This is a
  phone study, not a change to Fleet's app or server.

```sh
./gradlew :quiet-nav:assembleDebug
adb install -r quiet-nav/build/outputs/apk/debug/quiet-nav-debug.apk
./gradlew :quiet-nav:testDebugUnitTest :quiet-nav:lintDebug :quiet-nav:verifyRoborazziDebug
# After intentional visual changes:
./gradlew :quiet-nav:recordRoborazziDebug
```
