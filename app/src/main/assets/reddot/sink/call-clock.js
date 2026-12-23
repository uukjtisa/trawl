// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The arithmetic of a call recording (sink/call.js): when each frame and each
// bit of sound happened, counted in recorded seconds, with pauses cut out.
// No browser objects here, so it can be tested on its own.

// A source stamps its frames with a clock of its own. The steady offset
// between that clock and ours is the smallest lateness ever seen (nothing
// arrives before it happened), learned until the recording starts.
export class Stamp {
  constructor() {
    this.off = Infinity;
    this.fixed = false;
  }

  // us: the source's stamp in microseconds. now: ms. Returns ms on our clock.
  at(us, now) {
    const ms = us / 1000;
    if (!this.fixed || !Number.isFinite(this.off)) this.off = Math.min(this.off, now - ms);
    return ms + this.off;
  }

  fix() {
    this.fixed = Number.isFinite(this.off);
  }
}

// Recorded seconds: from the start, minus what was paused or slept through.
export class CallClock {
  constructor() {
    this.t0 = null;
    this.lost = 0;
    this.pausedAt = null;
  }

  start(now) {
    this.t0 = now;
  }

  pause(now) {
    if (this.pausedAt == null) this.pausedAt = now;
  }

  resume(now) {
    if (this.pausedAt == null) return;
    this.lost += Math.max(0, now - this.pausedAt);
    this.pausedAt = null;
  }

  // The computer slept: that stretch is not part of the call's file. While
  // paused it is already left out.
  skip(ms) {
    if (this.pausedAt == null) this.lost += Math.max(0, ms);
  }

  at(now) {
    if (this.t0 == null) return 0;
    return Math.max(0, ((this.pausedAt ?? now) - this.t0 - this.lost) / 1000);
  }
}

// Where each block of sound goes. Blocks are laid end to end; the clock only
// steps in when the sound has been off by more than SLACK for a whole WINDOW
// of blocks, so a late delivery on a busy computer never cuts the sound up.
const SLACK = 0.06;
const WINDOW = 80; // blocks, about 0.8 s
const JUMP = 1; // this far off is a hole, not a delay

export class SoundLine {
  constructor(rate) {
    this.rate = rate;
    this.cursor = null;
    this.off = [];
  }

  // n samples that began at second t. Returns { t, silence, skip }: put
  // `silence` samples of silence in first, leave out the first `skip` samples,
  // the block then starts at t.
  place(n, t) {
    if (this.cursor == null) this.cursor = Math.max(0, t);
    let silence = 0;
    let skip = 0;
    const dev = t - this.cursor;
    this.off.push(dev);
    if (this.off.length > WINDOW) this.off.shift();
    if (dev > JUMP || (this.off.length === WINDOW && Math.min(...this.off) > SLACK)) {
      silence = Math.round((dev > JUMP ? dev : Math.min(...this.off)) * this.rate);
      this.off = [];
    } else if (this.off.length === WINDOW && Math.max(...this.off) < -SLACK) {
      skip = Math.min(n, Math.round(-Math.max(...this.off) * this.rate));
      this.off = this.off.map((d) => d + skip / this.rate);
    }
    const at = this.cursor + silence / this.rate;
    this.cursor = at + (n - skip) / this.rate;
    return { t: at, silence, skip };
  }
}

// The stored stretches. A long call is cut into runs of about RUN_MAX
// seconds, each opening on a key frame, so building the file never has to
// hold a whole call's sound at once.
export const RUN_MAX = 600;

export class Runs {
  constructor() {
    this.list = [];
  }

  // A frame at second t. Returns its run and number; key says it opens one.
  frame(t, key) {
    let run = this.list[this.list.length - 1];
    if (!run || (key && t - run.start >= RUN_MAX)) {
      if (run) run.hold = t - run.last;
      run = { id: this.list.length + 1, start: t, last: t, minDt: null, kf: [], hold: 0, v: 0, a: 0 };
      this.list.push(run);
    }
    const dt = t - run.last;
    if (dt > 0.001 && (run.minDt == null || dt < run.minDt)) run.minDt = dt;
    run.last = Math.max(run.last, t);
    if (key) run.kf.push(t);
    return { run, q: run.v++ };
  }

  // Should the next key frame open a new run?
  full(t) {
    const run = this.list[this.list.length - 1];
    return !!run && t - run.start >= RUN_MAX;
  }

  sound(t) {
    let run = this.list[0];
    for (const r of this.list) if (r.start <= t + 1e-6) run = r;
    return { run, q: run.a++ };
  }

  // The last frame stays on screen until `end`: a slide can stand for minutes.
  close(end) {
    const run = this.list[this.list.length - 1];
    if (run) run.hold = Math.max(0, end - run.last);
  }

  serialize() {
    return this.list.map(({ id, start, last, minDt, kf, hold }) => ({ id, start, last, minDt, kf: [...kf], cuts: [], rough: [], hold }));
  }
}
