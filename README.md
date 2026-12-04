# Fleet for Android

An Android client for [Fleet](https://github.com/halo-org/fleet), the agent
harness. It talks to the Fleet API directly with the server's admin token and
follows [Fleet Web](https://github.com/halo-org/fleet-web) in what it does,
with an interface designed for Android: Kotlin, Jetpack Compose, Material 3
with dynamic color, edge-to-edge and predictive back.

## Build

Needs JDK 17 or later and the Android SDK with platform 37.2. Point Gradle at
the SDK with `ANDROID_HOME` or a `local.properties` file containing
`sdk.dir=/path/to/android-sdk`.

```sh
./gradlew :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest :app:lintDebug
```

The APKs land in `app/build/outputs/apk/debug/app-debug.apk` and
`app/build/outputs/apk/release/app-release.apk`. Install one with
`adb install -r <apk>`.

## Screenshots

Screenshot tests render on the JVM with Robolectric's native graphics and
[Roborazzi](https://github.com/takahirom/roborazzi), so they need no device.
`ScreenshotTest` renders each screen in light, dark and a fixed stand-in for
wallpaper colors, at phone and tablet sizes and at 200% font scale. The
reference images are in `app/src/test/screenshots`.

```sh
./gradlew :app:recordRoborazziDebug  # write new reference images
./gradlew :app:verifyRoborazziDebug  # fail if rendering differs
./gradlew :app:compareRoborazziDebug # write comparison images without failing
```

A plain `testDebugUnitTest` renders the screens but does not compare them.
After a failed check, the report at
`app/build/reports/roborazzi/debug/index.html` shows each difference.

## Decisions

- **Minimum Android 17 (API 37).** The app targets what current GrapheneOS
  ships, so it uses the newest platform APIs without compatibility code.
  Dynamic color, the system splash screen and predictive back are all
  platform features at this level.
- **No Google dependencies.** No Play services, Firebase or Play libraries.
  The app works fully on a de-Googled phone. Dependencies are AndroidX,
  Compose, Kotlin's own libraries and OkHttp.
- **Throwaway signing key.** Release builds are signed with
  `app/release.keystore`, committed with its password in
  `app/build.gradle.kts`. It is not secret. It only keeps the signature stable
  so that each release build installs over the last. Debug builds use the
  machine's own debug key, so switch between the two by uninstalling.
- **Cleartext HTTP is allowed** because Fleet often runs on a home network.
  Android cannot allow it only for private addresses, so the sign-in form
  warns when an `http://` address is not on this device.
- **The token is encrypted at rest** with an AES-GCM key in Android Keystore.
  App data is excluded from backup and device transfer, since the key does not
  leave the device.
