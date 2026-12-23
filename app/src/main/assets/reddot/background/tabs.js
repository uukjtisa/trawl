// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Tabs: keeping a recording tab alive in the background, muting it while
// it is, sending you back to it, and "continue where you left off".
//
// Chrome stops drawing a background tab's video, so a recording there would
// only collect gaps. A tab that is being captured counts as visible, so a
// tiny capture (64x64, 1 frame a second, no audio) held by the sink keeps it
// drawing. Chrome only hands out a capture after the extension was invoked
// on that page (toolbar icon or shortcut), so when a recording starts some
// other way the dock asks for one click.

import { caps } from './caps.js';
import { linkList, noteLinks } from '../kit/links.js';
import * as store from './store.js';
import { attached, broadcast, ensureSink, callTabs, liveTabs, filmedTabs, sessionValue } from './state.js';
import { getSettings } from '../kit/settings.js';

const KEEP = (tabId) => `keep:${tabId}`;
const NEED = (tabId) => `need:${tabId}`;
const CONT = (tabId) => `cont:${tabId}`;
const RELEASE_AFTER_MIN = 1;

// ---------------------------------------------------------------- keep-alive

export async function keepState(tabId) {
  if (!caps.tabCapture) return { held: false, needClick: false, unsupported: true };
  if (callTabs().has(tabId)) return { held: true, needClick: false }; // the call's own capture does it
  const r = await chrome.storage.session.get([KEEP(tabId), NEED(tabId)]);
  return { held: !!r[KEEP(tabId)], needClick: !r[KEEP(tabId)] && !!r[NEED(tabId)] };
}

const acquiring = new Map();
export function ensureKeepAlive(tabId) {
  if (!acquiring.has(tabId)) acquiring.set(tabId, acquire(tabId).finally(() => acquiring.delete(tabId)));
  return acquiring.get(tabId);
}

// Settings, Recording: "Keep recording in background tabs" off means no
// keep-alive capture (the browser pauses a background tab as it likes);
// "Mute while recording: Always" mutes the tab as soon as it records.
export async function recordingStarted(tabId) {
  const set = await getSettings();
  if (set.rec.background !== false && filmedTabs().has(tabId)) ensureKeepAlive(tabId);
  if (set.rec.mute === 'all') await muteByUs(tabId);
}

async function muteByUs(tabId) {
  const tab = await chrome.tabs.get(tabId).catch(() => null);
  if (!tab || tab.mutedInfo?.muted) return;
  await chrome.tabs.update(tabId, { muted: true }).catch(() => {});
  const mutedByUs = await sessionValue('mutedByUs', []);
  if (!mutedByUs.includes(tabId)) await chrome.storage.session.set({ mutedByUs: [...mutedByUs, tabId] });
}

async function acquire(tabId) {
  // No tab capture in this browser: background tabs pause as the browser
  // decides; the dock says so instead of asking for a click that cannot help.
  if (!caps.tabCapture) return false;
  if ((await keepState(tabId)).held) return true;
  let ok = false;
  try {
    const streamId = await chrome.tabCapture.getMediaStreamId({ targetTabId: tabId });
    await ensureSink();
    const res = await chrome.runtime.sendMessage({ to: 'sink', op: 'keep', tabId, streamId });
    ok = !!res?.ok;
  } catch {
    ok = false; // not invoked on this page yet, or the capture was refused
  }
  if (ok) {
    await chrome.storage.session.set({ [KEEP(tabId)]: true });
    await chrome.storage.session.remove(NEED(tabId));
  } else {
    await chrome.storage.session.set({ [NEED(tabId)]: true });
  }
  broadcast({ type: 'keep', tabId });
  return ok;
}

export async function releaseKeepAlive(tabId) {
  const { held } = await keepState(tabId);
  await chrome.storage.session.remove([KEEP(tabId), NEED(tabId)]);
  if (held) chrome.runtime.sendMessage({ to: 'sink', op: 'release', tabId }).catch(() => {});
  await unmuteIfOurs(tabId);
  await handMuteEnded(tabId);
  broadcast({ type: 'keep', tabId });
}

// A tab can be captured once. Recording a call in it needs that one, and
// hands the job back when it ends (calls.js).
export async function makeRoom(tabId) {
  const had = await sessionValue(KEEP(tabId));
  await chrome.storage.session.remove([KEEP(tabId), NEED(tabId)]);
  if (had) await chrome.runtime.sendMessage({ to: 'sink', op: 'release', tabId }).catch(() => {});
}

export async function keepEnded(tabId) {
  await chrome.storage.session.remove(KEEP(tabId));
  broadcast({ type: 'keep', tabId });
}

// A recording tab that briefly has no recorder (an ad redirect, a reload)
// keeps its capture: Chrome would want a new click to hand out another one.
// It is let go once the tab has had no recorder for about a minute.
export function releaseSoon() {
  chrome.alarms?.create('keep-check', { delayInMinutes: RELEASE_AFTER_MIN });
}

export async function checkHeld() {
  const all = await chrome.storage.session.get(null);
  const live = liveTabs();
  let waiting = false;
  for (const k of Object.keys(all)) {
    if (!k.startsWith('keep:') && !k.startsWith('need:')) continue;
    const tabId = Number(k.slice(5));
    if (live.has(tabId)) continue;
    const quietSince = all[`quiet:${tabId}`];
    if (!quietSince) {
      await chrome.storage.session.set({ [`quiet:${tabId}`]: Date.now() });
      waiting = true;
    } else if (Date.now() - quietSince >= RELEASE_AFTER_MIN * 60000 - 5000) {
      await chrome.storage.session.remove(`quiet:${tabId}`);
      await releaseKeepAlive(tabId);
    } else {
      waiting = true;
    }
  }
  for (const k of Object.keys(all)) if (k.startsWith('quiet:') && live.has(Number(k.slice(6)))) await chrome.storage.session.remove(k);
  if (waiting) releaseSoon();
}

chrome.alarms?.onAlarm?.addListener((a) => {
  if (a.name === 'keep-check') checkHeld();
});

// ---------------------------------------------------------------- background mute

// Switching away from a tab that is recording mutes it, so two recordings
// do not play over each other. The recording is not affected: the captured
// audio is taken before the tab's mute. Only tabs muted here are unmuted.
// Settings, Recording, Mute while recording: off never mutes, "in the
// background" (the default) is this, "always" mutes from the start.
export async function tabActivated({ tabId, windowId }) {
  const key = `active:${windowId}`;
  const prev = await sessionValue(key);
  await chrome.storage.session.set({ [key]: tabId });
  const { mute } = (await getSettings()).rec;
  // A call is never silenced for going on in the background: it is being listened to.
  if (prev != null && callTabs().has(prev)) return unmuteIfOurs(tabId);
  if (mute === 'all' && liveTabs().has(tabId)) return; // stays muted while it records
  await unmuteIfOurs(tabId);
  if (mute === 'off') return;
  if (prev == null || prev === tabId || !liveTabs().has(prev)) return;
  await muteByUs(prev);
}

// The dock's mute button. A tab muted with it stays muted after its
// recording ends unless Settings, Recording says otherwise (rec.handMute:
// keep | unmute); unmuting with it also clears a mute RedDot set by itself.
export async function handMute(tabId, muted) {
  await chrome.tabs.update(tabId, { muted: !!muted }).catch(() => {});
  const hand = (await sessionValue('mutedByHand', [])).filter((t) => t !== tabId);
  await chrome.storage.session.set({ mutedByHand: muted ? [...hand, tabId] : hand });
  if (!muted) {
    const mutedByUs = await sessionValue('mutedByUs', []);
    if (mutedByUs.includes(tabId)) await chrome.storage.session.set({ mutedByUs: mutedByUs.filter((t) => t !== tabId) });
  }
  return { ok: true };
}

export async function handMuteEnded(tabId) {
  const hand = await sessionValue('mutedByHand', []);
  if (!hand.includes(tabId)) return;
  await chrome.storage.session.set({ mutedByHand: hand.filter((t) => t !== tabId) });
  if ((await getSettings()).rec.handMute === 'unmute') await chrome.tabs.update(tabId, { muted: false }).catch(() => {});
}

export async function unmuteIfOurs(tabId) {
  const mutedByUs = await sessionValue('mutedByUs', []);
  if (!mutedByUs.includes(tabId)) return;
  await chrome.storage.session.set({ mutedByUs: mutedByUs.filter((t) => t !== tabId) });
  const tab = await chrome.tabs.get(tabId).catch(() => null);
  const info = tab?.mutedInfo;
  if (info?.muted && info.reason === 'extension' && info.extensionId === chrome.runtime.id) {
    await chrome.tabs.update(tabId, { muted: false }).catch(() => {});
  }
}

// ---------------------------------------------------------------- go to a tab

export async function focusTab(tabId) {
  const tab = await chrome.tabs.update(tabId, { active: true }).catch(() => null);
  if (tab) await chrome.windows.update(tab.windowId, { focused: true }).catch(() => {});
  return !!tab;
}

// ---------------------------------------------------------------- continue

// Opens the page a recording was made on (the clip's own link when it had
// one) in a new tab. When that page loads, the agent is told which recording
// to look for and where it left off; it seeks there and records on.
// url: the link the user picked from the session's list; anything else
// (or nothing) takes the best one.
export async function continueSession(sessionId, pick = null) {
  const s = await store.getSession(sessionId);
  if (!s) return { error: 'gone' };
  const links = linkList(s.links || noteLinks(null, { page: s.pageUrl, video: s.link, start: s.pageUrl }));
  const url = links.find((x) => x.url === pick)?.url || links[0]?.url || s.link || s.pageUrl || s.key?.url;
  if (!url) return { error: 'no-url' };
  await store.patchSession(sessionId, { state: 'recording', closedAt: null });
  const tab = await chrome.tabs.create({ url, active: true });
  await chrome.storage.session.set({ [CONT(tab.id)]: { sessionId, seek: s.leftAt ?? null } });
  broadcast({ type: 'sessions-changed' });
  return { ok: true, tabId: tab.id };
}

export async function continueFor(tabId) {
  return sessionValue(CONT(tabId));
}

export async function continueDone(tabId, sessionId) {
  const c = await continueFor(tabId);
  if (c && c.sessionId === sessionId) await chrome.storage.session.remove(CONT(tabId));
}

// ---------------------------------------------------------------- tab closed

export async function tabClosed(tabId) {
  await chrome.storage.session.remove([KEEP(tabId), NEED(tabId), CONT(tabId), `quiet:${tabId}`]);
  const mutedByUs = await sessionValue('mutedByUs', []);
  if (mutedByUs.includes(tabId)) await chrome.storage.session.set({ mutedByUs: mutedByUs.filter((t) => t !== tabId) });
  chrome.runtime.sendMessage({ to: 'sink', op: 'release', tabId }).catch(() => {});
  for (const [id, a] of attached) if (a.tabId === tabId && a.method !== 'call') attached.delete(id);
  const all = await store.listSessions();
  let changed = false;
  for (const s of all) {
    if (s.tabId === tabId && s.state === 'recording' && s.method !== 'call') {
      await store.patchSession(s.id, { closedAt: Date.now() });
      changed = true;
    }
  }
  if (changed) broadcast({ type: 'sessions-changed' });
}
