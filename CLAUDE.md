# CLAUDE.md — denopub

## Response language
Reply in English by default, even when the user writes in Russian (Cyrillic ≈ 2× tokens). Switch
only when explicitly asked. App UI copy is Russian; code, comments, docs, commits are English.

## What this is
Personal Android TV client for kino.pub ("denopub"), sideloaded on the owner's Chromecast with
Google TV. One user, remote only, built for "resume what I'm watching in one click". Kotlin +
Compose for TV + Media3. `tizen/` holds **Natapub**, a Samsung TV (Tizen web app) port.
Progress is local-first with kino.watch as backup (owner, 2026-12-13); watched status and the
wishlist stay on kino.watch (the source of truth for them).

## Read order / map
- `.agent/decisions.md` — owner decisions, **hard rules R1–R9**, "Decided against". Read first.
- `HANDOFF.md` — hardware/TV setup facts, owner's preferences, open items as of their dates.
- `README.md` — what/why, architecture overview, setup, deploy over Wi-Fi.
- `docs/architecture.md` — how every module works (Continue, wishlist, recs, player, title card,
  rating, skip intro, Home, self-update). Read the section you are changing.
- `docs/search.md` — the search box with Claude behind it (typing, dictation, dialogue).
- `docs/sport.md` — Sport row (channels, XMLTV guide, still frames, live preview).
- `docs/screensaver.md` — paintings screensaver + weather band, paintings over YouTube.
- `docs/gotchas.md` — every known trap (kino.pub quirks, focus, emulator, signing, Google TV).
- `docs/development.md` — build/deploy/logs/emulator, conventions, roadmap, full git workflow.
- `docs/kinopub-api.md` — the API, with UNVERIFIED markers. Trust it over memory.
- `REPLICATE.md` — making a copy for someone else ("сделай так же").
- `tizen/README.md` → `tizen/natapub/README.md` — Natapub.
- Code: `data/Repository.kt` → `ui/home/HomeScreen.kt` → `ui/player/PlayerController.kt` →
  `ui/player/PlayerScreen.kt` → `ui/details/DetailsScreen.kt`.

## Commands
- Build: `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:assembleRelease` (the R8 release
  build is what runs on the TV; always `./gradlew`, never Homebrew `gradle`).
- Deploy to the TV: `scripts/tv.sh deploy` — first check
  `adb -s <tv> shell dumpsys audio | grep -c state:started` is 0 (an install kills playback).
- Logs: `adb -s <tv> logcat -s denopub`. Release is not debuggable (no `run-as`).
- Release (self-update via public GitHub Releases): `scripts/release.sh` — the owner allows releasing without asking (2026-12-12);
  `--dry-run` builds and checks the signature only.
- Tests: `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew test` — JVM unit tests in `app/src/test`
  (fake kino.pub behind `KinopubService`, fake `RepoPrefs`, fixed clock); one test per regression guard,
  named after its id (`R2_…`). Run before every commit that touches Continue, Home or the wishlist.

- History backup: `scripts/history-backup.sh` (TV → private repo; that data never goes into this one).
- Check: `bin/probe` (release, tests, TV; read-only); what to run when: `.claude/skills/verify/SKILL.md`.

## Hard rules
- The TV and the emulator use the owner's **real** kino.pub account: screenshot before every OK /
  long-press sent through adb; after a test playback, seek back to where it was (owner's rule, R9).
- Rating writes are real (they change the owner's IMDb rating) — re-send the same value or ask.
- Ask before any action that changes the owner's kino.pub state beyond what was asked.
- Self-update only accepts APKs signed with this Mac's `~/.android/debug.keystore`; never release
  from another machine, regenerate or commit that keystore.
- applicationId stays `dev.dt.kinopub`. No secrets in the repo (it is public).
- Don't touch `gradle/wrapper/*` except via a deliberate wrapper upgrade.
- Every user-facing denopub feature also goes into Natapub (`tizen/natapub/`, English UI) in the same
  task (owner, 2026-12-08); a feature isn't done until both apps have it, or the report says why not.
- Don't trim the `continue:`, `bookmarks/remove-item`, `wishlist:` log lines — the guards below use them.

## Regression guards
Each was fixed, then came back or was reported twice. Owner's words: `.agent/decisions.md` R1–R9.
Tests: `app/src/test/…/data/ContinueGuardsTest.kt` (R1–R3, R5), `HomeGuardsTest.kt` (R4, R6),
`ui/art/WeatherBandGuardsTest.kt` (R8); R7 and R9 have no unit test.
Check them whenever you touch `Repository.continueWatching/resumeEntry/home/setWishlisted`, Home, or
the Natapub home bar.
- R1 Continue sorts by last activity (max of history, `startedAt`, `playedAt`, episode `updated`); the
  title just played leads its row (Peppa in «Детям») — check: logcat `continue: order` lines. Test: `R1_*`.
- R2 No Continue candidate is cut by a cap; started/played titles enter the list first — check:
  every id in `continue: N candidates` gets one `continue: order`/`dropped`/`failed` line. Test: `R2_*`.
- R3 «Начал смотреть» puts a title on Continue even with zero progress (the Spider-Man films;
  `explicit` in `resumeEntry`, local stamp for movies; the stamp never expires) — check: start an
  unwatched film, reload Home, it is first in «Фильмы». The title card's «Смотрю ✓» must agree with the
  row (`isOnContinue`; Sugar, new season out). Test: `R3_*`, `TitleCardContinueTest`.
- R4 A wishlist removal sticks (the Formula 1 film came back): removal repeats until
  `get-item-folders` confirms — check: `bookmarks/remove-item … ->` lines, no `wishlist: … still in
  folder`, the title stays gone after a Home reload; removing the last item leaves the row empty.
  Test: `R4_*`.
- R5 Unsubscribed serials with an episode left stay on Continue for 120 days, or 2 years when a season is
  done and the next is not (Foundation, The Pitt) —
  check: `continue: candidates` includes them. Test: `R5_*`.
- R6 Home keeps the previous rows when a part **fails** (sleeping Chromecast; Continue throws when all
  its checks failed); when some /watching checks fail, those titles keep their cached Continue entry
  (kino.pub 502 storm); a clean empty load is shown empty (R4) — check: launch with no network, all
  rows from `home.json` remain; `continue: kept N previous entries`. Test: `R6_*`.
- R7 Natapub home bar: Paintings tile first; tiles carry `position` 1..n — check:
  `preview-svc: order:` log and the TV's bar. No unit test (TypeScript, Natapub has no test runner).
- R8 Weather band is one row; days in `FitRow`, nothing runs off the edge — check with forced
  two-digit values at 1080p. Test: `R8_*` (`fitCount`, the logic inside `FitRow`).
- R9 Tests on the owner's account leave no trace (position restored, nothing marked by accident).
  A working rule, not code: no unit test.

## Agent workflow
- Durable state lives in `.agent/` (committed): `plans/` (+ `.progress.md` ledgers) and
  `decisions.md`. Read its hard rules and "Decided against" before proposing anything; record each
  new owner decision there (dated, owner's words, why).
- Multi-step work = a plan in `.agent/plans/<date>-<slug>.md` with a Done-when per task; log progress
  in its ledger. Agents with the agent-kit plugin get this automatically; others can edit by hand.
- **Done** = merged into `main` and pushed, deployed to the TV (or released, if the owner asked) and
  checked there with a screenshot/log — not just a green build.
- New gotchas go to `docs/gotchas.md`, module changes to `docs/architecture.md` (or sport/screensaver),
  in the same commit as the code. Keep this file an index (≤ 8 KB).

## Git
Commit after every meaningful change with docs, push to `origin` = `github.com/deetan/denopub`
(public, `main`). **Everything goes into `main`** (owner, 2026-11-22): finished work is merged and
pushed, no finished work left on side branches; without write access, open a PR. Worktrees: temp
branch from `origin/main`, `git push origin HEAD:main`, then fast-forward the main folder. Details:
`docs/development.md` → "Git / backup rule".
