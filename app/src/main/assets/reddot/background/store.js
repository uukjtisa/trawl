// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Recording storage: IndexedDB in the extension's own origin.
//
// The recording lives here, never in the page, so an ad redirect, a replaced
// tab or a closed tab loses nothing that already arrived. The service worker
// writes; the sink (offscreen document) reads to build the MP4. Both are
// top-level extension contexts and see the same database.
//
// sessions: { id, created, updated, state, key, title, out, video, audio,
//             runs, stalls, savedRecorded }
// chunks:   key [session, run, kind ('v'|'a'), seq of its first piece] -> a
//           pack of pieces { pack: 1, q, t, d, key, at, data } (see putChunks)
//           or, written before v1.3.0, one piece { t, d, key, data }.

const DB = 'reddot';
const VERSION = 1;
let dbPromise = null;

// A profile's storage can fail, or never answer at all (seen after an
// extension reload). Neither may stick: the next ask tries again, and an
// answer that comes late is used from then on.
const OPEN_MS = 6000;

export function openDb() {
  if (!dbPromise) {
    let mine = null;
    const forget = () => {
      if (dbPromise === mine) dbPromise = null;
    };
    mine = dbPromise = new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error('The recording storage did not answer.')), OPEN_MS);
      const req = indexedDB.open(DB, VERSION);
      req.onupgradeneeded = () => {
        const db = req.result;
        if (!db.objectStoreNames.contains('sessions')) db.createObjectStore('sessions', { keyPath: 'id' });
        if (!db.objectStoreNames.contains('chunks')) db.createObjectStore('chunks');
      };
      req.onsuccess = () => {
        clearTimeout(timer);
        req.result.onclose = forget; // the browser closed it under us
        // Free up space makes the store anew (startFresh): every other
        // context's connection steps aside for it, and opens the new one.
        req.result.onversionchange = () => {
          req.result.close();
          forget();
        };
        resolve(req.result);
        if (!dbPromise) mine = dbPromise = Promise.resolve(req.result);
      };
      req.onerror = () => {
        clearTimeout(timer);
        reject(req.error);
      };
    });
    mine.catch(forget);
  }
  return dbPromise;
}

function done(tx) {
  return new Promise((resolve, reject) => {
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
    tx.onabort = () => reject(tx.error || new Error('transaction aborted'));
  });
}

function request(req) {
  return new Promise((resolve, reject) => {
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

export async function getSession(id) {
  const db = await openDb();
  return request(db.transaction('sessions').objectStore('sessions').get(id));
}

export async function listSessions() {
  const db = await openDb();
  return request(db.transaction('sessions').objectStore('sessions').getAll());
}

export async function putSession(session) {
  const db = await openDb();
  const tx = db.transaction('sessions', 'readwrite');
  tx.objectStore('sessions').put({ ...session, updated: Date.now() });
  await done(tx);
}

export async function patchSession(id, patch) {
  const db = await openDb();
  const tx = db.transaction('sessions', 'readwrite');
  const store = tx.objectStore('sessions');
  const current = await request(store.get(id));
  if (current) store.put({ ...current, ...patch, updated: Date.now() });
  await done(tx);
  return current ? { ...current, ...patch } : null;
}

// Pieces go in packs: every piece of one run and kind in a batch, up to
// PACK_MAX bytes, as one row. One row per piece (a frame is a few KB) made a
// caught film tens of thousands of rows a minute, and the browser's storage
// spent itself sorting them: everything else waited behind it for seconds at
// a time (Record gave up, Stop, Save and Discard hung; deleting 160 MB took
// over a minute). A large pack is kept by the browser as a file of its own.
// A pack's pieces are its seq order; `at` is where each one's bytes begin.
const PACK_MAX = 1024 * 1024;

const bytesOf = (d) => (ArrayBuffer.isView(d) ? new Uint8Array(d.buffer, d.byteOffset, d.byteLength) : new Uint8Array(d));

export function packsOf(items) {
  const packs = [];
  let cur = null;
  for (const it of items) {
    const b = bytesOf(it.data);
    if (!cur || cur.r !== it.r || cur.k !== it.k || (cur.size && cur.size + b.byteLength > PACK_MAX)) {
      cur = { r: it.r, k: it.k, q0: it.q, size: 0, list: [] };
      packs.push(cur);
    }
    cur.list.push({ it, b });
    cur.size += b.byteLength;
  }
  return packs.map(({ r, k, q0, size, list }) => {
    const n = list.length;
    const pack = { pack: 1, q: new Float64Array(n), t: new Float64Array(n), d: new Float64Array(n), key: new Uint8Array(n), at: new Uint32Array(n + 1), data: new ArrayBuffer(size) };
    const all = new Uint8Array(pack.data);
    let at = 0;
    list.forEach(({ it, b }, i) => {
      pack.q[i] = it.q;
      pack.t[i] = it.t;
      pack.d[i] = it.d || 0;
      pack.key[i] = it.key ? 1 : 0;
      pack.at[i] = at;
      all.set(b, at);
      at += b.byteLength;
    });
    pack.at[n] = at;
    return { key: [r, k, q0], pack };
  });
}

// The pieces in a stored row, in order.
export function* unpack(seq, v) {
  if (!v?.pack) {
    yield { seq, ...v };
    return;
  }
  for (let i = 0; i < v.t.length; i++) yield { seq: v.q[i], t: v.t[i], d: v.d[i], key: v.key[i] === 1, data: v.data.slice(v.at[i], v.at[i + 1]) };
}

const alive = async (db, session) => (await request(db.transaction('sessions').objectStore('sessions').getKey(session))) !== undefined;

// Returns false when the session is gone (saved-and-finished or discarded):
// nothing is written then. Its check is a read of its own, so writing never
// holds up the list of recordings. A delete that comes between the check and
// the write is caught by the second check, which takes the pieces back out.
export async function putChunks(session, items) {
  if (!items.length) return true;
  const db = await openDb();
  if (!(await alive(db, session))) return false;
  const tx = db.transaction('chunks', 'readwrite');
  const store = tx.objectStore('chunks');
  let bytes = 0;
  for (const { key, pack } of packsOf(items)) {
    store.put(pack, [session, ...key]);
    bytes += pack.data.byteLength;
  }
  await done(tx);
  if (await alive(db, session)) {
    await countBytes(db, session, bytes);
    return true;
  }
  const gone = db.transaction('chunks', 'readwrite');
  gone.objectStore('chunks').delete(IDBKeyRange.bound([session], [session, []]));
  await done(gone);
  return false;
}

// How much a recording holds (session.bytes), counted as it is stored: a
// private window plans its saves by it (kit/room.js). Written now and then,
// not with every batch, so the list of recordings is rarely held up by it; a
// piece stored again (a part asked for again) counts twice, so it is never
// less than the truth.
const counted = new Map(); // session -> { bytes not yet written, since }
const COUNT_BYTES = 4 * 1024 * 1024;
const COUNT_MS = 5000;

async function countBytes(db, session, bytes, now = false) {
  const c = counted.get(session) || { bytes: 0, since: Date.now() };
  c.bytes += bytes;
  counted.set(session, c);
  if (!now && c.bytes < COUNT_BYTES && Date.now() - c.since < COUNT_MS) return;
  counted.delete(session);
  if (!c.bytes) return;
  const tx = db.transaction('sessions', 'readwrite');
  const store = tx.objectStore('sessions');
  const current = await request(store.get(session));
  if (current) store.put({ ...current, bytes: (current.bytes || 0) + c.bytes });
  await done(tx);
}

// What is counted and not yet written, written now: a save is about to
// plan by it (only this context's count: the worker's, for page recordings).
export async function flushBytes(session) {
  if (!counted.has(session)) return;
  await countBytes(await openDb(), session, 0, true);
}

// Pieces of one run and kind, in sequence order, read a few rows at a time
// so a long run never loads at once: packs are large, so a page starts small
// and grows while its rows are (pieces stored one by one before v1.3.0).
const PAGE_BYTES = 8 * 1024 * 1024;

export async function* readChunks(session, run, kind, page = 240) {
  const db = await openDb();
  let lower = [session, run, kind, 0];
  let open = false;
  const upper = [session, run, kind, Infinity];
  let rows = Math.min(4, page);
  for (;;) {
    const range = IDBKeyRange.bound(lower, upper, open, false);
    const tx = db.transaction('chunks');
    const store = tx.objectStore('chunks');
    const [values, keys] = await Promise.all([
      request(store.getAll(range, rows)),
      request(store.getAllKeys(range, rows)),
    ]);
    let bytes = 0;
    for (let i = 0; i < values.length; i++) {
      bytes += values[i]?.data?.byteLength || 0;
      yield* unpack(keys[i][3], values[i]);
    }
    if (values.length < rows) return;
    lower = keys[keys.length - 1];
    open = true;
    rows = bytes > PAGE_BYTES ? Math.max(1, rows >> 1) : Math.min(page, rows * 2);
  }
}

export async function deleteSession(id) {
  const db = await openDb();
  const tx = db.transaction(['sessions', 'chunks'], 'readwrite');
  tx.objectStore('sessions').delete(id);
  tx.objectStore('chunks').delete(IDBKeyRange.bound([id], [id, []]));
  await done(tx);
}

// ---------------------------------------------------------------- free up space

// Pieces whose recording is gone (a crash between two writes, an older
// version): found by skipping from one recording's pieces to the next, in
// one transaction with the list of recordings, so a recording that is just
// starting is never taken for one. remove: they are deleted too. Returns
// { bytes, recordings } of what was found.
export async function leftovers({ remove = false } = {}) {
  const db = await openDb();
  const tx = db.transaction(['sessions', 'chunks'], remove ? 'readwrite' : 'readonly');
  const chunks = tx.objectStore('chunks');
  const known = new Set(await request(tx.objectStore('sessions').getAllKeys()));
  const lost = [];
  await new Promise((resolve, reject) => {
    const req = chunks.openKeyCursor();
    req.onsuccess = () => {
      const c = req.result;
      if (!c) return resolve();
      const id = c.key[0];
      if (!known.has(id)) lost.push(id);
      c.continue([id, []]);
    };
    req.onerror = () => reject(req.error);
  });
  let bytes = 0;
  for (const id of lost) {
    const range = IDBKeyRange.bound([id], [id, []]);
    await new Promise((resolve, reject) => {
      const req = chunks.openCursor(range);
      req.onsuccess = () => {
        const c = req.result;
        if (!c) return resolve();
        bytes += c.value?.data?.byteLength || 0;
        c.continue();
      };
      req.onerror = () => reject(req.error);
    });
    if (remove) chunks.delete(range);
  }
  await done(tx);
  return { bytes, recordings: lost.length };
}

// With nothing left in it, the store is made anew: the browser then gives
// back at once the room deleted recordings took, which it may otherwise keep
// a while. Only when it holds no recording at all; false when it does, or
// another context would not let go.
export async function startFresh() {
  const db = await openDb();
  const tx = db.transaction(['sessions', 'chunks'], 'readonly');
  const [ns, nc] = await Promise.all([request(tx.objectStore('sessions').count()), request(tx.objectStore('chunks').count())]);
  if (ns || nc) return false;
  // Closed and deleted in one go: nothing can open it in between.
  db.close();
  dbPromise = null;
  counted.clear();
  return new Promise((resolve) => {
    const req = indexedDB.deleteDatabase(DB);
    const timer = setTimeout(() => resolve(false), OPEN_MS);
    req.onsuccess = () => {
      clearTimeout(timer);
      resolve(true);
    };
    req.onerror = () => {
      clearTimeout(timer);
      resolve(false);
    };
  });
}
