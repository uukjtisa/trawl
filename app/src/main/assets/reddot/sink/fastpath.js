// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Fast path: save a stream the page is already pulling, without waiting for
// playback. Runs in the sink (an extension page), which may fetch any site
// with the user's cookies. Encrypted and live streams never get here; the
// service worker filters them out when it probes.

import { Input, UrlSource, BlobSource, ALL_FORMATS, MP4, WEBM, MATROSKA } from '../vendor/mediabunny/mediabunny.min.mjs';
import { remuxToMp4 } from '../kit/remux.js';
import { parseMpd } from '../kit/mpd.js';
import { isText } from '../kit/sniff.js';

const FETCH = { credentials: 'include' };
// A request that receives nothing for this long (headers or body) is given
// up and retried: a stream whose server stopped answering must fail visibly,
// not sit at 0%. It is an idle limit, so a long file is never cut off.
const IDLE_MS = 30000;
const RETRIES = 2;
// Body bytes are folded into one Blob every so often; Chrome keeps a large
// Blob on disk, so a multi-GB file does not sit in memory.
const FOLD_BYTES = 32 * 1024 * 1024;
const cancelled = () => new DOMException('Cancelled', 'AbortError');

// GET a whole body with retries. onBytes(n, total) reports progress as it
// arrives (negative n undoes a failed attempt's share).
export async function fetchBody(url, { signal = null, onBytes = null } = {}) {
  let last;
  for (let attempt = 0; attempt <= RETRIES; attempt++) {
    if (signal?.aborted) throw cancelled();
    const ctl = new AbortController();
    const stop = () => ctl.abort();
    signal?.addEventListener('abort', stop, { once: true });
    let timer = setTimeout(stop, IDLE_MS);
    const poke = () => {
      clearTimeout(timer);
      timer = setTimeout(stop, IDLE_MS);
    };
    let got = 0;
    try {
      const res = await fetch(url, { ...FETCH, signal: ctl.signal });
      if (!res.ok) {
        const refused = res.status === 401 || res.status === 403;
        const err = new Error(refused ? `the site refused it (HTTP ${res.status}). Record the video instead.` : `HTTP ${res.status}`);
        if (res.status < 500) err.final = true; // refused, not overloaded
        throw err;
      }
      poke();
      const total = Number(res.headers.get('content-length')) || 0;
      const type = res.headers.get('content-type') || '';
      const reader = res.body.getReader();
      let blob = new Blob([]);
      let pending = [];
      let pendingBytes = 0;
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        poke();
        pending.push(value);
        pendingBytes += value.byteLength;
        got += value.byteLength;
        if (pendingBytes >= FOLD_BYTES) {
          blob = new Blob([blob, ...pending]);
          pending = [];
          pendingBytes = 0;
        }
        onBytes?.(value.byteLength, total);
      }
      return { blob: new Blob([blob, ...pending], { type }), url: res.url || url };
    } catch (e) {
      if (signal?.aborted) throw cancelled();
      if (got) onBytes?.(-got, 0);
      if (e?.final) throw e;
      last = ctl.signal.aborted ? new Error('the site stopped answering') : e;
    } finally {
      clearTimeout(timer);
      signal?.removeEventListener('abort', stop);
    }
  }
  throw last;
}

// A plain video file, fetched by the extension itself (with the user's
// cookies, and the page's address as Referer while the copy runs).
// url is where the file was just found; from, the address it was found
// through, is tried when that one was good for a single use.
export async function downloadFile(url, onProgress, signal, { from = null, only = null } = {}) {
  if (only === 'sound') {
    const blob = await downloadFile(url, onProgress, signal, { from });
    return blob.slice(0, blob.size, 'audio/mp4');
  }
  try {
    return await wholeVideo(url, onProgress, signal);
  } catch (e) {
    if (signal?.aborted || !from || from === url) throw e;
    return wholeVideo(from, onProgress, signal);
  }
}

async function wholeVideo(url, onProgress, signal) {
  let got = 0;
  const { blob } = await fetchBody(url, {
    signal,
    onBytes: (n, total) => {
      got += n;
      if (total) onProgress?.(Math.min(0.99, got / total));
    },
  });
  if (blob.size < 1024 || isText(await blob.slice(0, 64).arrayBuffer())) throw new Error('the site sent text instead of a video. Record the video instead.');
  // The browser names a file after its type; some hosts send a wrong one.
  return /^(video|audio)\//.test(blob.type) ? blob : blob.slice(0, blob.size, 'video/mp4');
}

// A copy of a video that has sound must have it too. Failing says what to do
// next; a silent file would only be noticed much later.
function needSound(tracks, sound, only = null) {
  if (only === 'sound') return;
  if (!tracks.some((t) => t.type === 'video')) throw new Error('This copy is only the sound of a video, so it was not saved. Record the video instead.');
  if (sound && !tracks.some((t) => t.type === 'audio')) throw new Error('This copy came without its sound, so it was not saved. Record the video instead.');
}

async function bestTracks(input) {
  const videos = await input.getVideoTracks({
    sortBy: async (t) => [-(await t.getDisplayHeight()), -((await t.getBitrate()) || 0)],
  });
  const video = videos[0] || null;
  let audio = null;
  if (video && typeof video.getPairableAudioTracks === 'function') {
    const paired = await video.getPairableAudioTracks({ sortBy: async (t) => -((await t.getBitrate()) || 0) });
    audio = paired[0] || null;
  }
  if (!audio) audio = await input.getPrimaryAudioTrack();
  return [video, audio].filter(Boolean);
}

// Mediabunny fetches HLS itself and puts its own abort signal on each
// request, so a cancel is joined in through fetchFn, and the whole copy also
// rejects the moment it is cancelled (a hung request must not hold it).
// A copy that reports no progress for STALL_MS fails as not answering.
const STALL_MS = 120000;

// audioUrl: the sound's own playlist, when the two were found separately.
export async function downloadHls(url, onProgress, signal, { audioUrl = null, sound = false, only = null } = {}) {
  const fetchFn = (input, init = {}) => fetch(input, { ...init, signal: signal && init.signal ? AbortSignal.any([signal, init.signal]) : signal || init.signal });
  const [input, other] = [url, audioUrl].map(
    (u) =>
      u &&
      new Input({
        source: new UrlSource(u, { requestInit: FETCH, fetchFn, parallelism: 4 }),
        formats: ALL_FORMATS,
        formatOptions: { hls: { offsetTimestampsByDateTime: false } },
      }),
  );
  let stall;
  let fail;
  const stopped = new Promise((_, reject) => {
    fail = reject;
    signal?.addEventListener('abort', () => reject(cancelled()), { once: true });
  });
  const poke = () => {
    clearTimeout(stall);
    stall = setTimeout(() => fail(new Error('the site stopped answering')), STALL_MS);
  };
  poke();
  const work = (async () => {
    let tracks = await bestTracks(input);
    if (!tracks.length) throw new Error('No playable tracks in this stream');
    if (other) tracks = [tracks[0], await other.getPrimaryAudioTrack()].filter(Boolean);
    needSound(tracks, sound, only);
    poke();
    const duration = (await input.getDurationFromMetadata(tracks).catch(() => null)) || null;
    return remuxToMp4(tracks, {
      duration,
      onProgress: (p) => {
        poke();
        onProgress?.(p);
      },
    });
  })();
  work.catch(() => {}); // settled by the race below
  stopped.catch(() => {});
  try {
    return await Promise.race([work, stopped]);
  } finally {
    clearTimeout(stall);
    input.dispose?.();
    other?.dispose?.();
  }
}

async function fetchAll(urls, onBytes, parallel = 4, signal = null) {
  const parts = new Array(urls.length);
  let next = 0;
  const worker = async () => {
    while (next < urls.length) {
      const i = next++;
      try {
        parts[i] = (await fetchBody(urls[i], { signal })).blob;
      } catch (e) {
        if (e?.name === 'AbortError') throw e;
        throw new Error(`Segment ${i + 1} failed: ${e?.message || e}`);
      }
      onBytes(parts[i].size, i);
    }
  };
  await Promise.all(Array.from({ length: Math.min(parallel, urls.length) }, worker));
  return new Blob(parts);
}

async function dashTrackBlob(rep, onBytes, signal) {
  if (rep.unsupported) throw new Error('This DASH layout is not supported');
  if (rep.single) return fetchAll([rep.single], onBytes, 1, signal);
  const urls = rep.init ? [rep.init, ...rep.media] : rep.media;
  return fetchAll(urls, onBytes, 4, signal);
}

// The picture and the sound as two blobs, put into one MP4.
async function joinBlobs(blobs, { onProgress, duration, sound }) {
  const inputs = blobs.map((b) => new Input({ source: new BlobSource(b), formats: [MP4, WEBM, MATROSKA] }));
  try {
    const video = await inputs[0].getPrimaryVideoTrack();
    if (!video) throw new Error('The video could not be read');
    const tracks = [video, inputs[1] && (await inputs[1].getPrimaryAudioTrack())].filter(Boolean);
    needSound(tracks, sound || inputs.length > 1);
    return await remuxToMp4(tracks, { onProgress, duration });
  } finally {
    inputs.forEach((i) => i.dispose?.());
  }
}

// A clip its site serves as two files (TikTok, Instagram).
export async function downloadPair(url, onProgress, signal, { audioUrl, sound = true } = {}) {
  let got = 0;
  let total = 0;
  const one = (u) => {
    let known = false;
    return fetchBody(u, {
      signal,
      onBytes: (n, size) => {
        if (!known && size) {
          known = true;
          total += size;
        }
        got += n;
        if (total) onProgress?.(Math.min(0.9, (got / total) * 0.9));
      },
    });
  };
  const parts = await Promise.all([one(url), one(audioUrl)]);
  return joinBlobs(parts.map((p) => p.blob), { onProgress: (p) => onProgress?.(0.9 + p * 0.1), sound });
}

export async function downloadDash(url, onProgress, signal, { sound = false } = {}) {
  let manifest;
  try {
    manifest = await fetchBody(url, { signal });
  } catch (e) {
    if (e?.name === 'AbortError') throw e;
    throw new Error(`Manifest failed: ${e?.message || e}`);
  }
  const mpd = parseMpd(await manifest.blob.text(), manifest.url);
  if (!mpd || !mpd.video) throw new Error('No video in this manifest');
  const reps = [mpd.video, mpd.audio].filter(Boolean);
  const totalSegs = reps.reduce((n, r) => n + (r.single ? 1 : r.media.length + (r.init ? 1 : 0)), 0);
  let done = 0;
  const onBytes = () => {
    done += 1;
    onProgress?.(Math.min(0.9, (done / totalSegs) * 0.9));
  };
  const blobs = await Promise.all(reps.map((r) => dashTrackBlob(r, onBytes, signal)));
  return joinBlobs(blobs, { onProgress: (p) => onProgress?.(0.9 + p * 0.1), duration: mpd.duration, sound });
}
