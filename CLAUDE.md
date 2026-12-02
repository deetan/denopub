# CLAUDE.md — denopub

## Response language

Reply in English by default, even when the user writes in Russian (Cyrillic ≈ 2× tokens).
Switch only when explicitly asked. App UI copy is Russian; code, comments, docs, commits are English.

## TL;DR + read order

Personal Android TV client for kino.pub ("denopub"), sideloaded on the owner's Chromecast with
Google TV. One user, remote-only, built for "resume what I'm watching in one click". Read in order:
1. **`HANDOFF.md`** — current state, open items, how to resume, owner's preferences.
2. `README.md` — what/why, architecture, setup, deploy over Wi-Fi.
3. `docs/kinopub-api.md` — the API, with UNVERIFIED markers. Trust it over memory.
4. Asked to make a copy for someone else ("сделай так же")? → **`REPLICATE.md`**.
5. Code: `data/Repository.kt` → `ui/home/HomeScreen.kt` → `ui/player/PlayerController.kt` →
   `ui/player/PlayerScreen.kt` → `ui/details/DetailsScreen.kt`.
6. Samsung TV port (**Natapub**, Tizen web app in `tizen/`)? → **`tizen/README.md`** → `tizen/natapub/README.md`.

## Mental model

- **kino.pub is the source of truth** for progress, watched status and the wishlist. The TV
  keeps only what the API has no slot for (`LocalPrefs`): per-title `TrackChoice`, wishlist
  seen-set, kids/adult genre flags, and the recency stamps `startedAt` / `playedAt`.
- **Home Continue = three rows**: Сериалы / Фильмы / Детям (`HomeData.continueSerials/Movies/Kids`).
  `Repository.continueWatching` builds candidates from: local `playedAt`/`startedAt` titles, then
  `/v1/history` (2 pages), subscribed serials (`watching/serials?subscribed=1`), unfinished movies
  (`watching/movies`), and **unsubscribed** serials (`subscribed=0`) — those only with a half-watched
  episode touched in the last 120 days (Foundation, last seen 3 months back, had fallen off the row). **Every** candidate is checked with `/v1/watching?id=` (no caps — a cap once
  dropped Peppa) and turned into a resume point by `resumeEntry`: first unfinished episode at/after
  the last touched one; for titles started explicitly here (`explicit=true`) a card appears even
  with zero progress. Sort key `lastActivityMs` = max(history last_seen, startedAt, playedAt, newest episode `updated`
  from `/v1/watching`),
  newest first. **kino.pub history is unreliable for recency** (it never listed Peppa), hence the
  local stamps; `playedAt` is refreshed on every progress save and cleared only by
  "Убрать из «Продолжить»".
- **Kids** = any genre starting with "мульт" or "детск" ("Семейный", "Аниме" deliberately excluded).
  Flags cached persistently; unknown titles classified in the background after Home renders.
- **Sport row** (`data/Sport.kt`, `AppContainer.sport`): kino.pub `GET /v1/tv` channels in a fixed
  lineup — Eurosport 1/2 → Okko Спорт/Прайм/Футбол/Чемпионат → Матч ТВ/Премьер/Арена/Игра/Футбол 1-3
  (`lineup`: kino.pub `name` → XMLTV id; Матч Премьер is `nashfootball`). Under each: what's on now
  from the free iptvx.one XMLTV "lite" guide (`epg_lite.xml.gz`, ~15 MB gz / ~170 MB XML, streamed
  with XmlPullParser, only our channels for −6 h…+36 h kept in `filesDir/epg.json`, refreshed when
  >12 h old or <3 h ahead). Card picture = a still frame: newest HLS segment, first 700 KB (Range),
  first keyframe decoded by MediaExtractor+MediaCodec → `filesDir/snaps/<name>-<ts>.jpg` (name
  changes so Coil reloads). Frames refresh every 5 min, per channel only when stale, and only while
  Home is composed **and the app is STARTED** (`repeatOnLifecycle`) — never during playback or with
  the TV off (Home stays composed in the background; it used to keep fetching). OK plays the live
  stream in `TrailerScreen`. A round **↻** next to the «Спорт» title (`RefreshButton`, `Sport.refresh`)
  re-reads the channels, the guide (even if fresh) and every frame; it spins while `SportState.refreshing`. **Live preview** (`ui/home/LivePreview.kt`): the focused sport card
  plays its channel muted in a TextureView after a 0.7 s dwell; one shared ExoPlayer, audio track
  type disabled, stopped on blur / app stop; the still frame stays until `onRenderedFirstFrame`. `SportCard` (`ui/common/Cards.kt`): channel name on the frame, the
  programme title in full under the card (up to 3 lines) + "до HH:mm" — the owner wants the whole title.
- **Wishlist** = bookmark folder `Wishlist` (also matches "Хочу посмотреть"), auto-created.
  "New" = not yet focused for 1.5 s on the TV. Removal repeats until `get-item-folders` confirms
  (kino.pub can store duplicates).
- **Recommendations** (`data/Recommender.kt`, `data/api/MoviesRecs.kt`, `AppContainer.recs`): five
  Home rows after the wishlist — «Новинки для вас · Y-3–Y», «Похоже на недавнее», «Смотреть с
  ребёнком», «Вечер вдвоём», «Пересмотреть любимое». **Films only** (owner, 2026-11-07: no series in any row;
  a series may still be the reason, «как «Сёгун»»): the TV no longer reads the service's series list,
  and kino.pub `isSerial` items are dropped from every pool. Source = the owner's movies service
  `GET /movies/api/recommendations` (scored from his IMDb ratings, with reasons; keyless, `x-imdb-user`),
  bucketed by IMDb genres/year (kids: Family/Animation, or Adventure+Fantasy without Action — Life of Pi
  yes, Spider-Man no — never Horror/Thriller/Crime/War; couple: Romance or Comedy, no Animation/Family/
  Horror/Documentary/War); "similar" = kino.pub
  `items/similar` of the last 4 history titles; rewatch = his 9–10★ "like" seeds, **films only** (owner: nobody rewatches Game of Thrones / The
  Office), ≥ 5 years old, not rated on IMDb in the last 3 years (`/api/recent` dates) and not in recent
  kino.pub history. IMDb → kino.pub by
  `items/search` on the English title + matching `imdb` id, cached forever (misses retried after 7 days). Searches run 2 at a time with 4/8/12 s
  back-off on kino.pub's 429 "Rate limit exceeded" (5 parallel got 101 × 429 on the first build); a
  build with failed lookups rebuilds after 1 h instead of 12.
  Titles watched/started on kino.pub (`/watching` any status 1 or time > 0, plus history) are dropped.
  Pools (≤ 200; the service keeps 1000 movies + 400 series; the TV reads the 1000 movies) rebuilt ≤ every 12 h in `appScope`, cached in `filesDir/recs.json`; the screen shows a
  weighted shuffle of 20 per row (new daily). **Every row ends with a «↻ Другие» card** (`MoreCard`, no ↻ by the title; OK refreshes and focus jumps to the row's first card; `Recommender.refreshRow` →
  `RecsState.refreshed`): what's on screen there joins that row's `seen` set and the next pick comes
  from the rest, until the pool runs dry (then `seen` resets); also rebuilds if > 3 h old. A title
  belongs to the first row whose pool has it (`owner` map), so rows never repeat each other and one
  row's ↻ leaves the others unchanged. The card caption is the reason (person / «как X» / «ваша ★N»). Every Home start
  also asks the service for its `computedAt` (`limit=1`); if it moved since the rows were built
  (the service recomputes 2 min after a rating, after a sync that changed ratings, and nightly), the
  TV rebuilds. A service snapshot older than 7 days triggers `POST /api/recommendations/compute`. Long-press a rec card → «Убрать из рекомендаций» (or «Вернуть»): hidden locally
  (`RecsCache.dismissed`; the card stays with an «УБРАНО» badge until the next shuffle, so focus never
  vanishes) and `POST|DELETE /api/recommendations/tt…/dismiss` — the service excludes it, trusts its seed
  title/people/genres less and recomputes. `recs:` log lines explain it.
- **Every user action writes to kino.pub**: watched = `watching/toggle?status=1|0` (episode,
  season, all seasons); "Начал смотреть" = `togglewatchlist` (serials) / `marktime` + local stamp
  (movies — kino.pub ignores a 1-second marktime, so the local stamp is what makes it show);
  "Убрать из «Продолжить»" = `history/clear-for-item` + unsubscribe + clear local stamps.
- **Playback** (`PlayerController`, an AndroidViewModel owning ExoPlayer for a session that spans
  episodes): file = highest `h` ≤ `TrackChoice.maxHeight` (HEVC preferred at equal height), URL
  hls4 → hls → http, player pinned to the chosen quality (`setForceHighestSupportedBitrate`).
  **Buffering** (`ui/player/Buffering.kt`, owner 2026-11-22: short freezes on kino.pub lag): up to
  3 min ahead capped at 256 MB (stock was 50 s / ~130 MB ≈ 25–30 s of pinned 4K; `largeHeap` in the
  manifest — ExoPlayer's buffer is Java heap), 10 s re-buffer after a stall (stock 5 s), segments over
  `AppContainer.media` (8 s connect/read timeout — the API client's 30 s let a stalled read drain the
  buffer) with 8 retries. Trailers/live use the same source factory, stock buffer. `buffer:` log lines:
  stall (position, ahead, net), resume time, load errors, segment loads > 4 s.
  **Voiceovers**: hls4 repeats every voice once per quality (GROUP-ID audio2160/1080/720/480), so
  ExoPlayer has one audio *TrackGroup per voiceover* with a copy per quality — an option is a
  group; overrides select the whole group; kino.pub `audios[]` metadata is matched by the "NN."
  prefix of the rendition NAME. Subtitles: sideloaded `SubtitleConfiguration`s, ordered
  remembered → RU → EN → rest. Picks are saved per title and re-applied on every episode.
- **Progress**: `marktime` every 30 s, on pause and on exit (via `AppContainer.appScope`); a deliberate
  pause writes even at 1 s (other saves skip the first 5 s). All progress writes go out one at a time
  in order (`PlayerController.write`, a Mutex) so a late marktime can't overtake the watched toggle;
  `toggle?status=1` at the end, then auto-advance (crossing seasons).
- **Player overlay levels** (rule: ↓ reveals the next level, ↑ hides the current one):
  NONE → ↑ FINE **mode** (pauses at once, no pause sign; top bar; ← → frame-step with EXACT seeks). ↓ / Back
  resume if it was playing when ↑ was pressed (`fineResume`). Sticky: only ↓, OK (play/pause — returns to plain watching, no bar) or
  Back leave it; the bar hides after 3 s idle (`fineBar`) and returns on the next ← →/↑ ·
  NONE → ↓ OSD (seek bar with white position marker + stats line, **no hint text**; ← → scrub
  shows just the bar + target time — no preview frame, owner's call — commits ~0.9 s after
  key-up or on OK) → ↓ TRACKS panel: top row «Серии» = previous + next episode as 16:9 stills
  (S·E · title · progress line; first episode → only next, last → only previous), focused on
  the next one; then voiceover / subtitles / quality; ↑ from the top row → OSD. **Long-press an
  episode card** → that row becomes «Все серии» (every episode across seasons, current focused;
  OK plays, Back returns) — same held-OK guard as `ActionMenu`. Switching episodes
  (`PlayerController.playEpisode`, also media ⏭) saves the left episode's time and does **not**
  mark it watched; the target resumes from this session's `savedSec` or kino.pub's unfinished
  time. Only playing to the end marks watched — or leaving it in its credits (`inCredits`: known credits
  segment, else last 5 % / last minute; owner 2026-11-14: switched from the credits, Continue went back). Focus must land in the panel at once: `TracksPanel` retries `requestFocus`
  until `hasFocus()` (it used to "succeed" while the panel was still expanding and cost an extra
  press). Panel open/close is ONE `expandVertically`/`shrinkVertically` — no outer
  `animateContentSize`, which lagged and made the bar "fall" after the panel vanished.
  NONE → ← → = **quick jump**: seeks at once and shows a thin seek bar at the bottom with
  the signed distance this burst moved above it («−12 с», «+1 мин 30 с»; owner asked for it 2026-11-07,
  replacing the earlier "no text at all"). Step grows by step count within a burst (presses < 1.5 s
  apart, or a hold throttled to one step per 220 ms), kept gentle, max 3 min: 2 s ×3 → 5 s ×3 →
  10 s ×4 → 30 s ×4 → 1 min ×4 → 2 min ×4 → 3 min (`jumpStepMs`). Media ⏪/⏩ do the same.
  OK = pause/resume only: a big ❚❚ over a dimmed picture fades after 1.2 s into a small
  top-right badge. Pauses caused by frame stepping show **no** pause sign (it's a still frame
  you're studying) — tracked by `userPaused`; pause state comes from `playWhenReady`, not
  `isPlaying` (buffering after a seek isn't "playing"). OSD scrub steps grow with hold time
  10 s → 30 s → 1 min → 2 min → 5 min; fine 0.5 → 1 → 2 → 5 s. Overlays slide/fade
  (`AnimatedVisibility`). Back: panel → OSD, scrub → cancel, else exit.
- **Title card** (`DetailsScreen`): poster, facts, Russian plot (kino.pub) + English plot (IMDb) —
  the plot block is focusable, OK opens the full text; action row (play/resume, wishlist,
  "Начал смотреть"/"Смотрю ✓", watched); trailer chips (kino.pub `items/trailer` + IMDb trailers/
  teasers via `data/api/ImdbClient.kt`, unofficial GraphQL `caching.graphql.imdb.com` — imdb.com
  HTML is behind an anti-bot wall) played in `TrailerScreen`; season chips and episode rows.
  Long-press: episode → toggle watched; season chip → toggle the whole season.
  **«Похожие»** (owner, 2026-11-07): IMDb's "More like this" (`ImdbClient.moreLikeThis`, GraphQL
  `moreLikeThisTitles`, 24, IMDb's order — the owner prefers it to kino.pub's), each found on kino.pub
  by `Recommender.kinopubFor` (same search + IMDb-id match and the same persistent `recs.json` map as
  the rows; titles kino.pub lacks are skipped; posters appear as they match). No IMDb id or nothing
  found → kino.pub `items/similar`. Log: `similar <imdb>: imdb N -> kino.pub M`. 110 dp posters; OK
  opens that title's card (Back returns). Movies: last block, the page scrolls (`verticalScroll`) to
  reach it. Serials: the last item of the episode `LazyColumn` (a lazy list can't sit in a scroll); while it has focus the header, actions and trailers fold away (the list's height under them was too small and cut the row off).
- **«Оригинал и версии»** (title card, owner 2026-12-02: US Ghosts → the BBC original, Big Bang →
  Young Sheldon, The Office UK/US, Perfect Strangers' 30 remakes): IMDb `connections` filtered to
  remake_of / remade_as / version_of / spin_off(_from) / follows / followed_by (`ImdbClient.related`; a
  remake also gets its original's other versions, one more call), films/series only, found on kino.pub
  by `kinopubFor` (original title, then IMDb's English title). Caption = relation · year. Right above
  «Похожие» (serials: also folds the header while focused). Log: `related <imdb>: imdb N -> kino.pub M`.
- **IMDb rating** (`data/api/ImdbRater.kt`, `ui/common/RateDialog.kt`): the owner's own rating is
  read from public GraphQL (`title.userRating(userId: "ur0218725")`); writes go to his **movies
  service** (`~/Projects/movies`, `github.com/deetan/movies`, `POST den.tanaev.su/movies/api/rate`
  with `x-imdb-user` + `x-rate-key`). That server keeps the IMDb session cookie encrypted — never
  copy cookies to the TV. The TV's device key (DataStore `local` → `imdb_rate_key`) comes from
  claiming a pairing code (`/api/rating/claim`, code from the site's *Ratings & sync → Add another
  device*, 8 chars, 10 min); a `DEVICE` error wipes it and asks again. `PlayerController.offerRating`
  prompts at STATE_ENDED or on Back in the last 10 % of a **movie** (no next part), once per title
  (`imdb_rate_asked`), only if unrated. Title card button «Оценить на IMDb» / «Моя оценка ★ N».
  **Marking watched always offers it** (owner, 2026-11-07/08; if rated before, the dialog shows that ★,
  Back keeps it): Home menus («Отметить просмотренным» / «…весь сериал…», `watchedThenRate`) and the
  title card (any watched write that leaves the whole title watched — `rateIfDone`, checked on the
  re-read item). Episode marks that don't finish the title don't ask. **Recommendation long-press
  menu** has «Оценить на IMDb» / «Моя оценка IMDb ★ N» (rec rows include films he saw elsewhere and
  never rated); the menu opens at once and the line fills in when IMDb answers (`recMenu(known)`).
- **Skip intro / credits** (`data/api/SkipSegments.kt`, `PlayerController.loadSegments/skip`,
  button in `PlayerScreen`): per episode, TheIntroDB + IntroDB by IMDb id (`Item.imdb` is the
  series id; movies only when single-part). Merge: both present → must overlap (else dropped);
  intro = earlier start, later end if the ends are ≤ 20 s apart else the earlier; credits = earlier start/earlier end. Dropped if it doesn't fit
  our file (openings in the first third, credits in the last 30 % and ≤ 8 min). Button only for
  openings ≥ 20 s / credits ≥ 15 s, visible 8 s (credits 10 s) with no overlay open; while visible
  OK = skip, otherwise OK pauses as always. Credits skip: post-credits scene (credits end > 30 s
  before the file end) → seek past the credits; next episode exists → `onEnded()` (watched + next);
  else seek to the end (→ rating prompt). kino.pub voiceovers are audio tracks over the original
  video, so the databases' timeline matches (Silo S1E3: IntroDB outro end = file end to 0.5 s).
  Log line `skip tt…/s/e tidb=… idb=… -> …` explains every decision.
- **Home** is compact: 92 dp two-column header (title | episode · time left · progress), 160 dp
  cards with one-line captions → ~3.5 rows visible. Cached on disk (`filesDir/home.json`) and shown
  instantly; fresh data replaces it. Back: first to the first card, then a second Back within
  2.5 s exits. Focus returns to the card you left (`HomeViewModel.lastFocusKey`).
- **Self-update** (`system/Updater.kt`, `ui/home/UpdateButton.kt`, `scripts/release.sh`): GitHub
  Releases on public `deetan/denopub`; asset `denopub-<name>-<code>.apk`, newer = higher
  `versionCode` than `BuildConfig.VERSION_CODE`. Checked only from Home (start + each foreground),
  throttled to 3 h only while nothing is new. Round ↑ left of «Поиск» (full label only when
  focused — a long label covered the hero's episode info). OK → "unknown apps" grant if missing →
  download to `cacheDir/update/denopub-<code>.apk` → `PackageInstaller` session with
  `USER_ACTION_NOT_REQUIRED` + the `UPDATE_PACKAGES_WITHOUT_USER_ACTION` permission = no dialog
  (without that permission the dialog shows every time; `InstallResultReceiver` still starts it
  if the system asks) → `UpdatedReceiver` only logs `update: now …` on `MY_PACKAGE_REPLACED` (a
  relaunch from there is blocked as a background activity start — tested; the TV lands on the
  launcher). Feed URL =
  `BuildConfig.UPDATE_URL`, overridable with `-PupdateUrl=…` for a local test.
- **Series mark**: `PosterCard(serial = true)` puts a quiet «сериал» tag (black 55 %, labelSmall)
  bottom-left on the poster — wishlist, new/popular rows, search. Films carry none (owner asked for a
  subtle mark, 2026-11-07).
- **Paintings screensaver** (`data/Art.kt`, `ui/art/ArtShow.kt`, `system/ArtDream.kt`, owner 2026-11-15:
  "so the child gets used to the classics"): a `DreamService` in this APK (Compose hosted by hand: the
  dream is its own Lifecycle/SavedState/ViewModelStore owner) and the same `ArtShow` in `ArtActivity`
  (Home «Картины»). Catalog = `assets/art/paintings.json` (RU+EN titles, date, artist + life dates,
  museum, Russian story for a child, `commons` file name or direct `url`, `w`/`h`), refreshed daily
  from GitHub `main` into `filesDir/art.json` (used only if it has ≥ as many entries as the bundled
  one); dealt from a persisted shuffled deck (no repeats until all shown). Images: Commons
  `Special:FilePath?width=` 1280 (portrait) / 1920 / 3840 (panorama) with a descriptive User-Agent;
  copyrighted 20th-century works by direct URL (owner accepted that) — never store images in the
  repo. One painting = 50 s on Android (owner 2026-11-24; Natapub 40 s; was 40 s, briefly 30 s): 2 s
  clean → title block → story at 4 s → clean for the last 4 s; a 4 dp white bar along the bottom fills
  until the switch (restarts on ← →); the next painting is dealt and pre-loaded into Coil's cache so the
  switch lands on time; 2.5 s cross-fade. **Text never covers the painting if it can help it** (owner
  2026-11-15): small caption (title 26 sp, story 15 sp), its height **measured** with a `TextMeasurer`
  (`captionHeight`; an estimate from the length once cut a story off on the TV); the painting shrinks into
  the room left of/right of the caption (330 dp column), or above/below it (full-width band). Any room
  keeping the painting within 85 % of the best one is a candidate, picked at random per painting (owner
  2026-11-15: not always the same arrangement); only if every room leaves < 58 % of its full width does
  the caption go over it on a scrim. Panoramas pan above or below a band. ↑ ↓ hide the caption and the
  painting grows back to full size. Ken Burns 8 % at full size, 3 % beside a caption.
  Layout uses the **bitmap's** aspect, catalog `w`/`h` only pick the download size. Keys: ← → prev/next,
  ↑ ↓ caption, anything else wakes. `art:` log lines name each painting / failed image (skipped).
  Enable on a device: `scripts/tv.sh screensaver`. Maintain: `scripts/art-catalog.py`.
- **Weather band on the paintings** (`data/Weather.kt`, `TopBar` in `ArtShow.kt`, owner 2026-11-15): a
  58 dp band across the top, **one row** (the painting and caption are laid out below it): clock (city under
  it when away), «Сейчас» + wind and humidity («💨 8–14 м/с ↖  💧72%»: speed–gusts, arrow = where it blows
  to) + air («● AQI 87 · PM2.5 15», US AQI 0–500 as IQAir shows it — the owner asked for that index; the
  dot's colour is the level, the word was dropped for room), then +3/+6 h | «пн утро» 09:00 / день 14:00 /
  вечер 19:00 | the next days after tomorrow («вт ☔0%» over «☀ 6/1°» — no plus sign, a minus stays; Open-Meteo `daily`, up to
  `Weather.DAYS` = 4; owner 2026-11-22: "ещё 3–4 дня, в одну строку, поплотнее" — a second line was
  rejected). Cells: emoji icon (WMO code for rain/snow/storm/fog, else cloud cover; snow = ❄️, and text-default symbols need U+FE0F or they draw as a white blob), temperature, whole mm
  if ≥ 1; chance of rain always, on the label line («15:00 ☔40%», owner 2026-11-21). The row is exactly
  one 1080p width: the days sit in `FitRow`, which shows only the days that fit (tested 2026-11-22 with forced
  values: today's +11° rain → 3; dry summer +24…28° → 3; two-digit ± with 100 % and 12–14 mm in every
  cell → 2) — never let a cell run off the edge (it overflowed twice). Open-Meteo forecast + air-quality
  API (keyless). Air = **PM2.5 of outdoor Sensor.Community sensors within 3 km, figure-skating style** (≥ 3 needed; lowest and highest dropped, the rest averaged — one near Palilula reads ~170 while neighbours read 5–12), humidity-corrected (κ-Köhler, `Weather.humidityCorrected`, RH from Open-Meteo — cheap sensors read 1.5–3× high in fog), converted to US AQI (EPA 2024 breakpoints, `Weather.usAqi`); fewer sensors → the CAMS model (hourly), refreshed ≤ every 15 min, cached in
  `filesDir/weather.json`. Location: Belgrade, Palilula (44.82, 20.49 — rounded on purpose, public repo);
  ipwho.is once a day — used only if > 30 km from home (owner: "Палилула дефолт, а дальше по ип"); then the
  city name shows at the end of the band. Log: `weather:` lines.
- **Focus is the UI.** Every screen requests initial focus on its primary action; lazy rows compose
  late, so focus requests retry briefly.

## How to develop here

- Build: `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:assembleRelease`. The **release**
  build (R8, signed with the debug key, ~5 MB) is what runs on the TV; debug Compose is far slower.
  Debug and release share the key, so they install over each other and keep the login.
- Release to the TV (self-update): `scripts/release.sh` — **outward-facing (public GitHub release); ask
  the owner first.** `--dry-run` builds and checks the signature without publishing.
- Deploy: `scripts/tv.sh deploy` (mDNS rediscovers the wireless-debugging port). Check
  `adb -s <tv> shell dumpsys audio | grep -c state:started` is 0 first — an install kills playback.
- Logs: `adb -s <tv> logcat -s denopub` (`continue:` lines explain the Continue rows;
  `bookmarks/remove-item` responses; HLS audio dump). Release is not debuggable — no `run-as`.
- Emulator: AVD `kino_tv` (android-34 android-tv arm64, 1920×1080), logged in to the owner's
  account. `adb shell input text` can't type Cyrillic. No tests yet.
- Add an endpoint: DTO in `data/api/Models.kt` (nullable/defaulted fields; Json ignores unknown
  keys) → method in `KinopubApi` → use from `Repository`. Update `docs/kinopub-api.md` if you
  verified something marked UNVERIFIED.

## Conventions

- Manual DI via `AppContainer`; no Hilt. Hand-written OkHttp client; no Retrofit.
- Design tokens in `ui/theme/Theme.kt` (`object K`); don't hardcode colors in screens.
- Russian counts via `plural(n, one, few, many)` (`ui/common/Cards.kt`) — "4 серии", not "4 серий".
- Russian UI strings inline (single-user app).
- App name **denopub**; package/applicationId stay `dev.dt.kinopub` (changing it = second app, lost login).

## Gotchas & known issues

- **kino.pub 429 "Rate limit exceeded" after the TV wakes** (2026-11-14): the foreground reload fired
  ~60 `/watching` checks + kids `items/{id}` + a stale recommendations rebuild at once, and the owner's
  next OK failed. Every call now goes through `KinopubApi.throttled`: ≤ 4 at once, calls inside
  `KinopubApi.Background` (Continue checks, `classifyKids`, `Recommender.build`) share only 2 of them,
  and a 429 sets a shared cooldown (3/6/12 s) and is retried. Log: `kino.pub 429 on …`.

- **A sleeping Chromecast has no network.** An install/launch while it slept made every Home call
  fail, Home saved that empty result over `home.json`, and after wake-up only the Sport row was
  left (focus stranded on «Поиск»). Now `Repository.home()` keeps a part's previous content when
  it fails *or comes back empty*, and Home reloads on every return to the foreground
  (`repeatOnLifecycle(STARTED)`, skipping the first start).
- **kino.pub can answer with an HTML page** (2026-11-08: nginx "404 Not Found" on the overnight token
  refresh; the title card printed the raw kotlinx "Unexpected JSON token… <html>" error and never
  retried). `KinopubApi.exec` now turns any HTML body into «kino.pub не отвечает (HTTP n)», and the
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
- **Catalog merges**: `art-catalog.py merge` skips repeated ids only — the same picture can come back
  under a new id (Kramskoi spelled two ways); look for repeated `commons`/`url` before merging. Tate serves
  real JPEGs as `application/octet-stream`; the checker sniffs the bytes, and Android decodes them fine.

## What NOT to touch

- `gradle/wrapper/*` except via a deliberate wrapper upgrade.

## Secrets & data

- No secrets in the repo. OAuth tokens live only on the TV (DataStore `auth`).
- `local.properties`, `.tv-address` are gitignored and machine-local.

## Roadmap

1. Wishlist ingest: Telegram bot (phone → screenshot → vision model identifies the title →
   kino.pub search → `bookmarks/add` to `Wishlist`).
2. "Next episode in 10 s" card, skip-intro, voice search.
3. Recommendations from new releases + watch history.
4. Trim diagnostic logging once stable (see HANDOFF open items).

## Git / backup rule

Commit after every meaningful change, with docs updated in the same commit, and push to
`origin` = `github.com/deetan/denopub` (public since 2026-10-25, `main`; renamed from `kinopub-android-tv` 2026-10-25 — the old URL redirects). The local checkout stays at `~/Projects/kinopub-android-tv`.

**Everything goes into `main`** (owner, 2026-11-22). Finished work — a session worktree branch, a PR from
a contributor's fork (Nata, `billecart`) — is merged to `main` without asking (rebase merge keeps the
author) and pushed; then fast-forward the main folder (`git -C ~/Projects/kinopub-android-tv merge
--ff-only origin/main`). No finished work left on side branches. `main` is checked out in the main folder,
so a worktree works on a temp branch from `origin/main` and pushes with `git push origin HEAD:main`.
Without write access to `deetan/denopub` (a fork), open a PR instead. Publishing a release
(`scripts/release.sh`) stays a separate, ask-first step.
