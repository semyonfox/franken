# Principles

Ranked. The higher rank wins on conflict. Semyon confirmed every entry one by one on 2026-12-29. The ranking is proposed.
Evidence is references only, because the decision eval feeds this file to the model and a described outcome would leak answers.
`HANDOFF` and `FEATURES` are in `docs/`. Other choices come from Semyon's notes.

## P1. While ad blocking is on, never show an unfiltered page unless the user chooses to open it
Status: confirmed
Rejects: letting a page through when the blocker is slow, or trading reliable blocking for a lighter or faster start
Because: ad blocking from the first page is the main promise, and one leaked page breaks it without the user knowing why
Applies to: when the blocker can't start, the page stays closed and offers Try again and a clearly worded way to open it with ads
Trades away: memory, cold start time, and a step before the page when the blocker fails
Evidence: HANDOFF (0.2.16, 0.2.18), Blocker.kt (gate), Semyon 2026-12-29
Enforced by: `android/tools/bench/run.sh BOAT APK TAG --only first_filter`, run by hand before a release

## P2. Private browsing is private to the extreme, and leaves nothing on screen, in the keyboard or on disk
Status: confirmed
Rejects: treating "not saved to history" as enough
Because: a title in a message or a learnt word gives the page away to anyone holding the phone
Trades away: helpful detail in messages, previews and suggestions
Evidence: HANDOFF (0.2.16), Semyon 2026-12-29
Enforced by: judgement

## P3. Keep what the user reads and types on the phone unless they switch a service on
Status: confirmed
Rejects: using a Google or other cloud service by default because it works better or is less work
Because: the README promises no telemetry and push without Google, and a cloud default would undercut both
Applies to: every online service except Safe Browsing, which stays on because it checks its lists on the phone and protects people from scams. Private tabs never use an optional online service
Trades away: quality, setup time and some features that only Google offers
Evidence: HANDOFF (Asked for 10, 0.2.16), SearchSuggestions.kt, Semyon 2026-12-29
Enforced by: judgement

## P4. Explain the risk, then let the user carry on
Status: confirmed
Rejects: blocking a risky action outright, or sending the user off to change a global setting first
Because: some people run home servers on plain http, and a dead end sends them to another browser
Trades away: some protection for people who tap through warnings
Evidence: Semyon 2026-12-29
Enforced by: judgement

## P5. For standard browser behaviour and icons, copy what the big browsers do
Status: confirmed
Rejects: a new pattern or custom artwork where people already know the usual one
Because: Franken has to work as an everyday browser, and home-made versions of familiar things look and feel wrong
Trades away: some of Franken's own character
Evidence: Semyon 2026-12-29
Enforced by: judgement

## P6. Take the user straight to the result, with no page in between
Status: confirmed
Rejects: a details page, an extra confirmation or a prompt before it is needed
Because: Semyon notices extra steps in daily use and calls them a waste
Trades away: a place to show details before acting
Evidence: HANDOFF (0.2.13, 0.2.14), Semyon 2026-12-29
Enforced by: judgement

## P7. Fit a new feature into something already on screen, and make it easy to dismiss for good
Status: confirmed
Rejects: a new screen, button or popup for each feature so that people discover it
Because: the interface is the reason the project exists, and most people won't use most extras
Trades away: discoverability
Evidence: HANDOFF (Asked for 9 and 10), Semyon 2026-12-29
Enforced by: judgement

## P8. Balance speed and memory by measuring the real options, and use as little memory as the speed allows
Status: confirmed
Rejects: spending memory freely for speed, saving memory at the cost of slow pages, and keeping an unproven change
Because: slow pages are noticed at once, and a browser that uses too much memory gets closed by the phone
Trades away: time spent comparing builds, and small wins that might add up
Applies to: the agent compares the options over repeated runs and picks the best balance. It asks Semyon when a gain costs a lot of memory
Evidence: HANDOFF (0.2.17, 0.2.18), Semyon 2026-12-29
Enforced by: judgement (`android/tools/bench` measures it, nothing blocks a regression)

## Candidates

Never applied. Each needs a second case or a decision from Semyon.

- Remove a feature that only half works instead of shipping it with a caveat. Evidence: 3adde56.
- Leave out what the phone or the user's own apps already do well. Semyon decides this case by case, so ask. A built-in password manager is undecided and not planned for now. Evidence: HANDOFF (Asked for 9), FEATURES.
