// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Where a call recording looks: the whole tab, or one picture in it. Places
// are kept as parts of the tab (0 to 1 across and down), so the page's zoom,
// the screen's pixel ratio and the capture's size never matter. The page
// measures (content/feeds.js), the recorder cuts (sink/call.js).

export const WIDE = Object.freeze({ x: 0, y: 0, w: 1, h: 1 });
export const ZOOM_MS = 500; // whole call <-> one picture
export const FOLLOW_MS = 160; // the picture moved or changed size a little
export const FILES_MAX = 4; // pictures that get a file of their own
const MIN_PX = 48; // less of a picture than this on screen is no picture

const clamp = (x, a, b) => Math.min(b, Math.max(a, x));

// A box on the page (CSS px) as parts of the viewport, cut to what is on
// screen. Null when too little of it shows.
export function norm(r, vw, vh) {
  if (!r || !(vw > 0) || !(vh > 0)) return null;
  const x0 = clamp(r.left, 0, vw);
  const y0 = clamp(r.top, 0, vh);
  const x1 = clamp(r.left + r.width, 0, vw);
  const y1 = clamp(r.top + r.height, 0, vh);
  if (x1 - x0 < MIN_PX || y1 - y0 < MIN_PX) return null;
  return { x: x0 / vw, y: y0 / vh, w: (x1 - x0) / vw, h: (y1 - y0) / vh };
}

// What of a <video> box is picture: "contain" leaves bars, "cover" and
// "fill" don't.
export function contentBox(r, vidW, vidH, fit = 'contain') {
  if (!(vidW > 0) || !(vidH > 0) || !(r.width > 0) || !(r.height > 0)) return r;
  if (fit !== 'contain' && fit !== 'scale-down') return r;
  let k = Math.min(r.width / vidW, r.height / vidH);
  if (fit === 'scale-down') k = Math.min(1, k);
  const w = vidW * k;
  const h = vidH * k;
  return { left: r.left + (r.width - w) / 2, top: r.top + (r.height - h) / 2, width: w, height: h };
}

// The picture a call page has made far bigger than the rest, which is what
// call pages do with a shared screen. -1 when none stands out, or when the
// biggest already fills the tab (the whole call is the same thing then).
export function dominant(boxes, vw, vh) {
  const area = (b) => b.width * b.height;
  const order = boxes.map((b, i) => ({ i, a: area(b) })).sort((p, q) => q.a - p.a);
  if (!order.length) return -1;
  const view = vw * vh;
  const [top, next] = order;
  if (top.a < view * 0.25 || top.a > view * 0.9) return -1;
  if (next && top.a < next.a * 2) return -1;
  return top.i;
}

export const ease = (k) => (k >= 1 ? 1 : 1 - (1 - k) ** 3);
export const lerpRect = (a, b, k) => ({ x: a.x + (b.x - a.x) * k, y: a.y + (b.y - a.y) * k, w: a.w + (b.w - a.w) * k, h: a.h + (b.h - a.h) * k });
export const isWide = (r) => !r || (r.x <= 0.001 && r.y <= 0.001 && r.w >= 0.999 && r.h >= 0.999);

// How far apart two places are, in parts of the tab.
export function apart(a, b) {
  const p = a || WIDE;
  const q = b || WIDE;
  return Math.max(Math.abs(p.x - q.x), Math.abs(p.y - q.y), Math.abs(p.w - q.w), Math.abs(p.h - q.h));
}

// The size of a picture's own file: its own shape, 360 to 720 lines and never
// more than the whole call's file has. Small faces are lifted a little,
// nothing is blown up past that.
export function fileShape(srcW, srcH, main) {
  if (!(srcW > 0) || !(srcH > 0)) return { ...main };
  const cap = Math.min(720, Math.min(main.w, main.h));
  const short = Math.round(clamp(Math.min(srcW, srcH), Math.min(360, cap), cap));
  const k = short / Math.min(srcW, srcH);
  const even = (x) => Math.max(2, Math.round(x / 2) * 2);
  return { w: even(srcW * k), h: even(srcH * k) };
}
