// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Saving images (background/jobs.js startImages asks). For each one the
// addresses content/images.js found are tried in order, the original first:
// a guess is kept only when it is an image and at least as big as the one
// shown; what is shown is the last one tried. The bytes are kept exactly as
// sent, unless Settings asks for WebP and AVIF as PNG or JPG, and the page's
// link and title are written into the file (kit/image-tags.js).
//
// One image goes into the save folder; a page's pick goes into a folder of
// its own inside it: "example.com 2026-12-20".

import { getSettings } from '../kit/settings.js';
import { cleanParts, fileBase, outputName, safeFolder, FOLDER } from '../kit/names.js';
import { getHandle, writeInto } from '../kit/fs-store.js';
import { imageKind, tagImage } from '../kit/image-tags.js';
import { tokens } from '../kit/tokens.js';

const FETCH_MS = 30000;
const EXT = { png: 'png', jpg: 'jpg', gif: 'gif', webp: 'webp', avif: 'avif', bmp: 'bmp', svg: 'svg' };
const BY_TYPE = { 'image/png': 'png', 'image/jpeg': 'jpg', 'image/gif': 'gif', 'image/webp': 'webp', 'image/avif': 'avif', 'image/bmp': 'bmp', 'image/svg+xml': 'svg', 'image/x-icon': 'ico', 'image/vnd.microsoft.icon': 'ico', 'image/jxl': 'jxl', 'image/tiff': 'tif' };
const pad = (n) => String(n).padStart(2, '0');
const today = (d = new Date()) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;

// The first address that gives an image good enough to keep: { bytes, kind }.
async function pick(item, signal) {
  if (item.data) {
    const res = await fetch(item.data);
    const bytes = new Uint8Array(await res.arrayBuffer());
    return { bytes, kind: imageKind(bytes) || BY_TYPE[item.type] || 'png' };
  }
  const tries = item.tries || [];
  let why = 'No address to save it from';
  for (let i = 0; i < tries.length; i++) {
    const last = i === tries.length - 1;
    try {
      const res = await fetch(tries[i], { credentials: 'include', signal: AbortSignal.any([signal, AbortSignal.timeout(FETCH_MS)].filter(Boolean)) });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const bytes = new Uint8Array(await res.arrayBuffer());
      const kind = imageKind(bytes) || BY_TYPE[(res.headers.get('content-type') || '').split(';')[0].trim().toLowerCase()] || '';
      if (!kind) throw new Error('not an image');
      // A guess must be at least the size shown; what is shown is kept as it is.
      if (!last && kind !== 'svg' && item.w > 0) {
        const bmp = await createImageBitmap(new Blob([bytes])).catch(() => null);
        if (!bmp) throw new Error('not readable');
        const ok = bmp.width >= item.w * 0.95 && bmp.height >= item.h * 0.95;
        bmp.close();
        if (!ok) throw new Error('smaller than shown');
      }
      return { bytes, kind };
    } catch (e) {
      if (signal?.aborted) throw e;
      why = String(e?.message || e);
    }
  }
  throw new Error(why);
}

// WebP and AVIF made PNG or JPG (Settings), for programs that can't open them.
async function convert(bytes, kind, to) {
  if (!(kind === 'webp' || kind === 'avif') || (to !== 'png' && to !== 'jpg')) return { bytes, kind };
  const bmp = await createImageBitmap(new Blob([bytes]));
  const c = new OffscreenCanvas(bmp.width, bmp.height);
  const x = c.getContext('2d');
  if (to === 'jpg') {
    x.fillStyle = tokens.color.white; // JPG has no see-through: what was see-through turns white
    x.fillRect(0, 0, c.width, c.height);
  }
  x.drawImage(bmp, 0, 0);
  bmp.close();
  const blob = await c.convertToBlob(to === 'png' ? { type: 'image/png' } : { type: 'image/jpeg', quality: 0.95 });
  return { bytes: new Uint8Array(await blob.arrayBuffer()), kind: to };
}

// Its file's name: its own words (Settings, File name, for an image), else
// the list for a video without a name (site · date · time by default).
function nameFor(item, set, site, at) {
  const info = { name: item.name || '', site, at, page: item.pageTitle || '' };
  if (item.name) return fileBase(cleanParts(set.save.image, 'image'), info);
  return fileBase(cleanParts(set.save.unnamed, 'unnamed'), info);
}

// job: { jobId, items, multi, page, pageTitle, site }. progress(phase, pct).
export async function saveImages(job, { progress, signal }) {
  const set = await getSettings();
  const items = job.items || [];
  const sub = job.multi ? safeFolder(`${job.site || 'images'} ${today()}`) : '';
  const own = !set.save.ask && set.save.folder ? await getHandle('save').catch(() => null) : null;
  let dir = own && (await own.queryPermission({ mode: 'readwrite' }).catch(() => '')) === 'granted' ? own : null;
  if (dir && sub) dir = await dir.getDirectoryHandle(sub, { create: true }).catch(() => null);
  const top = set.save.phFolder || FOLDER;
  let saved = 0;
  let failed = 0;
  let bytesOut = 0;
  let path = '';
  let error = '';
  for (let i = 0; i < items.length; i++) {
    progress('downloading', i / items.length);
    const item = items[i];
    try {
      let { bytes, kind } = await pick(item, signal);
      ({ bytes, kind } = await convert(bytes, kind, set.media.image));
      if (set.media.imageTags !== false) bytes = tagImage(bytes, { title: item.pageTitle || job.pageTitle || '', link: item.page || job.page || '' });
      const ext = EXT[kind] || kind || 'img';
      const base = nameFor(item, set, job.site || '', Date.now() + i);
      const blob = new Blob([bytes], { type: kind === 'svg' ? 'image/svg+xml' : `image/${kind === 'jpg' ? 'jpeg' : kind}` });
      if (dir) {
        const name = await writeInto(dir, outputName(base, { ext, folder: '' }), blob);
        path = sub ? `${set.save.folder}/${sub}` : `${set.save.folder}/${name}`;
      } else {
        const filename = outputName(base, { ext, folder: top, sub });
        const url = URL.createObjectURL(blob);
        await chrome.runtime.sendMessage({ to: 'sw', op: 'side-file', url, filename, saveAs: !job.multi && !!set.save.ask });
        setTimeout(() => URL.revokeObjectURL(url), 120000);
        path = sub ? `${top}/${sub}` : filename;
      }
      saved += 1;
      bytesOut += bytes.length;
    } catch (e) {
      if (signal?.aborted) throw e;
      failed += 1;
      error = String(e?.message || e);
      console.warn('[RedDot sink] an image was not saved:', e);
    }
  }
  progress('writing', 1);
  chrome.runtime.sendMessage({ to: 'sw', op: 'images-done', jobId: job.jobId, path, bytes: bytesOut, saved, failed, error }).catch(() => {});
}
