// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Live calls: which pages are known to hold them, and what one is called.
// "Call" is any of them: a class, a meeting, a group or a 1-to-1 call. RedDot
// never guesses which, so no name ever says so.

import { fileBase, siteOf } from './names.js';

const KNOWN = [
  'zoom.us', 'zoom.com', 'meet.google.com', 'teams.microsoft.com', 'teams.live.com', 'teams.cloud.microsoft',
  'messenger.com', 'facebook.com', 'instagram.com', 'discord.com', 'webex.com', 'whereby.com', 'meet.jit.si',
  'app.slack.com', 'web.telegram.org', 'web.whatsapp.com', 'app.gather.town', 'bigbluebutton.org', 'meet.zoho.com',
];
const within = (host, site) => host === site || host.endsWith(`.${site}`);
const hostOf = (url) => {
  try {
    return new URL(url).hostname;
  } catch {
    return '';
  }
};

// On these a call the user only listens to is still a call. Anywhere else one
// counts once the user's own sound goes out too: many sites play plain video
// over the same kind of connection.
export const knownSite = (url) => KNOWN.some((s) => within(hostOf(url), s));

// Zoom draws its calls by itself, with nothing for the page to show, so there
// the address is the sign.
export function callAddress(url) {
  try {
    const u = new URL(url);
    return (within(u.hostname, 'zoom.us') || within(u.hostname, 'zoom.com')) && /^\/wc\/(\d{6,}\b|(join|start)\/\d{6,})/.test(u.pathname);
  } catch {
    return false;
  }
}

// Where the page's right-click menu offers "Record this call" from the start.
export const MENU_PAGES = KNOWN.map((s) => (s === 'zoom.us' || s === 'zoom.com' ? `*://*.${s}/wc/*` : s === 'facebook.com' ? '*://*.facebook.com/groupcall/*' : `*://*.${s}/*`));

// ------------------------------------------------------------ names

const clean = (s) => String(s || '').replace(/\s+/g, ' ').trim();
const BRAND = '(?:google meet|meet|zoom|zoom workplace|microsoft teams|teams|messenger|facebook|instagram|discord|cisco webex|webex|whereby|jitsi meet|slack|telegram|whatsapp)';
const ENDS = new RegExp(`\\s*[|\\-–—•·]\\s*${BRAND}\\s*$`, 'i');
const LEADS = new RegExp(`^${BRAND}\\s*[|\\-–—•·:]\\s*`, 'i');
// What a page is titled when it has nothing to say: the site, or that it is a
// call. A meeting's code says nothing to a person either.
const EMPTY = new RegExp(`^(?:${BRAND}(?: (?:web client|call|meeting|video call|room|app))?|(?:incoming |ongoing )?(?:video |audio |voice |group |live )*(?:call|meeting|chat|room)|launch meeting|join(?: meeting| call)?|home|chats?|calls?|untitled|loading\\W*|[a-z]{3}-[a-z]{4}-[a-z]{3}|[\\d\\s-]+)$`, 'i');

// The call's own title from its tab's, or '' when the tab only names the site.
export function callTitle(title, url = '') {
  let t = clean(title).replace(/^\(\d+\+?\)\s*/, '').replace(/^[●•🔴🔊🔇]\s*/u, '');
  for (let was = ''; was !== t; ) {
    was = t;
    if (EMPTY.test(t)) return '';
    t = clean(t.replace(ENDS, '').replace(LEADS, ''));
  }
  const site = siteOf(url);
  return !t || EMPTY.test(t) || t.toLowerCase() === site.toLowerCase() || /^https?:|^[\w.-]+\.[a-z]{2,}\//i.test(t) ? '' : t.slice(0, 140);
}

// Its name (what the cards say) and its file's, without the ending. Typed
// wins, then the tab's own title, else the parts picked in Settings for
// things without a name. The length is known once it has ended.
export function callNames(save, { typed = '', title = '', site = '', at, duration = null, shape = null, page = '' }) {
  const own = typed || title;
  const info = { name: own, site: site || 'app call', at, duration, width: shape?.w, height: shape?.h, page };
  const file = fileBase(own ? save.named : save.unnamed, info);
  return { name: own || file, file, unnamed: !own };
}

export const callLabel = (s) => (s.unnamed || !s.name ? (s.site ? `Call on ${s.site}` : 'Call in an app') : s.name);
