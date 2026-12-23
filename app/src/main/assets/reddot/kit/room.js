// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Saving in a private window. There the browser can't move a file being
// built out to disk: every file being built, and every built one not yet
// written, shares one allowance of memory (Chromium's blob limit, 2 GiB on a
// 64-bit desktop). A recording's own stored pieces are kept apart from it
// (they count against the window's storage instead). Two long saves built at
// once went over it, and one came out broken: NETWORK_FAILED as the browser
// wrote it, after the whole build. One at a time, the same two saved fine.
//
// So in a private window a save starts when its file fits beside the ones
// being built; short ones still go side by side. The others wait their turn,
// oldest first, and a file too big even on its own is saved in parts, cut on
// key frames. A normal window pages to disk and never waits.

import { ENDED } from './processing.js';

export const ROOM = 1.5e9; // what files built side by side may hold together
export const ONE_FILE_MAX = 1.9e9; // a file bigger than this is saved in parts
export const PART_BYTES = 1e9; // about this much in each part
export const LONG_S = 20 * 60; // a private recording this long gets a note on its card
export const KEEP_MS = 30 * 60 * 1000; // a built file whose writing failed is kept this long for Try again
// Anywhere (his ask, 2026-12-20: a phone's browser froze with several saves
// at once): big saves take turns, at most this many building or downloading
// at a time; one under SMALL never waits for its turn.
export const HEAVY_PC = 2;
export const HEAVY_PHONE = 1;
export const SMALL = 50e6;

// How big a save's file will be: what the recording holds (counted as it was
// stored), times the share of it the save takes, with a little over for the
// file's own index. null when not known: such a save is built on its own.
export function estimate(bytes, share = 1) {
  if (!(bytes > 0)) return null;
  return Math.round(bytes * Math.min(1, Math.max(0, share)) * 1.05);
}

// A direct copy fetched by the extension: its size when the site said it,
// else its bitrate times its length, else its length at a generous 8 Mbit/s.
export function copyEstimate({ size = 0, bandwidth = 0, duration = 0 } = {}) {
  if (size > 0) return size;
  if (!(duration > 0)) return null;
  return Math.round(duration * (bandwidth > 0 ? bandwidth / 8 : 1e6) * 1.05);
}

const need = (j, room) => (j.est > 0 ? Math.min(j.est, room) : room);
const building = (j) => !!j.mem && !!j.phase && !ENDED.has(j.phase) && j.phase !== 'waiting';
const queueOrder = (a, b) => (a.queuedAt || 0) - (b.queuedAt || 0) || (a.jobId < b.jobId ? -1 : 1);
// Unknown size counts as big.
const heavy = (j, small) => !(j.est > 0 && j.est < small);

// Which waiting saves start now, and which kept files (a failed save's built
// file, kept for Try again) give up their memory so they can. rows: the job
// table's rows. Oldest first, and none overtakes: a big one waiting for room
// is never starved by small ones behind it. One with nothing beside it always
// starts, however big.
//
// memory: the private window's rule above (every file within room, none
// overtakes). heavyMax: big saves at a time, in any window; small ones (under
// small) never wait for a turn, and in a normal window they go past big ones
// waiting. ahead: for each save still waiting, how many go before it.
export function plan(rows, { room = ROOM, memory = true, heavyMax = Infinity, small = SMALL } = {}) {
  let used = 0;
  let count = 0;
  let big = 0;
  for (const j of rows) {
    if (!building(j)) continue;
    used += need(j, room);
    count += 1;
    if (heavy(j, small)) big += 1;
  }
  const kept = rows.filter((j) => j.phase === 'error' && j.held && j.heldBytes > 0).sort((a, b) => (a.at || 0) - (b.at || 0));
  let keptBytes = kept.reduce((n, j) => n + j.heldBytes, 0);
  const start = [];
  const release = [];
  const ahead = {};
  let blocked = false;
  let waiting = 0;
  for (const w of rows.filter((j) => j.phase === 'waiting').sort(queueOrder)) {
    const n = need(w, room);
    const isBig = heavy(w, small);
    const full = (memory && count && used + n > room) || (isBig && big >= heavyMax);
    // Privately none overtakes; elsewhere a small one still goes.
    if (memory ? blocked || full : isBig && (blocked || full)) {
      blocked = true;
      ahead[w.jobId] = (memory ? count : big) + waiting;
      waiting += 1;
      continue;
    }
    if (memory) {
      while (kept.length && used + keptBytes + n > room) {
        const k = kept.shift();
        release.push(k.jobId);
        keptBytes -= k.heldBytes;
      }
    }
    start.push(w.jobId);
    used += n;
    count += 1;
    if (isBig) big += 1;
  }
  return { start, release, ahead };
}

// Whether a new save may start at once: nothing waits ahead of it and its
// file fits beside the ones being built.
export function fitsNow(rows, est, room = ROOM) {
  if (rows.some((j) => j.phase === 'waiting')) return false;
  const live = rows.filter(building);
  if (!live.length) return true;
  const used = live.reduce((n, j) => n + need(j, room), 0);
  return used + need({ est }, room) <= room;
}

// How many parts a file of this size is saved in: 1 when it fits in one.
export const partsFor = (est, max = ONE_FILE_MAX, per = PART_BYTES) => (est > max ? Math.max(2, Math.ceil(est / per)) : 1);

// Where a save in n parts is cut, in the recording's time: on key frames, so
// each part opens on one and nothing is lost or repeated between them (a
// range save opens on the key frame at or before its start, and ends before
// the first frame at its end). spans: Timeline.spans(range), each with the
// key frame times of its run (run.kf). Parts get about equal time, as the
// size of each second is not known without reading them.
export function cutTimes(spans, n) {
  const total = spans.reduce((s, x) => s + Math.max(0, x.end - x.start), 0);
  if (n < 2 || !(total > 0)) return [];
  const cuts = [];
  for (let i = 1; i < n; i++) {
    let want = (total * i) / n;
    for (const x of spans) {
      const len = Math.max(0, x.end - x.start);
      if (want > len) {
        want -= len;
        continue;
      }
      const t = x.start + want;
      const keys = [x.start, ...(x.run?.kf || []).filter((k) => k > x.start && k < x.end)];
      cuts.push(keys.reduce((best, k) => (Math.abs(k - t) < Math.abs(best - t) ? k : best), keys[0]));
      break;
    }
  }
  const first = spans[0]?.start ?? 0;
  return [...new Set(cuts)].filter((t) => t > first + 1e-3).sort((a, b) => a - b);
}

// The ranges of the parts, from the cuts: the first from where the save
// began, the last to where it ended (null: the recording's own start or end).
export function partRanges(cuts, range = null) {
  const edges = [range?.from ?? null, ...cuts, range?.to ?? null];
  const out = [];
  for (let i = 0; i < edges.length - 1; i++) out.push({ from: edges[i], to: edges[i + 1] });
  return out;
}
