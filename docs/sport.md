# Sport row — denopub (Android)

Moved from `CLAUDE.md` ("Mental model") on 2026-12-06. Sport-specific gotchas: [gotchas.md](gotchas.md).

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
