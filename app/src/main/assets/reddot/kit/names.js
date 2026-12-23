// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// File names and session keys.

const ILLEGAL = /[<>:"/\\|?*\u0000-\u001f]+/g;
const RESERVED = /^(con|prn|aux|nul|com\d|lpt\d)$/i;

export const FOLDER = 'RedDot';
const NAME_MAX = 120;
const SEP = ' · ';
export const SOUND_SEP = ' - '; // "Artist - Title", as music libraries name files

export function safeTitle(title, fallback = 'video') {
  let t = String(title || '').replace(ILLEGAL, ' ').replace(/\s+/g, ' ').trim();
  t = t.replace(/[. ]+$/g, '');
  if (!t || RESERVED.test(t)) t = fallback;
  if (t.length > NAME_MAX) t = t.slice(0, NAME_MAX).trim();
  return t;
}

// A direct copy keeps a plain file's own container; streams become MP4
// (M4A when they are sound only). The sink checks the bytes before naming
// the file, so this is only the first guess.
export const SOUND_EXT = /\.(mp3|m4a|aac|ogg|oga|opus|flac|wav|weba)(\?|#|$)/i;
export function copyExt(candidate) {
  if (candidate?.kind === 'file') {
    const sound = SOUND_EXT.exec(candidate.url || '')?.[1];
    if (sound) return sound.toLowerCase() === 'oga' ? 'ogg' : sound.toLowerCase();
    if (candidate.ext) return candidate.ext; // what its first bytes said (manifests.js)
  }
  // Sound with no picture: a stream's sound alone, or a file of it.
  if (candidate?.loose === 'sound' || candidate?.video === false) return 'm4a';
  if (candidate?.kind !== 'file') return 'mp4';
  return (/\.(mp4|webm|m4v|mov|mkv)(\?|#|$)/i.exec(candidate.url || '')?.[1] || 'mp4').toLowerCase();
}

// A folder name typed on a phone (Settings, Save to): one folder inside
// Downloads, nothing the file system refuses.
export function safeFolder(name) {
  const t = String(name || '').replace(ILLEGAL, ' ').replace(/\s+/g, ' ').trim().replace(/[. ]+$/g, '');
  return !t || RESERVED.test(t) ? FOLDER : t.slice(0, 60);
}

// Media seconds as they appear in a file name: dots, never ':' (not allowed
// in Windows file names). 72 -> "1.12", 3725 -> "1.02.05".
export function fileClock(s) {
  s = Math.max(0, Math.round(Number(s) || 0));
  const h = Math.floor(s / 3600);
  const m = Math.floor(s / 60) % 60;
  const r = String(s % 60).padStart(2, '0');
  return h ? `${h}.${String(m).padStart(2, '0')}.${r}` : `${m}.${r}`;
}

// Trim's Save part: "name (0.12 → 0.40)".
// A part's name: Trim's by where it is, a save made in parts (kit/room.js) by
// which of them it is.
export const partSuffix = (range, group = null) => (group?.of > 1 ? ` (part ${group.n} of ${group.of})` : range ? ` (${fileClock(range.from)} → ${fileClock(range.to)})` : '');

// The saved file's path inside Downloads. base: the name, already built by
// fileBase(); folder: the folder inside Downloads ('' for none). A name that
// already ends in a video file's extension (a player that shows its file
// name, "OAE-320.mp4") loses it, so the file is never "OAE-320.mp4.mp4" or
// "OAE-320.mp4 (partial).mp4".
// sub: a folder inside that one (a page's images: "example.com 2026-12-20").
const MEDIA_EXT = /(\.(mp4|m4v|webm|mov|mkv|m4a|mp3|aac|ogg|opus|flac|wav|ts|m3u8|mpd|avi|flv|wmv|jpe?g|png|webp|gif|avif|svg|bmp))+$/i;
// The type a saved file says it is, by its ending. Chrome names a download
// by the type of what it holds, not only by the name it is asked for: a blob
// typed video/mp4 asked to be "x.mp3" (or .m4a, .webm, .jpg) arrives as
// "x.mp4". With the type below, every one of these endings is kept (checked
// in Chrome, 2026-12-20). So a file is typed by its ending just before it is
// saved, and never by what wrote it.
const TYPES = {
  mp4: 'video/mp4', m4v: 'video/mp4', mov: 'video/quicktime', webm: 'video/webm', mkv: 'video/x-matroska',
  m4a: 'audio/mp4', mp3: 'audio/mpeg', aac: 'audio/aac', opus: 'audio/ogg', ogg: 'audio/ogg', flac: 'audio/flac', wav: 'audio/wav', weba: 'audio/webm',
  jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', webp: 'image/webp', avif: 'image/avif', gif: 'image/gif', svg: 'image/svg+xml',
};
export const typeFor = (ext) => TYPES[String(ext || '').toLowerCase()] || '';
// The same bytes, typed for their ending (nothing is copied).
export function typedAs(blob, ext) {
  const type = typeFor(ext);
  return !type || blob.type === type ? blob : new Blob([blob], { type });
}

export function outputName(base, { partial = false, ext = 'mp4', suffix = '', folder = FOLDER, sub = '' } = {}) {
  const name = safeTitle(safeTitle(base).replace(MEDIA_EXT, ''));
  const file = `${name}${suffix}${partial ? ' (partial)' : ''}.${ext}`;
  const dirs = [folder, sub].filter(Boolean).map(safeFolder);
  return dirs.length ? `${dirs.join('/')}/${file}` : file;
}

// ------------------------------------------------------------ name parts
// Settings > File name: four ordered lists of parts. One for videos with a
// name (it must hold 'name'), one for videos without (it never does), one
// for sound (Artist - Title; its 'name' is the track's title), and one for
// images (it must hold 'name': the image's own words).

export const NAME_PARTS = [
  ['name', 'Name'],
  ['site', 'Site'],
  ['date', 'Date'],
  ['time', 'Time'],
  ['length', 'Length'],
  ['quality', 'Quality'],
  ['who', 'Uploader'],
  ['page', 'Page title'],
  ['artist', 'Artist'],
  ['album', 'Album'],
];
export const NAMED_PARTS = ['name'];
export const UNNAMED_PARTS = ['site', 'date', 'time', 'length'];
export const AUDIO_PARTS = ['artist', 'name'];
export const IMAGE_PARTS = ['name'];
const KNOWN = new Set(NAME_PARTS.map(([k]) => k));
const DEFAULT_PARTS = { named: NAMED_PARTS, unnamed: UNNAMED_PARTS, audio: AUDIO_PARTS, image: IMAGE_PARTS };

// A stored list made valid: known parts, once each; 'name' kept first-found
// in the named and image lists and never in the unnamed one; never empty.
// kind: 'named' | 'unnamed' | 'audio' | 'image' (true and false still mean
// named and unnamed).
export function cleanParts(list, kind) {
  if (kind === true) kind = 'named';
  else if (kind === false || !DEFAULT_PARTS[kind]) kind = 'unnamed';
  let out = [...new Set(Array.isArray(list) ? list.filter((p) => KNOWN.has(p)) : [])];
  if ((kind === 'named' || kind === 'image') && !out.includes('name')) out.unshift('name');
  if (kind === 'unnamed') out = out.filter((p) => p !== 'name');
  return out.length ? out : [...DEFAULT_PARTS[kind]];
}

const pad = (n, w = 2) => String(n).padStart(w, '0');
export const siteOf = (url) => {
  try {
    return new URL(url).hostname.replace(/^www\./, '');
  } catch {
    return '';
  }
};

// A length in a file name: 7s, 1m12s, 1h02m05s.
export function lengthText(s) {
  s = Math.round(Number(s));
  if (!Number.isFinite(s) || s <= 0) return '';
  const h = Math.floor(s / 3600);
  const m = Math.floor(s / 60) % 60;
  const r = s % 60;
  return h ? `${h}h${pad(m)}m${pad(r)}s` : m ? `${m}m${pad(r)}s` : `${r}s`;
}

function partText(part, i) {
  const d = new Date(i.at || Date.now());
  switch (part) {
    case 'name':
      return i.name;
    case 'site':
      return i.site;
    case 'date':
      return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
    case 'time': // dots: Windows refuses ':' in a file name
      return `${pad(d.getHours())}.${pad(d.getMinutes())}.${pad(d.getSeconds())}.${pad(d.getMilliseconds(), 3)}`;
    case 'length':
      return lengthText(i.duration);
    case 'quality': {
      const q = Math.min(Number(i.width) || 0, Number(i.height) || 0);
      return q > 0 ? `${q}p` : '';
    }
    case 'who':
      return i.who;
    case 'page':
      return String(i.page || '').slice(0, 60);
    case 'artist':
      return i.artist;
    case 'album':
      return i.album;
    default:
      return '';
  }
}

// A file's name from its parts, in order, joined with ' · '. A part with
// nothing to say is left out, and one that repeats another is said once.
// info: { name, site, at (when the video showed up), duration, width,
// height, who, page, artist, album }. sep: SOUND_SEP for sound.
export function fileBase(parts, info = {}, sep = SEP) {
  const bits = [];
  for (const part of parts) {
    const text = safeTitle(partText(part, info) || '', '');
    if (text && !bits.some((b) => b.text === text)) bits.push({ part, text });
  }
  // Too long for a file name: the words give way, never the date or time.
  let over = bits.reduce((n, b) => n + b.text.length, 0) + sep.length * (bits.length - 1) - NAME_MAX;
  for (const part of ['page', 'album', 'name', 'who', 'artist']) {
    const b = over > 0 && bits.find((x) => x.part === part);
    if (!b) continue;
    const was = b.text.length;
    b.text = safeTitle(b.text.slice(0, Math.max(12, was - over)), '');
    over -= was - b.text.length;
  }
  return safeTitle(bits.map((b) => b.text).join(sep), safeTitle(info.name || '', '') || 'video');
}

// A sound file's name: the sound list (Artist - Title) when the player said
// who and what it is, else the list for a video without a name.
export function soundBase(save, info = {}) {
  const parts = cleanParts(save?.audio, 'audio');
  const knows = parts.some((p) => (p === 'name' || p === 'artist' || p === 'album') && String(info[p] || '').trim());
  if (knows) return fileBase(parts, info, SOUND_SEP);
  return fileBase(cleanParts(save?.unnamed, 'unnamed'), info);
}

// The name a save gets when RedDot has no file name for it from the dock
// (recordings made before names had parts): the named list, from its title.
export const legacyBase = (save, title, site) => fileBase(cleanParts(save?.named, true), { name: title, site });

// A direct copy's file name, when it reads like a title a person gave it
// ("week-3_lecture.mp4" -> "week 3 lecture"). CDN names are not titles:
// hashes, ids, numbers, and the words every stream uses are refused.
const NOT_TITLES = new Set(['video', 'videos', 'index', 'master', 'playlist', 'manifest', 'chunk', 'segment', 'media', 'stream', 'output', 'file', 'download', 'source', 'main', 'default', 'hls', 'dash', 'audio', 'init', 'mp4', 'clip', 'play']);
export function titleFromUrl(url) {
  let base = '';
  try {
    base = decodeURIComponent(new URL(url).pathname.split('/').pop() || '');
  } catch {
    return '';
  }
  const words = base
    .replace(/\.[a-z0-9]{2,5}$/i, '')
    .replace(/[-_.+]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  const parts = words.split(' ').filter(Boolean);
  const real = parts.filter((w) => /^[\p{L}]{2,}/u.test(w) && !/^[a-f0-9]{8,}$/i.test(w) && !NOT_TITLES.has(w.toLowerCase()));
  // Hash-like runs (long, no vowels, or mixed letters and digits) are ids.
  const idLike = (w) => w.length >= 12 || (/\d/.test(w) && /[a-z]/i.test(w) && w.length >= 6) || !/[aeiouy]/i.test(w);
  const good = real.filter((w) => !idLike(w));
  if (good.length < 2 || good.length < parts.length / 2) return '';
  return words.slice(0, 80);
}

// Which recording a video belongs to. Site + length is what survives an ad
// redirect, a reload or a reopened tab (URLs carry tracking parameters and
// redirect hops). On its own it is too weak where many clips share a length
// (reels, feeds), so two sharper hints join it when they exist:
// - srcPath: the path of a plain https source (no query: CDNs sign those);
// - link: the clip's own address (/shorts/ID, /@u/video/ID, /status/ID ...).
// Two keys only disagree on a hint both of them have.
export function videoKey(pageUrl, duration, { src = '', link = '', reel = false } = {}) {
  let host = '';
  let path = '';
  try {
    const u = new URL(pageUrl);
    host = u.hostname.replace(/^www\./, '');
    path = u.pathname;
  } catch {
    /* opaque URL */
  }
  const key = {
    host,
    path,
    url: pageUrl,
    duration: Number.isFinite(duration) ? Math.round(duration * 10) / 10 : null,
  };
  const sp = srcPathOf(src);
  if (sp) key.srcPath = sp;
  if (link && link !== pageUrl) key.link = link;
  if (reel) key.reel = true;
  return key;
}

// One stream, whatever token its address carries this time.
export function streamKey(url) {
  try {
    const u = new URL(url);
    return `${u.origin}${u.pathname}`;
  } catch {
    return url;
  }
}

export function srcPathOf(src) {
  if (!/^https?:/i.test(src || '')) return null;
  try {
    const u = new URL(src);
    return `${u.hostname.split('.').slice(-2).join('.')}${u.pathname}`;
  } catch {
    return null;
  }
}

// The clip a key points at: its own link when known, else the page path.
export function clipOf(key) {
  const raw = key?.link || key?.url || '';
  try {
    const u = new URL(raw);
    const id = CLIP_QUERY.map((q) => u.searchParams.get(q)).find(Boolean);
    return `${u.hostname.replace(/^www\./, '')}${u.pathname}${id ? `?${id}` : ''}`;
  } catch {
    return key?.path || '';
  }
}
const CLIP_QUERY = ['v', 'id', 'video', 'clip'];

export function sameVideo(a, b) {
  if (!a || !b || a.host !== b.host) return false;
  if (a.duration == null || b.duration == null) {
    return a.duration == null && b.duration == null && clipOf(a) === clipOf(b);
  }
  if (Math.abs(a.duration - b.duration) > 0.5) return false;
  if (a.srcPath && b.srcPath && a.srcPath !== b.srcPath) return false;
  // Reels and feeds: many clips share a length, so the clip address must
  // match too (unless both sources already proved it).
  if ((a.reel || b.reel || a.link || b.link) && !(a.srcPath && b.srcPath) && clipOf(a) !== clipOf(b)) return false;
  return true;
}

// 64-bit difference hash of a 9x8 grey thumbnail, as 16 hex digits. Two
// frames of the same clip at the same moment differ by a few bits; different
// clips by ~half of them.
export function dHash(grey9x8) {
  let hex = '';
  for (let row = 0; row < 8; row++) {
    let nib = 0;
    let bits = 0;
    for (let col = 0; col < 8; col++) {
      nib = (nib << 1) | (grey9x8[row * 9 + col] > grey9x8[row * 9 + col + 1] ? 1 : 0);
      bits += 1;
      if (bits === 4) {
        hex += nib.toString(16);
        nib = 0;
        bits = 0;
      }
    }
  }
  return hex;
}

export function hamming(a, b) {
  if (!a || !b || a.length !== b.length) return 64;
  let d = 0;
  for (let i = 0; i < a.length; i++) {
    let x = parseInt(a[i], 16) ^ parseInt(b[i], 16);
    while (x) {
      d += x & 1;
      x >>= 1;
    }
  }
  return d;
}

export function clock(seconds) {
  if (!Number.isFinite(seconds)) return '--:--';
  const s = Math.max(0, Math.floor(seconds));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const r = String(s % 60).padStart(2, '0');
  return h ? `${h}:${String(m).padStart(2, '0')}:${r}` : `${m}:${r}`;
}
