// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Places captured audio on the video's own timeline at a fixed 48 kHz.
//
// Captured audio arrives on the wall clock at the element's output rate, and
// at playbackRate r each input sample covers r / sampleRate seconds of media.
// The placer converts every block to media-time samples (linear resampling;
// at 1x and 48 kHz it is a straight copy) and keeps a cursor: a block that
// lands later than the cursor gets silence in front, one that lands earlier
// loses the overlap. Small jitter (under SLOP) is absorbed so audio stays
// continuous.

export const OUT_RATE = 48000;
const SLOP = 0.03;
const MAX_FILL = 5;

export class AudioPlacer {
  constructor(runStart) {
    this.runStart = runStart;
    this.cursor = null;   // media time of the next output sample
    this.pos = 0;         // fractional read position carried between blocks
    this.prev = null;     // last input sample per channel, for interpolation
  }

  // planes: [Float32Array left, Float32Array right]; t0: media time of
  // planes[*][0]. Returns [{ t, planes }] blocks ready to encode.
  push(planes, sampleRate, rate, t0) {
    const out = [];
    const n = planes[0].length;
    if (!n || !(rate > 0)) return out;
    const mediaPerSample = rate / sampleRate;
    let skip = 0;

    if (this.cursor == null) {
      this.cursor = Math.max(t0, this.runStart);
      if (t0 < this.runStart) skip = Math.ceil((this.runStart - t0) / mediaPerSample);
      this.reset();
    } else {
      const gap = t0 - this.cursor;
      if (gap > SLOP) {
        const fill = Math.round(Math.min(gap, MAX_FILL) * OUT_RATE);
        out.push({ t: this.cursor, planes: [new Float32Array(fill), new Float32Array(fill)], fill: true });
        this.cursor += fill / OUT_RATE;
        this.reset();
      } else if (gap < -SLOP) {
        skip = Math.ceil(-gap / mediaPerSample);
        this.reset();
      }
    }
    if (skip >= n) return out;

    const src = skip ? planes.map((p) => p.subarray(skip)) : planes;
    const block = this.resample(src, sampleRate, rate);
    if (block[0].length) {
      out.push({ t: this.cursor, planes: block });
      this.cursor += block[0].length / OUT_RATE;
    }
    return out;
  }

  reset() {
    this.pos = 0;
    this.prev = null;
  }

  resample(planes, sampleRate, rate) {
    const n = planes[0].length;
    if (sampleRate === OUT_RATE && rate === 1) {
      this.prev = planes.map((p) => p[n - 1]);
      this.pos = 0;
      return planes.map((p) => Float32Array.from(p));
    }
    // Input samples consumed per output sample.
    const step = (sampleRate / rate) / OUT_RATE;
    const count = Math.max(0, Math.floor((n - this.pos) / step));
    const result = planes.map(() => new Float32Array(count));
    for (let c = 0; c < planes.length; c++) {
      const p = planes[c];
      const before = this.prev ? this.prev[c] : p[0];
      const dst = result[c];
      for (let i = 0; i < count; i++) {
        const x = this.pos + i * step;
        const i0 = Math.floor(x);
        const frac = x - i0;
        const a = i0 < 0 ? before : p[i0];
        const b = i0 + 1 < n ? p[i0 + 1] : p[n - 1];
        dst[i] = a + (b - a) * frac;
      }
    }
    this.pos = this.pos + count * step - n;
    this.prev = planes.map((p) => p[n - 1]);
    return result;
  }
}

// Interleave helpers for AudioData construction.
export function planar(planes) {
  const n = planes[0].length;
  const buf = new Float32Array(n * planes.length);
  planes.forEach((p, i) => buf.set(p, i * n));
  return buf;
}
