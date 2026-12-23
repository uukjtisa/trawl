// NEW FILE (Trawl project, 2026-12-23). The page's half of the mini player.
//
// The panel lies over the page and has a window cut in it. The page's own video is lifted into the
// browser's top layer and laid right behind that window, so it is the video itself that is seen, not
// a copy, and nothing the page draws can come between. Its place in the page is kept, so the site's
// player never notices; taking it back is only taking the styles off.
import { findVideo } from '../../extension/content/describe.js';

const LAID = {
  position: 'fixed', margin: '0', padding: '0', border: '0', 'max-width': 'none', 'max-height': 'none', 'min-width': '0', 'min-height': '0',
  transform: 'none', opacity: '1', visibility: 'visible', display: 'block', background: '#000', 'object-fit': 'contain', 'z-index': '2147483647',
  'border-radius': '0', filter: 'none', clip: 'auto', 'clip-path': 'none', inset: 'auto', transition: 'none', animation: 'none',
};
let up = null; // { el, style, popover, guard }
let secret = null;

function lay(el, r) {
  if (up?.el !== el) {
    drop();
    up = { el, style: el.getAttribute('style'), popover: el.getAttribute('popover') };
    // A site that restyles its player while it is up here is put right again.
    up.guard = new MutationObserver(() => up && el.getAttribute('style') !== up.laid && paint());
    up.guard.observe(el, { attributes: true, attributeFilter: ['style', 'class'] });
  }
  up.r = r;
  paint();
  raise();
}

function paint() {
  const { el, r } = up;
  const want = { ...LAID, left: `${r.left}px`, top: `${r.top}px`, width: `${r.width}px`, height: `${r.height}px` };
  for (const [k, v] of Object.entries(want)) el.style.setProperty(k, v, 'important');
  up.laid = el.getAttribute('style'); // else the watcher would answer its own change for ever
}

function raise() {
  const { el } = up;
  if (!el.showPopover) return;
  try {
    if (el.getAttribute('popover') !== 'manual') el.setAttribute('popover', 'manual');
    // Shown again, it is the newest up there: above an advert that uses the same trick.
    if (el.matches(':popover-open')) el.hidePopover();
    el.showPopover();
  } catch {
    /* left where the fixed place puts it */
  }
}

export function drop() {
  if (!up) return;
  const { el, style, popover, guard } = up;
  up = null;
  guard.disconnect();
  try {
    if (el.matches(':popover-open')) el.hidePopover();
  } catch {
    /* never was up */
  }
  if (popover == null) el.removeAttribute('popover');
  else el.setAttribute('popover', popover);
  if (style == null) el.removeAttribute('style');
  else el.setAttribute('style', style);
}

// r: the window, as shares of the page view's width and height.
export function stage(msg) {
  if (!msg.on) {
    drop();
    if (window !== top) parent.postMessage({ [msg.key]: 'off' }, '*');
    return false;
  }
  secret = msg.key;
  const v = findVideo(msg.video);
  if (!v) return false;
  if (window === top) lay(v, place(msg.r));
  else {
    lay(v, { left: 0, top: 0, width: innerWidth, height: innerHeight });
    addEventListener('resize', fill);
    parent.postMessage({ [msg.key]: 'on', r: msg.r }, '*');
  }
  return true;
}
const fill = () => up && lay(up.el, { left: 0, top: 0, width: innerWidth, height: innerHeight });
const place = (r) => {
  const vv = window.visualViewport;
  const w = vv ? vv.width : innerWidth;
  const h = vv ? vv.height : innerHeight;
  return { left: (vv?.offsetLeft || 0) + r.left * w, top: (vv?.offsetTop || 0) + r.top * h, width: r.width * w, height: r.height * h };
};

// The player is in a frame: every page around it lays the frame itself. The key is the app's own and
// new each time, so a page can't ask for this by itself.
export const expect = (key) => {
  secret = key;
};
addEventListener('message', (e) => {
  const said = secret && e.data && e.data[secret];
  if (!said) return;
  e.stopImmediatePropagation();
  const frame = [...document.querySelectorAll('iframe')].find((f) => f.contentWindow === e.source);
  if (!frame) return;
  if (said === 'off') drop();
  else if (window === top) lay(frame, place(e.data.r));
  else lay(frame, { left: 0, top: 0, width: innerWidth, height: innerHeight });
  if (window !== top) parent.postMessage(e.data, '*');
}, true);

// The card's little picture, as it plays. Only where the site lets its frames be read.
let pen = null;
export function shot(id) {
  const v = findVideo(id);
  if (!v || !v.videoWidth) return null;
  try {
    pen ||= Object.assign(document.createElement('canvas'), { width: 128, height: 72 });
    const c = pen.getContext('2d', { willReadFrequently: true });
    const s = Math.max(128 / v.videoWidth, 72 / v.videoHeight);
    c.drawImage(v, (128 - v.videoWidth * s) / 2, (72 - v.videoHeight * s) / 2, v.videoWidth * s, v.videoHeight * s);
    return pen.toDataURL('image/jpeg', 0.6);
  } catch {
    pen = null; // spoiled by a frame that may not be read
    return null;
  }
}
