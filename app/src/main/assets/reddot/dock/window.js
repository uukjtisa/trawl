// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The dock's window: where it sits, how big it is, and how it moves.
//
// One floating window on every screen (docs/mocks/round-b.html, makeFloat).
//   Desktop (a fine pointer, whatever the size): drag by the title bar,
//     resize from every edge and corner, snap to edges and corners with
//     guides, minimise to a pill, double-click the title bar for the default
//     place. The content reflows. Width 20-45% of the screen, never under 300.
//   Touch: one layout 405 wide, scaled to the window (zoom = width / 405,
//     never under 2/3), resized from the four corners; the pill takes the
//     same scale. A phone (short side under 600) spans 85-100% of its short
//     side, a tablet 40-65%.
//
// Every size here is in screen px at 100% (DIP). The page's own zoom is
// taken out (N1: a site zoomed to 67% used to shrink the dock with it):
// the frame is placed in page px (DIP / zoom) and the content is zoomed back
// by 1 / zoom. Positions are kept per screen profile in storage.local, so the
// dock sits in the same place on every site and after a restart; a smaller
// window pulls it back on screen.

import { tokens } from '../kit/tokens.js';
import { themeVars } from '../kit/theme.js';

const D = tokens.dock;
const GEO_KEY = 'dockGeo';

export function createWindow({ tabId, root, win, pill, probe, onScale }) {
  const W = {
    vp: { w: innerWidth, h: innerHeight },
    z: 1,
    min: false,
    rect: null, // DIP
    mini: null, // DIP top-left of the pill
    store: {},
    settings: null,
    scale: 1,
    pillSize: { w: D.pill.w, h: D.pill.h },
    ready: false,
  };

  const touch = () => !matchMedia('(pointer: fine)').matches && matchMedia('(pointer: coarse)').matches;
  const SW = () => W.vp.w * W.z;
  const SH = () => W.vp.h * W.z;
  const margin = () => (touch() ? D.touchMargin : D.margin);

  function profile() {
    if (!touch()) return 'desktop';
    return Math.min(SW(), SH()) < D.phoneShort ? 'phone' : 'tablet';
  }

  // The limits, read off the screen the dock is on.
  function geo() {
    const w = SW();
    const h = SH();
    const M = margin();
    const availH = Math.max(80, h - 2 * M);
    const kind = profile();
    if (kind === 'desktop') {
      const dk = D.desktop;
      const minW = Math.min(Math.max(dk.minW, Math.round(w * dk.minShare)), w - 2 * M);
      return {
        kind,
        minW,
        maxW: Math.max(minW, Math.min(Math.round(w * dk.maxShare), w - 2 * M)),
        minH: Math.min(Math.max(dk.minH, Math.round(availH * dk.minHShare)), availH),
        maxH: availH,
      };
    }
    const short = Math.min(w, h);
    const P = D.touch[kind];
    const ref = short - 2 * M;
    const maxW = Math.min(Math.round(ref * P.max), w - 2 * M);
    const minW = Math.min(Math.max(Math.ceil(D.layoutW * D.zMin), Math.round(ref * P.min)), maxW);
    return {
      kind,
      short,
      minW,
      maxW,
      defW: Math.min(maxW, Math.max(minW, Math.round(ref * P.def))),
      minH: Math.min(Math.max(D.touchMinH, Math.round(h * D.touchMinHShare)), availH),
      maxH: availH,
    };
  }

  function defRect() {
    const g = geo();
    const M = margin();
    const size = W.settings?.dock.size || 'normal';
    if (g.kind !== 'desktop') {
      const h = Math.min(g.maxH, Math.max(g.minH, Math.round((SH() - 2 * M) * (D.phoneHeights[size] || D.phoneHeights.normal))));
      return { x: SW() - g.defW - M, y: SH() - h - M, w: g.defW, h };
    }
    const w = Math.min(g.maxW, Math.max(g.minW, D.widths[size] || D.width));
    return { x: SW() - w - M, y: M, w, h: SH() - 2 * M };
  }

  function clamp(p) {
    const g = geo();
    const M = margin();
    p.w = Math.max(g.minW, Math.min(p.w, g.maxW));
    p.h = Math.max(g.minH, Math.min(p.h, g.maxH));
    p.x = Math.max(M, Math.min(p.x, SW() - p.w - M));
    p.y = Math.max(M, Math.min(p.y, SH() - p.h - M));
    return p;
  }

  // ------------------------------------------------------------ output

  const post = (msg) => parent.postMessage(msg, '*');

  function applyScale(w) {
    W.scale = profile() === 'desktop' ? 1 : Math.max(D.zMin, w / D.layoutW);
    // The content's zoom: the window's scale, less the page's zoom.
    root.style.zoom = String(W.scale / W.z);
    root.classList.toggle('touch', profile() !== 'desktop');
    root.classList.toggle('desk', profile() === 'desktop');
    onScale?.(W.scale);
  }

  function place(anim = false) {
    if (!W.rect) return;
    if (root.classList.contains('motion-off') || root.classList.contains('motion-reduced')) anim = false;
    const z = W.z;
    if (W.min) {
      const p = W.mini || pillDefault();
      const r = clampPill(p);
      W.mini = r;
      post({ reddot: 'place', x: r.x / z, y: r.y / z, w: W.pillSize.w / z, h: W.pillSize.h / z, anim, radius: '999px', min: true });
    } else {
      const r = W.rect;
      post({ reddot: 'place', x: r.x / z, y: r.y / z, w: r.w / z, h: r.h / z, anim, radius: `${(Number(W.settings?.dock.corn) || 14) * W.scale / z}px`, min: false });
    }
  }

  function set(p, anim = false) {
    W.rect = clamp({ ...p });
    applyScale(W.rect.w);
    measurePill();
    place(anim);
    save();
  }

  function look() {
    if (!W.settings) return;
    const t = themeVars(W.settings);
    const glass = W.settings.dock.surf === 'glass';
    post({
      reddot: 'look',
      bg: glass ? t.vars['--c-glass'] : t.vars['--c-surface'],
      blur: glass ? 18 / W.z : 0,
      shadow: t.vars['--shadow-win'],
      radius: W.min ? '999px' : `${(Number(W.settings.dock.corn) || 14) * W.scale / W.z}px`,
      scheme: t.light ? 'light' : 'dark',
      accent: t.accent,
    });
  }

  // ------------------------------------------------------------ storage

  let saveT = null;
  function save() {
    clearTimeout(saveT);
    saveT = setTimeout(() => {
      W.store[profile()] = { win: W.rect, mini: W.mini };
      chrome.storage.local.set({ [GEO_KEY]: W.store }).catch(() => {});
    }, 250);
  }

  async function load() {
    try {
      W.store = (await chrome.storage.local.get(GEO_KEY))[GEO_KEY] || {};
    } catch {
      W.store = {};
    }
  }

  async function readZoom() {
    try {
      const z = await chrome.tabs.getZoom(tabId);
      W.z = z > 0 ? z : 1;
    } catch {
      W.z = 1;
    }
  }

  // ------------------------------------------------------------ pill

  // The pill's own size, in layout px of this document, by comparison with
  // a 100px probe: independent of how the browser reports zoomed sizes.
  // Offset sizes, never the bounding box: the pill grows in from scale(.6),
  // and a box measured mid-animation sized the frame to 60% of the pill
  // (clipped, and its centre fell outside, so it could not be dragged).
  function measurePill() {
    const pr = probe.offsetWidth;
    const pw = { width: pill.offsetWidth, height: pill.offsetHeight };
    if (!pr || !pw.width) return;
    const k = 100 / pr; // layout px per reported px
    const lw = pw.width * k;
    const lh = pw.height * k;
    W.pillSize = { w: Math.ceil(lw * W.scale) + 2, h: Math.ceil(lh * W.scale) + 2 };
  }

  function pillDefault() {
    const r = W.rect || defRect();
    return { x: r.x + r.w - W.pillSize.w, y: r.y };
  }

  function clampPill(p) {
    const M = margin();
    return { x: Math.max(M, Math.min(p.x, SW() - W.pillSize.w - M)), y: Math.max(M, Math.min(p.y, SH() - W.pillSize.h - M)) };
  }

  // ------------------------------------------------------------ snap + guides

  const near = (p) => {
    const M = margin();
    return { l: p.x - M < D.snap, r: SW() - (p.x + p.w) - M < D.snap, t: p.y - M < D.snap, b: SH() - (p.y + p.h) - M < D.snap };
  };
  const guides = (p) => post({ reddot: 'guides', ...(p ? near(p) : {}), m: Math.round(margin() / W.z / 2) });
  function snap(p) {
    const n = near(p);
    const M = margin();
    if (n.l) p.x = M;
    if (n.r) p.x = SW() - p.w - M;
    if (n.t) p.y = M;
    if (n.b) p.y = SH() - p.h - M;
    guides(null);
    return p;
  }

  function resized(edge, s, dx, dy) {
    const p = { ...s };
    const g = geo();
    const M = margin();
    if (edge.includes('e')) p.w = Math.max(g.minW, Math.min(s.w + dx, SW() - M - s.x, g.maxW));
    if (edge.includes('w')) {
      const right = s.x + s.w;
      p.x = Math.max(M, right - g.maxW, Math.min(s.x + dx, right - g.minW));
      p.w = right - p.x;
    }
    if (edge.includes('s')) p.h = Math.max(g.minH, Math.min(s.h + dy, SH() - M - s.y));
    if (edge.includes('n')) {
      const bottom = s.y + s.h;
      p.y = Math.max(M, Math.min(s.y + dy, bottom - g.minH));
      p.h = bottom - p.y;
    }
    return p;
  }

  // ------------------------------------------------------------ dragging

  // Pointer positions are read in screen px: the frame moves under the
  // pointer while it is dragged, so its own coordinates would slide.
  function dragger(handle, { start, move, end }) {
    handle.addEventListener('pointerdown', (e) => {
      if (e.button !== 0) return;
      const ctl = e.target.closest('button, input, select, textarea, a');
      if (ctl && ctl !== handle && handle.contains(ctl)) return;
      e.preventDefault();
      try {
        handle.setPointerCapture(e.pointerId);
      } catch {
        /* fine */
      }
      const s = start();
      const sx = e.screenX;
      const sy = e.screenY;
      let moved = false;
      const mv = (ev) => {
        const dx = ev.screenX - sx;
        const dy = ev.screenY - sy;
        if (!moved && Math.abs(dx) + Math.abs(dy) < 4) return;
        moved = true;
        move(s, dx, dy);
      };
      const up = () => {
        handle.removeEventListener('pointermove', mv);
        handle.removeEventListener('pointerup', up);
        handle.removeEventListener('pointercancel', up);
        end(moved);
      };
      handle.addEventListener('pointermove', mv);
      handle.addEventListener('pointerup', up);
      handle.addEventListener('pointercancel', up);
    });
  }

  function wire({ bar, edges }) {
    let lastTap = 0;
    dragger(bar, {
      start: () => ({ ...W.rect }),
      move: (s, dx, dy) => {
        const p = clamp({ ...s, x: s.x + dx, y: s.y + dy });
        W.rect = p;
        place(false);
        guides(p);
      },
      end: (moved) => {
        if (moved) {
          set(snap({ ...W.rect }), true);
          return;
        }
        // Double-click or double-tap: the default place and size.
        const now = Date.now();
        if (now - lastTap < 350) set(defRect(), true);
        lastTap = now;
      },
    });
    for (const h of edges) {
      const edge = h.dataset.e;
      dragger(h, {
        start: () => ({ ...W.rect }),
        move: (s, dx, dy) => {
          // Touch: the corners resize; the edges move the window.
          if (profile() !== 'desktop' && edge.length === 1) {
            W.rect = clamp({ ...s, x: s.x + dx, y: s.y + dy });
            place(false);
            guides(W.rect);
            return;
          }
          const p = resized(edge, s, dx, dy);
          W.rect = p;
          applyScale(p.w);
          place(false);
          guides(p);
        },
        end: () => set(snap({ ...W.rect }), true),
      });
    }
    dragger(pill, {
      start: () => ({ ...(W.mini || pillDefault()) }),
      move: (s, dx, dy) => {
        W.mini = clampPill({ x: s.x + dx, y: s.y + dy });
        place(false);
      },
      end: (moved) => {
        save();
        if (!moved) api.restore();
      },
    });
  }

  // ------------------------------------------------------------ api

  // Its place and the tab's zoom are asked for as it is made, so they arrive
  // alongside what the dock asks for (dock.js init), not after it.
  const early = Promise.all([load(), readZoom()]);

  const api = {
    get min() {
      return W.min;
    },
    get scale() {
      return W.scale;
    },
    get profile() {
      return profile();
    },
    get rect() {
      return W.rect;
    },
    get zoom() {
      return W.z;
    },
    geo,
    wire,
    async init(settings) {
      W.settings = settings;
      await early;
      W.min = !!settings.dock.startMin;
      root.classList.toggle('minimised', W.min);
      const kept = W.store[profile()];
      W.mini = kept?.mini || null;
      set(kept?.win || defRect(), false);
      look();
      W.ready = true;
      try {
        chrome.tabs.onZoomChange.addListener((info) => {
          if (info.tabId !== tabId) return;
          W.z = info.newZoomFactor > 0 ? info.newZoomFactor : 1;
          set(W.rect, false);
          look();
        });
      } catch {
        /* no zoom events */
      }
    },
    viewport(v) {
      const was = profile();
      W.vp = { w: v.w || innerWidth, h: v.h || innerHeight };
      if (!W.ready) return;
      // A new profile (a phone turned into a tablet window, say): its own place.
      if (profile() !== was) W.rect = W.store[profile()]?.win || defRect();
      set(W.rect, false);
    },
    settings(s) {
      const sizeWas = W.settings?.dock.size;
      W.settings = s;
      if (!W.ready) return;
      // A new dock size moves the window to its new default only when it
      // still sat at the old one.
      if (sizeWas && sizeWas !== s.dock.size && profile() !== 'desktop') set(defRect(), true);
      else set(W.rect, false);
      look();
    },
    minimise() {
      if (W.min) return;
      W.min = true;
      root.classList.add('minimised');
      measurePill();
      place(true);
      look();
    },
    restore() {
      if (!W.min) return;
      W.min = false;
      root.classList.remove('minimised');
      place(true);
      look();
    },
    // The pill's content changed (REC, time): it keeps its right edge.
    pillChanged() {
      if (!W.min) {
        measurePill();
        return;
      }
      const before = W.pillSize.w;
      measurePill();
      if (Math.abs(W.pillSize.w - before) > 1 && W.mini) W.mini = { ...W.mini, x: W.mini.x + before - W.pillSize.w };
      place(false);
    },
    reset() {
      set(defRect(), true);
    },
  };
  return api;
}
