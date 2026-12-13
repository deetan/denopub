// Local-first viewing progress (port of data/Positions.kt; owner, 2026-12-13: «мы должны запоминать у
// себя позицию просмотра… а Киноватч это будет только бэкап»). The TV's record is read first on every
// resume and for Continue; kino.watch is the backup every save is mirrored to (the outbox, latest per
// video) and fills gaps (no local record, or kino.watch changed later — another device).
import type { Item, Video, WatchingInfo, WatchingVideo } from '../api/models';
import { isSerial } from '../api/models';
import { log } from '../log';

/** The last position saved here for one video. pending = kino.watch has not accepted it (the outbox). */
export interface LocalPosition {
  itemId: number;
  season: number | null;
  episode: number;
  sec: number;
  durationSec: number;
  atMs: number;
  pending: boolean;
  watched: boolean;
  /** When kino.watch accepted it (0 = not yet): it stamps `updated` on receipt, after atMs. */
  ackMs?: number;
}

/** What a Continue card needs without kino.watch; saved when a title is played here. */
export interface LocalTitle {
  itemId: number;
  title: string;
  poster: string | null;
  posterWide: boolean;
  isSerial: boolean;
  videos: { season: number | null; number: number; duration: number }[];
}

const KEY = 'natapub.positions';
const KEEP_MS = 365 * 24 * 3600 * 1000;
const MAX_RECORDS = 1000; // localStorage is small
const MAX_TITLES = 200;

interface Store { positions: LocalPosition[]; titles: LocalTitle[] }

let store: Store | null = null;

function load(): Store {
  if (store) return store;
  try {
    const raw = JSON.parse(localStorage.getItem(KEY) || 'null');
    store = raw && raw.positions ? raw : { positions: [], titles: [] };
  } catch (e) {
    log('positions: could not read:', (e as Error).message);
    store = { positions: [], titles: [] };
  }
  const s = store as Store;
  log('positions:', s.positions.length, 'records,', s.positions.filter((p) => p.pending).length, 'pending,', s.titles.length, 'titles');
  return s;
}

function persist(): void {
  const s = load();
  const cut = Date.now() - KEEP_MS;
  s.positions = s.positions.filter((p) => p.pending || p.atMs >= cut);
  if (s.positions.length > MAX_RECORDS) s.positions = s.positions.slice(s.positions.length - MAX_RECORDS);
  if (s.titles.length > MAX_TITLES) {
    const live: Record<number, boolean> = {};
    s.positions.forEach((p) => (live[p.itemId] = true));
    s.titles = s.titles.filter((t) => live[t.itemId]);
  }
  try {
    localStorage.setItem(KEY, JSON.stringify(s));
  } catch (e) {
    log('positions: could not write:', (e as Error).message); // quota
  }
}

const same = (p: LocalPosition, itemId: number, season: number | null, episode: number) =>
  p.itemId === itemId && p.season === season && p.episode === episode;

export const label = (p: LocalPosition) =>
  p.itemId + ' s' + (p.season == null ? 0 : p.season) + 'e' + p.episode + ' t=' + p.sec + (p.watched ? ' watched' : '');

export const positions = {
  get(itemId: number, season: number | null, episode: number): LocalPosition | null {
    return load().positions.filter((p) => same(p, itemId, season, episode))[0] || null;
  },
  forItem: (itemId: number) => load().positions.filter((p) => p.itemId === itemId),
  pending: () => load().positions.filter((p) => p.pending).sort((a, b) => a.atMs - b.atMs),
  hasPending: () => load().positions.some((p) => p.pending),
  title: (itemId: number) => load().titles.filter((t) => t.itemId === itemId)[0] || null,
  /** Newest local save per title. */
  lastAt(): Record<number, number> {
    const m: Record<number, number> = {};
    load().positions.forEach((p) => (m[p.itemId] = Math.max(m[p.itemId] || 0, p.atMs)));
    return m;
  },
  put(p: LocalPosition): void {
    const s = load();
    s.positions = s.positions.filter((x) => !same(x, p.itemId, p.season, p.episode));
    s.positions.push(p);
    persist();
  },
  putTitle(item: Item): void {
    const s = load();
    const ps = item.posters || {};
    const t: LocalTitle = {
      itemId: item.id, title: item.title, poster: ps.wide || ps.big || ps.medium || null, posterWide: !!ps.wide,
      isSerial: isSerial(item),
      videos: (item.seasons || []).length
        ? ([] as LocalTitle['videos']).concat.apply([], (item.seasons || []).map((se) => se.episodes.map((v) => ({ season: se.number, number: v.number, duration: v.duration }))))
        : (item.videos || []).map((v) => ({ season: null, number: v.number, duration: v.duration })),
    };
    s.titles = s.titles.filter((x) => x.itemId !== item.id);
    s.titles.push(t);
    persist();
  },
  /** kino.watch accepted [sent]: no longer pending, unless a newer save replaced it meanwhile. */
  acked(sent: LocalPosition): void {
    const cur = positions.get(sent.itemId, sent.season, sent.episode);
    if (!cur || cur.atMs !== sent.atMs || !cur.pending) return;
    cur.pending = false;
    cur.ackMs = Date.now();
    persist();
  },
  removeIfSame(p: LocalPosition): void {
    const s = load();
    const n = s.positions.length;
    s.positions = s.positions.filter((x) => !(same(x, p.itemId, p.season, p.episode) && x.atMs === p.atMs));
    if (s.positions.length !== n) persist();
  },
  remove(itemId: number, season: number | null, episode: number | null): void {
    const s = load();
    s.positions = s.positions.filter((x) => !(x.itemId === itemId && (season == null || x.season === season) && (episode == null || x.episode === episode)));
    persist();
  },
};

/**
 * Local wins unless kino.watch changed that video later (updated, unix s); for a sent record "later"
 * means after kino.watch accepted it (it stamps our own marktime on receipt), and the TV clock may lag
 * kino.watch's: only a change more than 2 min later counts. No timestamp: local wins.
 */
export const beats = (p: LocalPosition, updatedSec: number | null | undefined) =>
  updatedSec == null || updatedSec * 1000 <= Math.max(p.atMs, p.ackMs || 0) + 120000;

/** /watching with this TV's positions laid over it where they are newer. */
export function overlayWatching(info: WatchingInfo, local: LocalPosition[]): WatchingInfo {
  if (!local.length) return info;
  const patch = (season: number | null, v: WatchingVideo): WatchingVideo => {
    const p = local.filter((x) => x.season === season && x.episode === v.number)[0];
    if (!p || !beats(p, v.updated)) return v;
    return Object.assign({}, v, {
      time: p.watched ? 0 : p.sec, status: p.watched ? 1 : 0, updated: Math.floor(p.atMs / 1000),
      duration: v.duration > 0 ? v.duration : p.durationSec,
    });
  };
  return {
    id: info.id,
    videos: info.videos.map((v) => patch(null, v)),
    seasons: info.seasons.map((s) => Object.assign({}, s, { episodes: s.episodes.map((v) => patch(s.number, v)) })),
  };
}

/** The item (title card, player) with this TV's positions over it; the item has no timestamps: local wins. */
export function overlayItem(item: Item, local: LocalPosition[]): Item {
  if (!local.length) return item;
  const patch = (season: number | null, v: Video): Video => {
    const p = local.filter((x) => x.season === season && x.episode === v.number)[0];
    if (!p) return v;
    return Object.assign({}, v, { watching: { status: p.watched ? 1 : 0, time: p.watched ? 0 : p.sec }, watched: p.watched ? 1 : 0 });
  };
  return Object.assign({}, item, {
    videos: (item.videos || []).map((v) => patch(null, v)),
    seasons: (item.seasons || []).map((s) => Object.assign({}, s, { episodes: s.episodes.map((v) => patch(s.number, v)) })),
  });
}
