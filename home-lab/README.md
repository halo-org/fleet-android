# Home Lab · a phone study, not a Fleet build

Four answers to one question: what deserves the first look when you open Fleet?
All four use the same sample agents. These are native Compose renders with the
lab controls hidden, captured with Roborazzi's Pixel 7 profile. Tap for full size.

| A · Editorial | B · Cast | C · Coordinator | D · Triage |
| --- | --- | --- | --- |
| [![Editorial](screenshots/A-editorial-ready.png)](screenshots/A-editorial-ready.png) | [![Cast](screenshots/B-cast-ready.png)](screenshots/B-cast-ready.png) | [![Coordinator](screenshots/C-coordinator-ready.png)](screenshots/C-coordinator-ready.png) | [![Triage](screenshots/D-triage-ready.png)](screenshots/D-triage-ready.png) |
| [![Editorial, cleared](screenshots/A-editorial-cleared.png)](screenshots/A-editorial-cleared.png) | [![Cast, cleared](screenshots/B-cast-cleared.png)](screenshots/B-cast-cleared.png) | [![Coordinator, cleared](screenshots/C-coordinator-cleared.png)](screenshots/C-coordinator-cleared.png) | [![Triage, cleared](screenshots/D-triage-cleared.png)](screenshots/D-triage-cleared.png) |

- **A** gives the pins their own tinted spread, with just type and rhythm to distinguish the queue. No faces. The most familiar navigation.
- **B** makes both pins peers. Pip and Inky have original Canvas portraits. The name, role and status stay visible without opening either chat.
- **C** puts a familiar face at the entrance. Pip is an ordinary working pin with a bigger chat target, not a new service that reads other agents or assigns work.
- **D** brings the next task and both actions down to the thumb. After the last task moves, that space invites you to the remaining ready pin. It doesn't settle the pin.

## Try it

Install **Home Lab** (`org.halo.fleet.homelab`, Android 17+) alongside Fleet. No credentials, network permission or shared app data. A fresh debug key from a different build may require uninstalling **Home Lab only** first.

1. Tap **A / B / C / D** to compare the same queue. **×** hides the strip; the gear brings it back.
2. Tap a task to see a sample exchange and **Settle** or **Snooze 1h**. In D both actions are on the card itself. Try moving one, then switch designs and check the other sections.
3. **Clear queue** settles the remaining unpinned Ready tasks. **Refill** restores the fixture. Inky stays ready; Pip stays working. As in Fleet, the working pin isn't counted again under Working.

This is all local simulation. Times don't advance, snoozes don't expire, and the pins can't be edited. Chat is a read-only preview, some secondary rows have metadata only, the gear controls the study, and New agent is a stub. Palettes are fixed to compare art directions, not tied to wallpaper. No sync, production integration or tablet redesign.

```sh
./gradlew :home-lab:assembleDebug
adb install -r home-lab/build/outputs/apk/debug/home-lab-debug.apk
./gradlew :home-lab:testDebugUnitTest :home-lab:lintDebug :home-lab:verifyRoborazziDebug
# Regenerate the eight PNGs after editing the designs:
./gradlew :home-lab:recordRoborazziDebug
```
