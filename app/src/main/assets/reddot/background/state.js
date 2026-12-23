// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// State shared by the service worker's modules. Memory only: the worker can
// be stopped at any time, so whatever must outlive that (jobs, pending
// downloads, tombstones, held tabs) lives in chrome.storage.session instead.

import { sinkInTab } from './caps.js';

export const attached = new Map(); // sessionId -> { port, tabId, frameId }
export const writes = new Map(); // sessionId -> promise chain, keeps writes in arrival order

export function enqueue(sessionId, fn) {
  const next = (writes.get(sessionId) || Promise.resolve()).then(fn).catch((e) => console.warn('[RedDot] write', e));
  writes.set(sessionId, next);
  return next;
}

// Wait for a session's queued writes, but never forever: a stuck write must
// not hold up a save or a discard.
export function settle(sessionId, ms = 3000) {
  return Promise.race([writes.get(sessionId) || Promise.resolve(), new Promise((r) => setTimeout(r, ms))]);
}

export function broadcast(msg) {
  chrome.runtime.sendMessage(msg).catch(() => {});
}

// Tabs whose picture is being filmed: these have to keep drawing. What is
// caught comes in whether the tab draws or not.
export function filmedTabs() {
  return new Set([...attached.values()].filter((a) => a.method !== 'catch' && a.method !== 'call').map((a) => a.tabId));
}

// Tabs whose live call is being recorded (calls.js). Never muted or captured
// a second time by what looks after the others.
export function callTabs() {
  return new Set([...attached.values()].filter((a) => a.method === 'call' && a.tabId != null).map((a) => a.tabId));
}

export function liveTabs() {
  return new Set([...attached.values()].map((a) => a.tabId));
}

export async function sessionValue(key, fallback = null) {
  return (await chrome.storage.session.get(key))[key] ?? fallback;
}

// The offscreen sink: builds MP4s (blob URLs) and holds tab captures that
// keep background tabs rendering (user media).
let creating = null;
export async function ensureSink() {
  if (sinkInTab()) return ensureSinkTab();
  const existing = await chrome.runtime.getContexts({ contextTypes: ['OFFSCREEN_DOCUMENT'] });
  if (existing.length) return;
  if (!creating) {
    creating = chrome.offscreen
      .createDocument({
        url: 'sink/sink.html',
        reasons: ['BLOBS', 'USER_MEDIA', 'DISPLAY_MEDIA'],
        justification: 'Builds recorded video into MP4 files, records a call from its tab or window, and keeps a recording tab drawing while it is in the background.',
      })
      .finally(() => {
        creating = null;
      });
  }
  await creating;
}

// The sink as a background tab (see caps.js): opened once, found again by
// the id kept in session storage, ready once it answers a ping.
const SINK_TAB = 'sinkTab';
const ping = () => chrome.runtime.sendMessage({ to: 'sink', op: 'ping' }).then((r) => !!r?.ok, () => false);
let openingTab = null;
async function ensureSinkTab() {
  if (await ping()) return;
  if (!openingTab) {
    openingTab = (async () => {
      const id = await sessionValue(SINK_TAB);
      const known = id != null ? await chrome.tabs.get(id).catch(() => null) : null;
      if (!known) {
        const tab = await chrome.tabs.create({ url: chrome.runtime.getURL('sink/sink.html?tab=1'), active: false });
        await chrome.storage.session.set({ [SINK_TAB]: tab.id });
      }
      for (let i = 0; i < 50 && !(await ping()); i++) await new Promise((r) => setTimeout(r, 100));
    })().finally(() => {
      openingTab = null;
    });
  }
  await openingTab;
}
