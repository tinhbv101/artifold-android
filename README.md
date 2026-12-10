<div align="center">

<img src="https://raw.githubusercontent.com/tinhbv101/artifold/main/docs/brand/artifold-icon.svg" width="88" alt="Artifold logo">

# Artifold for Android

**Your team's HTML pages, in your pocket.**

A native Jetpack Compose client for the [Artifold server](https://github.com/tinhbv101/artifold):
browse, view, share, comment on and upload pages from an Android phone.

[![License: MIT](https://img.shields.io/badge/license-MIT-b94e28.svg)](LICENSE)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-2b2622.svg?logo=android)](app/build.gradle.kts)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose%20%2B%20Material%203-e07a52.svg?logo=kotlin&logoColor=white)](app/src/main/java/app/artifold)

<img src="screenshots/02-list-light.png" width="200" alt="Pages, light theme">
<img src="screenshots/03-list-dark.png" width="200" alt="Pages, dark theme">
<img src="screenshots/04-page.png" width="200" alt="Viewing a page">
<img src="screenshots/05-share.png" width="200" alt="Sharing a page">

</div>

## Features

Everything the web app does:

- **Pages**: my pages, shared with me, team, pinned and trash, with live thumbnails and search.
- **View** a page full screen in a sandboxed WebView.
- **Share** with teammates as viewer or editor, set team access, or create a public link.
- **Versions**: browse the history and restore an older upload.
- **Comments** and **pins**.
- **Upload** files or a whole folder as a new page or a new version.
- **Settings**: API keys for Claude Code, and the member whitelist for admins.
- **Sign in with Google** in a Custom Tab (PKCE). The session token is sealed with an AES-GCM
  key held in the Android Keystore.

Built with Kotlin, Jetpack Compose, Material 3 (paper theme), OkHttp and kotlinx.serialization.
minSdk 26, target and compile SDK 36, application ID `app.artifold`.

## Build and run

```bash
cp local.properties.example local.properties   # set sdk.dir and artifold.baseUrl
./gradlew testDebugUnitTest assembleDebug
```

`artifold.baseUrl` goes into `BuildConfig.BASE_URL` for debug builds. `local.properties` is gitignored.
Release builds carry no server address: on first launch the app asks for the server's https address
(changeable from the sign-in screen).

### Try it without a server

A debug build can run against an in-app mock of `/api/v1` and of the content origin:

```bash
adb shell am start -n app.artifold/.MainActivity --ez mock true
```

Release builds do not include the mock (`src/release/DevHooks.kt`).

## Release APK

Put a `keystore.properties` file (gitignored) next to this README:

```properties
storeFile=artifold-release.jks
storePassword=…
keyAlias=artifold
keyPassword=…
```

Then build:

```bash
./gradlew assembleRelease
```

The APK is at `app/build/outputs/apk/release/app-release.apk`. Without `keystore.properties` the
release APK is left unsigned.

### Install on a phone

- `adb install -r app-release.apk`, or
- copy the APK to the phone, open it, and allow "Install unknown apps" for the app that opens it.

Debug and release builds are signed with different keys: uninstall one before installing the other.

## Project layout

```
app/src/
├── main/java/app/artifold/
│   ├── core/   API client, models, PKCE, token store
│   ├── ui/     sign-in, pages, page view, sheets, upload, settings, theme
│   └── MainActivity.kt, AppModel.kt, SecureStore.kt
├── debug/      DevHooks with the mock server
├── release/    DevHooks without it
└── test/       API client and PKCE tests
```

## How sign-in works

```mermaid
sequenceDiagram
  participant App
  participant Tab as Custom Tab
  participant Server as Artifold server
  App->>Tab: /auth/mobile/start?code_challenge=…
  Tab->>Server: Google sign-in
  Server-->>App: artifold://auth?code=…
  App->>Server: POST /api/v1/auth/token {code, code_verifier}
  Server-->>App: {token, user}
```

The API contract is in the server's
[mobile design](https://github.com/tinhbv101/artifold/blob/main/docs/superpowers/specs/2026-12-07-mobile-apps-design.md).

## Related repositories

| Repo | What |
|---|---|
| [artifold](https://github.com/tinhbv101/artifold) | Go server and web app |
| [artifold-ios](https://github.com/tinhbv101/artifold-ios) | SwiftUI app for iPhone |
| [artifold-android](https://github.com/tinhbv101/artifold-android) | Kotlin and Jetpack Compose app (this repo) |

## License

[MIT](LICENSE)
