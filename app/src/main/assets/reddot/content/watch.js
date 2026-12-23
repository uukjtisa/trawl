// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// "Open by itself when a page plays a video" (Settings, Dock). Registered on
// every page only while that setting is on. It does nothing but wait for a
// real video (not a tiny muted loop) to start playing, then asks the worker
// once to open the dock here. The page agent is only loaded after that.
(() => {
  if (window.__reddotWatch) return;
  window.__reddotWatch = true;
  let asked = false;
  const big = (v) => {
    const r = v.getBoundingClientRect();
    return r.width >= 200 && r.height >= 112 && (!Number.isFinite(v.duration) || v.duration >= 5);
  };
  document.addEventListener(
    'playing',
    (e) => {
      const v = e.target;
      if (asked || !(v instanceof HTMLVideoElement) || !big(v)) return;
      if (document.querySelector('reddot-dock')) return;
      asked = true;
      try {
        chrome.runtime.sendMessage({ to: 'sw', op: 'auto-open', url: location.href }).catch(() => {});
      } catch {
        /* extension reloaded */
      }
    },
    true,
  );
})();
