// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The hover tool, per frame.
//
// PC: hover mode (the dock's crosshair, or Alt+Shift+H) catches every preview
// the pointer plays into the dock's "Caught previews", holds it playing after
// the pointer leaves (Settings, Hover tool), and records it as soon as it
// plays. Alt+Shift+D grabs whatever video is under the pointer, mode or not.
// Hovering any video also lights up its card in the dock (cross-highlight).
//
// Phone: no hover, so catch mode works by press and hold (0.45 s) on a
// preview; a ring fills under the finger. The press is swallowed, so the page
// does not open the video. Tapping a video shows the sight on it; tapping
// inside the sight picks it (sight.js).
//
// Images: in hover mode the image under the pointer (under a see-through
// layer too) gets an outline and a Save chip (images.js); on a phone, press
// and hold it. Alt+Shift+D on an image saves it.

import { tokens } from '../kit/tokens.js';
import { imageAt } from './images.js';

const IMAGE_MIN = 48; // px on screen: smaller images get no chip

const MOVE_MS = 90; // pointer moves are looked at this often
const GRAB_FRESH_MS = 20000; // the pointer position a grab trusts
const HOLD_SLOP = 10; // px a finger may wander during a hold
const LEAVES = ['mouseleave', 'mouseout', 'pointerleave', 'pointerout'];

const isVideo = (n) => n instanceof HTMLVideoElement;

// The video under a point: the topmost <video> among the elements there
// (previews sit under overlays, so the first hit is rarely the video), or the
// only video inside the element that was hit.
export function videoAt(x, y) {
  let els = [];
  try {
    els = document.elementsFromPoint(x, y);
  } catch {
    return null;
  }
  for (const el of els) {
    if (el.closest?.('reddot-dock, reddot-outline, reddot-strip')) continue;
    if (isVideo(el)) return el;
  }
  for (const el of els.slice(0, 6)) {
    const vids = el.querySelectorAll?.('video');
    if (vids?.length === 1) {
      const r = vids[0].getBoundingClientRect();
      if (x >= r.left && x <= r.right && y >= r.top && y <= r.bottom) return vids[0];
    }
  }
  return null;
}

export class HoverTool {
  constructor({ sight, idOf, nameOf, send, record, settings, chip = null, saveImage = null }) {
    this.sight = sight;
    this.chip = chip;
    this.saveImage = saveImage;
    this.idOf = idOf;
    this.nameOf = nameOf;
    this.send = send;
    this.record = record;
    this.settings = settings;
    this.on = false;
    this.caught = new Map(); // video -> { at, playGuard }
    this.over = null; // the video under the pointer
    this.last = { x: -1, y: -1, at: 0 };
    this.touch = matchMedia('(pointer: coarse)').matches;
    this.moveAt = 0;
    this.listeners = [];
    const on = (t, e, fn, o) => {
      t.addEventListener(e, fn, o);
      this.listeners.push(() => t.removeEventListener(e, fn, o));
    };
    on(window, 'pointermove', (e) => this.onMove(e), { capture: true, passive: true });
    on(document, 'playing', (e) => this.onPlaying(e), true);
    for (const t of LEAVES) on(window, t, (e) => this.onLeave(e), true);
    on(window, 'pointerdown', (e) => this.onDown(e), { capture: true });
    on(window, 'pointerup', () => this.cancelHold(), true);
    on(window, 'pointercancel', () => this.cancelHold(), true);
    on(window, 'contextmenu', (e) => {
      if (this.held) e.preventDefault();
    }, true);
    on(window, 'click', (e) => this.onTap(e), true);
  }

  apply(settings) {
    this.settings = settings;
  }

  setMode(on) {
    this.on = !!on;
    if (!this.on) this.chip?.hide();
    if (!this.on) {
      // Off: nothing is held any more; previews behave as the page wants.
      for (const [v, c] of this.caught) c.held = false;
    }
  }

  // ------------------------------------------------------------ PC hover

  onMove(e) {
    if (e.pointerType === 'touch') return;
    this.last = { x: e.clientX, y: e.clientY, at: Date.now() };
    const now = Date.now();
    if (now - this.moveAt < MOVE_MS) return;
    this.moveAt = now;
    const v = videoAt(e.clientX, e.clientY);
    if (!v && this.on) this.imageUnder(e.clientX, e.clientY);
    if (v === this.over) {
      if (v && this.on && !v.paused) this.catchIt(v);
      return;
    }
    if (this.over) this.send({ type: 'hover-video', videoId: this.idOf(this.over), on: false });
    this.over = v;
    if (!v) return;
    this.send({ type: 'hover-video', videoId: this.idOf(v), on: true });
    if (this.on && !v.paused) this.catchIt(v);
  }

  // Hover mode over an image: its chip (the pointer on the chip keeps it).
  imageUnder(x, y) {
    if (!this.chip || this.chip.holds(x, y)) return;
    const el = imageAt(x, y);
    if (!el) return;
    const r = el.getBoundingClientRect();
    if (Math.min(r.width, r.height) < IMAGE_MIN) return;
    this.chip.show(el);
  }

  // A preview often starts a moment after the pointer arrives.
  onPlaying(e) {
    const v = e.target;
    if (!isVideo(v)) return;
    if (this.on && v === this.over) this.catchIt(v);
  }

  // Hold: the page is not told the pointer left a held preview, so it keeps
  // playing. Sites that pause it anyway get it played again (playGuard).
  onLeave(e) {
    if (!this.on || !this.settings?.hover.hold) return;
    const t = e.target;
    if (!(t instanceof Element)) return;
    for (const [v, c] of this.caught) {
      if (!c.held || !v.isConnected) continue;
      if (t === v || t.contains(v)) {
        e.stopImmediatePropagation();
        return;
      }
    }
  }

  catchIt(v, { grab = false, quiet = false } = {}) {
    let c = this.caught.get(v);
    const fresh = !c;
    if (!c) {
      c = { at: Date.now(), held: !!this.settings?.hover.hold };
      c.guard = () => {
        if (!c.held || !this.on || !v.isConnected) return;
        if (Date.now() - (c.replayAt || 0) < 400) return;
        c.replayAt = Date.now();
        v.play().catch(() => {});
      };
      v.addEventListener('pause', c.guard);
      this.caught.set(v, c);
    }
    c.held = !!this.settings?.hover.hold;
    if (fresh || grab) {
      const name = this.nameOf(v);
      this.sight.show(v, { name, ms: 2500 });
      this.send({ type: 'caught', videoId: this.idOf(v), name, grab, quiet, auto: !!this.settings?.hover.auto });
      if (this.settings?.hover.auto && !grab) this.record(v);
    }
    return c;
  }

  release(v) {
    const c = this.caught.get(v);
    if (!c) return;
    v.removeEventListener('pause', c.guard);
    this.caught.delete(v);
  }

  clear() {
    for (const v of [...this.caught.keys()]) this.release(v);
  }

  // Alt+Shift+D: the video under the pointer (or the one held, on a phone).
  grab() {
    let v = null;
    if (this.last.at && Date.now() - this.last.at < GRAB_FRESH_MS) v = videoAt(this.last.x, this.last.y);
    if (!v && this.over?.isConnected) v = this.over;
    if (!v) return this.grabImage();
    this.catchIt(v, { grab: true });
    return true;
  }

  // Alt+Shift+D on an image: saved at once, its chip says so.
  grabImage() {
    if (!this.saveImage || !this.last.at || Date.now() - this.last.at > GRAB_FRESH_MS) return false;
    const el = imageAt(this.last.x, this.last.y);
    if (!el) return false;
    if (this.chip) {
      this.chip.show(el);
      this.chip.save();
    } else this.saveImage(el).catch(() => {});
    return true;
  }

  // ------------------------------------------------------------ phone hold

  onDown(e) {
    if (e.pointerType !== 'touch' || !this.on || e.button !== 0) return;
    const v = videoAt(e.clientX, e.clientY);
    if (!v) {
      this.holdImage(e);
      return;
    }
    this.cancelHold();
    const x = e.clientX;
    const y = e.clientY;
    this.sight.pressAt(x, y);
    const move = (m) => {
      if (Math.abs(m.clientX - x) + Math.abs(m.clientY - y) > HOLD_SLOP) this.cancelHold();
    };
    window.addEventListener('pointermove', move, true);
    this.holdT = {
      timer: setTimeout(() => {
        this.holdT?.off();
        this.holdT = null;
        this.sight.pressEnd();
        this.held = true;
        this.sight.swallowPress();
        if (v.paused) v.play().catch(() => {});
        this.catchIt(v);
        setTimeout(() => {
          this.held = false;
        }, 1500);
      }, tokens.holdMs),
      off: () => window.removeEventListener('pointermove', move, true),
    };
  }

  // Phone: press and hold an image for its Save chip; the page keeps the tap.
  holdImage(e) {
    if (!this.chip || this.chip.holds(e.clientX, e.clientY)) return;
    const el = imageAt(e.clientX, e.clientY);
    if (!el) return;
    this.cancelHold();
    const x = e.clientX;
    const y = e.clientY;
    this.sight.pressAt(x, y);
    const move = (m) => {
      if (Math.abs(m.clientX - x) + Math.abs(m.clientY - y) > HOLD_SLOP) this.cancelHold();
    };
    window.addEventListener('pointermove', move, true);
    this.holdT = {
      timer: setTimeout(() => {
        this.holdT?.off();
        this.holdT = null;
        this.sight.pressEnd();
        this.held = true;
        this.sight.swallowPress();
        this.chip.show(el);
        setTimeout(() => {
          this.held = false;
        }, 1500);
      }, tokens.holdMs),
      off: () => window.removeEventListener('pointermove', move, true),
    };
  }

  cancelHold() {
    if (!this.holdT) return;
    clearTimeout(this.holdT.timer);
    this.holdT.off();
    this.holdT = null;
    this.sight.pressEnd();
  }

  // Phone, dock open: a tap on a video shows the sight on it (the tap still
  // reaches the page); a tap inside the sight picks it (sight.js).
  onTap(e) {
    if (!this.touch || !this.dockOpen) return;
    const v = videoAt(e.clientX, e.clientY);
    if (!v || this.sight.showing(v)) return;
    this.sight.show(v, { name: this.nameOf(v), ms: 3000 });
    this.send({ type: 'hover-video', videoId: this.idOf(v), on: true, flash: true });
  }

  destroy() {
    this.cancelHold();
    this.clear();
    for (const off of this.listeners) off();
    this.listeners = [];
  }
}
