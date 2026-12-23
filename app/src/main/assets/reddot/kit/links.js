// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Where a recording can be found again. Each session keeps at most one link
// of each kind, updated while it records, so "continue where you left off"
// can offer every way back without the list growing:
//
//   video   the video's own address (its post, its watch page)
//   page    the page it was playing on, as last seen (follows the user as
//           they scroll into a feed or open a thread)
//   start   the page it was playing on when recording began
//   site    the site itself (derived, never stored)
//   player  the embedded player's own address, when it played in a frame
//           (last: on its own it is often just the video host)

export const LINK_LABELS = {
  video: "The video's own post",
  page: 'The page you were on',
  start: 'Where you started',
  site: 'The site',
  player: 'The embedded player',
};
const ORDER = ['video', 'page', 'start', 'site', 'player'];
const MAX = 5;

const web = (u) => (typeof u === 'string' && /^https?:\/\//i.test(u) ? u : null);

// Merge what was just seen into the stored links. Empty values never erase
// a link already known; `start` is set once.
export function noteLinks(links, seen = {}) {
  const out = { ...(links || {}) };
  for (const kind of ['video', 'page', 'player']) {
    const u = web(seen[kind]);
    if (u) out[kind] = u;
  }
  const start = web(seen.start);
  if (start && !out.start) out.start = start;
  return out;
}

const siteOf = (u) => {
  try {
    const x = new URL(u);
    return `${x.protocol}//${x.host}/`;
  } catch {
    return null;
  }
};

// Same place, written differently: no fragment, no trailing slash.
const norm = (u) => u.replace(/#.*$/, '').replace(/\/+$/, '').toLowerCase();

// The links to offer, best first, each address once.
export function linkList(links) {
  const l = links || {};
  const all = { ...l, site: siteOf(l.page || l.start || l.video || '') };
  const out = [];
  const seen = new Set();
  for (const kind of ORDER) {
    const url = web(all[kind]);
    if (!url || seen.has(norm(url))) continue;
    seen.add(norm(url));
    out.push({ kind, label: LINK_LABELS[kind], url });
    if (out.length >= MAX) break;
  }
  return out;
}

// The page a copied video is remembered by. The player's own address is used
// only when it is on the tab's site: an embedded player's is just a video host.
export function savedFrom(tabUrl, playerUrl) {
  const tab = web(tabUrl);
  const player = web(playerUrl);
  if (!tab || !player) return tab || player;
  const site = (u) => new URL(u).hostname.replace(/^www\./i, '').toLowerCase();
  const [a, b] = [site(tab), site(player)];
  return a === b || a.endsWith(`.${b}`) || b.endsWith(`.${a}`) ? player : tab;
}

// How an address reads in a narrow menu: no scheme, no "www.", no slash.
export function shortUrl(u) {
  return String(u || '')
    .replace(/^https?:\/\//i, '')
    .replace(/^www\./i, '')
    .replace(/\/$/, '');
}
