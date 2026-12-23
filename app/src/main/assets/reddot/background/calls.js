// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Live calls: noticing one, starting and ending its recording, and the
// toolbar icon's REC. The recording itself happens in the sink (sink/call.js),
// which says how it goes a few times a second; nothing here has to remember.
//
// A tab is captured once, so while a call records, that capture is also what
// keeps its tab drawing: the small keep-alive one (tabs.js) steps aside.
//
// Computers only. Phone browsers have no tab capture.

import { caps } from './caps.js';
import * as store from './store.js';
import { attached, broadcast, callTabs, ensureSink, filmedTabs, sessionValue } from './state.js';
import { getSettings, onSettings } from '../kit/settings.js';
import { MENU_PAGES, callAddress, callNames, callTitle, knownSite } from '../kit/call-sites.js';
import { siteOf } from '../kit/names.js';
import { noteLinks } from '../kit/links.js';
import { tokens } from '../kit/tokens.js';
import { ensureKeepAlive, handMuteEnded, keepState, makeRoom } from './tabs.js';
import { setJob, startSave } from './jobs.js';

const SEEN = (tabId) => `call:${tabId}`; // a call noticed in this tab
const WAIT = (tabId) => `callwait:${tabId}`; // Record call pressed; the browser still wants a click
const WAIT_MS = 120000;
const HIDE_MS = 250; // the dock is gone from the picture by then
const SAY_MS = 2000; // "Keep RedDot out of the video": the dock says where it goes first
const STALE_MS = 10000;
const SCRIPTS = ['reddot-call-page', 'reddot-call-watch'];
const SHORT = 0.5; // seconds: less than this is nothing to save

export const canCall = () => caps.tabCapture && caps.offscreen && !caps.mobile;

const live = new Map(); // sessionId -> the sink's last word
const dropped = new Set(); // discarded while it recorded: nothing is saved
const views = new Map(); // tabId -> the page's last word on its pictures (content/feeds.js)
const parts = new Map(); // a call's sessionId -> Map(picture key -> its own file's sessionId)
let deps = null; // { openDock }

const toSink = (msg) => chrome.runtime.sendMessage({ to: 'sink', ...msg }).catch((e) => ({ ok: false, error: String(e?.message || e) }));
const act = (sessionId, what, on) => toSink({ op: 'call-act', act: what, sessionId, on });
const liveIn = (tabId) => [...live.values()].find((c) => c.tabId === tabId) || null;
// What the sink is recording right now; null when there is no sink.
const sinkCalls = async () => {
  const open = await chrome.runtime.getContexts({ contextTypes: ['OFFSCREEN_DOCUMENT'] }).catch(() => []);
  const list = open.length ? await toSink({ op: 'call-list' }) : null;
  return Array.isArray(list) ? list : null;
};
const pause = (ms) => new Promise((r) => setTimeout(r, ms));

// ---------------------------------------------------------------- noticing

async function noticed(tabId, how) {
  if (!canCall() || tabId == null) return;
  const before = await sessionValue(SEEN(tabId));
  const seen = { at: Date.now(), ...before, by: how };
  await chrome.storage.session.set({ [SEEN(tabId)]: seen });
  broadcast({ type: 'call', tabId });
  if (before?.shown || how === 'asked' || !(await getSettings()).call.notice) return;
  await chrome.storage.session.set({ [SEEN(tabId)]: { ...seen, shown: true } });
  await deps.openDock(tabId, { pill: true });
}

async function gone(tabId) {
  if (!(await sessionValue(SEEN(tabId)))) return;
  await chrome.storage.session.remove(SEEN(tabId));
  broadcast({ type: 'call', tabId });
}

// From call-watch.js, in whichever frame holds the call.
export async function callSeen({ on, sending }, sender) {
  const tab = sender.tab;
  if (!tab) return;
  if (on && (sending || knownSite(tab.url) || knownSite(sender.url))) {
    await offerIn(tab);
    await noticed(tab.id, 'rtc');
  } else if (!on && (await sessionValue(SEEN(tab.id)))?.by === 'rtc') await gone(tab.id);
}

// ---------------------------------------------------------------- for the dock

export async function callInfo(tabId) {
  if (!canCall()) return { off: true };
  const tab = await chrome.tabs.get(tabId).catch(() => null);
  const win = tab ? await chrome.windows.get(tab.windowId).catch(() => null) : null;
  let wait = await sessionValue(WAIT(tabId));
  if (wait && Date.now() - wait.at >= WAIT_MS) {
    await unwait(tabId);
    wait = null;
  }
  const rec = liveIn(tabId);
  return {
    seen: await sessionValue(SEEN(tabId)),
    live: rec,
    session: rec ? await facts(rec.sessionId) : null,
    waiting: !!wait,
    waitLeft: wait ? WAIT_MS - (Date.now() - wait.at) : 0,
    popup: win?.type === 'popup', // no toolbar, so no icon to click
    // Where the click is: the toolbar, or the puzzle piece when RedDot isn't pinned.
    pinned: (await chrome.action.getUserSettings?.().catch(() => null))?.isOnToolbar !== false,
    key: (await chrome.commands?.getAll?.().catch(() => []))?.find((c) => c.name === '_execute_action')?.shortcut || '',
    views: views.get(tabId) || null,
    title: callTitle(tab?.title, tab?.url),
    page: tab?.title || '',
    site: siteOf(tab?.url || ''),
    mic: await micState(),
  };
}
const facts = async (id) => {
  const s = await store.getSession(id).catch(() => null);
  return s ? { id, name: s.name, typed: !!s.typed, unnamed: !!s.unnamed, seen: s.seen, thumb: s.thumb || '' } : null;
};

export const micState = () =>
  navigator.permissions.query({ name: 'microphone' }).then(
    (p) => p.state,
    () => 'prompt',
  );

// The browser asks about the microphone only from a page of the extension's
// own that can be seen: a small window, once.
export async function micAsk() {
  const url = chrome.runtime.getURL('hub/mic.html');
  const [open] = await chrome.tabs.query({ url }).catch(() => []);
  if (open) await chrome.windows.update(open.windowId, { focused: true }).catch(() => {});
  else await chrome.windows.create({ url, type: 'popup', width: 460, height: 330 }).catch(() => chrome.tabs.create({ url }));
  return { ok: true };
}

// ---------------------------------------------------------------- starting

function newSession({ tabId, app = false, names, typed = false, url = '', page = '', seen }) {
  const site = siteOf(url);
  return {
    id: crypto.randomUUID(),
    created: Date.now(),
    state: 'recording',
    method: 'call',
    app,
    key: { host: site, url, path: '', duration: null },
    title: names.name,
    name: names.name,
    file: names.file,
    unnamed: names.unnamed,
    typed,
    page,
    seen,
    link: url,
    pageUrl: url,
    links: noteLinks(null, { page: url, start: url }),
    thumb: null,
    tabId,
    out: null,
    video: null,
    audio: null,
    runs: [],
    stalls: [],
    fp: {},
    savedRecorded: 0,
  };
}

// The tab's own size in real pixels. Asked for any other shape, Chrome fits
// the page into it with black bars.
async function sizeOf(tab) {
  const r = await chrome.scripting
    .executeScript({ target: { tabId: tab.id }, func: () => [innerWidth * devicePixelRatio, innerHeight * devicePixelRatio] })
    .catch(() => null);
  const [w, h] = r?.[0]?.result || [tab.width, tab.height];
  return w > 0 && h > 0 ? { w, h } : null;
}

// Record call. Chrome hands a tab's picture over only after RedDot was called
// up on that very page (its icon or a menu item of its own). When it wasn't,
// the request waits, and that click starts it.
const starting = new Set();
export async function startCall(opts) {
  const { tabId } = opts;
  if (!canCall()) return { error: 'This browser can’t record a tab.' };
  const set = await getSettings();
  if (!set.call.agreed) return { error: 'agree' };
  if (liveIn(tabId) || starting.has(tabId)) return { ok: true };
  starting.add(tabId);
  try {
    return await begin(opts, set);
  } finally {
    starting.delete(tabId);
  }
}

async function begin({ tabId, typed = '', size = '', mic = false, seen = Date.now() }, set) {
  const tab = await chrome.tabs.get(tabId);
  await ensureSink();
  await makeRoom(tabId);
  let streamId = null;
  for (let tries = 0; !streamId; tries++) {
    try {
      streamId = await chrome.tabCapture.getMediaStreamId({ targetTabId: tabId });
    } catch (e) {
      const why = String(e?.message || e);
      if (/active stream/i.test(why) && tries < 8) {
        await pause(150); // our own capture, on its way out
        continue;
      }
      if (filmedTabs().has(tabId)) ensureKeepAlive(tabId);
      if (/active stream/i.test(why)) return { error: 'Something else is already recording this tab.' };
      if (!/invoked/i.test(why)) return { error: why };
      await chrome.storage.session.set({ [WAIT(tabId)]: { tabId, typed, size, mic, seen, at: Date.now() } });
      goBadge(tabId, true);
      broadcast({ type: 'call', tabId });
      return { needClick: true };
    }
  }
  await unwait(tabId);
  const names = callNames(set.save, { typed, title: callTitle(tab.title, tab.url), site: siteOf(tab.url), at: seen, page: tab.title });
  const session = newSession({ tabId, names, typed: !!typed, url: tab.url, page: tab.title, seen });
  await store.putSession(session);
  const got = await toSink({ op: 'call-open', session, tabId, streamId, tab: await sizeOf(tab), size: size || set.call.size, mic, heard: !tab.mutedInfo?.muted });
  if (!got?.ok) {
    await store.deleteSession(session.id);
    if (filmedTabs().has(tabId)) ensureKeepAlive(tabId);
    return { error: got?.code === 'NotAllowedError' ? 'mic' : got?.error || 'The browser refused to share this tab.' };
  }
  // The dock shrinks to the pill, which is in the video: it never just
  // vanishes. "Keep RedDot out of the video" hides it instead, after saying
  // where it went, but not in a window with no toolbar (Messenger's call
  // window), which has no icon to bring it back.
  const bare = (await chrome.windows.get(tab.windowId).catch(() => null))?.type === 'popup';
  const hide = set.call.hide && !bare;
  if (hide) {
    broadcast({ type: 'call-hiding', tabId });
    await pause(SAY_MS);
  }
  await chrome.tabs.sendMessage(tabId, { type: 'hide-dock', pill: !hide }, { frameId: 0 }).catch(() => {});
  await pause(HIDE_MS);
  // Focus picked before Record: the file starts on it.
  const v = views.get(tabId);
  if (v?.main) await act(session.id, 'view', { main: v.main, files: {} });
  await act(session.id, 'go');
  callOf.set(tabId, session.id);
  feedsOf(tabId, { cmd: 'live', on: true });
  broadcast({ type: 'sessions-changed' });
  return { ok: true, sessionId: session.id };
}

// The click the browser wanted. True when it started a waiting recording.
// Whether a Record call is waiting for this tab's click (read alongside the
// sound's, so the click costs one wait, not two: service-worker.js clickIcon).
export const callWaiting = async (tabId) => !!(await sessionValue(WAIT(tabId)));

export async function callClick(tabId) {
  const wait = await sessionValue(WAIT(tabId));
  if (!wait) return false;
  await unwait(tabId);
  if (Date.now() - wait.at > WAIT_MS) return false;
  const r = await startCall(wait);
  if (!r.ok) {
    await deps.openDock(tabId);
    broadcast({ type: 'call', tabId, error: r.error || '' });
  }
  return true; // either way the click was for this, not for the dock
}

// The click the browser wanted is no longer waited for.
async function unwait(tabId) {
  await chrome.storage.session.remove(WAIT(tabId)).catch(() => {});
  goBadge(tabId, false);
}

// The icon says GO in the tab that waits for its click (null: back to what
// every tab shows).
function goBadge(tabId, on) {
  try {
    chrome.action.setBadgeText({ tabId, text: on ? 'GO' : null }).catch(() => {});
    if (on && !live.size) chrome.action.setBadgeBackgroundColor({ color: tokens.color.stall }).catch(() => {});
  } catch {
    /* a tab that is gone */
  }
}

// Cancel, in the dock's step box.
export async function cancelCall(tabId) {
  await unwait(tabId);
  broadcast({ type: 'call', tabId });
  return { ok: true };
}

// ---------------------------------------------------------------- focus, and pictures with files of their own

const callOf = new Map(); // tabId -> the sessionId of the call recording there
const steering = new Map(); // a call's sessionId -> { busy, again }
const orphans = new Map(); // a call's sessionId -> Map(n -> part sessionId), found again after the worker restarted
const feedsOf = (tabId, msg) => chrome.tabs.sendMessage(tabId, { type: 'feeds', ...msg }, { frameId: 0 }).catch(() => ({ ok: false }));

// The dock's Picture row: whole call, Focus (picked on the page), a picture's
// own file, and taking one away. After a pick the dock comes back as it was,
// except while it records: then it stays the pill, or hides.
export async function callFeeds({ tabId, cmd, purpose = 'focus', key = null }) {
  let after = 'restore';
  if (cmd === 'pick' && liveIn(tabId)) {
    const tab = await chrome.tabs.get(tabId).catch(() => null);
    const bare = tab ? (await chrome.windows.get(tab.windowId).catch(() => null))?.type === 'popup' : false;
    after = (await getSettings()).call.hide && !bare ? 'hide' : 'pill';
  }
  return feedsOf(tabId, { cmd, purpose, key, after });
}

// From content/feeds.js, whenever where the pictures are (or which ones are
// wanted) changes.
export async function callViews(msg, sender) {
  const tabId = sender.tab?.id;
  if (tabId == null || (sender.frameId ?? 0) !== 0) return;
  const v = { mode: msg.mode, follow: !!msg.follow, auto: !!msg.auto, fell: !!msg.fell, picking: msg.picking || null, main: msg.main || null, files: msg.files || {}, list: msg.list || [] };
  const was = views.get(tabId);
  views.set(tabId, v);
  const sig = (x) => x && JSON.stringify([x.mode, x.follow, x.auto, x.fell, x.picking, x.list]);
  if (sig(was) !== sig(v)) broadcast({ type: 'call-views', tabId, views: v });
  const id = callOf.get(tabId);
  if (id) steer(id, tabId);
}

// One at a time per call; a word that comes in meanwhile is acted on after.
async function steer(id, tabId) {
  const s = steering.get(id) || { busy: false, again: false };
  steering.set(id, s);
  if (s.busy) {
    s.again = true;
    return;
  }
  s.busy = true;
  try {
    do {
      s.again = false;
      await steerNow(id, tabId);
    } while (s.again);
  } catch (e) {
    console.warn('[RedDot] call pictures', e);
  } finally {
    s.busy = false;
  }
}

async function steerNow(id, tabId) {
  const v = views.get(tabId);
  if (!v || callOf.get(tabId) !== id) return;
  const mine = parts.get(id) || new Map();
  parts.set(id, mine);
  const lost = orphans.get(id);
  for (const f of v.list) {
    if (mine.has(f.key)) continue;
    if (lost?.has(f.n)) {
      mine.set(f.key, lost.get(f.n));
      lost.delete(f.n);
      continue;
    }
    mine.set(f.key, await addPart(id, tabId, f, v.files[f.key] || null)); // null: it couldn't start, and isn't tried again
  }
  for (const partId of lost?.values() || []) await act(id, 'out-drop', partId);
  orphans.delete(id);
  for (const [key, partId] of mine) {
    if (v.list.some((f) => f.key === key)) continue;
    mine.delete(key);
    if (partId) await act(id, 'out-drop', partId);
  }
  const files = {};
  for (const [key, partId] of mine) if (partId) files[partId] = v.files[key] ?? null;
  await act(id, 'view', { main: v.main, files });
}

// A picture's own file: a session of its own, cut from the call's capture,
// with the call's sound. Named after the call, plus "Person n".
async function addPart(id, tabId, f, place) {
  const m = await store.getSession(id);
  if (!m) return null;
  const session = {
    ...newSession({ tabId: null, names: { name: `${m.name} · Person ${f.n}`, file: `${m.file} - Person ${f.n}`, unnamed: false }, url: m.pageUrl, page: m.page, seen: Date.now() }),
    of: id,
    part: f.n,
  };
  await store.putSession(session);
  const r = await act(id, 'out-add', { session, place });
  if (r?.ok) return session.id;
  await store.deleteSession(session.id);
  broadcast({ type: 'call-note', tabId, text: r?.error || 'That picture couldn’t get a file of its own.' });
  return null;
}

// A call in a desktop app. The browser's own box asks which window; it can
// stay open for as long as the user likes, so the sink starts by itself and
// the first word from it is what says it has begun.
export async function startApp({ mic = null } = {}) {
  if (!canCall()) return { error: 'This browser can’t record a window.' };
  const set = await getSettings();
  if (!set.call.agreed) return { error: 'agree' };
  await ensureSink();
  const seen = Date.now();
  const session = newSession({ tabId: null, app: true, names: callNames(set.save, { at: seen }), seen });
  await store.putSession(session);
  const wantMic = mic ?? set.call.mic;
  toSink({ op: 'call-open', session, size: set.call.size, mic: wantMic && (await micState()) === 'granted', app: true });
  return { ok: true, sessionId: session.id };
}

// ---------------------------------------------------------------- while it runs

export function callStatus(msg) {
  const { type, ...st } = msg;
  if (st.state === 'ending' || st.state === 'opening') return;
  if (st.tabId != null && !callOf.has(st.tabId)) relink(st);
  const was = live.get(st.sessionId);
  live.set(st.sessionId, { ...st, at: Date.now() });
  attached.set(st.sessionId, { port: null, tabId: st.tabId, frameId: 0, method: 'call' });
  if (was?.state !== st.state) {
    badge();
    broadcast({ type: 'sessions-changed' });
    if (st.tabId != null) broadcast({ type: 'keep', tabId: st.tabId });
  }
}

export async function callAct(msg) {
  return act(msg.sessionId, msg.act, msg.on);
}

// The worker slept or restarted under a running call: which call is in which
// tab, and which files are whose picture, are asked for again.
async function relink(st) {
  callOf.set(st.tabId, st.sessionId);
  const lost = new Map();
  for (const partId of st.files || []) {
    const s = await store.getSession(partId).catch(() => null);
    if (s?.part) lost.set(s.part, partId);
  }
  if (lost.size) orphans.set(st.sessionId, lost);
  feedsOf(st.tabId, { cmd: 'report' });
}

// The icon says REC from every tab, since the dock hides itself.
function badge() {
  const all = [...live.values()];
  const text = !all.length ? '' : all.some((c) => c.state === 'rec') ? 'REC' : '❚❚';
  chrome.action.setBadgeText({ text }).catch(() => {});
  if (text) chrome.action.setBadgeBackgroundColor({ color: text === 'REC' ? tokens.color.rec : tokens.color.stall }).catch(() => {});
  chrome.action.setBadgeTextColor?.({ color: tokens.color.white }).catch(() => {});
}

// ---------------------------------------------------------------- ending

const STOPPED = {
  full: 'It stopped because this computer is out of space. What was recorded is kept in Unfinished: free some space, then press Save.',
  storage: 'It stopped because the recording storage failed. What was stored is kept in Unfinished.',
  failed: 'It stopped early because the browser could not go on encoding. What was recorded is being saved.',
};

export async function callEnded({ sessionId, tabId, why, recorded, opened, part = false, of = null }) {
  if (part) return partEnded({ sessionId, why, recorded, opened, of });
  if (tabId != null && callOf.get(tabId) === sessionId) {
    callOf.delete(tabId);
    feedsOf(tabId, { cmd: 'live', on: false });
  }
  parts.delete(sessionId);
  steering.delete(sessionId);
  live.delete(sessionId);
  attached.delete(sessionId);
  badge();
  if (tabId != null) {
    await handMuteEnded(tabId);
    if (filmedTabs().has(tabId)) ensureKeepAlive(tabId);
    broadcast({ type: 'keep', tabId });
  }
  const s = await store.getSession(sessionId);
  if (dropped.delete(sessionId) || !opened || !(recorded > SHORT) || !s) {
    await store.deleteSession(sessionId);
  } else {
    // Its length is known now, so a name made of parts can say it.
    const set = await getSettings();
    const names = callNames(set.save, { typed: s.unnamed ? '' : s.name, site: s.key.host, at: s.seen, duration: recorded, shape: s.out, page: s.page });
    await store.patchSession(sessionId, { state: 'stopped', closedAt: Date.now(), title: names.name, name: names.name, file: names.file });
    if (STOPPED[why]) await setJob(crypto.randomUUID(), { sessionId: null, kind: 'recording', phase: 'error', name: names.name, site: s.key.host, thumb: s.thumb || '', started: Date.now(), message: STOPPED[why] });
    if (why !== 'full' && why !== 'storage') await startSave(sessionId, { finish: true });
  }
  broadcast({ type: 'sessions-changed' });
  if (tabId != null) broadcast({ type: 'call', tabId });
}

// A picture's own file ended: with its call, or taken away while the call
// goes on. Its name follows the call's, as the call's does at its end.
async function partEnded({ sessionId, why, recorded, opened, of }) {
  const s = await store.getSession(sessionId);
  if (dropped.delete(sessionId) || !opened || !(recorded > SHORT) || !s) {
    await store.deleteSession(sessionId);
  } else {
    const m = of ? await store.getSession(of) : null;
    const set = await getSettings();
    const base = m ? callNames(set.save, { typed: m.unnamed ? '' : m.name, site: m.key.host, at: m.seen, duration: recorded, shape: s.out, page: m.page }) : { name: s.name, file: s.file };
    const n = s.part || 1;
    await store.patchSession(sessionId, { state: 'stopped', closedAt: Date.now(), title: `${base.name} · Person ${n}`, name: `${base.name} · Person ${n}`, file: `${base.file} - Person ${n}` });
    if (why !== 'full' && why !== 'storage') await startSave(sessionId, { finish: true });
  }
  broadcast({ type: 'sessions-changed' });
}

export async function dropCall(sessionId) {
  if (!live.has(sessionId)) return;
  dropped.add(sessionId);
  for (const partId of parts.get(sessionId)?.values() || []) if (partId) dropped.add(partId);
  await act(sessionId, 'stop');
}

// The browser or RedDot was restarted under a running call: what it had is
// whole up to its last second, and waits in Unfinished.
export async function settleCalls(all) {
  // Quiet for too long: asleep, or gone without a word. Only the sink knows.
  const quiet = [...live.values()].filter((c) => Date.now() - c.at > STALE_MS);
  if (quiet.length) {
    const running = new Set(((await sinkCalls()) || []).map((c) => c.sessionId));
    for (const c of quiet.filter((x) => !running.has(x.sessionId))) {
      live.delete(c.sessionId);
      attached.delete(c.sessionId);
      if (c.tabId != null) broadcast({ type: 'call', tabId: c.tabId });
    }
    badge();
  }
  for (const s of all) {
    if (s.method !== 'call' || s.state !== 'recording' || attached.has(s.id) || Date.now() - s.updated < STALE_MS) continue;
    if (s.of && attached.has(s.of)) continue; // a picture's own file, while its call goes on
    s.state = 'stopped';
    s.closedAt = s.updated;
    await store.patchSession(s.id, { state: 'stopped', closedAt: s.closedAt });
  }
}

// ---------------------------------------------------------------- the right-click menu

const MENU = 'reddot-call';
const HERE = 'reddot-call-here';
const APP = 'reddot-app';
const AREAS = ['page', 'frame', 'video', 'image', 'link', 'selection'];
const extra = new Set(); // pages a call was noticed on that the list doesn't know

export function callMenus() {
  if (!canCall()) return;
  const quiet = () => void chrome.runtime.lastError;
  // For a call RedDot did not notice, on a page the list doesn't know.
  chrome.contextMenus.create({ id: HERE, title: 'Record the call in this tab', contexts: ['action'] }, quiet);
  chrome.contextMenus.create({ id: APP, title: 'Record a call in an app', contexts: ['action'] }, quiet);
  chrome.contextMenus.create({ id: MENU, title: 'Record this call', contexts: AREAS, documentUrlPatterns: [...MENU_PAGES, ...extra] }, quiet);
}

async function offerIn(tab) {
  if (knownSite(tab.url)) return;
  let at = '';
  try {
    at = `*://${new URL(tab.url).hostname}/*`;
  } catch {
    return;
  }
  if (extra.has(at)) return;
  extra.add(at);
  chrome.contextMenus.update(MENU, { documentUrlPatterns: [...MENU_PAGES, ...extra] }, () => void chrome.runtime.lastError);
}

// Asked for by hand: the card opens, noticed or not.
export async function askCall(tabId) {
  if (!canCall() || tabId == null) return;
  if (await callClick(tabId)) return;
  await noticed(tabId, 'asked');
  await deps.openDock(tabId);
}

// ---------------------------------------------------------------- wiring

async function syncScripts(set) {
  if (!chrome.scripting?.registerContentScripts || !canCall()) return;
  const have = await chrome.scripting.getRegisteredContentScripts({ ids: SCRIPTS }).catch(() => []);
  if (set.call.notice && have.length < SCRIPTS.length) {
    await chrome.scripting.unregisterContentScripts({ ids: have.map((x) => x.id) }).catch(() => {});
    const everywhere = { matches: ['http://*/*', 'https://*/*'], runAt: 'document_start', allFrames: true };
    await chrome.scripting
      .registerContentScripts([
        { id: SCRIPTS[0], js: ['content/call-page.js'], world: 'MAIN', ...everywhere },
        { id: SCRIPTS[1], js: ['content/call-watch.js'], ...everywhere },
      ])
      .catch((e) => console.warn('[RedDot] call watcher', e));
  } else if (!set.call.notice && have.length) {
    await chrome.scripting.unregisterContentScripts({ ids: have.map((x) => x.id) }).catch(() => {});
  }
}

export function installCalls(given) {
  deps = given;
  getSettings().then(syncScripts);
  onSettings(syncScripts);
  if (!canCall()) return;
  // The sink may outlive this worker: ask it what is running.
  sinkCalls().then((list) => {
    for (const st of list || []) callStatus(st);
    if (!live.size) badge();
  });
  const isCall = (d) => d.frameId === 0 && callAddress(d.url);
  chrome.webNavigation?.onCommitted?.addListener((d) => {
    if (d.frameId === 0 && !callAddress(d.url)) gone(d.tabId);
    if (d.frameId === 0) {
      unwait(d.tabId);
      views.delete(d.tabId);
    }
  });
  chrome.webNavigation?.onDOMContentLoaded?.addListener((d) => isCall(d) && noticed(d.tabId, 'address'));
  chrome.webNavigation?.onHistoryStateUpdated?.addListener((d) => isCall(d) && noticed(d.tabId, 'address'));
  // The call's tab silenced (the dock's speaker, or the browser's own): only
  // for the user, so the recorder stops playing it back and keeps its sound.
  chrome.tabs.onUpdated.addListener((tabId, ch) => {
    const rec = ch.mutedInfo && liveIn(tabId);
    if (rec) act(rec.sessionId, 'heard', !ch.mutedInfo.muted);
  });
  chrome.tabs.onRemoved.addListener((tabId) => {
    views.delete(tabId);
    chrome.storage.session.remove([SEEN(tabId), WAIT(tabId)]).catch(() => {});
  });
  chrome.contextMenus?.onClicked?.addListener((info, tab) => {
    if (info.menuItemId === MENU || info.menuItemId === HERE) askCall(tab?.id);
    if (info.menuItemId === APP) deps.openHub('now/app');
  });
}

