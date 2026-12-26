# Plan: Voice assistant in denopub (Android TV only)
plan-status: active

**Goal:** the owner asks for something to watch by voice, in Russian, on the Chromecast, and refines the answer in a dialogue.
**Done when:** on the Chromecast, "Что посмотреть с ребёнком про Новый год?", then "а поновее?", then
"открой первый" shows playable titles, narrows them, and opens the title card; proved by a screenshot per step.

## Design

- **Brain:** a new endpoint in the owner's movies service (`~/Projects/movies`, tanaev.dev/movies). It already knows his
  IMDb ratings and recommendations and already pairs with the TV by a device key. The Claude key lives only in that
  server's `.env`: never in the APK or the public repo.
- **Claude Messages API through the official Node SDK**, model `claude-opus-5-6` (needs Anthropic's 30-day data
  retention). Hosted on our own server, not as a Managed Agent: the tools have to run on the TV and in the movies
  service, and the TV should wait as little as possible.
- **What Claude can call** (changed 2026-12-26): only server tools, `discover` (IMDb advanced search) and `my_recommendations`. The TV
  runs nothing for Claude: it sends what is on screen and what is being watched, gets up to 15 checked titles and shows those kino.pub
  has (`Recommender.kinopubFor`). Why: no extra round trips while the owner waits, and it can be tested without a TV.
- **Ratings:** IMDb only (owner, 2026-12-26: he does not trust Кинопоиск ratings).
- **One search box** (owner, 2026-12-26): Search is the assistant. A title shows catalogue matches, a wish goes to Claude, the next
  phrase continues the dialogue. Voice = holding 🎤 in the field (TV keyboard), no microphone code of ours.
- **Answers:** one or two sentences plus up to 8 posters: year, IMDb rating, a one-line reason. Only
  titles found on kino.pub are shown. Watched ones are marked and left out unless asked for.
- **Actions:** open a title card. It never plays, rates, marks watched or edits lists by itself.
- **Dialogue:** the server keeps the conversation until the screen is closed or 30 minutes pass.

## Known and unknown

- Chromecast: Google's recogniser (`KatnissRecognitionService`) is installed. Unproven: that it accepts Russian from our
  app through the remote's microphone. Google keeps the Assistant button, so the entry is a button on Home and in Search.
- Samsung: out of scope (owner, 2026-12-26: "Давай не будем ничего для Tizen делать"). No assistant in Natapub, and no
  phone-as-microphone fallback.

### Task 1: Prove voice input on the Chromecast
- Do: a debug-only screen in denopub that starts `SpeechRecognizer` with `ru-RU` and prints partial and final text.
  Try the recogniser activity too if the service refuses.
- Done when: a spoken Russian sentence appears as text, or both ways are shown not to work.
- Verify: `adb -s <tv> logcat -d -s denopub | grep "voice: final"`

### Task 2: Assistant endpoint in the movies service
- Do: `src/assistant.js` + `POST /api/assistant` in `~/Projects/movies`: the two tools above, device key
  required (`x-imdb-user` + `x-rate-key`), a daily request limit, token use logged per question.
- Done when: a text question returns titles with IMDb ids and reasons, a second question refines the first, and a
  request without a device key gets 403 `DEVICE`.
- Verify: `cd ~/Projects/movies && npm test && bin/probe`

### Task 3: Quality and cost check before any TV screen
- Do: `test/assistant-questions.json` with 12 questions (the owner's three examples, refinements, "открой …", a title
  that does not exist). Run them, record answer, time to first text, total time and cost at effort `low` and `medium`.
- Done when: a table with both efforts is in the movies README and one effort is chosen from it.
- Verify: `grep -n "Assistant check" ~/Projects/movies/README.md`

### Task 4: Search with Claude in denopub
- Do: a bigger «Поиск» on Home; `ui/search/` with one field for typing and voice, catalogue matches for a title, Claude's short
  answer with a poster row for a wish, and the dialogue going on in the same field.
- Done when: the three-step dialogue from "Done when" works on the Chromecast.
- Open: how Gboard delivers dictated text (log `onValueChange` once); 🎤 needs the field focused, so the answer must fit above the
  keyboard; Claude is called on 🔍 and after dictation, never on a typing pause; read timeout 90 s for this call.
- Verify: `adb -s <tv> logcat -d -s denopub | grep "assistant:"` and a screenshot per step

### Task 5: Docs, release
- Do: `docs/assistant.md`, one line in `CLAUDE.md`, gotchas; release denopub.
- Done when: the released version runs on the Chromecast.
- Verify: `bin/probe`
