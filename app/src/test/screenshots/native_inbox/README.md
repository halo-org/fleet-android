# Inbox without tabs

Both studies use the same sample agents, Fleet theme, Ready rows and New agent FAB.
The bottom control is one tap target. It opens a sheet with the unpinned Working
and Snoozed lists and a link to Settled. The busy pin isn't counted twice.

| A · Grouped pins | B · Shortcuts | B · Sheet open |
| --- | --- | --- |
| ![Grouped pins](a_grouped_light.png) | ![Pinned shortcuts](b_shortcuts_light.png) | ![Queues](b_sheet_light.png) |
| ![Grouped pins in dark mode](a_grouped_dark.png) | ![Pinned shortcuts in dark mode](b_shortcuts_dark.png) | ![Queues in dark mode](b_sheet_dark.png) |
| ![Grouped pins with wallpaper colors](a_grouped_wallpaper.png) | ![Pinned shortcuts with wallpaper colors](b_shortcuts_wallpaper.png) | ![Queues with wallpaper colors](b_sheet_wallpaper.png) |

With only a busy pin, **Nothing waiting** refers to Ready, not the whole inbox.
With neither queue populated, the bottom control reduces to Settled alone.

| | Light | Dark | Wallpaper |
| --- | --- | --- | --- |
| A | ![Grouped](a_empty_light.png) | ![Grouped](a_empty_dark.png) | ![Grouped](a_empty_wallpaper.png) |
| B | ![Shortcut](b_empty_light.png) | ![Shortcut](b_empty_dark.png) | ![Shortcut](b_empty_wallpaper.png) |

[Compose study](../../kotlin/org/halo/fleet/ui/agents/NativeInboxScreenshotTest.kt) only;
no live data or navigation. Wallpaper uses Fleet's fixed screenshot scheme, not a device wallpaper.

```sh
./gradlew :app:recordRoborazziDebug --tests '*NativeInboxScreenshotTest*'
```
