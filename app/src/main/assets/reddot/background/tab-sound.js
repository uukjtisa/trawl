// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Recording a tab's sound for one sound player's card (sink/tab-sound.js
// does it). Pressed for on the card: Continue anyway on locked music, or
// Record the tab's sound when the page's sound can't be read.
//
// The browser hands out a tab's sound only after a click on RedDot itself
// (the icon, its menu or its shortcut), never after a click in a page. Then
// the icon says GO in that tab, as it does for Record call, and the click on
// it starts the recording.

import * as store from './store.js';
import { attached, broadcast, ensureSink, sessionValue } from './state.js';
import { getSettings } from '../kit/settings.js';
import { siteOf } from '../kit/names.js';
import { tokens } from '../kit/tokens.js';
import { makeRoom } from './tabs.js';
import { startSave } from './jobs.js';

const WAIT = (tabId) => `soundwait:${tabId}`;
const WAIT_MS = 120000;
const SHORT = 1; // seconds: less than this is no recording
const live = new Map(); // sessionId -> { tabId, cardKey }

const toSink = (msg) => chrome.runtime.sendMessage({ to: 'sink', ...msg }).catch((e) => ({ ok: false, error: String(e?.message || e) }));

// card: { key, name, file, tags: { artist, album, cover }, output, link }
export async function startTabSound({ tabId, card }) {
  if (!chrome.tabCapture?.getMediaStreamId) return { error: 'This browser can’t record a tab’s sound.' };
  for (const [, r] of live) if (r.tabId === tabId) return { error: 'This tab’s sound is already being recorded.' };
  await ensureSink();
  await makeRoom(tabId);
  let streamId;
  try {
    streamId = await chrome.tabCapture.getMediaStreamId({ targetTabId: tabId });
  } catch (e) {
    const why = String(e?.message || e);
    if (/active stream/i.test(why)) return { error: 'Something else is already recording this tab.' };
    if (!/invoked/i.test(why)) return { error: why };
    await chrome.storage.session.set({ [WAIT(tabId)]: { tabId, card, at: Date.now() } });
    chrome.action.setBadgeText({ tabId, text: 'GO' }).catch(() => {});
    chrome.action.setBadgeBackgroundColor({ tabId, color: tokens.color.stall }).catch(() => {});
    broadcast({ type: 'tab-sound', tabId, waiting: true, cardKey: card.key });
    return { needClick: true };
  }
  await unwait(tabId);
  const tab = await chrome.tabs.get(tabId);
  const session = {
    id: crypto.randomUUID(),
    created: Date.now(),
    state: 'recording',
    method: 'tab', // the tab's sound, recorded in the sink
    key: { host: siteOf(tab.url), url: tab.url, tab: true },
    title: card.name || tab.title || 'sound',
    name: card.name || '',
    file: card.file || '',
    unnamed: !card.name,
    seen: Date.now(),
    link: card.link || tab.url,
    pageUrl: tab.url,
    links: [],
    thumb: null,
    output: card.output === 'mp3' ? 'mp3' : 'audio',
    tags: { artist: String(card.tags?.artist || ''), album: String(card.tags?.album || ''), cover: String(card.tags?.cover || '') },
    tabId,
    cardKey: card.key, // the card it belongs to, which the sink names in its status
    out: null,
    video: null,
    audio: null,
    runs: [],
    stalls: [],
    fp: {},
    savedRecorded: 0,
  };
  await store.putSession(session);
  const got = await toSink({ op: 'sound-open', session, tabId, streamId });
  if (!got?.ok) {
    await store.deleteSession(session.id);
    return { error: got?.error || 'The browser refused to share this tab’s sound.' };
  }
  live.set(session.id, { tabId, cardKey: card.key });
  attached.set(session.id, { port: null, tabId, frameId: 0, method: 'tab' });
  broadcast({ type: 'sessions-changed' });
  broadcast({ type: 'tab-sound', tabId, waiting: false, cardKey: card.key, sessionId: session.id });
  return { ok: true, sessionId: session.id };
}

// The click the browser wanted. True when a tab-sound recording waited for it.
export const soundWaiting = async (tabId) => !!(await sessionValue(WAIT(tabId)));

export async function tabSoundClick(tabId) {
  const wait = await sessionValue(WAIT(tabId));
  if (!wait) return false;
  await unwait(tabId);
  if (Date.now() - wait.at > WAIT_MS) return false;
  const r = await startTabSound(wait);
  if (!r.ok) broadcast({ type: 'tab-sound', tabId, waiting: false, cardKey: wait.card?.key, error: r.error || '' });
  return true;
}

export async function cancelTabSound(tabId) {
  await unwait(tabId);
  broadcast({ type: 'tab-sound', tabId, waiting: false });
  return { ok: true };
}

async function unwait(tabId) {
  await chrome.storage.session.remove(WAIT(tabId)).catch(() => {});
  chrome.action.setBadgeText({ tabId, text: null }).catch(() => {});
}

// What a tab's dock asks about: is one waiting for its click, which card is recorded.
export async function tabSoundInfo(tabId) {
  const wait = await sessionValue(WAIT(tabId));
  const waiting = !!wait && Date.now() - wait.at < WAIT_MS;
  const rec = [...live].filter(([, r]) => r.tabId === tabId).map(([sessionId, r]) => ({ sessionId, cardKey: r.cardKey }));
  return { waiting, cardKey: waiting ? wait.card?.key || null : null, live: rec };
}

// Save now, or Stop, from its card.
export async function tabSoundAct({ sessionId, act }) {
  if (act === 'save') {
    await startSave(sessionId, {});
    return { ok: true };
  }
  return toSink({ op: 'sound-act', sessionId, act });
}

// The sink says it ended: what was recorded is saved.
export async function tabSoundEnded({ sessionId, why, recorded }) {
  live.delete(sessionId);
  attached.delete(sessionId);
  const s = await store.getSession(sessionId);
  if (!s || !(recorded > SHORT)) {
    if (s) await store.deleteSession(sessionId);
  } else {
    await store.patchSession(sessionId, { state: 'stopped', closedAt: Date.now() });
    const set = await getSettings();
    if (why !== 'full' && why !== 'storage' && set.save.auto !== false) await startSave(sessionId, { finish: true });
  }
  broadcast({ type: 'sessions-changed' });
}

// Its status, on to the dock of its tab. The worker may have slept since it
// began: the sink's word is enough to know it again.
export function tabSoundStatus(st) {
  if (st.state !== 'stopped' && !live.has(st.sessionId)) {
    live.set(st.sessionId, { tabId: st.tabId, cardKey: st.cardKey });
    attached.set(st.sessionId, { port: null, tabId: st.tabId, frameId: 0, method: 'tab' });
  }
  broadcast({ type: 'sound-status', ...st });
}
