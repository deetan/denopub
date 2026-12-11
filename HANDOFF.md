# HANDOFF — denopub (as of 2026-10-18)

> Superseded for decisions and task state by `.agent/` (decisions.md with hard rules R1–R9; plans). Kept for hardware facts, owner preferences and history; module detail moved from `CLAUDE.md` to `docs/` on 2026-12-06.

For the next agent picking this up. Read this, then `CLAUDE.md` (index; how the code works is in `docs/architecture.md`, the
gotchas in `docs/gotchas.md`), then `README.md`. Everything below is the state at commit time; trust the code if it
disagrees.

## What this is, in one paragraph

**denopub** is the owner's personal Android TV client for kino.pub, sideloaded onto a **Chromecast
with Google TV (Android 14)** plugged into a **Hisense U8Q running VIDAA**. One user, remote only.
The core job: switch on the TV and resume what you're watching in one click. It's built with
Kotlin, Compose for TV and Media3 ExoPlayer. The repo is `github.com/deetan/denopub` (formerly `kinopub-android-tv`)
(public, branch `main`).

## Current state: works, in daily use on the real TV

Verified on the real Chromecast by the owner:

- Login (OAuth device code), Home, title card, search and player.
- 4K HEVC HDR10 playback over hls4 (stats line shows `3840×1920 · HEVC HDR10`).
- **Voiceover switching works** ("Voice changes" — owner, 2026-10-17).
- **Home Continue** is three rows: Сериалы / Фильмы / Детям. Each is sorted by last activity, so the
  last-watched title comes first (owner confirmed with Peppa Pig).
- **"Начал смотреть"** puts a title into Continue, even with zero progress (fixed 2026-10-18 for the
  Spider-Man films).
- **Title card:**
  - Russian description plus the English one from IMDb; focus the description and press OK to read it in full.
  - IMDb and kino.pub trailers, with short labels.
  - Long-press an episode or season to toggle it watched.
  - «Оценить на IMDb» / «Моя оценка ★ N» — rates on the owner's IMDb account (2026-10-24).
- **IMDb rating after a movie** (2026-10-24): played to the end or left in the last 10 % → a 1–10
  dialog, once per title, skipped if already rated. Writes go through the owner's movies service
  (`ImdbRater`); the TV needs a one-time pairing code — **paired on the real TV 2026-10-24**, a
  test send (The Fifth Element, 10 → 10) went through end to end.
- **Player levels:**
  - ↑ opens a fine-stepping bar at the top.
  - ↓ opens the seek bar, with a marker and a preview frame while scrubbing.
  - ↓ again opens the voiceover/subtitles/quality panel.
  - ↑ hides each level in turn.
  - Overlays animate in and out.
  - With no overlay, ← / → jump at once and show only "+N с" (steps 3 s → 5 s → 10 s → 30 s →
    1 min → 5 min over a burst/hold). Shipped 2026-10-18 at the owner's request; awaiting feedback.
  - OK pauses: a big ❚❚ fades into a small corner badge; frame stepping shows no pause sign.
- **Compact Home:** a two-column header and 160 dp cards, so 3.5 rows fit on screen.
- Long-press menus on every card, and wishlist add/remove. Every write goes to kino.pub.
- Brand art (icon, TV banner, splash) from the owner's Claude Design export, with sources in `docs/brand/`.

## Open items / next steps (most relevant first)

0. **Playback buffering (2026-11-22, released in 0.3.5, not yet checked on the TV)**: owner saw short
   freezes from server lag. `Buffering.kt`: 3 min / 256 MB ahead, `largeHeap`, 8 s media timeouts,
   8 retries, 10 s re-buffer. Builds clean. To check: after the self-update, watch a 4K film, then
   `adb logcat -s denopub | grep buffer:`. If stalls still show `ahead 0s` with a low net figure, the
   server is too slow for 4K (next: a disk cache, or let ABR drop quality); OOM in logcat → lower
   `MAX_BYTES`. Check `getprop dalvik.vm.heapsize` on the TV.
0. **Paintings screensaver (2026-11-15)**: `ArtDream` + Home «Картины», 910 paintings (Europe, Russia, Asia, ancient world, icons) with RU/EN
   titles and child-friendly Russian stories (`assets/art/paintings.json`). **Running on the real TV**
   since 0.3.0 (2026-11-15): `scripts/tv.sh screensaver` set it, a 20 s idle test started `ArtDream`
   and the catalog refreshed from GitHub; idle timeout restored to 10 min. The TV's previous
   screensaver was `com.google.android.apps.tv.dreamx/.service.Backdrop` (Ambient mode). Open: owner
   feedback; watch it survives a reboot. Gaps: no Hockney/Kusama/Lichtenstein/Lempicka/Deineka (no
   image ≥ 1000 px); WikiArt images (≈ 60 works) are smaller than Commons ones. Owner may want to drop
   borderline works (Raft of the Medusa, Liberty Leading the People, Ophelia, Isle of the Dead).
1. **Wishlist removal didn't stick** ("Brawn: The Impossible Formula 1 Story" came back after the
   owner removed it). It's fixed in `Repository.setWishlisted`: removal repeats until
   `bookmarks/get-item-folders` confirms, and every response is logged
   (`bookmarks/remove-item … ->`). **It's not confirmed yet**: the owner was asked to remove it once
   more. If it still comes back, check the logged responses. Fallbacks: call `remove-item` without
   `folder`, or use `toggle-item`.
1a. **Sport row (2026-10-18, new)**: Eurosport/Okko/Match from `/v1/tv` + now-playing (iptvx XMLTV)
   + still frames. Verified on the TV 2026-10-18: 13 channels, guide parse 13 s on the Chromecast,
   frames decode, live playback works. Check `adb logcat -s denopub | grep -E "sport|epg|snap|decode"`
   (EPG parse time on the Chromecast and whether MediaCodec gives a YUV image are the unknowns).
1b. Eurosport guide fixed 2026-10-19 (Polish times + Russian titles, see docs/gotchas.md);
   Eurosport 2 frames fixed (interlaced → own TS demux). All 13 cards verified on the TV.
   Live muted preview in the focused card: verified on the TV 2026-10-19 (Eurosport 1 and the
   interlaced Eurosport 2 both play; focus change switches the channel, the old card returns to
   its still frame; no audio stream).
1c. **Self-update (2026-11-07, new)**: ↑ button on Home when GitHub Releases on `deetan/denopub` has a
   higher `versionCode`; `scripts/release.sh` publishes. Tested on the emulator with debug builds and a
   local feed (see docs/gotchas.md). **On the TV since 2026-11-07 12:31** (0.2.0, code 2, via
   `scripts/tv.sh deploy`; log `update: have 2, latest none` — GitHub reached, no release yet). From
   now on `scripts/release.sh` (ask the owner first) is enough; releases arrive by themselves. First self-update asks once for «неизвестные
   приложения»; no confirm dialog (verified on the emulator: v5→v6 installed in ~3 s). Not yet on the
   Chromecast. Unverified: the R8 build parsing the GitHub JSON (the test used debug builds). After
   an update the app does not reopen by itself.
2. **Player controls reworked 2026-10-18** (owner disliked scrubbing and the pause overlay):
   quick jump with a "+N с" label, progressive steps, fading pause sign, no pause sign while frame
   stepping. 2026-10-24 owner feedback applied: OK leaves fine mode; quick jump shows a bare
   seek bar (no label) with gentler steps (max 3 min); tracks panel starts with prev/next
   episode stills, long-press → all episodes; switching episodes no longer marks watched.
   Not yet verified on the TV (it was asleep) — check on the next deploy. Tuning knobs: `jumpStepMs`, the 220 ms hold throttle, the 1.2 s / 1.5 s fade delays.
3. **Diagnostic logging is still on** (tag `denopub`):
   - `continue: candidates`, `continue: dropped`, `continue: order` (with all sort keys) in `Repository.continueWatching`.
   - The HLS `#EXT-X-MEDIA` dump and audio-track list in `PlayerController`.
   - Remove or trim it once things are stable. It's useful while the owner is still reporting ordering issues.
4. **The Roadmap in `docs/development.md`:**
   - Telegram bot: send a screenshot from the phone to add a title to the wishlist. A proposal card was offered earlier; it was never started.
   - A "next episode in 10 s" card, skip intro, voice search.
   - Recommendations.
5. **Declined or dead ends, don't redo:**
   - Google TV's own "Continue watching" row (Watch Next and the Engage SDK both filter out
     sideloaded apps).
   - Home-screen widgets: Google TV has none.
   - A screensaver: offered and declined (2026-10-17) — superseded: the paintings screensaver shipped 2026-11-15.
   - Opening denopub automatically when the TV turns on (`WakeService`): the owner chose not to.
     The code exists but stays inert unless it's enabled in Accessibility settings.

## How to resume work (exact steps)

```bash
cd /Users/dt/Projects/kinopub-android-tv
JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew :app:assembleRelease
```

Deploy to the TV:

```bash
scripts/tv.sh deploy
```

- `tv.sh` finds the wireless-debugging port over mDNS. If the adb server restarted, run
  `adb connect 192.168.1.106:<port>`; `adb mdns services` prints the port.
- **Before every install**, check that nothing is playing:
  `adb -s <tv> shell dumpsys audio | grep -c state:started` must print 0. Installing kills playback.
- If the TV is asleep (`dumpsys power | grep mWakefulness`), the install still works, but you can't
  check the screen. Use the emulator instead.
- Logs: `adb -s <tv> logcat -s denopub`. Screenshots: `adb -s <tv> exec-out screencap -p > x.png`.
- Emulator: AVD `kino_tv` (Android TV 14, 1080p), already logged in to the owner's account.
- **Both the TV and the emulator use the owner's real kino.pub account.** Never send OK or long-press
  through adb without looking at a screenshot first. A blind key sequence once marked a whole
  season watched.

The release build has `debuggable=false`, so `run-as` can't read DataStore. Diagnose through logs
instead.

## Owner's preferences (how to work with them)

- **The owner writes in Russian, often by voice, so expect dictation typos.** Reply in English
  unless they ask otherwise. All app UI text is Russian.
- **They test on the real TV right away and report in short messages, often with photos of the
  screen.** Deploy each fix straight to the TV and check it with a screenshot before saying it's done.
- **They value "functional over pretty":**
  - D-pad focus must always land somewhere sensible.
  - One press per action.
  - No scrolling inside lists.
  - Clear on-screen hints for the controls.
- **Commit and push after every meaningful change, with the docs updated in the same commit.**
  The owner asks for "закоммить" regularly.
- **Ask before any action that changes the owner's kino.pub state outside what they asked for.**

## Hardware and setup facts

- **Chromecast "Living Room TV":** Android 14, IP 192.168.1.106 on Wi-Fi `wifi_deetan-5G`.
  Wireless debugging is already paired with this Mac.
- **Hisense U8Q, VIDAA:**
  - Default Startup Page = **Last Accessed Source**, so turning the TV on lands on the dongle (HDMI 1).
  - CEC is on at both ends. The Hisense remote controls the dongle over CEC.
  - The TV does not wake the dongle by itself; it relies on Last Accessed Source.
- **kino.pub account:**
  - The device is registered as "denopub (Chromecast)", using the Kodi public client creds `xbmc`.
  - The wishlist is the bookmark folder `Wishlist`.

## Decision log (condensed, newest last)

- **2026-10-16:**
  - The stack, the device-code auth, and the wishlist as a kino.pub bookmark folder.
  - Wireframes approved.
  - Renamed to denopub; the applicationId stays `dev.dt.kinopub`.
  - The R8 release build is the build that runs on the TV.
  - Long-press actions, sync with kino.pub, and search.
- **2026-10-17:**
  - The TV is VIDAA, not Google TV, so the dongle stays.
  - Option 2 chosen: stay an app (no launcher replacement); auto-open on power-on rejected.
  - The Google TV row and the Engage SDK were tried and removed.
  - Voiceover root cause found: hls4 repeats each voice per quality.
  - The player overlay level model added.
  - Continue split into three rows, sorted by recency.
  - IMDb description and trailers added.
- **2026-10-18:**
  - kino.pub history is unreliable as a recency signal, so a local `playedAt` stamp was added.
  - "Начал смотреть" shows titles in Continue even without progress.
  - Long-press toggles episode/season watched.
  - The full description opens with OK.
  - Wishlist removal is retried until it's confirmed.
- **2026-10-24:**
  - IMDb rating: at the end of a movie (once per title, not if already rated) and from the title
    card, via the movies service (den.tanaev.su/movies) — its IMDb session cookie never leaves that
    server; the TV holds only a per-device key from a pairing code. Movies only at the end; series
    are rated from the title card.
- **2026-11-05:**
  - Skip intro / recap / credits button (Netflix-style). kino.pub has no markers; times come from
    TheIntroDB (`api.theintrodb.org/v2/media`) and IntroDB (`api.introdb.app/segments`), both keyless,
    by IMDb id + season/episode. When both answer they must overlap or the kind is dropped (they
    disagree on some titles). Shown only for ≥ 20 s openings / ≥ 15 s credits, for 8–10 s with no
    overlay open. Credits → «Следующая серия ›» = played to the end (marked watched, next starts).
    Sampled 15/16 Western series covered; Маша и Медведь not. Next step if wanted: a self-tagging
    script (Chromaprint over the HLS audio of 2+ episodes of a season) for titles the databases lack.
