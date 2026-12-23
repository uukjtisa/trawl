// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Two small jobs in the page's own world, before the page's scripts
// (manifest content_scripts, world MAIN). A classic script on purpose.
//
// Sound that is never on the page: music players often play through
// `new Audio()`, an element that is never added to the document, so nothing
// that looks through the page can find it. Every element that plays while it
// is off the page is remembered here (weakly), and handed to RedDot's agent
// when it asks. An element can't be posted, but it can ride along as an
// event's relatedTarget: both worlds see the same element.
//
// Shift + right-click: some sites cancel the right-click menu. With Shift
// held, the page never hears of it, so the browser's own menu opens (with
// RedDot's Save original). Without Shift the page keeps its own menu.

(() => {
  const ASK = 'reddot-media?';
  const GIVE = 'reddot-media!';
  const off = []; // WeakRef<HTMLMediaElement>, played while off the page
  const known = new WeakSet();

  const quietly = (fn) => {
    try {
      fn();
    } catch {
      /* the page goes on */
    }
  };

  const give = (el) => document.dispatchEvent(new MouseEvent(GIVE, { relatedTarget: el }));

  const note = (el) => {
    if (el.isConnected || known.has(el)) return;
    known.add(el);
    off.push(new WeakRef(el));
    give(el); // an agent already in the page hears it at once
  };

  const play = HTMLMediaElement.prototype.play;
  HTMLMediaElement.prototype.play = function (...args) {
    quietly(() => note(this));
    return play.apply(this, args);
  };

  document.addEventListener(ASK, () =>
    quietly(() => {
      for (let i = off.length - 1; i >= 0; i--) {
        const el = off[i].deref();
        if (!el) off.splice(i, 1);
        else if (!el.isConnected) give(el);
      }
    }),
  );

  addEventListener(
    'contextmenu',
    (e) => {
      if (e.shiftKey && e.isTrusted) e.stopImmediatePropagation();
    },
    true,
  );
})();
