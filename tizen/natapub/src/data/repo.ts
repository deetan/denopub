// Port of data/Repository.kt. Progress is local-first with kino.watch as its backup (positions.ts,
// owner 2026-12-13); watched status and the wishlist live on kino.watch.
import { apiEvents, kp } from '../api/kinopub';
import { isSerial } from '../api/models';
import type { HistoryEntry, Item, Video, WatchingInfo, WatchingVideo } from '../api/models';
import { log } from '../log';
import { prefs } from './prefs';
import { beats, label, overlayItem, overlayWatching, positions } from './positions';
import type { LocalPosition, LocalTitle } from './positions';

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
const UNSUBSCRIBED_MAX_AGE_MS = 120 * DAY;
const WISHLIST_TITLE = 'Wishlist';
// In priority order. Natapub's kino.pub account keeps its to-watch list in "watch" (owner, 2026-11-21);
// the Android names follow, and "Wishlist" is created only if none exists.
const WISHLIST_NAMES = ['watch', 'wishlist', 'хочу посмотреть', 'посмотреть'];

const maxOf = (xs: number[]) => xs.reduce((a, b) => (b > a ? b : a), 0);

function concat<T>(lists: T[][]): T[] {
  return ([] as T[]).concat.apply([], lists);
}

export function cachedHome(): HomeData | null {
  const h = prefs.cache<HomeData>('home');
  if (!h) return h;
  const cont: ContinueEntry[] = [];
  h.continueWatching.forEach((e) => {
    const o = overlayEntry(e);
    if (o) cont.push(o);
  });
  return Object.assign({}, h, { continueWatching: cont });
}

// ---------- just marked watched (owner, 2026-12-26) ----------

/**
 * Titles just marked watched: off Continue, "Last 2 years' best" and "Similar" from the press on,
 * whatever stale data lands meanwhile. A failed write, un-marking, "Started watching" or playing it
 * again takes the id out; a serial also leaves after the next Home load (it may get new episodes).
 */
const gone: Record<number, boolean> = {};
const goneSerials: Record<number, boolean> = {}; // accepted by kino.watch
function unhide(id: number): void {
  delete gone[id];
  delete goneSerials[id];
}

/** Home without those titles; the wishlist and other folders stay as they are. */
export function withoutGone(d: HomeData): HomeData {
  if (!Object.keys(gone).length) return d;
  return Object.assign({}, d, {
    continueWatching: d.continueWatching.filter((e) => !gone[e.itemId]),
    goodRecent: (d.goodRecent || []).filter((it) => !gone[it.id]),
    similar: (d.similar || []).filter((x) => !gone[x.item.id]),
  });
}

/** Patches the caches that would bring a watched title back: the cached Home (R6) and the pool (6 h). */
function patchWatched(id: number, isSer: boolean, watched: boolean): void {
  prefs.setWatchedHere(id, watched);
  if (!watched) return;
  gone[id] = true;
  if (goodPool) goodPool = goodPool.filter((x) => x.id !== id);
  const h = cachedHome();
  if (h) prefs.saveCache('home', slimHome(withoutGone(h)));
  if (isSer) goneSerials[id] = true;
}

/** From a Home card: hidden before the item itself is even read; back if the write fails. */
export async function markItemWatched(id: number): Promise<void> {
  gone[id] = true;
  try {
    await setItemWatched(await kp.item(id), true);
  } catch (e) {
    unhide(id);
    throw e;
  }
}

/** A film finished in the player: off the lists at once; the write is saveWatched's. */
export const filmFinished = (it: Item): void => patchWatched(it.id, false, true);

// ---------- progress: local first, kino.watch as backup (outbox) ----------

const LOCAL_CONTINUE_MS = 120 * 24 * 3600 * 1000;

/** The item with this TV's positions over kino.watch's (title card, player): local-first. */
export async function item(id: number, bg = false): Promise<Item> {
  return overlayItem(await kp.item(id, bg), positions.forItem(id));
}

/** Home rows already on screen brought up to this TV's positions (back from the player, before the reload lands). */
export function withLocalPositions(d: HomeData): HomeData {
  const cont: ContinueEntry[] = [];
  d.continueWatching.forEach((e) => {
    const o = overlayEntry(e);
    if (o) cont.push(o);
  });
  return Object.assign({}, d, { continueWatching: cont });
}

/** A home bar tile's resume point from this TV alone (kino.watch down): the cached card, else the newest local save. */
export function localTarget(itemId: number): ResumeTarget | null {
  const h = cachedHome();
  const e = h ? h.continueWatching.filter((x) => x.itemId === itemId)[0] : null;
  if (e) return e.target;
  const t = positions.title(itemId);
  const l = t ? localEntry(t, positions.forItem(itemId), false) : null;
  return l ? l.target : null;
}

/** Saved with a title's first local position, so its Continue card renders without kino.watch. */
export const rememberTitle = (it: Item) => positions.putTitle(it);

/** The player's save: on the TV at once, pending until sendPosition. */
export function savePosition(itemId: number, season: number | null, episode: number, sec: number, durationSec: number): void {
  if (gone[itemId]) unhide(itemId); // watching it again
  positions.put({ itemId, season, episode, sec, durationSec, atMs: Date.now(), pending: true, watched: false });
}

/** Played to the end: the watched toggle, kept like a position until kino.watch takes it. */
export function saveWatched(itemId: number, season: number | null, episode: number): void {
  positions.put({ itemId, season, episode, sec: 0, durationSec: 0, atMs: Date.now(), pending: true, watched: true });
}

// Every progress send (player and outbox) goes out one at a time, so an old one can't land last.
let sending: Promise<unknown> = Promise.resolve();
function serial<T>(f: () => Promise<T>): Promise<T> {
  const r = sending.then(f, f);
  sending = r.catch(() => undefined);
  return r;
}

async function sendNow(itemId: number, season: number | null, episode: number, flushing: boolean): Promise<boolean> {
  const p = positions.get(itemId, season, episode);
  if (!p || !p.pending) return true;
  try {
    if (p.watched) await kp.setWatched(itemId, true, season, episode);
    else await kp.markTime(itemId, episode, p.sec, season);
    positions.acked(p);
    if (flushing) log('marktime: flushed', label(p));
    return true;
  } catch (e) {
    log('marktime: queued', label(p), '(' + ((e as Error).message || '').substr(0, 120) + ')');
    return false;
  }
}

/** Sends a video's current local record (the newest by now); a failure leaves it in the outbox. */
export async function sendPosition(itemId: number, season: number | null, episode: number): Promise<boolean> {
  const ok = await serial(() => sendNow(itemId, season, episode, false));
  if (ok) flushSoon();
  return ok;
}

let flushing = false;
let lastFlushTry = 0;

/** After any successful kino.watch call: flush, at most every 15 s. */
export function flushSoon(): void {
  if (flushing || !positions.hasPending() || Date.now() - lastFlushTry < 15000) return;
  flushOutbox().catch(() => undefined);
}

/**
 * Re-sends every unsent position, oldest first. Asks /watching first: if kino.watch changed that
 * video after the local save (another device), the local one is stale and dropped. Stops at the
 * first failure. Single-flight; runs on app start, Home load and after a success.
 */
export async function flushOutbox(): Promise<void> {
  if (flushing || !positions.hasPending()) return;
  flushing = true;
  lastFlushTry = Date.now();
  try {
    for (const queued of positions.pending()) {
      // Check and send in the send queue, on the record as it is now (the player may have sent it meanwhile).
      const ok = await serial(async () => {
        const p = positions.get(queued.itemId, queued.season, queued.episode);
        if (!p || !p.pending) return true;
        let info: WatchingInfo;
        try {
          info = await kp.watching(p.itemId, true);
        } catch (e) {
          return false;
        }
        const v = p.season == null ? info.videos.filter((x) => x.number === p.episode)[0]
          : ((info.seasons.filter((s) => s.number === p.season)[0] || { episodes: [] as WatchingVideo[] }).episodes.filter((x) => x.number === p.episode)[0]);
        if (v && !beats(p, v.updated)) {
          log('marktime: dropped', label(p), '(kino.watch has a newer change)');
          positions.removeIfSame(p);
          return true;
        }
        return sendNow(p.itemId, p.season, p.episode, true);
      });
      if (!ok) return;
    }
  } finally {
    flushing = false;
  }
}

apiEvents.onSuccess = flushSoon;

/** /watching with this TV's positions over it; a local record kino.watch superseded is dropped. */
function localOver(itemId: number, info: WatchingInfo): WatchingInfo {
  const local = positions.forItem(itemId);
  if (!local.length) return info;
  const upd: Record<string, number | null | undefined> = {};
  info.videos.forEach((v) => (upd['null:' + v.number] = v.updated));
  info.seasons.forEach((s) => s.episodes.forEach((v) => (upd[s.number + ':' + v.number] = v.updated)));
  local.forEach((p) => {
    const k = p.season + ':' + p.episode;
    if (k in upd && !beats(p, upd[k])) {
      log('positions: kino.watch is newer for', label(p) + ', using it');
      positions.removeIfSame(p);
    }
  });
  return overlayWatching(info, positions.forItem(itemId));
}

/** A Continue card from this TV alone (kino.watch down): saved metadata + local positions. */
function localEntry(t: LocalTitle, local: LocalPosition[], isKids: boolean): ContinueEntry | null {
  if (!local.length || !t.videos.length) return null;
  const wv = (v: LocalTitle['videos'][0], i: number): WatchingVideo => ({ id: i, number: v.number, time: 0, duration: v.duration, status: -1 });
  let info: WatchingInfo;
  if (t.isSerial || t.videos.some((v) => v.season != null)) {
    const bySeason: Record<number, WatchingVideo[]> = {};
    t.videos.forEach((v, i) => (bySeason[v.season == null ? 1 : v.season] = (bySeason[v.season == null ? 1 : v.season] || []).concat([wv(v, i)])));
    info = { id: t.itemId, videos: [], seasons: Object.keys(bySeason).map(Number).sort((a, b) => a - b).map((n) => ({ number: n, episodes: bySeason[n] })) };
  } else info = { id: t.itemId, videos: t.videos.map(wv), seasons: [] };
  const it = { id: t.itemId, title: t.title, type: t.isSerial ? 'serial' : 'movie', posters: t.posterWide ? { wide: t.poster || undefined } : { big: t.poster || undefined } } as Item;
  const e = resumeEntry(it, overlayWatching(info, local), 0, true);
  if (!e) return null;
  e.isKids = isKids;
  e.lastActivityMs = maxOf(local.map((p) => p.atMs));
  return e;
}

/** A card built earlier (cache, or kept for a failed check) brought up to newer local saves; null = finished here. */
function overlayEntry(e: ContinueEntry): ContinueEntry | null {
  const local = positions.forItem(e.itemId);
  if (!local.length) return e;
  const newest = local.reduce((a, b) => (b.atMs > a.atMs ? b : a));
  if (newest.atMs <= (e.lastActivityMs || 0)) return e;
  const t = positions.title(e.itemId);
  if (t) {
    const l = localEntry(t, local, e.isKids);
    // Local positions do not know what was watched elsewhere or long ago: count from the card, not from them.
    const doneSince = local.filter((p) => p.watched && p.atMs > (e.lastActivityMs || 0)).length;
    if (l) l.remainingEpisodes = e.isSerial ? Math.max(1, e.remainingEpisodes - doneSince) : 0;
    return l ? Object.assign(l, { newEpisodes: e.newEpisodes, title: e.title, poster: e.poster || l.poster, posterWide: e.poster ? e.posterWide : l.posterWide }) : null;
  }
  if (newest.watched) return e;
  const sameVideo = newest.season === e.target.season && newest.episode === e.target.episode;
  return Object.assign({}, e, {
    target: { itemId: e.itemId, season: newest.season, episode: newest.episode, startSec: newest.sec },
    durationSec: newest.durationSec > 0 ? newest.durationSec : sameVideo ? e.durationSec : 0,
    lastActivityMs: newest.atMs,
  });
}

/** Cards for titles played here recently that are not in [have]: Continue works while kino.watch is down. */
function localContinue(have: Record<number, boolean>): ContinueEntry[] {
  const cut = Date.now() - LOCAL_CONTINUE_MS;
  const kids = prefs.kidsFlags();
  const at = positions.lastAt();
  const out: ContinueEntry[] = [];
  Object.keys(at).map(Number).forEach((id) => {
    if (at[id] < cut || have[id]) return;
    const t = positions.title(id);
    const e = t ? localEntry(t, positions.forItem(id), kids[id] === true) : null;
    if (e) out.push(e);
  });
  if (out.length) log('continue:', out.length, 'from local positions:', out.map((e) => e.itemId + ':' + e.title.substr(0, 16)).join(', '));
  return out;
}

/**
 * A part that fails — or comes back empty (a sleeping TV's dead network looks like that) — keeps
 * its previous content.
 */
export async function home(): Promise<HomeData> {
  const prev = cachedHome();
  const settled = Object.keys(goneSerials);
  flushOutbox().catch(() => undefined); // unsent positions go out alongside the rows
  // A failed Continue keeps the previous row (R6) plus titles played here since (local-first).
  const prevCont = (prev ? prev.continueWatching : []).slice();
  const have: Record<number, boolean> = {};
  prevCont.forEach((e) => (have[e.itemId] = true));
  localContinue(have).forEach((e) => prevCont.push(e));
  prevCont.sort((a, b) => b.lastActivityMs - a.lastActivityMs);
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
    part(prevCont, () => continueWatching(), 'continue'),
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
  settled.forEach((id) => unhide(+id)); // this load asked kino.watch after they were marked
  const d = withoutGone({ continueWatching: r[0], wishlist: r[1], freshMovies: r[2], freshSerials: r[3], hot: r[4], goodRecent: good, similar: sim, lists });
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
  goodLoading = goodRecent().then((all) => {
    if (!all.length) return old;
    const pool = all.filter((it) => !gone[it.id]); // marked watched while this was loading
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
  prefs.watchedHere().forEach((id) => (touched[id] = true));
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
  prefs.watchedHere().forEach((id) => { touched[id] = true; });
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

/** A finished season with the next one out stays longer on Continue: seasons are a year or more apart. */
const NEW_SEASON_MAX_AGE_MS = 730 * 24 * 3600 * 1000;
const SERIAL_SCAN_MS = 7 * 24 * 3600 * 1000;
const SCAN_PAGES = 100;

/** A whole season watched and the one after it unfinished: The Pitt, Foundation (Archive.kt). */
function newSeasonWaiting(info: WatchingInfo): boolean {
  const flat: [number, WatchingVideo][] = [];
  info.seasons.slice().sort((a, b) => a.number - b.number).forEach((s) => {
    s.episodes.slice().sort((a, b) => a.number - b.number).forEach((e) => flat.push([s.number, e]));
  });
  let i = -1;
  flat.forEach(([, e], k) => { if (e.status === 1 || e.time > 0) i = k; });
  if (i < 0) return false;
  const next = flat.slice(i).filter(([, e]) => e.status !== 1)[0];
  if (!next) return false;
  const earlier = flat.filter(([n]) => n > 0 && n < next[0]);
  if (!earlier.length) return false;
  const before = earlier[earlier.length - 1][0];
  return earlier.filter(([n]) => n === before).every(([, e]) => e.status === 1);
}

interface SerialScan { at: number; waiting: Item[] }
const waitingSerials = (): Item[] => (prefs.cache<SerialScan>('serial_scan') || { waiting: [] as Item[] }).waiting;

/**
 * Once a week: every serial in the whole history whose next season is waiting, for Continue. A scan
 * cut short by an outage changes nothing. Resolves true when it found new ones.
 */
export async function scanSerials(): Promise<boolean> {
  const old = prefs.cache<SerialScan>('serial_scan');
  if (old && Date.now() - old.at < SERIAL_SCAN_MS) return false;
  const seen: Record<number, Item> = {};
  try {
    let prev = '';
    for (let page = 1; page <= SCAN_PAGES; page++) {
      const h = await kp.history(page);
      const key = h.map((x) => x.item.id + ':' + x.last_seen).join();
      if (!h.length || key === prev) break; // past the end: empty, or the last page again
      prev = key;
      h.forEach((x) => { if (isSerial(x.item)) seen[x.item.id] = x.item; });
    }
    const waiting: Item[] = [];
    for (const k of Object.keys(seen)) {
      const it = seen[+k];
      if (newSeasonWaiting(await kp.watching(it.id, true))) waiting.push({ id: it.id, title: it.title, type: it.type, year: it.year, posters: it.posters } as Item);
    }
    prefs.saveCache('serial_scan', { at: Date.now(), waiting });
    log('serial scan:', Object.keys(seen).length, 'serials, new season waiting:', waiting.map((x) => x.title).join(', '));
    const had = (old ? old.waiting : []).map((x) => x.id);
    return waiting.some((x) => had.indexOf(x.id) < 0);
  } catch (e) {
    log('serial scan: failed', (e as Error).message);
    return false;
  }
}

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
  const localAt = positions.lastAt(); // local-first progress: the newest save on this TV counts too
  const recency = (id: number) => Math.max(lastWatchedMs[id] || 0, started[id] || 0, played[id] || 0, localAt[id] || 0);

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
  const local = Object.keys(played).concat(Object.keys(started))
    .concat(Object.keys(localAt).filter((k) => now - localAt[+k] < LOCAL_CONTINUE_MS)).map(Number);
  for (const id of local) {
    if (candidates[id]) continue;
    const it = listed[id] || (await kp.item(id, true).catch(() => null));
    if (it) put(it);
  }
  history.forEach((h) => put(h.item));
  serials.filter((s) => s.subscribed).forEach((s) => put(listed[s.id]));
  movies.forEach((m) => put(listed[m.id]));
  // Unsubscribed serials with an episode left, touched in the last 120 days and not removed since
  // (owner, 2026-12-26: also when the last episode was watched to its end).
  const unsubscribed: Record<number, boolean> = {};
  serials.filter((s) => !s.subscribed).forEach((s) => {
    if (put(listed[s.id])) unsubscribed[s.id] = true;
  });

  const removed = prefs.removedAt();
  // Serials kino.watch lists nowhere: a season finished long ago, the next one out since (The Pitt).
  waitingSerials().forEach((it) => {
    if (put(it)) unsubscribed[it.id] = true;
  });
  const kids = prefs.kidsFlags();
  log('continue:', order.length, 'candidates:', order.map((id) => id + ':' + candidates[id].title.substr(0, 16)).join(', '));

  const updated: Record<number, number> = {};
  const failedIds: number[] = [];
  const results = await Promise.all(order.slice(0, limit).map(async (id) => {
    const item = candidates[id];
    try {
      const info = localOver(id, await kp.watching(id, true));
      const updatedMs = maxOf(concat(info.seasons.map((s) => s.episodes)).concat(info.videos)
        .map((v) => (v.updated || 0) * 1000));
      updated[id] = updatedMs;
      const stale = unsubscribed[id] && (now - updatedMs > (newSeasonWaiting(info) ? NEW_SEASON_MAX_AGE_MS : UNSUBSCRIBED_MAX_AGE_MS) || updatedMs <= (removed[id] || 0));
      const e = stale ? null : resumeEntry(item, info, newCounts[id] || 0, !!(started[id] || played[id] || localAt[id]));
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
    // cachedHome() has already moved each card to a newer position saved on this TV.
    const kept = (prev ? prev.continueWatching : []).filter((e) => failedIds.indexOf(e.itemId) >= 0 && !have[e.itemId]);
    kept.forEach((e) => (have[e.itemId] = true));
    // No previous card but played here: built from the local positions.
    failedIds.filter((id) => !have[id]).forEach((id) => {
      const t = positions.title(id);
      const e = t ? localEntry(t, positions.forItem(id), kids[id] === true) : null;
      if (e) kept.push(e);
    });
    kept.forEach((e) => (e.lastActivityMs = Math.max(e.lastActivityMs || 0, recency(e.itemId))));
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
  const info = localOver(itemId, await kp.watching(itemId, true));
  const e = resumeEntry({ id: itemId, title: '', posters: {} } as unknown as Item, info, 0, true);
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
function resumeEntry(item: Item, info: WatchingInfo, newEpisodes: number, explicit: boolean): ContinueEntry | null {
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

// A manual watched/unwatched or a history clear supersedes whatever position the TV kept.
export const setEpisodeWatched = (id: number, season: number | null, episode: number, watched: boolean) => {
  positions.remove(id, season, episode);
  return kp.setWatched(id, watched, season, episode);
};

export const setSeasonWatched = (id: number, season: number, watched: boolean) => {
  positions.remove(id, season, null);
  return kp.setWatched(id, watched, season, null);
};

/** Whole title: every season of a serial, every part of a movie. */
export async function setItemWatched(item: Item, watched: boolean): Promise<void> {
  if (watched) gone[item.id] = true;
  try {
    positions.remove(item.id, null, null);
    if ((item.seasons || []).length) {
      for (const s of item.seasons || []) await kp.setWatched(item.id, watched, s.number, null);
    } else {
      for (const v of item.videos || []) await kp.setWatched(item.id, watched, null, v.number);
    }
  } catch (e) {
    if (watched) unhide(item.id);
    throw e;
  }
  if (!watched) unhide(item.id);
  patchWatched(item.id, isSerial(item), watched);
}

/**
 * "Начал смотреть": serials → kino.pub "Я смотрю"; movies → a 1-second mark plus the local stamp
 * (kino.pub ignores a 1-second marktime, the stamp is what makes it show).
 */
export async function setWatching(item: Item, on: boolean): Promise<boolean> {
  prefs.markStarted(item.id, on);
  if (on) unhide(item.id);
  if (isSerial(item)) {
    const now = item.in_watchlist === true;
    return now !== on ? kp.toggleWatchlist(item.id) : now;
  }
  const v = (item.videos || [])[0];
  if (on) await kp.markTime(item.id, v ? v.number : 1, 1, null);
  else {
    positions.remove(item.id, null, null);
    await kp.clearHistory(item.id);
  }
  return on;
}

/**
 * Is this title on Home's Continue row? Decides the title card's "Watching ✓" (OK removes) vs "Started
 * watching" (OK adds), so it must agree with continueWatching(). A serial with an old season watched and
 * a new one out (Sugar) is not on the row by itself: "touched" alone left it with no way to be added.
 */
export function isOnContinue(it: Item): boolean {
  if (isSerial(it) && it.in_watchlist === true) return true;
  const videos = concat((it.seasons || []).map((s) => s.episodes || [])).concat(it.videos || []);
  if (videos.length && videos.every((v) => !!v.watching && v.watching.status === 1)) return false;
  if (prefs.startedAt()[it.id] || prefs.playedAt()[it.id]) return true;
  if (!isSerial(it)) return videos.some((v) => !!v.watching && (v.watching.status === 1 || (v.watching.time || 0) > 0));
  const h = cachedHome();
  return !!h && h.continueWatching.some((e) => e.itemId === it.id);
}

/** Drop from Continue on kino.pub: clear history and unsubscribe a serial. */
export async function removeFromContinue(id: number): Promise<void> {
  prefs.markStarted(id, false);
  prefs.markPlayed(id, false);
  prefs.markRemoved(id);
  positions.remove(id, null, null);
  await kp.clearHistory(id);
  const h = cachedHome(); // isOnContinue() reads it before the next Home reload
  if (h) prefs.saveCache('home', slimHome(Object.assign({}, h, { continueWatching: h.continueWatching.filter((e) => e.itemId !== id) })));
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
