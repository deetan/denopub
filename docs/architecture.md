# Architecture — denopub (Android)

How the Android app works, module by module. Moved from `CLAUDE.md` ("Mental model") on 2026-12-06.
Sport row: [sport.md](sport.md). Paintings screensaver + weather band + paintings over YouTube: [screensaver.md](screensaver.md).
Natapub (Samsung/Tizen port) follows the same behaviour; its own notes are in `tizen/natapub/README.md`.

- **Progress is local-first, kino.watch is its backup** (owner, 2026-12-13: «мы должны запоминать у
  себя позицию просмотра… а Киноватч это будет только бэкап»). **Watched status and the wishlist stay
  on kino.watch (formerly kino.pub)**, the source of truth for them. Besides positions the TV keeps
  what the API has no slot for (`LocalPrefs`): per-title `TrackChoice`, wishlist seen-set, kids/adult
  genre flags, and the recency stamps `startedAt` / `playedAt`.
- **Local positions + marktime outbox** (`data/Positions.kt` `PositionStore`, `filesDir/positions.json`,
  in memory with a synchronous write-through): one `LocalPosition` per video (item + part, or season +
  episode) with `sec`, `durationSec`, `atMs`, `pending`, `watched`; plus a `LocalTitle` (title, poster,
  type, episode list with durations) saved when a title is played, so its Continue card renders
  without kino.watch. **Read order**: the local record wins unless kino.watch changed that video
  later (`/watching` `updated` > `atMs` — another device); then the local record is dropped and
  kino.watch's time is used. `GET items/<id>` has no timestamps, so there local wins
  (`Repository.item` → title card, episode stills, player `resumeSec`). No local record → kino.watch
  fills the gap. Laid over: `/watching` before `resumeEntry` (`overlayWatching`), the item
  (`overlayItem`), cached/kept Continue cards (`overlayEntry`, in `cachedHome()` — covers R6's kept
  cards, the reported bug: «Фуриоса» kept its old card while `/watching` 502'd), and titles played here
  in the last 120 days are Continue candidates and, when kino.watch fails, cards of their own
  (`localContinue`, `localEntry` → same `resumeEntry` rule; R1 recency includes the newest local save).
  **Outbox**: `pending` records are the queue (latest per video by construction). `sendPosition` sends
  the record's current value under one `sendLock` (player and flush), success → acked; failure logs
  `marktime: queued <id> s<season>e<ep> t=<sec>`. `flushOutbox` (single-flight, oldest first) asks
  `/watching` first and drops a record kino.watch has a newer change for (kino.watch stamps our own
  marktime on receipt, so a sent record compares against its `ackMs`, not `atMs`; 2 min of clock slack;
  the check runs under `sendLock` on the record as it is now — a stale snapshot raced the player's
  own send on the first TV run and dropped live saves), else re-sends and logs
  `marktime: flushed …`; it runs at app start (`AppContainer`), on every Home load, and after any 2xx
  (`KinopubApi.onSuccess` → `flushSoon`, ≥ 15 s apart). The end-of-episode watched toggle goes the same
  way (`saveWatched`) and marks the episode watched locally, so Continue advances even if kino.watch
  didn't take it. Manual watched toggles, «Убрать из «Продолжить»» and history clears drop the local
  records. Back from the player: `HomeViewModel.refresh` moves the cards already on screen to the
  local positions at once (`withLocalPositions`; the reload can take a minute in an outage); a Google
  TV Watch Next deep link resumes from the cached card (`freshTarget`). Startup logs
  `positions: N records, M pending, K titles`. Tests: `PositionsTest`.
- **Home Continue = three rows**: Сериалы / Фильмы / Детям (`HomeData.continueSerials/Movies/Kids`).
  `Repository.continueWatching` builds candidates from: local `playedAt`/`startedAt` titles, then
  `/v1/history` (2 pages), subscribed serials (`watching/serials?subscribed=1`), unfinished movies
  (`watching/movies`), and **unsubscribed** serials (`subscribed=0`) with an
  episode left: touched in the last 120 days, or 2 years when a whole season is watched and the next one is
  unfinished (`newSeasonWaiting`: The Pitt, Foundation; not Wednesday 0/16, not Andor 25/25 — owner,
  2026-12-26). kino.watch lists some of those nowhere (The Pitt), so they also come from the archive
  below (`waitingSerials`). «Убрать из «Продолжить»» stamps `removedAt`: an unsubscribed serial stays off
  until it is watched again. `continue: dropped` lines say why, with watched n/m and the last date. **Every** candidate is checked with `/v1/watching?id=` (no caps — a cap once
  dropped Peppa) and turned into a resume point by `resumeEntry`: first unfinished episode at/after
  the last touched one; for titles started explicitly here (`explicit=true`) a card appears even
  with zero progress — the `startedAt` stamp never expires (a 30-day cut-off once dropped a film started
  with «Начал смотреть» and never played). Sort key `lastActivityMs` = max(history last_seen, startedAt, playedAt, newest episode `updated`
  from `/v1/watching`),
  newest first. **kino.pub history is unreliable for recency** (it never listed Peppa), hence the
  local stamps; `playedAt` is refreshed on every progress save and cleared only by
  "Убрать из «Продолжить»".
- **Marked watched → off the lists at once** (owner, 2026-12-26): `Repository.gone` hides the title from
  Continue, «Лучшее за 2 года» and the recommendations on the press, before kino.watch answers; a failed
  write brings it back. `setItemWatched` then patches what would resurrect it: `home.json` (R6), the
  «Лучшее» pool (6 h), `good-watch.json` ("untouched" for 3 days), `recs.json` (`Recommender.watched`, not
  `dismiss`, which tells the service «не моё»). Wishlist and folder rows keep it. Home moves focus to the
  neighbour first (`cardAfterRemoval`). Tests: `WatchedLeavesListTest`. Natapub: `gone` / `withoutGone` /
  `patchWatched` in `data/repo.ts`, plus `watched_here` in prefs.
- **Own copy of the history** (`data/Archive.kt`, owner 2026-12-26: if kino.watch disappears "вся история
  закончится"): whole `/v1/history`, per-episode `/watching`, folders, subscriptions, local positions and
  stamps in `filesDir/archive.json`; refreshed at most every 12 h with Home, 20 s after it, 150 `/watching` a run 1.5 s apart (429s), nothing
  dropped because kino.watch stopped returning it. Exported to the app's external folder;
  `scripts/history-backup.sh` merges it into a **private** repo (never this public one) and writes a
  readable `HISTORY.md`. Log: `archive: N titles, M views …`. Natapub has no export; it only scans the
  history weekly for waiting seasons (`scanSerials`).
- **Kids** = any genre starting with "мульт" or "детск" ("Семейный", "Аниме" deliberately excluded).
  Flags cached persistently; unknown titles classified in the background after Home renders.
- **Wishlist** = bookmark folder `Wishlist` (also matches "Хочу посмотреть"), auto-created.
  "New" = not yet focused for 1.5 s on the TV. Removal repeats until `get-item-folders` confirms
  (kino.pub can store duplicates); the row shows a duplicated bookmark once (`distinctBy id`).
  `wishlistFolder()` is behind a `Mutex` (Home loads the wishlist and the other folders in parallel;
  both must not create the folder).
- **Other bookmark folders** (ported from Natapub, 2026-12-12; Nata's kid's list «AV»): every folder
  except the wishlist and *spare wishlist-named* ones (another folder matching `WISHLIST_NAMES`, e.g.
  an old second "Wishlist") gets its own Home row right after the wishlist, in kino.pub's order,
  folder title as label, year-only caption (`HomeData.lists`, `Repository.otherLists`). Empty folders
  are skipped after loading (`BookmarkFolder.count` defaults to 0 when kino.pub omits it, so it is not
  trusted). One failed folder fails the whole part → the previous rows stay (R6); a clean empty load
  removes the row (R4). Long-press adds «Убрать из «X»» (`removeFromFolder`: repeat
  `remove-item` until `get-item-folders` confirms, log `lists: … still in folder` if not).
- **List picker** («Списки…» in every Home long-press menu; the title card's wishlist button when the
  account has more than one folder): every folder, wishlist first, «✓» / «+» per folder, OK toggles
  (`listsFor` / `setInList`). A spare wishlist-named folder is listed only while the title is in it.
  Toggling the wishlist folder goes through `setWishlisted` (R4 + its `wishlist:` log line). With a
  single folder the button stays the old «В вишлист» / «В вишлисте ✓» toggle.
- **Home reload** (`Repository.home()` → `homePart`): a row whose load **fails** keeps its previous
  content (R6, sleeping Chromecast); a row that loads fine but **empty** is shown empty (R4, removing
  the last wishlist/Continue item). `continueWatching` throws when its list is empty because
  `/watching` checks failed, so a dead network counts as a failure; when only **some** checks fail
  (kino.pub 502 to 37 of 38, 2026-12-12), each failed title keeps its entry from the cached Home
  (`keptForFailedChecks`, re-sorted by R1 activity; no previous entry → left out; log `continue: kept
  N previous entries for failed checks`). Fresh/hot rows are never really
  empty, so for them empty still means "didn't load". `HomeData.lists` / `goodRecent` have defaults
  so a `home.json` written by an older version still loads.
- **«Лучшее за 2 года»** (ported from Natapub; pool/batches/↻ owner 2026-12-12): the last Home row,
  under «Популярное». **Years** (`goodYears`): January–April the last two full years plus this one
  (Jan 2027 → 2025–2027), from May last year and this one. **Pool** = every film of those years from
  kino.pub `GET items?type=movie&year=A-B&conditions[]=imdb_rating>=7&sort=views-&perpage=50`
  (condition and sort UNVERIFIED), all pages up to a safety stop of 40, filtered again here
  (`goodRecentFilter`: films only, IMDb ≥ 7, ≥ 1000 votes or unknown, best first by rating then
  votes, **no cap**). If page 1 errors with `conditions[]` it asks without; a later page failing keeps
  what was read. Then drops films removed with «Убрать из списка» (`RepoPrefs.goodHidden`, local, for
  good) and anything watched or started on kino.pub: history (2 pages), unfinished films, local
  «Начал смотреть»/playback stamps, and one `/watching` per remaining film cached in
  `cacheDir/good-watch.json` (touched = for good, untouched re-checked after 3 days), 4 at a time.
  Log: `good recent: A-B pages P, read N, kept K (watched/started W, hidden H), top …`.
  **Loading**: not part of `home()` (40 pages would hold up every row). `HomeViewModel.refresh()`
  starts `Repository.refreshGoodPool()` alongside (background lane, at most every 6 h, a failed or
  empty load keeps the previous pool — R6); it patches `home.json` under the same lock `home()` saves
  with, and `home()` takes whatever pool is current. **Row**: `goodBatch` shows `RecsState.PER_ROW`
  (20, like the rec rows) at a time; a ↻ «Другие» card at the end (only when the pool is bigger than
  one batch) brings the next batch, wrapping to the start, and focus moves to its first card.
  Long-press = the item menu plus «Убрать из списка» / «Вернуть в список»: the card stays with
  «УБРАНО» until the next Home load or ↻ (a vanishing focused card strands the remote). A muted hint
  line under the title: «Просмотренные не показываются · долгое нажатие — убрать из списка».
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
  row's ↻ leaves the others unchanged. The card caption is the reason (person / «как X» / «ваша ★N»); «Новинки для вас» cards read year · IMDb rating · reason (`freshSubtitle` in `HomeScreen.kt`, spliced in at display so cached rows show it). Every Home start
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
- **Progress**: saved every 30 s, on pause, on exit (`onDispose`, `onCleared`) and when the app goes to
  the background (`ON_STOP` observer in `PlayerScreen`: pause + save — Home button / TV off, where
  neither of the others runs); a deliberate pause writes even at 1 s (other saves skip the first 5 s).
  Each save is written locally first, synchronously (`Repository.savePosition`), then sent through the
  outbox (above). All sends go out one at a time in order (`PlayerController.write` + `sendLock`) so a
  late marktime can't overtake the watched toggle;
  `toggle?status=1` at the end, then auto-advance (crossing seasons).
- **Player overlay levels** (rule: ↓ reveals the next level, ↑ hides the current one):
  NONE → ↑ FINE **mode** (pauses at once, no pause sign; top bar; ← → frame-step with EXACT seeks). ↓ / Back
  resume if it was playing when ↑ was pressed (`fineResume`). Sticky: only ↓, OK (play/pause — returns to plain watching, no bar) or
  Back leave it; the bar hides after 3 s idle (`fineBar`) and returns on the next ← →/↑ ·
  **Serials** (2+ episodes/parts; owner 2026-12-08: "при нажатии вниз … следующая серия,
  предыдущая серия … play и пауза"): NONE → ↓ CONTROLS = seek bar + a focused row «‹ Предыдущая ·
  ❚❚ Пауза / ▶ Играть · Следующая ›» (focus on next; ends hide their button; prev/next keep the row
  up, it hides 4 s after the last key while playing; Back → video). ↑ from the row → OSD (scrub, as
  below), ↓ from OSD → back to the row. ↓ from the row → TRACKS: top row «Серии» = **every episode**
  across seasons as 16:9 stills (176 dp; S·E · title; ✓ on watched, progress line on started,
  «Сейчас» on the current one), scrolled to and focused on the current one; then voiceover /
  subtitles / quality; ↑ from «Серии» → CONTROLS. Media ⏮ / ⏭ = previous / next episode.
  **Movies**: NONE → ↓ OSD (seek bar with white position marker + stats line, **no hint text**; ← → scrub
  shows just the bar + target time — no preview frame, owner's call — commits ~0.9 s after
  key-up or on OK) → ↓ TRACKS panel (voiceover / subtitles / quality); ↑ from the top row → OSD.
  CONTROLS and TRACKS own focus; the root's key handler, root-focus loop and auto-hide all treat
  both as "focus is inside" levels (`controlsHasFocus` / `panelHasFocus`, retry ticks). Switching episodes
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
  the plot block is focusable, OK opens the full text; **voiceovers** under the genres («Озвучка:
  Невафильм (дубляж, 5.1) · …», `AudioSummary.kt`, owner 2027-01-01) from `audios[]` of the part or
  episode «Смотреть» would start, same voiceover in several codecs = one entry, 2 lines (serials 1),
  the full list at the end of the plot dialog; action row (play/resume, wishlist,
  "Начал смотреть"/"Смотрю ✓", watched, IMDb rating). "Смотрю ✓" means **on the Continue row**
  (`Repository.isOnContinue`: subscribed, stamped here, in the row Home last loaded, or a film in
  progress), not "has watched episodes": a serial with season 1 watched and a new season out is not on
  the row, so the button must offer to add it (Sugar, 2026-12-22). **Movies**: trailer chips (kino.pub
  `items/trailer` + IMDb trailers/teasers via `data/api/ImdbClient.kt`, unofficial GraphQL
  `caching.graphql.imdb.com` — imdb.com HTML is behind an anti-bot wall) played in `TrailerScreen`.
  **Serials** (owner 2026-12-08: the episode list was nearly invisible): no trailer row; season chips
  «Сезон N · 5/10» (✓ when done; moving across them switches the list; entering the row lands on the
  selected season via `focusRestorer`); under them one row of 16:9 episode stills (`EpisodeStill`,
  180 dp ≈ 4½ on screen, kino.pub `thumbnail`; owner 2026-12-12 chose Natapub's stills over the old
  one-line rows): ✓ watched, thin progress line when started, «ДАЛЕЕ» on the one to resume,
  "N. title" and «просмотрена» / «осталось N мин» / length under it; no focus zoom (border). A season
  switch scrolls the row to one card before the resume episode and `focusRestorer` lands on it; the
  LazyRow brings the next card in one at a time at the edge. While focus is anywhere
  in seasons / episodes / poster rows, poster + plot fold into one title line (the action row stays,
  so ↑ from the chips has a target).
  Long-press: episode → toggle watched; season chip → toggle the whole season.
  **«Похожие»** (owner, 2026-11-07): IMDb's "More like this" (`ImdbClient.moreLikeThis`, GraphQL
  `moreLikeThisTitles`, 24, IMDb's order — the owner prefers it to kino.pub's), each found on kino.pub
  by `Recommender.kinopubFor` (same search + IMDb-id match and the same persistent `recs.json` map as
  the rows; titles kino.pub lacks are skipped; posters appear as they match). No IMDb id or nothing
  found → kino.pub `items/similar`. Log: `similar <imdb>: imdb N -> kino.pub M`. 110 dp posters; OK
  opens that title's card (Back returns). Movies: last block, the page scrolls (`verticalScroll`) to
  reach it. Serials: the last item of the episode `LazyColumn` (a lazy list can't sit in a scroll); the header folds while it has focus (see above).
- **«Оригинал и версии»** (title card, owner 2026-12-02: US Ghosts → the BBC original, Big Bang →
  Young Sheldon, The Office UK/US, Perfect Strangers' 30 remakes): IMDb `connections` filtered to
  remake_of / remade_as / version_of / spin_off(_from) / follows / followed_by (`ImdbClient.related`; a
  remake also gets its original's other versions, one more call), films/series only, found on kino.pub
  by `kinopubFor` (original title, then IMDb's English title). Caption = relation · year. Right above
  «Похожие» (serials: also folds the header while focused). Log: `related <imdb>: imdb N -> kino.pub M`.
- **IMDb rating** (`data/api/ImdbRater.kt`, `ui/common/RateDialog.kt`): the owner's own rating is
  read from public GraphQL (`title.userRating(userId: "ur0218725")`); writes go to his **movies
  service** (`~/Projects/movies`, `github.com/deetan/movies`, `POST tanaev.dev/movies/api/rate`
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
  else seek to the end (→ rating prompt). **Films** get «Завершить и оценить» instead (owner,
  2026-12-26; `filmEndMs` / `finishFilm`): up from the start of the known credits — or the last 3 % of the
  file when unknown — to the end; OK marks the film watched, takes it off the lists and opens the rating
  dialog (Back there closes the player). Not when a scene follows the credits. Natapub: "Finish watching",
  no rating (it has none). kino.pub voiceovers are audio tracks over the original
  video, so the databases' timeline matches (Silo S1E3: IntroDB outro end = file end to 0.5 s).
  Log line `skip tt…/s/e tidb=… idb=… -> …` explains every decision.
- **Home** is compact: 92 dp two-column header (title | episode · time left · progress), 160 dp
  cards with one-line captions → ~3.5 rows visible. Cached on disk (`filesDir/home.json`) and shown
  instantly; fresh data replaces it. Back: first to the first card, then a second Back within
  2.5 s exits. Focus returns to the card you left (`HomeViewModel.lastFocusKey`).
- **Home backdrop** (`HomeBackdrop`, owner 2026-12-12): the focused Continue title's art (the same
  `poster` URL the cards use) fills the whole screen behind Home — the hero has no image of its own.
  Steep vertical scrim (owner: much more aggressive): art 100 % only at the very top edge, ~45 % at
  15 %, ~25 % under the hero text and buttons, ~8 % at half height, plain `K.bg` from 65 % (the first
  row of cards). The hero's right column is capped to end before the top bar (`topBarLeft`), so a
  wide «Обновить до X.Y.Z» ellipsizes the episode line instead of covering it. Changes wait a 300 ms dwell and the new image's decode, then `Crossfade` (450 ms; no dark dip). Performance:
  one image (two only mid-fade), decoded at 960×540 under the scrim, no blur. It stays on the last
  Continue title while focus is in lower rows; no Continue rows → no backdrop. Natapub: `Backdrop`
  in `ui/Home.tsx` + `.home-bg` CSS gradients.
- **kino.pub rate limit** (`data/api/RateGate.kt`, in `KinopubApi.throttled`): ≤ 4 calls at once,
  background ones share 2; a 429 pauses everything and is retried up to 3 times. The owner's calls
  wait 3/6/12 s on their own 429s, 3 s at most for a background one; background calls wait 1 s longer
  and double while 429s go on. Log `kino.pub 429 on …`. Natapub: `send` in `src/api/http.ts`.
- **kino.pub outage breaker** (`data/api/DownBreaker.kt`, in `KinopubApi.throttled`; owner
  2026-12-12): after 3 "down" answers in a row (HTTP 5xx, an HTML page instead of JSON, a timeout) no
  request is sent for 60 s, doubling per failed probe up to 5 min; calls in the pause fail at once
  with «kino.watch не отвечает…» (foreground ones show it), so Home keeps its cached rows. Any other
  answer resets (429 keeps its own cooldown). Log `kinopub: down (N× HTTP 502), pausing 60s` /
  `kinopub: back`.
- **Self-update** (`system/Updater.kt`, `ui/home/UpdateButton.kt`, `scripts/release.sh`): GitHub
  Releases on public `deetan/denopub`; asset `denopub-<name>-<code>.apk`, newer = higher
  `versionCode` than `BuildConfig.VERSION_CODE`. Checked only from Home (start + each foreground),
  throttled to 3 h only while nothing is new (a waiting update is re-found on every start). **One
  button** (`UpdateButton`, leftmost in the top bar, left of «Поиск»; one `Surface` whatever the
  state, so focus never jumps when it changes form; ← goes back to the cards). Idle = round ⟳ (label
  «Проверить обновление» only when focused): OK → `Updater.checkNow()` ignores the throttle, spins
  while busy; none → toast «Обновлений нет · версия X»; error → «Не удалось проверить: …». Once an
  update is known (that check, the background check, or after a restart) the same button reads
  **«Обновить до X.Y.Z»** (always visible), then «Загрузка N %» / «Установка…»; faces and actions come
  from the pure `updateLabel`/`updateAction` (`UpdateLabelTest`). OK → "unknown apps" grant if missing →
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
- **Focus is the UI.** Every screen requests initial focus on its primary action; lazy rows compose
  late, so focus requests retry briefly.
