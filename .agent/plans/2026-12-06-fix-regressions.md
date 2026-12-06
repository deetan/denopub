# Plan: fix-regressions

plan-status: parked
created: 2026-12-06

**Goal:** the three known regression gaps (R2 cap, R3 30-day expiry, R4-vs-R6 empty row) are fixed,
and every unit-testable rule R1–R9 is locked in by a JUnit test named after its id.
**Done when:** `./gradlew :app:testDebugUnitTest` passes with an `R<n>` test per testable rule,
`./gradlew :app:assembleRelease` builds, `CLAUDE.md` points each rule to its test, pushed to `main`.

<!-- Ledger: 2026-12-06-fix-regressions.progress.md (append-only; `kit log`). Task headings are machine keys: keep `### Task N.M: title`. -->

## Tasks

### Task 1.1: Test seams and JUnit setup
- Do: add `junit` + `kotlinx-coroutines-test` to `gradle/libs.versions.toml` and `app/build.gradle.kts`
  (`testOptions.unitTests.isReturnDefaultValues = true`); extract `interface KinopubService` (the
  methods `Repository` calls) implemented by `KinopubApi`; `interface RepoPrefs` implemented by
  `LocalPrefs`; inject `now: () -> Long` into `Repository`; move `resumeEntry` to a top-level
  internal pure function. Add `app/src/test/.../FakeKinopub.kt` (fake API + fake prefs) and a
  smoke test.
- Done when: a smoke test of `Repository.continueWatching()` runs on the JVM and passes.
- Verify: `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:testDebugUnitTest`

### Task 1.2: R2 — no candidate is cut by a cap
- Do: failing test with 100 candidates (every one gets a `/watching` call and a card); then drop
  `take(limit)` / the `limit` parameter in `Repository.continueWatching`.
- Done when: `R2_*` tests pass; the fake counts 100 `watching()` calls.
- Verify: `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:testDebugUnitTest --tests '*R2*'`

### Task 1.3: R3 — «Начал смотреть» with zero progress stays, also after 30 days
- Do: failing tests (movie and serial, zero progress, stamp 45 days old); then drop the 30-day
  filter on `startedAt` (it was a sort heuristic from 7672aee; an old stamp simply sorts low).
- Done when: `R3_*` tests pass (fresh and 45-day-old stamps, movie and serial).
- Verify: `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:testDebugUnitTest --tests '*R3*'`

### Task 1.4: R4 vs R6 — a clean empty row is the truth, a failed load keeps the old row
- Do: failing test (remove the last wishlist item → Home's wishlist row is empty); then key
  `home()` on failure, not emptiness: `mergeHomePart(old, Result)`; `continueWatching` throws when
  it had candidates and every `/watching` check failed (sleeping Chromecast). Dedup `wishlist()`
  by id (duplicate bookmarks would also break the LazyRow keys). Tests for R4 duplicates and R6
  fallback (all calls throw; all `/watching` fail).
- Done when: `R4_*` and `R6_*` tests pass.
- Verify: `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:testDebugUnitTest --tests '*R4*' --tests '*R6*'`

### Task 1.5: R1, R5, R8 guards
- Do: tests for R1 (a title with only a local `playedAt` stamp leads its row), R5 (half-watched
  unsubscribed serial inside / outside 120 days), R8 (extract `FitRow`'s fit logic to a pure
  `fitCount` and test it). Break the code once per test to see it go red, then revert.
- Done when: `R1_*`, `R5_*`, `R8_*` pass and each was seen failing against a deliberate break.
- Verify: `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:testDebugUnitTest`

### Task 1.6: Docs, build, deploy check, push
- Do: `CLAUDE.md` (test command, R-list → tests, R2/R6 wording), `docs/development.md`,
  `docs/architecture.md`, `.agent/decisions.md` entry; release build; deploy to the TV only if adb
  reaches it and nothing plays; push once.
- Done when: full test run green, release APK built, `git push` done, TV status reported honestly.
- Verify: `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:testDebugUnitTest :app:assembleRelease && git status -sb`
