// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Direct copies ("Download instantly"): the manifests (.m3u8 / .mpd) a tab
// requests are noted per tab (with the frame that asked), then probed on
// request. Streams that are encrypted or live cannot be copied; plain files
// can.
//
// One stream is one entry. Players re-request their manifest with fresh
// tokens in the query, and each of those used to become a new candidate, so
// the list kept reshuffling under the user. A stream is keyed by its address
// without the query; the newest address is kept (older tokens expire), and a
// probe result is reused.
//
// Some sites have no manifest: the player fetches the clip as a plain MP4, or
// as two, picture and sound (TikTok, Instagram). Those requests are noted
// too, read for what they hold (kit/sniff.js), and joined (kit/streams.js).

import { parseM3u8, qualityLabel } from '../kit/m3u8.js';
import { parseMpd } from '../kit/mpd.js';
import { PIECE_URL, copyKey, idTokens, mediaId, mediaInfo, otherClip, wholeFile } from '../kit/media-id.js';
import { sniff, isPart, isText, soundKind } from '../kit/sniff.js';
import { playedBy, printKey } from '../kit/print.js';
import { foldStreams, looseEnds } from '../kit/streams.js';
import { dropRules, sendReferrer, siteOf } from './net.js';

const MANIFEST_URL = /\.(m3u8|mpd)(\?|#|$)/i;
const MANIFEST_TYPE = /mpegurl|dash\+xml/i;
const MEDIA_TYPE = /^(video|audio)\/(mp4|x-m4v|x-m4a|m4a)|^audio\/(mpeg|mp3|ogg|opus|flac|x-flac|wav|x-wav|wave|webm)\b/i;
// A sound file some hosts send as plain bytes: known by its address.
const SOUND_URL = /\.(mp3|ogg|oga|opus|flac|wav|weba)(\?|#|$)/i;
const BYTES_TYPE = /^(application\/(octet-stream|binary)|binary\/octet-stream)?$/i;
// Sound files whose header says no length; the player's own is used.
const BARE_SOUND = new Set(['mp3', 'aac', 'ogg', 'opus', 'flac', 'wav', 'weba']);
const IN_PIECES = /[?&](bytestart|range)=/i;
// Bytes: a file under this is a stream's header or a sound effect, unless it
// carries a clip's id (a short clip's sound is only a few KB).
const SMALL = 100000;

const KEEP_MANIFESTS = 150; // a feed asks for five per clip
const KEEP_MEDIA = 60;
const PROBE_MAX = 40;

const fpKey = (tabId) => `fp:${tabId}`;
const OK_TTL_MS = 600000;
const FAIL_TTL_MS = 60000;
const probes = new Map(); // copy key -> { at, result }

// What each tab asked for, kept in memory and copied to storage.session for a
// worker that restarts. A feed sends a response every few milliseconds; a
// storage round trip for each held up every list of copies behind them.
const lists = new Map();
const saving = new Map();
async function listOf(tabId) {
  if (!lists.has(tabId)) lists.set(tabId, (await chrome.storage.session.get(fpKey(tabId)))[fpKey(tabId)] || []);
  return lists.get(tabId);
}
function keep(tabId) {
  clearTimeout(saving.get(tabId));
  saving.set(
    tabId,
    setTimeout(() => {
      saving.delete(tabId);
      if (lists.has(tabId)) chrome.storage.session.set({ [fpKey(tabId)]: lists.get(tabId) }).catch(() => {});
    }, 500),
  );
}

let noting = Promise.resolve();
function note(tabId, frameId, url, kind, at) {
  if (tabId < 0) return;
  noting = noting
    .then(async () => {
      const cur = await listOf(tabId);
      const ck = copyKey(url);
      const have = cur.find((c) => c.key === ck);
      if (have) {
        if (have.url === url || (kind === 'media' && IN_PIECES.test(url))) return;
        have.url = url;
        have.frameId = frameId;
      } else {
        // The files an already known stream is made of are not clips.
        const mid = kind === 'media' ? mediaId(url) : '';
        if (kind === 'media' && cur.some((c) => c.kind !== 'media' && (sameFolder(c.url, url) || (mid && mediaId(c.url) === mid)))) return;
        cur.push({ key: ck, url, kind, frameId, at });
      }
      const media = cur.filter((c) => c.kind === 'media').slice(-KEEP_MEDIA);
      const manifests = cur.filter((c) => c.kind !== 'media').slice(-KEEP_MANIFESTS);
      lists.set(tabId, [...manifests, ...media]);
      keep(tabId);
    })
    .catch((e) => console.warn('[RedDot] noting a stream', e));
}

// Under the manifest's own folder on the same host.
export function sameFolder(manifest, file) {
  try {
    const m = new URL(manifest);
    const f = new URL(file);
    const dir = m.pathname.replace(/[^/]*$/, '');
    return m.host === f.host && dir.length > 1 && f.pathname.startsWith(dir);
  } catch {
    return false;
  }
}

chrome.webRequest?.onHeadersReceived?.addListener(
  (d) => {
    const head = (name) => d.responseHeaders?.find((h) => h.name.toLowerCase() === name)?.value || '';
    const type = head('content-type');
    if (MANIFEST_URL.test(d.url) || MANIFEST_TYPE.test(type)) {
      note(d.tabId, d.frameId, d.url, /\.mpd(\?|#|$)/i.test(d.url) || /dash/i.test(type) ? 'dash' : 'hls', d.timeStamp);
    } else if ((MEDIA_TYPE.test(type) || (SOUND_URL.test(d.url) && BYTES_TYPE.test(type.split(';')[0].trim()))) && !PIECE_URL.test(d.url) && d.statusCode < 300) {
      const size = Number(/\/(\d+)$/.exec(head('content-range'))?.[1] || head('content-length')) || 0;
      if (size && size < SMALL && !IN_PIECES.test(d.url) && !mediaId(d.url)) return;
      note(d.tabId, d.frameId, d.url, 'media', d.timeStamp);
    }
  },
  { urls: ['<all_urls>'], types: ['xmlhttprequest', 'media', 'other'] },
  ['responseHeaders'],
);

// A new page starts an empty list. Only a real page load: a single-page site
// moving on in place (a feed opening a post) keeps its players, which never
// ask for their streams again. This event can arrive after the new page's
// first requests, so what is dropped goes by time, not by order of arrival.
chrome.webNavigation?.onCommitted?.addListener((d) => {
  if (d.frameId !== 0) return;
  noting = noting
    .then(async () => {
      const cur = await listOf(d.tabId);
      lists.set(d.tabId, cur.filter((c) => c.at >= d.timeStamp));
      keep(d.tabId);
    })
    .catch(() => {});
});
export const forgetTab = (tabId) => {
  lists.delete(tabId);
  clearTimeout(saving.get(tabId));
  return chrome.storage.session.remove(fpKey(tabId));
};

// ------------------------------------------------------------ reading them

// A host that refuses a request without the page's address as Referer is
// asked again with it.
async function get(c, url, range, rules) {
  const ask = () => fetch(url, { credentials: 'include', headers: range ? { Range: `bytes=${range[0]}-${range[1] - 1}` } : {} });
  let res = await ask();
  if ((res.status === 401 || res.status === 403) && c.page) {
    const rule = await sendReferrer([url, res.url || url], c.page, 'probe').catch(() => null);
    if (rule != null) {
      rules.push(rule);
      res = await ask();
    }
  }
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return res;
}

async function getText(c, url, rules) {
  const res = await get(c, url, null, rules);
  return { text: (await res.text()).slice(0, 4_000_000), url: res.url || url };
}

// Bytes [from, to) of a file. A server that ignores ranges sends all of it:
// read only as far as needed.
async function getBytes(c, url, from, to, rules) {
  const res = await get(c, url, [from, to], rules);
  const skip = res.status === 206 ? 0 : from;
  const want = skip + (to - from);
  const out = new Uint8Array(want);
  const reader = res.body.getReader();
  let n = 0;
  while (n < want) {
    const { done, value } = await reader.read();
    if (done) break;
    const part = value.subarray(0, want - n);
    out.set(part, n);
    n += part.length;
  }
  reader.cancel().catch(() => {});
  return out.subarray(skip, n);
}

const HEAD = 65536;
const INDEX_MAX = 8_000_000;

async function readFile(c, url, rules, range = null) {
  // "length@offset", as playlists write a byte range.
  const [len, off] = String(range || '').split('@').map(Number);
  const start = off || 0;
  let info = sniff(await getBytes(c, url, start, start + Math.min(len || HEAD, HEAD), rules));
  if (info?.need && !range && info.need - info.from < INDEX_MAX) {
    const from = info.from;
    info = sniff(await getBytes(c, url, from, Math.max(info.need, from + HEAD * 8), rules));
    if (info?.need && info.need < INDEX_MAX) info = sniff(await getBytes(c, url, from, from + info.need, rules));
  }
  return info && !info.need ? info : null;
}

// An unreadable "video": text, one part of a stream, or no telling.
const whatElse = (bytes) => (isText(bytes) ? 'text' : isPart(bytes, bytes.length < HEAD) ? 'part' : 'piece');

const SOUND_CODEC = /mp4a|ac-3|ec-3|opus|flac|vorbis|mp3/i;

async function probe(c, rules) {
  const { url, kind: hint } = c;
  try {
    if (hint === 'file') return await probeOwn(c, rules);
    if (hint === 'media') {
      const whole = wholeFile(url);
      const t = await readFile(c, whole, rules);
      if (!t || !t.duration || !(t.video || t.audio)) {
        const first = await getBytes(c, whole, 0, HEAD, rules);
        const kind = soundKind(first);
        if (BARE_SOUND.has(kind)) return { url: whole, kind: 'file', ok: true, label: `${kind === 'weba' ? 'WEBM' : kind.toUpperCase()} sound`, duration: null, width: 0, height: 0, video: false, audio: true, ext: kind };
        return { url: whole, kind: 'file', ok: false, why: whatElse(first) };
      }
      return { url: whole, kind: 'file', ok: true, label: `MP4 ${qualityLabel(Math.min(t.width, t.height))}`.trim(), duration: t.duration, width: t.width, height: t.height, video: t.video, audio: t.audio, frames: t.frames, counted: !!t.counted };
    }
    const { text, url: finalUrl } = await getText(c, url, rules);
    const head = text.trimStart();
    if (head.startsWith('#EXTM3U')) {
      const pl = parseM3u8(text, finalUrl);
      let media = pl;
      let best = null;
      if (pl.master) {
        best = pl.variants[0];
        if (!best) return { url, kind: 'hls', ok: false, why: 'empty' };
        media = parseM3u8((await getText(c, best.url, rules)).text, best.url) || pl;
      }
      const height = best?.height || 0;
      const parts = [...pl.variants.map((v) => v.url), ...pl.audio.map((a) => a.uri), media.map?.url, media.first?.url].filter(Boolean).map(copyKey);
      const base = { url, kind: 'hls', master: pl.master, parts, duration: media.live ? null : media.duration || null };
      if (pl.encrypted || media.encrypted) return { ...base, ok: false, why: 'encrypted' };
      if (media.live) return { ...base, ok: false, why: 'live' };
      // Whether it has sound: a playlist of its own for it, else the codecs
      // named, else (nothing said) the stream's first bytes, read later.
      let audio = null;
      if (pl.master) {
        if (pl.audio.some((a) => a.uri) || SOUND_CODEC.test(best.codecs)) audio = true;
        else if (best.codecs) audio = false;
      }
      return {
        ...base,
        ok: true,
        height,
        width: best?.width || 0,
        sizes: pl.variants.filter((v) => v.width && v.height).map((v) => [v.width, v.height]),
        label: `HLS ${qualityLabel(height)}`.trim(),
        video: pl.master ? true : null,
        audio,
        look: audio == null ? media.map || media.first : null,
      };
    }
    if (head.startsWith('<') && /<(\w+:)?MPD[\s>]/.test(head)) {
      const mpd = parseMpd(text, finalUrl);
      if (!mpd || !mpd.video) return { url, kind: 'dash', ok: false, why: 'empty' };
      const base = { url, kind: 'dash', parts: mpd.files.map(copyKey), duration: mpd.duration || null };
      if (mpd.encrypted) return { ...base, ok: false, why: 'encrypted' };
      if (mpd.live) return { ...base, ok: false, why: 'live', duration: null };
      if (mpd.video.unsupported) return { ...base, ok: false, why: 'layout' };
      const { width, height } = mpd.video;
      return { ...base, ok: true, width, height, label: `DASH ${qualityLabel(height)}`.trim(), video: true, audio: !!mpd.audio };
    }
    return { url, kind: 'file', ok: false, why: isText(new TextEncoder().encode(text.slice(0, 64))) ? 'text' : 'not a manifest' };
  } catch (e) {
    return { url, kind: hint || 'unknown', ok: false, why: String(e?.message || e) };
  }
}

// The address a video plays as its own. Offered unless the site clearly keeps
// it to itself: refused even with the page's address, or a web page instead.
async function probeOwn(c, rules) {
  const own = { url: c.url, kind: 'file', ok: true, own: true, label: 'Video file' };
  try {
    if (!isText(await getBytes(c, c.url, 0, 512, rules))) return own;
    // A refusal dressed as a success: asked once more in the page's name.
    const rule = await sendReferrer(c.url, c.page, 'probe').catch(() => null);
    if (rule == null) return { ...own, ok: false, why: 'page' };
    rules.push(rule);
    return isText(await getBytes(c, c.url, 0, 512, rules)) ? { ...own, ok: false, why: 'page' } : own;
  } catch (e) {
    return /^HTTP 4\d\d$/.test(e?.message) ? { ...own, ok: false, why: e.message } : own;
  }
}

// Asked just before a plain file is copied: how is it fetched? 'named': with
// the page's address as Referer, as the page's own player does. 'plain':
// without (a site that turns that address away). 'none': not at all.
// url: where the file was found. urls: every address on the way there.
export async function howToFetch(url, page) {
  const look = async () => {
    const res = await fetch(url, { credentials: 'include', cache: 'no-store', headers: { Range: 'bytes=0-511' }, signal: AbortSignal.timeout(15000) });
    const reader = res.body?.getReader();
    const { value } = (await reader?.read()) || {};
    reader?.cancel().catch(() => {});
    const bad = !res.ok ? `HTTP ${res.status}` : !value || isText(value) ? 'text instead of a video' : '';
    const total = res.status === 206 ? /\/(\d+)$/.exec(res.headers.get('content-range') || '')?.[1] : res.headers.get('content-length');
    return { bad, url: res.url || url, size: Number(total) || 0 };
  };
  // Where it leads is only known once asked, and the server there may be the
  // one that checks: asked again with a rule that covers it too.
  let urls = [url];
  let last = null;
  for (let turn = 0; turn < 2; turn++) {
    const rule = await sendReferrer(urls, page, 'look').catch(() => null);
    if (rule == null) break;
    last = await look().catch(() => null);
    await dropRules([rule]);
    const sites = urls.map(siteOf);
    if (last) urls = [...new Set([...urls, last.url])];
    if (last && !last.bad) return { way: 'named', url: last.url, urls, size: last.size };
    if (!last || sites.includes(siteOf(last.url))) break;
  }
  const plain = await look().catch(() => null);
  if (plain && !plain.bad) return { way: 'plain', url: plain.url, urls: [url], size: plain.size };
  const why = plain?.bad || last?.bad;
  return { way: 'none', urls, size: 0, why: why ? `the site would not hand this file over (${why}). Record the video instead.` : 'the site did not answer. Try again, or record the video instead.' };
}

const reading = new Map(); // copy key -> the read under way: asked twice, read once
async function probeCached(c, rules) {
  const hit = probes.get(c.key);
  if (hit && Date.now() - hit.at < (hit.result.ok || /^(piece|part|text)$/.test(hit.result.why) ? OK_TTL_MS : FAIL_TTL_MS)) return { ...hit.result, url: c.kind === 'media' ? wholeFile(c.url) : c.url };
  if (!reading.has(c.key)) {
    const read = probe(c, rules).then((result) => {
      probes.set(c.key, { at: Date.now(), result });
      if (probes.size > 600) probes.delete(probes.keys().next().value);
      return result;
    });
    reading.set(c.key, read);
    read.finally(() => reading.delete(c.key));
  }
  return reading.get(c.key);
}

// A stream's sound, when its playlists did not say: read its first bytes.
async function lookInside(c, rules) {
  if (!c.look) return c;
  const t = await readFile(c, c.look.url, rules, c.look.range).catch(() => null);
  const more = { look: null, ...(t ? { video: t.video, audio: t.audio, ...(t.height && !c.height ? { width: t.width, height: t.height, label: `HLS ${qualityLabel(t.height)}` } : {}) } : {}) };
  const hit = probes.get(c.key);
  if (hit) hit.result = { ...hit.result, ...more };
  return { ...c, ...more };
}

// extra: what the page agents saw themselves ({ url, kind, frameId, at }),
// for manifests requested before the worker was listening and for plain
// files. videos: what the page's videos carry ({ mid, ids, prints }); the
// streams of clips known to be elsewhere are not even read. A file comes back
// with `played`, the prints of theirs found in it, and `counted`, whether all
// its frames were there to look through (so that a miss means another file). pages: frame -> address.
export async function candidates(tabId, extra = [], { videos = [], pages = {}, past = [] } = {}) {
  await noting;
  const seen = [...(await listOf(tabId))];
  const byKey = new Map();
  for (const c of [...extra.map((e) => ({ ...e, key: copyKey(e.url) })), ...seen]) {
    const had = byKey.get(c.key);
    // What a video plays as its own address stays a plain file.
    if (had?.kind === 'file' && c.kind === 'media') continue;
    byKey.set(c.key, had ? { ...had, ...c, at: Math.min(had.at || Infinity, c.at || Infinity), frameId: had.frameId ?? c.frameId } : c);
  }
  const pageIds = new Set(videos.flatMap((v) => v.ids || []));
  let list = [...byKey.values()].map((c) => ({ ...c, ...mediaInfo(c.url), ids: idTokens(c.url), page: pages[c.frameId] || pages[0] || '' }));
  list = list.filter((c) => c.kind === 'file' || !c.mid || !videos.length || !videos.every((v) => otherClip(v.mid, c.mid)));
  // The files a known stream is made of are not clips of their own.
  list = list.filter((c) => c.kind !== 'media' || !list.some((m) => (m.kind === 'hls' || m.kind === 'dash') && ((m.mid && m.mid === c.mid) || sameFolder(m.url, c.url))));
  // One clip in many bitrates (Instagram): the best picture and sound will do.
  list = list.filter((c) => c.kind !== 'media' || !c.bitrate || !list.some((o) => o.kind === 'media' && o.mid === c.mid && o.audio === c.audio && o.bitrate > c.bitrate));
  const rank = (c) => (c.kind === 'file' ? 3 : videos.some((v) => v.mid && v.mid === c.mid) ? 2 : c.ids.some((t) => pageIds.has(t)) ? 1 : 0);
  list = list.sort((a, b) => rank(b) - rank(a) || (b.at || 0) - (a.at || 0)).slice(0, PROBE_MAX);
  const rules = []; // one entry per use: they are counted
  let read;
  try {
    read = await Promise.all(list.map(async (c) => ({ ...(await probeCached(c, rules)), key: c.key, frameId: c.frameId ?? null, at: c.at || 0, mid: c.mid, ids: c.ids, bitrate: c.bitrate, page: c.page })));
    const under = new Set(read.flatMap((c) => (c.master ? c.parts : [])));
    read = await Promise.all(read.map((c) => (c.ok && !under.has(c.key) ? lookInside(c, rules) : c)));
  } finally {
    dropRules(rules);
  }
  const prints = new Map(videos.flatMap((v) => v.prints || []).map((p) => [printKey(p), p]));
  const gone = new Map(past.map((p) => [printKey(p), p]).filter(([k]) => !prints.has(k)));
  read = read.map(({ frames, ...c }) => ({ ...c, ...playedBy(frames, prints, gone) }));
  // Best first: usable, then taller.
  const whole = foldStreams(read);
  return [...whole, ...looseEnds(read, whole)]
    .map(({ parts, look, page, ...c }) => c)
    .sort((a, b) => Number(b.ok) - Number(a.ok) || (b.height || 0) - (a.height || 0) || a.key.localeCompare(b.key));
}
