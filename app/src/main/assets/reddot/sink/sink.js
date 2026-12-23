// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The sink: an offscreen document that turns stored recordings and fast-path
// streams into MP4 files. It makes the blob URL; the service worker hands it
// to chrome.downloads (offscreen documents have no downloads API) and tells
// the sink to revoke it once the file is written.
//
// It also holds the tiny tab captures that keep a recording tab drawing
// while it is in the background (see background/tabs.js), and records live
// calls (call.js).

import { applyTokens } from '../kit/tokens.js';
import { getSession } from '../background/store.js';
import { muxSession } from './mux.js';
import { muxCaught } from './mux-caught.js';
import { downloadHls, downloadDash, downloadFile, downloadPair } from './fastpath.js';
import { firstFrame } from './peek.js';
import { tooSmall, soundKind } from '../kit/sniff.js';
import { legacyBase, outputName, partSuffix, typedAs } from '../kit/names.js';
import { muxSound, tagsFor, toMp3, retag } from './media-out.js';
import { tagMp3 } from '../kit/id3.js';
import { getSettings } from '../kit/settings.js';
import { getHandle, writeInto } from '../kit/fs-store.js';
import { CallRecorder } from './call.js';
import { TabSound } from './tab-sound.js';
import { saveImages } from './images.js';
import { KEEP_MS } from '../kit/room.js';
import { ENDED as ENDED_PHASES } from '../kit/processing.js';

const urls = new Set();
const files = new Map(); // blob URL of a built file -> its Blob, while it is being written or kept
const kept = new Map(); // blob URL -> timer: a file whose writing failed, kept for Try again
const controllers = new Map(); // jobId -> AbortController, while a save runs
const keeps = new Map(); // tabId -> MediaStream
const calls = new Map(); // sessionId -> CallRecorder

async function keep(tabId, streamId) {
  release(tabId);
  const stream = await navigator.mediaDevices.getUserMedia({
    audio: false,
    video: { mandatory: { chromeMediaSource: 'tab', chromeMediaSourceId: streamId, maxWidth: 64, maxHeight: 64, maxFrameRate: 60 } },
    // A hidden tab only draws as often as its capture asks: at 1 frame a
    // second its video was drawn unevenly and every second came out rough.
    // 60 covers 60 fps video; 64x64 frames cost next to nothing.
  });
  keeps.set(tabId, stream);
  for (const track of stream.getTracks()) {
    track.addEventListener('ended', () => {
      if (keeps.get(tabId) !== stream) return;
      keeps.delete(tabId);
      chrome.runtime.sendMessage({ to: 'sw', op: 'keep-ended', tabId }).catch(() => {});
    });
  }
}

function release(tabId) {
  const stream = keeps.get(tabId);
  if (!stream) return;
  keeps.delete(tabId);
  for (const track of stream.getTracks()) track.stop();
}

// ---- live calls (background/calls.js asks, call.js does it)

const said = (e) => ({ ok: false, code: e?.code && typeof e.code === 'string' ? e.code : e?.name || 'error', error: String(e?.message || e) });

// app: there is no dock to hide and the worker may be asleep by the time the
// user has picked a window, so it starts by itself.
async function callOpen({ session, tabId = null, streamId = null, tab = null, size, mic, heard, app = false }) {
  const rec = new CallRecorder({
    session,
    tabId,
    onTell: (st) => chrome.runtime.sendMessage({ type: 'call-status', ...st }).catch(() => {}),
    onEnd: (end) => {
      if (!end.part) calls.delete(session.id); // a picture's own file can end while the call goes on
      chrome.runtime.sendMessage({ to: 'sw', op: 'call-ended', ...end }).catch(() => {});
    },
  });
  calls.set(session.id, rec);
  try {
    const got = await rec.open({ streamId, tab, size, mic, heard });
    if (app) rec.start();
    return { ok: true, ...got };
  } catch (e) {
    calls.delete(session.id);
    if (!app) rec.onEnd = () => {};
    rec.stop('failed');
    return said(e);
  }
}

// ---- a tab's sound (background/tab-sound.js asks, tab-sound.js does it)

const sounds = new Map(); // sessionId -> TabSound

async function soundOpen({ session, tabId, streamId }) {
  const rec = new TabSound({
    session,
    tabId,
    onTell: (st) => chrome.runtime.sendMessage({ type: 'tab-sound-status', ...st }).catch(() => {}),
    onEnd: (end) => {
      sounds.delete(session.id);
      chrome.runtime.sendMessage({ to: 'sw', op: 'tab-sound-ended', ...end }).catch(() => {});
    },
  });
  sounds.set(session.id, rec);
  try {
    return await rec.open(streamId);
  } catch (e) {
    sounds.delete(session.id);
    rec.onEnd = () => {};
    rec.stop('failed');
    return said(e);
  }
}

async function soundAct({ sessionId, act }) {
  const rec = sounds.get(sessionId);
  if (!rec) return { ok: false, code: 'gone' };
  if (act === 'stop') await rec.stop('stopped');
  return { ok: true };
}

async function callAct({ act, sessionId, on }) {
  const rec = calls.get(sessionId);
  if (!rec) return { ok: false, code: 'gone' };
  try {
    if (act === 'go') rec.start();
    if (act === 'pause') rec.pause(!!on);
    if (act === 'heard') rec.setHeard(!!on);
    if (act === 'mic') await rec.setMic(!!on);
    if (act === 'stop') await rec.stop('stopped');
    // Focus and the pictures with files of their own (content/feeds.js measures them).
    if (act === 'view') rec.view(on || {});
    if (act === 'out-add') return await rec.addOut(on || {});
    if (act === 'out-drop') return await rec.dropOut(on);
    return { ok: true };
  } catch (e) {
    return said(e);
  }
}

// Throws once the job was cancelled, so the build or copy loop stops at its
// next progress report.
// Progress goes to every page of the extension (each tab's dock, the hub,
// the worker), through the browser's own main thread. A copy reported every
// network chunk sent hundreds a second per save, enough to freeze a phone's
// browser ("isn't responding"): a step is said at once, progress inside it
// at most every PROGRESS_MS.
const PROGRESS_MS = 250;
const lastSaid = new Map(); // jobId -> { phase, at }
function progress(job, phase, pct, extra = {}) {
  if (controllers.get(job.jobId)?.signal.aborted && phase !== 'cancelled') throw new DOMException('Cancelled', 'AbortError');
  const last = lastSaid.get(job.jobId);
  const now = Date.now();
  if (last && last.phase === phase && now - last.at < PROGRESS_MS && !Object.keys(extra).length) return;
  if (ENDED_PHASES.has(phase)) lastSaid.delete(job.jobId);
  else lastSaid.set(job.jobId, { phase, at: now });
  chrome.runtime.sendMessage({ type: 'job', jobId: job.jobId, sessionId: job.sessionId || null, phase, pct, ...extra }).catch(() => {});
}

// Where a built file goes (Settings, Saving): the folder picked with Choose
// folder when there is one and the browser still allows writing to it (no
// Save as dialog asked for), else Downloads > the RedDot folder. The worker
// hears which, so the dock can say when it fell back.
// file: the name the dock showed; a recording from before names had parts
// has none, and gets one from its title.
// side: a file that goes with the saved one (its cover .jpg), saved beside
// it with the same name, and not followed as a save of its own.
// Whether a built file can be read back. In a private window the browser
// holds every file being built in memory, within one limit; past it the file
// comes out broken (any read fails), and the browser's writing it fails at
// the end with NETWORK_FAILED. Reading a byte at each end tells it at once.
async function whole(blob) {
  if (!blob?.size) return true;
  try {
    await blob.slice(0, 1).arrayBuffer();
    await blob.slice(blob.size - 1).arrayBuffer();
    return true;
  } catch {
    return false;
  }
}

async function checkWhole(job, blob) {
  if (await whole(blob)) return;
  const e = new Error(
    job.private
      ? 'This private window ran out of memory for the file. Long recordings are safer in a normal window.'
      : 'The browser ran out of memory for the file. Try again once the other saves are done.',
  );
  e.tooBig = true;
  e.bytes = blob.size;
  throw e;
}

function letGo(url) {
  clearTimeout(kept.get(url));
  kept.delete(url);
  files.delete(url);
  if (urls.delete(url)) URL.revokeObjectURL(url);
}

async function handOver(job, blob, title, extra = {}, { ext = 'mp4', site = '', file = '', call = false, side = null } = {}) {
  const set = await getSettings();
  // Typed by its ending, or Chrome renames it (an MP3 typed as MP4 is saved as .mp4).
  blob = typedAs(blob, ext);
  if (side) side = { ...side, blob: typedAs(side.blob, side.ext) };
  const parts = { partial: !!extra.partial, suffix: partSuffix(job.range, job.group), ext };
  const base = file || legacyBase(set.save, title, site);
  // Calls can have a folder of their own (Settings, Calls); without one they go where everything goes.
  const own = call && set.call.folder;
  const folder = own || (set.save.ask ? null : set.save.folder);
  let fellBack = false;
  if (folder) {
    try {
      const dir = await getHandle(own ? 'calls' : 'save');
      if (dir && (await dir.queryPermission({ mode: 'readwrite' })) === 'granted') {
        const name = await writeInto(dir, outputName(base, { ...parts, folder: '' }), blob);
        if (side) await writeInto(dir, outputName(base, { ...parts, ext: side.ext, folder: '' }), side.blob).catch(() => {});
        chrome.runtime.sendMessage({ to: 'sw', op: 'saved-direct', jobId: job.jobId, sessionId: job.sessionId || null, path: `${folder}/${name}`, bytes: blob.size, ...extra }).catch(() => {});
        return;
      }
      fellBack = true;
    } catch (e) {
      console.warn('[RedDot sink] writing to the chosen folder failed:', e);
      fellBack = true;
    }
  }
  const filename = outputName(base, { ...parts, folder: set.save.phFolder || 'RedDot' });
  const url = URL.createObjectURL(blob);
  urls.add(url);
  files.set(url, blob);
  chrome.runtime.sendMessage({ to: 'sw', op: 'download', jobId: job.jobId, sessionId: job.sessionId || null, url, filename, bytes: blob.size, fellBackFolder: fellBack, ...extra }).catch(() => {});
  if (side) sideFile(side.blob, outputName(base, { ...parts, ext: side.ext, folder: set.save.phFolder || 'RedDot' }));
}

// A file saved beside another (a cover), through the browser's downloads.
function sideFile(blob, filename) {
  const url = URL.createObjectURL(typedAs(blob, filename.split('.').pop()));
  urls.add(url);
  chrome.runtime.sendMessage({ to: 'sw', op: 'side-file', url, filename }).catch(() => {});
  setTimeout(() => {
    if (urls.delete(url)) URL.revokeObjectURL(url);
  }, 120000);
}

// The cover saved beside a sound file (Settings: Cover saved beside it).
const coverSide = (art, media) => (art?.blob && media?.coverFile !== false ? { blob: art.blob, ext: 'jpg' } : null);

// A sound file in the format asked for, tagged. blob: the sound as the site
// sent it (or as caught); ext: its kind. Returns { blob, ext }.
// fromVideo: blob is a video whose sound alone is wanted (its Output); the
// sound is copied out of it as it is, never encoded again.
async function finishSound(job, blob, ext, tags, mp3, onProgress, { fromVideo = false } = {}) {
  const signal = controllers.get(job.jobId)?.signal;
  if (mp3 && ext !== 'mp3') return { blob: await toMp3(blob, tags, { onProgress, signal }), ext: 'mp3' };
  if (fromVideo) return retag(blob, { tags, audioOnly: true, onProgress, signal });
  if (!tags) return { blob, ext };
  if (ext === 'mp3') return { blob: await tagMp3(blob, tags), ext };
  if ((ext === 'm4a' || ext === 'opus' || ext === 'ogg' || ext === 'aac') && blob.size < RETAG_MAX) {
    try {
      return await retag(blob, { tags, audioOnly: true, onProgress, signal });
    } catch (e) {
      if (signal?.aborted) throw e;
      console.warn('[RedDot sink] tags left out:', e);
    }
  }
  return { blob, ext };
}

// Bigger than this, a file is saved without new tags: tagging copies the
// whole file in memory once more.
const RETAG_MAX = 1.5 * 1024 ** 3;

async function save(job) {
  const session = await getSession(job.sessionId);
  if (!session) throw new Error('That recording is gone');
  progress(job, 'building', 0);
  let last = 0;
  const onProgress = (p) => {
    if (p - last >= 0.02) {
      last = p;
      progress(job, 'building', p);
    }
  };
  const set = await getSettings();
  const sound = !!session.output;
  const t = session.tags || {};
  const { tags, art } = session.method === 'call' ? { tags: null, art: null } : await tagsFor({ title: session.name || session.title, artist: t.artist, album: t.album, link: session.link, cover: t.cover || (typeof session.thumb === 'string' ? session.thumb : session.thumb?.url) || '' }, set.media, { sound });
  const opts = { range: job.range || null, signal: controllers.get(job.jobId)?.signal, onProgress };
  let result;
  let ext = 'mp4';
  if (sound) {
    const mp3 = session.output === 'mp3';
    // Sound only: kept as it came, then made an MP3 if that was asked for.
    result = await muxSound(session, { ...opts, tags: mp3 ? null : tags });
    ext = result.ext;
    if (mp3) ({ blob: result.blob, ext } = await finishSound(job, result.blob, ext, tags, true, onProgress));
  } else result = await (session.method === 'catch' ? muxCaught : muxSession)(session, { ...opts, tags });
  await checkWhole(job, result.blob);
  progress(job, 'writing', 1);
  await handOver(
    job,
    result.blob,
    session.title,
    { recorded: result.recorded, partial: result.partial, finish: !!job.finish, part: !!job.range, group: job.group || null },
    { ext, site: session.key?.host || '', file: session.file || '', call: session.method === 'call', side: sound ? coverSide(art, set.media) : null },
  );
}

async function fastpath(job) {
  progress(job, 'downloading', 0);
  const onProgress = (p) => progress(job, 'downloading', p);
  const signal = controllers.get(job.jobId)?.signal;
  const get = { dash: downloadDash, hls: downloadHls, file: job.audioUrl ? downloadPair : downloadFile }[job.kind] || downloadHls;
  let blob = await get(job.url, onProgress, signal, { audioUrl: job.audioUrl || null, sound: !!job.sound, only: job.only || null, from: job.from || null });
  const short = tooSmall(blob.size, job.duration);
  if (short) throw new Error(short);
  // What the bytes are, whatever the address or the site said.
  let ext = job.ext || 'mp4';
  const head = new Uint8Array(await blob.slice(0, 64).arrayBuffer());
  const video = ext === 'mp4' || ext === 'webm' || ext === 'mov' || ext === 'm4v' || ext === 'mkv';
  const kind = soundKind(head, video);
  if (kind && !(video && kind === 'm4a')) ext = kind;
  // Only the sound of a video: its Output said so.
  const fromVideo = video && (job.output === 'audio' || job.output === 'mp3') && job.only !== 'sound' && !/^(m4a|mp3|aac|opus|ogg|flac|wav|weba)$/.test(ext);
  const sound = fromVideo || !video || job.only === 'sound' || /^(m4a|mp3|aac|opus|ogg|flac|wav|weba)$/.test(ext);
  const set = await getSettings();
  const t = job.tags || {};
  const { tags, art } = await tagsFor({ title: job.name || job.title, artist: t.artist, album: t.album, link: t.link || job.referrer || '', cover: t.cover || job.thumb || '' }, set.media, { sound });
  const mp3 = sound && (job.output === 'mp3' || (job.output !== 'audio' && set.media.sound === 'mp3'));
  progress(job, 'building', 0);
  if (sound) ({ blob, ext } = await finishSound(job, blob, ext, tags, mp3, (p) => progress(job, 'building', p), { fromVideo }));
  else if (tags && (ext === 'mp4' || ext === 'm4v' || ext === 'mov') && blob.size < RETAG_MAX) {
    try {
      ({ blob, ext } = await retag(blob, { tags, onProgress: (p) => progress(job, 'building', p), signal }));
    } catch (e) {
      if (signal?.aborted) throw e;
      console.warn('[RedDot sink] tags left out:', e);
    }
  }
  await checkWhole(job, blob);
  progress(job, 'writing', 1);
  await handOver(job, blob, job.title, {}, { ext, site: job.site || '', file: job.file || '', side: sound ? coverSide(art, set.media) : null });
}

chrome.runtime.onMessage.addListener((msg, sender, respond) => {
  if (!msg || msg.to !== 'sink') return false;
  if (msg.op === 'ping') {
    respond({ ok: true });
    return false;
  }
  // No download manager: save by clicking a download link (caps.js).
  if (msg.op === 'anchor') {
    try {
      const a = document.createElement('a');
      a.href = msg.url;
      a.download = String(msg.filename || 'video.mp4').split('/').pop();
      document.body.append(a);
      a.click();
      a.remove();
      setTimeout(() => letGo(msg.url), 120000);
      respond({ ok: true });
    } catch (e) {
      respond({ ok: false, error: String(e?.message || e) });
    }
    return false;
  }
  if (msg.op === 'keep') {
    keep(msg.tabId, msg.streamId).then(
      () => respond({ ok: true }),
      (e) => respond({ ok: false, error: String(e?.message || e) }),
    );
    return true;
  }
  if (msg.op === 'peek') {
    firstFrame(msg).then(respond, (e) => respond({ media: null, why: String(e?.message || e) }));
    return true;
  }
  if (msg.op === 'release') {
    release(msg.tabId);
    respond({ ok: true });
    return false;
  }
  if (msg.op === 'call-open' || msg.op === 'call-act') {
    (msg.op === 'call-open' ? callOpen : callAct)(msg).then(respond);
    return true;
  }
  if (msg.op === 'sound-open' || msg.op === 'sound-act') {
    (msg.op === 'sound-open' ? soundOpen : soundAct)(msg).then(respond);
    return true;
  }
  // Free up space (worker extras.js freeSpace): the files kept for Try
  // again go, and the answer says whether anything here is still in use (a
  // save, a file being written, a background tab kept drawing, a call, a
  // tab's sound). Idle, the worker may close this document.
  if (msg.op === 'tidy') {
    let freed = 0;
    for (const url of [...kept.keys()]) {
      freed += files.get(url)?.size || 0;
      letGo(url);
    }
    respond({ freed, busy: controllers.size + files.size + keeps.size + calls.size + sounds.size > 0 });
    return false;
  }
  if (msg.op === 'call-list') {
    respond([...calls.values()].map((c) => c.status()));
    return false;
  }
  if (msg.op === 'save' || msg.op === 'fastpath' || msg.op === 'images') {
    const run = msg.op === 'save' ? save : msg.op === 'images' ? (job) => saveImages(job, { progress: (phase, pct) => progress(job, phase, pct), signal: controllers.get(job.jobId)?.signal }) : fastpath;
    const ctl = new AbortController();
    controllers.set(msg.jobId, ctl);
    run(msg)
      .catch((err) => {
        if (ctl.signal.aborted || err?.name === 'AbortError') {
          progress(msg, 'cancelled', 0);
          return;
        }
        console.error('[RedDot sink]', err);
        progress(msg, 'error', 0, { message: String(err?.message || err), tooBig: !!err?.tooBig, bytes: err?.bytes || 0 });
      })
      .finally(() => controllers.delete(msg.jobId));
  } else if (msg.op === 'cancel') {
    controllers.get(msg.jobId)?.abort();
  } else if (msg.op === 'revoke' && urls.has(msg.url)) {
    letGo(msg.url);
  } else if (msg.op === 'hold' || msg.op === 'whole') {
    // hold: the browser's writing failed; keep the file a while if it is
    // whole (Try again then only writes it), else let it go. whole: is a
    // kept one still here and readable?
    const blob = files.get(msg.url);
    (blob ? whole(blob) : Promise.resolve(false)).then((ok) => {
      if (msg.op === 'whole') {
        // Being written again: no longer on a timer (written, it is let go).
        if (ok) {
          clearTimeout(kept.get(msg.url));
          kept.delete(msg.url);
        }
        return respond({ whole: ok });
      }
      if (!ok) {
        letGo(msg.url);
        return respond({ held: false });
      }
      clearTimeout(kept.get(msg.url));
      kept.set(msg.url, setTimeout(() => letGo(msg.url), KEEP_MS));
      respond({ held: true, bytes: blob.size });
    });
    return true;
  }
  return false;
});

// Hosted in a tab (no offscreen documents, or no download manager): say what
// the tab is for, so nobody closes it mid-save.
if (new URLSearchParams(location.search).has('tab')) {
  applyTokens();
  document.getElementById('tabNote').hidden = false;
}
