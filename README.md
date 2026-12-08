# Fleet for Android

An Android client for [Fleet](https://github.com/halo-org/fleet), the agent
harness. It signs in to a Fleet server with its admin token and does what
[Fleet Web](https://github.com/halo-org/fleet-web) does: it lists agents by
inbox, starts agents from the server's roles and their parameters, shows each
conversation as chat with Markdown and images and the tool calls, models and
subagents in Trace, and sends, steers, queues and interrupts. It also renames,
pins, snoozes, settles and deletes agents, edits roles and skills, manages
providers, plugins and their sign-ins, charts the tokens Fleet has used,
and notifies you when an agent finishes.
[PARITY.md](PARITY.md) lists each behavior and how the app matches it.

## Build and install

Needs JDK 21 or later and the Android SDK with platform 37.2. Point Gradle at
the SDK with `ANDROID_HOME` or a `local.properties` file containing
`sdk.dir=/path/to/android-sdk`.

```sh
./gradlew :app:assembleRelease                      # the APK to install
./gradlew :app:testDebugUnitTest :app:lintDebug     # tests and lint
./gradlew :app:verifyRoborazziDebug                 # screenshot tests
```

The release APK lands in `app/build/outputs/apk/release/app-release.apk`
(`assembleDebug` writes `app/build/outputs/apk/debug/app-debug.apk`).
Install it with `adb install -r app/build/outputs/apk/release/app-release.apk`,
or copy it to the phone and open it from Files, allowing installs from that
app when asked.

Then open Fleet and enter the server's address and admin token. Add `/api`
if Fleet is behind Fleet Web.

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

## Decisions

- **Minimum Android 17 (API 37).** The app targets what current GrapheneOS
  ships, so it uses the newest platform APIs without compatibility code.
- **No Google dependencies.** No Play services, Firebase or Play libraries,
  so the app works fully on a de-Googled phone. Dependencies are AndroidX,
  Compose, Kotlin's own libraries, OkHttp and commonmark.
- **UnifiedPush behind an interface.** Notifications reach the app through
  `PushTransport`, so a Firebase Cloud Messaging transport could be added
  later as an optional build flavor without the default build depending on
  it.
- **Throwaway signing key.** Release builds are signed with
  `app/release.keystore`, committed with its password in
  `app/build.gradle.kts`. It is not secret. It only keeps the signature
  stable so that each release build installs over the last. Debug builds use
  the machine's own debug key, so switch between the two by uninstalling.
- **Cleartext only on local networks.** Server addresses are HTTPS unless
  you type `http://`, which is accepted only for this device and local
  networks: private and link-local addresses, names without dots, and
  `.local`, `.lan`, `.home.arpa`, `.internal` and `.ts.net`. For addresses
  off this device, the sign-in form warns that the token is not encrypted.
- **The token is encrypted at rest** with an AES-GCM key in Android
  Keystore. App data is excluded from backup and device transfer, since the
  key does not leave the device.
