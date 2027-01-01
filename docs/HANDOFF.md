# Releases and open work

The newest release comes first, then the older ones, requests, and what is parked. Version numbers and hashes refer to the ARM64 APK.

## For the next release: CPU and data while off screen

Not released. Everything here was measured with `android/tools/bench/battery.py` on two equal Android 14 emulators on mobile data, with the code before this change (`eae2327`) as "old".

One hour with about a minute of use: a busy page opened for 20 seconds, then two more looks at it, each followed by 20 minutes away. The page has a silent video, an animation, a live connection, a request every 15 seconds and a worker. Old and new ran side by side and swapped emulators every round.

| | Old, three runs | New, three runs |
| --- | --- | --- |
| CPU in 59 minutes off screen | 321, 388 and 371 s | 30, 29 and 25 s |
| CPU in about a minute on screen | 55, 63 and 64 s | 54, 59 and 61 s |

Android kept Franken running for 10 to 19 minutes after most visits before freezing it, and sometimes for the whole 20, because nothing else was opened. On a phone that depends on the maker and on what else is used.

The same pages with 11 minutes away in all, on the final build, with the bytes counted by the emulator's firewall:

| | Old, three runs | New, three runs |
| --- | --- | --- |
| CPU off screen | 86, 145 and 115 s | 9, 13 and 9 s |
| Received | 5.38, 5.37 and 5.36 MB | 5.29, 5.30 and 5.29 MB |
| Of that, not from the test page | 126, 117 and 107 kB | 37, 39 and 38 kB |

The page itself is nearly all of the data, and it's the same in both. A new install still fetches about 27 MB in its first two minutes, mostly Safe Browsing and Mozilla's certificate data, which this leaves alone.

### What changed

- **Silent videos stop while nobody can see them** and play on when the page is seen again (`blocker/franken-hidden-video.js`). A muted video cost 9.5 s of CPU in a minute off screen, now 0.5 s. Anything with sound, a live stream or a page playing sound is left alone.
- **A hidden page's workers get slower timers**, as in Firefox Nightly (`dom.workers.throttling.enabled`). Only timers are slowed. A busy worker went from 15.1 to 2.0 s a minute.
- **Block lists update together**, at most once a day, on Wi-Fi with Franken on screen. Past three days they update on any connection. A list that never arrived counts as due. uBlock used to check every hour and rebuild its engine after every small patch. "Update now" works as before.
- **No page loads that nobody will see.** The next tab used to load after closing a link opened from another app, and behind the tab switcher.
- **Paused and failed downloads** no longer keep listening for network changes.

### What was tested

- **Kept working off screen:** a 20 MB upload with no bytes missing, a 67 MB download, a call, a muted call, a listen-only call, web audio, a player with sound, and picture in picture.
- **Given back:** the camera, microphone and location 15 seconds after closing the tab. After leaving the app, location stops within 15 seconds, and Android cuts off the camera and microphone after about a minute.
- **A half-written form** was still there after 90 seconds in another app, with Android's freezer on. Private tabs came back without reloading.
- **List updates:** nothing fetched at 13 or 24 hours on mobile data, one update past three days. With no connection the try didn't count as an update, and the next one came after four hours.
- **The first page after an install** was filtered in 9 of 9 installs.
- **Cold start** is the same. Over 40 starts of each build, swapped every four, the new one was 10 ms faster, with a 95% range from 137 ms faster to 141 ms slower.

Not tested: any physical phone, and battery use, which an emulator can't show. Moving the emulator's clock makes lists look old but doesn't put newer ones on the servers, so the tables understate list data. An update past three days was 2.3 MB.

### Tried and dropped

- Gecko's `suspendMediaWhenInactive`. It raced with Android taking the page's surface away, and it also stopped listen-only calls and the next song.
- Skipping media position reports that match what the notification already shows. The gain was inside the noise.
- Keeping what has arrived of Mozilla's revocation files when Franken is killed. Gecko's cache keeps nearly all of it already. Killed with 11.6 or 15.4 of 18 MB in, it fetched 5.6 and 4.9 MB the next day.

### Known gaps

- Silent videos inside shadow DOM, and all of them with ad blocking off, keep playing off screen as before.
- Turning ad blocking off in Settings leaves a silent video on the open page paused until it's tapped or reloaded.
- The camera and microphone stay on when switching to another tab, which calls need.

## Current release, 0.2.20

0.2.20 (versionCode 23) went live on the usual download link and as [a GitHub release](https://github.com/semyonfox/franken/releases/tag/v0.2.20) on 29 December 2026 at 21:38 UTC. It adds open tabs and most visited sites to the new tab page, and it's the first version with Franken's own release key. Physical phone checks are still due.

- The ARM64 APK is 109.1 MB (109069293 bytes), sha256 2af6c839ef4268372e438b46690662bd14314778ea5b94938195f7cf385ae51f. Both public downloads matched the hash and a byte range on the usual link returned 206.
- Anyone with the link can download it until 29 December 2027 at 21:37 UTC.

### What changed

- **New tab page.** The last two open tabs and the four sites visited most sit above the shortcuts. Private tabs show neither. Each has a switch in Settings, Look, and an update keeps the current Most visited setting.
- **Hide items** waits for a page that is still blank after reopening the app.
- **Release key.** Its certificate is SHA-256 f28e16bad605826d6d3d4c229897522755fb84f9629974e8aa0ea85f52cecc5c. The APK carries a signing history from the old debug key, so 0.2.19 updates to it without uninstalling. Android 8 to 12 still go by the old certificate. The steps are under Releasing in [AGENTS.md](../AGENTS.md).

### What was tested

All on one Android 16 emulator, with made-up data.

- **The key change.** 0.2.19 updated to 0.2.20 and kept tabs, a group, history, shortcuts, saved pages, a site login and an installed add-on (Dark Reader). A build signed with only the new key then installed over it. One signed with only the old key was refused.
- **The signed APK, through ARM translation.** It installed over the published 0.2.19 and kept its saved data. It opened the new tab page, and it loaded a test page with the ads on it blocked. The first pages waited for ad blocking to start, and one needed "Try again". 0.2.19 does the same there.
- **The rest of the app**, in an x86_64 build of the same code: both new switches, tab groups, bar on top, the glass skin, light and dark, 20 shortcuts and private tabs.

Not tested: any physical phone, the key change on Android 8 to 15, TalkBack reading the new tab page aloud, and a tablet.

## Previous release, 0.2.19

0.2.19 (versionCode 22) went live on the usual download link on 26 December 2026 at 17:40 UTC. It fixes Hide items. Physical phone checks are still due.

- The ARM64 APK is 109.1 MB (109057005 bytes), sha256 0b91e0ec43725cc0d4faabafb03f68970d3dda1a1a35a89b5689c2ee9e917594. The signing key is the same as 0.2.18, the public download matched the hash and a byte range returned 206.
- Anyone with the link can download it until 26 December 2027 at 17:39 UTC.

### What changed

- **Hide items.** "Show hidden items again" now works on `www.` sites, and hiding a picture only hides it on that site. `blocker/franken-hidden.js` does both.
- Pictures hidden with 0.2.18 or older stay hidden everywhere until they're brought back on the site where they were hidden.
- **The browser code is split into smaller files.** Nothing a user sees should change.
- "Move a section up" was written and then dropped, because a move only lasted until the page reloaded. The code is in the history before the commit that removes it.

### What was tested

All on one Android 16 emulator.

- An update over 0.2.18 kept tabs, a group, history, saved pages, settings, a login and a hidden section. Bringing that section back and hiding it again both worked, with no crashes.
- The signed APK, through ARM translation, installed over 0.2.18, started and kept its saved data. It was too slow there to load a page, and so was 0.2.18.

Not tested: any physical phone, a page loaded in the ARM64 build, and light mode, private tabs, large text, downloads, backup import and installed sites on the final build.

### Known issue

Tapping Hide items right after reopening the app, while the page is still blank, does nothing. 0.2.18 does the same. Fixed in 0.2.20.

## Earlier release, 0.2.18

0.2.18 (versionCode 21) went live on the usual download link on 23 December 2026 at 19:48 UTC. It adds offline copies of saved pages. Physical phone checks are still due.

- The ARM64 APK is 109.1 MB (109056925 bytes), sha256 8738b19eecb533e2306341453ea8b22a62275f57b6833bebbdad00c9b634eb9f. The signing key is the same as 0.2.17, the public download matched the hash and a byte range returned 206.
- Anyone with the link can download it until 30 December 2026 at 19:48 UTC.

### What changed

- **Offline copies.** Menu, Add page to, "Saved, with an offline copy". `blocker/franken-offline.js` runs in the page and makes one HTML file with its images, styles and fonts inside. Scripts, frames and anything typed into a form are left out. `OfflinePages.kt` keeps one file per address in the app's private storage, and `onLoadError` shows it when the site can't be reached. Removing the page from Saved deletes the copy.
- Copies are handed to Gecko as a `data:` address. It refuses a `file://` one from private storage as an error page and leaves the tab blank.
- A copy holds up to 18 MB of images, styles and fonts, and whatever doesn't fit is left out. A 23 MB file opened in about 2.5 seconds.
- Offline copies need ad blocking on, because the uBlock extension runs the script. Private tabs don't offer them. Backups don't include them.
- **No more white page in dark mode while ad blocking starts.** Franken's own background covers the page until the first real one arrives. `GeckoView.coverUntilFirstPaint` wouldn't do, because Gecko's empty page counts as the first paint.
- The bridge now loads before uBlock's `start.js` and reports ready as soon as uBlock filters. It used to wait for uBlock's check for list updates as well.

### Tried and dropped

- **Sending the page's request while uBlock starts**, with the answer held until it filters. It saved 70 to 90 ms, and only on a server that takes 400 ms to answer. A page run by a service worker has no network answer to hold, so it showed up unfiltered.
- Bundling uBlock's modules, preload hints for them, and preloading a third web process. None gave a reliable gain, the same as in 0.2.17.
- Over 20 cold links each, first paint was 2160 ms on 0.2.17 and 1974 ms on 0.2.18. One 0.2.17 round was disturbed and the other round differed by 36 ms, so don't call it faster.

### What was tested

All on one Android 16 emulator.

- **Offline copies.** Wikipedia and RTÉ opened from their copies with the network off, and the Wikipedia one matched the live page. Also checked: opening a copy after a restart, the menu and Saved list in light and dark, unsaving, private tabs, and an address with no copy.
- **Ad blocking.** The test ad got through in 0 of 3 clean installs. A service worker page, a redirect, a download and an address with tracking parameters all waited for uBlock. Blocking off then on, Strict across a restart, the private tab shortcut and rotating during start-up gave no crash.
- **The signed APK, through ARM translation.** It installed over 0.2.17 and kept the open page and its star. It saved an offline copy and opened it with the network off.

Not tested: any physical phone, other Android versions, offline copies in groups, and reader mode, read aloud and the element picker after the bridge change.

### Known issue

Opening a site uBlock blocks outright, like doubleclick.net, shows no block page. The address bar changes but the last page stays on screen, or a white one in a new tab. 0.2.17 does the same.

## Earlier release, 0.2.17

0.2.17 (versionCode 20) went live on the usual download link on 23 December 2026 at 16:36 UTC. It only changes how Franken starts. Physical phone checks are still due.

- The ARM64 APK is 109.0 MB (109048652 bytes), sha256 2686f3a0d288fbe41f2538337d76c4199c2feb61087c3e94013a68645101fc84. The signing key is the same as 0.2.16, the public download matched the hash and a byte range returned 206.
- Anyone with the link can download it until 30 December 2026 at 16:36 UTC.

### What changed

- `MainActivity.attachBaseContext` starts Gecko before the activity is built. It isn't in `FrankenApp.onCreate`, because widgets, downloads and push run that too.
- `FrankenApp.preloadProcesses()` has Android start the graphics process and two web processes while Gecko is still booting. Gecko otherwise starts them one after another.
- `Blocker.warmUp()` opens a hidden session after the first frame of a blank tab, because Gecko only starts extensions once a session opens. uBlock is then usually ready before an address is typed. It does nothing when blocking is off.
- uBlock's ready message now says which level is loaded, which saves a round trip before the first page.

### Speed and memory

Bench builds of both versions on Android 16 x86_64 emulators, alternated on three boats. Medians of 18 runs each, memory from 6.

| Measurement | 0.2.16 | 0.2.17 |
| --- | --- | --- |
| Open a blank tab, wait 2.5 s, load a local page, time to first paint | 2388 ms | 406 ms |
| Local link from another app with Franken closed, time to first paint | 3453 ms | 3160 ms |
| First draw | 956 ms | 910 ms |
| Memory on a blank tab | 181 MB | 400 MB |
| Memory with one page open | 476 MB | 472 MB |

The blank tab result held on all three boats. The cold link was faster on each boat, but the 95% range for the difference (969 ms faster to 228 ms slower) includes no change. First draw is within noise. The extra blank tab memory is uBlock and the web processes starting early, and it's the same total once a page is open.

What is left of a cold link is almost all Gecko and uBlock starting. These were tried and dropped:

- Delaying Gecko's spare process (`dom.ipc.processPrelaunch.delayMs`) was 56 to 282 ms slower on all three boats.
- Bundling uBlock's 97 modules with esbuild was slower on one boat, faster on one and level on the third.
- Preloading three web processes instead of two gave no reliable gain.

### What was tested

- **First page.** With the final bench build, a test ad got through in 0 of 3 clean installs.
- **Warm-up.** Blocking off then on, Strict kept across a restart, searching straight after launch, the private tab shortcut, and rotating and leaving during warm-up all worked with no crash. The searched page waited for uBlock.
- **Page loads and tabs.** No page load regression over 12 runs of each version. Tab restores varied more between runs than between versions.
- **The signed APK, through ARM translation.** It installed over 0.2.16 and kept both tabs. The restored page took 20 to 38 seconds to load, and 0.2.16 took just as long on the same boats. A blank tab opened in light and dark, and once warmed up an address loaded without the ad blocking wait.

Not tested: Android 8 or 17 with this version, groups and logins across the update, and any physical phone.

### Known issue

While a page waited for uBlock, the page area was white even in dark mode. Fixed in 0.2.18.

## Earlier release, 0.2.16

0.2.16 (versionCode 19) went live on the usual download link on 22 December 2026 at 22:28 UTC. This is a test build for existing testers. Physical phone checks are still due.

- The ARM64 APK is 109.0 MB (109048652 bytes), sha256 d85a625ebdda7044de5f2cb543fb4cf09c408cd7530fa727f77e71b3e017f345.
- Anyone with the link can download it until 29 December 2026 at 22:28 UTC. Publish to the same share again if it needs to stay up for longer.
- It has the same debug signing key as 0.2.15. The certificate, alignment and baseline profiles were checked before publishing.
- The public link returned 200 for HEAD and 206 for a byte range, and the full download matched the hash.
- It needs Android 8 or newer (min SDK 26), targets SDK 36 and compiles against 37.2.

### What changed

**Ad blocking on the first page.** In 0.2.15 an ad could load on the first page after an install, before uBlock was ready. Web pages now wait for uBlock's chosen lists, including restored, private and grouped tabs and installed sites. Each stage of uBlock starting can take up to 30 seconds, so the wait is never over 90. If it fails, the page stays closed and Franken shows Try again. It never falls back to loading the page unfiltered. Turning blocking off skips the wait. uBlock Origin goes from 1.77.4 to 1.78.0.

**Saved data.** `state.json` moves to version 2, which stores a container id with every group and grouped tab. Groups from 0.2.15 keep their old `group:<name>` id, so their logins survive. `state-copy.json` is a second copy of settings and bookmarks, without tabs, history, downloads or site permissions. If saved data is damaged, Franken loads what it can and asks before replacing the file.

**Tab groups.** Tabs → Tab options → Manage tab groups can create, rename, recolour and delete groups, including empty ones. A long press on a tab also edits its group. Renaming keeps the container and its logins. Moving an ordinary tab in or out of a group reloads it and drops its back history and unsaved input, so nothing carries over between logins. Deleting a group clears its cookies and site data and leaves its tabs open without a group.

**Where the other new features are**

- Menu → History, or Settings → History, lists, searches and clears visited pages. Private tabs aren't recorded.
- Menu → Add page to has Install for sites whose manifest allows it, and Home screen for a plain shortcut.
- Menu → Open in app shows when an installed app handles the page. It isn't offered in private tabs.
- A long press on an image can copy or share the image itself.
- The address bar offers to switch to an open tab from the same group. Private tabs no longer suggest pages from history.
- Settings → Privacy → Search suggestions is off by default and never runs in private tabs. The choice belongs to one engine and isn't in backups, so changing engine doesn't carry it over. It works with DuckDuckGo, Kagi, Qwant, Google and Bing, but not Startpage, Brave, Ecosia or a custom default.
- Settings → Advanced → Check for updates only contacts the file share when tapped. It reads the version from the APK's file name, so releases must stay named `franken-X-arm64.apk`. Once the share expires, the check can't tell whether there is a newer version.

**Behaviour changes.** Page dialogs and permission requests only show for the tab on screen, and leaving it turns them down. Extensions now ask before an update or an optional permission adds access. Finished downloads get a notification, except private ones. Picture in picture starts by itself on Android 12 and newer, never from a private tab, and closing its window pauses the video. The manifest has the Credential Manager permissions for passkeys on Android 14 and newer.

### What was tested

Everything ran on emulators, across several 0.2.16 builds. Only the first group below used the signed release.

**The signed ARM64 APK on Android 16, through ARM translation**

- **Update from 0.2.15.** The published 0.2.15 APK, with a made-up profile, downloaded 0.2.16 from the live Seol page. One tap in Files opened Android's installer, and after Update the installed package matched the live hash. Permission to install apps was on for this check only. Three tab addresses and their groups, four group names, a bookmark, a tile, 12 history entries and a download entry all matched afterwards, and the Seol page reloaded by itself. In an earlier update the saved page came back filtered without a tap.
- **0.2.15 backup.** A version 1 backup exported from 0.2.15's own screen was imported into a fresh 0.2.16 set to another search engine. Nothing changed before confirming. The engine, saved link, tile and all four groups came back with their names and colours and separate ids, and the two new menu items were there. It brought in no history, tabs, downloads or permissions. All of this held after a restart.
- **Groups.** A test cookie and local storage were still there in the grouped page after a reload. The same page outside the group had neither.
- **Video and audio.** An MP4 played, Home moved it to the mini-player, and X paused both the video and Android's audio. When YouTube Music or Photos previewed a local file, Franken paused and then carried on by itself. When a test player took audio over for good, Franken stayed paused at 254.4 seconds after that player stopped and Franken was opened again, until Play was tapped.
- **Private keyboard flag.** Android's `IME_FLAG_NO_PERSONALIZED_LEARNING` was set on the private address bar and a private page's email field, and on neither in an ordinary tab. What a keyboard app does with it is up to that app.
- **Home screen.** A new tab tile kept its place after being added, dragged and the app restarted. The themed icon followed light and dark in the Pixel launcher.
- **Downloads and updates.** Both links on the live Seol page gave an APK with the right hash, and Check for updates said Up to date.

**The final code in x86_64 builds**

- On Android 8 and 17.2, the first link opened from cold loaded its control image and never requested the ad.
- After a clean install, the ad-shaped request reached the test server in 0 of 5 runs and the ordinary control image in all 5. In 0.2.15 the ad got through in 2 of 2.

**Other checks, across several 0.2.16 builds**

- **Waiting for uBlock.** In the final bench build, a page restored after an upgrade was filtered when uBlock took 38 seconds, and so was the first page of a fresh install that took 46 seconds under load. An earlier build gave up after 30 seconds on slow ARM translation. A missing uBlock failed straight away. One made to keep reconnecting gave up 30 seconds after it first connected, with no page request. Back, closing the tab or a new address replaces a waiting page. A form POST and a 307 redirect kept their body. Try again was checked in both themes and with 130% text.
- **Groups and saved data.** A renamed group kept its storage, a new group with the old name started empty, and deleting a group kept its tabs. Importing a backup kept the phone's own private tab lock setting, and recovering from a damaged file worked. So did cancelling the unlock prompt and then unlocking.
- **Installed sites.** A real HTTPS site from MDN was pinned both as an installed site and as a plain shortcut, with its own icon. With Franken killed, the installed icon opened the site alone in `SiteActivity` and the shortcut opened a browser tab with the address bar. Recents showed two cards.
- **Notifications.** A tap went to the right tab for ordinary and grouped copies of the same site, with Franken running and killed. A download notification opened Files, and private downloads showed none.
- **New tab and search.** The tile grid was tested with 28 tiles, dragging past the first screen, editing, duplicates, both themes, large text and rotation. The search widget worked for ordinary and private searches, including cancelling the unlock and trying again. Dragging the cursor to the edge of a long address scrolls it.
- **History, apps and images.** History search, remove and clear, switching to an open tab, and opening a page in YouTube worked. An image pasted as a PNG and went through Android's share sheet.
- **Search suggestions.** All five supported engines gave valid replies once turned on. A controlled endpoint got no requests from the tested private tabs, with the setting off, or for full domains and engine shortcuts. With suggestions on, the start of a word or address can still be sent while typing.
- **Prompts, extensions and updates.** Page prompts, and allowing, denying and removing an added extension permission, worked. No real extension update has been tried. The update check handled expired, redirected, malformed, offline and newer replies and never downloaded by itself.
- **Picture in picture.** X didn't pause properly on Android 8 until it was fixed, and now stops both the video and the audio. Android 11 worked with a secure lock and when expanded, using software decoding.

Android 8, 10, 11, 16 and 17.2 each had some of these checks. On Android 17, ARM64 builds stalled under translation in both 0.2.15 and 0.2.16, so only x86_64 has been seen working there.

The test page described under 0.2.12 below now has 100 checks and kept all 63 of the original progress entries.

### Startup and memory

These are bench builds on an Android 16 x86_64 emulator, run in the order 0.2.15, 0.2.16, 0.2.16, 0.2.15.

| Measurement | 0.2.15 | 0.2.16 |
| --- | --- | --- |
| Cold app launch, median of 10 | 795 ms (660 to 981) | 818 ms (722 to 900) |
| Local link with the browser stopped, first content, median of 6 | 2622 ms (2464 to 2813) | 2635.5 ms (2368 to 3071) |
| Idle memory, mean of 2 | 227 MiB | 229 MiB |
| 10 heavy ungrouped tabs, 4 live, mean of 2 | 634 MiB | 542 MiB |
| 10 heavy tabs in 3 groups after starting the app afresh, mean of 2 | 688 MiB | 591 MiB |
| 10 heavy tabs in 3 groups after opening and closing many others, range of 2 | 709 to 1139 MiB | 708 to 720 MiB |

Memory is PSS. The link test used an existing profile, so it doesn't include uBlock's first setup. The start times overlap and the load varied, so this doesn't show either version is faster. Two memory runs each is a very small sample, and none of it says how a phone behaves.

`android/tools/bench/run.sh BOAT APK TAG --only first_filter` repeats the first page check. It reinstalls Franken before each page and fails if the ad request gets through. It has to run on its own.

### Still to check on a phone

None of this has been done as of 0.2.20, and the emulator results don't cover it.

- Install 0.2.20 over the version already on the phone, with real groups and logins, then look through tabs, history and bookmarks.
- Save a page with an offline copy, turn on aeroplane mode and open it from Saved.
- Pin an installed site, a shortcut and the search widget on the Xiaomi, since HyperOS handles pinning its own way.
- Fill a login and use a passkey with Bitwarden, which decides for itself whether to trust Franken.
- Play signed-in video, and try YouTube, Twitch and Reddit, which show boat IPs a captcha.
- Go through a real payment, as described under Payments below.
- Measure cold start and memory, and try an ARM64 phone on Android 17 if there is one.

### Publishing the next update

Keep both download links in the Seol notes. Seol shows pages in a sandbox, which blocks a normal tap on the direct APK link. Readers can open the file share page and tap its download arrow, or press and hold the direct link and choose Download link. The direct link works with a normal tap outside Seol. Before announcing an update, try both from the live page and check the hashes.

### Emulator notes

- Android 17.2 needs `cmdline-tools;24.0` to create an AVD with `target=android-37.2`. Version 19, which the boat scripts install, wrote `android-0` and SurfaceFlinger kept crashing.
- H.264 fails on the Android 10 and 11 emulators. On Android 11 it fails the same way in 0.2.15, and starting the emulator with `-feature -HardwareDecoder` gets round it.

## Releases

0.2.15 (versionCode 18), sha256 5587ecd06086f87ffe2ede8ce72adb5b147f3f3ff795122cefb3780b2492cc5d. Same signing key, download matched and returned 206. The address field is a platform EditText (AddressField in AddressEditor.kt) because Compose text fields don't scroll when a handle is dragged to the edge. MediaService holds Android audio focus, which GeckoView leaves to the app. Browser.rewire() reattaches live sessions after the activity is recreated. Background tabs are kept up to KEEP_SESSIONS when the app is cached. Tested on the emulator. Untested at the time: another player taking audio over for good, themed icon, private keyboard flag, website notification show(). The 0.2.16 checks above cover all four on the emulator.

0.2.14: sha256 6439bc656a94ebafbd3932a6908be8ce9cad25ce279f539f89a0bc626c33dc8f. Same signing key, download matched and returned 206. A lone APK skips the file page and goes to Android's installer (Browser.fileSession setter, editStream). The media notification falls back to the page title and host, uses ic_notification, and gets a seek bar plus back and forward 10 s from Gecko's onPositionState (custom actions on Android 13+, notification actions before). Tested on the emulator.

0.2.13: sha256 6d7be4447c2cc1da8273ac4ed5842957b635e2ba231493624bfd5216f7e2be03. Same signing key, download matched and returned 206. Closing the last tab now closes the switcher (Browser.lastTabClosed), and undo removes the blank stand-in tab. Tested on the emulator.

0.2.12: sha256 fd67a4115c4d0ec80fab3aa87b14b391870ef5f8981e1857a785bb53f311ebed. Same signing key, download matched and returned 206.

0.2.12 fixes Android autofill: Compose's AndroidComposeView only dispatches the autofill structure to child views that are important for autofill, and GeckoView inside AndroidView wasn't, so the structure was an empty root and no password manager could fill. BrowserView now sets IMPORTANT_FOR_AUTOFILL_YES. Verified on the emulator with a boat-only debug AutofillService that logged the structure (form plus both inputs) and filled both fields from one dropdown tap. Also a search box in the translate language list, Replace moved into the download dialog's stacked buttons, and the default browser banner wrapping whole buttons.

The all-in-one test page lives in ~/.local/share/franken-testpage, served by the user unit franken-testpage (127.0.0.1:5196) and over the tailnet.

0.2.11: sha256 dbcd11b283a79302a0673081142b63249c606ed84da87e02d9bafe60c9359b48. Same signing key. The public download matched and returned 206 for a byte range. Tested on the boat emulator at font scale 1.3: the translate language picker (German into Bulgarian and back), the widget row count and "Search widget added" toast from the pin callback, and the Toolbar and Extensions page spacing.

0.2.11 adds a language picker for translation (RuntimeTranslation.listSupportedLanguages, the phone's language first, zh-Hans and zh-Hant keep their script in the name), a placed-widget count and success callback on Add search widget, since HyperOS pins without any feedback, and spacing fixes on Toolbar and Extensions.

0.2.10: sha256 62731c429abed7b626b373b8b47673df4dd91096511ee460d51c3620feff2c1d. Same signing key as 0.2.9. The public download matched the signed file and returned 206 for a byte range. It was built on a boat but not run on an emulator, so the checks are the phone itself.

0.2.10 lets the search widget shrink to 2 cells (minResizeWidth 110dp), switches the widget's private button and shortcut to the Material Design Icons sunglasses, and compares base languages for translation offers so en-US pages aren't offered to en-GB users. HyperOS's widget picker (App vault, com.mi.globalminusscreen) doesn't list any other app's widgets, but com.miui.home handles requestPinAppWidget, so Settings → Add search widget works there.

0.2.9: sha256 39abcbf0d86f183d0a2ba17b21f45512f07add533f5b2d03dba18849ed7547ec.

0.2.9 moves the file tools to Menu → Files. Downloads is still where files are saved. Open a single APK and tap Install to ask Android to confirm an install or update. It also fixes saved PDF forms and video cuts, and a link opened from another app no longer opens again when Franken returns from Recents. Private tabs ask the keyboard not to learn what is typed, and one graphics recovery wait is shorter. The release passed checks on Android 14 and 16 emulators. A physical phone check is still pending. The [phone walkthrough](https://seol.semyon.ie/p/skboGS--K5qVfpoR64TK4Q/#try-it-on-your-phone) includes a resumable ZIP and a sample form. Use the ZIP for pause and resume because the APK host provides neither an ETag nor a Last-Modified date.

## Asked for

Done in 0.2.6: callback redirects, custom tabs, the make-default banner, Search with Franken, the passkey wording, and web push through UnifiedPush (tested end to end with ntfy and Franken killed).

6. **Containers.** Done in 0.2.7. Every tab group is its own container. Popups, selection searches and reopened tabs keep their group, and moving a live tab reloads it in the new container. 0.2.16 added renaming and deleting, and the container id no longer depends on the name. Each container gets its own content process. In 0.2.16 ten heavy tabs over three groups used about 49 MiB more than ten ungrouped after starting the app afresh, from two runs each. The first measurement in 0.2.7 was 70 to 215 MB more.

7. **Payments.** Tested on the emulator in 0.2.6, details in the Seol summary.
   - Google Pay demo: button renders, the pay.google.com popup opens as a tab and reaches Google sign-in. Closing popups now return to their opener, which the payment result needs.
   - Stripe express checkout: no Google Pay, its `canMakePayment()` never answers. No Payment Request API in GeckoView, so this stays.
   - Revolut Pay: needs a Revolut Business sandbox account to test.
   - For the user on the phone: sign in on the Google Pay demo and finish a test payment, and try a Revolut Pay checkout on a real shop.

8. **Install sites as apps.** Done in 0.2.16 (`SiteApps.kt`) and tested on the emulator. Pinning on HyperOS still needs a phone.
   - The manifest comes from GeckoView's `ContentDelegate.onWebAppManifest`. Install needs an HTTPS site with a name, a start address on the same origin, and a `display` of `standalone`, `fullscreen` or `minimal-ui`.
   - `ShortcutManagerCompat.requestPinShortcut` pins it with the site's name and icon. It opens in `SiteActivity`, which shows a small bar for `minimal-ui`, an insecure page or an address outside the site.
   - `documentLaunchMode` gives each installed site its own card in recents.
   - Sites without a usable manifest still get a plain Home screen shortcut, which opens in a normal tab.
   - Installed sites use the ordinary cookies, so neither option is offered in private or group tabs. Burn everything clears those cookies but doesn't close a site that is already open.
   - They have no picture in picture, history, folder upload or colour picker. Tapping a site's notification brings the installed site forward while it is running. After Franken has been killed it opens in the browser instead.

9. **All imports.** Done, under one "Import and export" row in Settings → Advanced. Keep it to that row, with no extra screens.
   - Bookmarks import from a Chrome or Firefox HTML export, opened with the system file picker.
   - Settings, bookmarks, shortcuts, search engines, groups and site display preferences export and import as one JSON file. 0.2.16 tightens the checks on that file, and a backup exported by 0.2.15 imported correctly on the emulator.
   - Password CSV import only if Franken ever stores passwords. Today it doesn't, the user's password manager fills logins, so leave it out unless that changes.
10. **Translate chip.** Done. The language picker was tested in 0.2.11, and German to English again in 0.2.16.
   - On a page whose language isn't the user's, a small dismissible chip, not a popup.
   - It translates on the phone with Firefox Translations through GeckoView's `TranslationsController`. Nothing goes to Google.
   - The chip's menu has "Always translate <language>" and "Never for this site", which is hidden in private tabs.
   - Language models download on first use, never inside the APK, and the chip shows the size first. One German to English page on the emulator downloaded 22 MB and took the app's disk use from 196624 to 219352 KiB. Memory (PSS) went from 580977 KiB to 883172 KiB at 14 seconds, then down to 615194 KiB at 30 seconds. That is a single sample, with nothing from a phone yet.

Dropped: full-page screenshots. The user uses print and the phone's own screenshot.

## Waiting on a decision from the user

- Reaching out to Juxtopposed: which channel to use, and whether to record a demo first. A draft exists in the original thread. Send nothing without approving the exact text and recipient.

## Parked

- YouTube, Twitch and Reddit, Bitwarden on a real phone, and cold start on a phone are in the phone checks for 0.2.16 above. Cold start has only been measured on an emulator since the zygote change.
