attribution: on

# Franken

An Android browser in Kotlin and Jetpack Compose on GeckoView, with uBlock Origin built in. Package `ie.semyon.franken`. Based on the "Frankenbrowser" concept at the end of Juxtopposed's video "I Tested Every Mobile Browser to Find the BEST UI" (https://www.youtube.com/watch?v=FRqL5bRGd8o). What it does is listed in `docs/FEATURES.md`.

Only Claude models work on this project. No GPT Sol delegates.

Before a product, interface, privacy or performance decision, read `docs/principles.md` and name the rule that decides it. Ask Semyon when none does. Only he changes a confirmed rule.

## Layout

- `android/` is the Gradle project. All app code is in `android/app/src/main/java/ie/semyon/franken/`.
- `Browser.kt` owns the tabs. State that belongs to one job has its own class (`Extensions`, `Translation`, `PagePrompts`), and code without state is a `Browser` extension function in its own file (`TabDownloads.kt`, `TabGroups.kt`, `AppLinks.kt`).
- Tabs and installed sites (`SiteApps.kt`) are two hosts for the same engine. What both need goes in `GeckoHost.kt` or `PagePermissions.kt`, never copied.
- `android/tools/prepare-ublock.sh` downloads uBlock and Readability into `app/src/main/assets/ublock/`. That folder is gitignored, so run it once before the first build.
- `android/tools/bench/` holds the startup and memory benchmarks. They run against the `bench` build type.
- `android/tools/bench/battery.py` measures CPU, bytes per host and wakeups with Franken on screen and then away. Run it on the machine with the emulator. It needs `bench.py` beside it, `tshark`, `ffmpeg` and a rooted emulator. Don't build on a boat while two emulators run there, because 16 GB isn't enough and one of them gets killed.
- `scripts/boat/` builds and tests on boat.dev sandboxes.
- `docs/DESIGN.md` has the design rules and why the engine and blocker were chosen. Read it before adding a feature.
- `docs/FEATURES.md` lists what has shipped. Update it when a feature is added or dropped.
- `docs/HANDOFF.md` has the release notes, test results and open work.
- The repo is public. Keep hostnames, private addresses and personal details out of it, and push only `main`, never `--all` or `--mirror`.

## Building

Don't compile on `server`. Build on a boat:

```bash
boat new --type large --no-snapshots --name franken --ttl 7200 --setup-file scripts/boat/boat-setup.sh --json
BOAT=<id> scripts/boat/boat-build.sh out.apk               # bench, x86_64, for the emulator
BOAT=<id> scripts/boat/boat-build.sh out.apk Release arm64-v8a  # phone build
boat delete <id> --yes
```

- The boat has no JDK or Android SDK. Copy them from `server` before the first build, then unpack in the boat's home folder:
  `cd ~; tar czf and.tgz Android/jdk Android/Sdk/build-tools/36.0.0 Android/Sdk/build-tools/37.0.0 Android/Sdk/platforms/android-37.2 Android/Sdk/licenses`
- Read "tried and dropped" in `docs/HANDOFF.md` and "early speed tests" in `docs/DESIGN.md` before any speed work.
- `--no-snapshots` means `boat stop` deletes the boat.
- If setup fails, run `boat-setup.sh` on the boat again. It picks up where it stopped.
- `-Pabi=arm64-v8a` switches the GeckoView artifact. The default is x86_64.
- Never touch boats that aren't Franken's.

## Testing on the emulator

- Open URLs with `adb shell am start -a android.intent.action.VIEW -n ie.semyon.franken/.MainActivity -d URL`.
- A fresh install needs onboarding first: pick a search engine, then tap "Start browsing".
- Each boat signs with its own debug key. A build from another boat needs `adb uninstall ie.semyon.franken` first.
- Google and YouTube show a captcha on boat IPs. For media tests, serve local files instead: `python3 -m http.server`, reached from the emulator at `10.0.2.2`.
- Private tabs set FLAG_SECURE, so their screenshots come out black. Read them with `uiautomator dump`.

## Releasing

The phone build is signed on `server` with the Franken release key. The key, its password and the signing history are in `~/.local/share/franken-android/signing`, which the nightly NAS backup includes. Never copy them to a boat, print the password or put any of it in git.

Up to 0.2.19, releases used the server's debug key. The signing history (`franken-lineage.bin`) says the new key took over from it, so Android 13 and newer install the update over an old copy and keep its data. Android 8 to 12 still go by the old key, so sign with both every time.

```bash
BT=~/Android/Sdk/build-tools/37.0.0
K=~/.local/share/franken-android/signing
$BT/zipalign -c -P 16 4 in.apk
$BT/apksigner sign --v4-signing-enabled false \
  --ks ~/.android/debug.keystore --ks-pass pass:android --ks-key-alias androiddebugkey \
  --next-signer --ks $K/franken-release.p12 --ks-pass file:$K/signing-password --ks-key-alias franken \
  --lineage $K/franken-lineage.bin --out franken-X-arm64.apk in.apk
$BT/apksigner verify --print-certs franken-X-arm64.apk
```

The certificates it prints should be:

- Release key, Android 13 and newer: SHA-256 `f28e16bad605826d6d3d4c229897522755fb84f9629974e8aa0ea85f52cecc5c`
- Old debug key, Android 8 to 12: SHA-256 `d5e997bd48229294237504180030abb74257863b65db6a1b1b9cc1b6b08b6d85`

- Bump `versionCode` and `versionName` in `android/app/build.gradle.kts` first.
- Before publishing, check `aapt2 dump badging` and that `baseline.prof` is in the APK.
- Publish to the same share so the link stays the same: `python3 ~/server-stacks/fileshare/publish-file.py --expires-days 365 --replace-share share-HaerLCggWGkceLR7XC-UNy-K FILE`. Then check the download's sha256 and that `Range: bytes=0-0` returns 206. Link: https://fileshare.semyon.ie/app.apk.php?share=share-HaerLCggWGkceLR7XC-UNy-K
- The running summary is the Seol page `skboGS--K5qVfpoR64TK4Q`. Its source is `~/.local/share/franken-bench/summary.md`. Update it with `seol replace skboGS--K5qVfpoR64TK4Q summary.md` after each release.

## GeckoView facts learned the hard way

- `appZygoteProcessEnabled(true)` breaks the H.264 decoder, and MP4 then fails with NS_ERROR_DOM_MEDIA_METADATA_ERR. Leave it off.
- An error page served from `onLoadError` can call `document.addCertException(isTemporary)` and `document.reloadWithHttpsOnlyException()`.
- HTTPS-only mode doesn't upgrade IP addresses, but it does upgrade single-label and nip.io hosts.
- uBlock runs in private tabs.
