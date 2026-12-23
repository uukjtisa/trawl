// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Records a live call: the whole tab it is in, or the window of an app, with
// everyone's sound and (when asked) the user's microphone.
//
// It runs in the sink, never in the page, so the call's tab can be in the
// background or change its page while it goes on. What it makes is stored the
// way every recording is (background/store.js): a crash loses the last second,
// and the file is built by the same code (sink/mux.js).
//
// One capture can make several files (Out): the call itself, which shows the
// whole tab or zooms in on one picture (Focus), and up to four pictures of
// their own (one person each). They share the capture, the clock and the
// sound; each has its own encoder, runs and session. The page says where the
// pictures are (content/feeds.js); places are parts of the tab (kit/views.js).
//
// Nothing here runs on a timer. A hidden page's timers are slowed down to one
// a minute, so the sound, which arrives about a hundred times a second even
// in silence, is what drives storing, reporting, the clock and the zoom.

import { putChunks, patchSession } from '../background/store.js';
import { toB64 } from '../kit/b64.js';
import { AUDIO_RATE, fitSize, pickVideoConfig, pickAudioConfig, mbVideoCodec, mbAudioCodec } from '../kit/encode.js';
import { WIDE, ZOOM_MS, FOLLOW_MS, FILES_MAX, ease, lerpRect, isWide, apart, fileShape } from '../kit/views.js';
import { CallClock, Stamp, SoundLine, Runs } from './call-clock.js';

const KEY_EVERY = 4; // seconds between key frames
// An encoder that never finishes its last frames can't hold a Stop up.
const FLUSH_MS = 5000;
const STORE_MS = 1000;
const META_MS = 2000;
const TELL_MS = 300;
const SLEPT_MS = 5000; // no sound at all for this long: the computer slept
const SETTLE = 1; // seconds before a piece of sound is given its run
const PICTURE_MS = 6000;
const QUEUE = 12; // frames the encoder may hold
const RETRY_MS = 60; // a busy encoder is offered the newest frame again after this
const STEP_MS = 33; // a zoom on a still picture is drawn this often
// Most of a call is a still slide; this is the ceiling when it is not.
const BITRATE = { 1080: 4.5e6, 720: 2.5e6, 480: 1.2e6 };
const BOX = { 1080: [1920, 1080], 720: [1280, 720], 480: [854, 480] };
const THUMB_W = 320;
const BIG_MOVE = 0.08; // further than this (parts of the tab) is a zoom, not a nudge

const bytesOf = (d) => new Uint8Array(d instanceof ArrayBuffer ? d : d.buffer.slice(d.byteOffset, d.byteOffset + d.byteLength));
const problem = (code, message) => Object.assign(new Error(message), { code });
const rateFor = (h) => (h >= 1000 ? BITRATE[1080] : h >= 700 ? BITRATE[720] : BITRATE[480]);

// One file made from the capture.
class Out {
  // t0: the call's second this file starts at (a picture added later starts then).
  constructor(rec, session, { shape, bitrate, t0 = 0, main = false }) {
    this.rec = rec;
    this.session = session;
    this.shape = shape;
    this.bitrate = bitrate;
    this.t0 = t0;
    this.main = main;
    this.runs = new Runs();
    this.pending = new Map(); // frame stamp -> where it goes
    this.items = []; // ready to store
    this.sound = []; // sound still waiting for its run
    this.lastV = -1;
    this.lastKey = -Infinity;
    this.needKey = true;
    this.took = null; // the newest frame it has encoded
    this.encAt = 0;
    this.view = { from: WIDE, to: WIDE, at: 0, ms: 0 };
    this.target = null; // where its picture is; null: the whole call
    this.done = false;
  }

  local(t) {
    return t - this.t0;
  }

  async makeVideo() {
    const { w, h } = this.shape;
    this.vcfg = { ...(await pickVideoConfig(w, h)), bitrate: this.bitrate };
    this.newEncoder(this.vcfg);
  }

  newEncoder(cfg) {
    const enc = new VideoEncoder({
      output: (chunk, meta) => this.onPictureChunk(chunk, meta),
      error: (e) => {
        if (this.venc !== enc) return;
        // Some drivers fail on the first frame: software instead, once.
        if (cfg.hardwareAcceleration === 'prefer-hardware' && !this.session.video) {
          this.pending.clear();
          this.runs = new Runs();
          this.needKey = true;
          this.vcfg = { ...cfg, hardwareAcceleration: 'no-preference' };
          this.newEncoder(this.vcfg);
        } else this.rec.outFailed(this, e);
      },
    });
    enc.configure(cfg);
    this.venc = enc;
  }

  // ---- where it looks

  // place: parts of the tab, or null for the whole call. Far moves zoom,
  // small ones follow quickly, so a picture that shifts is never lost.
  aim(place, now = performance.now()) {
    const to = place && !isWide(place) ? place : WIDE;
    this.target = to === WIDE ? null : to;
    if (apart(to, this.view.to) < 0.002) return;
    const from = this.region(now);
    this.view = { from, to, at: now, ms: apart(from, to) > BIG_MOVE ? ZOOM_MS : FOLLOW_MS };
  }

  region(now) {
    const v = this.view;
    if (!v.ms || now >= v.at + v.ms) return v.to;
    return lerpRect(v.from, v.to, ease((now - v.at) / v.ms));
  }

  moving(now) {
    return !!this.view.ms && now < this.view.at + this.view.ms + STEP_MS;
  }

  // Should it encode this frame now? beat: asked by the sound, not by a new frame.
  wants(frame, now, beat) {
    if (this.done) return false;
    if (this.took !== frame) return !beat || now - this.rec.heldAt > RETRY_MS;
    return this.moving(now) && now - this.encAt >= STEP_MS;
  }

  // ---- encoding

  encode(frame, t, now) {
    if (this.venc?.state !== 'configured') return;
    if (this.venc.encodeQueueSize > QUEUE) {
      if (this.main && this.took !== frame) this.rec.lostFrames += 1;
      return;
    }
    const lt = this.local(t);
    if (lt < 0) return;
    const at = Math.max(lt, this.lastV + 0.002);
    const key = this.needKey || at - this.lastKey >= KEY_EVERY || this.runs.full(at);
    const us = Math.round(at * 1e6);
    const pic = this.fit(frame, us, now);
    this.pending.set(us, { ...this.runs.frame(at, key), t: at });
    this.venc.encode(pic, { keyFrame: key });
    pic.close();
    this.took = frame;
    this.encAt = now;
    this.lastV = at;
    if (key) {
      this.lastKey = at;
      this.needKey = false;
    }
    if (!this.shot && !this.main && lt > 2) this.takeShot();
  }

  // The file keeps one size. The part of the tab it shows (all of it, or one
  // picture) is fitted into it whole, with bars where the shapes differ.
  fit(frame, timestamp, now) {
    const { w, h } = this.shape;
    const fw = frame.displayWidth;
    const fh = frame.displayHeight;
    const r = this.region(now);
    if (isWide(r) && fw === w && fh === h) return new VideoFrame(frame, { timestamp });
    if (!this.canvas) {
      this.canvas = new OffscreenCanvas(w, h);
      this.pen = this.canvas.getContext('2d', { alpha: false });
      this.pen.imageSmoothingQuality = 'high';
    }
    const src = isWide(r) ? WIDE : r;
    const sw = Math.max(2, src.w * fw);
    const sh = Math.max(2, src.h * fh);
    const k = Math.min(w / sw, h / sh);
    const dw = Math.round(sw * k);
    const dh = Math.round(sh * k);
    this.pen.fillStyle = 'black';
    this.pen.fillRect(0, 0, w, h);
    this.pen.drawImage(frame, src.x * fw, src.y * fh, sw, sh, (w - dw) >> 1, (h - dh) >> 1, dw, dh);
    return new VideoFrame(this.canvas, { timestamp });
  }

  onPictureChunk(chunk, meta) {
    const p = this.pending.get(chunk.timestamp);
    this.pending.delete(chunk.timestamp);
    if (!p) return;
    if (meta?.decoderConfig && !this.session.video) {
      const c = meta.decoderConfig;
      this.session.video = {
        accel: this.vcfg.hardwareAcceleration || 'no-preference',
        codec: c.codec,
        mb: mbVideoCodec(c.codec),
        codedWidth: c.codedWidth || this.shape.w,
        codedHeight: c.codedHeight || this.shape.h,
        description: c.description ? toB64(bytesOf(c.description)) : null,
      };
      this.rec.at.meta = 0;
    }
    const data = new ArrayBuffer(chunk.byteLength);
    chunk.copyTo(data);
    this.items.push({ r: p.run.id, k: 'v', q: p.q, t: p.t, d: 0, key: chunk.type === 'key', data });
  }

  hear(s) {
    if (this.done) return;
    const t = this.local(s.t);
    if (t >= 0) this.sound.push({ ...s, t });
  }

  // ---- storing

  // Sound waits a second for its run: the frame that opens a new one can
  // arrive after the sound that belongs to it.
  store(until) {
    const lu = this.local(until);
    while (this.sound.length && this.sound[0].t < lu && this.runs.list.length) {
      const s = this.sound.shift();
      const { run, q } = this.runs.sound(s.t);
      this.items.push({ r: run.id, k: 'a', q, t: s.t, d: s.d, key: true, data: s.data });
    }
    if (!this.items.length) return;
    const items = this.items;
    this.items = [];
    this.rec.write(async () => {
      if (!(await putChunks(this.session.id, items))) this.rec.gone(this);
    });
  }

  meta(end = null) {
    if (end != null) this.runs.close(this.local(end));
    const patch = { runs: this.runs.serialize(), stalls: [], out: this.shape, video: this.session.video || null, audio: this.rec.audioInfo || null };
    this.rec.write(() => patchSession(this.session.id, patch));
  }

  // Its card's picture: what its file shows, a couple of seconds in.
  takeShot() {
    this.shot = true;
    if (!this.canvas) return;
    const c = new OffscreenCanvas(THUMB_W, Math.max(2, Math.round((THUMB_W * this.shape.h) / this.shape.w)));
    c.getContext('2d').drawImage(this.canvas, 0, 0, c.width, c.height);
    c.convertToBlob({ type: 'image/jpeg', quality: 0.7 })
      .then((b) => new Promise((ok) => {
        const fr = new FileReader();
        fr.onload = () => ok(fr.result);
        fr.readAsDataURL(b);
      }))
      .then((thumb) => this.rec.write(() => patchSession(this.session.id, { thumb })))
      .catch(() => {});
  }

  async flush() {
    if (this.venc?.state !== 'configured') return;
    await Promise.race([this.venc.flush().catch(() => {}), new Promise((r) => setTimeout(r, FLUSH_MS))]);
  }

  close() {
    this.done = true;
    if (this.venc && this.venc.state !== 'closed') this.venc.close();
  }
}

export class CallRecorder {
  constructor({ session, tabId = null, onTell, onEnd }) {
    this.session = session;
    this.tabId = tabId;
    this.onTell = onTell;
    this.onEnd = onEnd;
    this.state = 'opening'; // opening | rec | paused | ending
    this.clock = new CallClock();
    this.vstamp = new Stamp();
    this.astamp = new Stamp();
    this.line = new SoundLine(AUDIO_RATE);
    this.outs = []; // the call's own file first, then one per picture
    this.held = null; // the newest frame (kept: a zoom redraws it)
    this.heldAt = 0;
    this.writing = Promise.resolve();
    this.streams = [];
    this.beat = null;
    this.at = { store: 0, meta: 0, tell: 0 };
    this.lostFrames = 0;
    this.audioInfo = null;
  }

  get main() {
    return this.outs[0];
  }

  // ------------------------------------------------------------ opening

  // streamId: the tab's capture, handed out by the worker, and tab the size
  // of that tab in real pixels. Without one the
  // browser's own box asks which window to share.
  async open({ streamId = null, tab = null, size = '1080', mic = false, heard = true }) {
    const box = BOX[size] || BOX[1080];
    const k = tab ? Math.min(1, box[0] / tab.w, box[1] / tab.h) : 1;
    const [w, h] = tab ? [tab.w, tab.h].map((x) => 2 * Math.round((x * k) / 2)) : box;
    this.size = size;
    const media = navigator.mediaDevices;
    this.stream = streamId
      ? await media.getUserMedia({
          audio: { mandatory: { chromeMediaSource: 'tab', chromeMediaSourceId: streamId } },
          video: { mandatory: { chromeMediaSource: 'tab', chromeMediaSourceId: streamId, maxWidth: w, maxHeight: h, maxFrameRate: 30 } },
        })
      : await media.getDisplayMedia({
          video: { width: { max: w }, height: { max: h }, frameRate: { max: 30 } },
          audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false },
          systemAudio: 'include',
          windowAudio: 'window',
          selfBrowserSurface: 'exclude',
          surfaceSwitching: 'exclude',
        });
    this.streams.push(this.stream);
    const [track] = this.stream.getVideoTracks();
    this.hasSound = this.stream.getAudioTracks().length > 0;
    // The tab was closed, or sharing was stopped: what there is gets saved.
    track.addEventListener('ended', () => this.stop('closed'));

    // Two sound machines. The recording's own plays to nothing, so unplugging
    // a headset cannot stall it; the other lets the user go on hearing a tab,
    // which the browser silences while it is captured.
    this.mix = new AudioContext({ sampleRate: AUDIO_RATE, sinkId: { type: 'none' } });
    this.out = this.mix.createMediaStreamDestination();
    this.out.channelCount = 2;
    this.meters = { call: this.mix.createAnalyser(), mic: this.mix.createAnalyser() };
    for (const m of Object.values(this.meters)) {
      m.fftSize = 16384; // a third of a second: all of it since the last report
      m.connect(this.out);
    }
    // Keeps the line running while nobody speaks and nothing is shared.
    const hum = this.mix.createConstantSource();
    hum.offset.value = 0;
    hum.connect(this.out);
    hum.start();
    if (this.hasSound) {
      const only = new MediaStream(this.stream.getAudioTracks());
      this.mix.createMediaStreamSource(only).connect(this.meters.call);
      if (streamId) {
        this.ear = new AudioContext({ latencyHint: 'interactive' });
        this.volume = this.ear.createGain();
        this.ear.createMediaStreamSource(only).connect(this.volume).connect(this.ear.destination);
        this.setHeard(heard);
        this.ear.resume().catch(() => {});
      }
    }
    await this.mix.resume();
    if (mic) await this.setMic(true);

    this.read(track, (frame) => this.onFrame(frame)).catch((e) => this.fail(e));
    this.read(this.out.stream.getAudioTracks()[0], (data) => this.onSound(data)).catch((e) => this.fail(e));
    await this.until(() => this.held, PICTURE_MS, problem('picture', 'The browser gave no picture. Bring the call’s tab to the front, then press Record call again.'));
    const { displayWidth: fw, displayHeight: fh } = this.held;
    // Never bigger than what comes in: scaling up only makes a bigger file.
    this.shape = fitSize(fw, fh, Math.min(Number(size) || 1080, fw, fh));
    this.outs.push(new Out(this, this.session, { shape: this.shape, bitrate: BITRATE[this.size] || BITRATE[1080], main: true }));
    await this.makeEncoders();
    return { w: this.shape.w, h: this.shape.h, sound: this.hasSound, mic: !!this.mic };
  }

  async until(test, ms, error) {
    const end = performance.now() + ms;
    while (!test()) {
      if (performance.now() > end) throw error;
      await new Promise((r) => setTimeout(r, 50));
    }
  }

  async read(track, take) {
    const reader = new MediaStreamTrackProcessor({ track }).readable.getReader();
    for (;;) {
      const { value, done } = await reader.read();
      if (done) return;
      if (this.state === 'ending') value.close();
      else take(value);
    }
  }

  async makeEncoders() {
    await this.main.makeVideo();
    this.acfg = await pickAudioConfig();
    if (!this.acfg) return;
    this.aenc = new AudioEncoder({
      output: (chunk, meta) => this.onSoundChunk(chunk, meta),
      error: (e) => {
        console.warn('[RedDot sink] call sound', e);
        this.aenc = null;
      },
    });
    this.aenc.configure(this.acfg);
  }

  // ------------------------------------------------------------ pictures

  // Where each file looks: main is the call's own (null: the whole call),
  // files the pictures that have their own (sessionId -> place or null).
  view({ main = null, files = {} } = {}) {
    const now = performance.now();
    this.main?.aim(main, now);
    for (const o of this.outs.slice(1)) if (o.session.id in files) o.aim(files[o.session.id], now);
    // Picked before Record: the file starts there, it doesn't zoom in.
    if (this.state === 'opening') for (const o of this.outs) o.view.ms = 0;
  }

  // A picture gets a file of its own, from now on.
  async addOut({ session, place = null }) {
    if (this.state === 'ending' || !this.main) return { ok: false, code: 'gone' };
    if (this.outs.length > FILES_MAX) return { ok: false, code: 'full', error: `At most ${FILES_MAX} pictures get a file of their own.` };
    if (this.outs.some((o) => o.session.id === session.id)) return { ok: true };
    const fw = this.held?.displayWidth || this.shape.w;
    const fh = this.held?.displayHeight || this.shape.h;
    const shape = place ? fileShape(place.w * fw, place.h * fh, this.shape) : fileShape(fw, fh, this.shape);
    const t0 = this.clock.t0 == null ? 0 : this.clock.at(performance.now());
    const o = new Out(this, session, { shape, bitrate: rateFor(shape.h), t0 });
    o.aim(place);
    o.view.ms = 0; // starts on its picture, no zoom in
    await o.makeVideo();
    this.outs.push(o);
    return { ok: true, w: shape.w, h: shape.h };
  }

  // A picture's own file ends now; the call goes on.
  async dropOut(sessionId) {
    const o = this.outs.find((x) => x.session.id === sessionId && !x.main);
    if (!o) return { ok: false, code: 'gone' };
    this.outs = this.outs.filter((x) => x !== o);
    await this.endOut(o, this.clock.t0 == null ? 0 : this.clock.at(performance.now()), 'stopped');
    return { ok: true };
  }

  async endOut(o, end, why) {
    const lend = o.local(end);
    if (this.held && lend - o.lastV > 0.01 && o.lastV >= 0) o.encode(this.held, end - 0.005, performance.now());
    await o.flush();
    o.store(Infinity);
    o.meta(end);
    o.close();
    await this.writing;
    this.onEnd({ sessionId: o.session.id, tabId: this.tabId, why, recorded: o.runs.list.length ? Math.max(0, lend) : 0, opened: true, part: true, of: this.session.id });
  }

  outFailed(o, e) {
    if (o.main) return this.fail(e);
    console.warn('[RedDot sink] a picture’s own file', e);
    if (this.outs.includes(o)) this.dropOut(o.session.id);
  }

  // Its session was discarded: that file stops, or the whole call does.
  gone(o) {
    if (o.main) this.stop('gone');
    else if (this.outs.includes(o)) {
      this.outs = this.outs.filter((x) => x !== o);
      o.close();
    }
  }

  // ------------------------------------------------------------ running

  start() {
    const now = performance.now();
    this.vstamp.fix();
    this.astamp.fix();
    this.clock.start(now);
    this.state = 'rec';
    this.encodeHeld(0, now);
    this.tell(now);
  }

  pause(on) {
    const now = performance.now();
    if (on && this.state === 'rec') {
      this.clock.pause(now);
      this.state = 'paused';
      for (const o of this.outs) o.runs.close(o.local(this.clock.at(now)));
      this.at.meta = 0;
    } else if (!on && this.state === 'paused') {
      this.clock.resume(now);
      this.state = 'rec';
      for (const o of this.outs) {
        o.needKey = true;
        o.took = null; // what is on screen now, not what was there when it paused
      }
      this.encodeHeld(this.clock.at(now), now);
    }
    this.tell(now);
  }

  setHeard(on) {
    this.heard = !!on;
    if (this.volume) this.volume.gain.value = on ? 1 : 0;
  }

  // Throws (NotAllowedError) until the browser has been told yes once.
  async setMic(on) {
    if (!on) {
      for (const t of this.mic?.stream.getTracks() || []) t.stop();
      this.mic?.node.disconnect();
      this.mic = null;
      return;
    }
    if (this.mic) return;
    const stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true } });
    const node = this.mix.createMediaStreamSource(stream);
    node.connect(this.meters.mic);
    this.mic = { stream, node };
    stream.getAudioTracks()[0].addEventListener('ended', () => this.setMic(false));
  }

  hold(frame) {
    this.held?.close();
    this.held = frame;
    this.heldAt = performance.now();
  }

  onFrame(frame) {
    const now = performance.now();
    const ms = this.vstamp.at(frame.timestamp, now);
    this.hold(frame);
    if (this.state === 'rec') this.encodeHeld(this.clock.at(ms), now);
  }

  // Gives the newest frame, at second t, to every file that wants it: one
  // that has not had it yet, or one that is zooming. A busy encoder is
  // offered it again on the next beat of the sound, so a last change is
  // never lost.
  encodeHeld(t, now = performance.now(), beat = false) {
    const frame = this.held;
    if (!frame) return;
    for (const o of this.outs) if (o.wants(frame, now, beat)) o.encode(frame, t, now);
  }

  onSoundChunk(chunk, meta) {
    if (meta?.decoderConfig && !this.audioInfo) {
      const c = meta.decoderConfig;
      this.audioInfo = { codec: c.codec, mb: mbAudioCodec(c.codec), sampleRate: c.sampleRate, numberOfChannels: c.numberOfChannels, description: c.description ? toB64(bytesOf(c.description)) : null };
      this.session.audio = this.audioInfo;
      this.at.meta = 0;
    }
    const data = new ArrayBuffer(chunk.byteLength);
    chunk.copyTo(data);
    const s = { t: chunk.timestamp / 1e6, d: (chunk.duration || 0) / 1e6, data };
    for (const o of this.outs) o.hear(s);
  }

  onSound(data) {
    const now = performance.now();
    if (this.beat != null && now - this.beat > SLEPT_MS && this.clock.t0 != null) {
      this.clock.skip(now - this.beat);
      for (const o of this.outs) o.needKey = true;
    }
    this.beat = now;
    const ms = this.astamp.at(data.timestamp, now);
    if (this.state === 'rec' && this.aenc?.state === 'configured') this.encodeSound(data, this.clock.at(ms));
    data.close();
    if (this.state === 'rec' && this.held) this.encodeHeld(this.clock.at(now), now, true);
    if (this.clock.t0 != null) this.tick(now);
  }

  encodeSound(data, t) {
    const n = data.numberOfFrames;
    const put = this.line.place(n, t);
    const send = (planes, count, at) => {
      const block = new AudioData({ format: 'f32-planar', sampleRate: AUDIO_RATE, numberOfFrames: count, numberOfChannels: 2, timestamp: Math.round(at * 1e6), data: planes });
      this.aenc.encode(block);
      block.close();
    };
    // Silence goes in by the second, so a long hole never asks for one huge block.
    for (let left = put.silence, at = put.t - put.silence / AUDIO_RATE; left > 0; ) {
      const some = Math.min(left, AUDIO_RATE);
      send(new Float32Array(some * 2), some, at);
      left -= some;
      at += some / AUDIO_RATE;
    }
    const keep = n - put.skip;
    if (keep <= 0) return;
    const planes = new Float32Array(keep * 2);
    for (let c = 0; c < 2; c++) {
      data.copyTo(planes.subarray(c * keep, (c + 1) * keep), { planeIndex: Math.min(c, data.numberOfChannels - 1), format: 'f32-planar', frameOffset: put.skip, frameCount: keep });
    }
    send(planes, keep, put.t);
  }

  // ------------------------------------------------------------ storing

  tick(now) {
    if (now - this.at.store >= STORE_MS) {
      this.at.store = now;
      for (const o of this.outs) o.store(this.clock.at(now) - SETTLE);
    }
    if (now - this.at.meta >= META_MS) {
      this.at.meta = now;
      for (const o of this.outs) o.meta(this.state === 'ending' ? null : this.clock.at(now));
    }
    if (now - this.at.tell >= TELL_MS) this.tell(now);
    if (!this.shot && this.clock.at(now) > 2) this.takeShot();
  }

  write(fn) {
    this.writing = this.writing.then(fn).catch((e) => {
      console.warn('[RedDot sink] storing a call', e);
      this.stop(e?.name === 'QuotaExceededError' ? 'full' : 'storage');
    });
  }

  // The card's picture, from the newest frame, once the call is under way.
  takeShot() {
    this.shot = true;
    const track = this.stream.getVideoTracks()[0];
    const el = document.createElement('video');
    el.muted = true;
    el.srcObject = new MediaStream([track]);
    el.onloadeddata = () => {
      const c = document.createElement('canvas');
      c.width = THUMB_W;
      c.height = Math.round((THUMB_W * el.videoHeight) / el.videoWidth) || 180;
      c.getContext('2d').drawImage(el, 0, 0, c.width, c.height);
      const thumb = c.toDataURL('image/jpeg', 0.7);
      el.srcObject = null;
      this.write(() => patchSession(this.session.id, { thumb }));
    };
    el.play().catch(() => {});
  }

  level(name) {
    const m = this.meters[name];
    this.buf ||= new Float32Array(m.fftSize);
    m.getFloatTimeDomainData(this.buf);
    let top = 0;
    for (const x of this.buf) top = Math.max(top, Math.abs(x));
    // Loudness as it is heard: -60 dB is nothing, 0 dB is all of it.
    return top > 0.001 ? Math.min(1, 1 + (20 * Math.log10(top)) / 60) : 0;
  }

  status(now = performance.now()) {
    return {
      sessionId: this.session.id,
      tabId: this.tabId,
      state: this.state,
      recorded: this.clock.at(now),
      call: this.level('call'),
      my: this.mic ? this.level('mic') : 0,
      mic: !!this.mic,
      sound: this.hasSound,
      heard: this.heard !== false,
      out: this.shape || null,
      lost: this.lostFrames,
      focus: !!this.main?.target,
      files: this.outs.slice(1).map((o) => o.session.id),
    };
  }

  tell(now) {
    this.at.tell = now;
    this.onTell(this.status(now));
  }

  // ------------------------------------------------------------ ending

  fail(e) {
    if (this.state === 'ending') return;
    console.error('[RedDot sink] call', e);
    this.stop('failed');
  }

  // why: stopped (by hand) | closed | full | storage | failed | gone
  stop(why = 'stopped') {
    this.ended ||= this.finish(why);
    return this.ended;
  }

  async finish(why) {
    const now = performance.now();
    const end = this.clock.at(now);
    const was = this.state;
    this.state = 'ending';
    // Said at once: until the last pieces are stored, every card shows it
    // saving. It kept showing REC, and Stop looked like it did nothing.
    if (was !== 'opening') this.tell(now);
    const outs = this.outs;
    if (was !== 'opening') {
      // The last frame stands until the end.
      if (this.held && was === 'rec') for (const o of outs) if (o.local(end) - o.lastV > 0.01 && o.lastV >= 0) o.encode(this.held, end - 0.005, now);
      await Promise.all([...outs.map((o) => o.flush()), this.aenc?.state === 'configured' ? Promise.race([this.aenc.flush().catch(() => {}), new Promise((r) => setTimeout(r, FLUSH_MS))]) : null]);
      for (const o of outs) {
        o.runs.close(o.local(end));
        o.store(Infinity);
        o.meta();
      }
    }
    this.release();
    await this.writing;
    this.onEnd({ sessionId: this.session.id, tabId: this.tabId, why, recorded: this.main?.runs.list.length ? end : 0, opened: was !== 'opening' });
    for (const o of outs.slice(1)) this.onEnd({ sessionId: o.session.id, tabId: this.tabId, why, recorded: o.runs.list.length ? Math.max(0, o.local(end)) : 0, opened: was !== 'opening', part: true, of: this.session.id });
  }

  release() {
    this.held?.close();
    this.held = null;
    for (const s of [...this.streams, this.mic?.stream]) for (const t of s?.getTracks() || []) t.stop();
    for (const o of this.outs) o.close();
    if (this.aenc && this.aenc.state !== 'closed') this.aenc.close();
    this.mix?.close().catch(() => {});
    this.ear?.close().catch(() => {});
  }
}
