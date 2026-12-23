// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Passes on what call-page.js noticed. The page could send the same event by
// itself; all that does is show RedDot's small pill, so it is taken as said.
(() => {
  if (window.__reddotCallWatch) return;
  window.__reddotCallWatch = true;
  document.addEventListener('reddot-call', (e) => {
    try {
      const { on, sending } = JSON.parse(String(e.detail));
      chrome.runtime.sendMessage({ to: 'sw', op: 'call-seen', on: !!on, sending: !!sending }).catch(() => {});
    } catch {
      /* not ours, or the extension was reloaded */
    }
  });
})();
