// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// A recorder's pieces to the worker as binary, through a hidden frame of the
// extension's own (relay/relay.js). The port (chrome.runtime, JSON only)
// carried them as base64 text through the browser's main thread: a third
// more data, which choked a phone's browser. The port stays the way whenever
// this one can't be used: no relay frame (a page that removes it, a browser
// that won't let it reach the worker), no token yet, or the port itself down.
//
// The worker answers every batch once it is queued for storage. One not
// answered goes again by the port before anything that depends on it (Save,
// Stop, leaving the page, the end), and the port's order puts it first; one
// not answered within WAIT_MS gives the pipe up for this recorder. A batch
// stored twice is the same pieces written twice under the same keys, and one
// that comes after its recording was finished finds no recording to join.

const WAIT_MS = 2000;
const READY_MS = 4000;

// One relay frame per document, shared by its recorders.
let shared = null;

function channel() {
  if (shared) return shared;
  const ch = { port: null, ready: false, dead: false, pipes: new Map() };
  shared = ch;
  const give = (ok) => {
    if (ch.ready || ch.dead) return;
    if (ok) ch.ready = true;
    else ch.dead = true;
  };
  try {
    const host = document.createElement('reddot-relay');
    host.style.cssText = 'all:initial!important;position:fixed!important;left:0!important;top:0!important;width:0!important;height:0!important;overflow:hidden!important;opacity:0!important;pointer-events:none!important';
    const root = host.attachShadow({ mode: 'closed' });
    const frame = document.createElement('iframe');
    frame.style.cssText = 'width:0;height:0;border:0;visibility:hidden';
    frame.setAttribute('aria-hidden', 'true');
    frame.tabIndex = -1;
    const { port1, port2 } = new MessageChannel();
    ch.port = port1;
    port1.onmessage = ({ data }) => {
      if (data?.ready) give(true);
      else if (data?.dead) give(false);
      else if (data?.pid) ch.pipes.get(data.pid)?.answered(data);
    };
    frame.addEventListener('load', () => frame.contentWindow?.postMessage({ reddot: 'pipe' }, new URL(chrome.runtime.getURL('')).origin, [port2]), { once: true });
    frame.src = chrome.runtime.getURL('relay/relay.html');
    root.append(frame);
    (document.documentElement || document.body).append(host);
    setTimeout(() => give(false), READY_MS);
  } catch {
    give(false);
  }
  return ch;
}

// A piece's bytes in a buffer of their own: a view into a bigger buffer
// would carry the whole of it.
function own(it) {
  const d = it.data;
  const data = d instanceof ArrayBuffer ? d : d.byteOffset === 0 && d.byteLength === d.buffer.byteLength ? d.buffer : d.buffer.slice(d.byteOffset, d.byteOffset + d.byteLength);
  return { r: it.r, k: it.k, q: it.q, t: it.t, d: it.d, key: it.key, data };
}

export class Pipe {
  constructor() {
    this.pid = `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}`;
    this.token = null;
    this.seq = 0;
    this.unacked = new Map(); // seq -> { items, at }
    this.dead = false;
    this.ch = channel();
    this.ch.pipes.set(this.pid, this);
  }

  // The worker's token for this recorder (given again after it restarts):
  // a fresh chance for a pipe given up while the worker was away.
  open(token) {
    this.token = token;
    this.dead = false;
  }

  // Sends a batch; false: the port has to take it.
  send(session, items) {
    if (this.dead || this.ch.dead || !this.ch.ready || !this.token) return false;
    const seq = ++this.seq;
    try {
      this.ch.port.postMessage({ pid: this.pid, seq, session, token: this.token, items: items.map(own) });
    } catch {
      this.dead = true;
      return false;
    }
    this.unacked.set(seq, { items, at: Date.now() });
    return true;
  }

  answered({ ack }) {
    this.unacked.delete(ack);
  }

  // Batches the worker has not answered, in order, to go by the port: all of
  // them (before Save, Stop, leaving the page), or, when one waits past
  // WAIT_MS, all of them and the pipe is given up.
  takeBack(all = false) {
    if (!this.unacked.size) return [];
    if (!all) {
      const now = Date.now();
      if (![...this.unacked.values()].some((b) => now - b.at > WAIT_MS)) return [];
      this.dead = true;
    }
    const items = [...this.unacked.entries()].sort((a, b) => a[0] - b[0]).flatMap(([, b]) => b.items);
    this.unacked.clear();
    return items;
  }

  close() {
    this.unacked.clear();
    this.ch.pipes.delete(this.pid);
  }
}
