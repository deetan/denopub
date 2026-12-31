# Gotchas & known issues — denopub

Moved from `CLAUDE.md` on 2026-12-06. Add every new non-obvious problem here (not to `CLAUDE.md`).

- **kino.pub 429 "Rate limit exceeded" after the TV wakes** (2026-11-14): the foreground reload fired
  ~60 `/watching` checks + kids `items/{id}` + a stale recommendations rebuild at once, and the owner's
  next OK failed. Every call now goes through `KinopubApi.throttled` (now `RateGate`): ≤ 4 at once, calls inside
  `KinopubApi.Background` (Continue checks, `classifyKids`, `Recommender.build`) share only 2 of them,
  and a 429 sets a shared cooldown (3/6/12 s) and is retried. Log: `kino.pub 429 on …`.

- **Search showed «Ошибка: StandaloneCoroutine was cancelled» on every key** (2026-12-26), two causes:
  (1) `runCatching` around a suspend call also catches the `CancellationException` of the search that
  the next key replaced; use try/catch that rethrows it (`runSearch`). (2) Every search was slow enough
  to be cancelled: the 429 cooldown was read only *before* queueing for a permit, so ~50 queued
  `/watching` checks ran straight through it (15 × 429 a second), used up their retries and kept
  extending the pause for the owner's calls. `RateGate` (Natapub `http.ts send`) checks again once a
  call holds its permit, and background calls wait 4/7/13/25 s against 3 s for the owner's after a
  background 429. Tests: `RateGateTest`, `SearchCancelTest`.

- **kino.pub 502 storm** (2026-12-12): kino.pub answered 502 to 37 of 38 `/watching` checks; the one
  title that loaded replaced the whole Continue row (R6 only covered "all failed"). Now failed titles
  keep their cached entry, and `DownBreaker` stops calling kino.pub for 60 s–5 min after 3 "down"
  answers in a row. Log: `continue: kept N previous entries…`, `kinopub: down …` / `kinopub: back`.

- **Breaker vs a flaky-but-alive kino.watch** (2026-12-12): ~1 in 3 calls 502'd with successes in
  between. Continue needs ~40 calls, so 3 raw 502s in a row came up within seconds, the breaker paused
  everything, Continue threw and R6 kept a stale one-title row for over an hour. Now every GET gets
  3 attempts (waits 1 s, 3 s) before it counts, and the breaker trips on 3 *calls* that failed after
  their retries (`DownBreaker.retrying`, Natapub `http.ts retrying`); calls that overlapped the
  last counted failure count as the same incident (the parallel lanes all failed in one burst at launch). POSTs are not retried (a 502 may
  hide an applied toggle). A failed Home part logs `home: <part> failed: …` — never log a bare
  exception: R8 renames its class (`tv: g8.a`). Log: `kinopub: HTTP 502 on …, retry in 1s`.

- **A sleeping Chromecast has no network.** An install/launch while it slept made every Home call
  fail, Home saved that empty result over `home.json`, and after wake-up only the Sport row was
  left (focus stranded on «Поиск»). Now `Repository.home()` keeps a part's previous content when
  it fails, and Home reloads on every return to the foreground (`repeatOnLifecycle(STARTED)`,
  skipping the first start). It once also kept rows that came back *empty* — which brought back the
  last wishlist item after its removal (R4). Since 2026-12-06 only a failure keeps the old row; the
  sleeping-network case is a failure because `continueWatching` throws when its `/watching` checks
  failed and left nothing. Fresh/hot rows still treat empty as failed. Guarded by `R4_*`/`R6_*` tests.
- **kino.pub can answer with an HTML page** (2026-11-08: nginx "404 Not Found" on the overnight token
  refresh; the title card printed the raw kotlinx "Unexpected JSON token… <html>" error and never
  retried). `KinopubApi.exec` now turns any HTML body into «kino.watch не отвечает (HTTP n)», and the
  title card retries by itself (5 s → 1 min, only while STARTED) with a focused «Повторить».
- **Never `runCatching` inside a loop tied to a composition**: it swallows `CancellationException`,
  so leaving Home kept `Sport.run()` spinning ("The coroutine scope left the composition" per
  channel). Use `Sport.attempt`, which rethrows cancellation.
- Sport frames older than 15 min are not shown (logo instead), and a failed grab drops the frame.
- Search hides kino.pub type `3D` items (owner: no 3D on the TV) — `Repository.search`.
- **Eurosport guide**: kino.pub carries the European feed, whose times match iptvx `eurosport1-pl`/
  `eurosport2-pl`. iptvx's Russian `eurosport1`/`eurosport2` list the same shows **shifted by a
  whole hour** (and with gaps), so they only lend Russian titles: `Sport.withTitlesFrom` finds the
  shift that lines up the most starts (self-calibrating across DST) and falls back to the Polish
  title. Verified against live frames 2026-10-19. `EpgCache.version` forces a re-download when
  the stored ids change.
- **The guide itself is sometimes wrong**, not our mapping. Checked 2026-10-25 against live frames: all
  Match/Okko Футбол/Чемпионат rows matched. Okko Прайм (`okko-sport-2`, display name «Окко.Прайм Спорт»)
  was simulcasting Okko Спорт's figure skating while the guide said football. Eurosport 1 showed show
  jumping during the listed snooker final, probably filler after the match. Don't remap a channel
  on one mismatch.
- **Snapshot decoding**: software decoder preferred (`isSoftwareOnly`), so frames never touch the
  HW decoder. Android's TS `MediaExtractor` doesn't see the video of **interlaced** streams
  (Eurosport 2 is 1080i — it reported 1 track, audio): `Sport.videoPes` demuxes the H.264 PES
  itself as a fallback. `decode …: in= out=` log lines explain a "no frame".
- **Gradle**: Homebrew's `gradle` is 9.x and can't run `wrapper` in this project (AGP 8 uses an
  API removed in Gradle 9.6). Always `./gradlew` (8.14.3).
- **JDK**: use `openjdk@21` (keg-only). Don't add `jvmToolchain(17)` — no JDK 17 installed.
- `tv-material` chips are experimental → opt-in in `app/build.gradle.kts`.
- `watching/marktime` stores time but **does not change status** (stays -1): "in progress" =
  `time > 0 && status != 1` everywhere.
- Writes from `onCleared` must not use `viewModelScope` (cancelled) — use `AppContainer.appScope`.
- **Long-press opens dialogs while OK is still held**: `ActionMenu` swallows OK until a fresh
  key-down, or the release clicks the first item. Keep that guard.
- **Back inside the tracks panel never reached `BackHandler`** — with a card focused it only
  cleared focus, and the next D-pad keys landed on whatever card got focus again (a test once
  started the previous episode that way). `TracksPanel` catches `Key.Back` in
  `onPreviewKeyEvent` (picker → episode row, else → OSD).
- **Root focus after the panel closes**: `requestFocus()` on the player root "succeeds" while a
  panel card is still focused during the fade-out; the card then vanished with focus and the
  remote went dead. The root retries until its own `onFocusChanged` says it holds focus.
- **OSD auto-hide checks `playWhenReady`, not `isPlaying`**: a stream still buffering at the 4 s mark
  kept the OSD up for good, and with it the skip button (shown only with no overlay).
- **Every playback screen must set `view.keepScreenOn`** (`PlayerScreen` and `TrailerScreen`). Live
  channels play in `TrailerScreen`, which lacked it, and the Google TV screensaver came up over a
  live match after the idle timeout.
- **`PlayerView` must be non-focusable** (`FOCUS_BLOCK_DESCENDANTS`) — it ate D-pad keys.
- `BasicTextField` swallows the D-pad — Search moves focus out on ↓ manually.
- An off-screen chip in a `LazyRow` isn't composed and can't take focus: rows scroll to the
  selected chip first. Chip rows need `contentPadding`, or the focus zoom is clipped.
- **Never change the structure of the element that just took focus**: swapping the composable
  (`if (sel) Button else OutlinedButton`), moving a `focusRequester` onto it, or switching its border
  between none and an outline all dropped focus (season chips jumped to «Смотреть» or into the episode
  list once focus started selecting the season). Season chips: one `OutlinedButton` each, own
  `FocusRequester` attached always, only `colors` change with the selection.
- NavHost transitions are disabled: a SurfaceView can't fade (the player used to blink on Back).
- Quality labels go by **width** (3840×1920 is 4K).
- `items/fresh` vs `items/new` disagree between docs and clients — `fresh()` tries both.
- HDR marking in `files[]` is UNVERIFIED; we only prefer `codec == "h265"` at equal height.
- Client creds are the Kodi plugin's public ones (`xbmc`); if revoked, ask support@kino.pub.
- **Google TV integration dead ends** (verified 2026-10-17): Watch Next rows are accepted but not
  shown (allow-listed partners only); the Engage SDK says `isServiceAvailable=false` for a sideloaded
  app; there are no home-screen widgets. `system/WatchNext.kt` stays (harmless);
  `system/WakeService.kt` (auto-open on power-on) exists but the owner declined it — inert unless
  enabled in Accessibility settings.
- **Emulator clock drifts when booted from a snapshot** (it came up 3 days behind): every HTTPS call
  to IMDb then fails with `SSLHandshakeException: Chain validation failed` (no IMDb plot, no rating).
  Cold-boot it (`emulator -avd kino_tv -no-snapshot-load`); `adb root`/`date` are refused.
- **Rating writes are real.** Testing `RateDialog` without a device key stops at the pairing step
  (safe); with a key, OK changes the owner's IMDb rating — re-send the same value or ask first.
- **The emulator and TV use the owner's real kino.pub account.** Never drive "mark watched" /
  "remove" flows blind with adb — screenshot before every OK (a blind sequence once marked a whole
  season watched).
- Splash: the Android TV image doesn't draw the system splash icon, so the branded splash is
  Compose (`ui/SplashOverlay.kt`) until `AppContainer.uiReady`, max 5 s. Brand sources in
  `docs/brand/`, prompts in `docs/brand-prompts.md`.

- **Self-update signing**: the TV only accepts APKs signed with `~/.android/debug.keystore` of the
  owner's Mac (SHA-256 pinned in `scripts/release.sh`). Never release from another machine or
  regenerate that keystore; uninstalling to recover loses the kino.pub login. Don't commit it
  (the repo is public).
- **Testing self-update on the emulator**: test with *debug* builds only (old: code N with
  `-PupdateUrl=http://10.0.2.2:8765/latest.json`; new: code N+1, served with `python3 -m
  http.server`; debug builds allow cleartext via `app/src/debug/AndroidManifest.xml`). Leaving a
  non-debuggable release with a higher `versionCode` on the emulator blocks every later dev install
  (`VERSION_DOWNGRADE`, `-d` only works over a debuggable install) — reinstall the normal debug
  build with `adb install -r -d` afterwards. The updater stamps `shared_prefs/updater.xml`; on a
  debug build `run-as dev.dt.kinopub rm shared_prefs/updater.xml` forces a fresh check.
- **kino.pub moved to kino.watch** (2026-11-07): `api.service-kp.com` stopped answering (connect
  timeouts from TV and Mac; Home showed only its cache, recommendations built empty). The API now
  lives at `https://kino.watch/api/v1/`, OAuth at `https://kino.watch/api/oauth2/…` (`KinopubApi`).
- **Emulator kino.pub login can die** (2026-11-07: every call "Not authorized", Home showed only
  `home.json`). Recommendations then build empty and are not cached; re-login needs the owner to
  confirm a device code. Two sessions sharing the AVD also overwrite each other's installs — agree
  who holds it first.
- **Every emulator re-login costs one of the owner's 5 kino.pub device slots** (2026-12-10: a
  quick-boot snapshot older than the last login came back logged out; the re-login filled 5/5).
  After a login, save it at once: `adb emu avd snapshot save default_boot`. To fix the clock, cold
  boot only if the snapshot is fresh enough to keep the login; never let a crash cost another code.

- **Self-update cache is keyed by versionCode**: two debug builds came out byte-for-byte the same
  size, and a size-only "already downloaded" check reinstalled the previous APK. Seen once on the
  emulator: the «неизвестные приложения» grant was back to "not allowed" after the first
  self-update (later updates kept it); the button handles it by reopening that screen.

- **The screensaver stops with the TV and comes back by itself**: when the TV goes off (CEC) the
  dongle sleeps and the dream ends; with the TV on and no input for `system screen_off_timeout`
  it starts again (seen 2026-11-15: `mWakefulness=Dreaming` with ArtDream). The dongle then sleeps (and
  turns the TV off over CEC) at `secure sleep_timeout`, counted from the last key press too — so the
  paintings play for sleep − screensaver. Owner's TV since 2026-11-15 (his choice): screensaver after
  5 min (`system screen_off_timeout` 300000), sleep after 65 min (`secure sleep_timeout` 3900000) →
  about an hour of paintings. Was 10 / 20 min, which left only 10 min of paintings.
- **Screensaver on Google TV** (works on the owner's Chromecast, Android 14, verified 2026-11-15; Ambient
  mode there is `com.google.android.apps.tv.dreamx/.service.Backdrop`): the settings UI lists only Ambient mode; a third-party dream is picked
  with `settings put secure screensaver_components …`. On the emulator the device simply slept at the
  idle timeout until `screensaver_activate_on_sleep=1` was set too (`tv.sh screensaver` does both).
  `cmd dreams start-dreaming` needs root; to test, set `global stay_on_while_plugged_in 0` and
  `system screen_off_timeout 15000`, wait, then restore both (emulator defaults: 1 and 2147483647).
- **Wikimedia rate limits**: many parallel API calls from one IP get HTTP 429 ("too many requests");
  batch titles (50 per `action=query`) and pause. Image downloads by the TV (one per minute) are fine.
- **QR codes in tests**: ZXing's own finder misses some clean, valid codes (7 of 910) — decode with `PURE_BARCODE`; for
  screenshots use zxing-cpp (`uv run --with zxing-cpp`), which reads them all.
- **Catalog merges**: `art-catalog.py merge` skips repeated ids only — the same picture can come back
  under a new id (Kramskoi spelled two ways); look for repeated `commons`/`url` before merging. Tate serves
  real JPEGs as `application/octet-stream`; the checker sniffs the bytes, and Android decodes them fine.

- **Paintings over YouTube** (2026-12-18): no screensaver (ours or Google's) ever starts while YouTube
  plays — it keeps the screen on; hence the overlay (`ArtOverlay`). Other apps' remote presses are
  invisible without an AccessibilityService (key filtering would put denopub in the path of every
  press — not worth it), so idleness is inferred from YouTube's media session; browsing YouTube's menus
  while music plays for the whole timeout can bring the paintings up (one press closes them).
  `getActiveSessions` throws without notification-listener access — granted over adb only, and an
  uninstall drops it (`scripts/tv.sh youtube` again). A key closing the overlay must close on key-**up**,
  or the up half reaches YouTube.
- **adb "No route to host" while ping works** (2026-12-18): the running adb server had lost macOS
  local-network access; `adb kill-server && adb start-server` from the shell fixed it.
- **adb connect fails, log says `CERTIFICATE_UNKNOWN`** (2026-12-21; log: `$TMPDIR/adb.<uid>.log`): the TV
  no longer accepts this Mac's key; pair again (`scripts/tv.sh pair <ip:port> <code>`).
- **YouTube stops after each video under the paintings** (2026-12-21): YouTube's own Autoplay setting was
  off. Turn it on in YouTube → Settings → Autoplay; denopub sends YouTube no commands.

## Movies service moved: den.tanaev.su → tanaev.dev (2026-12-12)
`den.tanaev.su` answers 301 to `tanaev.dev`. OkHttp follows a 301 on a POST as a **GET**, so
`POST /api/rate` became `GET /api/rate` → the rate dialog said «Не получилось: Not found», and
«Убрать из рекомендаций» (POST …/dismiss) failed the same way; GETs (recommendations) kept working.
`ImdbRater.BASE` now points at `https://tanaev.dev/movies`. If the service moves again, change BASE —
never rely on a redirect for a POST.

- **kino.pub is now kino.watch** (2026-12-12): `kino.pub` no longer resolves; UI copy says kino.watch,
  code identifiers (`dev.dt.kinopub`, `KinopubApi`, log tags) keep the old name. The API backend is
  flaky (≈ half the calls 502 that evening) and every host — `kino.watch/api`, `api.service-kp.com`,
  `api.srvkp.com`, `kpapp.link/api` — fails in the same moments, so switching hosts doesn't help;
  the outage breaker and R6 cached rows are the answer. Details: `docs/kinopub-api.md` §1.

## Positions lost during kino.watch outages (2026-12-13)
kino.watch answers 502 / times out to `watching/marktime` for minutes at a time. The client's three
attempts (1 s, 3 s) all failed, the position was simply dropped, and the next resume read kino.watch's
stale time («Фуриоса», 2–3 minutes lost). Worse, Continue's R6 fallback kept the *cached* card when
`/watching` failed, so even a local overlay inside `resumeEntry` would not have helped. Fix: progress
is local-first (`data/Positions.kt`, see architecture.md → "Local positions + marktime outbox"); every
failed send stays in the outbox and is re-sent on start / Home load / the next success. Check:
logcat `marktime: queued` then `marktime: flushed`. Also: `items/<id>` carries no `updated`, so only
`/watching` can tell that another device moved on — the title card trusts the local record until a
Continue load (or flush) sees kino.watch is newer and drops it.

## The TV keyboard is English only unless the field asks for more (2026-12-26)

The Chromecast's locale is en-US, so Gboard offered no Russian. `KeyboardOptions(hintLocales = LocaleList("ru-RU,en-US"))` makes it
open in Russian with 🌐 for English, without touching the TV's settings (Android 14, checked on the TV). The first locale opens first.

## Voice from the Chromecast remote: hold-to-talk only (2026-12-26)

An app that opens the microphone (`SpeechRecognizer` or `AudioRecord`) gets the remote's sound through `AtvRemote.AudioBridgeX`, which lost
8–34 % of it (`VoiceOverBle: … dropped audio samples`). Holding 🎤 in a focused text field uses the remote's push-to-talk session and Gboard types
the text: 0 dropped in the check. So take voice through a text field with `hintLocales` ru-RU.
