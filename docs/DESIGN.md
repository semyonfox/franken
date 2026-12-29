# Design

Why Franken is built the way it is. What it does is in [FEATURES.md](FEATURES.md).

The ideas come from Juxtopposed's video [I Tested Every Mobile Browser to Find the BEST UI](https://www.youtube.com/watch?v=FRqL5bRGd8o), which reviews 23 browsers and ends with a concept called Frankenbrowser. This was planned on 15 and 16 December 2026, from that concept and the mistakes the review points out. The concept only shows a few screens, so the rest is our own.

## Interface rules from the plan

These explain why the screens look the way they do. Where Semyon has since decided something else, the newer decision wins.

1. **Reach it with a thumb.** Controls go in the bottom half, and what belongs to the bar moves with it. Firefox on Android puts half of its tab controls at the top.
2. **One menu.** Opera on Android has two.
3. **Customising has to work.** What you turn off is gone. Safari still shows actions you removed.
4. **Cap the choices and start from a preset.** The bar takes five buttons because Orion allows 17. Presets are there so nobody starts from a blank page.
5. **Bulk actions are easy to find.** Close all tabs is the last row of the tab options. The review had to hunt for it in Safari.
6. **Pinned means quick.** Pinned tabs are big and sit near the thumb. Safari's are tiny and at the top.
7. **Gestures you learn, not aim.** Opera's radial button makes you look and aim, so a plain button is better. No gesture may clash with Android's own, as Sleipnir's swipe down does on iOS.
8. **Adding a shortcut takes one step.** Type a domain and it opens that domain. No sponsored tiles and no limit.
9. **The bar belongs to the user.** No AI, VPN, wallet or rewards buttons.
10. **Leave a site's own dark mode alone.** Dark pages are turned on for one site at a time.

The review found browsers split on whether swiping a tab card closes it or changes list. Franken closes it, and one setting swaps the two.

## Engine

- **GeckoView**, because it runs real extensions, including uBlock Origin, and has private tabs and tracking protection.
- **Not Android's WebView.** It has no extensions, and wrappers around it handle tabs and private browsing badly.
- **Not a fork of Firefox for Android.** It would have been usable sooner, but every change to the interface would mean fighting a large codebase. The interface is the point of Franken.
- **No iPhone version.** It would be a separate app on Apple's engine. The concept's glassy iPhone look became the glass skin.

The plan was to use Mozilla's Android Components and keep the engine behind an interface, so another one could be tried later. The app uses GeckoView directly instead. The notes don't say why.

## Ad blocking

GeckoView doesn't let the app block a page's requests from Kotlin, so blocking has to run inside the engine. uBlock Origin ships in the APK as a built-in extension, and Franken's own screens control it.

The plan was to ship it unmodified. The build now adds the scripts in `android/blocker/`, changes uBlock's manifest and background page to load them, and removes its signature.

Two smaller blockers were considered:

- **uBlock Origin Lite** was built and measured in December 2026. It used less memory (about 360 MB with one page open, against 486 to 650 MB) and opened cold links faster. It was dropped because it can leak ads. After Franken is force-closed a few times while starting, Gecko loads Lite's rules after the page, and all 8 test ads got through. The full uBlock holds every request until it's ready.
- **Our own extension on Brave's `adblock-rust`** was never tried. It would mean writing the element picker and the hiding of page elements ourselves.

## Early speed tests

Measured on 18 December 2026 on an emulator, two rounds each. Later ones are under "Tried and dropped" and "Speed and memory" in [HANDOFF.md](HANDOFF.md).

- **No spare web process** saved about 45 MB, but article pages went from 164 and 230 ms to 347 and 389 ms. Dropped.
- **GPU process off** saved about 27 MB with no change in speed. Dropped, because a graphics driver crash would then close the whole app. It hasn't been tried on a phone.
- **A 4 MB network memory cache** made no measurable difference. Dropped.

## Where Franken left the plan

- **No nagging** was meant to rule out asking to be the default browser. Franken does ask, in a banner after it has been opened three times. "Not now" waits a week and "Don't ask again" is final.
- **Phone testing** was meant to come first, with two weeks as the only browser before adding extras. Most testing has been on emulators.

## Ideas not taken up

From the review, not built and not ruled out:

- Show one tab to someone without letting them open the others. *(Opera Mini)*
- A second row on the bar. This one was in the plan. *(Quiche)*
- A tab strip in landscape. *(Safari)*
- A list of media to watch later. *(Brave, Quetta)*
- Tell you when part of a page changes. *(Aloha)*
- More than one window. *(Samsung Internet)*

A video downloader was ruled out because it invites takedown trouble. The other things left out on purpose are in [FEATURES.md](FEATURES.md#left-out-on-purpose).
