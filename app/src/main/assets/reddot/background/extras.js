// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The worker's round-B duties, kept out of service-worker.js:
//   - the hub page (open or focus it, from the dock, the icon's menu, options)
//   - shortcut keys: grab the video under the pointer, hover mode
//   - a daily job: unfinished recordings past their days, the update check
//   - Free up space, and what RedDot holds (Settings > Storage & history)
//   - "open by itself when a page plays a video" (a tiny watcher script)

import * as store from './store.js';
import { attached, broadcast, sessionValue } from './state.js';
import { sinkInTab } from './caps.js';
import { letKeptGo } from './jobs.js';
import { ENDED } from '../kit/processing.js';
import { getSettings, onSettings } from '../kit/settings.js';
import { checkUpdate } from './updates.js';
import { callMenus } from './calls.js';

const HUB = 'hub/hub.html';
const DAY = 24 * 60 * 60 * 1000;

// ---------------------------------------------------------------- hub

// hash: "now" | "now/app" | "unf" | "hist" | "set" | "set/g-about" ...
export async function openHub(hash = '') {
  const url = chrome.runtime.getURL(HUB) + (hash ? `#${hash}` : '');
  const [open] = await chrome.tabs.query({ url: `${chrome.runtime.getURL(HUB)}*` }).catch(() => []);
  if (open?.id != null) {
    await chrome.tabs.update(open.id, { active: true, url }).catch(() => {});
    if (open.windowId != null) await chrome.windows.update(open.windowId, { focused: true }).catch(() => {});
    return { ok: true, tabId: open.id };
  }
  const tab = await chrome.tabs.create({ url }).catch(() => null);
  return { ok: !!tab, tabId: tab?.id ?? null };
}

function menus() {
  if (!chrome.contextMenus?.create) return;
  chrome.contextMenus.removeAll(() => {
    chrome.contextMenus.create({ id: 'reddot-hub', title: 'Open RedDot hub', contexts: ['action'] }, () => void chrome.runtime.lastError);
    chrome.contextMenus.create({ id: 'reddot-hover', title: 'Hover mode on this page', contexts: ['action'] }, () => void chrome.runtime.lastError);
    // Shown when content/ctx.js finds an image under the pointer, an image
    // under a cover or a background included.
    chrome.contextMenus.create({ id: IMAGE_ITEM, title: 'Save original with RedDot', contexts: ['page', 'link', 'image', 'frame'], visible: false }, () => void chrome.runtime.lastError);
    callMenus();
  });
}

// ---------------------------------------------------------------- right-click on an image

const IMAGE_ITEM = 'reddot-image';

// The right button went down on a page (ctx.js): the item shows when an
// image is there. Said every time: the worker may have slept since the last.
export function imageMenu(found) {
  if (!chrome.contextMenus?.update) return;
  chrome.contextMenus.update(IMAGE_ITEM, { visible: !!found }, () => void chrome.runtime.lastError);
}

// Runs in the frame, in content/ctx.js's world: the image at the point where
// the right button went down, as a save (content/images.js).
async function saveAtPoint(url) {
  const at = globalThis.__reddotCtx?.at;
  if (!at) return null;
  const { imageAt, saveItem } = await import(url);
  const el = imageAt(at.x, at.y);
  return el ? saveItem(el) : null;
}

async function imageClicked(info, tab, deps) {
  if (tab?.id == null) return;
  const ran = await chrome.scripting
    .executeScript({ target: { tabId: tab.id, frameIds: [info.frameId ?? 0] }, func: saveAtPoint, args: [chrome.runtime.getURL('content/images.js')] })
    .catch(() => null);
  let item = ran?.[0]?.result || null;
  // No answer (a page opened before RedDot): the browser's own address of it.
  if (!item && info.srcUrl && info.mediaType === 'image') item = { kind: 'img', name: '', page: info.frameUrl || info.pageUrl || '', pageTitle: tab.title || '', w: 0, h: 0, tries: [info.srcUrl], data: null, type: '' };
  if (!item) return;
  await deps.startImages({ items: [item], multi: false, page: info.frameUrl || info.pageUrl || tab.url || '', pageTitle: tab.title || '', tabId: tab.id });
}

// ---------------------------------------------------------------- hover mode + grab

const HOVER = (tabId) => `hover:${tabId}`;

export async function hoverState(tabId) {
  return !!(await sessionValue(HOVER(tabId), false));
}

// Hover mode is per tab: on in one tab, off in the others.
export async function setHover(tabId, on, { inject, openDock }) {
  if (tabId == null) return { on: false };
  await chrome.storage.session.set({ [HOVER(tabId)]: !!on });
  if (on) {
    await inject(tabId);
    await openDock(tabId);
  }
  chrome.tabs.sendMessage(tabId, { type: 'hover-mode', on: !!on }).catch(() => {});
  broadcast({ type: 'hover-mode', tabId, on: !!on });
  return { on: !!on };
}

async function onCommand(command, tab, deps) {
  const tabId = tab?.id;
  if (tabId == null) return;
  if (command === 'hover-mode') {
    await setHover(tabId, !(await hoverState(tabId)), deps);
  } else if (command === 'grab') {
    await deps.inject(tabId);
    await deps.openDock(tabId);
    chrome.tabs.sendMessage(tabId, { type: 'grab' }).catch(() => {});
  }
}

// ---------------------------------------------------------------- daily job

// Unfinished recordings (and finished ones kept for a re-pass) older than
// Settings, Storage & history, "Delete unfinished recordings after".
export async function cleanup() {
  const set = await getSettings();
  const days = Number(set.store.keepDays);
  if (!(days > 0)) return 0;
  const cutoff = Date.now() - days * DAY;
  let n = 0;
  for (const s of await store.listSessions()) {
    if (attached.has(s.id) || s.state === 'recording') continue;
    if ((s.updated || 0) < cutoff) {
      await store.deleteSession(s.id);
      n += 1;
    }
  }
  if (n) broadcast({ type: 'sessions-changed' });
  return n;
}

// ---------------------------------------------------------------- space

// What RedDot holds: the store (recordings, and pieces left of none), files
// kept for Try again, and the room left. Recordings not running now are the
// unfinished ones (with those kept for a re-pass); their size is the count
// kept as they were stored (none for ones from before v1.4.1).
export async function spaceNow() {
  const est = await navigator.storage?.estimate?.().catch(() => null);
  const left = await store.leftovers().catch(() => ({ bytes: 0, recordings: 0 }));
  const rows = Object.values(await sessionValue('jobs', {}));
  const unf = (await store.listSessions()).filter((s) => !attached.has(s.id) && s.method !== 'call');
  return {
    usage: est?.usage ?? null,
    room: est && Number.isFinite(est.quota) ? Math.max(0, est.quota - (est.usage || 0)) : null,
    leftovers: left.bytes,
    kept: rows.reduce((n, j) => n + (j.held ? j.heldBytes || 0 : 0), 0),
    unfinished: unf.length,
    unfinishedBytes: unf.reduce((n, s) => n + (s.bytes || 0), 0),
    private: !!chrome.extension?.inIncognitoContext,
  };
}

// Free up space (Settings, the hub's Recordings tab, the dock's low-room
// note): everything RedDot holds that is no recording one can see. The files
// kept for Try again; pieces whose recording is gone; the save engine's
// memory, by closing it, when nothing in it is in use; and, with no recording
// left at all, the store made anew so the browser gives its room back at
// once. Never a recording (his call, 2026-12-20): Clear unfinished does that.
export async function freeSpace() {
  const before = await spaceNow();
  let memory = await letKeptGo().catch(() => 0);
  const left = await store.leftovers({ remove: true }).catch(() => ({ bytes: 0, recordings: 0 }));
  const tidy = await chrome.runtime.sendMessage({ to: 'sink', op: 'tidy' }).catch(() => null);
  memory += tidy?.freed || 0;
  const running = () => sessionValue('jobs', {}).then((jobs) => Object.values(jobs).some((j) => !ENDED.has(j.phase) && j.phase !== 'waiting'));
  let closed = false;
  if (tidy && !tidy.busy && !sinkInTab() && !(await running())) closed = await chrome.offscreen?.closeDocument().then(() => true, () => false);
  const fresh = !attached.size && !(await running()) ? await store.startFresh().catch(() => false) : false;
  const after = await spaceNow();
  const stored = Math.max(left.bytes, before.usage != null && after.usage != null ? before.usage - after.usage : 0, 0);
  return { ...after, freed: memory + stored, leftoversGone: left.recordings, closed, fresh };
}

async function daily() {
  await cleanup().catch((e) => console.warn('[RedDot] cleanup', e));
  const set = await getSettings();
  if (set.upd.auto) await checkUpdate().catch(() => {});
}

// ---------------------------------------------------------------- auto-open

const WATCH = 'reddot-watch';

async function syncWatcher(set) {
  if (!chrome.scripting?.registerContentScripts) return;
  const have = await chrome.scripting.getRegisteredContentScripts({ ids: [WATCH] }).catch(() => []);
  const want = !!set.dock.autoOpen;
  if (want && !have.length) {
    await chrome.scripting
      .registerContentScripts([{ id: WATCH, js: ['content/watch.js'], matches: ['http://*/*', 'https://*/*'], runAt: 'document_idle', allFrames: false }])
      .catch((e) => console.warn('[RedDot] watcher', e));
  } else if (!want && have.length) {
    await chrome.scripting.unregisterContentScripts({ ids: [WATCH] }).catch(() => {});
  }
}

// A page the watcher saw play a video: open the dock there, once per page.
export async function autoOpen(tabId, url, { inject, openDock }) {
  if (tabId == null) return { ok: false };
  const key = `auto:${tabId}`;
  if ((await sessionValue(key)) === url) return { ok: false };
  await chrome.storage.session.set({ [key]: url });
  if (!(await inject(tabId))) return { ok: false };
  await openDock(tabId);
  return { ok: true };
}

// ---------------------------------------------------------------- wiring

// "Save original with RedDot" pressed, as the menu would (the e2e suite:
// nothing can press the browser's own menu from there).
let extrasDeps = null;
export const pressImageItem = (info, tab) => imageClicked(info, tab, extrasDeps);

export function installExtras(deps) {
  extrasDeps = deps;
  chrome.runtime.onInstalled.addListener(() => {
    menus();
    chrome.alarms?.create('reddot-daily', { periodInMinutes: 24 * 60, delayInMinutes: 1 });
  });
  chrome.runtime.onStartup?.addListener(() => {
    menus();
    chrome.alarms?.create('reddot-daily', { periodInMinutes: 24 * 60, delayInMinutes: 1 });
  });
  chrome.alarms?.onAlarm.addListener((a) => {
    if (a.name === 'reddot-daily') daily();
  });
  chrome.contextMenus?.onClicked?.addListener(async (info, tab) => {
    if (info.menuItemId === 'reddot-hub') openHub();
    if (info.menuItemId === 'reddot-hover' && tab?.id != null) setHover(tab.id, !(await hoverState(tab.id)), deps);
    if (info.menuItemId === IMAGE_ITEM) imageClicked(info, tab, deps);
  });
  chrome.commands?.onCommand?.addListener((command, tab) => onCommand(command, tab, deps));
  chrome.tabs.onRemoved.addListener((tabId) => chrome.storage.session.remove([HOVER(tabId), `auto:${tabId}`]).catch(() => {}));
  getSettings().then(syncWatcher);
  onSettings(syncWatcher);
}
