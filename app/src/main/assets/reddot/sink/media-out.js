// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Sound files, tags and covers (Settings, Audio & images).
//
// Sound comes out as the site sent it: AAC in an .m4a, Opus in an .opus,
// MP3 as .mp3, never encoded again. MP3 is a choice (Output, or Settings):
// then it is encoded once, with LAME (vendor/mediabunny-mp3).
//
// Tags: the title, artist, album and the page's address go into sound files,
// and the title, uploader, address and preview picture into video files, so
// a library or player shows them and the file says where it came from.

import {
  Output,
  Input,
  BlobSource,
  ALL_FORMATS,
  Conversion,
  Mp4OutputFormat,
  OggOutputFormat,
  Mp3OutputFormat,
  StreamTarget,
  EncodedAudioPacketSource,
  EncodedPacket,
  AudioSampleSource,
  AudioSample,
  canEncodeAudio,
} from '../vendor/mediabunny/mediabunny.min.mjs';
import { BlobWriter } from '../kit/blob-writer.js';
import { fromB64 } from '../kit/b64.js';
import { readChunks } from '../background/store.js';
import { Timeline } from '../content/timeline.js';

const MIN_DUR = 1e-4;
const COVER_MAX = 1200; // px on the long side: plenty for any player
const COVER_Q = 0.9;

const audioConfig = (a) => ({ codec: a.codec, sampleRate: a.sampleRate, numberOfChannels: a.numberOfChannels, ...(a.description ? { description: fromB64(a.description) } : {}) });

// The container a sound codec is kept in, and its file's extension.
export function soundBox(codec) {
  const c = String(codec || '').toLowerCase();
  if (c === 'opus') return { format: () => new OggOutputFormat(), ext: 'opus', mime: 'audio/ogg' };
  if (c === 'vorbis') return { format: () => new OggOutputFormat(), ext: 'ogg', mime: 'audio/ogg' };
  if (c === 'mp3') return { format: () => new Mp3OutputFormat(), ext: 'mp3', mime: 'audio/mpeg' };
  return { format: () => new Mp4OutputFormat({ fastStart: false }), ext: 'm4a', mime: 'audio/mp4' };
}

// ------------------------------------------------------------ covers

// A picture as JPEG bytes for a file's cover: from an address or a data: URL.
// square: a wide (or tall) picture loses its sides to the middle square; a
// square one is kept as it is. Null when it can't be had.
export async function coverBytes(url, { square = true } = {}) {
  if (!url) return null;
  try {
    const res = await fetch(url, { credentials: 'omit' });
    if (!res.ok) return null;
    const bmp = await createImageBitmap(await res.blob());
    let sx = 0;
    let sy = 0;
    let sw = bmp.width;
    let sh = bmp.height;
    if (square && Math.abs(sw - sh) > 2) {
      const side = Math.min(sw, sh);
      sx = Math.round((sw - side) / 2);
      sy = Math.round((sh - side) / 2);
      sw = sh = side;
    }
    const k = Math.min(1, COVER_MAX / Math.max(sw, sh));
    const c = new OffscreenCanvas(Math.max(1, Math.round(sw * k)), Math.max(1, Math.round(sh * k)));
    c.getContext('2d').drawImage(bmp, sx, sy, sw, sh, 0, 0, c.width, c.height);
    bmp.close();
    const blob = await c.convertToBlob({ type: 'image/jpeg', quality: COVER_Q });
    return { data: new Uint8Array(await blob.arrayBuffer()), mimeType: 'image/jpeg', blob };
  } catch {
    return null;
  }
}

// ------------------------------------------------------------ tags

// The tags a file gets, from its recording or copy. sound: a sound file
// (title, artist, album) or a video (title, uploader). Null when tags are
// switched off.
export async function tagsFor({ title = '', artist = '', album = '', link = '', cover = '' } = {}, media, { sound = true } = {}) {
  if (sound ? media?.tags === false : media?.videoTags === false) return { tags: null, art: null };
  const tags = {};
  if (title) tags.title = title;
  if (artist) tags.artist = artist;
  if (album && sound) tags.album = album;
  if (link) tags.comment = link;
  const want = sound ? media?.cover !== false || media?.coverFile !== false : media?.videoTags !== false;
  const art = want && cover ? await coverBytes(cover, { square: sound && media?.square !== false }) : null;
  if (art && (sound ? media?.cover !== false : true)) tags.images = [{ data: art.data, mimeType: art.mimeType, kind: 'coverFront' }];
  return { tags: Object.keys(tags).length ? tags : null, art };
}

// Ogg keeps text tags only; an image in one is not read by most players.
const fitTags = (tags, ext) => (tags && (ext === 'opus' || ext === 'ogg') ? { ...tags, images: undefined } : tags);

// ------------------------------------------------------------ sound only

// The sound of a sound-only recording (recorded or caught): runs laid end to
// end in media order, each packet where it was heard. One format all the way
// is copied; a player that changed quality on the way is encoded once (AAC).
export async function muxSound(session, { onProgress, signal, range = null, tags = null } = {}) {
  const timeline = new Timeline(session);
  const spans = timeline.spans(range);
  if (!spans.length) throw new Error('Nothing recorded yet');
  const total = spans.reduce((n, x) => n + (x.end - x.start), 0) || 1;
  const cfgs = session.acfgs?.length ? session.acfgs : session.audio ? [session.audio] : [];
  if (!cfgs.length) throw new Error('Nothing recorded yet');
  const used = [...new Set(spans.map((x) => x.run.c ?? 0))];
  const one = used.length === 1 ? cfgs[used[0]] || cfgs[0] : null;
  const box = soundBox(one ? one.mb : 'aac');
  const writer = new BlobWriter();
  const output = new Output({ format: box.format(), target: new StreamTarget(writer.writable) });
  const sound = one ? new Copied(one) : new Remade();
  output.addAudioTrack(sound.source);
  const t = fitTags(tags, box.ext);
  if (t) output.setMetadataTags(t);
  await output.start();

  let offset = 0;
  let wrote = 0;
  for (const { run, start, end } of spans) {
    let any = false;
    let last = -Infinity;
    for await (const c of readChunks(session.id, run.id, 'a')) {
      if (signal?.aborted) throw new DOMException('Cancelled', 'AbortError');
      const mid = c.t + (c.d || 0.02) / 2;
      if (mid < start || c.t <= last + 0.0005) continue;
      if (mid >= end) break;
      last = c.t;
      const at = Math.max(c.t, start);
      await sound.add(cfgs[run.c ?? 0] || cfgs[0], c, offset + (at - start), Math.max(MIN_DUR, Math.min(c.d || 0.02, end - at)));
      any = true;
      wrote += 1;
      if (onProgress && wrote % 200 === 0) onProgress(Math.min(0.99, (offset + (c.t - start)) / total));
    }
    if (any) offset += end - start;
  }
  if (!wrote) throw new Error('Nothing recorded yet');
  await sound.finish();
  await output.finalize();
  const summary = timeline.summary(session.key?.duration ?? null);
  return { blob: writer.toBlob(), ext: box.ext, recorded: summary.recorded, partial: range ? false : !summary.complete, seconds: offset };
}

class Copied {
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

class Remade {
  constructor() {
    this.cfg = null;
    this.dec = null;
    this.out = [];
    this.error = null;
    this.source = new AudioSampleSource({ codec: 'aac', bitrate: 192000 });
  }
  async drain(most) {
    if (this.error) throw this.error;
    while (this.out.length) {
      const sample = new AudioSample(this.out.shift());
      await this.source.add(sample);
      sample.close();
    }
    while (this.dec && this.dec.decodeQueueSize > most) {
      await new Promise((r) => setTimeout(r, 4));
      if (this.error) throw this.error;
    }
  }
  async add(cfg, c, t) {
    if (cfg !== this.cfg) {
      await this.finish();
      this.cfg = cfg;
      this.dec = new AudioDecoder({ output: (a) => this.out.push(a), error: (e) => (this.error = e) });
      this.dec.configure(audioConfig(cfg));
    }
    this.dec.decode(new EncodedAudioChunk({ type: 'key', timestamp: Math.round(t * 1e6), duration: Math.round((c.d || 0.02) * 1e6), data: c.data }));
    await this.drain(40);
  }
  async finish() {
    if (!this.dec) return;
    await this.dec.flush();
    await this.drain(0);
    this.dec.close();
    this.dec = null;
  }
}

// ------------------------------------------------------------ MP3

let lame = null;
// LAME, once per sink. Its worker is loaded from the extension (an extension
// page may not start a worker from a blob: address).
function loadLame() {
  lame ||= (async () => {
    if (await canEncodeAudio('mp3')) return;
    globalThis[Symbol.for('@mediabunny/mp3-encoder:workerUrl')] = chrome.runtime.getURL('vendor/mediabunny-mp3/mediabunny-mp3-encoder.worker.js');
    const { registerMp3Encoder } = await import('../vendor/mediabunny-mp3/mediabunny-mp3-encoder.min.mjs');
    registerMp3Encoder();
  })();
  return lame;
}

const BITRATE_MP3 = 256000;

// Any sound file (or a video's sound) made into an MP3, with its tags.
export async function toMp3(blob, tags = null, { onProgress, signal } = {}) {
  await loadLame();
  return convert(blob, { format: new Mp3OutputFormat(), audio: { codec: 'mp3', bitrate: BITRATE_MP3, forceTranscode: true }, video: { discard: true }, tags, onProgress, signal });
}

// A file copied as it is with new tags, or only its sound kept (audioOnly).
// The sound keeps its own codec; returns { blob, ext }.
export async function retag(blob, { tags = null, audioOnly = false, onProgress, signal } = {}) {
  const input = new Input({ source: new BlobSource(blob), formats: ALL_FORMATS });
  if (!audioOnly) {
    const format = new Mp4OutputFormat({ fastStart: false });
    await copyOnly(input, format);
    const out = await convert(blob, { input, format, tags, onProgress, signal, whole: true });
    return { blob: out, ext: 'mp4' };
  }
  const track = await input.getPrimaryAudioTrack();
  if (!track) throw new Error('This file has no sound');
  const box = soundBox(track.codec);
  const format = box.format();
  await copyOnly(input, format, { sound: true });
  const out = await convert(blob, { input, format, video: { discard: true }, tags: fitTags(tags, box.ext), onProgress, signal });
  return { blob: out, ext: box.ext };
}

// Tagging a file must not change what is in it: every track it keeps has to
// be copied as it is. A codec the new box can't hold would be encoded again
// (or its track dropped), so the file is then saved untouched, untagged.
async function copyOnly(input, format, { sound = false } = {}) {
  const can = format.getSupportedCodecs();
  for (const t of await input.getTracks()) {
    if (sound && !t.isAudioTrack()) continue;
    const codec = await t.getCodec();
    if (!codec || !can.includes(codec)) throw new Error(`a ${codec || 'unknown'} track would not be copied as it is`);
  }
}

// whole: every track of the input has to come through.
async function convert(blob, { input = null, format, audio = undefined, video = undefined, tags = null, onProgress, signal, whole = false }) {
  const src = input || new Input({ source: new BlobSource(blob), formats: ALL_FORMATS });
  const writer = new BlobWriter();
  const output = new Output({ format, target: new StreamTarget(writer.writable) });
  const conversion = await Conversion.init({ input: src, output, ...(audio ? { audio } : {}), ...(video ? { video } : {}), ...(tags ? { tags: (had) => ({ ...had, ...tags }) } : {}) });
  if (!conversion.isValid) throw new Error('This file can’t be made into that format');
  const lost = conversion.discardedTracks.filter((d) => d.reason !== 'discarded_by_user');
  if (whole && lost.length) throw new Error(`a track would be left out (${lost[0].reason})`);
  if (onProgress) conversion.onProgress = onProgress;
  if (signal) signal.addEventListener('abort', () => conversion.cancel().catch(() => {}), { once: true });
  await conversion.execute();
  return writer.toBlob();
}
