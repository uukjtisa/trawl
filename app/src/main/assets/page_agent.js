// Runs in every frame of the page, before the page's own scripts.
// Drives the page the way a visitor would until its player asks for the video: gets the player
// loaded, closes what lies over it, presses play. It says where a real tap may help, and reads
// nothing else. Used by PageWatch.kt in the app and by tools/probe_page.py on a PC.
(() => {
  if (window.__trawl) return;
  // In the page somebody has open, they drive: nothing is pressed, silenced or pretended.
  const WATCH = !!window.__trawlWatch;
  const quietly = (fn) => {
    try {
      return fn();
    } catch {
      return undefined; // never the page's problem
    }
  };
  const started = Date.now();
  const age = () => Date.now() - started;

  // ---- a page nobody looks at

  // This page is on no screen, so the browser tells it that nothing is visible and stops drawing.
  // Players that wait to be seen, or for the next drawn frame, would wait for ever.
  if (!WATCH) quietly(() => {
    Object.defineProperty(document, 'hidden', { get: () => false });
    Object.defineProperty(document, 'visibilityState', { get: () => 'visible' });
    document.hasFocus = () => true;
  });
  if (!WATCH) quietly(() => {
    const raf = window.requestAnimationFrame.bind(window);
    const caf = window.cancelAnimationFrame.bind(window);
    const waiting = new Map();
    let last = 0;
    window.requestAnimationFrame = (fn) => {
      const id = ++last;
      const run = (t) => {
        const w = waiting.get(id);
        if (!w) return;
        waiting.delete(id);
        clearTimeout(w.timer);
        caf(w.real);
        fn(t);
      };
      const w = { timer: 0, real: 0 };
      waiting.set(id, w);
      w.timer = setTimeout(() => run(performance.now()), 100);
      w.real = raf(run);
      return id;
    };
    window.cancelAnimationFrame = (id) => {
      const w = waiting.get(id);
      if (!w) return;
      waiting.delete(id);
      clearTimeout(w.timer);
      caf(w.real);
    };
  });
  if (!WATCH) quietly(() => {
    const Real = window.IntersectionObserver;
    if (!Real) return;
    // Only what a visitor would meet near the top: "seen" for everything would load forty videos.
    const near = (r) => r.top < innerHeight * 2 && r.bottom > -innerHeight;
    window.IntersectionObserver = class extends Real {
      constructor(fn, options) {
        let answered = false;
        super((entries, self) => {
          if (entries.some((e) => e.isIntersecting)) answered = true;
          fn(entries, self);
        }, options);
        this.__say = (el) =>
          setTimeout(() => {
            if (answered || !el.isConnected) return;
            const r = el.getBoundingClientRect();
            if (near(r)) quietly(() => fn([{ target: el, isIntersecting: true, intersectionRatio: 1, boundingClientRect: r, intersectionRect: r, rootBounds: null, time: performance.now() }], this));
          }, 400);
      }
      observe(el) {
        super.observe(el);
        this.__say(el);
      }
    };
  });

  // ---- silence

  // Nobody asked to hear it, however it starts: by our press, by itself, or unmuted by the page.
  // The page is told what it wants to hear about its own volume, or it would keep trying.
  const M = HTMLMediaElement.prototype;
  const muted = Object.getOwnPropertyDescriptor(M, 'muted');
  const volume = Object.getOwnPropertyDescriptor(M, 'volume');
  const said = new WeakMap();
  const saidOf = (v) => said.get(v) || said.set(v, { muted: false, volume: 1 }).get(v);
  const hush = (v) => {
    if (WATCH || !(v instanceof HTMLMediaElement)) return;
    if (!muted.get.call(v)) muted.set.call(v, true);
    if (volume.get.call(v) !== 0) volume.set.call(v, 0);
  };
  if (!WATCH) quietly(() => {
    Object.defineProperty(M, 'muted', { configurable: true, enumerable: true, get() { return saidOf(this).muted; }, set(x) { saidOf(this).muted = !!x; hush(this); } });
    Object.defineProperty(M, 'volume', { configurable: true, enumerable: true, get() { return saidOf(this).volume; }, set(x) { saidOf(this).volume = Number(x); hush(this); } });
  });
  const play = M.play;
  M.play = function () {
    hush(this);
    return play.apply(this, arguments);
  };
  // A player that starts by itself is caught as it begins to load, before there is a sound.
  for (const e of ['loadstart', 'loadedmetadata', 'canplay', 'play', 'playing', 'volumechange']) addEventListener(e, (x) => quietly(() => hush(x.target)), true);
  quietly(() => {
    const make = Document.prototype.createElement;
    Document.prototype.createElement = function () {
      const el = make.apply(this, arguments);
      quietly(() => hush(el));
      return el;
    };
  });
  // Sound made by a script goes through one last node, which is turned off.
  if (!WATCH) quietly(() => {
    const B = window.BaseAudioContext?.prototype;
    const end = B && Object.getOwnPropertyDescriptor(B, 'destination');
    if (!end) return;
    const off = new WeakMap();
    Object.defineProperty(B, 'destination', {
      configurable: true,
      get() {
        if (!off.has(this)) {
          const g = this.createGain();
          g.gain.value = 0;
          g.connect(end.get.call(this));
          off.set(this, g);
        }
        return off.get(this);
      },
    });
  });

  // ---- popups

  // Many pages spend the first press or two on an advert's window. It gets a window that is none,
  // and that press does not count as one of ours.
  let popups = 0;
  if (!WATCH) quietly(() => {
    window.open = () => {
      popups++;
      return { closed: false, close() {}, focus() {}, blur() {}, postMessage() {}, opener: null, location: { href: 'about:blank', replace() {}, assign() {} }, document: { write() {}, close() {}, open() {} } };
    };
    addEventListener('click', (e) => {
      const a = e.target.closest?.('a[target=_blank]');
      if (a && a.origin !== location.origin) popups++, e.preventDefault();
    }, true);
  });

  // ---- players

  const closed = [];
  // A closed shadow root cannot be found later, only noticed as it is made.
  const attach = Element.prototype.attachShadow;
  Element.prototype.attachShadow = function (init) {
    const root = attach.call(this, init);
    if (init?.mode === 'closed') closed.push(root);
    return root;
  };
  const trees = () => {
    const out = [document, ...closed];
    for (let i = 0; i < out.length && out.length < 200; i++) for (const e of out[i].querySelectorAll('*')) if (e.shadowRoot) out.push(e.shadowRoot);
    return out;
  };
  const all = (css) => trees().flatMap((t) => [...t.querySelectorAll(css)]);
  const media = () => [...new Set(all('video,audio'))];

  // The page's own video is its largest one, near the top. The rest are previews of other videos,
  // and playing those only fetches forty wrong answers.
  const score = (v) => {
    const r = v.getBoundingClientRect();
    return r.width * r.height * (r.top < innerHeight * 1.5 ? 1 : 0.1) + 1;
  };
  // A clip that decorates an intro or a menu is not what the page is for, playing or not.
  const decor = (v) => {
    if (v.closest('[class*=splash i],[class*=intro i],[class*=loader i],[class*=preload i],[class*=background i]')) return true;
    return v.loop && !v.controls && v.getBoundingClientRect().width < innerWidth * 0.6;
  };
  const mainOne = () => media().filter((v) => !decor(v)).sort((a, b) => score(b) - score(a))[0];

  const playing = () => {
    const v = mainOne();
    return v && !v.paused && v.currentTime > 0 ? 1 : 0;
  };
  // A frame marked lazy waits for a scroll that may never come.
  const wake = () => {
    for (const f of all('iframe[loading=lazy]')) f.loading = 'eager';
  };
  const press = () => {
    if (WATCH) return;
    quietly(wake);
    const v = mainOne();
    if (!v || !v.paused || v.ended) return;
    hush(v);
    if (v.preload === 'none') v.preload = 'auto';
    v.play().catch(() => {});
  };

  // ---- what to click

  const PLAY = /\bplay\b|play[-_ ]?(button|btn|icon|overlay|video)|(button|btn|icon|video|big)[-_ ]?play|watch (now|video)/i;
  const NOT = /playlist|playback|player-?settings|display|google-?play|app-?store|autoplay|replay|playing|share|download|subscribe|sign|log-?in/i;
  // Ways out only. Agreeing to anything is the visitor's to do, not ours.
  const ON = /^(continue( to (site|video|page))?|skip( intro| ad)?|start|proceed|tap to (play|continue|start)|click (here )?to (play|continue|start|watch)|watch( now| video)?|go to video|show( the)? video|load video|get link)\W*$/i;
  // An age or a promise is the visitor's own to give.
  const PROMISE = /\b18\b|\badult|years|\bage\b|agree|accept|consent|allow|terms/i;
  const OUT = /^(×|✕|✖|x|close|dismiss|no,? thanks|not now|maybe later|skip( ad)?|reject( all)?|decline( all)?|refuse|deny|only necessary|necessary only|continue without accepting|use necessary cookies only)$/i;
  const tried = new WeakMap();
  const words = (e) => [e.getAttribute?.('aria-label'), e.title, e.id, typeof e.className === 'string' ? e.className : e.className?.baseVal, e.dataset?.testid, e.children.length < 4 ? (e.textContent || '').slice(0, 40) : ''].filter(Boolean).join(' ');
  const shown = (e) => {
    const r = e.getBoundingClientRect();
    if (r.width < 16 || r.height < 16) return false;
    const s = getComputedStyle(e);
    return s.visibility !== 'hidden' && s.display !== 'none' && s.pointerEvents !== 'none';
  };
  // A link that leaves the page is not a play button, whatever it says.
  const leaves = (e) => {
    const a = e.closest?.('a[href]');
    if (!a || !/^https?:/.test(a.href)) return false;
    return a.origin !== location.origin || a.pathname !== location.pathname;
  };
  // One of many alike is a list of other videos, and pressing it leads to one of them.
  const listed = (e) => {
    for (let at = e; at && at !== document.body; at = at.parentElement) {
      const name = typeof at.className === 'string' ? at.className.trim() : '';
      const twins = name && at.parentElement ? [...at.parentElement.children].filter((x) => x.className === at.className) : [];
      if (twins.length > 2 && twins.filter((x) => x.querySelector('img,a[href]')).length > 2) return true;
    }
    return false;
  };
  const targets = () => {
    const out = [];
    const v = mainOne();
    const m = v && score(v) > 20000 ? v.getBoundingClientRect() : null;
    const onMain = (r) => m && r.left + r.width / 2 > m.left - 20 && r.left + r.width / 2 < m.right + 20 && r.top + r.height / 2 > m.top - 20 && r.top + r.height / 2 < m.bottom + 60;
    const add = (e, rank) => {
      if ((tried.get(e) || 0) > 1 || !shown(e) || leaves(e)) return;
      const r = e.getBoundingClientRect();
      if (r.top > innerHeight * 3) return;
      // With a player on the page, only what lies on it can start it, or what covers the page.
      if (m && !onMain(r) && !e.closest('[role=dialog],[class*=modal i],[class*=overlay i],[class*=intro i],[class*=gate i],[class*=splash i]')) return;
      if (!m && listed(e)) return;
      out.push({ e, rank: rank + (tried.get(e) || 0) * 3, size: r.width * r.height, top: r.top });
    };
    for (const e of all('button,[role=button],[class*=play i],[id*=play i],[aria-label*=play i],[title*=play i],[data-testid*=play i]')) {
      const says = words(e);
      if (PLAY.test(says) && !NOT.test(says)) add(e, 0);
    }
    if (mainOne()) add(mainOne(), 1);
    for (const e of all('button,[role=button],a,input[type=button],input[type=submit],[onclick]')) {
      const label = (e.getAttribute('aria-label') || e.value || e.textContent || '').trim();
      if (label.length < 40 && ON.test(label) && !PROMISE.test(label)) add(e, 1);
    }
    // A picture standing in for a player that is only made when it is pressed.
    for (const e of all('[class*=video i],[class*=player i],[class*=poster i],[data-video-id],[data-video]')) {
      const r = e.getBoundingClientRect();
      if (r.width > innerWidth * 0.5 && r.height > 120 && r.height < innerHeight * 1.2 && !e.querySelector('video,iframe')) add(e, 2);
    }
    return out.sort((a, b) => a.rank - b.rank || b.size - a.size || a.top - b.top);
  };

  const click = (e) => {
    const r = e.getBoundingClientRect();
    const at = { bubbles: true, cancelable: true, composed: true, view: window, clientX: r.left + r.width / 2, clientY: r.top + r.height / 2, button: 0 };
    // What is really on top gets it, as with a finger.
    const hit = document.elementFromPoint(at.clientX, at.clientY);
    const el = hit && (e.contains(hit) || hit.contains(e)) ? hit : e;
    quietly(() => el.dispatchEvent(new PointerEvent('pointerdown', { ...at, pointerType: 'touch', isPrimary: true })));
    quietly(() => el.dispatchEvent(new MouseEvent('mousedown', at)));
    quietly(() => el.dispatchEvent(new PointerEvent('pointerup', { ...at, pointerType: 'touch', isPrimary: true })));
    quietly(() => el.dispatchEvent(new MouseEvent('mouseup', at)));
    quietly(() => el.click());
  };

  const clear = () => {
    for (const e of all('button,[role=button],a:not([href]),a[href="#"],[class*=close i],[aria-label*=close i]').slice(0, 400)) {
      const label = (e.getAttribute('aria-label') || e.textContent || '').trim();
      if (tried.has(e) || label.length > 40 || !OUT.test(label) || !shown(e) || leaves(e)) continue;
      const over = e.closest('[role=dialog],[aria-modal=true],[class*=modal i],[class*=popup i],[class*=overlay i],[class*=consent i],[class*=cookie i],[class*=banner i],[id*=consent i],[id*=cookie i]');
      if (!over) continue;
      tried.set(e, 9);
      did('clear');
      click(e);
      return true;
    }
    return false;
  };

  /** For the list of steps under the download. */
  const did = (what) => quietly(() => window.trawlPage?.postMessage(JSON.stringify({ did: what })));

  // One move at a time, and only while nothing plays: what the last one did has to show first.
  let moves = 0;
  let home = '';
  let lost = false;
  let loadingSince = 0;
  const drive = () => {
    if (WATCH || age() < 2500) return;
    home ||= location.pathname;
    // A press opened another video in the same page. Nothing seen from here on is what was asked for.
    if (moves && location.pathname !== home) lost = true;
    if (lost || playing() || moves > 14) return;
    // Pressed and still loading. The same button pauses it again, so leave it a while.
    if (mainOne() && !mainOne().paused) {
      loadingSince ||= Date.now();
      if (Date.now() - loadingSince < 7000) return;
    }
    loadingSince = 0;
    if (clear()) return void moves++;
    const t = targets()[0];
    if (!t) {
      // Nothing yet: a visitor would scroll, and pages load more as they do.
      if (window.top === window && moves < 4) scrollBy(0, innerHeight * 0.6), moves++;
      return;
    }
    moves++;
    const before = popups;
    tried.set(t.e, (tried.get(t.e) || 0) + 1);
    setTimeout(() => {
      if (popups === before || popups > 12) return;
      tried.set(t.e, Math.max(0, (tried.get(t.e) || 1) - 1));
      moves--;
    }, 600);
    const r = t.e.getBoundingClientRect();
    if (r.top < 0 || r.bottom > innerHeight) t.e.scrollIntoView({ block: 'center' });
    did('press');
    click(t.e);
  };

  // ---- the app's side

  // As a share of the page's width and height.
  const share = (at, whole) => Math.max(0.01, Math.min(0.99, at / whole)).toFixed(4) * 1;
  const mid = (r) => [share(r.left + r.width / 2, innerWidth), share(r.top + r.height / 2, innerHeight)];
  const tapped = new WeakSet();
  window.__trawl = {
    playing,
    // The largest player's length, to tell the video from an ad or a preview.
    main: () => {
      const v = mainOne();
      return v ? { src: v.currentSrc || v.src || '', seconds: Number.isFinite(v.duration) ? v.duration : 0, count: media().length, area: score(v) } : null;
    },
    // For the players that only believe a real finger: their frames cannot be reached from here,
    // and a made-up click does not count as one.
    spots: () => {
      const frames = all('iframe').filter((f) => !tapped.has(f) && f.getBoundingClientRect().width > 250 && shown(f));
      frames.sort((a, b) => b.clientWidth * b.clientHeight - a.clientWidth * a.clientHeight);
      const seen = [...targets().map((t) => t.e), ...frames].filter((e) => !tapped.has(e)).slice(0, 2);
      return seen.map((e) => {
        tapped.add(e);
        const r = e.getBoundingClientRect();
        if (r.top < 0 || r.bottom > innerHeight) e.scrollIntoView({ block: 'center' });
        return mid(e.getBoundingClientRect());
      });
    },
    about: () => {
      const meta = (n) => document.querySelector(`meta[property="${n}"],meta[name="${n}"]`)?.content || '';
      return { title: meta('og:title') || document.title, image: meta('og:image'), site: meta('og:site_name') };
    },
    lost: () => lost,
    // For tests: whether anything on this page could be heard.
    loud: () => media().filter((v) => !muted.get.call(v) || volume.get.call(v) > 0).length,
    state: () => ({ moves, lost, popups, media: media().length, frames: all('iframe').length, next: targets().slice(0, 3).map((t) => words(t.e).slice(0, 50)) }),
  };
  const tell = () => {
    // trawlPage: the app's ear, in every frame. Not there on a PC.
    if (!window.trawlPage) return;
    const m = window.__trawl.main();
    if (m || lost) window.trawlPage.postMessage(JSON.stringify({ ...m, playing: playing(), href: location.href, lost: lost && window.top === window }));
  };
  setInterval(() => {
    quietly(press);
    quietly(tell);
  }, 1000);
  setInterval(() => quietly(drive), 1800);
  document.addEventListener('DOMContentLoaded', () => quietly(press));
})();
