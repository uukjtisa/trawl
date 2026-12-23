// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Folders picked with the browser's folder picker (File System Access), kept
// across restarts in the extension's own IndexedDB:
//   save:   Settings > Saving > Save to (PC)
//   reddot: RedDot's own folder, for About > Update now (PC)
// A handle outlives a restart, its permission may not: callers check
// permission and fall back (Downloads > RedDot) when it is not granted.

const DB = 'reddot-fs';
let dbp = null;

function db() {
  dbp ||= new Promise((resolve, reject) => {
    const req = indexedDB.open(DB, 1);
    req.onupgradeneeded = () => req.result.createObjectStore('handles');
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
  return dbp;
}

function tx(mode, fn) {
  return db().then(
    (d) =>
      new Promise((resolve, reject) => {
        const t = d.transaction('handles', mode);
        const req = fn(t.objectStore('handles'));
        t.oncomplete = () => resolve(req?.result);
        t.onerror = () => reject(t.error);
        t.onabort = () => reject(t.error);
      }),
  );
}

export const getHandle = (name) => tx('readonly', (s) => s.get(name)).catch(() => null);
export const setHandle = (name, handle) => tx('readwrite', (s) => s.put(handle, name));
export const dropHandle = (name) => tx('readwrite', (s) => s.delete(name));

export const canPickFolders = () => typeof globalThis.showDirectoryPicker === 'function';

// 'granted' | 'prompt' | 'denied' | 'none'
export async function folderState(name, { ask = false } = {}) {
  const h = await getHandle(name);
  if (!h) return 'none';
  try {
    let p = await h.queryPermission({ mode: 'readwrite' });
    if (p !== 'granted' && ask) p = await h.requestPermission({ mode: 'readwrite' });
    return p;
  } catch {
    return 'denied';
  }
}

async function exists(dir, name) {
  try {
    await dir.getFileHandle(name);
    return true;
  } catch {
    return false;
  }
}

// Writes a blob into a folder under a name nothing else has yet ("name.mp4",
// then "name (1).mp4", ...), like the browser's own downloads. Returns the
// name used.
export async function writeInto(dir, fileName, blob) {
  const dot = fileName.lastIndexOf('.');
  const stem = dot > 0 ? fileName.slice(0, dot) : fileName;
  const ext = dot > 0 ? fileName.slice(dot) : '';
  let name = fileName;
  for (let i = 1; (await exists(dir, name)) && i < 1000; i++) name = `${stem} (${i})${ext}`;
  const fh = await dir.getFileHandle(name, { create: true });
  const w = await fh.createWritable();
  try {
    await w.write(blob);
    await w.close();
  } catch (e) {
    await w.abort().catch(() => {});
    throw e;
  }
  return name;
}
