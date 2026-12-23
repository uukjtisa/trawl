// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Images on the page, per frame: the dock's "Images on this page", the hover
// tool's Save chip, Alt+Shift+D on an image, and the right-click item (ctx.js
// finds the point, this builds what is saved).
//
// Four kinds: ordinary images (<img>, <picture>), backgrounds (CSS
// background-image), SVG drawn in the page, and canvases (saved as PNG). An
// image under a see-through layer (a site's cover that stops "Save image
// as") is found under it. Feeds take images away as they scroll; what was
// seen is kept until the page closes.

import { LAZY_ATTRS, LAZY_SRCSET, candidates, bestSize, imageName } from '../kit/originals.js';
import { titleFromUrl } from '../kit/names.js';
import { applyTokens, tokens } from '../kit/tokens.js';
import { applyTheme } from '../kit/theme.js';

export const SMALL = 150; // px: smaller images (icons, avatars) wait behind "+N small"
const MIN = 16; // px: smaller is a spacer or a tracker, never listed
const KEEP = 600; // images remembered on one page at most
const SCAN_MS = 1500;
const BG_SCAN_MS = 4000;
const BG_MAX = 6000; // elements looked at for backgrounds, at most
const THUMB = 160; // px: a tile's picture made here (SVG, canvas, blob:)
const SVG_MAX = 2e6; // characters of SVG kept for saving
const OURS = 'reddot-dock, reddot-outline, reddot-strip, reddot-imgsave';

const abs = (u) => {
  try {
    return u ? new URL(u, document.baseURI).href : '';
  } catch {
    return '';
  }
};

// The url(...) values of an element's background, gradients left out.
function bgUrls(el) {
  let s = '';
  try {
    s = getComputedStyle(el).backgroundImage;
  } catch {
    return [];
  }
  if (!s || s === 'none' || !s.includes('url(')) return [];
  const out = [];
  for (const m of s.matchAll(/url\(\s*(['"]?)(.*?)\1\s*\)/g)) {
    const u = abs(m[2]);
    if (u && !/^data:image\/svg\+xml.{0,80}$/i.test(u)) out.push(u);
  }
  return out;
}

export function kindOf(el) {
  if (el instanceof HTMLImageElement) return /\.svg(\?|#|$)/i.test(el.currentSrc || el.src) ? 'svg-file' : 'img';
  if (el instanceof SVGSVGElement) return 'svg';
  if (el instanceof HTMLCanvasElement) return 'canvas';
  return bgUrls(el).length ? 'bg' : '';
}

const ids = new WeakMap();
let nextId = 1;
const idOf = (el) => {
  if (!ids.has(el)) ids.set(el, `i${nextId++}`);
  return ids.get(el);
};

// Everything known about one image: where it came from and where its
// original may be (kit/originals.js), its size and its words.
export function factsOf(el, kind = kindOf(el)) {
  const r = el.getBoundingClientRect();
  const f = { kind, shown: '', srcset: [], lazy: [], link: '', w: 0, h: 0, dw: Math.round(r.width), dh: Math.round(r.height), alt: '', title: '', page: location.href, pageTitle: document.title };
  const a = el.closest?.('a[href]');
  if (a) f.link = abs(a.getAttribute('href'));
  f.title = el.getAttribute?.('title') || '';
  if (kind === 'img' || kind === 'svg-file') {
    f.shown = el.currentSrc || abs(el.getAttribute('src'));
    f.w = el.naturalWidth;
    f.h = el.naturalHeight;
    f.alt = el.getAttribute('alt') || '';
    const sets = [el.getAttribute('srcset'), ...LAZY_SRCSET.map((x) => el.getAttribute(x))];
    if (el.parentElement instanceof HTMLPictureElement) for (const s of el.parentElement.querySelectorAll('source')) sets.push(s.getAttribute('srcset'), ...LAZY_SRCSET.map((x) => s.getAttribute(x)));
    f.srcset = sets.filter(Boolean);
    f.lazy = LAZY_ATTRS.map((x) => abs(el.getAttribute(x))).filter((u) => /^https?:/.test(u));
  } else if (kind === 'bg') {
    f.shown = bgUrls(el)[0] || '';
    const known = sizes.get(f.shown);
    if (known) [f.w, f.h] = known;
    else measure(f.shown);
    f.alt = el.getAttribute('aria-label') || '';
    f.lazy = ['data-bg', 'data-background', 'data-background-image', ...LAZY_ATTRS].map((x) => abs(el.getAttribute(x))).filter((u) => /^https?:/.test(u));
  } else if (kind === 'svg') {
    const vb = el.viewBox?.baseVal;
    f.w = Math.round(vb?.width || r.width);
    f.h = Math.round(vb?.height || r.height);
    f.alt = el.getAttribute('aria-label') || el.querySelector('title')?.textContent || '';
  } else if (kind === 'canvas') {
    f.w = el.width;
    f.h = el.height;
  }
  return f;
}

// A background's real size, learned once by loading it.
const sizes = new Map(); // url -> [w, h]
function measure(url) {
  if (!url || sizes.has(url)) return;
  sizes.set(url, [0, 0]);
  const img = new Image();
  img.onload = () => sizes.set(url, [img.naturalWidth, img.naturalHeight]);
  img.src = url;
}

// ------------------------------------------------------------ under a point

// The image under a point, looking through what covers it: the topmost
// image, drawing or canvas among everything there, else the first element
// with a background picture. RedDot's own parts are never it.
export function imageAt(x, y) {
  let els = [];
  try {
    els = document.elementsFromPoint(x, y);
  } catch {
    return null;
  }
  els = els.filter((el) => !el.closest?.(OURS) && el !== document.documentElement && el !== document.body);
  for (const el of els) {
    if (el instanceof HTMLVideoElement) return null; // a video's own tools come first
    if ((el instanceof HTMLImageElement && (el.currentSrc || el.src)) || el instanceof HTMLCanvasElement) return el;
    if (el instanceof SVGElement) {
      const svg = el instanceof SVGSVGElement ? el : el.ownerSVGElement;
      if (svg && !svg.ownerSVGElement) return svg;
    }
  }
  for (const el of els.slice(0, 12)) if (bgUrls(el).length) return el;
  return null;
}

// ------------------------------------------------------------ saving

// What the sink needs to save one image: the addresses to try, or the bytes
// themselves (a drawing, a canvas, an image the page made in memory).
export async function saveItem(el, facts = factsOf(el)) {
  const item = { kind: facts.kind, name: imageName(facts, titleFromUrl), page: facts.page, pageTitle: facts.pageTitle, w: facts.w, h: facts.h, tries: [], data: null, type: '' };
  if (facts.kind === 'svg') {
    item.data = `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svgText(el))}`;
    item.type = 'image/svg+xml';
  } else if (facts.kind === 'canvas') {
    item.data = canvasPng(el);
    item.type = 'image/png';
    if (!item.data) throw new Error('This canvas belongs to another site, so it can’t be read.');
  } else {
    item.tries = candidates(facts).map((c) => c.url);
    // An address only this page can open (blob:): its bytes go instead.
    if (item.tries.some((u) => u.startsWith('blob:'))) {
      const blobUrl = item.tries.find((u) => u.startsWith('blob:'));
      item.data = await asDataUrl(blobUrl).catch(() => null);
      item.tries = item.tries.filter((u) => !u.startsWith('blob:'));
    }
  }
  return item;
}

function svgText(svg) {
  const copy = svg.cloneNode(true);
  copy.setAttribute('xmlns', 'http://www.w3.org/2000/svg');
  if (!copy.getAttribute('width') && svg.viewBox?.baseVal?.width) copy.setAttribute('width', String(svg.viewBox.baseVal.width));
  if (!copy.getAttribute('height') && svg.viewBox?.baseVal?.height) copy.setAttribute('height', String(svg.viewBox.baseVal.height));
  return new XMLSerializer().serializeToString(copy).slice(0, SVG_MAX);
}

function canvasPng(c) {
  try {
    return c.toDataURL('image/png');
  } catch {
    return null; // tainted: drawn from another site
  }
}

async function asDataUrl(url) {
  const blob = await (await fetch(url)).blob();
  return await new Promise((resolve, reject) => {
    const r = new FileReader();
    r.onload = () => resolve(r.result);
    r.onerror = reject;
    r.readAsDataURL(blob);
  });
}

// A tile's picture made here, for what the dock can't load itself.
function thumbOf(el, kind) {
  try {
    const src = kind === 'svg' ? null : el;
    const w = kind === 'canvas' ? el.width : el.naturalWidth || el.getBoundingClientRect().width;
    const h = kind === 'canvas' ? el.height : el.naturalHeight || el.getBoundingClientRect().height;
    if (kind === 'svg') return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svgText(el).slice(0, 60000))}`;
    const k = Math.min(1, THUMB / Math.max(w, h, 1));
    const c = document.createElement('canvas');
    c.width = Math.max(1, Math.round(w * k));
    c.height = Math.max(1, Math.round(h * k));
    c.getContext('2d').drawImage(src, 0, 0, c.width, c.height);
    return c.toDataURL('image/jpeg', 0.7);
  } catch {
    return '';
  }
}

// ------------------------------------------------------------ the page's list

export class ImageList {
  constructor() {
    this.seen = new Map(); // key -> { id, kind, shown, thumb, w, h, name, at, el: WeakRef, item }
    this.scanAt = 0;
    this.bgAt = 0;
    this.wanted = false; // the dock has asked: backgrounds are looked for too
    const soon = () => this.scanSoon();
    addEventListener('scroll', soon, { passive: true, capture: true });
    this.obs = new MutationObserver(soon);
    this.obs.observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['src', 'srcset'] });
    this.scan();
  }

  scanSoon() {
    if (this.timer) return;
    const wait = Math.max(0, SCAN_MS - (Date.now() - this.scanAt));
    this.timer = setTimeout(() => {
      this.timer = null;
      this.scan();
    }, wait);
  }

  add(el, kind) {
    const f = factsOf(el, kind);
    if (kind !== 'svg' && kind !== 'canvas' && !f.shown) return;
    const size = bestSize(f);
    const shownW = Math.max(size.w, f.dw);
    const shownH = Math.max(size.h, f.dh);
    if (Math.max(shownW, shownH) < MIN) return;
    const key = kind === 'svg' || kind === 'canvas' ? `${kind}:${idOf(el)}` : candidates(f)[0]?.url || f.shown;
    const have = this.seen.get(key);
    // A lazy page's stand-in (a 1x1 GIF, a blur) drawn at the picture's size:
    // its size is the page's, and its tile is the real file.
    const standIn = f.lazy.length > 0 && size.w * size.h * 16 < f.dw * f.dh;
    const drawn = kind === 'svg' || kind === 'canvas' || (!standIn && !/^https?:/i.test(f.shown));
    const tile = drawn ? have?.thumb || thumbOf(el, kind) : standIn ? f.lazy[0] : f.shown;
    const own = size.w * size.h >= f.dw * f.dh && size.w > 0;
    const entry = {
      id: have?.id || idOf(el),
      key,
      kind: kind === 'svg-file' ? 'svg' : kind,
      thumb: tile,
      w: own ? size.w : f.dw,
      h: own ? size.h : f.dh,
      // Small on the page and in the file: icons and avatars, not a picture
      // waiting for its real file.
      small: Math.max(shownW, shownH) < SMALL,
      name: imageName(f, titleFromUrl),
      at: have?.at || Date.now(),
      el: new WeakRef(el),
      facts: f,
    };
    this.seen.set(key, entry);
  }

  scan() {
    this.scanAt = Date.now();
    for (const img of deep('img')) if (img.complete !== false || img.currentSrc) this.add(img, kindOf(img));
    for (const svg of deep('svg')) if (!svg.ownerSVGElement) this.add(svg, 'svg');
    for (const c of deep('canvas')) if (c.width * c.height >= MIN * MIN) this.add(c, 'canvas');
    if (this.wanted && Date.now() - this.bgAt > BG_SCAN_MS) {
      this.bgAt = Date.now();
      let n = 0;
      for (const el of deep('*')) {
        if (++n > BG_MAX) break;
        if (el instanceof HTMLImageElement || el instanceof SVGElement || el.closest(OURS)) continue;
        if (bgUrls(el).length) this.add(el, 'bg');
      }
    }
    // Oldest go first past the cap.
    if (this.seen.size > KEEP) {
      const old = [...this.seen.values()].sort((a, b) => a.at - b.at).slice(0, this.seen.size - KEEP);
      for (const e of old) this.seen.delete(e.key);
    }
  }

  // For the dock: biggest first; drawings and canvases only while on the page.
  list() {
    this.wanted = true;
    this.scan();
    const out = [];
    for (const e of this.seen.values()) {
      const el = e.el.deref();
      if ((e.kind === 'svg' || e.kind === 'canvas') && !el?.isConnected) continue;
      out.push({ id: e.id, key: e.key, kind: e.kind, thumb: e.thumb, w: e.w, h: e.h, small: e.small, name: e.name });
    }
    return out.sort((a, b) => b.w * b.h - a.w * a.h);
  }

  // What the sink saves for these ids. An image no longer on the page is
  // saved from its addresses, which were kept.
  async items(idList) {
    const want = new Set(idList);
    const out = [];
    for (const e of this.seen.values()) {
      if (!want.has(e.id)) continue;
      const el = e.el.deref();
      try {
        if (el?.isConnected) out.push(await saveItem(el, factsOf(el, e.facts.kind)));
        else if (e.kind !== 'svg' && e.kind !== 'canvas') out.push({ kind: e.kind, name: e.name, page: e.facts.page, pageTitle: e.facts.pageTitle, w: e.facts.w, h: e.facts.h, tries: candidates(e.facts).map((c) => c.url).filter((u) => !u.startsWith('blob:')), data: null, type: '' });
      } catch {
        /* one that can't be read is left out */
      }
    }
    return out;
  }

  destroy() {
    this.obs.disconnect();
    clearTimeout(this.timer);
  }
}

// Every element of a kind, in shadow roots too.
function deep(sel) {
  const out = [...document.querySelectorAll(sel)];
  const walk = (root) => {
    for (const el of root.querySelectorAll('*')) {
      if (el.shadowRoot) {
        out.push(...el.shadowRoot.querySelectorAll(sel));
        walk(el.shadowRoot);
      }
    }
  };
  if (sel !== '*') walk(document);
  return out;
}

// ------------------------------------------------------------ the Save chip

const CHIP_CSS = `
:host{all:initial}
.ol{position:fixed;pointer-events:none;border:2px solid var(--c-accent);border-radius:var(--r-s);box-sizing:border-box;opacity:0;transition:opacity var(--m-fast)}
.ol.on{opacity:1}
.chip{position:absolute;top:8px;right:8px;display:inline-flex;align-items:center;gap:6px;height:26px;padding:0 10px;border-radius:13px;border:1px solid var(--c-lineStrong);background:var(--c-glass);-webkit-backdrop-filter:blur(12px);backdrop-filter:blur(12px);color:var(--c-text);font:var(--f-bold) 12px var(--f-family);box-shadow:var(--shadow-tag);cursor:pointer;pointer-events:auto;white-space:nowrap}
.chip:hover{background:var(--c-surfaceRaised)}
.chip:focus-visible{outline:2px solid var(--c-focus);outline-offset:2px}
.rd{width:8px;height:8px;border-radius:50%;background:var(--c-rec)}
small{color:var(--c-textDim);font:500 11px var(--f-mono)}
.ol.busy .chip{opacity:.7;cursor:default}
:host(.motion-off) *{transition:none!important}
`;

const CHIP_MS = 2500; // the chip stays this long after the pointer leaves its image

// Hover mode, on an image: an outline and a Save chip in its top-right
// corner. Only the chip takes the pointer; the page keeps every click.
export class ImageChip {
  constructor({ onSave }) {
    this.onSave = onSave;
    this.el = null;
    this.until = 0;
  }

  build() {
    if (this.host) return;
    this.host = document.createElement('reddot-imgsave');
    this.host.style.cssText = `all: initial; position: fixed; inset: 0; z-index: ${tokens.z}; pointer-events: none; display: block;`;
    applyTokens(this.host);
    if (this.settings) applyTheme(this.host, this.settings);
    const root = this.host.attachShadow({ mode: 'closed' });
    const style = document.createElement('style');
    style.textContent = CHIP_CSS;
    this.box = document.createElement('div');
    this.box.className = 'ol';
    this.chip = document.createElement('button');
    this.chip.className = 'chip';
    this.chip.type = 'button';
    this.label = document.createElement('span');
    this.size = document.createElement('small');
    const dot = document.createElement('span');
    dot.className = 'rd';
    this.chip.append(dot, this.label, this.size);
    this.box.append(this.chip);
    root.append(style, this.box);
    // The press is the chip's alone: the page never hears it.
    for (const t of ['pointerdown', 'mousedown', 'pointerup', 'mouseup']) this.chip.addEventListener(t, (e) => e.stopPropagation());
    this.chip.addEventListener('click', (e) => {
      e.preventDefault();
      e.stopPropagation();
      if (this.el && !this.busy) this.save();
    });
  }

  apply(settings) {
    this.settings = settings;
    if (this.host) applyTheme(this.host, settings);
  }

  async save() {
    this.busy = true;
    this.box.classList.add('busy');
    this.label.textContent = 'Saving…';
    try {
      await this.onSave(this.el);
      this.label.textContent = 'Saved';
    } catch (e) {
      this.label.textContent = 'Can’t save';
      this.chip.title = String(e?.message || e);
    }
    setTimeout(() => {
      this.busy = false;
      this.box?.classList.remove('busy');
      if (this.label) this.label.textContent = 'Save';
    }, 1500);
  }

  show(el) {
    this.build();
    const fs = document.fullscreenElement;
    const parent = fs && !(fs instanceof HTMLMediaElement) ? fs : document.documentElement;
    if (this.host.parentNode !== parent) parent.append(this.host);
    this.until = Date.now() + CHIP_MS;
    if (this.el === el && this.box.classList.contains('on')) return;
    this.el = el;
    const f = factsOf(el);
    const s = bestSize(f);
    if (!this.busy) this.label.textContent = 'Save';
    this.size.textContent = s.w && s.h ? `${s.w}×${s.h}` : '';
    this.chip.title = 'Save the original of this image (RedDot)';
    this.place();
    this.box.classList.add('on');
    if (!this.raf) this.loop();
  }

  // Over the chip itself counts as over its image.
  holds(x, y) {
    if (!this.box?.classList.contains('on')) return false;
    const r = this.chip.getBoundingClientRect();
    return x >= r.left && x <= r.right && y >= r.top && y <= r.bottom;
  }

  loop() {
    this.raf = requestAnimationFrame(() => {
      this.raf = null;
      if (!this.el) return;
      if (!this.el.isConnected || (Date.now() > this.until && !this.busy)) {
        this.hide();
        return;
      }
      this.place();
      this.loop();
    });
  }

  place() {
    const r = this.el.getBoundingClientRect();
    Object.assign(this.box.style, { left: `${r.left}px`, top: `${r.top}px`, width: `${r.width}px`, height: `${r.height}px` });
    const box = `${Math.round(r.left)},${Math.round(r.top)},${Math.round(r.width)},${Math.round(r.height)}`;
    if (this.host.dataset.box !== box) this.host.dataset.box = box; // for the e2e suite (closed shadow root)
  }

  hide() {
    cancelAnimationFrame(this.raf);
    this.raf = null;
    this.el = null;
    this.box?.classList.remove('on');
    if (this.host) delete this.host.dataset.box;
  }

  destroy() {
    this.hide();
    this.host?.remove();
    this.host = null;
  }
}
