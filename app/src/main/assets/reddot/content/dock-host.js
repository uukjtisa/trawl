// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Hosts the dock in the top frame: a closed shadow root holding an iframe of
// dock/dock.html. Being an extension page, the dock is immune to the site's
// CSS and scripts.
//
// The dock is a floating window (or its minimised pill). The window logic
// (geometry, drag, resize, snap, the profile of the screen) lives in the dock
// itself (dock/window.js), which knows the settings and keeps the position;
// this host only does what has to happen on the page's side:
//   - tells the dock the page's viewport size (and when it changes),
//   - places the frame where the dock asks (page CSS px),
//   - draws the snap guides along the screen's edges,
//   - keeps it above everything on the page, ads included, so a click on the
//     dock is never a click on something else (see "above everything"),
//   - carries the window's surface: background, glass blur, corners and
//     shadow. A frame cannot blur the page behind it, so the frame itself is
//     transparent and the blur is this element's.

import { tokens } from '../kit/tokens.js';

const CHECK_MS = 1000;
const RAISE_MS = 150; // two things that both want to be on top take turns no faster
const SHIELD_MS = 450; // the second half of a double click comes within this
const GUIDE = 'position:fixed;pointer-events:none;opacity:0;border-radius:2px;transition:opacity 150ms;';

export class DockHost {
  constructor(tabId, { pill = false } = {}) {
    this.tabId = tabId;
    this.host = document.createElement('reddot-dock');
    this.host.style.cssText = [
      'all: initial',
      'position: fixed',
      `top: ${tokens.dock.margin}px`,
      `right: ${tokens.dock.margin}px`,
      `width: ${tokens.dock.width}px`,
      'height: 120px',
      `z-index: ${tokens.z}`,
      'display: block',
      'overflow: hidden',
      `border-radius: 14px`,
      // Hidden until the dock has painted and placed itself: never a blank sheet.
      'visibility: hidden',
      // The frame and its host must agree, or Chrome paints an opaque
      // backdrop behind a frame whose colour scheme differs.
      'color-scheme: dark',
    ].join(';');
    this.host.popover = 'manual';
    this.ready = false;
    const root = this.host.attachShadow({ mode: 'closed' });
    this.frame = document.createElement('iframe');
    // The page's size goes along in the address: the dock lays itself out
    // without asking the page (a busy phone page answered late).
    const vp = this.viewport();
    this.frame.src = `${chrome.runtime.getURL('dock/dock.html')}?tab=${tabId}${pill ? '&pill=1' : ''}&vw=${vp.w}&vh=${vp.h}&vvh=${vp.vvh}&fs=${vp.fs ? 1 : 0}`;
    this.frame.setAttribute('allowtransparency', 'true');
    this.frame.style.cssText = 'all: initial; display: block; width: 100%; height: 100%; border: 0; background: transparent; color-scheme: dark;';
    root.append(this.frame);
    // The guides live outside the host (it clips): in their own fixed layer.
    this.guideLayer = document.createElement('reddot-guides');
    this.guideLayer.style.cssText = `all: initial; position: fixed; inset: 0; pointer-events: none; z-index: ${tokens.z}; display: block;`;
    this.guideLayer.popover = 'manual';
    const groot = this.guideLayer.attachShadow({ mode: 'closed' });
    this.guides = {};
    for (const k of ['l', 'r', 't', 'b']) {
      const g = document.createElement('div');
      g.style.cssText = GUIDE;
      groot.append(g);
      this.guides[k] = g;
    }
    this.onMessage = (e) => {
      if (e.source !== this.frame.contentWindow || !e.data || !e.data.reddot) return;
      const d = e.data;
      if (d.reddot === 'ready') {
        this.ready = true;
        this.host.style.visibility = 'visible';
        this.sendViewport();
      } else if (d.reddot === 'place') {
        this.minimised = !!d.min;
        this.placeAt(d);
      } else if (d.reddot === 'look') {
        this.look(d);
      } else if (d.reddot === 'guides') {
        this.showGuides(d);
      } else if (d.reddot === 'want-viewport') {
        this.sendViewport();
      } else if (d.reddot === 'close') {
        this.shield(this.rect());
        this.destroy();
      }
    };
    window.addEventListener('message', this.onMessage);
    this.onFs = () => {
      this.place();
      this.sendViewport();
    };
    document.addEventListener('fullscreenchange', this.onFs);
    let raf = 0;
    this.onResize = () => {
      cancelAnimationFrame(raf);
      raf = requestAnimationFrame(() => this.sendViewport());
    };
    window.addEventListener('resize', this.onResize);
    // Never left invisible: if the dock cannot say it is ready, show it anyway.
    this.fallback = setTimeout(() => {
      this.ready = true;
      this.host.style.visibility = 'visible';
    }, 1500);
    this.place();
    this.stayOnTop();
  }

  // ---------------------------------------------------- above everything
  //
  // A z-index is no rank: an ad uses the highest one too, and whichever came
  // last is on top, often without showing it. The browser's top layer (where
  // popovers and dialogs go) is above every z-index, so the dock lives there,
  // and comes back up when something else is put on top of it.

  // Where it has to hang to be seen and clicked: inside what is full screen,
  // or inside an open modal dialog, which makes everything outside it dead to
  // the mouse. Otherwise the page itself.
  home() {
    const fs = document.fullscreenElement;
    if (fs && !(fs instanceof HTMLMediaElement)) return fs;
    return [...document.querySelectorAll('dialog:modal')].pop() || document.documentElement;
  }

  hang(el, parent) {
    if (el.parentNode === parent) return;
    // A frame that is moved loads again, unless it can be moved alive.
    try {
      if (el.isConnected && parent.moveBefore) return parent.moveBefore(el, null);
    } catch {
      /* the old way, then */
    }
    parent.append(el);
  }

  // Shown again, so it is the newest in the top layer. Its frame keeps the
  // keyboard if it had it (a name being typed).
  raise(els = [this.host, this.guideLayer]) {
    this.raisedAt = performance.now();
    if (document.fullscreenElement instanceof HTMLMediaElement) return; // a video alone on the screen stays alone
    const typing = document.activeElement === this.host;
    for (const el of els) {
      if (!el.isConnected) continue;
      if (el.matches(':popover-open')) el.hidePopover();
      el.showPopover();
    }
    if (typing && document.activeElement !== this.host) this.frame.focus({ preventScroll: true });
  }

  // Would a click on the dock reach something else?
  covered() {
    const r = this.rect();
    const x = r.left + r.width / 2;
    const y = r.top + r.height / 2;
    return [[x, y], [r.left + 6, y], [r.right - 6, y], [x, r.top + 6], [x, r.bottom - 6]].some(([a, b]) => {
      const hit = document.elementFromPoint(a, b);
      return !!hit && hit !== this.host;
    });
  }

  keepTop() {
    if (!this.ready || document.hidden) return;
    const wait = RAISE_MS - (performance.now() - this.raisedAt);
    if (wait > 0) {
      this.later ||= setTimeout(() => {
        this.later = 0;
        this.keepTop();
      }, wait);
      return;
    }
    if (this.host.parentNode !== this.home() || this.covered()) this.place();
  }

  // Inside the window's rounded shape (its corners belong to the page).
  holds(x, y) {
    const r = this.rect();
    const c = Math.min(parseFloat(this.host.style.borderRadius) || 0, r.width / 2, r.height / 2);
    const wide = x >= r.left && x <= r.right;
    const tall = y >= r.top && y <= r.bottom;
    return wide && tall && ((x >= r.left + c && x <= r.right - c) || (y >= r.top + c && y <= r.bottom - c));
  }

  stayOnTop() {
    this.life = new AbortController();
    const at = { capture: true, signal: this.life.signal };
    const ours = (t) => t === this.host || t === this.guideLayer;
    // Something opened or closed in the top layer.
    for (const type of ['toggle', 'close']) document.addEventListener(type, (e) => !ours(e.target) && this.keepTop(), at);
    // The page feels a pointer where the dock is: it is covered. A press there
    // is the dock's, so the thing on top does not get it either.
    let eaten = false;
    const press = (e) => {
      if (e.type === 'pointerdown') eaten = this.ready && !ours(e.target) && this.holds(e.clientX, e.clientY);
      if (!eaten) return;
      e.preventDefault();
      e.stopImmediatePropagation();
      this.keepTop();
    };
    for (const type of ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click', 'auxclick']) window.addEventListener(type, press, at);
    window.addEventListener('pointermove', (e) => !e.buttons && !ours(e.target) && this.holds(e.clientX, e.clientY) && this.keepTop(), { ...at, passive: true });
    this.check = setInterval(() => this.keepTop(), CHECK_MS);
  }

  // The dock shrank or closed under the pointer: for a moment the place it
  // leaves takes the rest of a double click, not the page. A frame, because
  // what happens in one never reaches the page's own listeners.
  shield(r) {
    if (!r.width) return;
    const el = document.createElement('reddot-shield');
    el.style.cssText = `all: initial; position: fixed; left: ${r.left}px; top: ${r.top}px; width: ${r.width}px; height: ${r.height}px; z-index: ${tokens.z}; display: block;`;
    el.popover = 'manual';
    const f = document.createElement('iframe');
    f.style.cssText = 'all: initial; display: block; width: 100%; height: 100%; border: 0; background: transparent;';
    el.attachShadow({ mode: 'closed' }).append(f);
    this.home().append(el);
    el.showPopover();
    setTimeout(() => el.remove(), SHIELD_MS);
  }

  // The frame's own window: told the page's viewport (page CSS px).
  viewport() {
    const vv = window.visualViewport;
    return { w: document.documentElement.clientWidth || innerWidth, h: innerHeight, vvh: Math.round(vv ? vv.height : innerHeight), fs: !!document.fullscreenElement };
  }

  sendViewport() {
    this.frame.contentWindow?.postMessage({ reddot: 'viewport', ...this.viewport() }, '*');
  }

  // The frame takes its new place and size at once; only transform and
  // opacity animate (on the compositor). Animating width/height resized the
  // cross-site frame every frame, which stalled the page's own painting: the
  // video jerked and a recording came out rough on every minimise/restore.
  // A move slides from where it was; a new size (window <-> pill) grows in.
  placeAt(d) {
    const s = this.host.style;
    const ms = d.ms || 320;
    const before = this.rect();
    const was = d.anim ? before : null;
    if (this.ready && d.w * d.h < before.width * before.height * 0.6) {
      this.shield(before);
      this.raise(); // the pill is above it
    }
    s.transition = 'none';
    s.right = 'auto';
    s.left = `${d.x}px`;
    s.top = `${d.y}px`;
    s.width = `${d.w}px`;
    s.height = `${d.h}px`;
    if (d.radius != null) s.borderRadius = d.radius;
    if (!was || !was.width) return;
    const moved = Math.abs(was.width - d.w) < 1 && Math.abs(was.height - d.h) < 1;
    this.host.animate(
      moved ? [{ transform: `translate(${was.left - d.x}px, ${was.top - d.y}px)` }, { transform: 'none' }] : [{ transform: 'scale(.92)', opacity: 0 }, { transform: 'none', opacity: 1 }],
      { duration: moved ? ms : 200, easing: moved ? tokens.ease.spring : tokens.ease.out },
    );
  }

  // Background, blur, corners and shadow of the window or pill.
  look(d) {
    const s = this.host.style;
    s.background = d.bg || 'transparent';
    s.backdropFilter = d.blur ? `blur(${d.blur}px) saturate(1.4)` : 'none';
    s.webkitBackdropFilter = s.backdropFilter;
    s.boxShadow = d.shadow || 'none';
    s.borderRadius = d.radius || '14px';
    s.colorScheme = d.scheme || 'dark';
    this.frame.style.colorScheme = d.scheme || 'dark';
    for (const g of Object.values(this.guides)) {
      g.style.background = d.accent || tokens.color.focus;
      g.style.boxShadow = `0 0 12px ${d.accent || tokens.color.focus}`;
    }
  }

  showGuides(d) {
    if (!this.guideLayer.isConnected) {
      this.home().append(this.guideLayer);
      this.raise([this.guideLayer]);
    }
    const m = d.m ?? 4;
    const set = (g, css, on) => {
      Object.assign(g.style, css);
      g.style.opacity = on ? '0.75' : '0';
    };
    set(this.guides.l, { left: `${m}px`, top: `${m + 4}px`, bottom: `${m + 4}px`, width: '3px', height: 'auto' }, !!d.l);
    set(this.guides.r, { right: `${m}px`, top: `${m + 4}px`, bottom: `${m + 4}px`, width: '3px', height: 'auto' }, !!d.r);
    set(this.guides.t, { top: `${m}px`, left: `${m + 4}px`, right: `${m + 4}px`, height: '3px', width: 'auto' }, !!d.t);
    set(this.guides.b, { bottom: `${m}px`, left: `${m + 4}px`, right: `${m + 4}px`, height: '3px', width: 'auto' }, !!d.b);
  }

  place() {
    const parent = this.home();
    this.hang(this.host, parent);
    if (this.guideLayer.isConnected) this.hang(this.guideLayer, parent);
    this.raise();
  }

  // Down to the pill, as its own button does.
  minimise() {
    this.frame.contentWindow?.postMessage({ reddot: 'minimise' }, '*');
  }

  // Back to the window (after picking a picture of a call, content/feeds.js).
  restore() {
    this.frame.contentWindow?.postMessage({ reddot: 'restore' }, '*');
  }

  // Where the dock is on the page (page CSS px): a phone's held entry
  // scrolls its video clear of it.
  rect() {
    return this.host.getBoundingClientRect();
  }

  get open() {
    return this.host.isConnected;
  }

  destroy() {
    clearTimeout(this.fallback);
    clearTimeout(this.later);
    clearInterval(this.check);
    this.life.abort();
    window.removeEventListener('message', this.onMessage);
    window.removeEventListener('resize', this.onResize);
    document.removeEventListener('fullscreenchange', this.onFs);
    this.host.remove();
    this.guideLayer.remove();
    this.onClose?.();
  }
}
