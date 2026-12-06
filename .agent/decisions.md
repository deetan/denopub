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
- **R6 — Home never replaces good rows with an empty/failed load** (a launch while the Chromecast
  slept left only the Sport row). Rule: `Repository.home()` keeps a part's previous content when it
  fails or comes back empty; Home reloads on every return to the foreground. Fix: e0867e3.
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

## Decided against — do not re-raise
- 2026-10-17 — Opening denopub automatically when the TV turns on (`WakeService`) — why: owner: "не,
  давай не будем включать при запуске, давай попробуем оставить на главном экране хромкаста" — what
  holds: code exists, inert unless enabled in Accessibility — revisit when: the owner asks.
- 2026-10-17 — Replacing the launcher / deeper launcher integration — why: owner chose "option 2: stay
  an app" (HANDOFF decision log) — revisit when: the owner asks.
- 2026-10-17 — Google TV "Continue watching" (Watch Next) and the Engage SDK — why: verified dead ends,
  allow-listed partners only / `isServiceAvailable=false` for a sideloaded app; no home-screen widgets
  on Google TV — revisit when: Google opens them to sideloaded apps.
- 2026-10-18 — A preview frame while scrubbing in the OSD — why: owner's call (old CLAUDE.md "no
  preview frame, owner's call") — revisit when: the owner asks.
- 2026-10-19 — 3D releases in search — why: owner: no 3D on the TV (`Repository.search` drops type
  `3D`; verified with the Spider-Man 3D duplicates) — revisit when: the owner asks.
- 2026-11-07 — Series in recommendation rows — why: owner: "убери из рекомендаций сериалы пожалуйста.
  фильмы по сериалам рекомендовать можно )" — what holds: a series may still be the reason
  («как «Сёгун»») — revisit when: the owner asks.
- 2026-11-07 — Copying IMDb cookies to the TV — why: the movies service keeps the IMDb session; the TV
  holds only a per-device key (old CLAUDE.md) — revisit when: never.
- 2026-11-22 — A second line of days on the weather band — why: owner: "Нее в две строки неоч" — revisit
  when: the owner asks.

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
