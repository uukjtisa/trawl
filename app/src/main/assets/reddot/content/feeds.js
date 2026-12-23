// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The pictures of a call on its page: which one the recording focuses on, and
// which ones get a file of their own. Top frame only. The recorder cuts them
// out of the tab's capture (sink/call.js); this says where they are, as parts
// of the tab (kit/views.js), and only when that changes.
//
// A picture is a <video> or <canvas> big enough to be one (Zoom draws on
// canvases). A call page re-draws its tiles often, so a picture is followed by
// its stream when it has one: a new element with the same stream is the same
// picture. One gone for GONE_MS is gone: Focus goes back to the whole call, a
// picture's own file shows the whole call until it comes back.

import { Sight } from './sight.js';
import { norm, contentBox, dominant, FILES_MAX } from '../kit/views.js';

const MIN_SIDE = 120; // CSS px: smaller is an icon or a thumbnail
const LOOK_MS = 250;
const GONE_MS = 2000;
const STAND_OUT_MS = 1200; // a picture must stand out this long before Follow zooms in
const STEP_BACK_MS = 600; // and stop standing out this long before it zooms out
const OURS = 'reddot-dock, reddot-outline, reddot-strip, reddot-guides, reddot-shield';

const isPicture = (el) => el instanceof HTMLVideoElement || el instanceof HTMLCanvasElement || el instanceof HTMLIFrameElement;
const streamOf = (el) => (el instanceof HTMLVideoElement && el.srcObject && typeof el.srcObject.id === 'string' ? el.srcObject.id : null);
const bigEnough = (r) => r.width >= MIN_SIDE && r.height >= MIN_SIDE * 0.5;

function shown(el) {
  if (!el?.isConnected || el.closest(OURS)) return false;
  const cs = getComputedStyle(el);
  return cs.display !== 'none' && cs.visibility !== 'hidden' && Number(cs.opacity) > 0.05;
}

// The picture part of an element, on screen, in CSS px.
function boxOf(el) {
  const r = el.getBoundingClientRect();
  if (!(el instanceof HTMLVideoElement)) return r;
  return contentBox(r, el.videoWidth, el.videoHeight, getComputedStyle(el).objectFit || 'fill');
}

// Every picture on the page now.
export function pictures() {
  const out = [];
  for (const el of document.querySelectorAll('video, canvas')) {
    if (!shown(el)) continue;
    if (el instanceof HTMLVideoElement && !(el.videoWidth > 0)) continue;
    const r = boxOf(el);
    if (bigEnough(r) && norm(r, innerWidth, innerHeight)) out.push({ el, r });
  }
  return out;
}

// The picture under a point: a <video> or <canvas> there (call pages lay
// names and buttons over them), the only one inside what was hit, or a frame
// that holds the call.
export function pictureAt(x, y) {
  let els = [];
  try {
    els = document.elementsFromPoint(x, y);
  } catch {
    return null;
  }
  els = els.filter((el) => !el.closest?.(OURS));
  for (const el of els) if (isPicture(el) && shown(el) && bigEnough(boxOf(el))) return el;
  for (const el of els.slice(0, 6)) {
    const inside = [...(el.querySelectorAll?.('video, canvas') || [])].filter((v) => shown(v) && bigEnough(boxOf(v)));
    const hit = inside.filter((v) => {
      const r = v.getBoundingClientRect();
      return x >= r.left && x <= r.right && y >= r.top && y <= r.bottom;
    });
    if (hit.length === 1) return hit[0];
  }
  return null;
}

class Target {
  constructor(el) {
    this.el = el;
    this.stream = streamOf(el);
    this.missing = 0; // since when it can't be found
  }

  // Where it is (parts of the tab), or null while it can't be seen.
  place(now) {
    if (!shown(this.el) && this.stream) {
      const again = [...document.querySelectorAll('video')].find((v) => streamOf(v) === this.stream && shown(v));
      if (again) this.el = again;
    }
    const p = shown(this.el) ? norm(boxOf(this.el), innerWidth, innerHeight) : null;
    if (p) this.missing = 0;
    else this.missing ||= now;
    return p;
  }

  gone(now) {
    return !!this.missing && now - this.missing > GONE_MS;
  }
}

export class Feeds {
  // send: to the worker. dock(): the dock host, if any. settings(): RedDot's
  // settings (the highlight's look). quiet(): the page's own highlight goes.
  constructor({ send, dock, settings, quiet }) {
    this.send = send;
    this.dock = dock;
    this.settings = settings;
    this.quiet = quiet;
    this.mode = 'wide'; // wide | focus
    this.follow = true; // Settings, Calls: zoom in on a picture that stands out
    this.focus = null; // Target, while mode is focus
    this.files = []; // [{ key, n, t: Target }]
    this.live = false; // a call records in this tab
    this.fell = false; // Focus went back to the whole call by itself
    this.auto = { el: null, cand: null, since: 0, off: 0 };
    this.picking = null;
    this.last = '';
    this.timer = null;
    addEventListener('resize', () => this.busy() && this.report());
  }

  apply(settings) {
    const on = settings?.call?.follow !== false;
    if (on === this.follow) return;
    this.follow = on;
    this.auto = { el: null, cand: null, since: 0, off: 0 };
    this.report(true);
  }

  // From the worker: { cmd: pick | cancel | wide | drop | live | report, ... }
  on(msg) {
    if (msg.cmd === 'pick') return this.pick(msg.purpose === 'file' ? 'file' : 'focus', msg.after || 'restore');
    if (msg.cmd === 'cancel') this.endPick(null);
    if (msg.cmd === 'wide') {
      this.mode = 'wide';
      this.focus = null;
      this.fell = false;
    }
    if (msg.cmd === 'drop') this.files = this.files.filter((f) => f.key !== msg.key);
    if (msg.cmd === 'live') this.live = !!msg.on;
    this.report(true);
    return { ok: true };
  }

  // ------------------------------------------------------------ measuring

  busy() {
    return this.live || !!this.focus || this.files.length > 0;
  }

  // Follow: the picture the page has made far bigger than the rest, once it
  // has stood out a moment (call pages animate between layouts).
  standsOut(now) {
    const list = pictures();
    const i = dominant(list.map((p) => p.r), innerWidth, innerHeight);
    const el = i >= 0 ? list[i].el : null;
    const a = this.auto;
    if (el === a.el) {
      a.off = 0;
    } else if (el && el !== a.cand) {
      a.cand = el;
      a.since = now;
    } else if (el && now - a.since >= STAND_OUT_MS) {
      a.el = el;
      a.off = 0;
    } else if (!el && a.el) {
      a.off ||= now;
      if (now - a.off >= STEP_BACK_MS) a.el = null;
    }
    if (!el) a.cand = null;
    return a.el && shown(a.el) ? norm(boxOf(a.el), innerWidth, innerHeight) : null;
  }

  report(force = false) {
    const now = performance.now();
    let main = null;
    let auto = false;
    if (this.mode === 'focus' && this.focus) {
      main = this.focus.place(now);
      if (this.focus.gone(now)) {
        this.mode = 'wide';
        this.focus = null;
        this.fell = true;
      }
    }
    if (this.mode === 'wide' && this.follow && this.live) {
      main = this.standsOut(now);
      auto = !!main;
    }
    const files = {};
    for (const f of this.files) files[f.key] = f.t.place(now);
    const r = (p) => (p ? [p.x, p.y, p.w, p.h].map((x) => x.toFixed(3)).join(',') : '-');
    const sig = [this.mode, this.follow, auto, this.fell, !!this.picking && this.picking.purpose, r(main), this.files.map((f) => `${f.key}:${f.n}:${r(files[f.key])}`).join(';')].join('|');
    this.schedule();
    if (!force && sig === this.last) return;
    this.last = sig;
    this.send({
      to: 'sw',
      op: 'call-views',
      mode: this.mode,
      follow: this.follow,
      auto,
      fell: this.fell,
      picking: this.picking?.purpose || null,
      main,
      files,
      list: this.files.map((f) => ({ key: f.key, n: f.n, seen: !!files[f.key] })),
    });
  }

  schedule() {
    if (this.busy() && !this.timer) this.timer = setInterval(() => this.report(), LOOK_MS);
    if (!this.busy() && this.timer) {
      clearInterval(this.timer);
      this.timer = null;
    }
  }

  // ------------------------------------------------------------ picking

  // The dock steps aside, each picture lights up under the pointer, and a
  // click picks it. Nothing during it reaches the call: a stray click could
  // press Leave. Esc, or a click beside every picture, cancels.
  pick(purpose, after) {
    this.endPick(null);
    if (purpose === 'file' && this.files.length >= FILES_MAX) return { ok: false, error: `At most ${FILES_MAX} pictures get a file of their own.` };
    const dock = this.dock();
    const wasOpen = !!dock?.open && !dock.minimised;
    dock?.minimise?.();
    this.quiet();
    this.sight ||= new Sight({ onPick: (el) => this.endPick(el) });
    const s = this.settings();
    this.sight.apply({ ...s, hl: { ...s.hl, click: 'pick', dim: false } });
    const swallow = (e) => {
      e.preventDefault();
      e.stopImmediatePropagation();
      if (e.type === 'click') this.endPick(null);
    };
    const move = (e) => {
      const el = pictureAt(e.clientX, e.clientY);
      if (el) this.sight.show(el, { name: purpose === 'focus' ? 'Focus here' : 'A file of its own', ms: 60000 });
      else this.sight.hide();
    };
    const key = (e) => {
      if (e.key !== 'Escape') return;
      e.preventDefault();
      e.stopImmediatePropagation();
      this.endPick(null);
    };
    const offs = [];
    const on = (t, ev, fn) => {
      t.addEventListener(ev, fn, true);
      offs.push(() => t.removeEventListener(ev, fn, true));
    };
    on(window, 'pointermove', move);
    on(window, 'keydown', key);
    for (const ev of ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click', 'dblclick', 'contextmenu']) on(window, ev, swallow);
    document.documentElement.style.setProperty('cursor', 'crosshair', 'important');
    this.picking = { purpose, after, wasOpen, offs };
    this.report(true);
    return { ok: true };
  }

  endPick(el) {
    const p = this.picking;
    if (!p) return;
    this.picking = null;
    for (const off of p.offs) off();
    document.documentElement.style.removeProperty('cursor');
    this.sight?.hide(true);
    if (el) {
      if (p.purpose === 'focus') {
        this.mode = 'focus';
        this.focus = new Target(el);
        this.fell = false;
      } else if (this.files.length < FILES_MAX && !this.files.some((f) => f.t.el === el)) {
        const used = new Set(this.files.map((f) => f.n));
        let n = 1;
        while (used.has(n)) n++;
        this.files.push({ key: crypto.randomUUID(), n, t: new Target(el) });
      }
    }
    const dock = this.dock();
    if (p.after === 'hide') dock?.destroy?.();
    else if (p.after === 'restore' && p.wasOpen) dock?.restore?.();
    this.report(true);
  }

  destroy() {
    this.endPick(null);
    clearInterval(this.timer);
    this.sight?.destroy();
  }
}
