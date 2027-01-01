# Features

What Franken does as of 0.2.20. Names in brackets are the browsers whose version of the idea it follows, mostly from Juxtopposed's review. Many of the smaller choices are there to avoid a mistake the review found in another browser.

What still needs checking on a real phone is in [HANDOFF.md](HANDOFF.md).

## Toolbar and gestures

- The bar sits at the bottom, or at the top if you prefer. Everything on it moves together. *(Samsung Internet)*
- One context button next to the address changes with the page: add a shortcut on a blank tab, save on a page, stop while loading. *(Frankenbrowser)*
- The bar shrinks to the address and menu as you scroll, and a tap brings it back. *(Safari)*
- Pick what goes on either side of the address, up to five buttons in total, or start from the Minimal, Franken, Safari-like or Power preset. *(Samsung Internet, Quiche)*
- Swipe the bar sideways to switch tabs, with an adjustable distance. Swiping up or down, double-tapping, and long-pressing the tabs or menu button can each be given an action. *(Safari, Orion)*
- Long-press back or forward for the tab's history.
- Two skins: one solid bar, or glass capsules.

## New tab and search

- Shortcut tiles sit in the thumb zone. There's no limit, you drag them to reorder, and a fresh install has none. *(Edge, Ecosia, Quetta)*
- A new tab starts with the address bar, then your shortcuts, the sites you visit most and the last two tabs you used. The page makes no network requests.
- Most visited sites come from history on the phone. Hold one to add it to your shortcuts, remove it from history or hide the row. On for new installs, and an update keeps your setting.
- Open tabs come from the same group, and a private tab shows neither list. Both have a switch in Settings → Look.
- You choose a search engine on first run, with nothing preselected. You can add your own.
- Keywords search one site directly, like `yt lofi` or `w galway`.
- AI answers are off for DuckDuckGo, Brave Search and Google unless you turn them on.
- Search suggestions are optional, off by default and never run in private tabs.
- A home screen search widget with voice and private tab buttons.

## Tabs

- Closed, saved, private and open tabs share one row at the bottom of the switcher. *(DuckDuckGo, Safari)*
- Swipe a card to close it, with undo. One setting swaps that with the swipe between lists. *(Chrome, Vivaldi)*
- Closed tabs stay in a list you can restore from. *(Quiche)*
- Saved pages are a reading list, and each one can keep an offline copy. *(Samsung Internet)*
- Grid, list and stack views, pinned tabs, search, multi-select and grouping by site.
- Tab groups with names and colours. Each group is a container with its own cookies and logins.
- Close all tabs, one site's tabs, or tabs older than a day or a week. Old tabs can also close by themselves.
- Private tabs lock behind a fingerprint or the phone's screen lock. *(Opera Mini)*

## Menu

- One menu. Pin, hide items, dark, desktop and save are at the top, then text size, translate and reader, then everything else. *(Frankenbrowser, Quetta)*
- "Add page to" covers saved pages, offline copies, shortcut tiles, the home screen, installing the site, and a QR code for another phone.
- Turn off anything you don't use, or add Save as PDF, Passwords, Burn and a quick row for private, brightness and ad blocking. *(Soul, Via)*

## Privacy and blocking

- uBlock Origin is built in, with Off, Standard and Strict levels. Pages wait until it's filtering, so the first page after an install is covered too.
- If uBlock can't start, you can try again or open just that page with ads. Your blocking settings stay the same. *(Unreleased)*
- Block lists update together once a day, on Wi-Fi with Franken on screen. On mobile data they wait, for three days at most. *(Unreleased)*
- Standard also hides cookie banners. Strict adds pop-ups, chat widgets, newsletters and app banners.
- Gecko's strict tracking protection runs alongside it.
- Website settings hold the ad block switch, permissions, dark pages, desktop mode, text size and saved data for that site. *(Arc Search, Edge)*
- Hide any part of a page and it stays hidden on that site. *(Safari, Aloha)*
- HTTPS-only mode, optional DNS over HTTPS, and tracking parameters removed from links you share or copy.
- Burn everything, or clear data on exit. *(DuckDuckGo, Brave)*

## Reading and media

- Reader mode, find in page, text size per site, and read aloud with the phone's own voice.
- Page translation on the phone, using Firefox's language models.
- Background audio with media controls, and picture in picture.
- A video without sound pauses when you leave the page and plays on when you come back. *(Chrome)* *(Unreleased)*

## Files

- Downloads can pause, resume, wait for Wi-Fi and go to a folder you choose.
- PDFs: fill in forms, sign, merge, split and compress.
- Scan documents to PDF, with optional searchable text read on the phone.
- Crop, resize, compress and convert photos, trim video, extract audio, and open or make ZIPs.

## Apps and other sites

- Install sites that support it as apps with their own window. Any other site can have a home screen shortcut.
- Extensions from Mozilla Add-ons, the Chrome Web Store and Edge Add-ons. Chrome and Edge ones are converted on the phone, and some don't work.
- Web push through UnifiedPush, with an app like ntfy.
- Custom tabs for links opened from other apps, and Open in app for pages that have one.
- Import bookmarks from another browser. Export and import settings, bookmarks, shortcuts and groups as one file.

## Not built

- Wallpaper on the new tab page.
- Media tweaks for single sites, such as hiding Shorts. Extensions can do this.
- Sync between devices.

## Left out on purpose

- AI chat or assistant
- VPN, wallet, rewards, news feed, game mods and browser sounds
- Compressing pages on a server
- Video downloader button
- Full-page screenshots, since the phone and Save as PDF cover it
- A password store. The phone's password manager fills logins instead
