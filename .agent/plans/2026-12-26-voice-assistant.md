# Plan: Voice assistant in both apps
plan-status: draft

**Goal:** the owner asks for something to watch by voice, in Russian, on either TV, and refines the answer in a dialogue.
**Done when:** on the Chromecast and on the Samsung, "Что посмотреть с ребёнком про Новый год?", then "а поновее?", then
"открой первый" shows playable titles, narrows them, and opens the title card; proved by a screenshot per step.

## Design

- **Brain:** a new endpoint in the owner's movies service (`~/Projects/movies`, tanaev.dev/movies). It already knows his
  IMDb ratings and recommendations and already pairs with the TV by a device key. The Claude key lives only in that
  server's `.env`: never in the APK, the Samsung package or the public repo.
- **Claude Messages API through the official Node SDK**, model `claude-opus-5-6` (needs Anthropic's 30-day data
  retention). Hosted on our own server, not as a Managed Agent: the tools have to run on the TV and in the movies
  service, and the TV should wait as little as possible.
- **What Claude can call:** `imdb_search` and `my_ratings_and_recommendations` (server); `kinopub_search` and
  `continue_and_history` (run by the TV, which is the only side logged in to kino.pub).
- **Кинопоиск:** kino.pub gives its rating and id with every title (`docs/kinopub-api.md`), so no separate account or
  scraping. Reviews and Кинопоиск's own lists are out of scope.
- **Answers:** one or two sentences plus up to 8 posters: year, IMDb and Кинопоиск ratings, a one-line reason. Only
  titles found on kino.pub are shown. Watched ones are marked and left out unless asked for.
- **Actions:** open a title card. It never plays, rates, marks watched or edits lists by itself.
- **Dialogue:** the server keeps the conversation until the screen is closed or 30 minutes pass.

## Known and unknown

- Chromecast: Google's recogniser (`KatnissRecognitionService`) is installed. Unproven: that it accepts Russian from our
  app through the remote's microphone. Google keeps the Assistant button, so the entry is a button on Home and in Search.
- Samsung (2019, Tizen 5.0): Samsung documents voice *commands* (`webapis.voiceinteraction`) and a microphone API; no
  documentation found for free dictation. Fallback: a QR code opens a page on the phone, which does the dictation.

### Task 1: Prove voice input on the Chromecast
- Do: a debug-only screen in denopub that starts `SpeechRecognizer` with `ru-RU` and prints partial and final text.
  Try the recogniser activity too if the service refuses.
- Done when: a spoken Russian sentence appears as text, or both ways are shown not to work.
- Verify: `adb -s <tv> logcat -d -s denopub | grep "voice: final"`

### Task 2: Prove voice input on the Samsung
- Do: a test page in Natapub logs which of `webapis.microphone`, `webapis.voiceinteraction`, `getUserMedia` and the
  keyboard's own microphone exist and give Russian text or audio. If none does, choose the phone page.
- Done when: `tizen/natapub/README.md` says which way works on this TV, with the log line.
- Verify: `grep -n "Voice input" tizen/natapub/README.md`

### Task 3: Assistant endpoint in the movies service
- Do: `src/assistant.js` + `POST /api/assistant` in `~/Projects/movies`: streaming, the four tools above, device key
  required (`x-imdb-user` + `x-rate-key`), a daily request limit, token use logged per question.
- Done when: a text question returns titles with IMDb ids and reasons, a second question refines the first, and a
  request without a device key gets 401.
- Verify: `cd ~/Projects/movies && npm test && bin/probe`

### Task 4: Quality and cost check before any TV screen
- Do: `test/assistant-questions.json` with 12 questions (the owner's three examples, refinements, "открой …", a title
  that does not exist). Run them, record answer, time to first text, total time and cost at effort `low` and `medium`.
- Done when: a table with both efforts is in the movies README and one effort is chosen from it.
- Verify: `grep -n "Assistant check" ~/Projects/movies/README.md`

### Task 5: Assistant screen in denopub
- Do: `ui/assistant/` with the question as heard, the short answer, a poster row, a button to ask again, plus typed
  input. Entries on Home and in Search. Runs `kinopub_search` and `continue_and_history` for the server.
- Done when: the three-step dialogue from "Done when" works on the Chromecast.
- Verify: `adb -s <tv> logcat -d -s denopub | grep "assistant:"` and a screenshot per step

### Task 6: Assistant screen in Natapub
- Do: the same screen in English UI with the input chosen in Task 2; the TV is paired with the movies service first,
  since Natapub has no device key today.
- Done when: the same three-step dialogue works on the Samsung.
- Verify: `cd tizen/natapub && npm run typecheck`, and a photo or log from the TV

### Task 7: Docs, release
- Do: `docs/assistant.md`, one line in `CLAUDE.md`, gotchas; release denopub, deploy Natapub.
- Done when: the released version runs on both TVs.
- Verify: `bin/probe`
