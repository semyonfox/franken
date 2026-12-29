# Franken

An Android browser in Kotlin and Jetpack Compose. It runs on GeckoView, Firefox's engine, with uBlock Origin built in.

The design starts from the "Frankenbrowser" at the end of Juxtopposed's video [I Tested Every Mobile Browser to Find the BEST UI](https://www.youtube.com/watch?v=FRqL5bRGd8o), which takes the best idea from each browser it reviews.

It's in active development and has mostly been tested on emulators, so expect rough edges on real phones.

## What it does

- **Ad blocking from the first page.** Pages wait until uBlock Origin is filtering, so nothing loads unblocked at startup.
- **Tab groups as containers.** Each group has its own cookies and logins.
- **A bar you can rearrange**, at the top or bottom, with gestures you choose.
- **File tools.** Fill in, sign, merge and compress PDFs, scan documents, edit images, trim video and open ZIPs, all on the phone.
- **Sites as apps.** Sites that support it open in their own window.
- **Reading.** Reader mode, read aloud, offline copies, and page translation that runs on the phone.
- **Extensions** from the Firefox, Chrome and Edge stores. Chrome and Edge ones are converted on the phone, and some don't work.
- **Push notifications** through UnifiedPush, without Google.
- **No telemetry.**

[docs/FEATURES.md](docs/FEATURES.md) has the full list, [docs/DESIGN.md](docs/DESIGN.md) has the reasons behind it, and [docs/HANDOFF.md](docs/HANDOFF.md) has the release notes, test results and open work.

## Building

You need JDK 17 or newer and the Android SDK with platform 37.2. Android 8 is the oldest version Franken runs on.

```bash
cd android
./tools/prepare-ublock.sh                          # once, downloads uBlock Origin and Readability
./gradlew :app:assembleRelease -Pabi=arm64-v8a     # for a phone
./gradlew :app:assembleRelease                     # x86_64, for the emulator
```

The APK ends up in `android/app/build/outputs/apk/release/` and is signed with your own debug key.

## Finding your way around

All the app code is in `android/app/src/main/java/ie/semyon/franken/`.

| Start with | For |
| --- | --- |
| `Browser.kt` | Tabs, and what happens when you open, close or switch one |
| `TabDelegates.kt` | Everything Gecko reports about a tab's page |
| `Model.kt` | Settings and saved state |
| `Ui.kt` | The main screen, which puts together `Bar.kt`, `NewTab.kt`, `AddressEditor.kt` and `Menu.kt` |
| `Blocker.kt` | Talking to uBlock Origin, through the scripts in `android/blocker/` |
| `SiteApps.kt` | Installed sites, which run without the browser around them |
| `GeckoHost.kt` | What tabs and installed sites share |
| `FileWorkspace.kt` | The file tools |

## Licence

[GPL-3.0](LICENSE). uBlock Origin is GPL-3.0 and Readability is Apache-2.0. Both are downloaded when you build.
