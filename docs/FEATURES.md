# Frankenbrowser: plan and feature list

Edit this file freely. Tick `[x]` to keep a feature, delete a line to drop it, change `v1` / `v1.x` / `later` to move it, and add your own lines under **Mine**. Each feature names the browser in the review that did it best and the mistake it fixes.

## The plan

**Stack:** Android, Kotlin, Jetpack Compose, GeckoView, Mozilla Android Components.

**Layers:**

1. **UI (Compose):** the bar, tab switcher, menu, sheets, skins. It never touches the engine directly.
2. **State (`browser-state` store):** tabs, contexts, loading, blocked counts. The UI reads it and sends actions.
3. **Engine (`concept-engine` interface, `browser-engine-gecko`):** GeckoView behind an interface, so a second engine (Servo) can be tried later without changing the UI.

**Phases:**

| Phase | What | Done when |
| --- | --- | --- |
| 0 | Test project: GeckoView in a Compose screen, a URL bar, back and forward, built-in blocker loaded | It browses on your phone, and you have cold start, scroll jank and Speedometer numbers |
| 1 | Bottom bar, context button, collapse on scroll, new tab with shortcuts, search engine choice | You can browse comfortably without tabs |
| 2 | Tabs: four contexts, swipe rules, closed list, saved list, tab options sheet | Tabs feel better than your current browser |
| 3 | Menu, website settings sheet, ad block, settings, downloads, themes | v1 complete. Use it as your only browser for two weeks and log every time you reach for another one |
| 4 | v1.x customisation: toolbar editor, presets, gesture map, menu editing, skins | Driven by the Phase 3 log |
| 5 | v1.x extras: groups, pinned tabs, private lock, burn button, PDF, PiP, export and import | Pick by what you missed |

## Native ad block: how it works on Gecko

GeckoView doesn't let the app intercept a page's requests from Kotlin. Blocking has to happen inside the engine. Two parts:

- **Gecko tracking protection:** on, set to strict. It's built in and blocks trackers, cryptominers and fingerprinters. It's not a full ad blocker.
- **The ad block itself:** a built-in extension, bundled in the APK, installed silently, and hidden from the add-ons list. It does network blocking and cosmetic hiding, and our Kotlin UI controls it through GeckoView's messaging with built-in extensions: per-site switch, blocked count, level and lists. To the user it's a native feature with no extension UI.

What goes inside that extension:

- **v1: uBlock Origin, unmodified.** It's proven, keeps up with filter lists, and includes the element picker for "hide distracting items". Licence: GPL-3. Shipping it unmodified next to our app is fine. If we patch its code, our patches have to be GPL too.
- **Later, optional: our own extension on Brave's `adblock-rust`** (MPL-2.0) compiled to WebAssembly. It's smaller, fully ours and faster to start, but it's more work and we'd have to write cosmetic filtering and the picker ourselves. Only worth it if uBO's size or startup time shows up in the Phase 0 numbers.

## 1. Toolbar and navigation

- [ ] **v1** Bottom bar by default, top as an option. Private toggle, tab contexts and menu move with the bar. *(Samsung, Firefox Android. Fixes Firefox splitting controls between top and bottom)*
- [ ] **v1** One context button next to the address: + on a blank tab, star on a page, X while loading (my addition). *(Frankenbrowser. Fixes bars full of fixed buttons)*
- [ ] **v1** Bar collapses while scrolling to the address and menu, and comes back on scroll up or tap. Use GeckoView's dynamic toolbar, not a fake. *(Frankenbrowser, Safari compact)*
- [ ] **v1** Bar gestures: swipe sideways to switch tab, swipe up for all tabs, long-press tabs for a new tab, long-press back for history. *(Safari, Arc Search, Samsung)*
- [ ] **v1** No vendor buttons in the bar: no AI, VPN, wallet, rewards or sport. *(Fixes Brave, Comet, Opera Mini, Edge)*
- [ ] **v1** No radial action button. Everything is one tap on a visible target. *(Fixes Opera)*
- [ ] **v1.x** Toolbar editor: drag icons into slots, one or two rows, top or bottom, capped at the address plus five. *(Samsung, Quiche, Orion. Fixes Orion allowing 17 icons)*
- [ ] **v1.x** Layout presets: Minimal, Franken, Safari-like, Power. *(Quiche)*
- [ ] **v1.x** Gesture map: assign every swipe and long-press, with sensitivity. Nothing may clash with Android's back and home gestures. *(Orion, Soul. Fixes Sleipnir)*

## 2. New tab and shortcuts

- [ ] **v1** Shortcut tiles right above the search bar, in the thumb zone. *(Frankenbrowser, Edge, Ecosia)*
- [ ] **v1** Add a shortcut by typing a domain, and it opens that domain. *(Samsung, Firefox. Fixes Opera Mini searching it)*
- [ ] **v1** Unlimited shortcuts, scroll for more, drag to reorder. *(Quetta. Fixes Firefox's cap of eight)*
- [ ] **v1** No sponsored or preset shortcuts. A fresh install starts with one + tile. *(Fixes Firefox, UC)*
- [ ] **later** Optional most-visited row and wallpaper. *(Samsung)*

## 3. Tabs

- [ ] **v1** Four contexts in one bottom row: closed, saved, private, normal (with count), plus a big + button. *(Frankenbrowser, Safari, DuckDuckGo. Fixes Chrome and Firefox putting them at the top)*
- [ ] **v1** Swipe a card to close it, swipe the context row to switch. One setting flips the two. *(Chrome Android, Vivaldi)*
- [ ] **v1** Closed tabs as a real list with restore, and an undo snackbar after every close. *(Quiche)*
- [ ] **v1** Saved tabs: a read-later list. Star a page, or move a tab there to close it without losing it. *(Frankenbrowser, Samsung)*
- [ ] **v1** Tab options sheet: close all, close this site, close older than, group by site, select, view mode. Close all is always the last row. *(Quiche, Orion. Fixes Safari hiding it)*
- [ ] **v1** No duplicate blank tabs: + focuses an existing empty tab. *(Firefox Android)*
- [ ] **v1.x** Pinned tabs as big chips at the bottom of the switcher. *(Fixes Safari's tiny pinned tabs at the top)*
- [ ] **v1.x** Grid, list and stack views. *(Samsung, Quiche)*
- [ ] **v1.x** Tab groups with colours, plus auto-group by site. *(Chrome, Sleipnir, Quiche)*
- [ ] **v1.x** Private tabs lock behind a fingerprint when you leave the app. *(Opera Mini)*

## 4. Menu

- [ ] **v1** One popover menu: toggles first (pin, hide distracting items, dark, desktop, star), then text size, translate and reader, then add page to, find, share, website settings, settings. *(Frankenbrowser, Gear, Quetta. Fixes Opera's two menus)*
- [ ] **v1** "Add page to..." in one flow: saved, bookmark folder, shortcut tiles, home screen. *(Samsung)*
- [ ] **v1.x** Menu editing that really applies: add a row (private, brightness, ad block), add actions (Save as PDF, Passwords), remove anything. *(Soul, Via, Samsung. Fixes Safari)*

## 5. Privacy and blocking

- [ ] **v1** Native ad block on by default (see above), levels off, standard and strict, blocked count on the shield. *(Vivaldi, Aloha, Opera Mini)*
- [ ] **v1** Per-site ad block switch in the website settings sheet, not a global toggle in the main menu. *(Arc. Fixes Opera)*
- [ ] **v1** Cookie banner, pop-up and overlay blocking: Gecko cookie banner handling plus annoyance lists. *(Soul)*
- [ ] **v1** Website settings sheet from the shield: blocker, permissions, cookies, connection info. *(Arc Search, Edge)*
- [ ] **v1** Search engine choice at first run, no default AI search. *(DuckDuckGo. Fixes Comet, UC)*
- [ ] **v1** Extensions from Mozilla Add-ons. *(Firefox Android, Orion, Gear)*
- [ ] **v1.x** Burn button: clear data and close, plus optional clear on exit. *(DuckDuckGo, Edge, Brave)*

## 6. Reading and media

- [ ] **v1** Reader mode, translate, text size, find, desktop mode. All built into Gecko. *(Frankenbrowser menu)*
- [ ] **v1** Downloads with a simple list: open, share, delete. *(Aloha)*
- [ ] **v1.x** Hide distracting items: tap elements to remove them, remembered per site. Uses the ad block's element picker. *(Safari, Aloha)*
- [ ] **v1.x** Background audio and picture-in-picture. *(Brave, Quetta)*
- [ ] **v1.x** Save as PDF. *(Frankenbrowser custom menu)*
- [ ] **later** Per-site media tweaks (hide Shorts, autoplay off), left to extensions. *(Brave)*

## 7. Look and feel

- [ ] **v1** Light, dark and system themes. Respect a site's own dark mode, force-dark opt-in per site. *(Quiche. Fixes Samsung)*
- [ ] **v1** Settings split into Look, Privacy, Accessibility and Advanced, with search. *(Gear. Fixes Soul)*
- [ ] **v1** No nagging: no rate-us, shortcut or set-as-default prompts after first run. *(Fixes Aloha)*
- [ ] **v1.x** Two skins: solid single bar and glass split capsules. *(Frankenbrowser, Aloha, Quiche)*
- [ ] **v1.x** Export and import layout and settings as JSON, instead of sync. 

## Left out on purpose

Move any of these up if you want them.

- Built-in AI chat or assistant
- VPN, wallet, rewards, news feed, game mods, browser sounds
- Server-side compression (Opera Mini)
- Sync accounts (Firefox Sync can be added later through Android Components)
- Video downloader button

## Mine

- [ ] 
