// NEW FILE (Trawl project, 2026-12-23). What RedDot's own pages (its worker, its sink and its dock)
// find where a browser would give them `chrome`. RedDot itself is not changed for Trawl.
//
// Three pages of one origin, talking over a BroadcastChannel: the worker's page is the one that
// also talks to the app (`trawlHost`), and through it to the web pages in the tabs.
//   app  -> worker page   {k:'page', tab, frame, url, m}   something a page's agent said
//                         {k:'event', name, args}          a tab opened, a request was seen, ...
//                         {k:'done', id, ok, value}        the answer to a call
//   worker page -> app    {k:'call', id, name, args}   {k:'page', tab, frame, m}
(() => {
  const role = window.TRAWL_ROLE || (/\/dock\//.test(location.pathname) ? 'dock' : /\/sink\//.test(location.pathname) ? 'sink' : 'worker');
  const ORIGIN = location.origin;
  const main = role === 'worker';
  const bus = new BroadcastChannel('reddot-host');
  const me = `${role}-${Math.random().toString(36).slice(2)}`;
  const event = () => {
    const set = new Set();
    return { size: () => set.size, addListener: (f) => set.add(f), removeListener: (f) => set.delete(f), hasListener: (f) => set.has(f), fire: (...a) => [...set].map((f) => f(...a)) };
  };
  const plain = (x) => (x === undefined ? undefined : JSON.parse(JSON.stringify(x)));
  const waiting = new Map();
  let next = 1;
  const wait = (send, ms = 0) =>
    new Promise((ok, no) => {
      const id = `${me}:${next++}`;
      waiting.set(id, { ok, no });
      if (ms) setTimeout(() => waiting.delete(id) && no(new Error('No answer')), ms);
      send(id);
    });
  const settle = (id, good, value) => {
    const w = waiting.get(id);
    if (!w) return;
    waiting.delete(id);
    if (good) w.ok(value);
    else w.no(new Error(value || 'Could not establish connection. Receiving end does not exist.'));
  };

  // ---- the app
  const app = window.trawlHost;
  const toApp = (o) => app.postMessage(JSON.stringify(o));
  // A call to the app from any of the three goes out through the worker's page.
  const native = (name, ...args) => wait((id) => (main ? toApp({ k: 'call', id, name, args }) : bus.postMessage({ k: 'call', id, name, args })));

  // ---- messages between RedDot's parts
  const onMessage = event();
  const onConnect = event();
  // Every listener hears it; the first to answer answers. Resolves to undefined when none will.
  const hear = (msg, sender, holding) =>
    new Promise((done) => {
      let open = false;
      let said = false;
      const answer = (v) => {
        if (!said) done({ heard: true, value: plain(v) });
        said = true;
      };
      const results = onMessage.fire(msg, sender, answer);
      for (const r of results) if (r === true) open = true;
      if (said) return;
      if (open) holding?.();
      else done({ heard: false });
    });
  const others = new Map(); // id -> roles that have not said yet
  const spread = (msg, sender) =>
    new Promise((ok, no) => {
      const id = `${me}:${next++}`;
      const slot = { ok, no, any: false };
      others.set(id, slot);
      bus.postMessage({ k: 'msg', id, msg, sender });
      // A page that has nothing to say says nothing: only an answer ends the wait early.
      slot.t = setTimeout(() => {
        others.delete(id);
        slot.any ? ok(undefined) : no(new Error('Could not establish connection. Receiving end does not exist.'));
      }, 250);
      slot.hold = () => clearTimeout(slot.t);
    });
  const selfSender = () => ({ id: 'reddot-trawl', url: location.href, origin: ORIGIN });

  // ---- pages in the tabs (only the worker's page reaches them)
  const ports = new Map(); // `${tab}:${frame}:${pid}` -> port
  const toPage = (tab, frame, m) => toApp({ k: 'page', tab, frame, m });
  const sendTab = (tab, msg, opt = {}) =>
    main
      ? wait((id) => toPage(tab, opt?.frameId ?? null, { k: 'msg', id, msg }), 15000)
      : wait((id) => bus.postMessage({ k: 'tab', id, tab, msg, opt }));

  // A page's scripts share a world with RedDot's agent there, so only what the agent itself asks for
  // is answered: never the list of recordings, the jobs, or a download by address.
  const PAGE_OPS = new Set(['method-for', 'images-save', 'hover-state', 'allow-reading', 'discard', 'stop', 'save', 'open-dock', 'ctx-image']);

  function fromPage({ tab, frame, url, title, m }) {
    const sender = { id: 'reddot-trawl', tab: { id: tab, url: '', title: title || '', windowId: 1 }, frameId: frame, url, origin: (() => { try { return new URL(url).origin; } catch { return ''; } })() };
    const known = tabs.get(tab);
    if (known) Object.assign(sender.tab, known);
    if (m.k === 'answer') return settle(m.id, m.ok, m.value);
    if (m.k === 'msg') {
      if (m.msg?.to && !(m.msg.to === 'sw' && PAGE_OPS.has(m.msg.op))) return toPage(tab, frame, { k: 'answer', id: m.id, ok: false, value: 'Not from a page' });
      const back = (ok, value) => toPage(tab, frame, { k: 'answer', id: m.id, ok, value: plain(value) });
      // The worker first; what is not for it goes to the dock (a report, a status) as well.
      hear(m.msg, sender).then((r) => {
        if (r.heard) return back(true, r.value);
        if (m.msg?.to === 'sw') return back(true, undefined);
        bus.postMessage({ k: 'msg', id: null, msg: m.msg, sender });
        back(true, undefined);
      });
      return;
    }
    if (m.k === 'storage') return storageCall(m.name, m.args).then((v) => toPage(tab, frame, { k: 'answer', id: m.id, ok: true, value: v }));
    const key = `${tab}:${frame}:${m.pid}`;
    if (m.k === 'connect') {
      const port = { name: m.name, sender, onMessage: event(), onDisconnect: event(), postMessage: (x) => {
        if (!ports.has(key)) throw new Error('Attempting to use a disconnected port object');
        toPage(tab, frame, { k: 'port', pid: m.pid, m: plain(x) });
      }, disconnect: () => ports.delete(key) && toPage(tab, frame, { k: 'bye', pid: m.pid }) };
      ports.set(key, port);
      onConnect.fire(port);
    } else if (m.k === 'port') ports.get(key)?.onMessage.fire(m.m, ports.get(key));
    else if (m.k === 'bye') {
      const p = ports.get(key);
      if (ports.delete(key)) p.onDisconnect.fire(p);
    }
  }
  // A frame that went away takes its ports along.
  const frameGone = (tab, frame) => {
    for (const [k, p] of ports) if (k.startsWith(frame == null ? `${tab}:` : `${tab}:${frame}:`)) ports.delete(k) && p.onDisconnect.fire(p);
  };

  // ---- storage: `local` stays (localStorage), `session` lives as long as the worker's page
  const onChanged = event();
  const LOCAL = 'reddot:';
  const session = new Map();
  const pick = (keys, all, one) => {
    if (keys == null) return all();
    if (typeof keys === 'string') keys = [keys];
    const wanted = Array.isArray(keys) ? Object.fromEntries(keys.map((k) => [k, undefined])) : keys;
    const out = {};
    for (const [k, d] of Object.entries(wanted)) {
      const v = one(k);
      if (v !== undefined) out[k] = v;
      else if (d !== undefined) out[k] = d;
    }
    return out;
  };
  const readLocal = (k) => {
    const s = localStorage.getItem(LOCAL + k);
    return s == null ? undefined : JSON.parse(s);
  };
  const changed = (area, changes) => {
    onChanged.fire(changes, area);
    bus.postMessage({ k: 'changed', area, changes });
    if (main) toApp({ k: 'changed', area, changes });
  };
  const local = {
    get: async (keys = null) => pick(keys, () => Object.fromEntries(Object.keys(localStorage).filter((k) => k.startsWith(LOCAL)).map((k) => [k.slice(LOCAL.length), readLocal(k.slice(LOCAL.length))])), readLocal),
    set: async (o) => {
      const ch = {};
      for (const [k, v] of Object.entries(o)) {
        if (v === undefined) continue;
        ch[k] = { oldValue: readLocal(k), newValue: plain(v) };
        localStorage.setItem(LOCAL + k, JSON.stringify(v));
      }
      changed('local', ch);
    },
    remove: async (keys) => {
      const ch = {};
      for (const k of [].concat(keys)) {
        const was = readLocal(k);
        if (was !== undefined) ch[k] = { oldValue: was };
        localStorage.removeItem(LOCAL + k);
      }
      changed('local', ch);
    },
  };
  const sess = main
    ? {
        get: async (keys = null) => plain(pick(keys, () => Object.fromEntries(session), (k) => session.get(k))),
        set: async (o) => void Object.entries(o).forEach(([k, v]) => session.set(k, plain(v))),
        remove: async (keys) => void [].concat(keys).forEach((k) => session.delete(k)),
      }
    : Object.fromEntries(['get', 'set', 'remove'].map((n) => [n, (...a) => wait((id) => bus.postMessage({ k: 'session', id, name: n, args: a }))]));
  const storageCall = async (name, args) => plain(await local[name](...(args || [])));

  // ---- tabs
  const tabs = new Map(); // id -> {id,url,title,active,windowId}
  const tabEvents = { onActivated: event(), onRemoved: event(), onUpdated: event(), onZoomChange: event() };
  const nav = { onCompleted: event(), onCommitted: event(), onDOMContentLoaded: event(), onHistoryStateUpdated: event() };
  const headers = event();
  const alarm = event();
  const installed = event();
  const downloadsChanged = event();
  const hiding = event();
  const showing = event();
  // The dock is loaded before it is opened. Until then it is told its tab is not looked at, and idles.
  let resting = role === 'dock';
  const rest = (on) => {
    resting = on;
    for (const t of tabs.values()) if (t.active) tabEvents.onActivated.fire({ tabId: t.id, windowId: 1 });
  };
  const fire = (name, args) => {
    if (name === 'tab') {
      const [t] = args;
      const was = tabs.get(t.id);
      tabs.set(t.id, { windowId: 1, index: 0, mutedInfo: { muted: false }, ...was, ...t });
      if (t.active) for (const x of tabs.values()) if (x.id !== t.id) x.active = false;
      const ch = {};
      for (const k of ['url', 'title', 'status', 'mutedInfo']) if (t[k] !== undefined && JSON.stringify(was?.[k]) !== JSON.stringify(t[k])) ch[k] = t[k];
      if (t.active && !was?.active) tabEvents.onActivated.fire({ tabId: t.id, windowId: 1 });
      if (Object.keys(ch).length) tabEvents.onUpdated.fire(t.id, ch, tabs.get(t.id));
    } else if (name === 'tabGone') {
      frameGone(args[0], null);
      tabs.delete(args[0]);
      tabEvents.onRemoved.fire(args[0], { windowId: 1, isWindowClosing: false });
    } else if (name === 'frameGone') {
      if (main) frameGone(args[0], args[1]);
    } else if (nav[name]) nav[name].fire(args[0]);
    else if (name === 'headers') headers.fire(args[0]);
    else if (name === 'download') downloadsChanged.fire(args[0]);
    else if (name === 'panelHidden') {
      hiding.fire();
      if (role === 'dock') rest(true);
    } else if (name === 'panelShown') {
      if (role === 'dock') rest(false);
      showing.fire();
    }
  };

  const getUrl = (p) => `${ORIGIN}/${String(p || '').replace(/^\//, '')}`;
  const none = async () => {};
  const manifest = { name: 'RedDot - Trawl', version: window.REDDOT_VERSION || '0' };

  window.chrome = {
    runtime: {
      id: 'reddot-trawl',
      lastError: undefined,
      getURL: getUrl,
      getManifest: () => manifest,
      onMessage,
      onConnect,
      onInstalled: installed,
      onStartup: event(),
      reload: () => location.reload(),
      sendMessage: (msg) => {
        // A direct copy is a download like any other in Trawl. Picture and sound sent apart are the
        // exception: only RedDot knows how to put those together.
        if (role === 'dock' && msg?.op === 'fastpath' && !msg.candidate?.audioUrl) return copy(msg);
        return spread(plain(msg), selfSender());
      },
      getContexts: async () => (document.getElementById('sink') ? [{ contextType: 'OFFSCREEN_DOCUMENT' }] : []),
    },
    storage: { local, session: sess, onChanged },
    tabs: {
      TAB_ID_NONE: -1,
      ...tabEvents,
      get: async (id) => {
        const t = tabs.get(id);
        if (!t) throw new Error(`No tab with id: ${id}.`);
        return { ...t, active: !!t.active && !resting };
      },
      query: async (q = {}) => [...tabs.values()].filter((t) => (q.active == null || !!t.active === q.active) && !q.url),
      sendMessage: sendTab,
      create: (o) => native('tabCreate', o.url, o.active !== false),
      update: (id, o) => native('tabUpdate', id, o),
      reload: (id) => native('tabReload', id),
      getZoom: async () => 1,
    },
    windows: { get: async () => ({ id: 1, focused: true, state: 'normal' }), update: none, onFocusChanged: event() },
    webNavigation: nav,
    webRequest: { onHeadersReceived: headers },
    // An agent is put in every page by the app, so a page that has one only has to be asked.
    scripting: { executeScript: async ({ target }) => {
      const frames = target.frameIds || [0];
      const got = await Promise.all(frames.map((f) => native('wake', target.tabId, f)));
      if (!got.some(Boolean)) throw new Error('No page there');
      return got.map((result, i) => ({ frameId: frames[i], result: false }));
    } },
    // The worker names the page a file belongs to; the app sends it along (Referer, and CORS).
    declarativeNetRequest: (() => {
      const rules = new Map();
      return {
        getSessionRules: async () => [...rules.values()],
        updateSessionRules: async ({ addRules = [], removeRuleIds = [] }) => {
          removeRuleIds.forEach((id) => rules.delete(id));
          addRules.forEach((r) => rules.set(r.id, r));
          await native('rules', [...rules.values()]);
        },
      };
    })(),
    downloads: {
      onChanged: downloadsChanged,
      onDeterminingFilename: undefined,
      download: (o) => saveFile(o),
      show: (id) => native('show', id),
      search: async ({ id }) => [await native('downloadInfo', id)].filter(Boolean),
      cancel: (id) => native('downloadCancel', id),
      erase: async () => [],
      removeFile: (id) => native('downloadRemove', id),
    },
    offscreen: {
      createDocument: ({ url }) => new Promise((ok) => {
        if (document.getElementById('sink')) return ok();
        const f = document.createElement('iframe');
        f.id = 'sink';
        f.src = getUrl(url);
        f.onload = () => ok();
        document.body.append(f);
      }),
      closeDocument: async () => document.getElementById('sink')?.remove(),
    },
    alarms: { create: none, clear: none, onAlarm: alarm },
    action: { setBadgeText: none, setBadgeBackgroundColor: none, setTitle: none, onClicked: event() },
    extension: { inIncognitoContext: false },
    // Trawl's own: where the panel's window falls on the page behind it, and when the panel is put away.
    trawl: { pageShare: (r) => native('pageShare', r), onHide: (f) => hiding.addListener(f), onShow: (f) => showing.addListener(f), resting: () => resting, head: (h) => native('panelHead', h) },
    commands: { getAll: async () => [], onCommand: event() },
  };
  if (role === 'sink') {
    // As in a browser: the sink has chrome.runtime and nothing else.
    window.chrome = { runtime: window.chrome.runtime };
  }

  const copy = ({ candidate, title, duration, referrer, thumb, output, tabId }) =>
    native('copy', { url: candidate.url, kind: candidate.kind, title, duration, referrer, thumb, sound: !!output }, tabId).then(() => ({}));

  // A built file leaves the page in slices: the app has no way to read a blob: address.
  async function saveFile({ url, filename }) {
    if (!/^(blob|data):/.test(url)) return native('downloadUrl', url, filename);
    const blob = await (await fetch(url)).blob();
    const id = await native('fileOpen', filename, blob.size, blob.type);
    const STEP = 1 << 20;
    (async () => {
      try {
        for (let at = 0; at < blob.size; at += STEP) {
          const part = await blob.slice(at, at + STEP).arrayBuffer();
          if (/binary/.test(location.search)) await wait((n) => app.postMessage(withHead(n, id, part)));
          else await native('fileWrite', id, base64(new Uint8Array(part)));
        }
        await native('fileClose', id);
      } catch (e) {
        await native('fileFail', id, String(e?.message || e)).catch(() => {});
      }
    })();
    return id;
  }
  // [length of the head][the head as JSON][the bytes]
  function withHead(n, id, part) {
    const head = new TextEncoder().encode(JSON.stringify({ id: n, file: id }));
    const out = new Uint8Array(4 + head.length + part.byteLength);
    new DataView(out.buffer).setUint32(0, head.length);
    out.set(head, 4);
    out.set(new Uint8Array(part), 4 + head.length);
    return out.buffer;
  }
  function base64(u) {
    let s = '';
    for (let i = 0; i < u.length; i += 0x8000) s += String.fromCharCode(...u.subarray(i, i + 0x8000));
    return btoa(s);
  }

  // ---- the three pages among themselves
  bus.onmessage = ({ data: d }) => {
    if (d.k === 'msg') {
      const tell = (o) => d.id != null && bus.postMessage({ id: d.id, ...o });
      if (onMessage.size()) tell({ k: 'here' });
      hear(d.msg, d.sender, () => tell({ k: 'hold' })).then((r) => r.heard && tell({ k: 'said', value: r.value }));
    } else if (d.k === 'here') {
      const s = others.get(d.id);
      if (s) s.any = true;
    } else if (d.k === 'hold') others.get(d.id)?.hold(); // it is at work on the answer: however long that takes
    else if (d.k === 'said') {
      const s = others.get(d.id);
      if (!s) return;
      others.delete(d.id);
      s.hold();
      s.ok(d.value);
    } else if (d.k === 'changed') onChanged.fire(d.changes, d.area);
    else if (d.k === 'done') settle(d.id, d.ok, d.value);
    else if (d.k === 'event' && !main) fire(d.name, d.args);
    else if (main && d.k === 'call') native(d.name, ...d.args).then((v) => bus.postMessage({ k: 'done', id: d.id, ok: true, value: v }), (e) => bus.postMessage({ k: 'done', id: d.id, ok: false, value: e.message }));
    else if (main && d.k === 'tab') sendTab(d.tab, d.msg, d.opt).then((v) => bus.postMessage({ k: 'done', id: d.id, ok: true, value: v }), (e) => bus.postMessage({ k: 'done', id: d.id, ok: false, value: e.message }));
    else if (main && d.k === 'session') sess[d.name](...d.args).then((v) => bus.postMessage({ k: 'done', id: d.id, ok: true, value: v }));
    else if (main && d.k === 'hello') for (const t of tabs.values()) bus.postMessage({ k: 'event', name: 'tab', args: [t] });
  };

  if (role === 'dock') {
    addEventListener('message', ({ data }) => {
      if (data?.reddot === 'close') native('panelClose');
      else if (data?.reddot === 'ready') native('panelReady');
    });
  }
  if (main) {
    app.onmessage = ({ data }) => {
      const d = JSON.parse(data);
      if (d.k === 'done') settle(d.id, d.ok, d.value);
      else if (d.k === 'page') fromPage(d);
      else if (d.k === 'event') {
        fire(d.name, d.args);
        bus.postMessage(d);
      }
    };
    window.TRAWL_READY = () => {
      installed.fire({ reason: 'startup' });
      toApp({ k: 'ready' });
    };
  } else bus.postMessage({ k: 'hello' });
})();
