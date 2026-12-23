// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The catcher's hand in the page. Runs in the page's own world, in every
// frame, before the page's scripts (manifest content_scripts, world MAIN):
// a player hands the browser its video in pieces (Media Source Extensions),
// and a piece handed over before anyone listens is gone.
//
// It changes nothing the page does: each piece is copied on its way through.
// Nothing leaves the page unless a recording asks for it. Until then the
// latest pieces are kept (HOLD), so Record also gets what had already loaded;
// they go when the player lets go of its source, oldest first when full.
//
// A classic script on purpose (content scripts cannot be modules), sharing
// nothing with the page: everything is inside this function.

(() => {
  if (!window.MediaSource || !window.SourceBuffer) return;
  const MB = 1024 * 1024;
  const HOLD = (navigator.userAgentData?.mobile ? 40 : 96) * MB; // per frame, all players together
  const INIT_MAX = 16 * 1024; // the opening bytes that describe a stream
  const PRINT = 32; // frames whose sizes tell which file a player was given
  const PRINT_MIN = 12;
  const PRINTS = 4; // per track: one for each file or quality it went through

  const sources = new Map(); // MediaSource -> { ms, url, tracks, port, last }
  const bufs = new WeakMap(); // SourceBuffer -> track
  let held = 0;
  let nextId = 1;
  const ports = new Set();

  const P = SourceBuffer.prototype;
  const real = { append: P.appendBuffer, abort: P.abort, remove: P.remove, change: P.changeType, add: MediaSource.prototype.addSourceBuffer, url: URL.createObjectURL };

  // Never let a mistake here reach the page.
  const quietly = (fn) => {
    try {
      fn();
    } catch {
      /* the page's player goes on */
    }
  };

  const is = (u, at, text) => u.length >= at + text.length && [...text].every((c, i) => u[at + i] === c.charCodeAt(0));
  const opens = (u) => is(u, 4, 'ftyp') || (u[0] === 0x1a && u[1] === 0x45 && u[2] === 0xdf && u[3] === 0xa3);
  // A piece that starts here can be read without the ones before it.
  const clean = (u) => opens(u) || is(u, 4, 'styp') || is(u, 4, 'moof') || is(u, 4, 'sidx') || (u[0] === 0x1f && u[1] === 0x43 && u[2] === 0xb6 && u[3] === 0x75);

  const info = (s) => ({ op: 'info', url: s.url, tracks: s.tracks.map((t) => ({ id: t.id, mime: t.mime, mode: t.sb.mode, prints: t.prints })) });
  const tell = (msg) => {
    for (const p of ports) p.postMessage(msg);
  };
  const announce = (s) => s.url && tell(info(s));

  function sourceOf(ms) {
    let s = sources.get(ms);
    if (!s) {
      s = { ms, url: '', tracks: [], port: null, sent: 0, last: 0 };
      sources.set(ms, s);
      ms.addEventListener('sourceclose', () => quietly(() => close(ms)));
    }
    return s;
  }

  function close(ms) {
    const s = sources.get(ms);
    if (!s) return;
    for (const t of s.tracks) for (const e of t.held) held -= e.data?.byteLength || 0;
    sources.delete(ms);
    tell({ op: 'closed', url: s.url });
  }

  // Full: the player used longest ago gives up its oldest pieces, up to one
  // that can be read on its own.
  function trim() {
    while (held > HOLD) {
      let t = null;
      let used = Infinity;
      for (const s of sources.values()) {
        for (const x of s.tracks) {
          if (x.held.length > 1 && (s.last < used || (s.last === used && x.bytes > t.bytes))) {
            t = x;
            used = s.last;
          }
        }
      }
      if (!t) return;
      do {
        const n = t.held.shift().data?.byteLength || 0;
        held -= n;
        t.bytes -= n;
      } while (t.held.length && !(t.held[0].data && clean(new Uint8Array(t.held[0].data))));
      t.lost = true;
    }
  }

  function note(t, e) {
    const s = t.source;
    s.last = Date.now();
    if (s.port) {
      if (e.op === 'piece') s.sent += 1;
      s.port.postMessage({ ...e, url: s.url, id: t.id }, e.data ? [e.data] : []);
      return;
    }
    t.held.push(e);
    const n = e.data?.byteLength || 0;
    held += n;
    t.bytes += n;
    if (held > HOLD) trim();
  }

  function* boxes(dv, at, end) {
    while (at + 8 <= end) {
      const size = dv.getUint32(at);
      if (size < 8) return;
      yield { type: dv.getUint32(at + 4), body: at + 8, end: at + size };
      at += size;
    }
  }
  const MOOF = 0x6d6f6f66;
  const TRAF = 0x74726166;
  const TRUN = 0x7472756e;

  // The sizes of the first frames in a part (its 'trun' lists them). A player
  // repacks the file it loaded but keeps the frames as they are, so the same
  // sizes in a row mean the same file (kit/print.js compares them).
  function printOf(t, u) {
    if (is(u, 4, 'ftyp')) t.unread = true; // another file or quality from here
    // Sound only (TikTok calls its sound video/mp4 too): files are told apart by their pictures.
    if (!t.unread || /^audio/i.test(t.mime) || (/mp4a|opus|ac-3|ec-3|flac|vorbis/i.test(t.mime) && !/avc|hvc|hev|av01|vp8|vp9|vp09/i.test(t.mime))) return;
    const dv = new DataView(u.buffer, u.byteOffset, u.byteLength);
    const found = [];
    for (const m of boxes(dv, 0, u.length)) {
      if (m.type !== MOOF || m.end > u.length) continue;
      for (const f of boxes(dv, m.body, m.end)) {
        if (f.type !== TRAF) continue;
        const sizes = [];
        for (const r of boxes(dv, f.body, f.end)) {
          const flags = r.type === TRUN ? dv.getUint32(r.body) : 0;
          if (!(flags & 0x200)) continue;
          const step = 4 * [0x100, 0x200, 0x400, 0x800].filter((b) => flags & b).length;
          let at = r.body + 8 + (flags & 1 ? 4 : 0) + (flags & 4 ? 4 : 0) + (flags & 0x100 ? 4 : 0);
          for (let n = dv.getUint32(r.body + 4); n > 0 && sizes.length < PRINT; n--, at += step) sizes.push(dv.getUint32(at));
        }
        if (sizes.length >= PRINT_MIN) found.push(sizes);
      }
      if (found.length) break;
    }
    if (!found.length) return;
    t.unread = false;
    t.prints = [...t.prints, ...found].slice(-PRINTS);
    announce(t.source);
  }

  function piece(sb, data) {
    const t = bufs.get(sb);
    if (!t) return;
    const u = ArrayBuffer.isView(data) ? new Uint8Array(data.buffer, data.byteOffset, data.byteLength) : new Uint8Array(data);
    if (!u.length) return;
    // What describes the stream is remembered for a later Record.
    if (opens(u)) t.init = u.slice(0, INIT_MAX);
    else if (t.init && t.init.length < INIT_MAX && !t.initDone && !clean(u)) {
      const more = new Uint8Array(Math.min(INIT_MAX, t.init.length + u.length));
      more.set(t.init);
      more.set(u.subarray(0, more.length - t.init.length), t.init.length);
      t.init = more;
    }
    t.initDone = !opens(u) && clean(u);
    quietly(() => printOf(t, u));
    note(t, { op: 'piece', off: sb.timestampOffset, from: sb.appendWindowStart, to: sb.appendWindowEnd, mode: sb.mode, data: u.slice().buffer });
  }

  MediaSource.prototype.addSourceBuffer = function (mime) {
    const sb = real.add.apply(this, arguments);
    quietly(() => {
      const s = sourceOf(this);
      const t = { id: nextId++, source: s, sb, mime: String(mime), held: [], bytes: 0, init: null, initDone: false, lost: false, prints: [], unread: false };
      bufs.set(sb, t);
      s.tracks.push(t);
      announce(s);
    });
    return sb;
  };
  P.appendBuffer = function (data) {
    quietly(() => piece(this, data));
    return real.append.apply(this, arguments);
  };
  P.abort = function () {
    quietly(() => bufs.get(this) && note(bufs.get(this), { op: 'abort' }));
    return real.abort.apply(this, arguments);
  };
  if (real.change) {
    P.changeType = function (mime) {
      quietly(() => {
        const t = bufs.get(this);
        if (!t) return;
        t.mime = String(mime);
        note(t, { op: 'type', mime: t.mime });
        announce(t.source);
      });
      return real.change.apply(this, arguments);
    };
  }
  URL.createObjectURL = function (obj) {
    const url = real.url.apply(this, arguments);
    quietly(() => {
      if (!(obj instanceof MediaSource)) return;
      const s = sourceOf(obj);
      s.url = url;
      announce(s);
    });
    return url;
  };

  // ---- the page agent (the extension's side of the page)

  const byUrl = (url) => [...sources.values()].find((s) => s.url === url) || null;

  function attach(port, { url, fresh }) {
    const s = byUrl(url);
    if (!s) {
      port.postMessage({ op: 'closed', url });
      return;
    }
    s.port = port;
    s.sent = 0;
    port.postMessage(info(s));
    for (const t of s.tracks) {
      const list = fresh ? [] : t.held;
      for (const e of t.held) held -= e.data?.byteLength || 0;
      t.held = [];
      t.bytes = 0;
      // Pieces are missing before the first one kept: say how to read it.
      if ((fresh || t.lost || !list.length) && t.init) port.postMessage({ op: 'init', url, id: t.id, data: t.init.slice().buffer });
      t.lost = false;
      for (const e of list) {
        if (e.op === 'piece') s.sent += 1;
        port.postMessage({ ...e, url, id: t.id }, e.data ? [e.data] : []);
      }
    }
    port.postMessage({ op: 'caught-up', url });
  }

  // The player already holds this stretch but the recording does not: taken
  // out of the player, it is loaded again as it plays there. Not while a
  // piece is still on its way to the recording (`seen` of those sent): that
  // stretch may be in it, and some players never send one twice.
  function evict(port, { url, from, to, seen, rid }) {
    const s = byUrl(url);
    const ok = !!s && s.ms.readyState === 'open' && seen === s.sent;
    port.postMessage({ op: 'evict', url, rid, ok });
    if (!ok) return;
    for (const { sb } of s.tracks) {
      const out = () => quietly(() => s.ms.readyState === 'open' && !sb.updating && real.remove.call(sb, from, to));
      if (sb.updating) sb.addEventListener('updateend', out, { once: true });
      else out();
    }
  }

  // YouTube picks a small picture for a small window. While catching, its
  // player is asked for the best up to `want`; what it was on comes back
  // after. Everywhere else the player's own choice stands.
  const YT = [['hd2160', 2160], ['hd1440', 1440], ['hd1080', 1080], ['hd720', 720], ['large', 480], ['medium', 360], ['small', 240], ['tiny', 144]];
  const YT_KEPT = 'yt-player-quality';
  const asked = new Map(); // player -> what its viewer had chosen

  const playerOf = (url) => {
    if (!/(^|\.)youtube\.com$/.test(location.hostname)) return null;
    const v = [...document.querySelectorAll('video')].find((x) => x.currentSrc === url);
    const p = v?.closest('.html5-video-player');
    return typeof p?.setPlaybackQualityRange === 'function' && typeof p.getAvailableQualityLevels === 'function' ? p : null;
  };

  function quality(port, { url, want, rid }) {
    const p = playerOf(url);
    const levels = p?.getAvailableQualityLevels() || [];
    const best = YT.find(([name, h]) => h <= want && levels.includes(name));
    let changed = false;
    if (p && best) {
      if (!asked.has(p)) asked.set(p, localStorage.getItem(YT_KEPT));
      changed = p.getPlaybackQuality?.() !== best[0];
      p.setPlaybackQualityRange(best[0], best[0]);
    }
    port.postMessage({ op: 'quality', rid, changed, height: best?.[1] || 0 });
  }

  function qualityBack() {
    for (const [p, kept] of asked) {
      quietly(() => {
        let name = 'auto';
        const h = kept && Number(JSON.parse(JSON.parse(kept).data || '{}').quality);
        const was = h && YT.find(([, x]) => x === h);
        if (was) name = was[0];
        p.setPlaybackQualityRange(name, name);
        if (kept == null) localStorage.removeItem(YT_KEPT);
        else localStorage.setItem(YT_KEPT, kept);
      });
    }
    asked.clear();
  }

  function listen(port) {
    ports.add(port);
    port.onmessage = ({ data: m }) =>
      quietly(() => {
        if (m.op === 'attach') attach(port, m);
        else if (m.op === 'detach') {
          const s = byUrl(m.url);
          if (s?.port === port) s.port = null;
        } else if (m.op === 'evict') evict(port, m);
        else if (m.op === 'quality') quality(port, m);
        else if (m.op === 'quality-back') qualityBack();
        else if (m.op === 'bye') {
          ports.delete(port);
          for (const s of sources.values()) if (s.port === port) s.port = null;
          qualityBack();
        }
      });
    for (const s of sources.values()) if (s.url) port.postMessage(info(s));
  }

  document.addEventListener('reddot-catch?', () => document.dispatchEvent(new CustomEvent('reddot-catch!')));
  window.addEventListener(
    'message',
    (e) => {
      if (e.source !== window || e.data?.reddot !== 'catch' || !e.ports[0]) return;
      e.stopImmediatePropagation(); // the page never sees it
      listen(e.ports[0]);
    },
    true,
  );
})();
