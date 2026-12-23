// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Records a video by keeping the pieces its site sends, instead of filming
// the picture: nothing is encoded again, no frame can be missed, and it goes
// as fast as the player loads.
//
// Same port, session, timeline, saving and status as the Recorder; only where
// the frames come from differs:
//   catch-page.js (page's world) copies each piece -> PageLink -> Splitter
//   puts pieces back into whole parts -> mediabunny reads the frames ->
//   stored like a recording's own.
//
// Stored: video runs on the timeline, each in one format (run.c, an index in
// session.vcfgs), and sound in its own runs (session.aruns), since a player
// loads the two apart. A stretch counts as covered only once both are in:
// the part of a run without sound is cut out of it until the sound comes.

import { Recorder, RecError, mbVideoCodec, ROOM_MS } from './recorder.js';
import { Splitter, withInit } from '../kit/pieces.js';
import { getSettings } from '../kit/settings.js';
import { toB64 } from '../kit/b64.js';
import { merge, uncovered } from '../kit/ranges.js';
import { SOUND_RUNS } from './timeline.js';
import { quietedByUs } from './quieted.js';

const FOREVER = 1e9; // "to the end", in a form that survives JSON
const FIRST_PART_MS = 8000; // nothing readable by then: film it instead
const YT_BEST = 1080;
const ABUTS = 0.1; // parts this close belong together
const REORDER = 1; // how far frames stored out of showing order can reach back
const TAIL = 64; // of a run's newest frames remembered to tell old from new
const AGAIN_MS = 4000; // long enough for a stretch asked for again to show up
const REFUSED_MS = 12000; // a stretch asked for again and not sent by then, in the page's own time
const STEP_MAX_MS = 1000; // the most one check adds to that wait (see checkAgain)
const SOUND_SLIVER = 0.15; // sound missing for less than this is not a hole
const BATCH = 3 * 1024 * 1024; // bytes of pieces per message to the worker

// Max: the playhead waits this far behind the end of what is loaded, so the
// player always has something to load and never runs dry (running dry makes
// it pick a worse picture).
const RESERVE = 8;
const RESERVE_MIN = 0.3;
const SLOW_MS = 2000;
const QUIET_MS = 1500;
const STUCK_MS = 20000;

let reader = null; // mediabunny, loaded by the first catch on a page
const loadReader = () => (reader ||= import('../vendor/mediabunny/mediabunny.min.mjs'));

// A fresh recording of a clip this short may have begun on an ad.
const AD_MAX_SECONDS = 90;

const READABLE = /^(video|audio)\/(mp4|webm)\b/i;
const PAST = 30; // prints of players gone, kept to tell their files from unknown ones
const hasSound = (mime) => /^audio\//i.test(mime) || /mp4a|opus|ac-3|ec-3|flac|vorbis/i.test(mime);

// The agent's line to catch-page.js; one per frame.
export class PageLink {
  constructor() {
    this.streams = new Map(); // blob: address -> [{ id, mime, mode, prints }]
    this.takers = new Map(); // blob: address -> Catcher
    this.asks = new Map();
    this.rid = 0;
    this.port = null;
  }

  // False on a page that was open before RedDot was (it needs a reload).
  connect() {
    if (this.port) return true;
    let here = false;
    const yes = () => {
      here = true;
    };
    document.addEventListener('reddot-catch!', yes);
    document.dispatchEvent(new CustomEvent('reddot-catch?'));
    document.removeEventListener('reddot-catch!', yes);
    if (!here) return false;
    const { port1, port2 } = new MessageChannel();
    port1.onmessage = (e) => this.hear(e.data);
    this.port = port1;
    window.postMessage({ reddot: 'catch' }, '*', [port2]);
    return true;
  }

  hear(m) {
    if (m.op === 'info') this.streams.set(m.url, m.tracks);
    else if (m.op === 'closed') this.forget(m.url);
    if (m.rid) {
      this.asks.get(m.rid)?.(m);
      this.asks.delete(m.rid);
      return;
    }
    this.takers.get(m.url)?.hear(m);
  }

  say(m) {
    this.port?.postMessage(m);
  }

  ask(m, ms = 2000) {
    const rid = ++this.rid;
    return new Promise((resolve) => {
      this.asks.set(rid, resolve);
      setTimeout(() => resolve(null), ms);
      this.say({ ...m, rid });
    });
  }

  attach(url, taker, fresh) {
    this.takers.set(url, taker);
    this.say({ op: 'attach', url, fresh });
  }

  detach(url, taker) {
    if (this.takers.get(url) !== taker) return;
    this.takers.delete(url);
    this.say({ op: 'detach', url });
  }

  can(v) {
    if (!v.currentSrc?.startsWith('blob:') || v.mediaKeys || v.srcObject) return false;
    const tracks = this.streams.get(v.currentSrc);
    return !!tracks?.length && tracks.every((t) => READABLE.test(t.mime) && t.mode !== 'sequence');
  }

  forget(url) {
    const tracks = this.streams.get(url);
    if (tracks) this.past = [...(this.past || []), ...tracks.flatMap((t) => t.prints || [])].slice(-PAST);
    this.streams.delete(url);
  }

  // What players the page no longer shows were given: their files are clips
  // scrolled past, not ones RedDot can't place. live: the addresses videos play.
  pastPrints(live) {
    const open = [...this.streams].filter(([url]) => !live.has(url)).flatMap(([, tracks]) => tracks.flatMap((t) => t.prints || []));
    return [...(this.past || []), ...open].slice(-PAST);
  }

  // Which files its player was given, as frame sizes (kit/print.js). null:
  // this page can't say, because its hand in the page is missing or older than
  // this RedDot (the tab was open across an update). [] : nothing seen yet.
  prints(v) {
    const tracks = this.streams.get(v?.currentSrc);
    if (!tracks?.length || tracks.some((t) => !Array.isArray(t.prints))) return null;
    return tracks.flatMap((t) => t.prints);
  }

  close() {
    this.say({ op: 'bye' });
    this.port?.close();
    this.port = null;
  }
}

export class Catcher extends Recorder {
  constructor(video, opts) {
    super(video, opts);
    this.link = opts.link;
    this.method = 'catch';
    this.url = '';
    this.parts = new Map(); // track id -> { split, init, ready }
    this.work = Promise.resolve();
    this.vcfgs = [];
    this.acfgs = [];
    this.aruns = [];
    this.needSound = false;
    this.lastPiece = 0;
    this.seen = 0; // pieces the page sent since tap()
    this.reading = 0; // of those, not read yet
    this.placed = []; // times of the parts stored since the source changed
    this.max = null;
    this.stuck = false;
    this.again = null; // stretch taken out of the player to be sent again
    this.refused = []; // stretches it did not send again
    this.settled = []; // stretches asked for in a better picture, and left as they are
    this.fix = null; // the one being asked for now
  }

  // ------------------------------------------------------------ lifecycle

  async start({ max = false, ...opts } = {}) {
    const v = this.v;
    if (v.mediaKeys) throw new RecError('drm', 'This video is DRM-protected. Its pieces are locked.');
    await this.open({ ...opts, method: 'catch' });
    const s = this.session;
    this.vcfgs = s.vcfgs || [];
    this.acfgs = s.acfgs || [];
    this.aruns = (s.aruns || []).map((a) => ({ ...a }));
    const settings = await getSettings();
    this.autoSaveOn = settings.save.auto !== false;
    this.soundOn = settings.rec.sound !== false || this.acfgs.length > 0 || !!s.output;
    this.wanted = true;
    this.acfg = this.soundOn ? {} : null;
    this.atrack = true;
    this.out = s.out || { w: v.videoWidth, h: v.videoHeight };
    this.bind();
    const first = new Promise((resolve, reject) => {
      this.firstPart = resolve;
      this.noParts = reject;
    });
    first.catch(() => {});
    const pin = await this.link.ask({ op: 'quality', url: v.currentSrc, want: YT_BEST });
    // A better picture is on its way: what was loaded so far is not wanted.
    this.tap(v.currentSrc, !!pin?.changed);
    this.timers = [
      setInterval(() => this.flush(), 250),
      setInterval(() => this.sendMeta(), 1000),
      setInterval(() => this.emitStatus(), 500),
      setInterval(() => this.follow(), 400),
      setInterval(() => this.pull(), 250),
      setInterval(() => this.checkRoom(), ROOM_MS),
    ];
    if (!this.resumed) {
      const late = setTimeout(() => this.noParts(new RecError('nocatch', 'No piece could be read.')), FIRST_PART_MS);
      try {
        await first;
      } catch (e) {
        this.post({ op: 'stop', session: s.id });
        this.shutdown('nocatch');
        throw e;
      } finally {
        clearTimeout(late);
      }
    }
    if (max) this.startMax();
    this.emitStatus();
    return this;
  }

  bind() {
    const v = this.v;
    const on = (target, event, fn) => {
      target.addEventListener(event, fn);
      this.listeners.push(() => target.removeEventListener(event, fn));
    };
    for (const e of ['loadedmetadata', 'durationchange', 'emptied']) on(v, e, () => this.follow());
    on(v, 'pause', () => (this.metaDirty = true));
    on(window, 'pagehide', () => {
      this.pageHidden = true;
      this.flush(true);
      this.sendMeta(true);
    });
    on(window, 'pageshow', (e) => {
      this.pageHidden = false;
      if (e.persisted) this.reconnect();
    });
  }

  shutdown(reason) {
    if (this.closed) return;
    this.endMax();
    this.link.detach(this.url, this);
    this.link.say({ op: 'quality-back' });
    super.shutdown(reason);
    this.pipe?.close();
    // The encoder's flush closes the port in a recording; there is none here.
    this.port?.disconnect();
    this.port = null;
  }

  // YouTube says so on its player; nowhere else does anyone.
  adShowing() {
    return !!this.v.closest('.ad-showing, .ad-interrupting');
  }

  // An ad is in whole within a second or two, long before the video it runs
  // in front of. It must not save itself as that video: a short clip waits
  // until it has played out (or Max asked for it at once), and main.js moves
  // the recording over if a longer clip takes its place.
  mayBeAd() {
    if (this.adShowing()) return true;
    const { key } = this.session;
    if (this.resumed || this.wasMax || this.max || key?.reel || !(key?.duration <= AD_MAX_SECONDS)) return false;
    const v = this.v;
    if (v.ended || (Number.isFinite(v.duration) && v.currentTime > v.duration - 1)) this.playedOut = true;
    return !this.playedOut;
  }

  notYet() {
    return this.mayBeAd() || (!!this.max && !!this.lesser());
  }

  // Pieces already handed over are stored before the stop is.
  async stop() {
    if (!this.session || this.closed || this.stopping) return;
    this.stopping = true;
    this.link.detach(this.url, this);
    await Promise.race([this.work, new Promise((r) => setTimeout(r, 3000))]);
    this.wanted = false;
    this.flush(true);
    this.sendMeta(true);
    this.post({ op: 'stop', session: this.session.id });
    this.shutdown('stopped');
  }

  // Pieces come whether or not the tab is in front, and ahead of where the
  // video is playing: neither a hidden tab nor a pause stops them by itself.
  pauseReason() {
    const v = this.v;
    if (!this.wanted) return 'stopped';
    if (this.pageHidden) return 'left';
    if (!this.sameSource()) return 'other';
    if (this.max || Date.now() - this.lastPiece < 2500) return null;
    if (v.ended) return 'ended';
    if (v.paused) return 'paused';
    if (v.readyState < 3 && !v.seeking) return 'buffering';
    return null;
  }

  // ------------------------------------------------------------ the source

  tap(url, fresh = false) {
    if (this.url && this.url !== url) this.link.detach(this.url, this);
    this.url = url;
    this.parts.clear();
    this.placed = [];
    this.again = null;
    this.refused = [];
    this.settled = [];
    this.fix = null;
    this.seen = 0;
    this.link.attach(url, this, fresh);
  }

  // A player gives the element a new source for another quality, after an ad,
  // or when it recovers. Ours is taken up again once it is the same clip.
  follow() {
    if (this.closed || this.stopping || !this.wanted) return;
    const src = this.v.currentSrc;
    if (src !== this.url && this.sameSource() && this.link.can(this.v)) this.tap(src);
    this.checkAgain();
  }

  // Some players (TikTok's) keep their own list of what they loaded and never
  // send a stretch twice. The video would hang at the hole: step over it, and
  // leave that stretch for after a reload.
  //
  // The wait is counted in the page's own time, not the clock's. A tab in the
  // background (muted, as Auto leaves it) has its timers slowed to about one
  // a minute, the player's as well as ours: by the clock every stretch asked
  // for would look refused, and Auto would end with the rest missing. Each
  // check adds at most a second, so a slowed page gets as many turns to send
  // it as a running one.
  checkAgain(now = Date.now()) {
    const g = this.again;
    if (!g || !this.sameSource()) return;
    g.waited = (g.waited || 0) + Math.min(STEP_MAX_MS, Math.max(0, now - (g.last ?? g.at)));
    g.last = now;
    if (this.buffersAt(g.from + 0.3)) this.again = null;
    else if (g.waited > REFUSED_MS) {
      this.again = null;
      this.refused = merge([...this.refused, [g.from, g.to]]);
      const v = this.v;
      if (v.currentTime >= g.from - 0.5 && v.currentTime < g.to) {
        const b = v.buffered;
        for (let i = 0; i < b.length; i++) {
          if (b.end(i) < g.to) continue;
          v.currentTime = Math.max(b.start(i), g.to) + 0.1;
          break;
        }
      }
    }
  }

  // The gaps this player can still be asked for. Once it has refused one,
  // nothing more is taken out of it: only what it has yet to load counts.
  openGaps(gaps) {
    return this.refused.length ? gaps.filter(([a]) => !this.buffersAt(a + 0.3) && !this.refused.some(([x, y]) => a >= x - 0.5 && a < y)) : gaps;
  }

  // Taken out of the player, a stretch is loaded again as it plays there.
  // Never while pieces wait to be read: on a busy computer what looks like a
  // gap may be among them, and a player like TikTok's would not send it twice.
  async resend(from, to) {
    if (this.reading) return false;
    const url = this.url;
    const did = await this.link.ask({ op: 'evict', url, from, to, seen: this.seen });
    if (did?.ok && url === this.url) this.again = { from, to, at: Date.now() };
    return !!did?.ok;
  }

  hear(m) {
    if (this.closed || m.op === 'info' || m.op === 'caught-up') return;
    if (m.op === 'closed') return;
    if (m.op === 'piece') {
      this.lastPiece = Date.now();
      this.seen += 1;
    }
    // In order, one at a time: a part is only readable after the ones before.
    this.reading += 1;
    this.work = this.work
      .then(() => this.read(m))
      .catch((e) => this.unreadable(e))
      .finally(() => {
        this.reading -= 1;
        this.pull();
      });
  }

  unreadable(e) {
    console.warn('[RedDot] piece not readable', e);
    this.noParts?.(new RecError('nocatch', 'This site’s pieces could not be read.'));
  }

  trackOf(m) {
    let t = this.parts.get(m.id);
    if (!t) {
      const mime = this.link.streams.get(m.url)?.find((x) => x.id === m.id)?.mime || '';
      t = { split: new Splitter(mime), init: null, about: null };
      this.parts.set(m.id, t);
    }
    return t;
  }

  async read(m) {
    if (this.closed || m.url !== this.url) return;
    const t = this.trackOf(m);
    if (m.op === 'abort') return void t.split.reset();
    if (m.op === 'type') return void t.split.type(m.mime);
    if (m.op === 'init') {
      for (const x of t.split.push(new Uint8Array(m.data))) if (x.kind === 'init') this.setInit(t, x.bytes);
      t.split.reset();
      return;
    }
    if (m.mode === 'sequence') throw new Error('the player lets the browser place its pieces');
    // Another clip is in the player (an ad in the same source): not ours.
    if (Number.isFinite(this.v.duration) && this.v.currentSrc === this.url && !this.sameSource()) return;
    for (const x of t.split.push(new Uint8Array(m.data))) {
      if (x.kind === 'init') this.setInit(t, x.bytes);
      else if (t.init) await this.part(t, x.bytes, m);
    }
    if (t.split.broken) throw new Error('unknown layout');
  }

  setInit(t, bytes) {
    t.init = bytes;
    t.about = null;
  }

  async part(t, bytes, { off = 0, from = 0, to = Infinity }) {
    const M = await loadReader();
    const input = new M.Input({ source: new M.BufferSource(withInit(t.init, bytes)), formats: [M.MP4, M.WEBM] });
    const frames = async (track) => {
      const out = [];
      for await (const p of new M.EncodedPacketSink(track).packets()) {
        const at = p.timestamp + off;
        if (at + p.duration > from && at < to) out.push({ t: at, d: p.duration, key: p.type === 'key', data: p.data });
      }
      return out;
    };
    const video = await input.getPrimaryVideoTrack();
    const audio = await input.getPrimaryAudioTrack();
    // Sound only (a stream with no picture, or Output: Audio only): the
    // picture's pieces are not kept, and the sound carries the timeline.
    if (this.alone()) {
      if (audio) {
        if (!t.about) t.about = { v: null, a: this.config('a', await audio.getDecoderConfig()) };
        if (t.about.a != null) this.placeAlone(await frames(audio), t.about.a);
      }
      this.metaDirty = true;
      if (document.hidden) {
        this.flush();
        this.sendMeta();
        this.emitStatus();
      }
      return;
    }
    if (!t.about) {
      t.about = { v: null, a: null };
      if (video) t.about.v = this.config('v', await video.getDecoderConfig());
      if (audio) t.about.a = this.config('a', await audio.getDecoderConfig());
    }
    if (video && t.about.v != null) this.placeVideo(await frames(video), t.about.v);
    if (audio && t.about.a != null && this.soundOn) this.placeSound(await frames(audio), t.about.a);
    this.recut();
    this.metaDirty = true;
    // Timers in a hidden tab run once a second, later once a minute; the
    // pieces do not wait for them.
    if (document.hidden) {
      this.flush();
      this.sendMeta();
      this.emitStatus();
    }
  }

  config(kind, cfg) {
    if (!cfg) throw new Error('unknown format');
    const d = cfg.description;
    const description = d ? toB64(ArrayBuffer.isView(d) ? new Uint8Array(d.buffer, d.byteOffset, d.byteLength) : new Uint8Array(d)) : null;
    const c =
      kind === 'v'
        ? { codec: cfg.codec, mb: mbVideoCodec(cfg.codec), codedWidth: cfg.codedWidth, codedHeight: cfg.codedHeight, description }
        : { codec: cfg.codec, mb: soundCodec(cfg.codec), sampleRate: cfg.sampleRate, numberOfChannels: cfg.numberOfChannels, description };
    const list = kind === 'v' ? this.vcfgs : this.acfgs;
    const same = JSON.stringify(c);
    let i = list.findIndex((x) => JSON.stringify(x) === same);
    if (i < 0) {
      i = list.push(c) - 1;
      this.queueMeta(kind === 'v' ? { vcfgs: list, video: list[0] } : { acfgs: list, audio: list[0] });
      if (kind === 'v') this.session.video = list[0];
      else this.session.audio = list[0];
    }
    return i;
  }

  // ------------------------------------------------------------ placing

  // A part of the picture goes on the run it carries on, or starts one at its
  // first key frame. A better picture takes the place of a worse one; the
  // same stretch loaded twice is kept once.
  placeVideo(list, c) {
    if (!list.length) return;
    const tl = this.timeline;
    const h = Math.min(this.vcfgs[c].codedWidth, this.vcfgs[c].codedHeight);
    const span = (xs) => [Math.min(...xs.map((p) => p.t)), Math.max(...xs.map((p) => p.t + p.d))];
    let [s, e] = span(list);
    const endOf = (r) => tl.endOf(r);
    // Sent again and longer than before: the part goes on right after the last
    // frame stored, in the order they are stored. Starting a new run instead
    // would cost the frames around its first key frame. Only when nothing in
    // it is from before that run: that would be dropped here.
    const sent = tl.runs.find((r) => r.c === c && r.newest != null && s >= r.start - 0.002 && list.some((p) => Math.abs(p.t - r.newest) < 0.002));
    if (sent) {
      const rest = list.slice(list.findIndex((p) => Math.abs(p.t - sent.newest) < 0.002) + 1);
      if (!rest.length) {
        this.placed.push((s + e) / 2);
        return this.arrived();
      }
      list = rest;
      [s, e] = span(list);
    }
    let run = sent || tl.runs.find((r) => r.c === c && this.carriesOn(r, list, s)) || null;
    if (!run) {
      const k = list.findIndex((p) => p.key);
      if (k < 0) return;
      list = list.slice(k).filter((p) => p.t >= list[k].t - 0.0005);
      [s, e] = span(list);
    }
    // The run it carries on does not count: what reaches back into it is new.
    const good = merge(tl.runs.filter((r) => r !== run && r.h >= h).flatMap((r) => uncovered(r.start, endOf(r), r.worse || [])));
    // A part can be a single frame (some sites send a key frame by itself), so
    // "nothing new in it" is judged against its own length.
    if (uncovered(s, e, good).reduce((n, [a, b]) => n + b - a, 0) < Math.min(ABUTS, (e - s) / 2)) {
      this.placed.push((s + e) / 2);
      return this.arrived();
    }
    for (const r of tl.runs) {
      if (r === run || endOf(r) <= s || r.start >= e) continue;
      const next = tl.keyAfter(r, e);
      r.worse = merge([...(r.worse || []), [s, next ?? FOREVER]]);
    }
    if (!run) {
      run = tl.begin(s);
      run.c = c;
      run.h = h;
      run.n = 0;
    }
    for (const p of list) this.queue.push({ r: run.id, k: 'v', q: run.n++, t: p.t, d: p.d, key: p.key, data: p.data });
    for (const p of [...list].sort((a, b) => a.t - b.t)) {
      tl.extend(run, p.t);
      if (p.key) tl.addKey(run, p.t);
    }
    const shown = [...list].sort((a, b) => a.t - b.t);
    run.newest = list.at(-1).t;
    run.tail = [...(run.tail || []), ...shown.map((p) => p.t)].sort((a, b) => a - b).slice(-TAIL);
    if (shown.at(-1).t >= run.last) run.hold = shown.at(-1).d;
    this.vcfg = { codec: this.vcfgs[c].codec };
    this.out = { w: this.vcfgs[c].codedWidth, h: this.vcfgs[c].codedHeight };
    this.placed.push((s + e) / 2);
    this.arrived();
  }

  // Does this part go on from where the run stops? Not simply "starts at its
  // end": a part cut in the middle of a group of frames starts with frames
  // shown before the last one already in (B-frames), so it reaches back.
  carriesOn(r, list, s) {
    const end = this.timeline.endOf(r);
    if (s > end + ABUTS || s < end - REORDER) return false;
    if (!r.tail) return s > end - ABUTS;
    return !list.some((p) => r.tail.some((t) => Math.abs(t - p.t) < 0.002));
  }

  // Keeps only the sound: Output says so, or the player has no picture.
  alone() {
    if (this.session?.output) return true;
    const tracks = this.link.streams.get(this.url) || [];
    return tracks.length > 0 && tracks.every((t) => /^audio\//i.test(t.mime));
  }

  // Sound that carries the timeline itself: each packet goes on the run it
  // carries on, or opens one. Every sound packet can be read on its own, so
  // any one can open a run; a stretch held already is skipped.
  placeAlone(list, c) {
    if (!list.length) return;
    const tl = this.timeline;
    const sorted = [...list].sort((a, b) => a.t - b.t);
    const have = merge(tl.runs.map((r) => [r.start, tl.endOf(r)]));
    for (const p of sorted) {
      const mid = p.t + p.d / 2;
      if (have.some(([a, b]) => mid > a && mid < b)) continue;
      let run = tl.runs.find((r) => r.c === c && r.n != null && Math.abs(p.t - tl.endOf(r)) < 0.06);
      if (!run) {
        run = tl.begin(p.t);
        run.c = c;
        run.h = 0;
        run.n = 0;
        tl.addKey(run, p.t);
      }
      this.queue.push({ r: run.id, k: 'a', q: run.n++, t: p.t, d: p.d, key: true, data: p.data });
      tl.extend(run, p.t);
      run.hold = p.d;
    }
    this.placed.push((sorted[0].t + sorted.at(-1).t + sorted.at(-1).d) / 2);
    this.arrived();
  }

  placeSound(list, c) {
    const have = merge(this.aruns.map((a) => [a.s, a.e]));
    for (const p of list) {
      const mid = p.t + p.d / 2;
      if (have.some(([a, b]) => mid > a && mid < b)) continue;
      let run = this.aruns.find((a) => a.c === c && Math.abs(p.t - a.e) < 0.06);
      if (!run) {
        run = { id: this.aruns.reduce((m, a) => Math.max(m, a.id), 0) + 1, c, s: p.t, e: p.t, n: 0 };
        this.aruns.push(run);
      }
      this.queue.push({ r: SOUND_RUNS + run.id, k: 'a', q: run.n++, t: p.t, d: p.d, key: true, data: p.data });
      run.e = p.t + p.d;
    }
  }

  wantsSound() {
    if (!this.soundOn) return false;
    if (this.acfgs.length) return true;
    return !!this.link.streams.get(this.url)?.some((t) => hasSound(t.mime));
  }

  // What each run may not be used for: what a better one took over, and
  // where the sound is not in yet.
  recut() {
    const tl = this.timeline;
    if (this.alone()) {
      for (const r of tl.runs) r.cuts = merge([...(r.worse || [])]);
      return;
    }
    const sound = this.wantsSound() ? merge(this.aruns.map((a) => [a.s, a.e]), SOUND_SLIVER) : null;
    for (const r of tl.runs) {
      const cuts = [...(r.worse || [])];
      if (sound) {
        const end = tl.endOf(r);
        for (const [a, b] of uncovered(r.start, end, sound)) {
          if (b - a < SOUND_SLIVER) continue;
          cuts.push([a, b >= end - 0.001 ? FOREVER : tl.keyAfter(r, b) ?? FOREVER]);
        }
      }
      r.cuts = merge(cuts);
    }
  }

  // The first part proves the reading: its time must be where the player's
  // own buffer says it put that piece.
  arrived() {
    if (!this.firstPart || this.looking) return;
    this.looking = true;
    const look = (tries) => {
      if (this.closed || !this.firstPart) return;
      if (this.placed.some((t) => this.buffersAt(t))) {
        this.firstPart();
        this.firstPart = null;
      } else if (tries) setTimeout(() => look(tries - 1), 250);
      else this.noParts(new RecError('nocatch', 'The pieces are not where the player puts them.'));
    };
    look(16);
  }

  buffersAt(t) {
    const b = this.v.buffered;
    for (let i = 0; i < b.length; i++) if (t >= b.start(i) - 0.2 && t <= b.end(i) + 0.2) return true;
    return false;
  }

  // ------------------------------------------------------------ controls

  setRate(rate) {
    if (rate === 'max') return this.startMax();
    this.endMax();
    this.v.playbackRate = rate;
  }

  // Go fill: play there. What the player still holds of it is taken out
  // first, or it would not be sent again.
  async seek(t) {
    await Promise.race([this.work, new Promise((r) => setTimeout(r, 3000))]); // what is in but not read yet is no gap
    if (this.closed) return;
    this.fetchAt(t);
    if (this.v.paused) this.v.play().catch(() => {});
  }

  fetchAt(t) {
    const gap = this.openGaps(this.summary()?.gaps || []).find(([a, b]) => t >= a - 0.5 && t < b);
    if (gap && this.buffersAt(t + 0.3)) {
      this.resend(gap[0], gap[1]);
    }
    this.v.currentTime = Math.max(0, t);
  }

  startMax() {
    if (this.max || this.closed) return;
    const v = this.v;
    this.max = { back: { t: v.currentTime, muted: v.muted, rate: v.playbackRate, paused: v.paused }, edge: -1, at: Date.now(), moved: Date.now(), reserve: RESERVE };
    this.stuck = false;
    if (!v.muted) quietedByUs.add(v); // muted by Max, not by the viewer: it keeps its name
    v.muted = true;
    v.playbackRate = 1;
    this.pull();
    this.emitStatus();
  }

  // The viewer gets the player back where it was. When Max ends by itself
  // (every gap in, or the rest refused) it is left paused: by then the file
  // is often saving, and nobody expects the video to start up with sound.
  endMax(why = null) {
    if (!this.max) return;
    const { t, muted, rate, paused } = this.max.back;
    if (why) this.maxEnd = { why, at: Date.now() };
    this.wasMax = true; // an ad that gives way hands it on (main.js)
    this.max = null;
    this.fix = null;
    const v = this.v;
    if (this.sameSource()) {
      const hole = this.refused.find(([a, b]) => t >= a - 0.5 && t < b);
      v.currentTime = hole && !this.buffersAt(t) ? hole[1] + 0.1 : t;
      if (paused || why) v.pause();
    }
    quietedByUs.delete(v);
    v.muted = muted;
    v.playbackRate = rate;
  }

  // Max: keep the playhead just behind the end of what is in, so the player
  // loads the next stretch, until no gap is left.
  pull() {
    const m = this.max;
    if (!m || this.closed || !this.sameSource() || this.adShowing()) return; // an ad plays as it would
    const v = this.v;
    // Judged only with every piece read: a backlog looks like a gap.
    if (this.reading) {
      m.at = m.moved = Date.now();
      return;
    }
    const sum = this.summary();
    if (sum.complete) {
      const low = this.lesser();
      if (low) this.improve(low);
      else this.endMax('done');
      return;
    }
    const gaps = this.openGaps(sum.gaps);
    const gap = gaps.find(([, b]) => b > v.currentTime - m.reserve) || gaps[0];
    const now = Date.now();
    if (!gap) {
      // What is left will not be sent again. Only once it has been quiet: a
      // part just loaded is in the player a moment before it reaches us.
      if (now - Math.max(this.lastPiece || 0, m.quiet ||= now) > QUIET_MS) this.endMax('refused');
      return;
    }
    m.quiet = 0;
    const edge = gap[0];
    if (Math.abs(edge - m.edge) > 0.05) {
      m.edge = edge;
      m.moved = now;
      m.at = now;
      this.stuck = false;
    } else if (now - m.at > SLOW_MS) {
      // Loads only when the playhead is close: come closer.
      m.at = now;
      m.reserve = Math.max(RESERVE_MIN, m.reserve / 2);
      if (now - m.moved > STUCK_MS) this.stuck = true;
    }
    if (v.paused && !v.ended) v.play().catch(() => {});
    if (v.seeking) return;
    const want = Math.max(0, edge - m.reserve);
    const ahead = v.currentTime > edge + 0.5; // past a hole the player skipped
    if (ahead || v.currentTime < want - 1.5) {
      if (ahead || !this.buffersAt(want)) this.fetchAt(ahead ? edge : want);
      else v.currentTime = want;
      if (v.paused) v.play().catch(() => {});
    }
  }

  // The first stretch that came in a smaller picture than the rest (players
  // often open small and grow), unless it was already asked for once more.
  lesser() {
    if (this.refused.length) return null;
    const spans = this.timeline.spans();
    const best = Math.max(0, ...spans.map((x) => x.run.h));
    const low = merge(spans.filter((x) => x.run.h < best).map((x) => [x.start, x.end]), ABUTS);
    return low.flatMap(([a, b]) => uncovered(a, b, this.settled)).find(([a, b]) => b - a > 0.5) || null;
  }

  // Max, with every second in: ask for that stretch again. All in one size,
  // the file is a plain copy; in two, its picture has to be made again.
  improve([from, to]) {
    const v = this.v;
    const now = Date.now();
    const f = this.fix;
    if (v.paused && !v.ended) v.play().catch(() => {});
    if (!f || from > f.to || to < f.from) {
      this.fix = { from, to, at: now };
      this.resend(from, to).then((did) => {
        if (!did && this.fix?.at === now) this.fix = null; // not now: asked again on a later round
      });
      v.currentTime = from;
      return;
    }
    if (from > f.from + 0.05) {
      f.from = from;
      f.at = now;
    } else if (now - f.at > AGAIN_MS && !v.seeking && this.buffersAt(from + 0.3)) {
      // It came back, as small as before: that is what there is.
      const b = v.buffered;
      let end = to;
      for (let i = 0; i < b.length; i++) if (from + 0.3 >= b.start(i) - 0.2 && from < b.end(i)) end = Math.min(to, b.end(i));
      this.settled = merge([...this.settled, [from, end]], ABUTS);
      this.fix = null;
      return;
    }
    const want = from - this.max.reserve;
    if (!v.seeking && (v.currentTime < want - 1.5 || v.currentTime > to)) v.currentTime = Math.max(0, this.buffersAt(want) ? want : from);
  }

  // ------------------------------------------------------------ outbound

  // In batches: a catch at Max brings pieces in far faster than a recorder.
  flush(byPort = false) {
    if (!this.session) return;
    this.takeBack(byPort);
    while (this.queue.length && this.session && this.port) {
      let n = 0;
      let size = 0;
      while (n < this.queue.length && size < BATCH) size += this.queue[n++].data.byteLength;
      if (!this.sendBatch(this.queue.slice(0, n), byPort)) return;
      this.queue.splice(0, n);
    }
  }

  sendMeta(force = false) {
    if (this.metaDirty || force) this.extraMeta = { ...(this.extraMeta || {}), aruns: this.aruns };
    super.sendMeta(force);
  }

  statusExtra() {
    const used = new Set((this.timeline?.pieces() || []).map((p) => p.run.c));
    // Nothing Max can fetch: what is left was refused, or sits in the player
    // where it can't be asked for again on this page. Max says so and waits
    // for a reload instead of starting and handing back at once.
    let stuckAll = false;
    if (this.refused.length && !this.max) {
      const sum = this.summary();
      stuckAll = !!sum && !sum.complete && sum.gaps.length > 0 && this.openGaps(sum.gaps).length === 0;
    }
    const ended = this.maxEnd && Date.now() - this.maxEnd.at < 8000 ? this.maxEnd.why : null;
    return { method: 'catch', max: !!this.max, stuck: this.stuck, refused: this.refused.length > 0, maxBlocked: stuckAll, maxEnded: ended, mixed: used.size > 1, improving: !!this.fix, audio: this.soundOn ? 'on' : 'off', output: this.session?.output || null };
  }
}

const soundCodec = (codec) => {
  if (codec.startsWith('mp4a.6') || codec === 'mp3') return 'mp3';
  if (codec.startsWith('mp4a')) return 'aac';
  if (codec === 'ac-3') return 'ac3';
  if (codec === 'ec-3') return 'eac3';
  return codec.split('.')[0];
};
