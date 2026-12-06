# Development — denopub

Build, deploy, logs, emulator, conventions, roadmap and the git workflow. Moved from `CLAUDE.md` on 2026-12-06.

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
  account. `adb shell input text` can't type Cyrillic.
- Tests: `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew test` (JVM only, no device). They live in
  `app/src/test`: `Fakes.kt` has an in-memory kino.pub (`FakeKinopub` implements `KinopubService`;
  `offline` / `watchingFails` simulate a sleeping Chromecast) and `FakePrefs`; `Repository` takes a
  `now` clock so the 30/120-day windows are exact. Guard tests are named after the rule (`R4_…`).
  `testOptions.unitTests.isReturnDefaultValues = true` makes `android.util.Log` a no-op there.
  A new Repository dependency on kino.pub → add it to `KinopubService` and `FakeKinopub`.
- Add an endpoint: DTO in `data/api/Models.kt` (nullable/defaulted fields; Json ignores unknown
  keys) → method in `KinopubApi` → use from `Repository`. Update `docs/kinopub-api.md` if you
  verified something marked UNVERIFIED.

## Conventions

- Manual DI via `AppContainer`; no Hilt. Hand-written OkHttp client; no Retrofit.
- Design tokens in `ui/theme/Theme.kt` (`object K`); don't hardcode colors in screens.
- Russian counts via `plural(n, one, few, many)` (`ui/common/Cards.kt`) — "4 серии", not "4 серий".
- Russian UI strings inline (single-user app).
- App name **denopub**; package/applicationId stay `dev.dt.kinopub` (changing it = second app, lost login).

## Roadmap

1. Wishlist ingest: Telegram bot (phone → screenshot → vision model identifies the title →
   kino.pub search → `bookmarks/add` to `Wishlist`).
2. "Next episode in 10 s" card, skip-intro, voice search.
3. Recommendations from new releases + watch history.
4. Trim diagnostic logging once stable (see HANDOFF open items) — but **keep the `continue:`,
   `bookmarks/remove-item` and `wishlist:` lines**: they are how the regression guards in `CLAUDE.md`
   are checked on the TV (the unit tests cover the logic, not the live API).

Status 2026-12-06: skip intro/credits (2026-11-05, credits → «Следующая серия ›») and recommendation rows (2026-11-07)
have shipped; no Telegram wishlist bot or voice search code exists yet.

## Git / backup rule

Commit after every meaningful change, with docs updated in the same commit, and push to
`origin` = `github.com/deetan/denopub` (public since 2026-10-25, `main`; renamed from `kinopub-android-tv` 2026-10-25 — the old URL redirects). The local checkout stays at `~/Projects/kinopub-android-tv`.

**Everything goes into `main`** (owner, 2026-11-22). Finished work — a session worktree branch, a PR from
a contributor's fork — is merged to `main` without asking (rebase merge keeps the
author) and pushed; then fast-forward the main folder (`git -C ~/Projects/kinopub-android-tv merge
--ff-only origin/main`). No finished work left on side branches. `main` is checked out in the main folder,
so a worktree works on a temp branch from `origin/main` and pushes with `git push origin HEAD:main`.
Without write access to `deetan/denopub` (a fork), open a PR instead. Publishing a release
(`scripts/release.sh`) stays a separate, ask-first step.

## Secrets & data

- No secrets in the repo. OAuth tokens live only on the TV (DataStore `auth`).
- `local.properties`, `.tv-address` are gitignored and machine-local.

## What NOT to touch

- `gradle/wrapper/*` except via a deliberate wrapper upgrade.
