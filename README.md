# Artifold for Android

Kotlin, Jetpack Compose and Material 3 (Paper theme). minSdk 26, target/compile SDK 36. Application ID `app.artifold`. It talks to the `/api/v1` API of the
[Artifold server](https://github.com/tinhbv101/artifold); see the [mobile design](https://github.com/tinhbv101/artifold/blob/main/docs/superpowers/specs/2026-12-07-mobile-apps-design.md).

## Setup

```bash
cp local.properties.example local.properties   # set sdk.dir and artifold.baseUrl
./gradlew testDebugUnitTest assembleDebug
```

`artifold.baseUrl` goes into `BuildConfig.BASE_URL`. `local.properties` is gitignored.

## Release APK

Put a `keystore.properties` file (gitignored) next to this README:

```
storeFile=artifold-release.jks
storePassword=…
keyAlias=artifold
keyPassword=…
```

Then run `./gradlew assembleRelease`. The output is `app/build/outputs/apk/release/app-release.apk`. Without `keystore.properties`, the release APK is left unsigned.

## Install on a phone

- Run `adb install -r app-release.apk`, or
- Copy the APK to the phone, open it, and allow "Install unknown apps" for the app that opens it.

The debug and release builds are signed with different keys. Uninstall one before installing the other.

## Debug mock

A debug build can run against an in-app mock of `/api/v1` and of the content origin, with no server:

```bash
adb shell am start -n app.artifold/.MainActivity --ez mock true
```

Release builds do not include the mock (`src/release/DevHooks.kt`).
