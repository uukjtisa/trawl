// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Names for videos on sites that say who posted a clip and what it is, in
// places the generic search cannot reach (a TikTok caption sits beside the
// player, not above it; a YouTube title is far from the player).
//
// Each rule returns { name, who } or null. Selectors are the sites' own test
// hooks (data-e2e, data-testid), element names and attributes, which change
// far less often than their generated class names. A rule that finds nothing
// falls back to the generic search in describe.js.

const clean = (s) => String(s || '').replace(/\s+/g, ' ').trim();
const text = (el) => clean(el?.textContent);

// "Some title | Messenger" -> "Some title"; "(3) Inbox" -> "Inbox".
const SITE_SUFFIX = /\s*[|\-–—•·/]\s*(YouTube|TikTok|X|Twitter|Facebook|Instagram|Messenger|Reddit|Vimeo|Twitch|Dailymotion|Bilibili)\s*$/i;
// A page title that names the site, not a video: the bare name, the name
// with its slogan ("TikTok - Make Your Day"), or a feed's own title (a feed
// is titled for itself, whatever it is playing). TikTok never titles the page
// for the clip on screen in a feed, and its address already reads like the
// clip's own; the caption is what names those.
const SITE_ONLY = /^(youtube|tiktok|x|twitter|facebook|instagram|reddit|vimeo|twitch|dailymotion|bilibili|home|watch|explore|for you|following)$/i;
const SITE_LED = /^([a-z]+)\s*[|\-–—•·:]\s/i;
const FEED_HOST = /(^|\.)(youtube|twitter|x|facebook|instagram|reddit)\.com$/;
const FEED_PATH = /^\/(home|explore|foryou|following|reels|shorts|feed\/[a-z]+|watch|r\/(all|popular))?\/?$/i;
export function siteTitle(title, { hostname = '', pathname = '', search = '' } = {}) {
  const t = clean(title);
  if (SITE_ONLY.test(t)) return true;
  const led = SITE_LED.exec(t)?.[1].toLowerCase();
  if (led && hostname.split('.').slice(0, -1).includes(led)) return true;
  if (/(^|\.)tiktok\.com$/.test(hostname)) return true;
  return FEED_HOST.test(hostname) && FEED_PATH.test(pathname) && !/[?&]v=/.test(search);
}

export const stripSite = (t) => clean(String(t || '').replace(/^\(\d+\+?\)\s*/, '').replace(SITE_SUFFIX, ''));

// A caption made short enough for a file name: trailing hashtags and
// mentions go, and it is cut at a word, not mid-word.
export function shortCaption(s, max = 80) {
  let t = clean(s);
  const bare = clean(t.replace(/(\s*[#@][\p{L}\p{N}_.]+)+\s*$/u, ''));
  if (bare.length >= 4) t = bare;
  if (t.length <= max) return t;
  const cut = t.slice(0, max);
  const at = cut.lastIndexOf(' ');
  return `${(at > max * 0.6 ? cut.slice(0, at) : cut).replace(/[\s,.;:!?-]+$/, '')}…`;
}

const handle = (s) => {
  const m = /@[\p{L}\p{N}_.]{2,}/u.exec(String(s || ''));
  return m ? m[0] : '';
};

const up = (node) => node.parentElement || (node.getRootNode?.() instanceof ShadowRoot ? node.getRootNode().host : null);
const holdsOthers = (node) => (node.querySelectorAll?.('video').length || 0) > 1;

// The nearest container around the video that holds `sel` and no other
// player: the clip's own post or feed item.
function around(v, sel, depth = 14) {
  let node = v;
  for (let i = 0; i < depth; i++) {
    node = up(node);
    if (!node || node === document.body) return null;
    if (holdsOthers(node)) return null;
    if (node.querySelector?.(sel)) return node;
  }
  return null;
}

const join = (who, what) => (who && what ? `${who} · ${what}` : what || who || '');

// Shown on screen (a single-page site keeps the last page's parts in the DOM,
// hidden, after it navigates: reading them gave every preview on YouTube's
// home the title of the video watched before).
const visible = (el) => {
  if (!el || !el.isConnected) return false;
  const r = el.getBoundingClientRect();
  if (r.width < 1 || r.height < 1) return false;
  const cs = getComputedStyle(el);
  return cs.visibility !== 'hidden' && cs.display !== 'none';
};
const firstVisible = (root, sel) => [...(root || document).querySelectorAll(sel)].find(visible) || null;

// The feed item a video is drawn over: YouTube's hover preview is one shared
// player laid on top of the thumbnail, outside the item's own elements, so
// the item is found by where the video is.
function itemUnder(v, sel) {
  const r = v.getBoundingClientRect();
  if (r.width < 2 || r.height < 2) return null;
  const cx = r.left + r.width / 2;
  const cy = r.top + r.height / 2;
  let best = null;
  let bestArea = Infinity;
  for (const el of document.querySelectorAll(sel)) {
    const b = el.getBoundingClientRect();
    if (cx < b.left || cx > b.right || cy < b.top || cy > b.bottom) continue;
    const area = b.width * b.height;
    if (area > 0 && area < bestArea) {
      best = el;
      bestArea = area;
    }
  }
  return best;
}

const YT_ITEMS = [
  'ytd-rich-item-renderer', 'ytd-video-renderer', 'ytd-grid-video-renderer', 'ytd-compact-video-renderer',
  'ytd-playlist-video-renderer', 'yt-lockup-view-model', 'ytd-reel-item-renderer', 'ytm-shorts-lockup-view-model',
  'ytm-shorts-lockup-view-model-v2', 'ytm-rich-item-renderer', 'ytm-video-with-context-renderer', 'ytm-compact-video-renderer',
].join(', ');
const YT_ITEM_TITLE = '#video-title, a#video-title-link, yt-formatted-string#video-title, .yt-lockup-metadata-view-model-wiz__title, .yt-lockup-metadata-view-model__title, h3 a, h3, .media-item-headline, .shortsLockupViewModelHostOutsideMetadataTitle, .shortsLockupViewModelHostMetadataTitle, [class*="ShortsLockup"] h3';
const YT_ITEM_WHO = 'ytd-channel-name a, #channel-name a, a[href^="/@"], .yt-content-metadata-view-model-wiz__metadata-text a, .yt-content-metadata-view-model__metadata-text a';
const YT_SHORT_TITLE = 'yt-shorts-video-title-view-model h2, yt-shorts-video-title-view-model, .ytShortsVideoTitleViewModelShortsVideoTitle, #shorts-title, h2.title, h2';
const YT_SHORT_WHO = '.ytReelChannelBarViewModelChannelName, ytd-channel-name, yt-reel-channel-bar-view-model a, a[href^="/@"]';
const YT_WATCH_TITLE = 'ytd-watch-metadata h1, h1.ytd-watch-metadata, #title h1, .slim-video-information-title, ytm-slim-video-metadata-section-renderer h2';
const YT_WATCH_WHO = 'ytd-watch-metadata #channel-name a, #owner #channel-name a, ytm-slim-owner-renderer a, .slim-owner-channel-name';

const RULES = [
  {
    host: /(^|\.)tiktok\.com$/,
    find(v, main) {
      const DESC = '[data-e2e="video-desc"], [data-e2e="browse-video-desc"], [data-e2e$="-video-desc"]';
      const WHO = '[data-e2e="video-author-uniqueid"], [data-e2e="browse-username"], [data-e2e$="author-uniqueid"]';
      const unit = around(v, `${DESC}, ${WHO}`);
      let what = text(unit?.querySelector(DESC));
      let who = text(unit?.querySelector(WHO));
      if (!what && main) {
        what = text(document.querySelector(DESC));
        who = who || text(document.querySelector(WHO));
      }
      if (!who) who = handle(decodeURIComponent(location.pathname));
      if (who && !who.startsWith('@')) who = `@${who}`;
      return { name: join(who, shortCaption(what)), who };
    },
  },
  {
    host: /(^|\.)(x|twitter)\.com$/,
    find(v, main) {
      // The post the video sits in. A quoted post inside it has its own
      // article (or quote box): the video belongs to the innermost one.
      let post = v.closest('article');
      // The media viewer (/status/<id>/video/1) shows the video outside any
      // post: the post is the one the address names.
      if (!post && main) {
        const id = /\/status\/(\d+)/.exec(location.pathname)?.[1];
        if (id) post = [...document.querySelectorAll('article')].find((a) => a.querySelector(`a[href*="/status/${id}"]`)) || null;
      }
      if (!post || holdsOthers(post)) return null;
      const quote = v.closest('[role="link"][tabindex], div[aria-labelledby]');
      const scope = quote && post.contains(quote) && quote.querySelector('[data-testid="User-Name"]') ? quote : post;
      const who = handle(text(scope.querySelector('[data-testid="User-Name"]'))) || handle(text(post.querySelector('[data-testid="User-Name"]')));
      const what = text(scope.querySelector('[data-testid="tweetText"]')) || text(post.querySelector('[data-testid="tweetText"]'));
      return { name: join(who, shortCaption(what)), who };
    },
  },
  {
    host: /(^|\.)instagram\.com$/,
    find(v) {
      const post = v.closest('article') || around(v, 'h1');
      if (!post || holdsOthers(post)) return null;
      let who = '';
      for (const a of post.querySelectorAll('a[href]')) {
        const m = /^\/([A-Za-z0-9._]{2,30})\/?$/.exec(new URL(a.href, location.href).pathname);
        if (m && !['explore', 'reels', 'reel', 'p', 'stories', 'accounts'].includes(m[1])) {
          who = `@${m[1]}`;
          break;
        }
      }
      return { name: join(who, shortCaption(text(post.querySelector('h1')))), who };
    },
  },
  {
    host: /(^|\.)youtube\.com$/,
    find(v, main) {
      const path = location.pathname;
      // Shorts: the clip on screen now (the player is reused for every swipe).
      if (path.startsWith('/shorts/')) {
        const reel =
          v.closest('ytd-reel-video-renderer, ytm-reel-player-overlay-renderer, ytm-shorts-player-renderer') ||
          firstVisible(document, 'ytd-reel-video-renderer[is-active]') ||
          itemUnder(v, 'ytd-reel-video-renderer, ytm-reel-player-overlay-renderer');
        if (reel) {
          const what = text(firstVisible(reel, YT_SHORT_TITLE) || reel.querySelector(YT_SHORT_TITLE));
          const who = handle(text(firstVisible(reel, YT_SHORT_WHO) || reel.querySelector(YT_SHORT_WHO)));
          if (what || who) return { name: join(who, shortCaption(what)), who };
        }
      }
      // A preview in a feed, the home page or search: the item under it.
      const item = v.closest(YT_ITEMS) || itemUnder(v, YT_ITEMS);
      if (item && !(path === '/watch' && main)) {
        const what = text(item.querySelector(YT_ITEM_TITLE)) || clean(item.querySelector('a#video-title-link, a#thumbnail, a[href*="/watch"], a[href*="/shorts/"]')?.getAttribute('title'));
        const who = text(item.querySelector(YT_ITEM_WHO));
        if (what) return { name: shortCaption(what, 120), who };
      }
      // The watch page: only while it is the page shown (its title stays in
      // the DOM, hidden, after leaving it).
      if (!main || path !== '/watch') return null;
      const what = text(firstVisible(document, YT_WATCH_TITLE));
      const who = text(firstVisible(document, YT_WATCH_WHO));
      return what ? { name: what, who } : null;
    },
  },
  {
    host: /(^|\.)reddit\.com$/,
    find(v) {
      let node = v;
      for (let i = 0; i < 20 && node; i++) {
        if (node.tagName === 'SHREDDIT-POST') {
          const who = node.getAttribute('author') ? `u/${node.getAttribute('author')}` : '';
          return { name: shortCaption(clean(node.getAttribute('post-title'))), who };
        }
        node = up(node);
      }
      return null;
    },
  },
  {
    host: /(^|\.)facebook\.com$/,
    find(v) {
      const MSG = '[data-ad-preview="message"], [data-ad-comet-preview="message"]';
      const post = v.closest('[role="article"]') || around(v, MSG);
      if (!post || holdsOthers(post)) return null;
      const who = text(post.querySelector('[data-ad-rendering-role="profile_name"], h2 a, h3 a, strong a'));
      return { name: join(who, shortCaption(text(post.querySelector(MSG)))), who };
    },
  },
];

export function siteName(v, main) {
  const host = location.hostname;
  for (const rule of RULES) {
    if (!rule.host.test(host)) continue;
    try {
      const got = rule.find(v, main);
      if (got && (got.name || got.who)) return got;
    } catch {
      /* the site changed its page; fall back to the generic search */
    }
    return null;
  }
  return null;
}
