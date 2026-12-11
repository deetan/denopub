# Port Natapub PR #4 features to denopub (Android)
plan-status: parked — released v0.3.14, waiting for the TV check after self-update

Owner 2026-12-12: "то что сделано в натапабе - перенеси в денопаб". Source: merge b1163bf
(commits 0b558ae..8ecdf00 under tizen/natapub/). «Похоже на недавнее» already exists on Android
(Natapub ported it from here) — not repeated.

### Task 1.1 — Other bookmark folders as Home rows
Every kino.pub bookmark folder except the wishlist folder, non-empty, gets a Home row after the
wishlist row (folder title as label, year-only caption); spare wishlist-named folders hidden;
long-press adds «Убрать из «X»» (repeat-until-gone like R4). Cached in home.json, R6 kept.
Done-when: unit test (fake folders) shows the rows; R4/R6 tests still green.

### Task 1.2 — List picker
Title card's wishlist button and Home long-press «Списки…» open every folder (wishlist first)
with ✓ / +; OK toggles membership. One folder → old toggle. Done-when: unit test for listsFor/
setInList on the fake service.

### Task 1.3 — «Лучшее за 2 года» row
Last Home row under Popular: films from last year and this year, IMDb ≥ 7 and ≥ 1000 votes (0 votes
= unknown, kept), best first, max 40; `items` with conditions[] then re-filtered locally; fallback
without conditions[] if refused. Done-when: unit test of the filter/sort.

### Task 1.4 — Ship
Docs (architecture.md, README if needed), tests green, assembleRelease, commit, push, release
(owner asked for GitHub self-update delivery 2026-12-11). Done-when: release URL exists.

### Task 1.5 — Episode stills row on the title card
Owner 2026-12-12 chose stills ("второе"). Replace the one-line episode rows and their legend in
`DetailsScreen` with a LazyRow of 16:9 stills (~4½ visible; ✓, progress line, «ДАЛЕЕ» on the resume
episode which takes focus; OK plays, long-press toggles watched). Season chips and their focus fixes
(a7a0a1c, e7dccc3) kept. Done before 1.4 so there is one push and one release.
Done-when: assembleRelease builds; docs/architecture.md title-card section updated.
