// Every piece of UI copy in one place (owner, 2026-11-21: Natapub's interface is in English,
// unlike denopub's Russian). Content from kino.pub stays as the API gives it, except titles: see
// displayTitle() in format.ts.

/** English plural: plural(1, 'episode') → "episode", plural(4, 'episode') → "episodes". */
export function plural(n: number, one: string, many = one + 's'): string {
  return n === 1 ? one : many;
}

/** "45 min", "1 h 5 min". */
export function formatMinutes(sec: number): string {
  const m = Math.floor(sec / 60);
  return m >= 60 ? Math.floor(m / 60) + ' h ' + (m % 60) + ' min' : m + ' min';
}

export const S = {
  // Search
  search: 'Search',
  previewPaintings: 'Paintings', // first tile of the home bar row (src/preview.ts)
  previewContinue: 'Continue watching', // section title of the Continue tiles in the home bar row
  screensaver: 'Screensaver', // Home button that opens the paintings (Android «Картины»)
  searchHint: 'Movie or series title',
  searchAll: 'All',
  searchMovies: 'Movies',
  searchSeries: 'Series',
  searching: 'Searching…',
  nothingFound: 'Nothing found',

  // Login
  signIn: 'Sign in to kino.watch',
  openAndEnter: (uri: string) => 'Open ' + uri + ' and enter the code',
  error: (m: string) => 'Error: ' + m,

  // Errors from the network layer
  notResponding: (code: number) => 'kino.watch is not responding (HTTP ' + code + '), try again later',
  notRespondingTimeout: 'kino.watch is not responding (timeout)',
  tooManyRequests: 'kino.watch: too many requests, try again in a minute',
  badResponse: (path: string) => 'kino.watch: unexpected response (' + path + ')',
  noNetwork: (path: string) => 'No network (' + path + ')',
  failed: (m: string) => 'Failed: ' + m,

  // Home
  rowSeries: 'Series',
  rowMovies: 'Movies',
  rowKids: 'Kids',
  rowWishlist: 'Wishlist',
  rowNewMovies: 'New movies',
  rowNewSeries: 'New series',
  rowPopular: 'Popular',
  rowGoodRecent: "Last 2 years' best",
  goodHint: 'Watched films are hidden · long-press to remove from this list',
  goodRemove: 'Remove from list',
  goodRemoveHint: "don't show it here again",
  goodRestore: 'Back to list',
  removedBadge: 'REMOVED',
  more: 'More',
  rowSimilar: 'Similar to recent',
  likeTitle: (t: string) => 'like «' + t + '»',
  newCount: (n: number) => n + ' new',
  newEpisodes: (n: number) => '+' + n + ' new',
  timeLeft: (sec: number) => formatMinutes(sec) + ' left',
  nextEpisode: 'next episode',
  fromStart: 'from the start',
  episodesAhead: (n: number) => n + ' ' + plural(n, 'episode') + ' to go',
  newBadge: 'NEW',
  seriesTag: 'series',
  loading: 'Loading…',
  loadFailed: (m: string) => 'Failed to load: ' + m,
  empty: 'Nothing here',
  pressBackAgain: 'Press Back again to exit',

  // Menus and their confirmations
  openCard: 'Open title',
  addToWishlist: 'Add to wishlist',
  removeFromWishlist: 'Remove from wishlist',
  removeFromList: (t: string) => 'Remove from «' + t + '»',
  addedToList: (t: string) => 'Added to «' + t + '»',
  listsTitle: (t: string) => 'Lists · ' + t,
  listItem: (t: string, inIt: boolean) => (inIt ? '✓  ' : '+  ') + t,
  listHint: (inIt: boolean) => (inIt ? 'OK removes it from this list' : 'OK adds it to this list'),
  inLists: (ts: string[]) => 'In ' + ts.map((t) => '«' + t + '»').join(', ') + ' ✓',
  toLists: 'Add to list…',
  lists: 'Lists…',
  removedFromList: (t: string) => 'Removed from «' + t + '»',
  startedWatching: 'Started watching',
  startedWatchingHint: 'add to Continue',
  markWatched: 'Mark watched',
  markEpisodeWatched: (ep: string) => 'Mark ' + ep + ' watched',
  markEpisodeWatchedHint: 'continue with the next one',
  markSeriesWatched: 'Mark the whole series watched',
  removeFromContinue: 'Remove from Continue',
  removeFromContinueHint: 'clears the history on kino.watch',
  addedToWishlist: 'Added to wishlist',
  removedFromWishlist: 'Removed from wishlist',
  addedToContinue: 'Added to Continue',
  removedFromContinue: 'Removed from Continue',
  markedWatched: 'Marked watched',
  unmarked: 'Unmarked',

  // Title card
  notResponding0: 'kino.watch is not responding',
  retrying: 'Retrying by itself…',
  retry: 'Retry',
  kp: 'KP',
  play: 'Play',
  playEp: (s: number, e: number) => 'Play S' + s + '·E' + e,
  resumeEp: (s: number, e: number, sec: number) => 'Resume S' + s + '·E' + e + ' at ' + formatMinutes(sec),
  resumeAt: (sec: number) => 'Resume at ' + formatMinutes(sec),
  inWishlist: 'In wishlist ✓',
  toWishlist: 'Wishlist',
  watchingOn: 'Watching ✓',
  watchedOn: 'Watched ✓',
  season: (n: number) => 'Season ' + n,
  seasonProgress: (n: number, seen: number, all: number) => 'Season ' + n + ' · ' + seen + '/' + all,
  here: '▶ here',
  seasonWatched: (n: number) => 'Season ' + n + ' watched',
  seasonUnmarked: (n: number) => 'Season ' + n + ': unmarked',
  episodeWatched: (ep: string) => ep + ' watched',
  episodeUnmarked: (ep: string) => ep + ': unmarked',
  episode: (n: number) => 'Episode ' + n,
  upNext: 'NEXT',
  watched: 'watched',
  stoppedAt: (at: number, of: number) => 'stopped at ' + formatMinutes(at) + ' of ' + formatMinutes(of),
  similar: 'Similar',
  voiceovers: (xs: string[]) => 'Audio: ' + xs.join(' · '),
  originalAudio: 'Original',
  // kino.pub's Russian voiceover types; an unknown one is shown as it comes.
  voiceType: (ru: string) => {
    const t = ru.toLowerCase();
    if (t.indexOf('дубл') === 0) return 'Dubbed';
    if (t.indexOf('многоголос') === 0) return 'Multi-voice';
    if (t.indexOf('двухголос') === 0) return 'Two-voice';
    if (t.indexOf('одноголос') === 0) return 'Single-voice';
    if (t.indexOf('авторск') === 0) return 'Author’s';
    if (t.indexOf('оригинал') === 0) return 'Original';
    return ru;
  },

  // Player
  playbackError: (m: string) => 'Playback error: ' + m,
  noSuchEpisode: 'No such episode',
  noFiles: 'No files',
  errorCode: (c: number) => 'code ' + c,
  part: (n: number) => 'Part ' + n,
  subtitlesN: (n: number) => 'Subtitles ' + n,
  trackN: (n: number) => 'Track ' + n,
  off: 'Off',
  mono: 'mono',
  stream: (mbps: string) => 'stream ' + mbps + ' Mbit/s',
  network: (mbps: number) => 'network ' + mbps + ' Mbit/s',
  buffer: (s: number) => 'buffer ' + s + ' s',
  now: 'Now',
  previous: '‹ Previous',
  pauseBtn: '❚❚  Pause',
  playBtn: '▶  Play',
  next: 'Next ›',
  rowEpisodes: 'Episodes',
  rowAllEpisodes: 'All episodes',
  rowAudio: 'Audio',
  rowSubtitles: 'Subtitles',
  rowQuality: 'Quality',
  skipRecap: 'Skip recap',
  skipIntro: 'Skip intro',
  skipCredits: 'Skip credits',
  skipToNext: 'Next episode ›',
  finishFilm: 'Finish watching',
  sec: (n: number | string) => n + ' s',
  min: (n: number) => n + ' min',
  minSec: (m: number, s: number) => m + ' min ' + s + ' s',
  halfSec: '0.5 s',

  // Paintings screensaver: weather band (src/art). Must fit one 1080p row with the clock.
  wxNow: 'Now',
  // Tomorrow's first cell is labelled with the weekday ("Sun morning"): "Tomorrow morning" overflowed.
  wxDay: (d: number, part: string) => ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'][d] + ' ' + part,
  wxMorning: 'morning',
  wxAfternoon: 'afternoon',
  wxEvening: 'evening',
  wxWind: (speed: string, dir: string) => '💨 ' + speed + ' m/s' + (dir ? ' ' + dir : ''),
  wxMm: (mm: number) => (mm >= 10 ? Math.round(mm) : mm.toFixed(1)) + ' mm',
  wxRain: (pct: number) => '☔' + Math.round(pct) + '%',
  wxHumidity: (pct: number) => '💧' + Math.round(pct) + '%',
  aqiGood: 'clean',
  aqiModerate: 'OK',
  aqiSensitive: 'so-so',
  aqiUnhealthy: 'bad',
  aqiVeryUnhealthy: 'very bad',
  aqiHazardous: 'hazardous',
};
