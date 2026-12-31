# Paintings screensaver and weather band — denopub (Android)

Moved from `CLAUDE.md` ("Mental model") on 2026-12-06. Screensaver gotchas (Google TV, timeouts, Wikimedia, catalog merges): [gotchas.md](gotchas.md).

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
- **QR code of the painting's page** (`ui/art/PaintingQr.kt`, `Painting.pageUrl()`, owner 2026-12-31: to open the
  painting on the phone and save it). Shows and hides with the caption (2 s → 4 s before the end; ↑ ↓). Link =
  the catalog's `page`: `commons.wikimedia.org/?curid=<page id>` (45 characters → 29 modules → 4 px each, 74 dp with
  the 4-module quiet zone), the ru.wikipedia / wikiart / Tate page for direct-URL works. Without `page` (19 wikiart
  works whose page name can't be derived): the Commons page by file name, or the image itself — denser codes, 3 px modules,
  ≤ 84 dp. Always a whole number of screen pixels per module, never filtered. Place: caption above / below / over → at
  the right end of the caption band, which is laid out (and measured) narrower; caption beside → the corner under
  it, the caption moving up if needed (`sidePlan`); story too long for that → the other bottom corner, where it may
  cover a corner of the painting. Test: `PaintingQrTest` (every code decodes to its link). A cached catalog
  without any `page` loses to the bundled one (`ArtCatalog.notOlder`).
- **Weather band on the paintings** (`data/Weather.kt`, `TopBar` in `ArtShow.kt`, owner 2026-11-15): a
  58 dp band across the top, **one row** (the painting and caption are laid out below it): clock (city under
  it when away), «Сейчас» + wind and humidity («💨 8–14 м/с ↖  💧72%»: speed–gusts, arrow = where it blows
  to) + air («● воздух норм · 64»: the US AQI 0–500 as IQAir shows it, with its level in a plain word —
  чистый ≤ 50 / норм ≤ 100 / так себе ≤ 150 (bad for children, asthmatics) / плохой / очень плохой / опасный,
  `Weather.aqiLevel`; the dot's colour is the level too. Owner 2026-12-18 could not tell good from bad in
  «AQI 64 · PM2.5 16», so the word came back and PM2.5 went for room), then +3/+6 h | «пн утро» 09:00 / день 14:00 /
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

## Paintings over YouTube (owner 2026-12-18)

Owner: wants the paintings while YouTube plays music videos on the Chromecast. Google TV never starts a
screensaver while YouTube keeps the screen on, so this is not the dream but an **app overlay**:
- `system/YoutubeWatch.kt` — a `NotificationListenerService` (only those may read other apps' media
  sessions; it ignores notifications). Every 5 s and on every session/state/metadata change it reads
  YouTube's session (`com.google.android.youtube.tv`): state, position (extrapolated), duration, title.
  Screen off → no snapshot. Log: `ytart:` lines (`watching (timeout 600s)`, state changes, `→ <reason>`,
  `paintings shown (…)`, `closed (…)`).
- `system/YoutubeIdle.kt` — pure timer, tests in `YoutubeIdleTest`. Remote presses inside YouTube are
  invisible to us, so "the owner is using YouTube" = pause, resume, seek (> 10 s off the expected
  position), or a new title while the previous video was > 25 s from its end. YouTube rolling on by itself
  (previous near its end, or no duration: live streams, ads) does not count, so a music playlist does
  reach the timeout. A missing session/buffering is tolerated for 30 s. Timeout = `system
  screen_off_timeout` (the screensaver delay; 10 min on the owner's TV, 2026-12-18), min 1 min.
- `system/ArtOverlay.kt` — full-screen opaque `TYPE_APPLICATION_OVERLAY` window with `ArtShow` (weather band
  included); lifecycle/saved-state/view-model owners set on its root view (no decor view). Keys as in the
  dream: ← → ↑ ↓ act, any other key closes **on key-up**; both halves are swallowed, so YouTube never sees
  that press. `FLAG_KEEP_SCREEN_ON`. YouTube stays the resumed activity and keeps playing underneath.
- Closes also when YouTube pauses (at once — under the paintings the remote cannot reach it, so it was
  Home, a phone or "Are you still watching?"), when its session is gone > 30 s, and on screen off. Every
  close gives YouTube a full timeout again.
- One-time setup per device: `scripts/tv.sh youtube` (`cmd notification allow_listener …YoutubeWatch` +
  `appops set … SYSTEM_ALERT_WINDOW allow`); `scripts/tv.sh youtube off` undoes it. Test without waiting:
  `adb shell am broadcast -p dev.dt.kinopub -a dev.dt.kinopub.ART_OVER_YOUTUBE`.
- **Natapub: not possible** — a Tizen web app cannot see other apps' playback or draw over them.
- Feasibility probe first (2026-12-18, throwaway `dev.dt.ytprobe`): both permissions grant over adb on
  Google TV SDK 34; YouTube's title is empty for the first ~20 s of a video; the session vanished for ~17 s
  when the owner picked another video by hand.
