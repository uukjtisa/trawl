// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Records the sound a tab plays, and nothing else: the last way in for music
// RedDot can't read in the page (a site that locks its music, or sound from
// another site that won't let it be read). It is pressed for on a sound
// player's card (Continue anyway, Record the tab's sound), never a tool of
// its own.
//
// What it hears is stored the way every recording is (background/store.js),
// one run from start to stop, and the file is built by sink/media-out.js like
// any sound recording. The browser mutes a tab while it is captured, so the
// sound is also played on to the user.

import { putChunks, patchSession } from '../background/store.js';
import { toB64 } from '../kit/b64.js';
import { AUDIO_RATE, pickAudioConfig, mbAudioCodec } from '../kit/encode.js';
import { Timeline } from '../content/timeline.js';

const STORE_MS = 1000;
const META_MS = 2000;
const TELL_MS = 500;
const FLUSH_MS = 5000;

const bytesOf = (d) => new Uint8Array(d instanceof ArrayBuffer ? d : d.buffer.slice(d.byteOffset, d.byteOffset + d.byteLength));

export class TabSound {
  constructor({ session, tabId, onTell, onEnd }) {
    this.session = session;
    this.tabId = tabId;
    this.onTell = onTell;
    this.onEnd = onEnd;
    this.state = 'opening'; // opening | rec | ending
    this.timeline = new Timeline();
    this.run = null;
    this.items = [];
    this.q = 0;
    this.t0 = null; // the first sound's own time (seconds)
    this.recorded = 0;
    this.writing = Promise.resolve();
    this.at = { store: 0, meta: 0, tell: 0 };
    this.audioInfo = null;
  }

  async open(streamId) {
    this.stream = await navigator.mediaDevices.getUserMedia({ audio: { mandatory: { chromeMediaSource: 'tab', chromeMediaSourceId: streamId } }, video: false });
    const [track] = this.stream.getAudioTracks();
    if (!track) throw Object.assign(new Error('The browser gave no sound for this tab.'), { code: 'nosound' });
    track.addEventListener('ended', () => this.stop('closed'));
    // The user goes on hearing the tab.
    this.ear = new AudioContext({ latencyHint: 'interactive' });
    this.ear.createMediaStreamSource(this.stream).connect(this.ear.destination);
    this.ear.resume().catch(() => {});
    this.acfg = await pickAudioConfig();
    if (!this.acfg) throw Object.assign(new Error('This browser can’t encode sound.'), { code: 'encoder' });
    this.aenc = new AudioEncoder({ output: (chunk, meta) => this.onChunk(chunk, meta), error: (e) => this.fail(e) });
    this.aenc.configure(this.acfg);
    this.state = 'rec';
    this.read(track).catch((e) => this.fail(e));
    this.tell(performance.now());
    return { ok: true };
  }

  async read(track) {
    const reader = new MediaStreamTrackProcessor({ track }).readable.getReader();
    this.reader = reader;
    for (;;) {
      const { value, done } = await reader.read();
      if (done) return;
      if (this.state !== 'rec' || this.aenc?.state !== 'configured') {
        value.close();
        continue;
      }
      this.encode(value);
      value.close();
      this.tick(performance.now());
    }
  }

  // Into the encoder at the recording's own clock: seconds from the first
  // sound heard. Stereo at 48 kHz whatever the tab plays.
  encode(data) {
    const t = data.timestamp / 1e6;
    if (this.t0 == null) this.t0 = t;
    const n = data.numberOfFrames;
    const planes = new Float32Array(n * 2);
    for (let c = 0; c < 2; c++) planes.set(copyPlane(data, Math.min(c, data.numberOfChannels - 1)), c * n);
    const block = new AudioData({ format: 'f32-planar', sampleRate: data.sampleRate || AUDIO_RATE, numberOfFrames: n, numberOfChannels: 2, timestamp: Math.round((t - this.t0) * 1e6), data: planes });
    this.aenc.encode(block);
    block.close();
  }

  onChunk(chunk, meta) {
    if (meta?.decoderConfig && !this.audioInfo) {
      const c = meta.decoderConfig;
      this.audioInfo = { codec: c.codec, mb: mbAudioCodec(c.codec), sampleRate: c.sampleRate, numberOfChannels: c.numberOfChannels, description: c.description ? toB64(bytesOf(c.description)) : null };
    }
    const t = chunk.timestamp / 1e6;
    const d = (chunk.duration || 0) / 1e6;
    if (!this.run) {
      this.run = this.timeline.begin(t);
      this.timeline.addKey(this.run, t);
    }
    this.timeline.extend(this.run, t); // a run's last is where its last piece starts
    this.run.hold = d;
    this.recorded = Math.max(this.recorded, t + d);
    const data = new ArrayBuffer(chunk.byteLength);
    chunk.copyTo(data);
    this.items.push({ r: this.run.id, k: 'a', q: this.q++, t, d, key: true, data });
  }

  tick(now) {
    if (now - this.at.store >= STORE_MS) {
      this.at.store = now;
      this.store();
    }
    if (now - this.at.meta >= META_MS) {
      this.at.meta = now;
      this.meta();
    }
    if (now - this.at.tell >= TELL_MS) this.tell(now);
  }

  store() {
    if (!this.items.length) return;
    const items = this.items;
    this.items = [];
    this.write(async () => {
      if (!(await putChunks(this.session.id, items))) this.stop('gone');
    });
  }

  meta() {
    const summary = this.timeline.summary(null);
    this.write(() => patchSession(this.session.id, { runs: this.timeline.serialize().runs, stalls: [], out: null, video: null, audio: this.audioInfo, recorded: summary.recorded }));
  }

  write(fn) {
    this.writing = this.writing.then(fn).catch((e) => {
      console.warn('[RedDot sink] storing tab sound', e);
      this.stop(e?.name === 'QuotaExceededError' ? 'full' : 'storage');
    });
  }

  tell(now) {
    this.at.tell = now;
    this.onTell({ sessionId: this.session.id, tabId: this.tabId, cardKey: this.session.cardKey, state: this.state === 'rec' ? 'rec' : this.state, method: 'tab', sound: true, rate: 1, recorded: this.recorded, summary: { recorded: this.recorded, covered: this.recorded ? [[0, this.recorded]] : [], rough: [], gaps: [], stalls: [] } });
  }

  fail(e) {
    console.warn('[RedDot sink] tab sound', e);
    this.stop('failed');
  }

  async stop(why = 'stopped') {
    if (this.state === 'ending') return;
    this.state = 'ending';
    try {
      this.reader?.cancel();
    } catch {
      /* done */
    }
    for (const t of this.stream?.getTracks() || []) t.stop();
    this.ear?.close().catch(() => {});
    if (this.aenc?.state === 'configured') await Promise.race([this.aenc.flush().catch(() => {}), new Promise((r) => setTimeout(r, FLUSH_MS))]);
    if (this.aenc && this.aenc.state !== 'closed') this.aenc.close();
    if (this.run) this.timeline.close(this.run);
    this.store();
    this.meta();
    await this.writing;
    this.onTell({ sessionId: this.session.id, tabId: this.tabId, cardKey: this.session.cardKey, state: 'stopped' });
    this.onEnd({ sessionId: this.session.id, tabId: this.tabId, why, recorded: this.recorded });
  }
}

function copyPlane(data, plane) {
  const out = new Float32Array(data.numberOfFrames);
  data.copyTo(out, { planeIndex: plane, format: 'f32-planar' });
  return out;
}
