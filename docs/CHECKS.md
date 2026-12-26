# Emulator checks

Run these before a release. Do the whole list on the released version first, then install the new build over it and do the list again. Write down pass, fail or not run for each one, with a screenshot of anything that failed.

## Set up

1. Build both versions for x86_64 with the same debug key. Android refuses an update signed with a different one. Check with `apksigner verify --print-certs`.
2. If the released version was only published for ARM64, rebuild it from its own commit and say so in the results.
3. Use an emulator that nothing else is using, with an empty data partition.
4. Serve the test page: `cd android/tools/checks && python3 -m http.server 8000`.
5. The page has these addresses. Franken warns that they have no secure version. Tap "Continue to HTTP site", also after each restart.
   - A: `http://www.a.10-0-2-2.nip.io:8000/`
   - B: `http://b.10-0-2-2.nip.io:8000/`

## On the released version, before the update

| | Do this | Leave it like this |
| --- | --- | --- |
| S1 | Finish onboarding with DuckDuckGo | New tab page |
| S2 | Open A, B and example.com in three tabs, put two in a group and pin one | Three tabs, one group, one pin |
| S3 | On A, tap Sign in | A says "Signed in" |
| S4 | Save A | A is in Saved |
| S5 | On A, menu, Hide items, tap "Second section", then Create | The section is gone after a reload |
| S6 | On A, hide the blue picture the same way | The picture is gone after a reload |
| S7 | Open a site that has a web app manifest, menu, Add page to, Install. The test page has none | An icon that opens the site in its own window |
| S8 | Download the picture | It's in Downloads and opens |
| S9 | Change the theme and the bar position | Both changes show |

## The update

| | Do this | Expect |
| --- | --- | --- |
| U1 | `adb install -r new.apk`, open Franken | It opens with no onboarding and no crash in `adb logcat -b crash` |
| U2 | Look at tabs, group, pin, history and Saved | Same as before the update |
| U3 | Open A | Still "Signed in" |
| U4 | Look at Settings | Theme and bar position unchanged |
| U5 | Open the installed icon | The site opens in its own window |
| U6 | Look at Downloads | The picture is there and opens |
| U7 | On A, menu, Website settings, scroll to the end, "Show hidden items again" | "Restored 2 hidden items", both are back |

U7 also shows that Gecko loaded the new add-on scripts and not a cached copy. Versions up to 0.2.18 say "Nothing was hidden" on a `www.` site.

## Hide items

Known results for 0.2.18 are in brackets.

| | Do this | Expect |
| --- | --- | --- |
| H1 | On A, hide "Second section", reload | It stays hidden, the rest of the page is there |
| H2 | "Show hidden items again" on A | "Restored 1 hidden items", the section is back (0.2.18: nothing restored) |
| H3 | Hide and undo a section on B | The same as A |
| H4 | On A, hide the blue picture, then open B | Gone on A, still on B (0.2.18: gone on both) |
| H5 | Undo on A with something also hidden on B | B's item stays hidden |
| H6 | Undo on a site with nothing hidden | "Nothing was hidden on" and the site |
| H7 | Hide something, close Franken fully, open it again | Still hidden |
| H8 | Start Hide items, then cancel | Nothing changes |
| H9 | Restart Franken, open A from its pinned tab, Hide items, tap "Second section" | The panel opens on the first tap (0.2.18: the tap is often ignored) |

## Everything else

| | Do this | Expect |
| --- | --- | --- |
| T1 | Open six tabs, go back through them | Each comes back on the right page, older ones may reload |
| T2 | Close a tab, then undo | It returns in the same place |
| T3 | Open a private tab, close it | Not in history |
| A1 | Open a page with ads, turn ad block off for the site, then on | The blocked count drops to nothing, then returns |
| A2 | Turn ad block off everywhere, restart, turn it on | The setting survives the restart and pages load both times |
| D1 | Download a file, pause it, resume it | It finishes and its size is right |
| I1 | Install a site, follow a link to another site | The other site doesn't take over the app's window |
| I2 | Remove the installed site | Franken asks before deleting its data |
| B1 | Settings, Advanced, Import and export, Export backup | "Backup exported" |
| B2 | Clear Franken's data, import that file | Saved pages, shortcuts and settings are back. Hidden items aren't in backups yet |
| L1 | Look at new tab, menu, tabs, settings and site settings in light and dark | All text is readable and nothing is cut off |
| L2 | Repeat L1 with the largest font size | Buttons can still be reached |
| L3 | Turn on Dark for a white page, then off | The page changes both times |

## Only on a real phone

An emulator can't answer these. They're listed in [HANDOFF.md](HANDOFF.md) under "Still to check on a phone".
