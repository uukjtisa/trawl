// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Which clip an address belongs to. Sites put the clip's own id into the
// addresses of everything that belongs to it (X: the poster picture and the
// stream carry the same number), so an id both sides share ties a stream to
// its video for certain, where a length can only suggest it.

import { streamKey } from './names.js';

// Known sites: the id, wherever it stands in their addresses. The first
// group is the id. Two addresses with ids of the same site that differ are
// never the same clip.
const RULES = [
  // X / Twitter: streams on video.twimg.com, posters on pbs.twimg.com.
  ['x', /\/(?:ext_tw_video|amplify_video|dm_video)(?:_thumb)?\/(\d{6,})(?:\/|$)/],
  ['xgif', /\/(?:tweet_video|dm_gif)(?:_thumb)?\/([\w-]{8,})/],
  // TikTok: .../video/tos/<region>/<bucket>/<id>/, with the picture and the
  // sound as separate files under one id (media-video-hvc1, media-audio-…).
  ['tt', /\/video\/tos\/[^/]+\/[^/]+\/([\w-]{16,})/],
  ['bsky', /\/(?:watch|hls)\/[^/]+\/(bafk[a-z0-9]{20,})/],
  ['reddit', /\/\/v\.redd\.it\/(\w{8,})/],
  ['pin', /pinimg\.com\/videos\/.*?\/([0-9a-f]{32})/],
];

// Instagram and Facebook: a base64 JSON parameter says what the file is.
function metaInfo(u) {
  if (!/(^|\.)(fbcdn\.net|cdninstagram\.com)$/.test(u.hostname)) return null;
  try {
    const raw = u.searchParams.get('efg');
    if (!raw) return null;
    const j = JSON.parse(atob(raw.replace(/-/g, '+').replace(/_/g, '/')));
    const id = j.xpv_asset_id || j.video_id;
    if (!id) return null;
    return { mid: `meta:${id}`, bitrate: Number(j.bitrate) || 0, audio: /audio/i.test(j.vencode_tag || '') };
  } catch {
    return null;
  }
}

const parse = (url) => {
  try {
    return new URL(url);
  } catch {
    return null;
  }
};

// { mid, bitrate, audio } of an address: the clip's id on a known site ('' when
// unknown), and what the address says about the file.
export function mediaInfo(url) {
  const u = /^https?:/i.test(url || '') ? parse(url) : null;
  if (!u) return { mid: '', bitrate: 0, audio: false };
  const meta = metaInfo(u);
  if (meta) return meta;
  let text = u.href;
  try {
    text = decodeURI(u.href);
  } catch {
    /* not decodable: as it is */
  }
  for (const [site, re] of RULES) {
    const m = re.exec(text);
    if (m) return { mid: `${site}:${m[1]}`, bitrate: 0, audio: site === 'tt' && /\/media-audio/.test(u.pathname) };
  }
  return { mid: '', bitrate: 0, audio: false };
}

export const mediaId = (url) => mediaInfo(url).mid;

// Two ids of one site that differ: certainly not the same clip.
export const otherClip = (a, b) => !!a && !!b && a !== b && a.split(':')[0] === b.split(':')[0];

// Pieces of a stream, never a whole clip. YouTube's player requests have no
// address of their own to copy.
export const PIECE_URL = /\.(ts|m4s|m4f|cmf[va]|aac|vtt|key)(\?|#|$)|\.googlevideo\.com\//i;

const MANIFEST = /\.(m3u8|mpd)(\?|#|$)/i;
// What an address the page asked for may be a copy of: a playlist ('hls',
// 'dash'), a clip as a plain file ('media'), or nothing ('').
export function requestKind(url) {
  const m = MANIFEST.exec(url);
  if (m) return /mpd/i.test(m[1]) ? 'dash' : 'hls';
  if (PIECE_URL.test(url)) return '';
  return /\.(mp4|m4v|m4a|mp3|ogg|oga|opus|flac|wav|weba)(\?|#|$)/i.test(url) || mediaInfo(url).mid.startsWith('tt:') ? 'media' : '';
}

// One stream or file, whatever token its address carries this time. TikTok
// signs the first part of the path too, so its key starts at the id.
export function copyKey(url) {
  const mid = mediaId(url);
  if (mid.startsWith('tt:')) {
    const tail = /\/video\/tos\/(.*?)\/?$/.exec(parse(url)?.pathname || '');
    if (tail) return `tt/${tail[1]}`;
  }
  return streamKey(url);
}

// The whole file's address: players on Instagram and Facebook ask for a
// file in pieces with bytestart / byteend in the address.
export function wholeFile(url) {
  const u = parse(url);
  if (!u || !u.searchParams.has('bytestart')) return url;
  u.searchParams.delete('bytestart');
  u.searchParams.delete('byteend');
  return u.href;
}

// The id-like parts of an address: long numbers, hashes, random names. Two
// addresses sharing one (a poster and a stream on a site with no rule above)
// almost certainly belong together.
export function idTokens(url) {
  const u = parse(url);
  if (!u || !/^https?:$/.test(u.protocol)) return [];
  let path = u.pathname;
  try {
    path = decodeURIComponent(path);
  } catch {
    /* as it is */
  }
  const out = new Set();
  for (const w of path.split(/[^A-Za-z0-9]+/)) {
    if (/^\d+x\d+$/.test(w)) continue; // a size
    if (/^\d{8,}$/.test(w) || (w.length >= 10 && /\d/.test(w) && /[a-z]/i.test(w))) out.add(w);
  }
  return [...out];
}
