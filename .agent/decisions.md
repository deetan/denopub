# Decisions — denopub (kinopub-android-tv)

Append-only, newest last. Each entry: the owner's words (verbatim, any language), the decision, why.
Read "Hard rules" and "Decided against" before proposing anything. Format: see the kit:decide skill.
Harvested 2026-12-06 from `HANDOFF.md`, the old `CLAUDE.md` (now `docs/`), `git log` and the owner's
messages in past session transcripts (cited as "session transcript, <date>"). Newer entries win over
older ones; superseded ones say so.

## Hard rules — regressions the owner already reported; never let them come back

Each of these was fixed once and then broke again or was reported twice. Before changing Home,
Continue, the wishlist or the Natapub home bar, re-read this list and run the checks in `CLAUDE.md`
→ "Regression guards".

- **R1 — Continue: the last watched title is first in its row** (Peppa Pig in «Детям»).
  Owner, 2026-10-17: "А почему она так сортирована? Давай последняя просмотренная будет в самом
  начале." — then, after a first fix: "свинка пеппа опять не первая". Rule: sort key
  `lastActivityMs` = max(history `last_seen`, local `startedAt`, local `playedAt`, newest episode
  `updated` from `/v1/watching`), newest first; starting playback stamps `playedAt` (kino.pub history
  is unreliable — it never listed Peppa). Fixes: 7672aee, 19445cb, 078c5ab, 2f6a7c8 (sources:
  session transcript 2026-10-17; HANDOFF "owner confirmed with Peppa Pig").
- **R2 — Continue: no candidate is dropped by a cap** (Peppa vanished from the row). Every candidate
  (local stamps, 2 history pages, subscribed serials, unfinished movies, recent half-watched
  unsubscribed serials) is checked with `/v1/watching`; locally started/played titles enter the
  candidate list first. Fix: 52a6626 ("a cap was dropping subscribed serials such as Peppa").
- **R3 — «Начал смотреть» always puts the title on Home Continue, even with zero progress**
  (two Spider-Man films). Owner, 2026-10-18: "Еще я добавил два фильма спайдермен в начал смотреть,
  и они не показываются мне на главной странице." Rule: `explicit = true` for titles in
  `startedAt`/`playedAt` → `resumeEntry` makes a card from the first unwatched part/episode; for
  movies the local stamp is what counts (kino.pub ignores a 1-second `marktime`). Fix: 59b82d2.
  Also owner, 2026-10-17: a title started last should appear "в самом начале, потому что я нажал
  самым последним". (Not to be confused with the 3D filter in search — a separate rule, see Log.)
- **R4 — A title removed from the wishlist stays removed** ("Brawn: The Impossible Formula 1 Story").
  Owner, 2026-10-18: "я вчера убирал из листа формула 1, она сейчас опять появилась." Rule:
  `Repository.setWishlisted(off)` repeats `bookmarks/remove-item` until `bookmarks/get-item-folders`
  no longer lists the Wishlist folder (kino.pub can store duplicates); every response is logged.
  Fix: 59b82d2. Status per HANDOFF: **not yet confirmed by the owner** on the TV.
- **R5 — Half-watched serials don't silently fall off Continue** (Foundation). Owner, 2026-10-24:
  "А я вроде бы основание смотрел, а в истории его нету)". Rule: unsubscribed serials with a
  half-watched episode touched in the last 120 days are candidates. Fix: 2f6a7c8.
- **R6 — Home never replaces good rows with a failed load** (refined 2026-12-06: *failed*, not *empty* —
  see Log) (a launch while the Chromecast
  slept left only the Sport row). Rule: `Repository.home()` keeps a part's previous content when it
  fails or comes back empty; Home reloads on every return to the foreground. Fix: e0867e3.
  (2026-12-06: "or comes back empty" dropped for Continue and the wishlist — a clean empty load is
  shown empty, a failed one keeps the row; see Log "Regression gaps fixed".)
- **R7 — Natapub home bar: the Paintings tile is first.** Owner, 2026-11-21: "Круто, но поставь в
  начало ))" — then "Пока последняя (((((". Rule: the section and every tile carry `position` 1..n
  (`positioned()` in `tizen/natapub/src/preview.ts`); reordering the sent list does nothing on
  Samsung. Fix: b8a4f27.
- **R8 — Screensaver weather band: one row, nothing runs off the edge.** Owner, 2026-11-22: "Нее в две
  строки неоч, сделай поплотнее, но в одну"; "Двухзначные числа температуры влезут?". Rule: days in
  `FitRow` (shows only the days that fit); test with forced two-digit values. It overflowed twice
  before (old CLAUDE.md). Fixes: 9f5b7a3, 8d5baec.
- **R9 — Testing on the owner's real account leaves no trace.** Owner, 2026-10-18 (session
  transcript): "можешь начинать просмотр чтобы проверять, всё хорошо. только отмотай после окончания
  тестирования туда же, куда и было до тестирования. запомни это правило". Rule: note the position
  before a test playback and seek back to it afterwards; never send OK/long-press through adb without
  a screenshot first (a blind sequence once marked a whole season watched — HANDOFF).

**Known gaps, 2026-12-06 (found during the rollout; code unchanged, owner to decide):** — all three
closed later on 2026-12-06, see Log "Regression gaps fixed, unit tests added".
- R2: `continueWatching(limit = 80)` still does `candidates.values.take(limit)`; since 2f6a7c8 added
  unsubscribed serials, the candidate count can exceed 80 and the tail is cut silently.
- R3: `startedAt` stamps older than 30 days are ignored, so a film started with «Начал смотреть» and
  never played (zero progress, no `playedAt`) drops off Continue after 30 days.
- R4 vs R6: `home()` treats an empty part as a failure and keeps the old one, so removing the last
  wishlist (or Continue) item brings the old row back until something else is in it.

## Decided against — do not re-raise
- 2026-12-06 — Any change that breaks hard rules R1–R9 above (Continue order/cap, «Начал смотреть», wishlist removal, Natapub tile order, weather row) — why: each came back once already — revisit when: never without the owner.
- 2026-10-17 — Auto-open denopub on TV power-on (`WakeService`) — why: owner "не, давай не будем включать при запуске" — revisit when: owner asks.
- 2026-10-17 — Launcher replacement / deeper launcher integration — why: owner chose "stay an app" (HANDOFF) — revisit when: owner asks.
- 2026-10-17 — Google TV Watch Next row, Engage SDK, home widgets — why: closed to sideloaded apps (verified) — revisit when: Google opens them.
- 2026-10-18 — Preview frame while scrubbing — why: owner's call — revisit when: owner asks.
- 2026-10-19 — 3D releases in search — why: owner: no 3D on the TV — revisit when: owner asks.
- 2026-11-07 — Series in recommendation rows — why: owner "убери из рекомендаций сериалы" (a series may be the reason) — revisit when: owner asks.
- 2026-11-07 — IMDb cookies on the TV — why: the movies service holds the session; TV has a device key only — revisit when: never.
- 2026-11-22 — Second line of days on the weather band — why: owner "в две строки неоч" — revisit when: owner asks.

## Log

### 2026-10-16 — Stack, identity, build
- Source: HANDOFF decision log.
- Decision: Kotlin + Compose for TV + Media3; device-code auth with the Kodi public client creds;
  wishlist = kino.pub bookmark folder `Wishlist`; app renamed **denopub**, applicationId stays
  `dev.dt.kinopub` (changing it = second app, lost login); the R8 release build is what runs on the TV.
- Why: one user, remote only, "resume what I'm watching in one click".

### 2026-10-17 — Kids row definition
- Source: old CLAUDE.md.
- Decision: kids = any genre starting with "мульт" or "детск"; "Семейный" and "Аниме" deliberately
  excluded. Continue = three rows Сериалы / Фильмы / Детям.

### 2026-10-17 — Screensaver declined (SUPERSEDED 2026-11-15)
- Owner: "не, скринсейвер не надо, пушь всё и закрывайся )"
- Superseded by the 2026-11-15 paintings screensaver below; HANDOFF's "A screensaver: offered and
  declined" is stale.

### 2026-10-18 — Every write goes to kino.pub; ask before side effects
- Source: HANDOFF "Owner's preferences".
- Decision: kino.pub is the source of truth for progress, watched and wishlist; ask before any action
  that changes the owner's kino.pub state outside what was asked; deploy each fix to the TV and check
  with a screenshot before calling it done. Functional over pretty: focus always lands somewhere
  sensible, one press per action.

### 2026-10-24 — IMDb ratings via the owner's movies service
- Source: HANDOFF decision log.
- Decision: rating prompt at the end of a movie (once per title, not if already rated) and from the
  title card; writes through the movies service, TV holds only a paired device key.

### 2026-11-07 — Quick jump shows the distance
- Owner: "сделай чтобы при нажатии вперед назад показывало на сколько секунд двигалось, И пусть один
  назад иди вперед начинается с 2 секунд"
- Decision: quick jump shows the signed burst distance; first steps 2 s (a6c9b46). Replaces the
  2026-10-24 "no label" version.

### 2026-11-07 — Recommendations: films only, subtle series mark, dismiss signal
- Owner: "и давай ещё помечай как-нибудь незаметно фильм или сериал, и убери из рекомендаций сериалы
  пожалуйста. фильмы по сериалам рекомендовать можно )"; "Давай ещё кнопку «убрать из списка» чтобы
  эти сигналы тоже в рекомендации были учтены)"; "сделай чтобы рекомендаций было побольше, и сделай
  чтобы у каждого блока была кнопка рефреш"
- Decision: films only in every row; quiet «сериал» tag on series posters; «Убрать из рекомендаций»
  sent to the movies service; every row ends with «↻ Другие»; 20 per row.

### 2026-11-07 — Similar titles on the title card
- Owner: "и давай на странице фильма или сериала пусть показываются похожие"
- Decision: «Похожие» = IMDb "More like this" mapped to kino.pub; kino.pub `items/similar` fallback.

### 2026-11-08 — Marking watched always offers an IMDb rating
- Source: old CLAUDE.md (owner, 2026-11-07/08). Decision: shows the current ★ if rated; Back keeps it.

### 2026-11-14 — Leaving an episode in its credits marks it watched
- Source: old CLAUDE.md ("switched from the credits, Continue went back"). Fix: ddc63f9.

### 2026-11-15 — Paintings screensaver (supersedes 2026-10-17)
- Source: old CLAUDE.md, owner: "so the child gets used to the classics"; transcript 2026-11-15:
  "сделай чтобы по возможности картина не закрывалась текстом, можно текст поменьше сделать".
- Decision: DreamService + Home «Картины»; text never covers the painting if it can help it; images
  never stored in the repo; copyrighted 20th-century works by direct URL accepted.

### 2026-11-15 — Air quality: trimmed mean of nearby sensors
- Owner: "давай триммед, по методу фигурного катания"
- Decision: Sensor.Community within 3 km, drop min and max, average the rest; US AQI as IQAir shows it.

### 2026-11-15 — Screensaver timing on the owner's TV
- Source: old CLAUDE.md. Decision: screensaver after 5 min, sleep after 65 min (owner's choice).

### 2026-11-21 — Natapub: English UI, own app
- Owner: "сделай интерфейс на английском"; "и приложение пусть называется Natapub )) и в гит клади
  всё рядом, включая инструкции для настройки"
- Decision: Tizen port in `tizen/`, English UI and English screensaver.

### 2026-11-22 — Everything goes into main
- Owner: "Давай все в мейн вмержи, да, и пусть будет правило всё мержить в мейн"
- Decision: finished work (session branches, contributor PRs) is merged into `main` without asking and
  pushed; no finished work left on side branches. Publishing a release stays ask-first.

### 2026-11-22 — Weather band: 3–4 more days, one row, no plus sign
- Owner: "А давай на скринсейвере погоду показывать после завтра вечера еще 3-4 дня прогноз?";
  "сделай поплотнее, но в одну"; "Давай, убери плюс и проверь"
- Decision: see hard rule R8.

### 2026-11-24 — 50 s per painting on Android
- Source: commit 26d9bec / old CLAUDE.md. Natapub stays 40 s.

### 2026-12-02 — «Оригинал и версии» row on the title card
- Source: commit acd4cce / old CLAUDE.md (owner examples: US Ghosts → BBC original, Big Bang → Young
  Sheldon). Not yet in a release (0.3.10 was cut before it).

### 2026-12-06 — Regression guards made explicit
- Source: agent-kit rollout. Owner reported fixed regressions coming back (Peppa order, F1 wishlist
  item, Spider-Man missing from Home). Decision: hard rules R1–R9 above + a "Regression guards" list
  in `CLAUDE.md`; diagnostic `continue:` / `bookmarks/remove-item` / `wishlist:` log lines stay
  (they are the only check until tests exist).

### 2026-12-06 — Regression gaps fixed, unit tests added
- Owner (via the orchestrating session): fix the recurring regressions and add tests that lock them in.
- Decision: R2 — no cap at all on Continue candidates (`take(80)` removed). R3 — the «Начал смотреть»
  stamp never expires (the 30-day filter was a sort heuristic from 7672aee; an old stamp just sorts
  low; «Убрать из «Продолжить»» still clears it). R4 vs R6 — Home keys on *failed*, not *empty*:
  a row that fails keeps its old content, a row that loads empty is shown empty; Continue throws
  when it is empty because its `/watching` checks failed (that is the sleeping-Chromecast case);
  fresh/hot rows still treat empty as failed. Wishlist shows a duplicated bookmark once.
- Tests: JVM unit tests in `app/src/test`, one per testable rule, named `R<n>_…`; R7 (TypeScript)
  and R9 (a working rule) have none.
- Why: each gap let a reported regression (Peppa, Spider-Man, Formula 1) come back.

### 2026-12-06 — fix-regressions plan parked on the TV step
- Source: agent run of `.agent/plans/2026-12-06-fix-regressions.md`.
- Decision: code, tests (24, `./gradlew test`) and docs are in `main`; the plan is `parked`, not
  shipped, because CLAUDE.md's Done includes the TV and adb could not reach it (device `offline`, no
  mDNS service). Resume: `scripts/tv.sh deploy` after the `dumpsys audio` check, then logcat
  `continue:` / `wishlist:` lines; check that focus lands sensibly when the last wishlist card is
  removed (the row now disappears). Then set the plan to `shipped`.

### 2026-12-08 — Serial controls in the player, denser serial title card
- Owner: "При нажатии вниз нужно показывать элемент управления. Типа следующая серия, предыдущая
  серия, и, может быть, play и пауза"; "в списке серий … показывать текущую серию … и все предыдущие
  серии, все следующие серии сериала, чтобы можно было откролить"; on the title card "практически
  вообще невозможно увидеть список всех серий … сделать плотнее как-нибудь, убери там трейлеры";
  "чтобы можно было помечать их просмотренными … видеть, какие серии просмотрены, какие нет, и где
  остановились".
- Decision (agent, flagged to the owner): serials — ↓ opens the ⏮ ⏯ ⏭ row focused; the seek-bar
  scrub moved one ↑ above it (OSD); ↓ again → every episode in one row, current focused, then the
  track rows. Movies keep ↓ = seek bar. Title card: trailers dropped **for serials only** (movies keep
  them); poster/plot fold while focus is in seasons/episodes; one-line episode rows; long-press OK
  still toggles watched (now with a hint line). Plan: `.agent/plans/2026-12-08-series-controls.md`.

### 2026-12-08 — Every denopub feature also lands in Natapub
- Owner: "давай всё что делаем по фичам в денопабе пусть и в натапаб проливается"
- Decision: a user-facing feature or UX change in the Android app is ported to Natapub
  (`tizen/natapub/`, English UI) in the same task, before it counts as done; if something can't
  exist on Tizen, say so in the report. First case: the serial controls / title card (below).

## 2026-12-11 — «Новинки для вас» show IMDb rating; ship via self-update, no adb deploy
- Owner: "Сделай, пожалуйста, чтобы новинки для меня показывали рейтинг IMDb на главной странице."
  Then, when the TV wasn't reachable over adb: "Нет, не надо, выложи на GitHub … она сама обновится."
- Done: cards read year · IMDb · reason; released as v0.3.13; the TV picks it up via self-update.

## 2026-12-12 — Merged Nata's Natapub PR #4
- Owner: "замержи, если там всё нормально, собери билд и выложи".
- Reviewed (R6 path kept, R7 untouched, kino.pub writes only on user action), `npm run build` ok, merged
  (b1163bf). Accepted Nata's 16:9 episode-still row replacing the one-line episode rows in Natapub.
- Not deployed from here: the Samsung TV (192.168.0.10) is on another network; Nata already runs this build.

## 2026-12-12 — Port Natapub PR #4 to denopub, including the 16:9 episode stills
- Owner: "то что сделано в натапабе - перенеси в денопаб"; asked list-rows vs stills for the title
  card episodes: "второе" → denopub switches to the 16:9 still row like Natapub (season chips kept).
- Delivery via GitHub self-update release (TV not reachable over adb).

## 2026-12-12 — Implementer choices in v0.3.14 (not owner decisions; owner may overrule)
- Resume badge on the episode stills reads «ДАЛЕЕ»; «Списки…» also in the recommendations menu;
  spare wishlist folders matched by Android's wishlist names (no Natapub "watch"); folder `count` not
  trusted, empty folders skipped after loading items.

## 2026-12-12 — «Лучшее за 2 года»: standard row length + ↻ at the end
- Owner: "Давай лучше писать не типа 40 фильмов, а типа как у нас длина у стандарта… и там в конце
  есть рефреш… показываем какое-то конечное количество, и потом в конце показываем рефреш."
- So: a bigger pool (more kino.pub pages), the row shows the same count as the recommendation rows,
  ↻ at the end brings the next batch, like the rec rows' MoreCard.

## 2026-12-12 — Home «Проверить обновление» button; R6 partial-failure gap
- Owner: "давай еще наверху сделаем кнопочку проверить обновление … с кругленькими стрелочками";
  Natapub has no self-update, so it is Android only.
- Owner reported Continue/kids/films rows vanished: kino.pub 502 on 37/38 checks, one success replaced
  the cached list (R6 only covered "all failed"). Fix: failed candidates keep their previous entry.

## 2026-12-12 — «Лучшее за 2 года»: whole IMDb 7+ pool; year window by month
- Owner: "давай лучше за 2 года писать … не 300, а все, типа с рейтингами больше 7" and "в 27 году первые
  4 месяца показываем 25-26 и 27 год, а начиная с мая, с 26-27."
- So: pool = every film in the window with IMDb ≥ 7 (≥1000 votes); Jan–Apr window = Y-2..Y, May–Dec = Y-1..Y.

## 2026-12-12 — «Лучшее за 2 года»: «Убрать из списка» on long-press; no watched films
- Owner: "при лонгтапе сделаем штуку убрать из списка … чтобы она запоминалась, убиралась из списка. И
  второе, убирать оттуда просмотренные фильмы."
- Local hidden-id set (not a kino.pub write); watched/started films dropped using cached checks.
- 502 pause: owner "Да, паузу после 502-х сделай на обоих" — 3 failures in a row → 60 s pause (up to 5 min), both apps.

## 2026-12-12 — Releases without asking; kino.pub → kino.watch
- Owner: "конечно же, ты можешь паблишить без моего ведома, без моего аппрова. То есть делаешь, и если
  считаешь нужным, то паблиш." — scripts/release.sh may run without asking (standing permission).
- Owner: "давай Кинопаб переименуем в Киновотч, потому что это теперь не Кинопаб, а Киновотч."
  Checked: kino.pub no longer resolves, kino.watch redirects to its login page; the apps already
  use https://kino.watch/api/ (since 9c943fb); it and the old hosts answer 401/502 together (one flaky backend). User-facing name → kino.watch in both apps;
  applicationId and code identifiers stay.

## 2026-12-12 — One update button: ⟳ becomes «Обновить до X.Y.Z»
- Owner: "кнопка «Проверить обновление» … если есть обновление, то она сразу же меняется на «Обновить на
  какую-то новую версию»." Android only (Natapub has no self-update).

## 2026-12-12 — Home: focused title's art as a full-screen faded backdrop (both apps)
- Owner: "сделай так, чтобы она показывалась … на весь экран, то есть подложкой, но с небольшим фейдом. То
  есть вверху она на 100% … а внизу она фейдилась в 0."

## 2026-12-12 — Full-screen Home backdrop; retries before the outage breaker
- Owner (via coordinator): the focused title's art fills all of Home with a vertical fade to the
  background, crossfade on focus change, no blur (Chromecast/Tizen performance); both apps.
- Continue vanished for an hour: kino.watch 502s ~1 in 3 calls, 3 raw 502s tripped the breaker
  mid-Continue. Now GETs retry (1 s, 3 s) and the breaker counts calls failed after retries;
  POSTs are not retried (worker's call, not the owner's: a 502 may hide an applied toggle — R9). Both apps.
- Owner (photo): backdrop fade "much more aggressive" — art ~25 % under the header, none by the first row.

## 2026-12-12 — v0.3.17 shipped: one update button, GET retries + breaker per failed call, steep backdrop fade
- Owner: "сделай чтобы более агрессивно фейдилась - типа 100 сверху, а уже под контент и кнопки - сильно менее заметно".
- Implementer choice (owner may overrule): POSTs are not retried (a 502 may hide an applied toggle).
- Not yet seen on the TV (it went offline mid-deploy): new fade, «Обновить до …», a full Continue load.

## 2026-12-13 — Progress is local-first; kino.watch is the backup
- Owner: "давай переключимся с Киноватча… мы должны запоминать у себя позицию просмотренную… а Киноватч это
  будет только бэкап… хотя бы, например, прогресс по каждому, прогресс просмотра."
- Why: kino.watch outages lost positions (marktime 502/timeouts, 2026-12-13 «Фуриоса»).
- So: local store is primary for positions (both apps); every save mirrored to kino.watch via a retrying
  outbox; kino.watch only fills gaps or wins when its record is newer (another device). Continue keeps
  working from local positions when kino.watch is down. Watched status and wishlist stay on kino.watch.

## 2026-12-18 — Paintings over YouTube music
- Owner: "Мне бы хотелось, чтобы этот скринсейвер работал, когда у меня крутится YouTube" (music videos on
  YouTube, not YouTube Music); after the probe passed and the proposal "paintings over YouTube after 5 min of
  playback with nothing changing, any button closes them": "Yes, build it".
- Why an overlay, not the dream: Google TV never starts a screensaver while YouTube keeps the screen on; a
  probe (2026-12-18, docs/screensaver.md) showed an app overlay covers YouTube and it keeps playing.
- Natapub: not possible (a Tizen web app cannot see other apps' playback) — noted, not built.

## 2026-12-18 — Air quality in plain words
- Owner: "что такое AQI 64 PM 2.5 16. Что это означает? Типа хорошо, плохо или нет? … Давай чё-нибудь помимо
  иконок придумаем ещё."
- Decision (implementer's wording, owner may overrule): «● воздух норм · 64» — чистый / норм / так себе /
  плохой / очень плохой / опасный by US AQI band; PM2.5 dropped on Android for room (R8 one row stays).
  Natapub: «air OK · 64 · PM2.5 16».
- Owner on installing it on the Samsung (2026-12-18): "не инсталлируй, просто сделай новую версию и положи, само
  обновится". Natapub has no self-update (installed by hand, tizen/natapub/README.md), so the air label is in
  `main` and reaches the Samsung with the next `tizen/natapub/deploy.sh`; denopub v0.3.20 self-updates.

## 2026-12-21 — YouTube stopping between videos: YouTube's Autoplay, no denopub code
- Owner: YouTube on the Chromecast stopped after a video ended under the paintings; asked for "какой-нибудь
  autoplay". After turning on YouTube's own Autoplay setting: "О, заработало, спасибо! Поставил автоплей".
- Why: the built-in setting solves it, so denopub does not send "next" to YouTube's media session.

## 2026-12-26 — A title marked watched leaves its list at once
- Owner: "Сделай так, чтобы при отметить просмотренном фильме он сразу же уходил из списка."
- So: Continue, «Лучшее за 2 года» and the recommendation rows drop it on the press, before kino.watch
  answers; a failed write brings it back. Both apps, from Home and the title card.
- Implementer's choice (owner may overrule): the wishlist and other bookmark rows are left alone, since
  leaving them means deleting a kino.watch bookmark, which was not asked.

## 2026-12-26 — «Я смотрю» in order; an own copy of the history
- Owner: "мне не нравится то, что информация у нас релайтся полностью на папки на Watch, потому что если он
  пропадёт, у нас вся история, всё закончится. Давай мы где-нибудь хранить отдельно информацию, в
  каком-нибудь, по-моему, приватном репозитории на Git либо ещё чём-то в этом роде."
- Owner: "я смотрю сериал The Pit, и я его точно смотрел, он точно идёт, и я не знаю, где он … скорее всего,
  он должен быть где-то в «Я Смотрю», но в «Я Смотрю» слишком мало … там точно не все."
- So: serials he follows must be on Continue without a search; history, lists and progress get a copy that
  does not depend on kino.watch, in a private repo (never denopub's own, it is public).

## 2026-12-26 — Film credits: a button that finishes the film and offers the rating
- Owner: "когда закончили фильмы, начинаются титры … пускай появляется кнопочка наподобие «пропустить», но
  только типа «поставить оценку», либо «закончить смотреть», либо «завершить просмотр» … которая помечает
  фильм просмотренным, предлагает поставить оценку на IMDb."
- Found: The Pitt has season 1 watched and season 2 waiting, and kino.watch lists it in neither
  /watching/serials list; the app read two history pages only. «Смотрю» on Home is a hand-filled folder.
- So (implementer's thresholds, owner may overrule): unsubscribed serials with an episode left stay 120 days,
  a finished season with the next one out stays 2 years, «Убрать из «Продолжить»» keeps a title off.

## 2026-12-26 — Voice assistant in both apps
- Owner: "чтобы я мог голосом задавать вопрос, запрос, и она мне показывала что-нибудь … «Чё мне посмотреть с
  ребёнком про Новый год?» … «Открой сериал The Pitt» … нормальная лампа, типа Claude, перевязанная с IMDb,
  перевязанная с «Кинопоиском», чтобы получались хорошие, правильные rich-ответы … самое главное, чтобы я мог
  продолжать диалог, уточняя запросы"; "чтобы она была везде".
- Next step: a plan first (voice input on both TVs, where the Claude key lives; never in the public repo or the APK).
- Plan drafted, awaiting the owner: `.agent/plans/2026-12-26-voice-assistant.md` (key on the movies server, Кинопоиск ratings
  from kino.watch data).

## 2026-12-26 — Which left serials come back to Continue
- Owner: "«Фандэйшн» я когда-то смотрел, но там вышел новый сезон, и, в принципе, хотелось бы досмотреть. «Уэнсдей» …
  там новый сезон тоже вышел, но нет. «Андор» … этот сериал уже закончился … надо тоже с этим чё-то поделать …
  Не знаю чё, правда."
- So (implementer's rule, owner may overrule): the season before is watched in full and a later one has episodes
  left (also when it was started and left: Foundation S3) → on the row for 2 years after the last view.
  Not a season finished (Wednesday, 0 of 16 watched) → 120 days; everything watched (Andor) → off.

## 2026-12-26 — Voice assistant: Android TV only
- Owner: "Давай не будем ничего для Tizen делать, потому что он точно не позволяет voice input вообще, в принципе."
- So: the assistant is not built in Natapub, in any form (no phone-as-microphone either). An exception to "every
  feature goes into both apps", for the assistant only; other features still go into both.

## 2026-12-26 — Restarting denopub on the Chromecast for the voice test is fine while he watches
- Owner: "И если надо будет перезапустить приложение на Chromecast — да, перезапускаю, всё нормально. Я смотрю
  телевизор, но ради перезапуска теста я готов"; "это только в этом агенте". So: this session only. Every other session
  still waits until nothing is playing.
- Voice assistant plan started ("Start the test"): a throwaway test app first, no Claude part yet.

## 2026-12-26 — Voice assistant: the microphone is the Chromecast's own remote, not the phone
- Owner: "Да блин, я не могу это делать, то есть мне проще тогда просто в [Claude] запрос делать … У меня теперь есть
  хромкастовский пульт, давай на него будем проверять."
- So: no phone dictation. Picking up a phone defeats the point: he could ask Claude there directly. The Hisense remote's
  microphone never reaches the Chromecast (measured: digital silence).

## 2026-12-26 — Russian keyboard in Search
- Owner: "у тебя при поиске есть клавиатура. И клавиатура там только английская. А сделай еще, чтобы можно было русскую."
- So: the search field hints `ru-RU,en-US`; the Chromecast's Gboard opens in Russian and 🌐 switches to English (no TV setting
  changed). Natapub: the Samsung keyboard's languages are the TV's own setting; nothing done there.

## 2026-12-26 — The assistant listens through the TV keyboard's hold-to-talk
- Owner, after holding 🎤 in Search: "там прям отлично все, прям очень быстро сработало."
- So: the assistant screen has a focused text field and he holds 🎤 for every phrase; denopub does not open the microphone itself
  (that path lost 8–34 % of the sound on this remote). The remote's battery level is not shown by the Chromecast (Settings, dumpsys).

## 2026-12-26 — One search box with Claude behind it; IMDb ratings only
- Owner: "я не доверяю рейтингам Кинопоиска, поэтому как бы рейтинги даже только MDB." "можно подключать Клод." "нужно сделать кнопку
  поиск какую-нибудь более большую, более удобную" where he types or says a title ("The Pitt") or a wish ("Новый год") "и она должна
  сама понимать", then goes on talking with it; "давай запрятывать поиск": keyboard queries look in the catalogue, requests go to Claude.
- So: no separate assistant screen or button. Search becomes the assistant: a bigger «Поиск» on Home, one field for typing and voice;
  a title shows catalogue matches, a wish gets Claude's answer with posters, and the next phrase continues the dialogue.
  Only IMDb ratings are shown and given to Claude; no Кинопоиск ratings anywhere in it.
- He is watching The Pitt from about 23:15: no installs or restarts on the TV until nothing plays.

## 2026-12-26 — Claude on the subscription, never an API key
- Owner: "нам нужно subscription использовать. Мы везде используем subscription. И там есть переключение между моим корпоративным
  личным аккаунтом ... у нас есть стандартный механизм использования Клода."
- So: the movies service runs `claude -p` with the login the `claude-accounts` repo keeps active; no API key is made or asked for.

## 2026-12-31 — QR code of the painting's page on the screensaver
- Owner: "сделай в скринсейвере в углу небольшой куаркод, который ведёт либо на эту же страницу где-нибудь на танаев.дев или гитхаб
  или на викимедию - нужно чтобы можно было открыть страницу этой картины чтобы сохранить себе, сделай и выложи в телевизор или на
  гитхаб - и я потом обновлю"
- So: a link to the painting's existing page (Wikimedia Commons; wikiart / Tate / Wikipedia for the rest), no page of our own. It comes and
  goes with the caption, so the clean-picture seconds stay clean. Released on GitHub; the release also carries the new Search from `main`.

## 2027-01-01 — The QR code only for the last seconds of a painting
- Owner: "этот QR-код будешь показывать последние там 3 или 4 секунды для того, чтобы показывать и потом скрывать, потому что он
  как-то болтается постоянно и неинтересно."
- So: it shows for the last 4 s, when the caption has gone, in the caption's place (replaces "comes and goes with the caption" of
  2026-12-31). Both apps.
