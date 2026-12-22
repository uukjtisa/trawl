// Runs in every frame of the page, before the page's own scripts.
// Presses play the way a visitor would, and says where a real tap may help. It reads nothing else.
// Used by PageWatch.kt in the app and by tools/probe_page.py on a PC.
(() => {
  if (window.__trawl) return;
  const seen = new WeakSet();
  const roots = [];
  const media = () => {
    const out = [];
    const walk = (root) => {
      out.push(...root.querySelectorAll('video,audio'));
      for (const e of root.querySelectorAll('*')) if (e.shadowRoot) walk(e.shadowRoot);
    };
    walk(document);
    for (const r of roots) out.push(...r.querySelectorAll('video,audio'));
    return [...new Set(out)];
  };
  // A closed shadow root cannot be found later, only noticed as it is made.
  const attach = Element.prototype.attachShadow;
  Element.prototype.attachShadow = function (init) {
    const root = attach.call(this, init);
    if (init?.mode === 'closed') roots.push(root);
    return root;
  };
  // The page's own video is its largest one, near the top. The rest are previews of other videos,
  // and playing those only fetches forty wrong answers.
  const score = (v) => {
    const r = v.getBoundingClientRect();
    return r.width * r.height * (r.top < innerHeight * 1.5 ? 1 : 0.1) + 1;
  };
  const mainOne = () => media().sort((a, b) => score(b) - score(a))[0];
  const press = () => {
    const v = mainOne();
    if (v && v.paused && !v.ended) {
      v.muted = true;
      if (v.preload === 'none') v.preload = 'auto';
      v.play().catch(() => {});
    }
  };
  // Nobody asked to hear it.
  const play = HTMLMediaElement.prototype.play;
  HTMLMediaElement.prototype.play = function () {
    this.muted = true;
    return play.apply(this, arguments);
  };
  const visible = (r) => r.width > 23 && r.height > 23 && r.bottom > 0 && r.top < innerHeight && r.right > 0 && r.left < innerWidth;
  const mid = (r) => [Math.round(Math.max(1, Math.min(innerWidth - 1, r.left + r.width / 2))), Math.round(Math.max(1, Math.min(innerHeight - 1, r.top + r.height / 2)))];
  const PLAY = /\bplay\b|watch (now|video)|play[-_ ]?(button|btn|icon|overlay)|big-?play/i;
  const NOT = /playlist|playback|player-?settings|display|google-?play|app-?store|autoplay/i;
  window.__trawl = {
    press,
    playing: () => media().filter((v) => !v.paused && v.currentTime > 0).length,
    // The largest player's length, to tell the video from an ad or a preview.
    main: () => {
      const v = mainOne();
      return v ? { src: v.currentSrc || v.src || '', seconds: Number.isFinite(v.duration) ? v.duration : 0, count: media().length, area: score(v) } : null;
    },
    spots: () => {
      const out = [];
      const add = (e, rank) => {
        const r = e.getBoundingClientRect();
        if (seen.has(e) || !visible(r)) return;
        // A link that leaves the page is not a play button, whatever it says.
        const a = e.closest('a[href]');
        if (a && a.origin === location.origin && a.pathname !== location.pathname) return;
        if (a && a.origin !== location.origin && /^https?:/.test(a.href)) return;
        out.push({ e, rank, size: r.width * r.height, at: mid(r) });
      };
      for (const e of document.querySelectorAll('button,[role=button],[class*=play i],[id*=play i],[aria-label*=play i],[title*=play i]')) {
        const says = [e.getAttribute('aria-label'), e.title, e.id, typeof e.className === 'string' ? e.className : '', e.tagName === 'BUTTON' ? e.textContent.slice(0, 40) : ''].join(' ');
        if (PLAY.test(says) && !NOT.test(says)) add(e, 0);
      }
      if (mainOne()) add(mainOne(), 1);
      for (const f of document.querySelectorAll('iframe')) if (f.getBoundingClientRect().width > 250) add(f, 2);
      out.sort((a, b) => a.rank - b.rank || b.size - a.size);
      return out.slice(0, 3).map((x) => (seen.add(x.e), x.at));
    },
  };
  const tell = () => {
    // trawlPage: the app's ear, in every frame. Not there on a PC.
    if (!window.trawlPage) return;
    const m = window.__trawl.main();
    if (m) window.trawlPage.postMessage(JSON.stringify({ ...m, playing: window.__trawl.playing(), href: location.href }));
  };
  window.__trawl.about = () => {
    const meta = (n) => document.querySelector(`meta[property="${n}"],meta[name="${n}"]`)?.content || '';
    return { title: meta('og:title') || document.title, image: meta('og:image'), site: meta('og:site_name') };
  };
  setInterval(() => {
    press();
    tell();
  }, 1000);
  document.addEventListener('DOMContentLoaded', press);
})();
