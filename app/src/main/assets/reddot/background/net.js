// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Network rules (declarativeNetRequest session rules) that get the extension
// past two walls a site can put up:
//
// - Reading the picture. A page that plays a video from another site without
//   CORS gets a "tainted" element: its pixels cannot be read, so it cannot be
//   recorded. A rule adds the CORS answer the video host left out, for that
//   frame's requests in that tab only; the agent then reloads the video in
//   CORS mode at the same spot.
// - Hotlink checks. Many video hosts refuse a download that does not come
//   from their own page. A rule sends the page's address as the Referer on
//   the extension's own requests to that site while a direct copy runs.
//
// Rules are session rules: gone when the browser closes, removed sooner when
// the tab closes or the copy ends.

import { caps } from './caps.js';

const KEY = 'netRules'; // { [ruleId]: { tabId, kind, host } }
let chain = Promise.resolve();
const locked = (fn) => (chain = chain.then(fn, fn));

async function table() {
  return (await chrome.storage.session.get(KEY))[KEY] || {};
}

async function addRule(meta, rule) {
  if (!caps.dnr) return null;
  return locked(async () => {
    const rules = await chrome.declarativeNetRequest.getSessionRules();
    const known = await table();
    const same = Object.entries(known).find(([, m]) => m.tabId === meta.tabId && m.kind === meta.kind && m.host === meta.host && m.value === meta.value);
    if (same && rules.some((r) => r.id === Number(same[0]))) {
      same[1].users = (same[1].users || 1) + 1;
      await chrome.storage.session.set({ [KEY]: known });
      return Number(same[0]);
    }
    const id = rules.reduce((n, r) => Math.max(n, r.id), 0) + 1;
    await chrome.declarativeNetRequest.updateSessionRules({ addRules: [{ id, priority: 1, ...rule }] });
    known[id] = meta;
    await chrome.storage.session.set({ [KEY]: known });
    return id;
  });
}

// Two copies from one site share a rule: it goes with its last user.
export async function dropRules(ids, { all = false } = {}) {
  const list = (ids || []).filter((id) => Number.isInteger(id));
  if (!list.length || !caps.dnr) return;
  return locked(async () => {
    const known = await table();
    const gone = [];
    for (const id of list) {
      if (!all && known[id]?.users > 1) known[id].users -= 1;
      else {
        delete known[id];
        gone.push(id);
      }
    }
    if (gone.length) await chrome.declarativeNetRequest.updateSessionRules({ removeRuleIds: gone }).catch(() => {});
    await chrome.storage.session.set({ [KEY]: known });
  });
}

export async function dropTabRules(tabId) {
  const known = await table();
  await dropRules(Object.entries(known).filter(([, m]) => m.tabId === tabId).map(([id]) => Number(id)), { all: true });
}

// Reloading the extension forgets the table but keeps the rules: one left over
// would go on naming a page that is long gone.
if (caps.dnr)
  locked(async () => {
    const known = await table();
    const stray = (await chrome.declarativeNetRequest.getSessionRules()).map((r) => r.id).filter((id) => !known[id]);
    if (stray.length) await chrome.declarativeNetRequest.updateSessionRules({ removeRuleIds: stray });
  }).catch(() => {});

const hostOf = (url) => {
  try {
    return new URL(url).hostname;
  } catch {
    return '';
  }
};

// CORS for the media one frame (origin) of one tab requests. Scoped to that
// frame's own requests so other frames' answers are left alone.
export async function allowReading(tabId, origin) {
  const host = hostOf(origin);
  if (!host || tabId == null || tabId < 0) return null;
  return addRule(
    { tabId, kind: 'cors', host, value: origin },
    {
      action: {
        type: 'modifyHeaders',
        responseHeaders: [
          { header: 'Access-Control-Allow-Origin', operation: 'set', value: origin },
          { header: 'Access-Control-Allow-Credentials', operation: 'set', value: 'true' },
          { header: 'Access-Control-Expose-Headers', operation: 'set', value: 'Content-Length, Content-Range, Accept-Ranges' },
        ],
      },
      condition: { tabIds: [tabId], initiatorDomains: [host], resourceTypes: ['media'] },
    },
  );
}

// The part of a host's name that all servers of one site share
// (v16-webapp.tiktok.com -> tiktok.com); an address made of numbers as it is.
export function siteOf(url) {
  const host = hostOf(url);
  const parts = host.split('.');
  if (parts.length < 3 || /^[\d.]+$/.test(host) || host.includes(':')) return host;
  const two = /^(co|com|net|org|ac|edu|gov)$/.test(parts.at(-2)) && parts.at(-1).length === 2;
  return parts.slice(two ? -3 : -2).join('.');
}

// The page's address as Referer on the extension's own requests (the sink's
// fetches; the browser's downloads take no rule) to the video's site. The
// whole site, and every address given: one server often sends the request on
// to another, and it is that one that asks (TikTok). kind keeps a probe's
// rule apart from a running copy's, so ending one never takes it from the other.
export async function sendReferrer(urls, referrer, kind = 'referer') {
  const sites = [...new Set([urls].flat().map(siteOf).filter(Boolean))].sort();
  if (!sites.length || !/^https?:/.test(referrer || '')) return null;
  // Referer only: the page's own video element sends no Origin on a GET,
  // and an unexpected one can get a request refused.
  const headers = [{ header: 'Referer', operation: 'set', value: referrer }];
  return addRule(
    { tabId: chrome.tabs.TAB_ID_NONE, kind, host: sites.join(' '), value: referrer },
    {
      action: { type: 'modifyHeaders', requestHeaders: headers },
      condition: { requestDomains: sites, tabIds: [chrome.tabs.TAB_ID_NONE] },
    },
  );
}
