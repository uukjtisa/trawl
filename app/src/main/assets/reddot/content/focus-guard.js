// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// A click on the dock takes the keyboard's focus from the page, and the page
// is told ("blur"). Some ads wait for exactly that, the focus going into a
// frame, and open a popup on it. So the page isn't told when it is RedDot's.
//
// Runs in the page's own world before its scripts, or theirs would hear first
// (manifest content_scripts). A classic script on purpose.
(() => {
  if (window !== top) return;
  addEventListener(
    'blur',
    (e) => {
      if (e.target === window && /^reddot-(dock|shield)$/.test(document.activeElement?.localName || '')) e.stopImmediatePropagation();
    },
    true,
  );
})();
