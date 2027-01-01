# Natapub

denopub for the owner's Samsung TV: a Tizen web app that ports the Android TV app's Continue rows,
wishlist, search, title card and player, with the same look. Progress is local-first (localStorage, `src/data/positions.ts`) with kino.watch as its backup (owner, 2026-12-13); watched status and the wishlist stay on kino.watch.

**The interface is in English** (owner's call; denopub's is Russian). Every UI string, English
plurals (`plural(n, 'episode')` → "1 episode" / "4 episodes") and duration formats live in one
module, [`src/ui/strings.ts`](src/ui/strings.ts) — adjust copy there. kino.pub content stays as the
API gives it, except titles: kino.pub sends "Русское / English", and `displayTitle(raw)`
(`src/format.ts`) shows the part with Latin letters (Russian-only titles stay Russian; the other
part is `otherTitle`). Cards, hero, title card, Similar, player, episodes and the tracks panel all
go through it.

`status: phase 1, installed on the TV` · `TypeScript · Preact · hls.js · Vite` ·
`runs on: Samsung UE43RU7402UXXH (2019, Tizen 5.0, Chromium 63, armv7), side-loaded`

TV setup (developer mode, Tizen CLI, the no-Samsung-account certificate) is in
[`../README.md`](../README.md). Behaviour spec = the root `docs/architecture.md` (formerly "Mental model" in `CLAUDE.md`).

## Architecture

```
src/
  main.tsx            boot: error hooks, zoom-to-fit, Tizen key registration, render <App/>
  log.ts              console + POST to the Mac's log sink (tizen/tools/logsink.py, :8765)
  platform.ts         key codes, exit, screensaver off, Tizen info (all try/catch for desktop)
  keys.ts             one global key dispatcher (handler stack), Press (OK click / long-press), Hold (← → repeat)
  format.ts           plural(), formatMinutes(), splitTitle(), clock()
  api/http.ts         XHR + throttle: ≤ 4 calls at once, background lane shares 2, 429 → 3/6/12 s cooldown + retry
  api/kinopub.ts      kino.watch API v1 + OAuth device flow, tokens in localStorage, single-flight refresh
  api/models.ts       response types (Models.kt)
  data/prefs.ts       LocalPrefs: TrackChoice, kids flags, startedAt/playedAt, wishlist seen, Home cache
  data/repo.ts        Repository.kt: home(), continueWatching(), resumeEntry, wishlist, user actions
  player/controller.ts PlayerController.kt on hls.js: file choice, tracks, TrackChoice, progress writes
  ui/App.tsx          screen stack (Home → title card → player); hidden screens stay mounted, take no keys
  ui/Auth.tsx         device-code login
  ui/Home.tsx         hero + Continue rows, wishlist, new films / serials, popular; long-press menus
  ui/Details.tsx      title card
  ui/Player.tsx       overlays (quick jump, OSD, fine mode, tracks panel)
  ui/common.tsx       cards, rows (lazy FixedRow, measured ChipRow), ActionMenu, toast, vertical scroll
  ui/app.css          tokens and shapes from Theme.kt / Cards.kt
  art/painting.ts     catalog entry, English caption fields (Russian dates → "c. 1305", "17th century BC")
  art/catalog.ts      Art.kt: bundled public/paintings.json, daily GitHub refresh, persisted shuffled deck
  art/qr.ts           PaintingQr.kt: the painting's page as a QR code (`qrcode-generator`)
  art/weather.ts      Weather.kt: Open-Meteo, Sensor.Community AQI, ipwho.is, localStorage cache
  art/ArtShow.tsx     ArtShow.kt: slides, caption layout, Ken Burns / pan, weather band, frame timing
  dev/fixture.ts      desktop-only fake kino.pub (never in the TV build)
  preview.ts          home bar row (Smart Hub Preview): builds the tiles, sends them to the service, parses deep links
  md5.ts              MD5 for Wikimedia upload paths (direct thumbnail URLs for the Paintings tile)
public/service/preview.js  the package's web service: keeps the tiles, calls webapis.preview.setPreviewData, exits
scripts/paintings.mjs   builds public/paintings.json (git-ignored) from the Android asset; fails on Cyrillic
public/               config.xml, icon.png (own icon, drawn by scripts/make-icon.py), hls.min.js (the spike's exact 1.5.20 build)
scripts/check-dist.mjs  fails the build on syntax/APIs/CSS newer than Chrome 63
```

- **Sizes are Android dp.** `#app` is laid out at 960×540 — Android TV's dp canvas — and
  CSS-`zoom`ed to the window (×2 on the TV's 1920×1080). So every number in the CSS/TSX is the
  number in the Kotlin code (160 dp continue cards, 150 dp posters, 48 dp side inset, 24 sp
  headlines). `zoom`, not `transform: scale`, so text stays sharp.
- **Focus is ours.** No DOM focus: each screen keeps "row + column" state and draws class `f`
  (3 dp accent border + 1.05/1.06 zoom, transform only). ↑ ↓ on Home pick the card nearest to the
  focused card's centre in the next row, like Compose's 2D focus search. Rows are translated with
  transforms, never native scrolling; long rows render only the cards near the visible window.
- **Keys.** One `document` listener → the newest active handler (a dialog swallows everything).
  OK clicks on release; held ≥ 600 ms it is a long-press. A menu opened by a long-press gets the
  release but its own `Press` never saw the press, so nothing runs (Android's held-OK guard).
  ← → holds repeat from timers (the TV never sent auto-repeat).
- **Playback**: hls.js (classic script, `window.Hls`). kino.pub's hls4 manifest lists every
  quality and every voiceover; the level matching the chosen file is pinned (no ABR), voiceovers
  are `hls.audioTrack`, subtitles `hls.subtitleTrack` (in-manifest WebVTT; hls.js loads the
  track, but `<Subtitles>` in `Player.tsx` draws the active cues itself, 20 px, normal line spacing, above
  the OSD when it is open — Chromium 63's own drawing kept its 27 px line step at smaller sizes and
  honoured cue line positions, so lines sat far apart, one in the letterbox). Voiceover labels come from kino.pub `audios[]`, matched by the "NN." prefix of the
  rendition name.
- **Buffering** (`player/buffering.ts`, 2026-11-22: short freezes when kino.pub lags): ahead =
  max(30 s, 8 × 100 MB / bitrate), at most 120 s — about 80–120 s at our H.264 ≤ 1080p bitrates (was
  30–60 s at 40 MB); back buffer 10 s (it shares the TV's MSE quota). Fragment loads give up after 8 s
  without a first byte or 40 s in all (hls.js default 120 s) and retry 6 / 8 times. Log: `buffer: stall
  at … ahead … net …`, `buffer: stall resumed after N ms`, `buffer: slow main fragment N ms`; a
  `bufferFullError` in `hls error` lines means the quota was hit (hls.js then halves the target).

## Dev loop

```bash
cd tizen/natapub
npm install
npm run dev                # http://localhost:5173 — real kino.pub via the Vite proxy (/kw → kino.watch)
                           # http://localhost:5173/?fixture — fake data, in-memory writes, a public test stream
                           # add &idle=10 — paintings after 10 s idle (dev only; the TV always waits 3 min)
                           # add &story — a sample English story on every painting (layout check)
                           # add &wxworst — the widest weather band (−14°, 100 %, mm, gusts, AQI 288, a place)
                           # add &stay — keep the paintings when the tab is hidden (screenshot tools hide it)
npm run build              # typecheck + build + Chrome 63 check → dist/
```

Keys on the desktop: arrows, Enter (hold for long-press), Escape/Backspace = Back, Space =
play/pause. In fixture mode `window.fixtureWrites` lists every write the app made.

## Deploy

```bash
python3 tizen/tools/logsink.py /tmp/tv.log &   # optional: see the TV's log lines
tizen/natapub/deploy.sh [tv-ip]                # build → package → sign (profile denopub) → install → launch
```

Package id `natapubTV1`, app id `natapubTV1.Natapub`. Updates must be signed with the same author
certificate. A fresh install has no token: the TV shows a device code (also logged as
`auth: device code …`) to enter at kino.watch/device. After login the app names the device
"Natapub (Samsung TV)" in the kino.pub cabinet and asks for hls4.

## What is ported

- Login (device code; refreshes single-flight; a rejected refresh returns to the login screen).
- Throttled API client (`KinopubApi.throttled`), HTML error pages → "kino.watch is not responding (HTTP n)".
- Home: compact hero over a full-screen backdrop of the focused Continue title (`Backdrop`: 300 ms
  dwell, the new `<img>` fades in once loaded, steep CSS `linear-gradient` scrim, plain `--bg` from 65 % down, no
  blur), Continue Series / Movies / Kids with the same candidates, resume rule and
  recency (`startedAt` / `playedAt` in localStorage), kids rule and background classification,
  Wishlist = the account's bookmark folder **"watch"** (Natapub runs on its own kino.pub account,
  owner 2026-11-21), else "Wishlist"/"Хочу посмотреть", else a new "Wishlist"; every page is read
  (kino.pub pages bookmarks by 20). Wishlist with "NEW" (seen after 1.5 s of focus), New movies / series, Popular. Cached Home
  first; a failing or empty part keeps its old content. Back → first card, Back again within
  2.5 s exits. Focus stays on the card you left; Home reloads on every return and on
  `visibilitychange`.
- **Other bookmark folders** (Nata 2026-12-11: "AV", her kid's list, must stay apart from "watch"):
  every kino.pub folder except the wishlist gets its own Home row right after Wishlist, titled with the
  folder name, in kino.pub's order; empty folders and spare wishlist-named ones (an old "Wishlist"
  holding only «Маска») are skipped (`repo.otherLists`, log `lists: …`).
  Long-press a card → «Remove from «AV»» (`repo.removeFromFolder`, repeats like the wishlist).
- **List picker** (Nata 2026-12-11, like the site's dropdown): with more than one kino.pub folder the
  title card's wishlist button reads «In «watch», «AV» ✓» / «Add to list…» and OK opens a menu of every
  folder (wishlist first) with ✓ / +; OK toggles that folder (`repo.listsFor`, `repo.setInList`). Home
  long-press menus have «Lists…» opening the same picker. One folder only → the old wishlist toggle.
- **"Similar to recent"** row (Home, after Wishlist; Android's «Похоже на недавнее», Nata 2026-12-11 —
  she has no IMDb ratings, so the other recommendation rows don't apply): kino.pub `items/similar` for
  the last 4 distinct titles in history, films only, IMDb ≥ 6.5, 12 per seed interleaved by rank;
  caption «like X» names the seed. Drops the seeds, history (2 pages) and unfinished films — no
  per-title `/watching` check like Android's. `repo.similarRecent`; log `similar: seeds … -> N`.
- **"Last 2 years' best"** row (Home, last, under Popular — Nata 2026-12-11; batches/↻ like Android,
  owner 2026-12-12): **years** January–April the last two full years plus this one, from May last year
  and this one (`repo.goodYears`). **Pool** = every film of those years with IMDb ≥ 7 and ≥ 1000 votes
  (or unknown), best first, no cap (`repo.goodRecent`): `items?type=movie&year=A-B&conditions[]=imdb_rating>=7&sort=views-`
  (condition UNVERIFIED, filtered again on the TV), all pages up to 40. Drops films removed with
  "Remove from list" (`prefs.goodHidden`, localStorage, for good) and anything in history (2 pages),
  unfinished films or local stamps (no per-film `/watching`, as in similarRecent). Loaded apart from
  `home()` by `repo.refreshGoodPool()` (at most every 6 h, failure keeps the old pool, patched into the
  cached Home). The row shows 20 at a time (`goodBatch`, Android's rec-row count) and ends with a ↻
  `MoreCard` (next batch, wraps, focus to its first card). Long-press: "Remove from list" / "Back to
  list" — the card stays with REMOVED until the next load or ↻. Muted hint under the title. Log:
  `good recent: A-B pages P, read N, kept K (watched/started W, hidden H), top …`.
- Continue keeps the cached entry of a title whose `/watching` check failed when others loaded
  (R6 partial failure; log `continue: kept N previous entries for failed checks`).
- **kino.pub outage breaker** (`api/http.ts`, port of Android's `DownBreaker`): 3 "down" answers in
  a row (5xx, HTML, timeout) → no calls for 60 s (doubling to 5 min); calls fail at once with "kino.watch
  is not responding"; any answer resets. Log `kinopub: down …` / `kinopub: back`.
- Long-press menus on Home (Continue and poster cards), writing to kino.pub.
- Search (`src/ui/Search.tsx`, Android `ui/search`): the Search button top-right of Home (↑ from
  the first row, ↓/Back returns to the cards). A plain `<input>`; DOM focus opens the Tizen
  on-screen keyboard. ↓, OK or the IME's Done (65376) leave the field for the results, Cancel
  (65385) closes the keyboard and stays on the field; OK on the field reopens it. All / Movies /
  Series chips; 5-column grid of poster cards; kino.pub type `3D` hidden. OK opens the title card;
  Back returns with the query and focus kept (the screen stays mounted under it). While the field
  has DOM focus, `keys.ts` passes typing keys (Backspace, ← →) to the input instead of the screens.
- Title card: poster, facts, genres, voiceovers (`ui/audio.ts`, those of the part / episode Play would
  start; the full list is in the plot dialog), Russian plot (OK → full text), play/resume, wishlist,
  Started watching / Watching ✓, watched; seasons (long-press = whole season) and episodes
  (long-press = toggle watched) — episodes are a **row of 16:9 stills** (180 dp, ~4½ on screen,
  scrolling one card at a time as ← → reach the edge; ✓ watched, progress line, «NEXT» on the
  resume episode, which gets focus on ↓; a new season starts the row over). Android keeps a
  vertical text list (Nata 2026-12-01: only a couple of rows fit under the header). Season chips
  "Season N · 5/10" (✓ when done), ← → across them switch the row (Den 2026-12-08); while focus is
  in seasons / episodes / Similar the poster and plot fold into one title line. Similar from
  kino.pub `items/similar`; self-retry when kino.pub is down.
- Player: file = highest `h` ≤ remembered max (HEVC preferred at equal height); quick jump with the
  growing step table and the signed distance; OK pause sign fading to a corner badge; ↓ OSD with
  scrub (step grows with hold, commits 0.9 s after release or on OK) and stats; ↓ tracks panel
  (voiceover, subtitles, quality). **Serials** (2026-12-08): ↓ → seek bar + "‹ Previous · ❚❚ Pause ·
  Next ›" (`ControlsRow`, focus on Next, stays up after prev/next, hides 4 s after the last key while
  playing; ↑ → the scrub OSD); ↓ again → the panel with every episode as 176 dp tiles (current one
  "Now" and focused, ✓ on watched, opened with the previous one at the left edge) above the track
  rows; ↑ from the episodes → the button row. Media ⏮ / ⏭ = previous / next episode;
  ↑ fine mode (0.5 → 1 → 2 → 5 s steps, sticky, ↓/Back resume). TrackChoice per title (and as the
  default), re-applied on every episode. Progress saved every 30 s, on pause, on exit and when the
  app is hidden (`visibilitychange`: pause + save) — locally first (`data/positions.ts`, localStorage
  `natapub.positions`: one record per video + the title's metadata for offline Continue cards), then
  sent to kino.watch through an outbox (`repo.sendPosition` / `flushOutbox`, serialized, latest per
  video; re-sent on start, Home load and after any 2xx; dropped if kino.watch's `updated` is newer).
  Resume reads the local record first (`repo.item`, `resumeFor`, Continue); kino.watch fills gaps or
  wins when it changed later. Logs `marktime: queued …` / `marktime: flushed …`;
  watched at the end or when switching episodes in the last 5 % / last minute; auto-advance across
  seasons. TV screensaver off while the player is open.
- **Paintings screensaver** (Android `ArtShow` / `Art.kt` / `Weather.kt`, see the root `docs/screensaver.md`).
  A Tizen web app can't be the system screensaver, so it runs **inside Natapub**: after 3 minutes
  without a key press on any screen except the player and the login screen (`App.tsx`, `IDLE_MS`)
  an overlay covers the app; the screens stay mounted under it, so any key returns exactly where
  you were (same screen, same focused card). ← → previous/next painting, ↑ ↓ caption on/off, any
  other key wakes; the waking key is swallowed until its keyup (`keys.ts` `setOverlay`), also
  when the Search field had DOM focus. The TV's own screensaver is off while the paintings (or the
  player) are up and back on otherwise. App hidden / TV off → overlay closes, idle clock restarts.
  Timing: **40 s per painting** (`SLIDE_MS`, owner 2026-11-22; Android has 50 s since 2026-11-24; briefly 30 s), caption at 2 s,
  story at 4 s, clean for the last 4 s,
  2.5 s cross-fade, 4 dp progress bar, next image downloaded while the current one shows. Layout:
  caption heights measured in the DOM (against a 100 dp reference, so `zoom` cancels out), rooms
  left / right / above / below with the 85 % / 58 % rules and a random pick; panoramas pan; Ken
  Burns 8 % / 3 %. Weather band: clock, Now (+ ☔ rain chance, wind speed–gusts with arrow, 💧 humidity, US AQI from
  Sensor.Community within 3 km, trimmed mean, humidity-corrected, CAMS fallback; shown as «air OK · 64 · PM2.5 16»,
  words clean/OK/so-so/bad/very bad/hazardous, owner 2026-12-18), +3 h, +6 h,
  tomorrow morning (labelled with the weekday, "Sun morning") / afternoon / evening. Every cell shows the rain
  chance (☔ 40%) and, when ≥ 0.1, the amount in mm, stacked to the right of the temperature. The
  band must stay one 1080p row: `art: weather band <right edge> of 940 dp, slack N` is logged on
  every show; if it is too wide it drops the PM2.5 figure, then the mm (`tight1` / `tight2`). Home is **`HOME` in `src/art/weather.ts` = New Belgrade,
  Ledine / Block 44 (44.80, 20.38)** — the Samsung TV is not where the Chromecast is, so not
  Android's Palilula; rounded to ~1 km on purpose (public repo). Sensors within 3 km of it;
  ipwho.is (once a day) replaces it only when the IP is more than 30 km away. The caches are
  `natapub.weather.v2` / `.loc.v2` (v1 still held Palilula for a day after the move); the
  `weather:` line logs the coordinates used. New Belgrade has ~1 outdoor sensor within 3 km, so
  the AQI there usually comes from the CAMS model.
  **Screensaver button** on Home (Android «Картины»): right of Search in the top bar (↑ from the
  first row → Search, → → Screensaver), OK opens the paintings at once; any key but ← → ↑ ↓
  returns to Home with focus still on the button.
  Log lines `art:` (painting, image size, load / decode / first-frame ms, one frame-timing line per
  painting) and `weather:`.
  **QR code** of the painting's page, shown for the last 4 s only (same links, sizes and places as Android, see
  the root `docs/screensaver.md`); a canvas with one pixel per module, `image-rendering: pixelated`.
  **English only, never Russian** (owner 2026-11-21): titleEn, artistEn + artistLife, date,
  museumEn, and the story from the catalog's **`storyEn`** field (an English story for a child,
  200–900 characters, in every entry of `paintings.json`; an entry without it shows only the title
  block). The daily GitHub copy replaces the bundled one only if it has at least as many paintings
  **and** at least as many `storyEn` stories, and has `page` links, so a remote file older than the bundle never wins. The catalog's `date` / `artistLife` are
  Russian and are translated by `englishDate()`; any field that still holds Cyrillic is dropped,
  and `npm run build` fails if a date or life span would be lost that way.

## Home bar row (Smart Hub Preview)

With the Natapub tile focused on the Samsung home bar, a row shows above it: **Paintings**
(subtitle "Screensaver", a fixed picture — Nissky's «Над снегами» (1960, the orange plane) cut to 16:9,
`public/preview-paintings.jpg`, served from GitHub raw; see below), then the Continue
cards Series → Movies → Kids (Home's order; English `displayTitle`, caption "S1·E5 · next episode"
/ "36 min left", kino.pub's wide 16:9 still when there is one, else the 2:3 poster). At most 15
Continue cards (16 tiles were set and accepted on the TV; how many it *draws* is up to Smart Hub).

**Data flow** (simplest thing that works on Tizen 5 with the generic certificate):
1. Every Home load (cold start, return from the player, the TV waking) calls `publish()`
   (`src/preview.ts`). Unchanged tiles are not sent twice in one run; every app start sends once.
2. The tiles go as app-control data (`caller=ForegroundApp`, `tiles=<json>`) to the service
   `natapubTV1.preview` (`config.xml`: `tizen:service` + `use.preview = bg_service`). Only a
   service may call `webapis.preview.setPreviewData`.
3. The service writes them to `/opt/usr/home/owner/apps_rw/natapubTV1/data/preview-tiles.json`
   (the first folder of a candidate list that takes the write — `/opt/usr/apps/<pkg>/data` does
   not exist on this TV), calls `setPreviewData`, and exits after 1.5 s.
4. When the TV starts the service itself (install, boot, every so often — no app-control data),
   it re-sets the kept file. So the row is filled after a reboot without opening Natapub, from the
   last data Home saw. Test without the remote: `tizen run -p natapubTV1.preview -s <tv>:26101`
   → log `preview-svc: restored … / TV run: set N tiles`.

Samsung may ignore `setPreviewData` calls less than 10 min apart, so a send inside that window is
repeated once after it (the kept file covers a dropped call at the TV's next run anyway).

**Deep links**: OK on a tile starts or resumes Natapub with `operation/eden_resume` and
`PAYLOAD = {"values": "<action_data>"}` (`action_data` is a JSON string; parsed twice). Cold start
reads `getRequestedAppControl()` at boot (`initDeepLinks()`); a running app gets the `appcontrol`
event (`reload="disable"` in `config.xml`). `{"open":"art"}` → Home with the paintings over it (any
key other than ← → ↑ ↓ closes them onto Home). `{"play":{i,s,e,t}}` → stack `[Home, Player]`,
so Back from the player lands on Home. The tile's resume point can be old (watched on the
Chromecast since, or the TV replayed the kept file), so the app first asks kino.pub
(`repo.resumeFor`, `/watching?id=`, same rule as Continue, ≤ 4 s) and only falls back to the tile.

**Limits** (Samsung's public-preview page; the personal `bg_service` variant follows the same
format): `image_ratio` ∈ 16by9 / 4by3 / 1by1 / 2by3, thumbnails drawn 250 px high; no documented
maximum tile count, image size or https rule — we use https only (the Paintings picture from
`raw.githubusercontent.com/deetan/denopub/main/…`, so it changes only after a push to `main`;
kino.pub posters from its CDN). Logs: `preview:` (app) and `preview-svc:` (service, posted to the
same log sink).

## Not ported / differs from Android

- Out of scope: Sport row (and its live preview), Android's recommendation rows (the owner's movies service), IMDb (rating, English plot,
  trailers, "More like this" — IMDb answers 403 to the TV), kino.pub trailers, skip intro/credits,
  self-update (and so Android's «Проверить обновление» button: Natapub is installed by hand).
- Paintings: no CSS blur (far too slow here) — the backdrop is a 32×18 canvas copy of the painting
  stretched over the screen. The story's room is reserved from the first second (it fades in at
  4 s instead of expanding the caption, an animation of height). After ↑ ↓ the drift is re-aimed
  rather than continued on the same curve. Ken Burns turns itself off for the session after two
  paintings in a row with drift frame p95 > 50 ms, measured only while the page is visible. No custom User-Agent for Commons (a browser
  can't set one). Titles use a bundled Noto Serif (Android: the system serif).
- Device settings: only hls4 + SSL are requested; **HEVC / 4K / HDR stay off** because only H.264
  ≤ 1080p was proven through hls.js on this TV. Turning them on is a kino.pub device setting plus a
  playback test.
- "Left in the credits" uses the last 5 % / last minute only (no intro/credits databases).
- No scrub preview frame (Android dropped it too) and no audio-track / CC remote shortcuts.
- Title card episodes: a horizontal row of stills (Android: a vertical text list); ↓ from the seasons
  lands on the resume episode (Android lands on the nearest visible one).
- Tizen has no "Background" coroutine context: the background lane is an explicit flag.

## Gotchas

- The TV doesn't trust Let's Encrypt's newer ECDSA chain (YE1) that data.sensor.community
  serves (XHR "network error"); the sensor query falls back to plain http on the TV.
- Paintings: `public/paintings.json` is generated (git-ignored) — run `npm run dev`/`build`, not
  bare `vite`. The daily GitHub refresh is slimmed to the English fields (~230 KB) before it goes
  to localStorage; a quota error drops it rather than touching the token or the Home cache.
- Chromium 63 has no `img.decode()`: a new painting is put in the DOM at opacity 0 and the fade
  starts two frames later; drawing its backdrop canvas decodes the bitmap first (`decode N ms`).
- **Wishlist row was empty on the TV** (2026-11-21): not a client bug — the code matches Android's
  (`bookmarks` → folder named Wishlist / Хочу посмотреть / Посмотреть → `bookmarks/<id>?page=1`).
  The kino.pub account Natapub is logged into had no such folder (only "watch" and "AV"), so
  Natapub created an empty "Wishlist" on its first Home load (13:38, 2026-11-21). The row fills
  as titles are added there. `wishlist: folder <id> "<title>" count N; all folders: … -> returned M items`
  shows what the account holds.
- `webapis.appcommon.setScreenSaver` logs `tv screensaver on|off` on success, an error otherwise.
- **Frame times only count while the page is visible.** A hidden page gets `requestAnimationFrame`
  at ~1 Hz; those 1000 ms "frames" once turned Ken Burns off, although the owner saw fades and
  drift run smoothly on the TV. On the TV (visible) drift is avg ~20 ms, p95 ~36 ms.
- The idle clock counts key presses only. Video in the player never times out; the Search field's
  typing counts as presses.

- Chromium 63 traps are enforced by `scripts/check-dist.mjs` (see `../README.md` Gotchas): never
  use flex `gap`, `aspect-ratio`, `inset`, `?.`/`??` in output, `Array.flat`, `Object.fromEntries`…
- Natapub has its **own icon** (amber "N", `scripts/make-icon.py`): the first build reused denopub's
  and the owner took the tile for denopub and removed it. After a reinstall, adding the tile to the
  TV's home row is a manual step on the TV.
- The bundle must stay a classic IIFE script; `vite.config.ts` rewrites the module script tag.
- `localStorage` holds everything local; the Home cache is slimmed (posters/titles only) to fit.
- A start position at or past the end of the file makes the video end at once and auto-advance
  (seen only with the fixture's short test stream; kino.pub positions are always inside the file).
- The fixture puts a fake token in the dev browser's localStorage; a later non-fixture run just
  fails the refresh and shows the login screen.

### Home bar row — what we learned on the TV (2026-11-21)
- Only **one section** is shown; a second section ("Screensaver") was silently ignored.
- Wikimedia serves only **standard thumbnail widths** (…330, 500, 960, 1280…); a 640 px thumb returned
  HTTP 400 and the TV dropped that tile without any error. Even at 500 it never showed: the home bar's
  image loader sends **no User-Agent**, and Wikimedia answers that with 403. The tile now uses one
  picture kept in the repo (`public/preview-paintings.jpg`, 576×324 from the Russian Museum's site, ~55 KB, owner's choice) via GitHub raw,
  which answers 200 without a User-Agent (as does kino.pub's poster CDN).
- **Tiles need `position`.** Without it the TV used its own order (sent `P A B … Z` → shown
  `B … Z A P`); reordering what we send changed nothing. Now the section and every tile carry
  `position` 1..n (`positioned()` in `src/preview.ts`; Samsung: shown in ascending position order —
  found via litefin PR #545, which also notes that new tiles are applied only once the service exits).
  `preview-svc: order:` lists what was sent.
- `preview-svc: section "…": N tiles, first <url>` in the log shows exactly what the TV was given.
