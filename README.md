# Fleet for Android

An Android client for [Fleet](https://github.com/halo-org/fleet), the agent
harness. It signs in to a Fleet server with its admin token and does what
[Fleet Web](https://github.com/halo-org/fleet-web) does: it lists agents by
inbox, starts agents from the server's roles and their parameters, shows each
conversation as chat with Markdown and media and the tool calls, models and
subagents in Trace, and sends, steers, queues and interrupts.

Tap **Send** to send now, steering if the agent is working. Hold **Send**
to choose delivery. **Queue** waits for the next turn (also Alt+Enter while
working). Tap a queued preview to reorder, edit or remove it before then.

On servers with `GET /agents/{id}/stash`, hold **Send** and choose **Stash**
to keep a message on that agent without sending it. You can also move a
queued client message to the stash. Tap the bookmark and count beside the
role to browse, newest first. Choose **Send now** when idle or **Queue** or
**Steer** while working. Neither list changes the draft when you release a
message. In either list, expand a row to preview images, audio or video.
**Edit** opens its text and attachments in the composer; saving or cancelling
returns to the row and restores your separate draft.

Messages from the agent's own tool
calls appear only in Trace. Its queue includes them while pending, and once
the agent receives them their details lead to the sending call. The agent's
replies appear in chat. When a tool ends a turn, chat leaves the agent's
messages and tool attachments in place. They fold together as usual once
the agent completes a final reply. Only Trace marks each such boundary
**Ended at tool’s request**. The app also renames,
pins, snoozes, settles and deletes agents, edits roles and skills, manages
providers, plugins and their sign-ins, charts the tokens Fleet has used,
and notifies you when an agent finishes.
[PARITY.md](PARITY.md) lists each behavior and how the app matches it.

**Attach media** takes images, WAV, MP3, M4A and MP4 files, including through
Android's share sheet. Choose **Browse files** for audio or **Record video**
to use the camera app. Fleet doesn't need camera or microphone permission.
Audio and video require Fleet #110. Playback uses AndroidX Media3 with OkHttp
for seeking through authenticated blobs. Media3's Compose Material 3 player
provides the video surface and transport buttons. Videos open in the full-screen
viewer. Audio plays inline. They share a frame-synced timeline and playback
speed control; only playing audio has a moving wave.
Media3 depends on Guava, a Java library. Neither requires Google Play services.

## Workspaces

When a provider preview requests `workspace: true`, choose **Provider workspace**
in Review access. Fleet lists concrete defaults at `GET /workspaces`. Their
`fleet.schema` fields include any setup script. **Other…** takes a name and JSON.
`capabilities.workspace` holds the chosen `name` and `config`, never an ID.
It lets the model and its workers run commands and access credentials there.
It stays fixed through edits and upgrades. Deletion releases it and may delete
its files. **Workspaces from** (`workspaces`) is separate: tools follow the role,
whose workspace editor also supports shared IDs and resolvers.

## Install

Once the signing secrets are set (see [Release signing](#release-signing)),
each push to `main` builds a signed release APK. Open the run under
[Actions](https://github.com/halo-org/fleet-android/actions), and under
**Artifacts** download `fleet-<run>-<commit>.apk`, which needs a GitHub
sign-in. Open it from Files, allowing installs from that app when asked, or
run `adb install -r` on it. The version code is the workflow run number and
the version name is the run number and short commit, such as `41-2881a84`.
Builds before CI used another key, so uninstall one of those first, which
clears its sign-in.

Then open Fleet and enter the server's address and admin token. Add `/api`
if Fleet is behind Fleet Web.

## Build

Needs JDK 21 or later and the Android SDK with platform 37.2. Point Gradle at
the SDK with `ANDROID_HOME` or a `local.properties` file containing
`sdk.dir=/path/to/android-sdk`.

```sh
./gradlew :app:assembleDebug                        # an APK to install
./gradlew :app:testDebugUnitTest :app:lintDebug     # tests and lint
./gradlew :app:verifyRoborazziDebug                 # screenshot tests
```

CI runs these checks and `:app:assembleRelease` on every push and pull
request. The debug APK lands in `app/build/outputs/apk/debug/app-debug.apk`,
signed with the machine's debug key. A local `assembleRelease` writes an
unsigned `app/build/outputs/apk/release/app-release-unsigned.apk`, since
only CI holds the release keys. Local builds are version 1, `local`.

## Notifications

Fleet notifies through Web Push, which the app receives with
[UnifiedPush](https://unifiedpush.org). Install a distributor such as
[ntfy](https://f-droid.org/packages/io.heckel.ntfy/) or Sunup, then turn on
**Notify when agents finish** in Settings. Fleet only sends to public HTTPS
push endpoints, so keep ntfy on `ntfy.sh` or another public HTTPS server.

## Testing

Screenshot tests render on the JVM with Robolectric's native graphics and
[Roborazzi](https://github.com/takahirom/roborazzi), in light, dark and a
stand-in for wallpaper colors, at phone and tablet sizes and at 200% font
scale. The reference images are in `app/src/test/screenshots`.
`./gradlew :app:recordRoborazziDebug` rewrites them, and after a failed
check `app/build/reports/roborazzi/debug/index.html` shows each difference.

[TESTING.md](TESTING.md) lists what only a real device can confirm.

## Release signing

Release APKs are signed with APK Signature Scheme v3.2, which Android 17
added: a classical RSA signature and a post-quantum ML-DSA signature, with
a plain RSA signer under them that the hybrid scheme requires. CI signs them
from one PKCS12 keystore holding three keys, created with `keytool` from JDK
24 or later, which ML-DSA needs. Create it outside the checkout, with the
password in `PASS`:

```sh
read -rs PASS && export PASS
keytool -genkeypair -storetype PKCS12 -keystore fleet-release.p12 -storepass:env PASS -validity 10000 -dname "CN=Fleet" -alias base      -keyalg RSA -keysize 4096
keytool -genkeypair -storetype PKCS12 -keystore fleet-release.p12 -storepass:env PASS -validity 10000 -dname "CN=Fleet" -alias classical -keyalg RSA -keysize 4096
keytool -genkeypair -storetype PKCS12 -keystore fleet-release.p12 -storepass:env PASS -validity 10000 -dname "CN=Fleet" -alias pqc       -keyalg ML-DSA -groupname ML-DSA-87
```

Add two repository secrets under **Settings › Secrets and variables ›
Actions**:

- `SIGNING_KEYSTORE_BASE64`: the output of `base64 -w0 fleet-release.p12`.
- `SIGNING_KEYSTORE_PASSWORD`: the keystore password, which the keys share.

Keep a private backup of `fleet-release.p12` and its password. A GitHub
secret cannot be read back, and an APK signed with new keys does not install
over one signed with the old.

The workflow signs with `apksigner` from build-tools 37.0.0. It makes the
lineages from `base` to `classical` and to `pqc` on each run, which only
needs the keystore, signs with all three keys, and fails unless `apksigner
verify` reports v3.2. It signs only pushes to `main`, and without the
secrets it skips signing and uploads nothing.

## Decisions

- **Minimum Android 17 (API 37).** The app targets what current GrapheneOS
  ships, so it uses the newest platform APIs without compatibility code.
- **No Google Play dependencies.** No Play services, Firebase or Play libraries,
  so the app works fully on a de-Googled phone. Direct dependencies are AndroidX
  (including Compose and Media3), Kotlin's own libraries, OkHttp and commonmark.
- **UnifiedPush behind an interface.** Notifications reach the app through
  `PushTransport`, so a Firebase Cloud Messaging transport could be added
  later as an optional build flavor without the default build depending on
  it.
- **Post-quantum release signing.** CI signs release APKs with the hybrid
  v3.2 scheme, RSA and ML-DSA together, from keys kept only in repository
  secrets (see [Release signing](#release-signing)). Debug builds use the
  machine's own debug key, so switch between the two by uninstalling.
- **Cleartext only on local networks.** Server addresses are HTTPS unless
  you type `http://`, which is accepted only for this device and local
  networks: private and link-local addresses, names without dots, and
  `.local`, `.lan`, `.home.arpa`, `.internal` and `.ts.net`. For addresses
  off this device, the sign-in form warns that the token is not encrypted.
- **The token is encrypted at rest** with an AES-GCM key in Android
  Keystore. App data is excluded from backup and device transfer, since the
  key does not leave the device.

## Finding messages in Chat

Scroll up a little to reveal a grip between the magnifier and the down
arrow. Tap the grip to open the ruler at your reading position, or drag
straight from the grip to preview a message. Tap the magnifier or press
Ctrl+K to search. Taller, thicker ticks mark matches.

Choose **All**, **You** or **Agent** to filter both browsing and search.
Clearing the search keeps the filter. Agent replies include earlier
messages inside folds; jumping to one opens its fold.

Short conversations have one centered group of ticks, one per message.
A single message has just the selection mark. When the ticks would get
too close together, the ruler shows fewer marks but still lets you browse
every message.

The arrows at the ends of the ruler step one message at a time. Hold either
arrow to keep moving. The arrows around the match count skip between search
results. Only **Jump** or Enter moves the chat. Scroll in either direction
from there, or tap the down arrow for the latest message.

The grip stays still while you read. If the entire chat is loaded, browsing
and search work locally. Otherwise all three filters require the server's
[author-aware message index](MESSAGE_INDEX.md). If it can't be read, tap
**Retry** to try again without losing the query or filter.
