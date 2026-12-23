// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The first frame of a stream or file, as a small picture, for the copies
// the dock lists without a video to show for them. Reads only the start: a
// few hundred KB, in the smallest quality on offer.

import { Input, UrlSource, BlobSource, CanvasSink, ALL_FORMATS } from '../vendor/mediabunny/mediabunny.min.mjs';
import { parseMpd } from '../kit/mpd.js';
import { fetchBody } from './fastpath.js';

const W = 192;
const H = 108;
const GIVE_UP_MS = 15000;
const BLANK = 14; // of 255 from black or white: many videos open on one, which shows nothing
const LATER = 2; // seconds in, tried when they do

async function open({ url, kind }, signal) {
  if (kind === 'dash') {
    const manifest = await fetchBody(url, { signal });
    const video = parseMpd(await manifest.blob.text(), manifest.url)?.video;
    if (!video || video.unsupported || video.single) return video?.single ? open({ url: video.single, kind: 'file' }, signal) : null;
    const parts = await Promise.all([video.init, video.media[0]].filter(Boolean).map((u) => fetchBody(u, { signal })));
    return new Input({ source: new BlobSource(new Blob(parts.map((p) => p.blob))), formats: ALL_FORMATS });
  }
  const fetchFn = (input, init = {}) => fetch(input, { ...init, signal: init.signal ? AbortSignal.any([signal, init.signal]) : signal });
  return new Input({
    source: new UrlSource(url, { requestInit: { credentials: 'include' }, fetchFn, parallelism: 1 }),
    formats: ALL_FORMATS,
    formatOptions: { hls: { offsetTimestampsByDateTime: false } },
  });
}

function isBlank(canvas) {
  const { data } = canvas.getContext('2d').getImageData(0, 0, canvas.width, canvas.height);
  let sum = 0;
  let n = 0;
  for (let i = 0; i < data.length; i += 64) {
    sum += data[i] + data[i + 1] + data[i + 2];
    n += 3;
  }
  return sum / n < BLANK || sum / n > 255 - BLANK;
}

// { media: is it one, video, thumb ('' when it has no picture or this
// browser can't show it), width, height, duration }
async function look(input, signal) {
  if (!input || !(await input.canRead().catch(() => false))) return { media: signal.aborted ? null : false };
  const [track] = await input.getVideoTracks({ sortBy: async (t) => [await t.getDisplayHeight()] });
  const duration = (await input.getDurationFromMetadata().catch(() => null)) || null;
  if (!track) return { media: !!(await input.getPrimaryAudioTrack()), video: false, thumb: '', duration };
  const facts = { media: true, video: true, thumb: '', width: await track.getDisplayWidth(), height: await track.getDisplayHeight(), duration };
  if (!(await track.canDecode())) return facts;
  const frames = new CanvasSink(track, { width: W, height: H, fit: 'cover' });
  const from = await track.getFirstTimestamp();
  let shot = await frames.getCanvas(from);
  if (shot && isBlank(shot.canvas)) shot = (await frames.getCanvas(from + LATER).catch(() => null)) || shot;
  if (!shot) return facts;
  const blob = shot.canvas.convertToBlob ? await shot.canvas.convertToBlob({ type: 'image/jpeg', quality: 0.75 }) : await new Promise((r) => shot.canvas.toBlob(r, 'image/jpeg', 0.75));
  facts.thumb = await new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(reader.result);
    reader.onerror = () => reject(reader.error);
    reader.readAsDataURL(blob);
  });
  return facts;
}

export async function firstFrame(what) {
  const ctl = new AbortController();
  const late = new Promise((_, reject) => ctl.signal.addEventListener('abort', () => reject(new Error('took too long')), { once: true }));
  late.catch(() => {});
  const timer = setTimeout(() => ctl.abort(), GIVE_UP_MS);
  let input = null;
  try {
    input = await Promise.race([open(what, ctl.signal), late]);
    return await Promise.race([look(input, ctl.signal), late]);
  } finally {
    clearTimeout(timer);
    ctl.abort();
    input?.dispose?.();
  }
}
