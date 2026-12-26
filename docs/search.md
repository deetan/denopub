# Search with Claude (Android TV only)

One box for everything (owner, 2026-12-26). `ui/search/SearchViewModel.kt` holds the logic, `SearchScreen.kt` draws it,
`data/api/Assistant.kt` is the client, the brain is `POST /api/assistant` in the movies service (repo `deetan/movies`, README → API).

- **Typed text** searches kino.pub 400 ms after the last key. It never calls Claude.
- **A dictated phrase** (hold 🎤 with the box focused; whole words landing at once, `isDictated`) goes to Claude 1.2 s after the text rests.
  **🔍 on the keyboard** sends typed text to Claude too.
- **Answers**: `title` → catalogue search by the name Claude heard; `recommend` → its titles mapped to kino.pub
  (`Recommender.kinopubFor`), up to 12, missing ones left out; `open` → that poster's card; `chat` → text, the posters stay.
- **Dialogue**: the next phrase continues the conversation and carries the titles on screen. Leaving Search ends it.
- **Ratings** are IMDb's only. The server takes them from IMDb, never from Claude.
- **Focus**: Claude's posters take the focus and the keyboard closes; ↑ returns to the box. 🎤 outside the box is Google's Assistant.
- **Time**: 10-14 s for recommendations, 3-5 s for a title or «открой первый» (measured 2026-12-26).
- **No answer** (no network, no Claude login, limit): the reason is shown and the phrase is searched in the catalogue.
- The TV is let in by its IMDb rating device key (`LocalPrefs.rateKey`). Claude runs on the server on the owner's subscription
  (`claude-accounts` repo: work/personal switch and failover); no API key exists.
- Log: `assistant:` lines (lengths, counts and times; never the text). Tests: `SearchViewModelTest`.
