# Open work

The latest release is 0.2.5 (versionCode 8), sha256 064d1bc3dc82bbd4c5caa2e35b4b8d1baf9b63f5a0668835629f32f9d5470958. Nothing has run on a real phone yet. Every check so far was on the boat emulator.

## In the tree but not built yet

These callback-redirect edits are in the source but haven't been compiled or tested:

- `Browser.kt` `onLoadRequest` records `tab.lastGesture` on user gestures. An app link or custom scheme now opens the other app if one of these is true: the request had a gesture, a gesture happened in the last 60 s, or the tab came from another app. This is for OAuth and payment returns like `myapp://callback`, which arrive after a redirect chain with no gesture.
- `openExternal(uri)` now returns whether an app took the link. A custom tab closes itself after handing off.
- `Model.kt` `Tab` gained `custom` (a custom tab, not saved) and `lastGesture`.

To test: open a page that redirects to an installed app's scheme after a tap, and check that the app opens.

## Asked for, to build next

1. **Custom Tabs.** Other apps' "open in browser" sheets should land in Franken.
   - Add `androidx.browser:browser:1.10.0`.
   - Add a `CustomTabsService` in the manifest. It accepts sessions and returns false from `mayLaunchUrl` and `postMessage`.
   - In `handleIntent`, an intent carrying `android.support.customtabs.extra.SESSION` opens a tab with `custom = true` and `fromApp = true`.
   - A custom tab shows a slim bar instead of the toolbar: close (closes it and returns to the app), title and host, share, and a menu with "Open in Franken" and "Open in <app>" when a non-browser app handles the URL.
2. **Make-default prompt.** It must not be pushy.
   - Count opens, and after about 3 show a small banner above the toolbar, only if `RoleManager.isRoleHeld(ROLE_BROWSER)` is false.
   - Buttons: "Set as default" (`createRequestRoleIntent`), "Not now" (asks again in about 7 days) and "Don't ask again".
   - Add a matching row in Settings.
3. **Search with Franken.**
   - Add a `PROCESS_TEXT` intent filter on MainActivity, labelled "Search with Franken", that opens `EXTRA_PROCESS_TEXT` as a search.
   - Add a "Search" item to the page's text-selection menu by subclassing `BasicSelectionActionDelegate`.
4. **Fix the passkey claim.** `SettingsUi.kt` (around line 416) says password managers fill passkeys through autofill. That isn't true on GeckoView, so the wording needs to change.
5. **Web push.** The user said build it.
   - GeckoView supports the Push API through a `WebPushDelegate`, but Firefox's push servers expect Mozilla's own push service.
   - The planned route is UnifiedPush: the user installs a distributor app such as ntfy, and Franken registers a push endpoint per site subscription with it.
   - The user's homelab can run its own ntfy server.
   - Check how GeckoView 162 exposes `WebPushController` before designing it.
6. **Containers, shown as tab groups.** The user asked for containers grouped like "spaces" in other browsers. Tabs are tagged into colour-coded groups, and each group keeps its own cookies and logins.
   - GeckoView gives each group its own cookies through `GeckoSessionSettings.Builder().contextId("…")`.
   - The tab switcher should show the groups as filters or sections without cluttering the current layout.
   - A colour dot on the toolbar shows which group a tab is in.
   - The user worried earlier that this makes the app heavier, so measure memory with `tools/bench` before and after.
7. **Payments.** The user asked whether Google Pay, Apple Pay and Revolut Pay can be made to work.
   - GeckoView has no Payment Request API, so Chrome-only checkouts hide the Google Pay button, and Stripe's express checkout does this too.
   - Google's own pay.js supports Firefox through a popup to pay.google.com, so test whether that popup opens and completes in Franken.
   - Apple Pay works only in Safari and has no Android route.
   - Revolut Pay and most bank flows are redirects, so the callback fix above should cover them.
   - A native Google Pay bridge isn't possible, because the Android Google Pay API is approved per merchant app.
   - Test real checkouts before promising anything.

8. **Install sites as apps.** The user said yes.
   - Read the web app manifest through GeckoView's `ContentDelegate.onWebAppManifest`.
   - Pin a launcher shortcut with `ShortcutManager.requestPinShortcut`, using the manifest's name and icon. It opens a standalone activity with no toolbar, or a minimal one for `display: minimal-ui`.
   - Each installed app gets its own task in recents, using `documentLaunchMode` or a separate activity alias.
   - Sites without a manifest get a plain "Add to home screen" shortcut.

## Waiting on a decision from the user

- Bookmark import, and a translation chip for foreign-language pages.
- Reaching out to Juxtopposed: which channel to use, and whether to record a demo first. A draft exists in the original thread. Send nothing without approving the exact text and recipient.

## Parked

- **Signing key.** Releases are signed with the server's debug keystore so updates install. A proper release key, and where to keep it, was put off for later. Switching keys means every installed copy has to be uninstalled once.
- Not tested yet: YouTube, Twitch and Reddit (boat IPs get a captcha), Bitwarden autofill on a real phone, and cold start since the zygote change.
