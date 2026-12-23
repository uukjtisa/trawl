// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// RedDot service worker.
//
// - The toolbar icon / Alt+Shift+R injects the page agent and toggles the dock.
// - Recorders stream encoded chunks here over a port; they go straight to
//   IndexedDB, so the page can vanish at any moment without losing them.
// - When a page with a recording in progress comes back (redirect back, new
//   tab, reload, browser restart, "continue where you left off"), the agent is
//   re-injected and told which recording to look for; it resumes into the
//   same timeline.
// - Saving lives in jobs.js, background tabs and continuing in tabs.js,
//   direct copies in manifests.js.

import { caps } from './caps.js';
import { noteLinks, linkList } from '../kit/links.js';
import * as store from './store.js';
import { fromB64 } from '../kit/b64.js';
import { sameVideo } from '../kit/names.js';
import { Timeline } from '../content/timeline.js';
import { attached, enqueue, broadcast, settle, liveTabs, filmedTabs, sessionValue } from './state.js';
import { startSave, startFastpath, cancelJob, retryJob, dropJob, handOff, listJobs, noteSinkJob, savedDirect, sideFile, startImages, imagesDone, jobsTest } from './jobs.js';
import { startTabSound, tabSoundClick, soundWaiting, cancelTabSound, tabSoundInfo, tabSoundAct, tabSoundEnded, tabSoundStatus } from './tab-sound.js';
import { installExtras, openHub, hoverState, setHover, autoOpen, cleanup, imageMenu, pressImageItem, spaceNow, freeSpace } from './extras.js';
import { checkUpdate } from './updates.js';
import { allowReading, dropTabRules } from './net.js';
import { candidates, forgetTab } from './manifests.js';
import { peek } from './peeks.js';
import { installCalls, callInfo, callSeen, callStatus, callAct, callEnded, callClick, callWaiting, cancelCall, callFeeds, callViews, startCall, startApp, dropCall, settleCalls, micState, micAsk } from './calls.js';
import {
  ensureKeepAlive,
  releaseSoon,
  keepState,
  keepEnded,
  releaseKeepAlive,
  unmuteIfOurs,
  handMute,
  tabActivated,
  tabClosed,
  focusTab,
  continueSession,
  continueFor,
  continueDone,
  recordingStarted,
} from './tabs.js';

const RESUME_WINDOW_MS = 6 * 60 * 60 * 1000;
const TOMB_MAX = 200;

// ---------------------------------------------------------------- agent

function loadAgent(url) {
  if (!globalThis.__reddotAgent) globalThis.__reddotAgent = import(url);
  return globalThis.__reddotAgent.then(() => true, (e) => String(e));
}

async function inject(tabId, frameIds) {
  const target = frameIds ? { tabId, frameIds } : { tabId, allFrames: true };
  try {
    await chrome.scripting.executeScript({ target, func: loadAgent, args: [chrome.runtime.getURL('content/main.js')] });
    return true;
  } catch {
    return false;
  }
}

// The dock lives in the top frame, so only that frame has to be ready before
// it opens; the other frames get the agent afterwards, when the dock asks for
// them (dock.js, after it has painted). On a page full of ad frames, waiting
// for all of them took seconds, and loading them while the dock loaded slowed
// the dock on a phone, where a page and its frames share one main thread. A
// message to a top frame that already has the agent opens it at once.
const toTop = (tabId, msg) =>
  chrome.tabs.sendMessage(tabId, msg, { frameId: 0 }).then(
    () => true,
    () => false,
  );

async function showDock(tabId, type, how = {}) {
  let ok = await toTop(tabId, { type, tabId, ...how });
  if (!ok && (await inject(tabId, [0]))) ok = await toTop(tabId, { type, tabId, ...how });
  return ok;
}

// Clicks that arrive while one is still being handled count once: a slow
// page used to turn every extra click into another open or close.
const clicking = new Set();
async function toggleDock(tabId) {
  if (clicking.has(tabId)) return true;
  clicking.add(tabId);
  try {
    return await showDock(tabId, 'toggle-dock');
  } finally {
    clicking.delete(tabId);
  }
}

// pill: it opens by itself (a call began), so it stays as small as it can.
async function openDock(tabId, { pill = false } = {}) {
  await showDock(tabId, 'open-dock', { pill });
}

// The click is also the permission Chrome wants before it hands out the
// capture that keeps a tab recording in the background: a recording tab
// without one takes it and keeps the dock open instead of toggling it.
async function clickIcon(tab) {
  if (tab?.id == null) return;
  // Both waits read at once: on a phone each read is a trip through the
  // browser's busy main thread, and this is before the dock can even start.
  const [call, sound] = await Promise.all([callWaiting(tab.id), soundWaiting(tab.id)]);
  if (call && (await callClick(tab.id))) return; // Record call was waiting for this click
  if (sound && (await tabSoundClick(tab.id))) return; // so was a tab's sound (Continue anyway)
  if (filmedTabs().has(tab.id) && !(await keepState(tab.id)).held && (await ensureKeepAlive(tab.id))) {
    await openDock(tab.id);
    return;
  }
  await toggleDock(tab.id);
}
chrome.action.onClicked.addListener(clickIcon);

// ---------------------------------------------------------------- sessions

async function tabInfo(tabId) {
  try {
    const t = await chrome.tabs.get(tabId);
    return { title: t.title || '', url: t.url || '' };
  } catch {
    return { title: '', url: '' };
  }
}

// Discarded sessions are remembered for the browser session, so a page
// agent still holding one cannot bring it back by reattaching.
async function isTomb(id) {
  return (await sessionValue('tomb', [])).includes(id);
}

async function addTomb(id) {
  const tomb = await sessionValue('tomb', []);
  if (!tomb.includes(id)) await chrome.storage.session.set({ tomb: [...tomb, id].slice(-TOMB_MAX) });
}

// Links a recorder's report adds to its session (kit/links.js): the tab's
// address now, and the video's own address. In an embedded player the
// agent's link is often the player itself; it is kept as "player" then.
function seenLinks(port, tabUrl, link, start = false) {
  const inFrame = (port.sender?.frameId ?? 0) !== 0;
  const frameUrl = port.sender?.url || '';
  const seen = { page: tabUrl, player: inFrame ? frameUrl : null };
  if (link && !(inFrame && link === frameUrl)) seen.video = link;
  if (start) seen.start = tabUrl;
  return seen;
}

// Record always gets an answer. Without one the page waits for good and
// every later press on that video is dropped as "already starting".
const OPEN_LIMIT_MS = 10000;

async function openOrSay(msg, port, tabId) {
  let late = false;
  const opening = openSession(msg, port, tabId);
  opening.then((r) => late && r.session && !r.resumed && store.deleteSession(r.session.id), () => {}).catch(() => {});
  try {
    return await Promise.race([
      opening,
      new Promise((_, reject) => setTimeout(() => reject(new Error('The recording storage did not answer.')), OPEN_LIMIT_MS)),
    ]);
  } catch (e) {
    late = true;
    console.warn('[RedDot] could not open a recording', e);
    return { error: 'storage', message: storageTrouble(e) };
  }
}

// A private window keeps what RedDot stores in memory, with a limit of its
// own: freeing disk space does nothing there.
const PRIVATE = !!chrome.extension?.inIncognitoContext;

function storageTrouble(e) {
  if (e?.name === 'QuotaExceededError') {
    return PRIVATE
      ? 'There is no room left to record. A private window keeps recordings in memory, with a limit of its own: save or discard unfinished recordings on the RedDot page, or record in a normal window.'
      : 'There is no room left to record. Free some disk space, or delete unfinished recordings on the RedDot page, then press Record again.';
  }
  return 'RedDot can’t reach its recording storage in this browser profile. Restart the browser, then press Record again.';
}

// Room left for this profile's recordings, in bytes (null: not known).
async function roomLeft() {
  const est = await navigator.storage?.estimate?.().catch(() => null);
  return est && Number.isFinite(est.quota) ? Math.max(0, est.quota - (est.usage || 0)) : null;
}

async function openSession(msg, port, tabId) {
  if (msg.sessionId && (await isTomb(msg.sessionId))) return { error: 'discarded', message: 'That recording was discarded.' };
  const all = await store.listSessions();
  let s = null;
  if (msg.sessionId) {
    s = all.find((x) => x.id === msg.sessionId) || null;
    // A reattach names its session; if that is gone (saved and finished, or
    // discarded) it must not quietly start a new one.
    if (!s) return { error: 'discarded', message: 'That recording is gone.' };
  } else {
    // Record pressed: continue an unfinished recording of the same clip,
    // unless one is being recorded right now (by another player or tab).
    // A finished recording kept for a re-pass is not continued by Record:
    // it is complete, and would only save the same file again.
    const matches = all.filter((x) => x.state !== 'finished' && sameVideo(x.key, msg.key) && !attached.has(x.id) && (x.method || 'rec') === (msg.method || 'rec') && (x.output || null) === (msg.output || null)).sort((a, b) => b.updated - a.updated);
    if (msg.fresh) for (const m of all.filter((x) => x.state === 'finished' && sameVideo(x.key, msg.key))) await discard(m.id);
    if (msg.fresh) for (const m of matches) await discard(m.id);
    else s = matches[0] || null;
  }
  const tab = await tabInfo(tabId);
  if (s) {
    const holder = attached.get(s.id);
    if (holder && holder.port !== port && holder.tabId !== tabId) return { error: 'busy', message: 'This video is being recorded in another tab.' };
    const patch = { state: 'recording', tabId, closedAt: null, links: noteLinks(s.links, seenLinks(port, tab.url, msg.link)) };
    if (!s.thumb && msg.thumb) patch.thumb = msg.thumb;
    if (!s.file && msg.file) patch.file = msg.file;
    if (!s.seen && msg.seen) patch.seen = msg.seen;
    await store.patchSession(s.id, patch);
    broadcast({ type: 'sessions-changed' });
    return { session: { ...s, ...patch }, resumed: true };
  }
  const session = {
    id: crypto.randomUUID(),
    created: Date.now(),
    state: 'recording',
    method: msg.method === 'catch' ? 'catch' : 'rec', // pieces kept, or the picture filmed; never both in one
    key: msg.key,
    // The card's name names the file: on a page with several players the
    // page title alone would give every recording the same name.
    title: msg.name || tab.title || msg.pageTitle || msg.key.host || 'video',
    name: msg.name || '',
    file: msg.file || '', // the file's name as the dock showed it (Settings > File name)
    unnamed: !!msg.unnamed, // the page gave it no name: `name` is made of its parts
    seen: msg.seen || Date.now(), // when the video showed up: the Time in its name
    link: msg.link || tab.url || msg.key.url,
    pageUrl: tab.url || msg.key.url,
    links: noteLinks(null, seenLinks(port, tab.url, msg.link, true)),
    thumb: msg.thumb || null,
    // Sound only: 'audio' (as the site sent it) or 'mp3'; null keeps the
    // picture too. tags: what the page's player said (artist, album, cover).
    output: msg.output === 'mp3' || msg.output === 'audio' ? msg.output : null,
    tags: msg.tags && typeof msg.tags === 'object' ? { artist: String(msg.tags.artist || ''), album: String(msg.tags.album || ''), cover: String(msg.tags.cover || '') } : null,
    tabId,
    out: null,
    video: null,
    audio: null,
    runs: [],
    stalls: [],
    fp: {},
    savedRecorded: 0,
  };
  await store.putSession(session);
  broadcast({ type: 'sessions-changed' });
  return { session, resumed: false };
}

async function discard(sessionId) {
  await addTomb(sessionId);
  await dropCall(sessionId);
  const holder = attached.get(sessionId);
  if (holder) {
    try {
      holder.port.postMessage({ op: 'discarded' });
    } catch {
      /* gone */
    }
    attached.delete(sessionId);
  }
  broadcast({ type: 'sessions-changed', gone: sessionId });
  await settle(sessionId, 2000);
  await store.deleteSession(sessionId);
  broadcast({ type: 'sessions-changed' });
  if (holder) afterRecorderLeft(holder.tabId, { stopped: true });
}

// Stop without a recorder (a remembered recording whose clip is not on the
// page): keep what is stored, drop it if nothing is unsaved.
async function stopSession(id) {
  await settle(id);
  await store.patchSession(id, { state: 'stopped' });
  const s = await store.getSession(id);
  if (s) {
    const sum = new Timeline(s).summary(s.key?.duration ?? null);
    if (sum.recorded - (s.savedRecorded || 0) <= 0.5) await store.deleteSession(id);
  }
  broadcast({ type: 'sessions-changed' });
}

function afterRecorderLeft(tabId, { stopped = false } = {}) {
  if (tabId == null || liveTabs().has(tabId)) return;
  // Stopped by hand: the tab's sound comes back now. Lost for another reason
  // (navigation, an ad, a reload): keep the capture a while for the comeback.
  if (stopped) releaseKeepAlive(tabId);
  else {
    unmuteIfOurs(tabId);
    releaseSoon();
  }
}

async function summaries() {
  const all = await store.listSessions();
  await settleCalls(all);
  return all
    .filter((s) => !(s.of && attached.has(s.of))) // a picture's own file shows once its call ends
    .sort((a, b) => b.updated - a.updated)
    .map((s) => {
      const sum = new Timeline(s).summary(s.key?.duration ?? null);
      return {
        id: s.id,
        title: s.title,
        name: s.name || '',
        typed: !!s.typed,
        file: s.file || '',
        unnamed: !!s.unnamed,
        seen: s.seen || s.created || 0,
        key: s.key,
        method: s.method || 'rec',
        link: s.link || s.pageUrl || s.key?.url || null,
        // A call that ended can't be gone back to.
        links: s.method === 'call' ? [] : linkList(s.links || noteLinks(null, { page: s.pageUrl, video: s.link, start: s.pageUrl })),
        thumb: s.thumb || null,
        app: !!s.app,
        state: s.state,
        updated: s.updated,
        created: s.created || 0,
        leftAt: s.leftAt ?? null,
        closedAt: s.closedAt || null,
        attached: attached.has(s.id) ? { tabId: attached.get(s.id).tabId } : null,
        recorded: sum.recorded,
        duration: sum.duration,
        gaps: sum.gaps.length,
        complete: sum.complete,
        rough: sum.rough,
        finished: s.state === 'finished',
        finishedAt: s.finishedAt || null,
        savedPath: s.savedPath || null,
        unsaved: sum.recorded - (s.savedRecorded || 0) > 0.5,
      };
    });
}

// ---------------------------------------------------------------- recorder ports

const failedWrites = new Set(); // sessions already told a piece could not be stored

// Pieces into the store, in arrival order per recording. A piece that can't
// be stored (no room left) must not vanish while the card still counts it:
// the page stops and the card says why. What is stored so far stays, so Save
// still works. Returns the write's place in the queue.
function storeChunks(session, items, port) {
  return enqueue(session, () =>
    store.putChunks(session, items).catch((e) => {
      if (!failedWrites.has(session)) {
        failedWrites.add(session);
        try {
          port?.postMessage({ op: 'write-failed', message: storageTrouble(e) });
        } catch {
          /* gone */
        }
      }
      throw e;
    }),
  );
}

// A recorder's pieces as binary, from its relay frame (relay/relay.js,
// content/pipe.js): taken only from the extension's own relay page, with the
// token this recording's port was given, and answered once queued for
// storage, so the recorder knows what it need not send again by the port.
const RELAY = chrome.runtime.getURL('relay/');
const pipeStats = { batches: 0, byPort: 0 };
const newToken = () => Array.from(crypto.getRandomValues(new Uint8Array(16)), (b) => b.toString(16).padStart(2, '0')).join('');
function givePipe(port, sessionId) {
  const h = attached.get(sessionId);
  if (!h) return;
  h.token = newToken();
  try {
    port.postMessage({ op: 'pipe', token: h.token });
  } catch {
    /* gone */
  }
}
self.addEventListener('message', (e) => {
  const m = e.data;
  if (!m || typeof m.session !== 'string' || !Array.isArray(m.items) || !String(e.source?.url || '').startsWith(RELAY)) return;
  const h = attached.get(m.session);
  if (!h?.token || m.token !== h.token || !m.items.every((it) => it?.data instanceof ArrayBuffer)) return;
  if (jobsTest().dropPipe) return; // tests: a pipe that loses its batches
  pipeStats.batches += 1;
  const queued = storeChunks(m.session, m.items, h.port);
  e.waitUntil?.(queued.catch(() => {}));
  try {
    e.source.postMessage({ pid: m.pid, ack: m.seq });
  } catch {
    /* the page is gone */
  }
});

chrome.runtime.onConnect.addListener((port) => {
  if (port.name !== 'reddot-rec') return;
  const tabId = port.sender?.tab?.id ?? -1;
  const frameId = port.sender?.frameId ?? 0;
  let sessionId = null;
  const reply = (rid, body) => {
    try {
      port.postMessage({ rid, ...body });
    } catch {
      /* port closed */
    }
  };

  port.onMessage.addListener(async (msg) => {
    switch (msg.op) {
      case 'open': {
        const res = await openOrSay(msg, port, tabId);
        if (res.session) {
          sessionId = res.session.id;
          failedWrites.delete(sessionId); // room may have been made since
          attached.set(sessionId, { port, tabId, frameId, method: res.session.method || 'rec' });
          continueDone(tabId, sessionId);
          recordingStarted(tabId);
        }
        reply(msg.rid, res);
        if (res.session) givePipe(port, sessionId);
        break;
      }
      case 'attach': {
        if (await isTomb(msg.session)) {
          reply(msg.rid, { error: 'discarded' });
          try {
            port.postMessage({ op: 'discarded' });
          } catch {
            /* gone */
          }
          break;
        }
        sessionId = msg.session;
        attached.set(sessionId, { port, tabId, frameId, method: msg.method || 'rec' });
        enqueue(sessionId, () => store.patchSession(sessionId, { state: 'recording', tabId, closedAt: null }));
        reply(msg.rid, { ok: true });
        givePipe(port, sessionId);
        break;
      }
      case 'chunks': {
        // By the port: base64 (content/pipe.js says when, and why).
        pipeStats.byPort += 1;
        storeChunks(msg.session, msg.items.map(({ b64, ...it }) => ({ ...it, data: fromB64(b64).buffer })), port);
        break;
      }
      case 'room': {
        const t = jobsTest(); // tests stand in for a private window running out
        reply(msg.rid, { left: t.roomLeft ?? (await roomLeft()), private: PRIVATE || !!t.private });
        break;
      }
      case 'meta': {
        const { fpAdd, link, ...patch } = msg.patch;
        enqueue(msg.session, async () => {
          const s = fpAdd || link !== undefined ? await store.getSession(msg.session) : null;
          if (fpAdd && s) patch.fp = { ...(s.fp || {}), ...fpAdd };
          // Where it is being watched now: the tab may have moved on (a feed
          // scrolled into, a thread opened) since the recording began.
          if (link !== undefined && s) {
            const tab = await chrome.tabs.get(tabId).catch(() => null);
            patch.links = noteLinks(s.links, seenLinks(port, tab?.url, link));
          }
          return store.patchSession(msg.session, patch);
        });
        break;
      }
      case 'save':
        startSave(msg.session, { finish: !!msg.finish, auto: !!msg.auto, range: msg.range || null });
        break;
      case 'stop': {
        const id = msg.session;
        if (attached.get(id)?.port === port) attached.delete(id);
        await stopSession(id);
        afterRecorderLeft(tabId, { stopped: true });
        break;
      }
      default:
        break;
    }
  });

  port.onDisconnect.addListener(() => {
    if (sessionId && attached.get(sessionId)?.port === port) {
      attached.delete(sessionId);
      broadcast({ type: 'sessions-changed' });
      afterRecorderLeft(tabId);
    }
  });
});

// ---------------------------------------------------------------- resume after navigation

async function resumable(host) {
  const now = Date.now();
  const all = await store.listSessions();
  const out = [];
  for (const s of all) {
    if (s.state !== 'recording' || s.method === 'call' || s.method === 'tab' || attached.has(s.id)) continue;
    if (now - s.updated > RESUME_WINDOW_MS) {
      await store.patchSession(s.id, { state: 'stopped' });
      continue;
    }
    if (s.key?.host === host) out.push({ id: s.id, key: s.key, fp: s.key?.reel ? s.fp || null : null });
  }
  return out;
}

chrome.webNavigation?.onCompleted?.addListener(async (d) => {
  let host = '';
  try {
    host = new URL(d.url).hostname.replace(/^www\./, '');
  } catch {
    return;
  }
  if (!host) return;
  let sessions = await resumable(host);
  if (!sessions.length) return;
  const cont = await continueFor(d.tabId);
  if (cont) sessions = sessions.map((s) => (s.id === cont.sessionId ? { ...s, seek: cont.seek } : s));
  if (!(await inject(d.tabId, [d.frameId]))) return;
  if (d.frameId !== 0) await inject(d.tabId, [0]);
  chrome.tabs.sendMessage(d.tabId, { type: 'resume-watch', sessions }, { frameId: d.frameId }).catch(() => {});
});

// ---------------------------------------------------------------- tabs

chrome.tabs.onActivated.addListener(tabActivated);
chrome.tabs.onRemoved.addListener((tabId) => {
  forgetTab(tabId);
  tabClosed(tabId);
  dropTabRules(tabId);
});

// ---------------------------------------------------------------- dock / sink messages

chrome.runtime.onMessage.addListener((msg, sender, respond) => {
  if (!msg) return false;
  if (msg.type === 'job' && sender.url?.includes('/sink/')) {
    noteSinkJob(msg);
    return false;
  }
  if (msg.type === 'call-status' && sender.url?.includes('/sink/')) {
    callStatus(msg);
    return false;
  }
  if (msg.type === 'tab-sound-status' && sender.url?.includes('/sink/')) {
    const { type, ...st } = msg;
    tabSoundStatus(st);
    return false;
  }
  if (msg.to !== 'sw') return false;
  const run = async () => {
    switch (msg.op) {
      case 'list':
        return summaries();
      // Which way a recording of this clip has to go on: the way it began
      // (null: there is none to go on with).
      case 'method-for': {
        const all = await store.listSessions();
        const s = msg.sessionId
          ? all.find((x) => x.id === msg.sessionId)
          : all.filter((x) => x.state !== 'finished' && x.method !== 'call' && sameVideo(x.key, msg.key) && !attached.has(x.id)).sort((a, b) => b.updated - a.updated)[0];
        return { method: s ? s.method || 'rec' : null };
      }
      case 'jobs':
        return listJobs();
      // What is stored, for the sink (an offscreen document has no storage).
      case 'settings':
        return (await chrome.storage.local.get('settings')).settings || null;
      case 'save':
        return { jobId: await startSave(msg.sessionId, { finish: !!msg.finish, range: msg.range || null }) };
      case 'saved-direct':
        await savedDirect(msg);
        return { ok: true };
      // Keep a finished recording as it is: its rough parts are not re-passed.
      case 'keep-as-is': {
        const s = await store.getSession(msg.sessionId);
        if (s?.state === 'finished') await store.deleteSession(msg.sessionId);
        broadcast({ type: 'sessions-changed' });
        return { ok: true };
      }
      case 'open-hub':
        return openHub(msg.hash || '');
      case 'hover-state':
        return { on: await hoverState(msg.tabId ?? sender.tab?.id) };
      case 'hover-set':
        return setHover(msg.tabId ?? sender.tab?.id, !!msg.on, { inject, openDock });
      case 'auto-open':
        return autoOpen(sender.tab?.id, msg.url || sender.tab?.url || '', { inject, openDock });
      case 'update-check':
        return checkUpdate().catch((e) => ({ error: String(e?.message || e) }));
      case 'cleanup':
        return { removed: await cleanup() };
      case 'zoom':
        return { zoom: await chrome.tabs.getZoom(msg.tabId ?? sender.tab?.id).catch(() => 1) };
      case 'discard':
        await discard(msg.sessionId);
        return { ok: true };
      case 'stop':
        await stopSession(msg.sessionId);
        return { ok: true };
      // The hub's Stop and Save now: through the recorder in its tab, as the
      // dock's are. Telling only the store left the recorder going, listed
      // nowhere (stopped, yet still attached), and a save missed what the
      // recorder still held. With no recorder there, from the store.
      case 'rec-act': {
        const act = msg.act === 'stop' ? 'stop' : 'save';
        const s = await store.getSession(msg.sessionId);
        if (s?.method === 'tab') return tabSoundAct({ sessionId: msg.sessionId, act });
        const h = attached.get(msg.sessionId);
        if (h?.port && h.tabId != null) {
          const sent = await chrome.tabs.sendMessage(h.tabId, { type: act, sessionId: msg.sessionId }, { frameId: h.frameId ?? 0 }).then(
            () => true,
            () => false,
          );
          if (sent) return { ok: true };
        }
        if (act === 'stop') {
          await stopSession(msg.sessionId);
          return { ok: true };
        }
        return { jobId: await startSave(msg.sessionId, { finish: false }) };
      }
      // Settings > Storage & history, and Free up space (extras.js).
      case 'space':
        return spaceNow();
      case 'free-space':
        return freeSpace();
      case 'continue':
        return continueSession(msg.sessionId, msg.url || null);
      // The name box: the recording (and its file) takes the name; typed
      // marks a name the user chose, which detection never replaces.
      case 'rename': {
        const name = String(msg.name || '').replace(/\s+/g, ' ').trim().slice(0, 140);
        if (!name || !msg.sessionId) return { ok: false };
        await enqueue(msg.sessionId, () => store.patchSession(msg.sessionId, { name, title: name, typed: !!msg.typed, unnamed: !!msg.unnamed, ...(msg.file ? { file: String(msg.file).slice(0, 200) } : {}) }));
        broadcast({ type: 'sessions-changed' });
        return { ok: true };
      }
      case 'focus-tab':
        return { ok: await focusTab(msg.tabId) };
      case 'hand-mute':
        return handMute(msg.tabId, msg.muted);
      case 'keep-state':
        return keepState(msg.tabId);
      case 'candidates':
        return candidates(msg.tabId, msg.extra || [], { videos: msg.videos || [], pages: msg.pages || {}, past: msg.past || [] });
      // Live calls (calls.js).
      case 'call-seen':
        await callSeen(msg, sender);
        return { ok: true };
      case 'call-info':
        return callInfo(msg.tabId);
      case 'call-start':
        return startCall(msg);
      case 'call-cancel':
        return cancelCall(msg.tabId);
      case 'call-feeds':
        return callFeeds(msg);
      case 'call-views':
        await callViews(msg, sender);
        return { ok: true };
      case 'call-app':
        return startApp(msg);
      case 'call-act':
        return callAct(msg);
      case 'call-ended':
        await callEnded(msg);
        return { ok: true };
      case 'mic-state':
        return { state: await micState() };
      case 'mic-ask':
        return micAsk();
      case 'mic-answer':
        broadcast({ type: 'mic', state: msg.state });
        return { ok: true };
      case 'peek':
        return peek(msg.candidate, msg.referrer || '');
      case 'fastpath':
        return { jobId: await startFastpath(msg.candidate, { title: msg.title, file: msg.file || '', tabId: msg.tabId ?? null, duration: msg.duration ?? null, referrer: msg.referrer || '', sound: !!msg.sound, thumb: msg.thumb || '', tags: msg.tags || null, output: msg.output || null }) };
      case 'allow-reading': {
        // A page agent found its video unreadable (served from another site
        // without CORS): answer for that host so a reload can read it.
        if (sender.tab?.id == null || !sender.origin || !/^https?:/.test(sender.origin)) return { ok: false };
        const rule = await allowReading(sender.tab.id, sender.origin).catch(() => null);
        return { ok: rule != null };
      }
      case 'cancel-job':
        return cancelJob(msg.jobId);
      case 'retry-job':
        return retryJob(msg.jobId);
      case 'drop-job':
        return dropJob(msg.jobId);
      case 'reload':
        // Videos pick up again after a reload; a call could not.
        if ([...attached.values()].some((a) => a.method === 'call')) return { busy: 'call' };
        // "reload extension": reopen a fresh dock in this tab afterwards,
        // as if the user had closed it and clicked the icon again.
        await chrome.storage.local.set({ reopenDock: { tabId: msg.tabId, at: Date.now() } });
        chrome.runtime.reload();
        return { ok: true };
      case 'reload-page': {
        // The page itself (its script from an older RedDot can't say which
        // file its player was given): the dock comes back once it has loaded.
        // As soon as its document is there: a feed's "complete" can take half a minute.
        const back = (d) => {
          if (d.tabId !== msg.tabId || d.frameId !== 0) return;
          chrome.webNavigation.onDOMContentLoaded.removeListener(back);
          openDock(d.tabId).catch(() => {});
        };
        chrome.webNavigation.onDOMContentLoaded.addListener(back);
        setTimeout(() => chrome.webNavigation.onDOMContentLoaded.removeListener(back), 60000);
        await chrome.tabs.reload(msg.tabId);
        return { ok: true };
      }
      case 'inject':
        return { ok: await inject(msg.tabId) };
      case 'open-dock':
        await openDock(sender.tab?.id ?? msg.tabId);
        return { ok: true };
      case 'download':
        await handOff(msg);
        return { ok: true };
      case 'side-file':
        await sideFile(msg);
        return { ok: true };
      case 'tab-sound':
        return startTabSound({ tabId: msg.tabId, card: msg.card || {} });
      case 'images-save':
        return startImages({ items: msg.items || [], multi: !!msg.multi, page: msg.page || sender.tab?.url || '', pageTitle: msg.pageTitle || sender.tab?.title || '', tabId: sender.tab?.id ?? null });
      case 'images-done':
        await imagesDone(msg);
        return { ok: true };
      case 'ctx-image':
        imageMenu(!!msg.found);
        return { ok: true };
      case 'tab-sound-info':
        return tabSoundInfo(msg.tabId);
      case 'tab-sound-cancel':
        return cancelTabSound(msg.tabId);
      case 'tab-sound-act':
        return tabSoundAct(msg);
      case 'tab-sound-ended':
        await tabSoundEnded(msg);
        return { ok: true };
      case 'keep-ended':
        await keepEnded(msg.tabId);
        return { ok: true };
      default:
        return { error: 'unknown op' };
    }
  };
  run().then(respond, (e) => respond({ error: String(e?.message || e) }));
  return true;
});

// After a reload (the dock's "reload extension", or the reload button on
// chrome://extensions) every agent on every page is orphaned, and a dock
// left open shows the old build. Do what the user would otherwise do by
// hand, closing it and clicking the icon again: in each tab that shows a
// dock, the new agent retires the old one and opens a fresh dock; in each
// tab that was recording, the new agent picks the recordings back up.
const pageHasDock = () => !!document.querySelector('reddot-dock');
let reviving = null;
function reviveTabs(focusTabId = null) {
  reviving ||= (async () => {
    const all = await store.listSessions();
    const recording = new Set(all.filter((s) => s.state === 'recording' && s.method !== 'call' && s.tabId != null && !s.closedAt).map((s) => s.tabId));
    for (const tab of await chrome.tabs.query({})) {
      if (tab.id == null || !/^https?:|^file:/.test(tab.url || '')) continue;
      const shown = await chrome.scripting
        .executeScript({ target: { tabId: tab.id, frameIds: [0] }, func: pageHasDock })
        .then((r) => !!r?.[0]?.result, () => false);
      if (shown || tab.id === focusTabId) await openDock(tab.id);
      if (!recording.has(tab.id)) continue;
      const host = new URL(tab.url).hostname.replace(/^www\./, '');
      const sessions = await resumable(host);
      if (!sessions.length) continue;
      await inject(tab.id);
      chrome.tabs.sendMessage(tab.id, { type: 'resume-watch', sessions }).catch(() => {});
    }
  })().catch((e) => console.warn('[RedDot] reopening docks after reload:', e));
  return reviving;
}

chrome.runtime.onInstalled.addListener(({ reason }) => {
  if (reason === 'update') reviveTabs();
});
chrome.storage.local.get('reopenDock').then(({ reopenDock }) => {
  if (!reopenDock) return;
  chrome.storage.local.remove('reopenDock');
  if (Date.now() - reopenDock.at < 60000) reviveTabs(reopenDock.tabId);
});

installExtras({ inject, openDock, startImages });
installCalls({ openDock, openHub });

// Test hook for the end-to-end suite (harmless in normal use).
globalThis.__reddot = { caps, toggleDock, openDock, clickIcon, summaries, store, ensureKeepAlive, keepState, listJobs, callInfo, startCall, startSave, setHover: (tabId, on) => setHover(tabId, on, { inject, openDock }), pressImageItem, jobsTest, pipeStats };
