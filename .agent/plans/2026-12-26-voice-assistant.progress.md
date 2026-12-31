# Ledger — plan: 2026-12-26-voice-assistant.md
- 2026-12-26 T1: PARTIAL. Test app on the Chromecast (Android 14): Katniss, Google TTS recogniser and Google's own window all start
  and record from our app, but none returned text (default: error 7, no match). The owner uses the TV's own remote over HDMI, which has no
  microphone the Chromecast can use; the paired Chromecast Remote is not in use. Russian from our app is therefore still unproven, not refuted.
  Next: owner picks the microphone (phone or a Chromecast remote).
- 2026-12-26 T1: raw microphone measured on the Chromecast: the "Built-In Mic" input gives an identical start-up click (full scale, fades
  over 3 s), then exact digital zeros. No microphone without the Chromecast Remote, so the recognisers' error 7 says nothing about Russian.
  A test that reads the peak from the first second falsely reports "heard". Next: owner tries phone dictation into a TV text field.
- 2026-12-26 T1: web search at the owner's request. Nothing found that passes a TV remote's voice to a source over HDMI-CEC, and no report of a
  Hisense remote used with a Chromecast. Android TV remotes send voice over Bluetooth (ATVV service AB5E0001, not a standard profile): the Hisense
  remote would have to speak it; unknown, long shot. Google documents typing on the TV from the phone's keyboard (support.google.com/chromecast/answer/11221499).
- 2026-12-26 T1: with the Chromecast Remote, Russian works from a sideloaded app: Katniss «посмотреть сегодня вечером детей», default «хочу посмотреть
  какой-нибудь». But 4 of 6 tries gave error 7; the level is low (rms 100-330, peak ~1000 of 32767) and the recognisers stop at the first
  short pause. Now testing: record ourselves, amplify, stop after 2 s of silence, pass the recording through EXTRA_AUDIO_SOURCE.
- 2026-12-26 T1: recording ourselves and passing it through EXTRA_AUDIO_SOURCE works in both recognisers: 2 of 4 recordings gave the exact phrase
  «Что посмотреть с ребёнком про Новый год» in all four variants, amplified or not (so the low level is not the cause). Traps: the final result can
  be an empty string while the last partial holds the full text; the other 2 recordings lost the sound over Bluetooth
  (`AtvRemote.VoiceOverBle: 68160 dropped audio samples`, input falls back to the silent built-in mic). The remote has to be awake.
  Test v4 keeps the partial, detects the dropout and reopens by itself. Next: owner tries several phrases, fresh batteries / closer.
- 2026-12-26 T1: «Что посмотреть … и открой сериал Пит» came back twice as only «и открой сериал Пит»: the first half was lost over Bluetooth,
  what arrived was understood. Not Wi-Fi interference (5 GHz, -45 dBm). Open: batteries, signal behind the TV, or opening the microphone from an
  app; compare with Google's own voice button (loss lines `AtvRemote.VoiceOverBle` in logcat).
- 2026-12-26 T1: loss per try 34 %, 17 %, 8 %, 34 %; at 8 % the sentence was exact. The recogniser is fine, the remote's link is not.
  Found on the way: Gboard's own «hold 🎤 for voice input» exists in any text field; compare the loss there before buying anything.
- 2026-12-26 T1: complete (owner held 🎤 in denopub's search field and said «Что посмотреть с ребёнком на Новый год»: exact text, his photo;
  logcat: 0 `dropped audio samples`). Holding the button uses the remote's push-to-talk session (`HTT session initiated`, sound through a pipe,
  `PfdAudioWrapper`); an app opening the microphone gets another path (`AudioBridgeX`, remote-submix) that lost 8–34 %. One phrase so far.
  T4 therefore: a focused text field on the assistant screen and the TV keyboard's voice input; no SpeechRecognizer, no own recording.
- 2026-12-26 T2: code live on the server (`POST /api/assistant`, movies repo; 10/10 tests, probe OK, 403 without a device key, 503 NO_KEY). Open: a real
  Claude answer needs the owner's ANTHROPIC_API_KEY in /opt/movies/.env. T4 screen is being written meanwhile; no installs while he watches.
- 2026-12-26 T4: written, 109 unit tests pass, checked on the kino_tv emulator (bigger «Поиск», catalogue while typing, message without Claude,
  focus on the first poster and back from a card). Not installed on the TV (in use). Open: dictation and a real Claude answer on the TV.
- 2026-12-26 T2: BLOCKED — a real answer needs the owner's ANTHROPIC_API_KEY in /opt/movies/.env (only he creates and places it).
- 2026-12-26 T3: BLOCKED — the same key (`node src/cli.js ask-check ur0218725 low` on the server is ready to run).
- 2026-12-26 T4: BLOCKED — the same key, and the TV must be free for the install.
- 2026-12-26 T5: BLOCKED — release after T4.
- 2026-12-27 T2: complete — runs on the subscription (`claude -p`, `/opt/claude-accounts/active.env`), deployed, real answers work (movies d213981).
- 2026-12-27 T3: complete — 11 questions, low vs medium: same quality and time, low kept (table in the movies README).
- 2026-12-27 T4: BLOCKED — needs the TV on: dictation, a refinement and «открой первый» by the owner. T5: BLOCKED — release after that.
- 2026-12-31 note: the Search code ships in the release made for the screensaver QR code (0.3.24); T4 still needs the owner's check on the TV.
