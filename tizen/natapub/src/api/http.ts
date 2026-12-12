import { log } from '../log';
import { S } from '../ui/strings';

export class ApiError extends Error {
  code: number;
  constructor(code: number, message: string) {
    super(message);
    this.code = code;
    this.name = 'ApiError';
  }
}

export class NotAuthorized extends Error {
  constructor() {
    super('Not authorized');
    this.name = 'NotAuthorized';
  }
}

export interface Resp { status: number; text: string }

export interface Req {
  method: 'GET' | 'POST';
  url: string;
  body?: string;
  headers?: Record<string, string>;
  bg?: boolean; // background lane (Continue checks, kids flags)
}

function xhr(r: Req): Promise<Resp> {
  return new Promise((ok, fail) => {
    const x = new XMLHttpRequest();
    x.open(r.method, r.url);
    const h = r.headers || {};
    Object.keys(h).forEach((k) => x.setRequestHeader(k, h[k]));
    x.timeout = 20000;
    x.onload = () => ok({ status: x.status, text: x.responseText });
    x.onerror = () => fail(new ApiError(0, S.noNetwork(shortPath(r.url))));
    x.ontimeout = () => fail(new ApiError(0, S.notRespondingTimeout));
    x.send(r.body || null);
  });
}

export function shortPath(url: string): string {
  const i = url.indexOf('/api/');
  return (i >= 0 ? url.substring(i + 4) : url).split('?')[0];
}

// ---------- throttle: ≤ 4 calls at once, background ones share 2 of them ----------
// Port of KinopubApi.throttled: waking the TV fired ~60 /watching checks at once and kino.pub
// answered 429 "Rate limit exceeded" to the owner's next click.

const MAX_CALLS = 4;
const MAX_BACKGROUND = 2;
const RETRIES_429 = 3;

let active = 0;
let activeBg = 0;
const queue: { bg: boolean; go: () => void }[] = [];
let coolUntil = 0;

function pump(): void {
  for (let i = 0; i < queue.length; ) {
    const w = queue[i];
    if (active < MAX_CALLS && (!w.bg || activeBg < MAX_BACKGROUND)) {
      queue.splice(i, 1);
      active++;
      if (w.bg) activeBg++;
      w.go();
    } else {
      i++;
    }
    if (active >= MAX_CALLS) break;
  }
}

function acquire(bg: boolean): Promise<void> {
  return new Promise((go) => {
    queue.push({ bg, go });
    pump();
  });
}

function release(bg: boolean): void {
  active--;
  if (bg) activeBg--;
  pump();
}

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

export type Transport = (r: Req) => Promise<Resp>;
let transport: Transport = xhr;

/** Dev fixture mode swaps the network for an in-memory fake (never reaches kino.watch). */
export function setTransport(t: Transport): void {
  transport = t;
}

// ---------- outage breaker (port of Android's DownBreaker, owner 2026-12-12) ----------
// A "down" answer (5xx, an HTML page, a timeout) is first retried after 1 s, then 3 s (GETs only:
// a 502 may hide an applied POST toggle); only a call still down after that counts. kino.watch is
// often flaky-but-alive (~1 in 3 calls 502s, 2026-12-12) and counting raw 502s tripped the breaker
// mid-Continue. After 3 such calls in a row nothing is sent for 60 s (doubling
// to 5 min): calls fail at once with "kino.pub is not responding", Home keeps its cached rows. After
// the pause the next call is a probe; any success resets. 429 has its own cooldown above.
const DOWN_AFTER = 3;
const FIRST_PAUSE_MS = 60000;
const MAX_PAUSE_MS = 300000;
let downFails = 0;
let pausedUntil = 0;
let nextPause = FIRST_PAUSE_MS;

function checkDown(): void {
  const left = pausedUntil - Date.now();
  if (left > 0) throw new ApiError(503, S.notResponding0 + ', retry in ' + Math.ceil(left / 1000) + ' s');
}

let lastCountedAt = -Infinity;

/** Calls already running when the last failure was counted are the same incident (launch burst). */
function onDown(what: string, startedAt: number): void {
  if (Date.now() < pausedUntil) return;
  if (startedAt < lastCountedAt) return;
  lastCountedAt = Date.now();
  downFails++;
  if (downFails < DOWN_AFTER) return;
  const pause = nextPause;
  pausedUntil = Date.now() + pause;
  nextPause = Math.min(pause * 2, MAX_PAUSE_MS);
  log('kinopub: down (' + downFails + '× ' + what + ' after retries), pausing ' + pause / 1000 + 's');
}

function onUp(): void {
  if (downFails >= DOWN_AFTER) log('kinopub: back');
  downFails = 0;
  pausedUntil = 0;
  nextPause = FIRST_PAUSE_MS;
}

const RETRY_WAITS_MS = [1000, 3000]; // 3 attempts in all

/** One call with retries on "down" answers; only the final outcome reaches onDown/onUp. */
async function retrying(r: Req, bg: boolean): Promise<Resp> {
  const waits = r.method === 'GET' ? RETRY_WAITS_MS : [];
  const startedAt = Date.now();
  for (let i = 0; ; i++) {
    const last = i >= waits.length;
    checkDown();
    await acquire(bg);
    let res: Resp | null = null;
    let timedOut: unknown = null;
    try {
      checkDown(); // the pause may have started while this call queued
      res = await transport(r);
    } catch (e) {
      if (!(e instanceof ApiError && e.message === S.notRespondingTimeout)) throw e;
      timedOut = e;
    } finally {
      release(bg);
    }
    const down = res === null || res.status >= 500 || res.text.replace(/^\s+/, '').charAt(0) === '<';
    const what = res === null ? 'timeout' : 'HTTP ' + res.status;
    if (down && !last) {
      log('kinopub:', what, 'on', shortPath(r.url) + ', retry in', waits[i] / 1000, 's');
      await sleep(waits[i]);
      continue;
    }
    if (down) {
      onDown(what, startedAt);
      if (res === null) throw timedOut;
    } else if (res!.status !== 429) onUp();
    return res!;
  }
}

/** Every kino.pub call goes through here. A 429 was not applied, so even toggles are safe to resend. */
export async function throttled(r: Req): Promise<Resp> {
  const bg = !!r.bg;
  for (let attempt = 0; ; attempt++) {
    const wait = coolUntil - Date.now();
    if (wait > 0) await sleep(wait);
    const res = await retrying(r, bg);
    if (res.status !== 429 || attempt === RETRIES_429) return res;
    const pause = 3000 << attempt; // 3, 6, 12 s
    coolUntil = Math.max(coolUntil, Date.now() + pause);
    log('kino.pub 429 on', shortPath(r.url), '(bg=' + bg + '), retry in', pause / 1000, 's');
  }
}
