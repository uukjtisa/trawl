// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Builds the MP4 of a caught recording (content/catcher.js): the site's own
// frames, laid end to end in media order.
//
// All in one format (the usual case): the frames are copied as they are. A
// file can hold only one, though, so when the player changed quality on the
// way the picture is made again, at the best size that came; likewise the
// sound. Only the track that needs it.
//
// Differs from mux.js in what a site's stream may do and our own encoder
// never does: frames stored out of showing order (B-frames), and sound kept
// in runs of its own.

import {
  Output,
  Mp4OutputFormat,
  StreamTarget,
  EncodedVideoPacketSource,
  EncodedAudioPacketSource,
  EncodedPacket,
  VideoSampleSource,
  VideoSample,
  AudioSampleSource,
  AudioSample,
} from '../vendor/mediabunny/mediabunny.min.mjs';
import { BlobWriter } from '../kit/blob-writer.js';
import { fromB64 } from '../kit/b64.js';
import { readChunks } from '../background/store.js';
import { Timeline, SOUND_RUNS } from '../content/timeline.js';

const MIN_DUR = 1e-4;
const SOUND_PAGE = 2000;

const videoConfig = (v) => ({ codec: v.codec, codedWidth: v.codedWidth, codedHeight: v.codedHeight, ...(v.description ? { description: fromB64(v.description) } : {}) });
const audioConfig = (a) => ({ codec: a.codec, sampleRate: a.sampleRate, numberOfChannels: a.numberOfChannels, ...(a.description ? { description: fromB64(a.description) } : {}) });

export async function muxCaught(session, { onProgress, signal, range = null, tags = null } = {}) {
  const timeline = new Timeline(session);
  const spans = timeline.spans(range);
  if (!spans.length) throw new Error('Nothing recorded yet');
  const total = spans.reduce((n, x) => n + (x.end - x.start), 0) || 1;
  const aruns = (session.aruns || []).filter((a) => spans.some((x) => a.s < x.end && a.e > x.start));

  const vUsed = [...new Set(spans.map((x) => x.run.c))];
  const aUsed = [...new Set(aruns.map((a) => a.c))];
  const writer = new BlobWriter();
  const output = new Output({ format: new Mp4OutputFormat({ fastStart: false }), target: new StreamTarget(writer.writable) });
  const picture = vUsed.length === 1 ? new CopiedVideo(session.vcfgs[vUsed[0]]) : new RemadeVideo(vUsed.map((c) => session.vcfgs[c]));
  output.addVideoTrack(picture.source);
  let sound = null;
  if (aruns.length) {
    sound = aUsed.length === 1 ? new CopiedSound(session.acfgs[aUsed[0]]) : new RemadeSound();
    output.addAudioTrack(sound.source);
  }
  if (tags) output.setMetadataTags(tags);
  await output.start();

  let offset = 0;
  let wrote = 0;
  for (const { run, start, end } of spans) {
    const heard = sound ? soundOf(session.id, aruns, start, end) : null;
    let next = heard ? await heard.next() : { done: true };
    const soundUntil = async (t) => {
      while (!next.done && next.value.t < t) {
        const c = next.value;
        const at = Math.max(c.t, start);
        await sound.add(session.acfgs[c.c], c, offset + (at - start), Math.max(MIN_DUR, Math.min(c.d || 0.02, end - at)));
        next = await heard.next();
      }
    };
    let opened = false;
    await picture.begin(session.vcfgs[run.c]);
    for await (const c of readChunks(session.id, run.id, 'v')) {
      if (signal?.aborted) throw new DOMException('Cancelled', 'AbortError');
      if (!opened && (!c.key || c.t < start - 0.002)) continue; // opens on the span's key frame
      if (c.t < start - 0.002) continue; // shown before it: belongs to what was cut
      // The first frame shown at the end or later ends the span: the few
      // stored after it may lean on it.
      if (c.t >= end - 0.0005) break;
      opened = true;
      await soundUntil(c.t);
      await picture.add(c, offset + (c.t - start), Math.max(MIN_DUR, Math.min(c.d || 1 / 30, end - c.t)));
      wrote += 1;
      if (onProgress && wrote % 60 === 0) onProgress(Math.min(0.99, (offset + (c.t - start)) / total));
    }
    await picture.end();
    if (!opened) continue;
    await soundUntil(end);
    offset += end - start;
  }
  if (!wrote) throw new Error('Nothing recorded yet');
  await sound?.finish();
  await output.finalize();
  const summary = timeline.summary(session.key?.duration ?? null);
  return { blob: writer.toBlob(), recorded: summary.recorded, partial: range ? false : !summary.complete, seconds: offset };
}

// The sound between two moments, in order, once, from whichever runs hold it.
async function* soundOf(session, aruns, start, end) {
  let last = -Infinity;
  for (const a of [...aruns].sort((x, y) => x.s - y.s)) {
    if (a.s >= end || a.e <= start) continue;
    for await (const c of readChunks(session, SOUND_RUNS + a.id, 'a', SOUND_PAGE)) {
      const mid = c.t + (c.d || 0.02) / 2;
      if (mid < start || c.t <= last + 0.0005) continue;
      if (mid >= end) break;
      last = c.t;
      yield { ...c, c: a.c };
    }
  }
}

// ---------------------------------------------------------------- as it came

class CopiedVideo {
  constructor(cfg) {
    this.cfg = videoConfig(cfg);
    this.source = new EncodedVideoPacketSource(cfg.mb);
    this.first = true;
  }
  async begin() {}
  async add(c, t, d) {
    await this.source.add(new EncodedPacket(new Uint8Array(c.data), c.key ? 'key' : 'delta', t, d), this.first ? { decoderConfig: this.cfg } : undefined);
    this.first = false;
  }
  async end() {}
}

class CopiedSound {
  constructor(cfg) {
    this.cfg = audioConfig(cfg);
    this.source = new EncodedAudioPacketSource(cfg.mb);
    this.first = true;
  }
  async add(_cfg, c, t, d) {
    await this.source.add(new EncodedPacket(new Uint8Array(c.data), 'key', t, d), this.first ? { decoderConfig: this.cfg } : undefined);
    this.first = false;
  }
  async finish() {}
}

// ---------------------------------------------------------------- made again

// Decoded frames come out later than they went in, in showing order; their
// place in the file travels in their timestamp.
class Remade {
  constructor() {
    this.out = [];
    this.error = null;
    this.dec = null;
  }
  check() {
    if (this.error) throw this.error;
  }
  async settle(write, most) {
    this.check();
    while (this.out.length) await write(this.out.shift());
    while (this.dec.decodeQueueSize > most) {
      await new Promise((r) => setTimeout(r, 4));
      this.check();
      while (this.out.length) await write(this.out.shift());
    }
  }
}

class RemadeVideo extends Remade {
  constructor(cfgs) {
    super();
    const area = (c) => c.codedWidth * c.codedHeight;
    const best = cfgs.reduce((a, b) => (area(b) > area(a) ? b : a));
    const even = (n) => Math.max(2, n - (n % 2));
    this.w = even(best.codedWidth);
    this.h = even(best.codedHeight);
    this.canvas = new OffscreenCanvas(this.w, this.h);
    this.ctx = this.canvas.getContext('2d', { alpha: false });
    this.source = new VideoSampleSource({ codec: 'avc', bitrate: Math.round(Math.max(2e6, area(best) * 30 * 0.12)), keyFrameInterval: 2 });
  }
  async begin(cfg) {
    this.dec = new VideoDecoder({ output: (f) => this.out.push(f), error: (e) => (this.error = e) });
    this.dec.configure(videoConfig(cfg));
  }
  write = async (f) => {
    let sample;
    const at = { timestamp: f.timestamp / 1e6, duration: (f.duration || 33333) / 1e6 };
    if (f.displayWidth === this.w && f.displayHeight === this.h) sample = new VideoSample(f, at);
    else {
      const s = Math.min(this.w / f.displayWidth, this.h / f.displayHeight);
      const [w, h] = [f.displayWidth * s, f.displayHeight * s];
      this.ctx.fillRect(0, 0, this.w, this.h);
      this.ctx.drawImage(f, (this.w - w) / 2, (this.h - h) / 2, w, h);
      f.close();
      sample = new VideoSample(this.canvas, at);
    }
    await this.source.add(sample);
    sample.close();
  };
  async add(c, t, d) {
    this.dec.decode(new EncodedVideoChunk({ type: c.key ? 'key' : 'delta', timestamp: Math.round(t * 1e6), duration: Math.round(d * 1e6), data: c.data }));
    await this.settle(this.write, 12);
  }
  async end() {
    await this.dec.flush();
    await this.settle(this.write, 0);
    this.dec.close();
  }
}

class RemadeSound extends Remade {
  constructor() {
    super();
    this.cfg = null;
    this.source = new AudioSampleSource({ codec: 'aac', bitrate: 160000 });
  }
  write = async (data) => {
    const sample = new AudioSample(data);
    await this.source.add(sample);
    sample.close();
  };
  async add(cfg, c, t) {
    if (cfg !== this.cfg) {
      await this.finish();
      this.cfg = cfg;
      this.dec = new AudioDecoder({ output: (a) => this.out.push(a), error: (e) => (this.error = e) });
      this.dec.configure(audioConfig(cfg));
    }
    this.dec.decode(new EncodedAudioChunk({ type: 'key', timestamp: Math.round(t * 1e6), duration: Math.round((c.d || 0.02) * 1e6), data: c.data }));
    await this.settle(this.write, 40);
  }
  async finish() {
    if (!this.dec) return;
    await this.dec.flush();
    await this.settle(this.write, 0);
    this.dec.close();
    this.dec = null;
  }
}
