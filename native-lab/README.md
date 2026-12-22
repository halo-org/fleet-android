# Native Lab

A standalone version of the [native inbox study](https://github.com/halo-org/fleet-android/tree/5e67443/app/src/test/screenshots/native_inbox).
Install `native-lab-debug.apk` from the **Native Lab debug APK** Actions run on
`prototype/native-lab`. Requires Android 17 (API 37). Package
`org.halo.fleet.nativelab` installs beside Fleet. No sign-in, Internet
permission, or shared app data. The sample lives only in this task. The
Actions runner uses a temporary debug key, so uninstall an older **Native Lab**
if Android won't update it. Leave Fleet installed.

| Inbox | Counts | Gear |
| --- | --- | --- |
| ![Default inbox](screenshots/inbox.png) | ![Queues](screenshots/queues.png) | ![Settings](screenshots/settings.png) |

- The gear switches **Compact pins** and **Separate status line** independently.
  With both off, you get A's pins and B's bottom controls. Both switches
  apply immediately. Dismiss the sheet with **Done**, Back or a swipe.
- **Long list** loads a larger sample. **Clear Ready** moves the ready pin,
  stalled item and all other Ready rows into Settled. **Only a working pin**
  loads the one-pin sample. **Empty both queues** moves all working and
  snoozed agents to Settled. **Reset sample** restores the original rows
  without changing the layout.
- Tap the counts beside **New agent** for Working and Snoozed. The counts
  come from the displayed lists: the working pin is included once, marked
  with a pin in the sheet. **Settled** stays at the bottom of the sheet,
  even with a long list, and replaces the counts when both queues are empty.
- **New agent** adds a sample task to Working. Tap a row to simulate its
  next action (Finish, Settle, Wake now, Retry or Restore). No conversations,
  real work, timers, or server calls. Relative times are fixed.

[All Roborazzi captures](screenshots) use the running Compose UI. Light and
night captures use Fleet's fixed schemes; wallpaper uses the same green
stand-in as Fleet's tests. On device, FleetTheme uses your system colors.

```sh
./gradlew :native-lab:assembleDebug :native-lab:lintDebug :native-lab:testDebugUnitTest
./gradlew :native-lab:recordRoborazziDebug
./gradlew :native-lab:verifyRoborazziDebug
```
