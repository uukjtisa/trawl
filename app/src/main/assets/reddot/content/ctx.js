// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Right-click on an image: the browser's own menu gets "Save original with
// RedDot". The browser offers its image items only on a plain <img> it can
// see; an image under a site's see-through cover, or a background, gets the
// page's menu instead. So the right button's press is looked at here, before
// the menu opens, and the worker shows the item in the page's menu too when
// an image is under the pointer (background/extras.js).
//
// It stays small: it runs in every frame of every page. What is saved is
// worked out only when the item is pressed: the worker runs that here, in
// this same world, reading the point kept below (extras.js imageClicked).
// It never listens for messages: the worker takes any answer from a frame to
// mean RedDot's agent is there, and would then not load it.
// Shift + right-click gets the browser's menu on sites that block it
// (media-page.js, in the page's own world).

(() => {
  if (window.__reddotCtx) return;
  const ctx = (window.__reddotCtx = { at: null }); // where the right button went down: { x, y }

  const OURS = 'reddot-dock, reddot-outline, reddot-strip, reddot-imgsave';
  const hasBg = (el) => {
    try {
      return getComputedStyle(el).backgroundImage.includes('url(');
    } catch {
      return false;
    }
  };
  // The same look as images.js imageAt, only answering yes or no.
  function imageUnder(x, y) {
    let els = [];
    try {
      els = document.elementsFromPoint(x, y);
    } catch {
      return false;
    }
    els = els.filter((el) => !el.closest?.(OURS) && el !== document.documentElement && el !== document.body);
    for (const el of els) {
      if (el instanceof HTMLVideoElement) return false;
      if (el instanceof HTMLImageElement || el instanceof HTMLCanvasElement || el instanceof SVGElement) return true;
    }
    return els.slice(0, 12).some(hasBg);
  }

  addEventListener(
    'pointerdown',
    (e) => {
      if (e.button !== 2 || !e.isTrusted) return;
      ctx.at = { x: e.clientX, y: e.clientY };
      const found = imageUnder(e.clientX, e.clientY);
      try {
        chrome.runtime.sendMessage({ to: 'sw', op: 'ctx-image', found }).catch(() => {});
      } catch {
        /* the extension was reloaded: this frame's script is gone */
      }
    },
    true,
  );

})();
