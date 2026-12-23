// NEW FILE (Trawl project, 2026-12-23). RedDot's agent for a web page in Trawl's browser, and the
// little of `chrome` it needs. Runs before the page's own scripts, in every frame.
//
// A phone's WebView has one world for everybody, so what is private is kept in this function: the
// way to the app is taken off the window before the page's scripts can see it.
import '../../extension/content/catch-page.js';
import '../../extension/content/media-page.js';
import { expect, shot, stage } from './stage.js';

const app = window.trawlRedDot;
try {
  delete window.trawlRedDot;
} catch {
  /* it stays, and answers only what a page may ask */
}

const event = () => {
  const set = new Set();
  return { addListener: (f) => set.add(f), removeListener: (f) => set.delete(f), fire: (...a) => [...set].map((f) => f(...a)) };
};
const onMessage = event();
const onChanged = event();
const waiting = new Map();
const ports = new Map();
let next = 1;
const post = (o) => app.postMessage(JSON.stringify(o));
const ask = (o) =>
  new Promise((ok, no) => {
    const id = `p${next++}`;
    waiting.set(id, { ok, no });
    post({ ...o, id });
  });
const storage = (name) => (...args) => ask({ k: 'storage', name, args });

export const chrome = {
  runtime: {
    id: 'reddot-trawl',
    getURL: (p) => `https://reddot.trawl.invalid/${p}`,
    onMessage,
    sendMessage: (msg) => ask({ k: 'msg', msg }),
    connect: ({ name }) => {
      const pid = `c${next++}`;
      const port = {
        name,
        onMessage: event(),
        onDisconnect: event(),
        postMessage: (m) => {
          if (!ports.has(pid)) throw new Error('Attempting to use a disconnected port object');
          post({ k: 'port', pid, m });
        },
        disconnect: () => ports.delete(pid) && post({ k: 'bye', pid }),
      };
      ports.set(pid, port);
      post({ k: 'connect', pid, name });
      return port;
    },
  },
  storage: { local: { get: storage('get'), set: storage('set'), remove: storage('remove') }, onChanged },
};

// What the panel asks for that RedDot has no word for.
const own = {
  'trawl-stage': (m) => stage(m),
  'trawl-expect': (m) => (expect(m.key), undefined),
  'trawl-shot': (m) => shot(m.video),
};

let agent = null;
const wake = () => (agent ||= import('../../extension/content/main.js'));

if (app) {
  app.onmessage = ({ data }) => {
    const m = JSON.parse(data);
    if (m.k === 'answer') {
      const w = waiting.get(m.id);
      waiting.delete(m.id);
      if (m.ok) w?.ok(m.value);
      else w?.no(new Error(m.value));
    } else if (m.k === 'msg') {
      wake().then(() => {
        let open = false;
        let said = false;
        const back = (value) => {
          if (!said) post({ k: 'answer', id: m.id, ok: true, value });
          said = true;
        };
        if (own[m.msg?.type]) return back(own[m.msg.type](m.msg));
        for (const r of onMessage.fire(m.msg, { id: chrome.runtime.id }, back)) if (r === true) open = true;
        if (!open) back(undefined);
      });
    } else if (m.k === 'port') ports.get(m.pid)?.onMessage.fire(m.m);
    else if (m.k === 'bye') {
      const p = ports.get(m.pid);
      if (ports.delete(m.pid)) p.onDisconnect.fire(p);
    } else if (m.k === 'changed') onChanged.fire(m.changes, m.area);
    else if (m.k === 'wake') wake();
  };
  post({ k: 'here', url: location.href });
}
