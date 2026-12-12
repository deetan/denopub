// Port of data/Repository.kt: kino.pub is the source of truth; local stamps only fill its gaps.
import { kp } from '../api/kinopub';
import { isSerial } from '../api/models';
import type { HistoryEntry, Item, Video, WatchingInfo, WatchingVideo } from '../api/models';
import { log } from '../log';
import { prefs } from './prefs';

export interface ResumeTarget {
  itemId: number;
  season: number | null; // null for movies
  episode: number; // episode number, or part number for movies
  startSec: number;
}

export interface ContinueEntry {
  itemId: number;
  title: string;
  poster: string | null;
  /** poster is kino.pub's 16:9 "wide" image (the home bar tile's ratio); else a 2:3 poster. */
  posterWide?: boolean;
  isSerial: boolean;
  target: ResumeTarget;
  durationSec: number;
  newEpisodes: number;
  remainingEpisodes: number;
  isKids: boolean;
  lastActivityMs: number;
}

export interface WishlistEntry { item: Item; isNew: boolean }

export interface HomeData {
  continueWatching: ContinueEntry[];
  wishlist: WishlistEntry[];
  freshMovies: Item[];
  freshSerials: Item[];
  hot: Item[];
  /** Films from this year and last with IMDb ≥ 7 (Home row "IMDb 7+"). Absent in older caches. */
  goodRecent?: Item[];
  /** kino.pub `items/similar` of the last titles watched ("Similar to recent"). Absent in older caches. */
  similar?: SimilarEntry[];
  /** The account's other bookmark folders (e.g. "AV", the kid's list), one Home row each. */
  lists?: BookmarkList[];
}

/** A kino.pub bookmark folder other than the wishlist. */
export interface BookmarkList { id: number; title: string; items: Item[] }

/** A recommended film and the recent title it came from (shown as the caption: «like X»). */
export interface SimilarEntry { item: Item; because: string }

export const episodeLabel = (e: ContinueEntry): string | null =>
  e.target.season != null ? 'S' + e.target.season + '·E' + e.target.episode : null;
export const progressOf = (e: ContinueEntry): number => (e.durationSec > 0 ? e.target.startSec / e.durationSec : 0);

export const continueAdult = (d: HomeData) => d.continueWatching.filter((e) => !e.isKids);
export const continueSerials = (d: HomeData) => continueAdult(d).filter((e) => e.isSerial);
export const continueMovies = (d: HomeData) => continueAdult(d).filter((e) => !e.isSerial);
export const continueKids = (d: HomeData) => d.continueWatching.filter((e) => e.isKids);

/** Kids row: animation and children's genres ("Семейный" and "Аниме" deliberately not). */
export function isKidsContent(item: Item): boolean {
  return (item.genres || []).some((g) => {
    const t = (g.title || '').toLowerCase();
    return t.indexOf('мульт') === 0 || t.indexOf('детск') === 0;
  });
}

const DAY = 24 * 3600 * 1000;
const MID_ONLY_MAX_AGE_MS = 120 * DAY;
const WISHLIST_TITLE = 'Wishlist';
// In priority order. Natapub's kino.pub account keeps its to-watch list in "watch" (owner, 2026-11-21);
// the Android names follow, and "Wishlist" is created only if none exists.
const WISHLIST_NAMES = ['watch', 'wishlist', 'хочу посмотреть', 'посмотреть'];

const maxOf = (xs: number[]) => xs.reduce((a, b) => (b > a ? b : a), 0);

function concat<T>(lists: T[][]): T[] {
  return ([] as T[]).concat.apply([], lists);
}

export function cachedHome(): HomeData | null {
  return prefs.cache<HomeData>('home');
}

/**
 * A part that fails — or comes back empty (a sleeping TV's dead network looks like that) — keeps
 * its previous content.
 */
export async function home(): Promise<HomeData> {
  const prev = cachedHome();
  async function part<T>(old: T[] | undefined, load: () => Promise<T[]>, name: string): Promise<T[]> {
    try {
      const v = await load();
      if (v.length) return v;
    } catch (e) {
      log('home: ' + name + ' failed:', (e as Error).message);
    }
    return old || [];
  }
  const simP = part(prev ? prev.similar : undefined, () => similarRecent(), 'similar');
  const listsP = part(prev ? prev.lists : undefined, () => otherLists(), 'lists');
  const r = await Promise.all([
    part(prev ? prev.continueWatching : undefined, () => continueWatching(), 'continue'),
    part(prev ? prev.wishlist : undefined, () => wishlist(), 'wishlist'),
    part(prev ? prev.freshMovies : undefined, () => kp.fresh('movie').then((x) => x.items || []), 'fresh movies'),
    part(prev ? prev.freshSerials : undefined, () => kp.fresh('serial').then((x) => x.items || []), 'fresh serials'),
    part(prev ? prev.hot : undefined, () => kp.hot('movie').then((x) => x.items || []), 'hot'),
  ]);
  const sim = await simP;
  const lists = await listsP;
  // "Last 2 years' best" loads apart (refreshGoodPool): up to 40 pages must not hold up the rows.
  const latest = cachedHome();
  const good = goodPool || (latest && latest.goodRecent) || (prev && prev.goodRecent) || [];
  const d: HomeData = { continueWatching: r[0], wishlist: r[1], freshMovies: r[2], freshSerials: r[3], hot: r[4], goodRecent: good, similar: sim, lists };
  prefs.saveCache('home', slimHome(d));
  return d;
}

let goodPool: Item[] | null = null;
let goodPoolAt = 0;
let goodLoading: Promise<Item[]> | null = null;
const GOOD_TTL_MS = 6 * 3600 * 1000;

/**
 * Loads the "Last 2 years' best" pool in the background (at most every 6 h) and patches it into the
 * cached Home. A failed or empty load keeps the previous pool (R6). Resolves to the current pool.
 */
export function refreshGoodPool(): Promise<Item[]> {
  if (goodPool && Date.now() - goodPoolAt < GOOD_TTL_MS) return Promise.resolve(goodPool);
  if (goodLoading) return goodLoading;
  const c = cachedHome();
  const old = goodPool || (c && c.goodRecent) || [];
  goodLoading = goodRecent().then((pool) => {
    if (!pool.length) return old;
    goodPool = pool;
    goodPoolAt = Date.now();
    const cur = cachedHome();
    if (cur) prefs.saveCache('home', slimHome(Object.assign({}, cur, { goodRecent: pool })));
    return pool;
  }, (e) => {
    log('good recent: failed', (e as Error).message);
    return old;
  }).then((p) => {
    goodLoading = null;
    return p;
  });
  return goodLoading;
}

/** One screenful of the pool: batch [index] of [perRow], wrapping; the last one may be short. */
export function goodBatch(pool: Item[], index: number, perRow = GOOD_PER_ROW): Item[] {
  if (!pool.length) return [];
  const batches = Math.ceil(pool.length / perRow);
  const b = ((index % batches) + batches) % batches;
  return pool.slice(b * perRow, b * perRow + perRow);
}

/** Cached Home without the heavy item fields (localStorage is small). */
function slimHome(d: HomeData): HomeData {
  const slim = (it: Item): Item => ({
    id: it.id, title: it.title, type: it.type, year: it.year, posters: it.posters,
    imdb_rating: it.imdb_rating,
    // isSerial() also reads seasons; keep the answer in `type` for items that lack one.
    ...(isSerial(it) && !it.type ? { type: 'serial' } : {}),
  });
  return {
    continueWatching: d.continueWatching,
    wishlist: d.wishlist.map((w) => ({ item: slim(w.item), isNew: w.isNew })),
    freshMovies: d.freshMovies.map(slim),
    freshSerials: d.freshSerials.map(slim),
    hot: d.hot.map(slim),
    goodRecent: (d.goodRecent || []).map(slim),
    similar: (d.similar || []).map((x) => ({ item: slim(x.item), because: x.because })),
    lists: (d.lists || []).map((l) => ({ id: l.id, title: l.title, items: l.items.map(slim) })),
  };
}

const GOOD_MIN_IMDB = 7;
const GOOD_MIN_VOTES = 1000; // a 9.1 from 40 votes is noise
const GOOD_PAGES = 40; // × 50: a safety stop; with conditions[] honoured there are far fewer
/** Cards on screen at once: Android's recommendation rows show 20. */
export const GOOD_PER_ROW = 20;

/**
 * Years of the row (owner, 2026-12-12): January–April the last two full years plus this one (the new
 * year has few films yet), from May on last year and this one.
 */
export function goodYears(now: Date = new Date()): { from: number; to: number } {
  const y = now.getFullYear();
  return { from: now.getMonth() < 4 ? y - 2 : y - 1, to: y };
}

/**
 * Every film of goodYears() with IMDb ≥ 7, best first — the whole pool, no cap. Asks kino.pub to
 * filter (`conditions[]=imdb_rating>=7`, UNVERIFIED) but filters again here; reads every page up
 * to GOOD_PAGES. Drops films removed with "Remove from list" and anything watched or started
 * (history 2 pages + unfinished films + local stamps, as similarRecent does).
 */
export async function goodRecent(): Promise<Item[]> {
  const { from, to } = goodYears();
  const q = { type: 'movie', year: from + '-' + to, 'conditions[]': 'imdb_rating>=' + GOOD_MIN_IMDB, sort: 'views-', perpage: 50 } as Record<string, string | number | undefined>;
  const kept: Item[] = [];
  const seen: Record<number, boolean> = {};
  let read = 0;
  let pagesRead = 0;
  for (let page = 1; page <= GOOD_PAGES; page++) {
    let r;
    try {
      r = await kp.items(Object.assign({}, q, { page }), true);
    } catch (e) {
      // Only a refusal (4xx) means "no conditions[] here"; a 502 / outage is just a failure.
      const code = (e as { code?: number }).code || 0;
      if (page === 1 && q['conditions[]'] && (code === 0 || (code >= 400 && code < 500))) {
        log('good recent: kino.pub refused conditions[] (' + (e as Error).message + '), filtering here only');
        q['conditions[]'] = undefined;
        page = 0;
        continue;
      }
      if (page === 1) throw e;
      log('good recent: page', page, 'failed (' + (e as Error).message + '), keeping what was read');
      break;
    }
    pagesRead = page;
    const items = r.items || [];
    read += items.length;
    items.forEach((it) => {
      if (seen[it.id] || isSerial(it)) return;
      seen[it.id] = true;
      const votes = it.imdb_votes || 0;
      if ((it.imdb_rating || 0) >= GOOD_MIN_IMDB && (it.year || 0) >= from && (votes === 0 || votes >= GOOD_MIN_VOTES)) kept.push(it);
    });
    const pages = r.pagination && r.pagination.total ? r.pagination.total : 1;
    if (!items.length || page >= pages) break;
  }
  kept.sort((a, b) => (b.imdb_rating || 0) - (a.imdb_rating || 0) || (b.imdb_votes || 0) - (a.imdb_votes || 0));
  const hidden = prefs.goodHidden();
  const [h1, h2, unfinished] = await Promise.all([
    kp.history(1).catch(() => [] as HistoryEntry[]),
    kp.history(2).catch(() => [] as HistoryEntry[]),
    kp.watchingMovies().catch(() => []),
  ]);
  const touched: Record<number, boolean> = {};
  h1.concat(h2).forEach((h) => (touched[h.item.id] = true));
  unfinished.forEach((m) => (touched[m.id] = true));
  Object.keys(prefs.startedAt()).concat(Object.keys(prefs.playedAt())).forEach((k) => (touched[+k] = true));
  const out = kept.filter((it) => hidden.indexOf(it.id) < 0 && !touched[it.id]);
  log('good recent: ' + from + '-' + to + ' pages ' + pagesRead + ', read ' + read + ', kept ' + out.length +
    ' (watched/started ' + kept.filter((it) => touched[it.id]).length + ', hidden ' + kept.filter((it) => hidden.indexOf(it.id) >= 0).length + ')' +
    (out.length ? ', top ' + out[0].title + ' ' + out[0].imdb_rating : ''));
  return out;
}

const SIMILAR_SEEDS = 4;
const SIMILAR_PER_SEED = 12;
const SIMILAR_MIN_IMDB = 6.5;

/**
 * Port of Android's «Похоже на недавнее»: kino.pub `items/similar` for the last 4 distinct titles
 * in kino.pub history, films only, IMDb ≥ 6.5 (unknown counts as fine), interleaved by rank so
 * every seed gets a turn. Drops the seeds, anything in history (2 pages) and unfinished films.
 * Android also checks each pick with /watching; skipped here (40+ calls per Home load).
 */
export async function similarRecent(): Promise<SimilarEntry[]> {
  const [h1, h2, unfinished] = await Promise.all([
    kp.history(1),
    kp.history(2).catch(() => [] as HistoryEntry[]),
    kp.watchingMovies().catch(() => []),
  ]);
  const history = h1.concat(h2);
  const touched: Record<number, boolean> = {};
  history.forEach((h) => { touched[h.item.id] = true; });
  unfinished.forEach((m) => { touched[m.id] = true; });
  const seeds: Item[] = [];
  history.forEach((h) => {
    const it = h.item;
    if (seeds.length < SIMILAR_SEEDS && (it.type || '').toLowerCase() !== '3d' && !seeds.some((x) => x.id === it.id)) seeds.push(it);
  });
  const lists = await Promise.all(seeds.map((seed) =>
    kp.similar(seed.id).catch((e) => { log('similar ' + seed.id + ' failed: ' + (e as Error).message); return [] as Item[]; })
      .then((items) => items
        .filter((it) => (it.imdb_rating == null ? 7 : it.imdb_rating) >= SIMILAR_MIN_IMDB && (it.type || '').toLowerCase() !== '3d' && !isSerial(it))
        .slice(0, SIMILAR_PER_SEED)
        .map((item) => ({ item, because: displayName(seed.title) } as SimilarEntry)))));
  const out: SimilarEntry[] = [];
  const seen: Record<number, boolean> = {};
  for (let rank = 0; rank < SIMILAR_PER_SEED; rank++) {
    lists.forEach((l) => {
      const x = l[rank];
      if (!x || seen[x.item.id] || touched[x.item.id]) return;
      seen[x.item.id] = true;
      out.push(x);
    });
  }
  log('similar: seeds ' + seeds.map((x) => x.id).join(',') + ' -> ' + out.length);
  return out;
}

/** "Рус / Orig" → "Рус". */
const displayName = (title: string): string => title.split(' / ')[0].trim();

/**
 * Everything in progress, most recent first. History gives order and the last-touched episode;
 * /watching gives exact per-episode status to pick the resume point. Every candidate is checked
 * (a cap once dropped Peppa).
 */
export async function continueWatching(limit = 80): Promise<ContinueEntry[]> {
  // One binge can fill a whole history page, so read two.
  const [h1, h2, serials, movies] = await Promise.all([
    kp.history(1),
    kp.history(2).catch(() => [] as HistoryEntry[]),
    kp.watchingSerials(),
    kp.watchingMovies(),
  ]);
  const history = h1.concat(h2);

  const newCounts: Record<number, number> = {};
  serials.forEach((s) => (newCounts[s.id] = s.new || 0));

  const lastWatchedMs: Record<number, number> = {};
  history.forEach((h) => {
    lastWatchedMs[h.item.id] = Math.max(lastWatchedMs[h.item.id] || 0, h.last_seen * 1000);
  });
  const now = Date.now();
  const startedAll = prefs.startedAt();
  const started: Record<string, number> = {};
  Object.keys(startedAll).forEach((k) => {
    if (now - startedAll[k] < 30 * DAY) started[k] = startedAll[k];
  });
  const played = prefs.playedAt();
  const recency = (id: number) => Math.max(lastWatchedMs[id] || 0, started[id] || 0, played[id] || 0);

  const listed: Record<number, Item> = {};
  serials.forEach((s) => (listed[s.id] = { id: s.id, title: s.title, type: s.type, posters: s.posters }));
  movies.forEach((m) => (listed[m.id] = { id: m.id, title: m.title, type: m.type, posters: m.posters }));

  const order: number[] = [];
  const candidates: Record<number, Item> = {};
  const put = (it: Item) => {
    if (candidates[it.id]) return false;
    candidates[it.id] = it;
    order.push(it.id);
    return true;
  };
  // Started / played titles first, so a fresh "Начал смотреть" is never cut by the limit.
  const local = Object.keys(played).concat(Object.keys(started)).map(Number);
  for (const id of local) {
    if (candidates[id]) continue;
    const it = listed[id] || (await kp.item(id, true).catch(() => null));
    if (it) put(it);
  }
  history.forEach((h) => put(h.item));
  serials.filter((s) => s.subscribed).forEach((s) => put(listed[s.id]));
  movies.forEach((m) => put(listed[m.id]));
  // Unsubscribed serials only with a half-watched episode touched in the last 120 days.
  const midOnly: Record<number, boolean> = {};
  serials.filter((s) => !s.subscribed).forEach((s) => {
    if (put(listed[s.id])) midOnly[s.id] = true;
  });

  const kids = prefs.kidsFlags();
  log('continue:', order.length, 'candidates:', order.map((id) => id + ':' + candidates[id].title.substr(0, 16)).join(', '));

  const updated: Record<number, number> = {};
  const failedIds: number[] = [];
  const results = await Promise.all(order.slice(0, limit).map(async (id) => {
    const item = candidates[id];
    try {
      const info = await kp.watching(id, true);
      const updatedMs = maxOf(concat(info.seasons.map((s) => s.episodes)).concat(info.videos)
        .map((v) => (v.updated || 0) * 1000));
      updated[id] = updatedMs;
      const stale = midOnly[id] && now - updatedMs > MID_ONLY_MAX_AGE_MS;
      const e = stale ? null : resumeEntry(item, info, newCounts[id] || 0, !!(started[id] || played[id]), !!midOnly[id]);
      if (!e) {
        log('continue: dropped', id, item.title, '(nothing to resume)');
        return null;
      }
      e.isKids = kids[id] === true;
      e.lastActivityMs = Math.max(recency(id), updatedMs);
      return e;
    } catch (err) {
      log('continue: failed', id, item.title, (err as Error).message.substr(0, 200));
      failedIds.push(id);
      return null;
    }
  }));
  const list = results.filter((e): e is ContinueEntry => e != null);
  // R6, partial failure (kino.pub 502 to 37 of 38 checks once left one title on the row): a title
  // whose check failed keeps its entry from the cached Home; none at all loaded = empty, and home()
  // keeps the whole previous row.
  if (list.length && failedIds.length) {
    const have: Record<number, boolean> = {};
    list.forEach((e) => (have[e.itemId] = true));
    const prev = cachedHome();
    const kept = (prev ? prev.continueWatching : []).filter((e) => failedIds.indexOf(e.itemId) >= 0 && !have[e.itemId])
      .map((e) => Object.assign({}, e, { lastActivityMs: Math.max(e.lastActivityMs || 0, recency(e.itemId)) }));
    log('continue: kept', kept.length, 'previous entries for failed checks');
    kept.forEach((e) => list.push(e));
  }
  // Stable sort, newest first; untimed keep candidate order.
  const idx: Record<number, number> = {};
  list.forEach((e, i) => (idx[e.itemId] = i));
  list.sort((a, b) => b.lastActivityMs - a.lastActivityMs || idx[a.itemId] - idx[b.itemId]);
  return list;
}

/** Titles in [entries] not yet classified as kids/adult. */
/**
 * A title's resume point as of now (the home bar tiles carry the one from when they were set; the
 * owner may have watched on in denopub since). Same rule as Continue, as if started here.
 */
export async function resumeFor(itemId: number): Promise<ResumeTarget | null> {
  const info = await kp.watching(itemId, true);
  const e = resumeEntry({ id: itemId, title: '', posters: {} } as unknown as Item, info, 0, true, false);
  return e ? e.target : null;
}

export function unclassified(entries: ContinueEntry[]): number[] {
  const known = prefs.kidsFlags();
  return entries.map((e) => e.itemId).filter((id) => known[id] === undefined);
}

/** Fetches genres for [ids] (background lane) and stores the verdict; returns kids' ids. */
export async function classifyKids(ids: number[]): Promise<number[]> {
  const flags: Record<string, boolean> = {};
  await Promise.all(ids.map((id) => kp.item(id, true).then((it) => (flags[id] = isKidsContent(it))).catch(() => null)));
  prefs.saveKidsFlags(flags);
  return Object.keys(flags).filter((k) => flags[k]).map(Number);
}

/**
 * [explicit]: started here ("Начал смотреть" or played). Then a title with no progress still gets
 * a card, from its first unwatched part/episode.
 */
function resumeEntry(item: Item, info: WatchingInfo, newEpisodes: number, explicit: boolean, midEpisodeOnly: boolean): ContinueEntry | null {
  const p = item.posters || {};
  const poster = p.wide || p.big || p.medium || null;
  const base = { itemId: item.id, title: item.title, poster, posterWide: !!p.wide, isKids: false, lastActivityMs: 0 };
  if (info.seasons.length) {
    const flat: [number, WatchingVideo][] = [];
    info.seasons.slice().sort((a, b) => a.number - b.number).forEach((s) => {
      s.episodes.slice().sort((a, b) => a.number - b.number).forEach((e) => flat.push([s.number, e]));
    });
    // marktime stores time without touching status: "in progress" = time > 0, status != 1.
    let lastTouched = -1;
    flat.forEach(([, e], i) => {
      if (e.status === 1 || e.time > 0) lastTouched = i;
    });
    if (lastTouched < 0 && !explicit && newEpisodes === 0) return null;
    if (midEpisodeOnly && !flat.some(([, e]) => e.time > 0 && e.status !== 1)) return null;
    const next = flat.slice(Math.max(lastTouched, 0)).filter(([, e]) => e.status !== 1)[0];
    if (!next) return null;
    const [season, ep] = next;
    return Object.assign(base, {
      isSerial: true,
      target: { itemId: item.id, season, episode: ep.number, startSec: ep.time },
      durationSec: ep.duration,
      newEpisodes,
      remainingEpisodes: flat.filter(([, e]) => e.status !== 1).length,
    });
  }
  const part = info.videos.filter((v) => v.status !== 1 && (v.status === 0 || v.time > 0))[0]
    || info.videos.filter((v) => explicit && v.status !== 1)[0];
  if (!part) return null;
  return Object.assign(base, {
    isSerial: false,
    target: { itemId: item.id, season: null, episode: part.number, startSec: part.time },
    durationSec: part.duration,
    newEpisodes: 0,
    remainingEpisodes: 0,
  });
}

// ---------- wishlist = a kino.pub bookmark folder ----------

let wishlistFolderId: number | null = null;
let wishlistFolderInfo = '';

async function wishlistFolder(): Promise<number> {
  if (wishlistFolderId != null) return wishlistFolderId;
  const folders = await kp.bookmarkFolders();
  const found = WISHLIST_NAMES.map((n) => folders.filter((f) => f.title.trim().toLowerCase() === n)[0])
    .filter((f) => !!f)[0];
  let id = found ? found.id : null;
  if (id == null) {
    const created = await kp.createBookmarkFolder(WISHLIST_TITLE);
    id = created ? created.id : (await kp.bookmarkFolders()).filter((f) => f.title === WISHLIST_TITLE)[0].id;
  }
  wishlistFolderId = id;
  // Same matching as Android; the account may simply have no such folder yet (then it is created).
  wishlistFolderInfo = (found ? '"' + found.title + '" count ' + (found.count != null ? found.count : '?') : '(created)') +
    '; all folders: ' + folders.map((f) => '"' + f.title + '" ' + (f.count != null ? f.count : '?')).join(', ');
  return id;
}

export async function wishlist(): Promise<WishlistEntry[]> {
  const folder = await wishlistFolder();
  const items = await kp.bookmarkItems(folder);
  log('wishlist: folder', folder, wishlistFolderInfo, '-> returned', items.length, 'items');
  const seen = prefs.seenWishlist();
  return items.map((item) => ({ item, isNew: seen.indexOf(item.id) < 0 }));
}

/**
 * Every bookmark folder except the wishlist, in kino.pub's order, each with its items (Nata
 * 2026-12-11: her kid's list "AV" must stay apart from "watch"). Empty folders are skipped.
 */
export async function otherLists(): Promise<BookmarkList[]> {
  const wish = await wishlistFolder();
  const folders = (await kp.bookmarkFolders()).filter((f) => f.id !== wish && f.count !== 0 && !spareWishlist(f.title));
  const lists = await Promise.all(folders.map(async (f) => ({ id: f.id, title: f.title.trim(), items: await kp.bookmarkItems(f.id) })));
  log('lists: ' + lists.map((l) => '"' + l.title + '" ' + l.items.length).join(', '));
  return lists.filter((l) => l.items.length > 0);
}

/** Remove from any bookmark folder; kino.pub can hold an item twice, so repeat until it's gone. */
export async function removeFromFolder(id: number, folder: number): Promise<void> {
  for (let i = 0; i < 4; i++) {
    await kp.removeBookmark(id, folder);
    if (!(await kp.itemFolders(id)).some((f) => f.id === folder)) return;
  }
  log('lists:', id, 'still in folder', folder, 'after removal');
}

/**
 * Another folder with a wishlist name (e.g. "Wishlist" made by an early Natapub before it read
 * "watch"; Nata 2026-12-11 saw it as a second wishlist holding only «Маска»): not a list of its own.
 */
const spareWishlist = (title: string): boolean => WISHLIST_NAMES.indexOf(title.trim().toLowerCase()) >= 0;

/** A bookmark folder and whether this title is in it (the title card's list picker). */
export interface ListState { id: number; title: string; inIt: boolean }

/** Every bookmark folder, the wishlist first, with this title's membership. */
export async function listsFor(itemId: number): Promise<ListState[]> {
  const wish = await wishlistFolder();
  const [folders, mine] = await Promise.all([kp.bookmarkFolders(), kp.itemFolders(itemId)]);
  const inIt: Record<number, boolean> = {};
  mine.forEach((f) => { inIt[f.id] = true; });
  // A spare wishlist-named folder stays only while this title is in it, so it can be taken out.
  const all = folders.filter((f) => f.id === wish || !spareWishlist(f.title) || inIt[f.id])
    .map((f) => ({ id: f.id, title: f.title.trim(), inIt: !!inIt[f.id] }));
  return all.filter((f) => f.id === wish).concat(all.filter((f) => f.id !== wish));
}

/** Add to / remove from any bookmark folder. */
export async function setInList(itemId: number, folder: number, on: boolean): Promise<void> {
  if (!on) return removeFromFolder(itemId, folder);
  if (!(await kp.itemFolders(itemId)).some((f) => f.id === folder)) await kp.addBookmark(itemId, folder);
}

export async function isInWishlist(id: number): Promise<boolean> {
  const folder = await wishlistFolder();
  return (await kp.itemFolders(id)).some((f) => f.id === folder);
}

/** Returns the new state. kino.pub can hold an item twice: remove until it's gone. */
export async function setWishlisted(id: number, on: boolean): Promise<boolean> {
  const folder = await wishlistFolder();
  const inIt = async () => (await kp.itemFolders(id)).some((f) => f.id === folder);
  if (on) {
    if (!(await inIt())) await kp.addBookmark(id, folder);
    return true;
  }
  for (let i = 0; i < 4; i++) {
    await kp.removeBookmark(id, folder);
    if (!(await inIt())) return false;
  }
  log('wishlist:', id, 'still in folder', folder, 'after removal');
  return inIt();
}

// ---------- details / playback ----------

export function video(item: Item, season: number | null, episode: number): Video | null {
  if (season == null) {
    const vs = item.videos || [];
    return vs.filter((v) => v.number === episode)[0] || vs[0] || null;
  }
  const s = (item.seasons || []).filter((x) => x.number === season)[0];
  return s ? s.episodes.filter((e) => e.number === episode)[0] || null : null;
}

/** Every episode in order across seasons (or the parts of a movie). */
export function flatEpisodes(item: Item): [number | null, Video][] {
  if ((item.seasons || []).length) {
    const out: [number | null, Video][] = [];
    (item.seasons || []).slice().sort((a, b) => a.number - b.number).forEach((s) => {
      s.episodes.slice().sort((a, b) => a.number - b.number).forEach((v) => out.push([s.number, v]));
    });
    return out;
  }
  return (item.videos || []).slice().sort((a, b) => a.number - b.number).map((v) => [null, v] as [number | null, Video]);
}

/** The episode after (season, episode), crossing season boundaries. */
export function nextOf(item: Item, season: number | null, episode: number): [number | null, number] | null {
  if (season == null) {
    const v = (item.videos || []).filter((x) => x.number === episode + 1)[0];
    return v ? [null, v.number] : null;
  }
  const flat = flatEpisodes(item);
  for (let i = 0; i < flat.length - 1; i++) {
    if (flat[i][0] === season && flat[i][1].number === episode) return [flat[i + 1][0], flat[i + 1][1].number];
  }
  return null;
}

// ---------- user actions (all written to kino.pub) ----------

export const setEpisodeWatched = (id: number, season: number | null, episode: number, watched: boolean) =>
  kp.setWatched(id, watched, season, episode);

export const setSeasonWatched = (id: number, season: number, watched: boolean) => kp.setWatched(id, watched, season, null);

/** Whole title: every season of a serial, every part of a movie. */
export async function setItemWatched(item: Item, watched: boolean): Promise<void> {
  if ((item.seasons || []).length) {
    for (const s of item.seasons || []) await kp.setWatched(item.id, watched, s.number, null);
  } else {
    for (const v of item.videos || []) await kp.setWatched(item.id, watched, null, v.number);
  }
}

/**
 * "Начал смотреть": serials → kino.pub "Я смотрю"; movies → a 1-second mark plus the local stamp
 * (kino.pub ignores a 1-second marktime, the stamp is what makes it show).
 */
export async function setWatching(item: Item, on: boolean): Promise<boolean> {
  prefs.markStarted(item.id, on);
  if (isSerial(item)) {
    const now = item.in_watchlist === true;
    return now !== on ? kp.toggleWatchlist(item.id) : now;
  }
  const v = (item.videos || [])[0];
  if (on) await kp.markTime(item.id, v ? v.number : 1, 1, null);
  else await kp.clearHistory(item.id);
  return on;
}

/** Drop from Continue on kino.pub: clear history and unsubscribe a serial. */
export async function removeFromContinue(id: number): Promise<void> {
  prefs.markStarted(id, false);
  prefs.markPlayed(id, false);
  await kp.clearHistory(id);
  try {
    const item = await kp.item(id);
    if (isSerial(item) && item.in_watchlist === true) await kp.toggleWatchlist(id);
  } catch (e) {
    log('removeFromContinue: unsubscribe failed', (e as Error).message);
  }
}

// ---------- search ----------

/** kino.pub search; 3D releases are separate items (type "3D") the owner never wants on the TV. */
export async function search(query: string, type: 'movie' | 'serial' | null): Promise<Item[]> {
  const items = await kp.search(query);
  return items.filter((it) => {
    const is3d = (it.type || '').toLowerCase() === '3d';
    if (is3d) log('search: hid 3D', it.id, it.title);
    if (is3d) return false;
    if (type === 'serial') return isSerial(it);
    if (type === 'movie') return !isSerial(it);
    return true;
  });
}
