# Plan: Serial controls in the player + a denser title card
plan-status: shipped

**Goal:** In the player, ↓ shows ⏮ ⏯ ⏭ controls and below them every episode of the serial
(current one marked, scrollable); the serial title card shows the episode list at a usable size,
with watched / started / "stopped here" visible and long-press OK marking watched.
**Done when:** deployed to the TV (or, while it is offline, the emulator) and checked there with
screenshots of both screens; `./gradlew test` green; docs updated in the same commits.

### Task 1: Player — transport row on ↓ (serials)
- Do: `PlayerScreen.kt`: new `Overlay.CONTROLS` for titles with episodes. NONE ↓ → CONTROLS (seek
  bar + focused row «‹ Предыдущая» / «❚❚ Пауза»|«▶ Играть» / «Следующая ›», focus on next);
  ↑ from the row → OSD (seek bar, ← → scrub as before); ↓ from OSD → CONTROLS; ↓ from the row →
  TRACKS. CONTROLS auto-hides after 4 s while playing, like OSD. Movies keep NONE ↓ → OSD ↓ → TRACKS.
  Key pass-through, root-focus loop and auto-hide all know CONTROLS. Media ⏮ key → previous episode.
- Done when: on the emulator ↓ shows the row with focus on «Следующая ›»; OK on it switches episode.
- Verify: `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:assembleRelease` + emulator screenshot.

### Task 2: Player — every episode in the «Серии» row
- Do: `TracksPanel` row «Серии» = every episode (LazyRow), scrolled to and focused on the current
  one («Сейчас» caption), ✓ on watched tiles, progress line on started ones; long-press picker and
  its `armed` guard removed; ↑ from the strip → CONTROLS. Tiles 176 dp so the panel fits 540 dp.
- Done when: emulator screenshot shows the strip with the current episode focused, neighbours on both sides.
- Verify: same build + `adb -s emulator-5554 exec-out screencap -p`.

### Task 3: Title card — episodes reachable and readable (serials)
- Do: `DetailsScreen.kt` (serials only): trailers row removed; poster + plot fold away while focus is
  in the season chips / episodes / poster rows (title + action row stay); one-line episode rows
  (status mark ✓ / ◐, number + title, «осталось N мин» + thin bar, «▶ здесь» on the resume one);
  season chips «Сезон N · 5/10» (✓ when done), selected on focus, row scrolled to it; a one-line hint
  «долгое OK — отметить просмотренной». Movies unchanged.
- Done when: emulator screenshot of a multi-season serial shows ≥ 8 episode rows with focus in the list.
- Verify: same build + screenshot.

### Task 4: Tests, docs, deploy, verify, push
- Do: `./gradlew test`; `docs/architecture.md` (player levels, title card), KDoc remote map,
  decisions entry; deploy to the TV if reachable (`scripts/tv.sh deploy`, audio check first), else
  emulator; restore any position touched (R9); commit, push to `origin main`.
- Done when: `git log origin/main` has the commits; screenshots from the device in the scratchpad.
- Verify: `git fetch && git log --oneline -3 origin/main`.
