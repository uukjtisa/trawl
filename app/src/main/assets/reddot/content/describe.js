// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// What the agent knows about each <video> on the page: where it is, how much
// of it is on screen, a name a person recognises, the clip's own address,
// a thumbnail and a picture fingerprint. The dock builds its cards from this.
// Players with sound and no picture (<audio>, `new Audio()`, a <video> with
// no picture track) are described too, with audio: true, the page's player
// details (title, artist, album) and its cover.

import { videoKey, dHash } from '../kit/names.js';
import { CLIP_PATH, classify } from '../kit/shapes.js';
import { idTokens, mediaId } from '../kit/media-id.js';
import { tokens } from '../kit/tokens.js';
import { siteName, siteTitle, stripSite } from './site-names.js';
import { quietedByUs } from './quieted.js';

const ids = new WeakMap();
let nextId = 1;
export const idOf = (v) => {
  if (!ids.has(v)) ids.set(v, nextId++);
  return ids.get(v);
};

// One walk of the page (and its shadow roots) finds both kinds of player;
// what it found is kept until the next task, since one tick asks for videos
// and sound in turn.
let found = null;
function players() {
  if (found) return found;
  const video = [...document.querySelectorAll('video')];
  const audio = [...document.querySelectorAll('audio')];
  const walk = (root) => {
    for (const el of root.querySelectorAll('*')) {
      if (el.shadowRoot) {
        video.push(...el.shadowRoot.querySelectorAll('video'));
        audio.push(...el.shadowRoot.querySelectorAll('audio'));
        walk(el.shadowRoot);
      }
    }
  };
  walk(document);
  found = { video, audio };
  setTimeout(() => (found = null), 0);
  return found;
}

export const allVideos = () => [...players().video];

// Sound players: <audio> on the page (shadow roots too), and the ones that
// play without ever being added to it (media-page.js hands those over).
const offPage = new Set(); // WeakRef<HTMLMediaElement>
document.addEventListener(
  'reddot-media!',
  (e) => {
    const el = e.relatedTarget;
    if (el instanceof HTMLMediaElement && ![...offPage].some((r) => r.deref() === el)) offPage.add(new WeakRef(el));
  },
  true,
);
document.dispatchEvent(new CustomEvent('reddot-media?'));

export function allAudio() {
  const out = [...players().audio];
  for (const r of offPage) {
    const el = r.deref();
    if (!el) offPage.delete(r);
    else if (!el.isConnected && !out.includes(el)) out.push(el);
  }
  return out;
}

// Every player RedDot can make a card of: videos first, then sound.
export const allMedia = () => [...allVideos(), ...allAudio()];

// Sound with no picture: an <audio>, or a <video> whose stream has no
// picture track (its size is known once its details have loaded).
export const isAudio = (v) => v instanceof HTMLAudioElement || (v.readyState >= 1 && !v.videoWidth && !!v.currentSrc);

export function findVideo(id) {
  return allMedia().find((v) => idOf(v) === id) || null;
}

// ------------------------------------------------------------ geometry

function visibleFraction(r) {
  const area = r.width * r.height;
  if (area <= 0) return 0;
  const w = Math.max(0, Math.min(r.right, innerWidth) - Math.max(r.left, 0));
  const h = Math.max(0, Math.min(r.bottom, innerHeight) - Math.max(r.top, 0));
  return (w * h) / area;
}

const up = (node) => node.parentElement || (node.getRootNode?.() instanceof ShadowRoot ? node.getRootNode().host : null);

// ------------------------------------------------------------ name + link

const holdsOthers = (node) => (node.querySelectorAll?.('video').length || 0) > 1;

const GENERIC = /^(video|videos|player|video player|media|media player|.*\bplayer)$/i;
const clean = (s) => String(s || '').replace(/\s+/g, ' ').trim().slice(0, 140);

// The page's main video is the biggest one that is mostly on screen.
let mainVideo = null;

// Player chrome is not a name: a heading or label made only of control
// words ("Playback settings", "Video player", "Volume", "Picture in
// picture") belongs to the player's own menus. A real title has at least
// one word outside this list.
const UI_WORDS = new Set(
  ('video videos player media playback settings setting controls control volume mute unmute fullscreen full screen exit enter ' +
    'captions caption subtitles subtitle cc quality speed rate menu options option more play pause replay picture in pip mode ' +
    'chapters chapter loading audio track tracks seek slider progress bar time remaining current duration live autoplay on off ' +
    'theater theatre mini share watch later the and of')
    .split(' '),
);
const uiOnly = (s) => {
  const words = s.toLowerCase().match(/[a-z]+/g) || [];
  return words.length > 0 && words.length <= 6 && words.every((w) => UI_WORDS.has(w));
};
const named = (s) => !!s && s.length > 3 && !GENERIC.test(s) && !uiOnly(s);
// Text in a closed menu, a hidden panel or a toolbar is the player's UI.
const UI_PARTS = '[aria-hidden="true"], [hidden], [role="menu"], [role="menubar"], [role="dialog"], [role="toolbar"], [role="listbox"], [role="tooltip"]';
const shown = (el) => !!el && el.getClientRects().length > 0 && !el.closest(UI_PARTS);

// When RedDot first saw this video play this source: the Time in a file name
// (Settings > File name), fixed for the video so the name never shifts. Two
// found in the same instant are a millisecond apart, so their names differ.
const seen = new WeakMap();
let lastSeen = 0;
export function seenAt(v) {
  const src = v.currentSrc || '';
  const was = seen.get(v);
  if (was && was.src === src) return was.at;
  lastSeen = Math.max(Date.now(), lastSeen + 1);
  seen.set(v, { src, at: lastSeen });
  return lastSeen;
}

// The name and, when the site shows one, who posted it (a handle: what tells
// two clips apart when their names match). Site rules first, then the
// generic search: the player's own label, then the nearest heading or
// caption, then the page's title.
export function nameInfo(v) {
  if (isAudio(v)) {
    const meta = playerMeta(v);
    if (meta?.title && named(meta.title)) return { name: clean(meta.title), who: '', from: 'player' };
    const own = genericName(v);
    if (own.name) return { ...own, who: '' };
    const title = stripSite(document.title);
    return { name: named(title) && !siteTitle(title, location) ? title : '', who: '', from: 'page' };
  }
  const site = siteName(v, v === mainVideo);
  // What the page's own player says is playing (media keys) names the video
  // heard best: on a music site the page's title is the site's ("Into It |
  // YouTube Music"), and the track is "Into It". It names the page's main
  // video, muted or not (the viewer's mute, or Max filling a catch, once
  // made the name fall back to "YouTube Music" for the whole save), and any
  // other video only while it plays with sound: the page's one title is not
  // a muted feed preview's.
  const meta = playerMeta(v);
  const heard = v === mainVideo || (!v.paused && (!v.muted || quietedByUs.has(v)));
  if (meta?.title && named(meta.title) && heard) return { name: clean(meta.title), who: site?.who || '', from: 'player' };
  if (site?.name && named(site.name)) return { name: site.name, who: site.who || '', from: 'site' };
  return { ...genericName(v), who: site?.who || '' };
}

export const nameOf = (v) => nameInfo(v).name;

function genericName(v) {
  const own = clean(v.getAttribute('aria-label') || v.getAttribute('title'));
  if (named(own)) return { name: own, from: 'label' };
  let node = v;
  for (let depth = 0; depth < 5; depth++) {
    node = up(node);
    if (!node || node === document.body || node === document.documentElement) break;
    // A container holding several players names none of them.
    if (holdsOthers(node)) break;
    const label = clean(node.getAttribute?.('aria-label'));
    if (named(label)) return { name: label, from: 'label' };
    if (node.tagName === 'FIGURE') {
      const cap = node.querySelector('figcaption');
      const text = clean(cap?.textContent);
      if (shown(cap) && named(text)) return { name: text, from: 'heading' };
    }
    for (const head of node.querySelectorAll?.('h1, h2, h3, h4, [role="heading"]') || []) {
      const text = clean(head.textContent);
      if (shown(head) && named(text)) return { name: text, from: 'heading' };
    }
  }
  if (v === mainVideo || window !== window.top) {
    // The page's title names the page, not this video: weak, and the dock
    // prefers a direct copy's file name over it when one reads like a title.
    // A title that is only the site's name ("YouTube" on its home page)
    // names nothing.
    const title = stripSite(document.title);
    if (named(title) && !siteTitle(title, location)) return { name: title, from: 'page' };
    const og = ogTitle();
    if (named(og) && !siteTitle(og, location)) return { name: og, from: 'page' };
    return { name: siteTitle(title, location) ? '' : title, from: 'page' };
  }
  return { name: '', from: '' };
}

// og:title is written once, when the page first loads: a single-page site
// keeps the first page's after moving on. Only trusted while og:url (when
// there is one) still names this address.
function ogTitle() {
  const og = document.querySelector('meta[property="og:title"]')?.content;
  if (!og) return '';
  const url = document.querySelector('meta[property="og:url"]')?.content;
  if (url) {
    try {
      const u = new URL(url, location.href);
      if (u.pathname !== location.pathname || (u.search && u.search !== location.search)) return '';
    } catch {
      return '';
    }
  }
  return stripSite(og);
}

let links = new WeakMap(); // video -> { at, link }

// The page moved on in place (a single-page site): nothing cached about the
// old page's videos may name the new one's.
export function forgetNames() {
  links = new WeakMap();
  thumbs.clear();
}

// The clip's own address: the page itself when its address names one clip
// and this is the main video, else the nearest link that names one.
// Cached for a second, but never across a change of address or source: a
// reel swipe changes both at once, and a stale link would file the new clip
// under the old one's identity.
function clipAnchor(node) {
  for (const a of node.querySelectorAll?.('a[href]') || []) {
    try {
      const u = new URL(a.href, location.href);
      if (/^https?:$/.test(u.protocol) && CLIP_PATH.test(u.pathname + u.search)) return u.href;
    } catch {
      /* not a URL */
    }
  }
  return null;
}

export function linkOf(v) {
  const hit = links.get(v);
  if (hit && Date.now() - hit.at < 1000 && hit.href === location.href && hit.src === v.currentSrc) return hit.link;
  let link = null;
  const here = location.pathname + location.search;
  // A video inside its own post (an <article>, as feeds and threads mark
  // them) is named by that post's link, even when the address bar names
  // another post: a reply's video in a thread is not the thread's.
  const unit = v.closest?.('article, [role="article"]');
  if (unit && !holdsOthers(unit)) link = clipAnchor(unit);
  if (link) {
    /* found in its own post */
  } else if (v === mainVideo && CLIP_PATH.test(here)) {
    link = location.href;
  } else {
    let node = v;
    for (let depth = 0; depth < 8 && !link; depth++) {
      node = up(node);
      if (!node || node === document.body || holdsOthers(node)) break;
      const anchors = node.matches?.('a[href]') ? [node] : [...(node.querySelectorAll?.('a[href]') || [])];
      for (const a of anchors) {
        try {
          const u = new URL(a.href, location.href);
          if (/^https?:$/.test(u.protocol) && CLIP_PATH.test(u.pathname + u.search)) {
            link = u.href;
            break;
          }
        } catch {
          /* not a URL */
        }
      }
    }
  }
  links.set(v, { at: Date.now(), link, href: location.href, src: v.currentSrc });
  return link;
}

// ------------------------------------------------------------ shape + key

let shape = 'single';

// reel: whether clip addresses must match. A new recording takes it from the
// page's shape; checking an element against a stored recording passes the
// recording's own flag, so a page that changes shape mid-recording (a feed
// loading more players) cannot make a healthy recording look like another clip.
export function keyOf(v, { reel = shape === 'reel' || shape === 'feed' || isAudio(v) } = {}) {
  return videoKey(location.href, v.duration, { src: v.currentSrc, link: linkOf(v), reel });
}

// ------------------------------------------------------------ thumbnails

const thumbs = new Map(); // id -> { sig, url, kind }
let thumbCanvas = null;

// The address is part of it: YouTube plays every preview (and every Short)
// in one reused player, so the same element shows another clip after the
// page moves on.
function thumbSig(v) {
  return `${location.pathname}${location.search}|${v.currentSrc || ''}|${Number.isFinite(v.duration) ? Math.round(v.duration) : 'x'}|${v.videoWidth}x${v.videoHeight}`;
}

// One small picture per clip, taken once it shows a real frame. Videos from
// sites that forbid reading their pixels fall back to the poster; with
// neither, the dock may crop one from a screenshot of the tab.
function takeThumb(v, id) {
  if (isAudio(v)) {
    const url = coverOf(v);
    const sig = `cover|${url || ''}`;
    const have = thumbs.get(id);
    if (have && have.sig === sig) return have;
    const entry = { sig, url, kind: url ? 'cover' : 'none' };
    thumbs.set(id, entry);
    return entry;
  }
  const sig = thumbSig(v);
  const have = thumbs.get(id);
  if (have && have.sig === sig) return have;
  if (v.readyState < 2 || !v.videoWidth) return have || null;
  if (!v.paused && v.currentTime < 0.4) return have || null;
  const { w, h } = tokens.thumb.capture;
  if (!thumbCanvas) {
    thumbCanvas = document.createElement('canvas');
    thumbCanvas.width = w;
    thumbCanvas.height = h;
  }
  const ctx = thumbCanvas.getContext('2d');
  let url = null;
  try {
    const s = Math.min(w / v.videoWidth, h / v.videoHeight);
    ctx.fillStyle = tokens.color.black;
    ctx.fillRect(0, 0, w, h);
    ctx.drawImage(v, (w - v.videoWidth * s) / 2, (h - v.videoHeight * s) / 2, v.videoWidth * s, v.videoHeight * s);
    url = thumbCanvas.toDataURL('image/jpeg', 0.72);
  } catch {
    url = null; // tainted: the site forbids reading the picture
  }
  let kind = url ? 'frame' : 'none';
  if (!url && v.poster) {
    try {
      url = new URL(v.poster, location.href).href;
      kind = 'poster';
    } catch {
      /* bad poster */
    }
  }
  const entry = { sig, url, kind };
  thumbs.set(id, entry);
  return entry;
}

export function thumbsFor(idList) {
  const out = {};
  for (const id of idList) {
    const t = thumbs.get(id);
    if (t?.url) out[id] = t.url;
  }
  return out;
}

export function thumbNow(v) {
  return takeThumb(v, idOf(v))?.url || null;
}

// ------------------------------------------------------------ player details

// What the page tells the browser about what is playing, for the lock screen
// and media keys (Media Session): title, artist, album, cover. It is one for
// the whole page, so it belongs to the sound that is playing (or the only
// sound player there is), and to the main video for its uploader.
let lastSounding = null;

let soundNow = null; // the sound players of the last look over the page
function playerMeta(v) {
  let m = null;
  try {
    m = navigator.mediaSession?.metadata || null;
  } catch {
    m = null;
  }
  if (!m) return null;
  if (!v.paused) lastSounding = v;
  const sound = (soundNow || allAudio()).filter((x) => x.currentSrc);
  const mine = !v.paused || v === lastSounding || (sound.length === 1 && sound[0] === v) || (!isAudio(v) && v === mainVideo);
  if (!mine) return null;
  const art = [...(m.artwork || [])]
    .map((a) => ({ src: a.src, size: Math.max(0, ...String(a.sizes || '').split(/\s+/).map((x) => Number(x.split(/x/i)[0]) || 0)) }))
    .sort((a, b) => b.size - a.size)[0];
  let cover = '';
  try {
    cover = art?.src ? new URL(art.src, location.href).href : '';
  } catch {
    cover = '';
  }
  return { title: m.title || '', artist: m.artist || '', album: m.album || '', cover };
}

// What a saved file is tagged with (Settings, Audio & images): who made it,
// the album, the cover's address. Empty strings when the page doesn't say.
export function soundInfo(v) {
  const meta = playerMeta(v);
  const sound = isAudio(v);
  // A video's maker: what its player says (YouTube's names the channel), else
  // the uploader the page shows.
  const artist = meta?.artist || (sound ? '' : nameInfo(v).who || '');
  return { artist, album: meta?.album || '', cover: sound ? coverOf(v) || '' : meta?.cover || '' };
}

// A cover for a sound player: the player's own, else the page's preview picture.
function coverOf(v) {
  const meta = playerMeta(v);
  if (meta?.cover) return meta.cover;
  const og = document.querySelector('meta[property="og:image"], meta[name="twitter:image"]')?.content;
  try {
    return og ? new URL(og, location.href).href : null;
  } catch {
    return null;
  }
}

// How long it has played so far, in its own seconds.
function playedFor(v) {
  let n = 0;
  for (let i = 0; i < v.played.length; i++) n += v.played.end(i) - v.played.start(i);
  return Math.round(n * 10) / 10;
}

// ------------------------------------------------------------ fingerprint

let fpCtx = null;

// dHash of what the element (or a frame snapshot) shows right now; null when
// the picture cannot be read.
export function fingerprint(src) {
  try {
    if (!fpCtx) fpCtx = new OffscreenCanvas(9, 8).getContext('2d', { willReadFrequently: true });
    fpCtx.drawImage(src, 0, 0, 9, 8);
    const d = fpCtx.getImageData(0, 0, 9, 8).data;
    const grey = new Array(72);
    for (let i = 0; i < 72; i++) grey[i] = d[i * 4] * 0.299 + d[i * 4 + 1] * 0.587 + d[i * 4 + 2] * 0.114;
    return dHash(grey);
  } catch {
    return null;
  }
}

// ------------------------------------------------------------ proof

// What ties a stream to this video and no other (kit/match.js): the clip's id
// on a known site, the id-like parts of every address the player carries, and
// when the video was first seen with its length known.
const proofs = new WeakMap(); // video -> { sig, at, mid, ids }
const readies = new WeakMap(); // video -> { sig, at }
const PROOF_MS = 3000;
const IDS_MAX = 60;

const covers = (a, b) => {
  const w = Math.min(a.right, b.right) - Math.max(a.left, b.left);
  const h = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
  return w > 0 && h > 0 && w * h >= b.width * b.height * 0.5;
};

function proofOf(v) {
  const sig = `${v.currentSrc}|${v.poster}|${location.href}`;
  const hit = proofs.get(v);
  if (hit && hit.sig === sig && Date.now() - hit.at < PROOF_MS) return hit;
  const urls = [v.currentSrc, v.poster, ...[...v.querySelectorAll('source')].map((s) => s.src)];
  const own = v.getBoundingClientRect();
  let node = v;
  for (let depth = 0; depth < 6; depth++) {
    node = up(node);
    if (!node || node === document.body || node === document.documentElement || holdsOthers(node)) break;
    // Players keep their stream's address on their own element (Reddit's, a
    // data-src, a background picture).
    for (const a of node.attributes || []) if (a.value.length < 4000) urls.push(...(a.value.match(/https?:\/\/[^\s"'()<>\\]+/g) || []));
    // The still picture shown before it plays lies right over the video; a
    // picture elsewhere in the post may be another clip's.
    for (const img of [...(node.querySelectorAll?.('img[src]') || [])].slice(0, 12)) if (own.width && covers(img.getBoundingClientRect(), own)) urls.push(img.currentSrc || img.src);
  }
  const mids = urls.map(mediaId).filter(Boolean);
  const out = { sig, at: Date.now(), mid: mids[0] || '', ids: [...new Set(urls.flatMap(idTokens))].slice(0, IDS_MAX) };
  proofs.set(v, out);
  return out;
}

function readyAt(v) {
  if (v.readyState < 1) return 0;
  const sig = `${v.currentSrc}|${Math.round(v.duration)}`;
  const hit = readies.get(v);
  if (hit?.sig === sig) return hit.at;
  readies.set(v, { sig, at: Date.now() });
  return readies.get(v).at;
}

// Whether it has sound, from what the browser decoded (muted or not): known
// to have some, or known to have played a while without any.
function soundOf(v) {
  const heard = v.webkitAudioDecodedByteCount;
  if (heard > 0) return { sound: true, quiet: false };
  let played = 0;
  for (let i = 0; i < v.played.length; i++) played += v.played.end(i) - v.played.start(i);
  return { sound: false, quiet: heard === 0 && played >= 2 && v.webkitVideoDecodedByteCount > 0 };
}

// ------------------------------------------------------------ describe

export function describeAll(recordingOf) {
  const list = allVideos();
  const rects = list.map((v) => v.getBoundingClientRect());
  let best = null;
  let bestScore = 0;
  list.forEach((v, i) => {
    const score = rects[i].width * rects[i].height * visibleFraction(rects[i]);
    if (score > bestScore) {
      bestScore = score;
      best = v;
    }
  });
  mainVideo = window === window.top ? best : null;
  soundNow = allAudio();
  const all = [...list, ...soundNow];
  const out = all.map((v, i) => {
    const r = rects[i] || v.getBoundingClientRect();
    const src = v.currentSrc || '';
    const id = idOf(v);
    const thumb = takeThumb(v, id);
    const audio = isAudio(v);
    const meta = playerMeta(v);
    return {
      id,
      audio,
      played: playedFor(v),
      artist: meta?.artist || '',
      album: meta?.album || '',
      cover: audio ? thumb?.url || null : meta?.cover || null,
      width: v.videoWidth,
      height: v.videoHeight,
      area: Math.max(0, r.width) * Math.max(0, r.height),
      rect: { x: Math.round(r.left), y: Math.round(r.top), w: Math.round(r.width), h: Math.round(r.height) },
      viewH: innerHeight,
      dpr: devicePixelRatio,
      vis: Math.round(visibleFraction(r) * 100) / 100,
      portrait: v.videoHeight > v.videoWidth || (!v.videoWidth && r.height > r.width),
      main: v === mainVideo,
      duration: Number.isFinite(v.duration) ? v.duration : null,
      live: v.duration === Infinity,
      paused: v.paused,
      time: v.currentTime,
      ready: v.readyState,
      srcKind: !src ? 'none' : src.startsWith('blob:') ? 'stream' : /^https?:/.test(src) ? 'file' : 'other',
      src: /^https?:/.test(src) ? src : null,
      drm: !!v.mediaKeys,
      mid: proofOf(v).mid,
      ids: proofOf(v).ids,
      readyAt: readyAt(v),
      ...soundOf(v),
      sessionId: recordingOf(v),
      ...nameInfo(v),
      seen: seenAt(v),
      link: linkOf(v),
      thumb: thumb ? { sig: thumb.sig, kind: thumb.kind } : null,
    };
  });
  shape = classify(out, location.href);
  for (const d of out) d.key = keyOf(all.find((v) => idOf(v) === d.id));
  return { videos: out, shape };
}
