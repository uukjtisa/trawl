// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Media-time coverage for one recording session.
//
// A run is one uninterrupted stretch of captured frames, stamped with the
// video's own clock (mediaTime), never wall-clock time. Runs never overlap:
// the recorder asks covers() before encoding a frame and skips frames that a
// run already holds. Saving concatenates runs in media order, so rewatching
// never duplicates and rewinding into a hole fills it.
//
// Re-pass: a rough stretch of a run (frames dropped, audio missing) can be
// cut out of it. A cut always runs from one of the run's key frames to
// another (or to the run's end), because a run can only be decoded from a
// key frame on; the cut becomes a hole the recorder fills again.
//
// Trim: spans({ from, to }) keeps only part of the timeline. The part opens
// on the key frame at or before `from`, for the same reason.

// A caught recording keeps its sound in runs of its own (catcher.js); their
// chunks are stored under run numbers from here on.
export const SOUND_RUNS = 1000000;
export const DEFAULT_FRAME = 1 / 30;
const EPS = 0.004;          // frames this close to a held one are the same frame
const JOIN = 0.05;          // runs closer than this read as one covered span
export const MIN_GAP = 0.25; // holes shorter than this are not reported
// Holes with less than this much recorded between them are one gap: one row
// and one Go fill (it records only what is missing as it plays through),
// not hundreds of one-second rows.
const GAP_JOIN = 2;
// Rough stretches this close read as one: a stutter spread over a minute is
// one part to re-pass, not dozens of one-second holes to go fill.
const ROUGH_JOIN = 8;

const mergeRanges = (list, join = 0) => {
  const sorted = list.filter((r) => r[1] > r[0]).sort((a, b) => a[0] - b[0]);
  const out = [];
  for (const r of sorted) {
    const prev = out[out.length - 1];
    if (prev && r[0] <= prev[1] + join) prev[1] = Math.max(prev[1], r[1]);
    else out.push([r[0], r[1]]);
  }
  return out;
};

export class Timeline {
  constructor(saved) {
    this.runs = [];
    this.stalls = [];
    this.nextId = 1;
    if (saved) this.restore(saved);
  }

  restore({ runs = [], stalls = [] }) {
    this.runs = runs.map((r) => ({ ...r, kf: r.kf ? [...r.kf] : [], cuts: r.cuts ? r.cuts.map((c) => [...c]) : [], rough: r.rough ? r.rough.map((c) => [...c]) : [], open: false }));
    this.stalls = [...stalls];
    this.nextId = this.runs.reduce((m, r) => Math.max(m, r.id), 0) + 1;
  }

  begin(t) {
    const run = { id: this.nextId++, start: t, last: t, minDt: null, kf: [], cuts: [], rough: [], open: true };
    this.runs.push(run);
    return run;
  }

  extend(run, t) {
    if (t <= run.last) return;
    const dt = t - run.last;
    if (dt > 0.001 && (run.minDt == null || dt < run.minDt)) run.minDt = dt;
    run.last = t;
  }

  // A key frame was encoded at media time t in this run.
  addKey(run, t) {
    const kf = run.kf || (run.kf = []);
    if (!kf.length || t > kf[kf.length - 1] + EPS) kf.push(t);
  }

  close(run) {
    if (run) run.open = false;
  }

  addStall(t) {
    if (!Number.isFinite(t)) return;
    if (this.stalls.some((s) => Math.abs(s - t) < 0.5)) return;
    this.stalls.push(t);
  }

  // A stretch of this run came out rough (dropped frames, missing audio).
  markRough(run, s, e) {
    if (!(e > s)) return;
    run.rough = mergeRanges([...(run.rough || []), [s, e]], ROUGH_JOIN);
  }

  inCut(run, t) {
    for (const [a, b] of run.cuts || []) if (t >= a - EPS && t < b - EPS) return true;
    return false;
  }

  covers(t) {
    for (const r of this.runs) {
      if (t >= r.start - EPS && t <= r.last + EPS && !this.inCut(r, t)) return true;
    }
    return false;
  }

  frameDur(run) {
    return run.minDt ?? DEFAULT_FRAME;
  }

  // Where a run ends: its last frame, shown for as long as the site says
  // (caught runs know: a still can be held for seconds), else for one frame.
  endOf(run) {
    return run.last + Math.max(run.hold || 0, this.frameDur(run));
  }

  // The key frame at or before t in a run (its start when none is known).
  keyBefore(run, t) {
    let best = run.start;
    for (const k of run.kf || []) {
      if (k <= t + EPS) best = k;
      else break;
    }
    return best;
  }

  // The key frame at or after t in a run, or null.
  keyAfter(run, t) {
    for (const k of run.kf || []) if (k >= t - EPS) return k;
    return null;
  }

  // Cut [s, e) out of every run that holds it, widened to key frames: from
  // the key frame at or before s to the first key frame at or after e (or
  // the run's end). Returns the holes made, merged.
  cut(s, e) {
    const holes = [];
    for (const run of this.runs) {
      if (run.last < s || run.start > e) continue;
      const a = s <= run.start ? run.start : this.keyBefore(run, s);
      const after = this.keyAfter(run, e);
      const b = after == null ? 1e9 : after; // to the end; Infinity would not survive JSON
      if (b <= a) continue;
      run.cuts = mergeRanges([...(run.cuts || []), [a, b]]);
      holes.push([a, Math.min(b, this.endOf(run))]);
    }
    return mergeRanges(holes);
  }

  // The parts of each run that still count: the run minus its cuts.
  pieces() {
    const out = [];
    for (const run of this.runs) {
      if (run.last < run.start) continue;
      const end = this.endOf(run);
      let from = run.start;
      const cuts = mergeRanges(run.cuts || []);
      for (const [a, b] of cuts) {
        if (a > from + EPS) out.push({ run, start: from, end: Math.min(a, end), cutEnd: true });
        from = Math.max(from, b);
      }
      if (from < end - EPS && from <= run.last + EPS) out.push({ run, start: from, end, cutEnd: false });
    }
    return out;
  }

  // Pieces in media order with the span each one contributes to the output.
  // A piece's end is its last frame plus one frame, clipped so it never runs
  // into the next piece. With a range, only [from, to] is kept, opening on
  // the key frame at or before `from`.
  spans(range = null) {
    const sorted = this.pieces().sort((a, b) => a.start - b.start);
    let list = sorted.map((p, i) => {
      let end = p.end;
      const next = sorted[i + 1];
      // The piece's own last frame: one frame before a cut, else the run's last.
      const last = p.cutEnd ? p.end - this.frameDur(p.run) : p.run.last;
      if (next && end > next.start) end = Math.max(last + 0.001, next.start);
      return { run: p.run, start: p.start, end };
    });
    if (range) {
      const from = Math.max(0, range.from ?? 0);
      const to = range.to ?? Infinity;
      list = list
        .filter((x) => x.end > from && x.start < to)
        .map((x) => {
          let start = x.start;
          if (from > x.start) start = Math.max(x.start, this.keyBefore(x.run, from));
          return { run: x.run, start, end: Math.min(x.end, to) };
        })
        .filter((x) => x.end > x.start);
    }
    return list;
  }

  covered() {
    const out = [];
    for (const { start, end } of this.spans()) {
      const prev = out[out.length - 1];
      if (prev && start <= prev[1] + JOIN) prev[1] = Math.max(prev[1], end);
      else out.push([start, end]);
    }
    return out;
  }

  recorded() {
    return this.covered().reduce((sum, [s, e]) => sum + (e - s), 0);
  }

  // Rough stretches that are still in the output: each run's marks, kept only
  // where that run is the one the output uses.
  rough() {
    const out = [];
    for (const { run, start, end } of this.spans()) {
      for (const [s, e] of run.rough || []) {
        const a = Math.max(s, start);
        const b = Math.min(e, end);
        if (b - a > 0.05) out.push([a, b]);
      }
    }
    return mergeRanges(out, ROUGH_JOIN);
  }

  // Holes inside [0, duration]. For a live stream (no finite duration) only
  // holes between recorded spans count.
  gaps(duration) {
    const cov = this.covered();
    const finite = Number.isFinite(duration) && duration > 0;
    const out = [];
    let cursor = finite ? 0 : (cov[0]?.[0] ?? 0);
    for (const [s, e] of cov) {
      if (s - cursor >= MIN_GAP) out.push([cursor, s]);
      cursor = Math.max(cursor, e);
    }
    if (finite && duration - cursor >= MIN_GAP) out.push([cursor, duration]);
    return mergeRanges(out, GAP_JOIN);
  }

  summary(duration) {
    const covered = this.covered();
    const gaps = this.gaps(duration);
    const finite = Number.isFinite(duration) && duration > 0;
    const scale = finite ? duration : Math.max(1, ...covered.map((c) => c[1]));
    return {
      duration: finite ? duration : null,
      scale,
      covered,
      gaps,
      stalls: [...this.stalls],
      rough: this.rough(),
      recorded: this.recorded(),
      complete: finite && covered.length > 0 && gaps.length === 0,
    };
  }

  serialize() {
    return {
      runs: this.runs.map(({ id, start, last, minDt, kf, cuts, rough, c, h, n, hold, worse }) => ({
        id,
        start,
        last,
        minDt,
        kf: kf || [],
        cuts: cuts || [],
        rough: rough || [],
        // Caught runs: format, picture height, chunks so far, how long the last
        // frame is shown, better-covered stretches.
        ...(c == null ? {} : { c, h, n, hold: hold || 0, worse: worse || [] }),
      })),
      stalls: [...this.stalls],
    };
  }
}
