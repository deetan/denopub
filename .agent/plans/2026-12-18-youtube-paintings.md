# Plan: youtube-paintings

plan-status: shipped
created: 2026-12-18

**Goal:** while YouTube plays on the Chromecast and nobody touches it for the screensaver timeout, the
paintings (with the weather band) cover it; YouTube keeps playing; any key closes them.
**Done when:** on the TV, YouTube music playing → paintings appear after the timeout, audio keeps playing,
a key closes them without reaching YouTube; merged to `main`, pushed, released.

<!-- Ledger: 2026-12-18-youtube-paintings.progress.md (append-only; `kit log`). Task headings are machine keys: keep `### Task N.M: title`. -->

## Tasks

### Task 1: Idle logic + unit tests
- Do: `system/YoutubeIdle.kt` — pure state machine fed session snapshots (state, position, duration, title)
  and a clock: pause/seek/early track change = activity; autoplay (previous near its end), live streams,
  short session gaps/buffering (grace) are not. Emits show/hide. Tests in `app/src/test/.../system/`.
- Done when: tests cover autoplay, seek, pause, live stream, gap grace, show/hide.
- Verify: `./gradlew test`

### Task 2: Listener service + paintings overlay
- Do: `system/YoutubeWatch.kt` NotificationListenerService feeding YoutubeIdle; `system/ArtOverlay.kt`
  full-screen TYPE_APPLICATION_OVERLAY ComposeView hosting `ArtShow` (owners on the view), keys like
  ArtDream (← → ↑ ↓ act, others close; key-up close, both halves swallowed); closes on SCREEN_OFF,
  YouTube gone/paused beyond grace; FLAG_KEEP_SCREEN_ON. Debug broadcast to show it at once.
- Done when: release build installs; debug broadcast shows paintings over YouTube.
- Verify: `scripts/tv.sh logs` `ytart:` lines.

### Task 3: Grants, docs
- Do: `scripts/tv.sh youtube` grants listener + overlay; docs/screensaver.md, architecture.md, gotchas.md,
  CLAUDE.md index line if needed, Natapub: not possible (noted).
- Verify: `adb shell appops get dev.dt.kinopub SYSTEM_ALERT_WINDOW` = allow.

### Task 4: TV check
- Do: deploy (owner OK while YouTube plays), grant, let YouTube play: timer fires, audio continues > 6 min,
  ArtDream does not start on top, autoplay doesn't reset, a key closes, Home closes.
- Verify: screenshot + `ytart:` log lines + `dumpsys audio`.

### Task 5: Ship
- Do: merge to main, push, `scripts/release.sh`.
