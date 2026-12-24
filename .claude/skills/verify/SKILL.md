---
name: verify
description: Use before committing or claiming a change to denopub (Android TV) or Natapub (Samsung) works, is released or is on the TV — Continue, Home, wishlist, player, screensaver, updates. Says which check fits which change and what must not be pressed.
---

# Verify denopub

Adds this repo's commands to `kit:verify` (evidence before claims); it does not replace it.

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21 ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
./gradlew -q testDebugUnitTest     # about 10 s warm, the default before a commit
bin/probe                          # release the TV updates from, unreleased commits, last test run, signing key, TV if connected
```

Probe: first line `OK` / `WARN` / `FAIL`; exit 1 only on `FAIL`. `NOT CHECKED` lines are not proof of anything.
It never builds and never connects to a device.

| Changed | Run | Counts as proof |
|---|---|---|
| Continue, Home, wishlist (`Repository.kt`) | the tests; the guard list R1-R9 in `CLAUDE.md` | 0 failures, and the guard's log line on the TV |
| A regression that came back | first a failing test named after its guard (`R2_...`) | it failed before the fix and passes after it |
| Screens, focus, player | tests, `./gradlew :app:assembleRelease`, then the TV or an emulator | a screenshot or a log from the device |
| A release | `scripts/release.sh --dry-run` before, `bin/probe` after | probe `OK`: version = code, download 200 |
| Is it on the TV? | `bin/probe` with the TV connected | `TV: denopub <version>` equals the code |
| Natapub | `npm run typecheck` in `tizen/natapub` | no errors, and a look at the Samsung |
| Docs only | nothing | none needed |

A green build is not "done": done means checked on the TV (`CLAUDE.md`, Agent workflow).

## Do not
- The app runs on the owner's **real** account: take a screenshot before every OK or long press, restore the position after a test
  playback, change no rating (R9).
- An install stops playback: check `dumpsys audio` first (`docs/development.md`).
- Emulators are shared between sessions: take a lease with the `emulator-lease` skill first, release it after the last step.
- This repo is public: no TV address, token or account detail in code, docs or commits.
