// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Recording a video the page plays from another site without CORS. Such an
// element is "tainted": the browser forbids reading its pixels, so neither a
// canvas nor WebCodecs can take frames from it. The service worker adds the
// CORS answer the video host left out (a network rule for this frame's media
// requests), and this module reloads the element in CORS mode at the same
// spot, playing or paused as it was. If the reload fails (a one-time address,
// a host that still refuses), the element goes back to how it was.

const LOAD_MS = 15000;

// Both ways the recorder reads pixels must be allowed: a frame snapshot
// (what it records from) and a canvas. Chrome can allow one and refuse the
// other for the same element (seen: canvas readable, VideoFrame refused), so
// a canvas test alone says nothing. Only a SecurityError means unreadable; a
// frame not ready yet is a different problem.
// Sound with no picture has no pixels to test. Its sound can be read when it
// comes from this page's own site (or a blob: or data: address the page
// made), or when it was loaded in CORS mode, which only succeeds when the
// host agrees.
const noPicture = (v) => !(v instanceof HTMLVideoElement) || (v.readyState >= 1 && !v.videoWidth);
function soundReadable(v) {
  const src = v.currentSrc || v.src || '';
  if (v.srcObject || !/^https?:/i.test(src)) return true;
  try {
    if (new URL(src).origin === location.origin) return true;
  } catch {
    return false;
  }
  return v.crossOrigin != null && v.readyState >= 1;
}

export function readable(v) {
  if (noPicture(v)) return soundReadable(v);
  try {
    new VideoFrame(v).close();
  } catch (e) {
    if (e?.name === 'SecurityError') return false;
  }
  try {
    const c = new OffscreenCanvas(2, 2);
    const x = c.getContext('2d');
    x.drawImage(v, 0, 0, 2, 2);
    x.getImageData(0, 0, 1, 1);
  } catch (e) {
    if (e?.name === 'SecurityError') return false;
  }
  return true;
}

function once(v, ok, fail = 'error', ms = LOAD_MS) {
  return new Promise((resolve, reject) => {
    const t = setTimeout(() => done(reject, new Error('timeout')), ms);
    const good = () => done(resolve);
    const bad = () => done(reject, new Error('load failed'));
    function done(fn, arg) {
      clearTimeout(t);
      v.removeEventListener(ok, good);
      v.removeEventListener(fail, bad);
      fn(arg);
    }
    v.addEventListener(ok, good);
    v.addEventListener(fail, bad);
  });
}

// Resolves when the element paints its next frame (or after ms anyway): a
// frame snapshot of an element with nothing painted yet is refused as
// "invalid state", which says nothing about whether it may be read.
const painted = (v, ms = 1500) =>
  new Promise((resolve) => {
    const t = setTimeout(resolve, ms);
    if (noPicture(v) || !v.requestVideoFrameCallback) {
      clearTimeout(t);
      if (v.readyState >= 2) resolve();
      else once(v, 'canplay', 'error', ms).then(resolve, resolve);
      return;
    }
    v.requestVideoFrameCallback(() => {
      clearTimeout(t);
      resolve();
    });
  });

// Reload the element where it was. Returns once a frame is showing.
async function reload(v, at, playing) {
  const loaded = once(v, 'loadeddata');
  v.load();
  await loaded;
  if (at > 0.5 && Math.abs(v.currentTime - at) > 0.25) {
    const seeked = once(v, 'seeked');
    v.currentTime = at;
    await seeked;
  }
  if (playing) await v.play().catch(() => {});
  await painted(v);
}

// True when the element is readable afterwards.
export async function unlock(v) {
  if (readable(v)) return true;
  const src = v.currentSrc || v.src;
  if (!/^https?:/.test(src) || v.srcObject) return false;
  const res = await chrome.runtime.sendMessage({ to: 'sw', op: 'allow-reading' }).catch(() => null);
  if (!res?.ok) return false;
  const at = v.currentTime;
  const playing = !v.paused && !v.ended;
  const before = v.getAttribute('crossorigin');
  const srcAttr = v.getAttribute('src');
  v.crossOrigin = 'use-credentials';
  try {
    await reload(v, at, playing);
    if (readable(v)) return true;
  } catch {
    /* try once more below */
  }
  // The browser may have answered from its cache, where the earlier copy has
  // no CORS answer. A one-off query parameter skips it; only for a plain src
  // attribute (a <source> list is the page's to choose from).
  if (srcAttr && /^https?:/.test(v.src)) {
    try {
      const u = new URL(v.src);
      u.searchParams.set('reddot', Date.now().toString(36));
      v.src = u.href;
      await reload(v, at, playing);
      if (readable(v)) return true;
    } catch {
      /* put it back */
    }
    v.setAttribute('src', srcAttr);
  }
  if (before === null) v.removeAttribute('crossorigin');
  else v.setAttribute('crossorigin', before);
  await reload(v, at, playing).catch(() => {});
  return false;
}
