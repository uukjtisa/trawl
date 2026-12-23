// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Saving. The sink builds the MP4 and hands back a blob URL; the browser
// writes it to disk. Every save is a job whose phase is kept in
// storage.session, so a dock that missed a message, or a worker that was
// stopped mid-save, still knows where each save stands. Saves run here and in
// the sink, never in the page: closing the tab does not interrupt one.

import { caps } from './caps.js';
import * as store from './store.js';
import { Timeline } from '../content/timeline.js';
import { outputName, copyExt, legacyBase, partSuffix } from '../kit/names.js';
import { getSettings } from '../kit/settings.js';
import { attached, broadcast, settle, ensureSink, sessionValue } from './state.js';
import { sendReferrer, dropRules } from './net.js';
import { howToFetch } from './manifests.js';
import { ENDED } from '../kit/processing.js';
import { savedFrom } from '../kit/links.js';
import { ROOM, ONE_FILE_MAX, HEAVY_PC, HEAVY_PHONE, SMALL, estimate, copyEstimate, plan, partsFor, cutTimes, partRanges } from '../kit/room.js';

const JOB_KEEP_MS = 10 * 60 * 1000;
const FAILED_KEEP_MS = 24 * 60 * 60 * 1000; // listed until tried again or dismissed
const SILENT_KEEP_MS = 60 * 60 * 1000; // a running one that says nothing
const BEAT_MS = 20000; // a running save's row is written at least this often
// A direct copy this close in length to a recording counts as the same video.
const SAME_LENGTH = 1.5;
const HISTORY_MAX = 500;
const DL = (id) => `dl:${id}`;

// ---------------------------------------------------------------- job table

let jobWrite = Promise.resolve();
const lastPhase = new Map(); // jobId -> { bucket, at }: phase and tenth last written, to skip needless writes
// A failed one, and one waiting its turn, stay until they are dealt with.
const keepFor = (j) => (j.phase === 'error' || j.phase === 'waiting' ? FAILED_KEEP_MS : ENDED.has(j.phase) ? JOB_KEEP_MS : SILENT_KEEP_MS);

export function setJob(jobId, patch, { quiet = false } = {}) {
  jobWrite = jobWrite
    .then(async () => {
      const jobs = await sessionValue('jobs', {});
      const now = Date.now();
      for (const [id, j] of Object.entries(jobs)) if (now - j.at > keepFor(j)) delete jobs[id];
      const was = jobs[jobId] || { jobId };
      // An ended save stays ended: a progress message still in flight when
      // it was cancelled must not bring it back to life.
      if (ENDED.has(was.phase) && patch.phase && !ENDED.has(patch.phase)) return;
      jobs[jobId] = { ...was, ...patch, jobId, at: now };
      // A save that ends makes room: one waiting its turn may start.
      if (ENDED.has(jobs[jobId].phase) && !ENDED.has(was.phase)) setTimeout(pump, 0);
      const done = ENDED.has(jobs[jobId].phase) ? jobs[jobId].rules : null;
      if (done) jobs[jobId].rules = [];
      await chrome.storage.session.set({ jobs });
      if (done?.length) dropRules(done);
      if (!quiet) broadcast({ type: 'job', ...jobs[jobId] });
    })
    .catch((e) => console.warn('[RedDot] job', e));
  return jobWrite;
}

// Progress the sink broadcasts reaches the docks directly; it is stored here
// only when the phase (or a tenth of progress) changes, and now and then in
// between: a row that looks silent counts as a dead save (beginSave).
export function noteSinkJob(msg) {
  if (msg.phase === 'error' && msg.tooBig) {
    tooBig(msg).catch((e) => console.warn('[RedDot] job', e));
    return;
  }
  const bucket = `${msg.phase}|${Math.floor((msg.pct || 0) * 10)}`;
  const last = lastPhase.get(msg.jobId);
  if (last?.bucket === bucket && Date.now() - last.at < BEAT_MS) return;
  lastPhase.set(msg.jobId, { bucket, at: Date.now() });
  const { type, ...rest } = msg;
  setJob(msg.jobId, rest, { quiet: true });
  if ((msg.phase === 'error' || msg.phase === 'cancelled') && msg.sessionId) tellHolder(msg.sessionId, { op: 'save-ended' });
}

function tellHolder(sessionId, msg) {
  try {
    attached.get(sessionId)?.port.postMessage(msg);
  } catch {
    /* gone */
  }
}

const jobsNow = () => sessionValue('jobs', {});

export async function listJobs() {
  await checkDownloads();
  await jobWrite;
  return Object.values(await sessionValue('jobs', {}));
}

// ---------------------------------------------------------------- starting

// auto: the recorder's own save when the bar fills. It is skipped when a
// direct copy of the same video (same tab, same length) is already running
// or done: that is the duplicate the user would otherwise cancel by hand.
// One running save per recording (and per part): asking again returns the
// running one instead of building it again from the start next to it (two
// builds of the same recording halved each other's speed and looked like a
// stall, then a restart). Finishing is a different ask from saving so far.
const starting = new Map(); // what is asked -> its promise, until it has a row

export function startSave(sessionId, opts = {}) {
  const what = saveKey(sessionId, opts);
  if (!starting.has(what)) starting.set(what, beginSave(sessionId, { ...opts, what }).finally(() => starting.delete(what)));
  return starting.get(what);
}

const saveKey = (sessionId, { finish = false, range = null }) => JSON.stringify([sessionId, !!finish && !range, range]);

async function beginSave(sessionId, { what, finish = false, auto = false, range = null, group = null } = {}) {
  await settle(sessionId, 5000);
  await store.flushBytes(sessionId).catch(() => {});
  const jobId = crypto.randomUUID();
  const s = await store.getSession(sessionId);
  if (auto) {
    const len = s?.key?.duration;
    const copy = Object.values(await jobsNow()).find(
      (j) => j.direct && j.tabId === s?.tabId && j.phase !== 'error' && j.phase !== 'cancelled' && len && j.duration && Math.abs(j.duration - len) <= SAME_LENGTH,
    );
    if (copy) {
      await setJob(jobId, { sessionId, phase: 'skipped', copyJob: copy.jobId });
      tellHolder(sessionId, { op: 'save-ended' });
      return jobId;
    }
  }
  // A save silent for 2 minutes counts as dead (one waiting its turn is not).
  const running = Object.values(await jobsNow()).find((j) => j.what === what && !ENDED.has(j.phase) && (j.phase === 'waiting' || Date.now() - (j.at || 0) < 120000));
  if (running) return running.jobId;
  const est = estimate(s?.bytes, shareOf(s, range));
  // Too big for one file in a private window: saved in parts instead.
  if (isPrivate() && !group && splittable(s) && partsFor(est, oneFileMax()) > 1) {
    const first = await splitSave(s, { finish, range, est });
    if (first) return first;
  }
  const row = {
    sessionId,
    what,
    phase: 'start',
    pct: 0,
    kind: range ? 'part' : 'recording',
    range: range || null,
    started: Date.now(),
    ...rowOf(s),
    again: { finish: !!finish, range: range || null, group },
    mem: true,
    est,
    group,
  };
  if (group) row.name = `${row.name || 'Recording'}${partSuffix(null, group)}`;
  await admit(jobId, row, { to: 'sink', op: 'save', jobId, sessionId, finish: range ? false : finish, range: range || null, group });
  return jobId;
}

// ---------------------------------------------------------------- private windows

// In a private window every file being built is held in memory, all of them
// within one allowance (kit/room.js): a save starts when its file fits beside
// those being built, else it waits its turn. tests: jobsTest() sets these.
const test = { private: null, room: null, oneFileMax: null, failNext: '', roomLeft: null, dropPipe: false, heavyMax: null, small: null };
export const jobsTest = (patch = {}) => Object.assign(test, patch);
const isPrivate = () => test.private ?? !!chrome.extension?.inIncognitoContext;
const roomNow = () => test.room ?? ROOM;
const oneFileMax = () => test.oneFileMax ?? ONE_FILE_MAX;
// Big saves at a time, in any window: one on a phone, two on a computer.
const heavyMax = () => test.heavyMax ?? (caps.mobile ? HEAVY_PHONE : HEAVY_PC);
const planNow = (rows) => plan(rows, { room: roomNow(), memory: isPrivate(), heavyMax: heavyMax(), small: test.small ?? SMALL });

// Admission and the queue go one at a time, so two saves asked for together
// can't both see room for one.
let queueTurn = Promise.resolve();
const inTurn = (fn) => {
  const run = queueTurn.then(fn);
  queueTurn = run.catch((e) => console.warn('[RedDot] queue', e));
  return run;
};

// Starts a save in the sink now, or lists it as waiting its turn. The
// planner decides (kit/room.js), the new one counted as the last in the
// queue: big saves take turns in any window (a phone's browser froze with
// several at once), and a private window also keeps every file within its
// memory, freeing kept files for the new one when it must.
function admit(jobId, row, msg) {
  return inTurn(() => schedule({ jobId, row, msg }));
}

// Starts what now fits, oldest first; a failed save's kept file gives up its
// memory when a waiting one needs it.
export const pump = () => inTurn(() => schedule());

async function schedule(add = null) {
  await jobWrite;
  const rows = Object.values(await jobsNow()).filter((r) => r.jobId !== add?.jobId);
  const at = Date.now();
  if (add) rows.push({ ...add.row, jobId: add.jobId, phase: 'waiting', queuedAt: at });
  if (!rows.some((j) => j.phase === 'waiting')) return;
  const { start, release, ahead } = planNow(rows);
  for (const id of release) {
    const j = rows.find((r) => r.jobId === id);
    if (j) await unkeep(j);
  }
  for (const id of start) {
    if (id === add?.jobId) {
      await ensureSink();
      await setJob(id, add.row);
      broadcast({ ...add.msg, private: isPrivate() });
      continue;
    }
    const now = (await jobsNow())[id];
    if (now?.phase !== 'waiting' || !now.queued) continue;
    await ensureSink();
    await setJob(id, { phase: 'start', pct: 0, queued: null });
    broadcast({ ...now.queued, private: isPrivate() });
  }
  const why = isPrivate() ? 'private' : 'busy';
  if (add && !start.includes(add.jobId)) await setJob(add.jobId, { ...add.row, phase: 'waiting', queuedAt: at, queued: add.msg, ahead: ahead[add.jobId] ?? 0, waitWhy: why });
  // The others still waiting: how many go before them now.
  for (const [id, n] of Object.entries(ahead)) {
    if (id === add?.jobId) continue;
    const j = rows.find((r) => r.jobId === id);
    if (j && (j.ahead !== n || j.waitWhy !== why)) await setJob(id, { ahead: n, waitWhy: why });
  }
}
// A worker woken again picks up saves that were left waiting.
setTimeout(() => pump(), 1000);

// A kept file let go: its row keeps Try again, which then builds it anew.
async function unkeep(j) {
  if (j.heldJob?.url) broadcast({ to: 'sink', op: 'revoke', url: j.heldJob.url });
  await setJob(j.jobId, { held: false, heldJob: null, message: j.why || j.message || '' });
}

// Free up space (extras.js): every file kept for Try again goes. Returns the
// bytes they held.
export function letKeptGo() {
  return inTurn(async () => {
    await jobWrite;
    let bytes = 0;
    for (const j of Object.values(await jobsNow())) {
      if (!j.held) continue;
      bytes += j.heldBytes || 0;
      await unkeep(j);
    }
    return bytes;
  });
}

// What share of a recording a save takes: all of it, or Trim's part.
function shareOf(s, range) {
  if (!s || !range) return 1;
  try {
    const t = new Timeline(s);
    const len = (spans) => spans.reduce((n, x) => n + Math.max(0, x.end - x.start), 0);
    const all = len(t.spans());
    return all > 0 ? len(t.spans(range)) / all : 1;
  } catch {
    return 1;
  }
}

// A video recording can be cut into parts; a sound file or a call is not.
const splittable = (s) => !!s && !s.output && (s.method || 'rec') !== 'call' && ['rec', 'catch'].includes(s.method || 'rec');

// A save in parts, cut on key frames (kit/room.js): each part is a save of
// its own (Trim's machinery), named "(part 1 of 2)", waiting its turn. When
// the save was to finish the recording, the last part to be saved does.
// Returns the first part's job, or null when there is no key frame to cut on.
async function splitSave(s, { finish = false, range = null, est = null }) {
  const n = partsFor(est, oneFileMax());
  const ranges = partRanges(cutTimes(new Timeline(s).spans(range), n), range);
  if (ranges.length < 2) return null;
  const id = crypto.randomUUID();
  let first = null;
  for (let i = 0; i < ranges.length; i++) {
    const group = { id, n: i + 1, of: ranges.length, finish: !!finish && !range };
    const jobId = await beginSave(s.id, { what: saveKey(s.id, { range: ranges[i] }), range: ranges[i], group });
    first ??= jobId;
  }
  return first;
}

// The sink found its built file broken: the window's memory ran out. In a
// private window a whole recording is then saved in parts instead; a part,
// or anything else, fails with the reason.
async function tooBig(msg) {
  const job = (await jobsNow())[msg.jobId];
  if (!job || ENDED.has(job.phase)) return;
  const s = job.sessionId && !job.direct ? await store.getSession(job.sessionId) : null;
  if (isPrivate() && !job.group && splittable(s)) {
    // Its row goes first: a part must not wait for the build it replaces.
    await removeJob(job.jobId);
    const est = Math.max(msg.bytes || 0, job.est || 0, oneFileMax() + 1);
    const first = await splitSave(s, { finish: !!job.again?.finish, range: job.range || null, est });
    if (first) return;
  }
  await setJob(msg.jobId, { ...job, phase: 'error', message: msg.message || 'The browser ran out of memory for this file' });
  if (job.sessionId) tellHolder(job.sessionId, { op: 'save-ended' });
}

// A row taken out whatever its phase: a save replaced by its parts, or a
// failed one tried again from its kept file.
function removeJob(jobId) {
  jobWrite = jobWrite
    .then(async () => {
      const jobs = await sessionValue('jobs', {});
      if (!jobs[jobId]) return;
      delete jobs[jobId];
      await chrome.storage.session.set({ jobs });
      broadcast({ type: 'job-gone', jobId });
      setTimeout(pump, 0); // what it held is free
    })
    .catch((e) => console.warn('[RedDot] job', e));
  return jobWrite;
}

// What its row in the Processing list shows (kit/processing.js): the save is
// listed by itself, so it can't look these up on a card that may be gone.
const rowOf = (s) => ({ name: s?.name || s?.title || '', site: s?.key?.host || '', thumb: s?.thumb || '', from: s?.tabId ?? null });

// A failed save asked for again: the same recording and part, or the same
// copy from the same page. The failed row goes.
export async function retryJob(jobId) {
  const job = (await jobsNow())[jobId];
  if (!job?.again || !ENDED.has(job.phase)) return { error: 'That save can’t be started again.' };
  // Its built file is still kept and whole: only the writing is done again.
  if (job.held && job.heldJob?.url) {
    const res = await chrome.runtime.sendMessage({ to: 'sink', op: 'whole', url: job.heldJob.url }).catch(() => null);
    if (res?.whole) {
      const next = crypto.randomUUID();
      const { jobId: _id, phase: _p, message: _m, why: _w, held: _h, heldBytes: _b, heldJob, at: _at, downloadId: _d, ...rest } = job;
      await setJob(next, { ...rest, phase: 'writing', pct: 1, wpct: 0, started: Date.now() });
      await removeJob(jobId);
      await download({ ...heldJob, jobId: next });
      return { jobId: next };
    }
  }
  let next;
  if (job.direct) next = await startFastpath(job.again.candidate, { ...job.again, thumb: job.thumb });
  else {
    if (!(await store.getSession(job.sessionId))) return { error: 'That recording is gone.' };
    next = await startSave(job.sessionId, { ...job.again, what: undefined });
  }
  await dropJob(jobId);
  return { jobId: next };
}

// Dismissed (or tried again): the row of a save that has ended goes.
export async function dropJob(jobId) {
  jobWrite = jobWrite
    .then(async () => {
      const jobs = await sessionValue('jobs', {});
      if (!jobs[jobId] || !ENDED.has(jobs[jobId].phase)) return;
      if (jobs[jobId].heldJob?.url) broadcast({ to: 'sink', op: 'revoke', url: jobs[jobId].heldJob.url });
      delete jobs[jobId];
      await chrome.storage.session.set({ jobs });
      broadcast({ type: 'job-gone', jobId });
    })
    .catch((e) => console.warn('[RedDot] job', e));
  await jobWrite;
  return { ok: true };
}

// One running copy per stream: asking again returns the running one instead
// of starting over from 0.
// referrer: the address of the page (frame) playing it, sent as Referer on
// the copy's requests, because many video hosts refuse a download that does
// not come from their own page.
// sound: the video is known to have sound, so a copy without any is refused
// instead of saved.
// file: the file's name as the dock shows it (Settings > File name).
// tags: what the page's player says (artist, album, cover); output: 'mp3'
// or 'audio' for a sound copy (the card's Output), null for the setting.
export async function startFastpath(candidate, { title, file = '', tabId = null, duration = null, referrer = '', sound = false, thumb = '', tags = null, output = null, page = '' } = {}) {
  // Where it was started, asked now: by the time the file is written the tab
  // may show another page. A retry brings the page of the first try.
  if (!page) page = savedFrom(tabId == null ? '' : (await chrome.tabs.get(tabId).catch(() => null))?.url, referrer) || '';
  const running = Object.values(await jobsNow()).find((j) => j.candKey === candidate.key && !ENDED.has(j.phase));
  if (running) return running.jobId;
  const jobId = crypto.randomUUID();
  const site = hostOf(referrer || candidate.url);
  const base = { sessionId: null, direct: true, kind: 'direct', title, tabId, duration: duration ?? candidate.duration ?? null, candKey: candidate.key, label: candidate.label || '', site, file, name: title || '', thumb, from: tabId, page };
  const again = { candidate, title, file, tabId, duration, referrer, sound, thumb, tags, output, page };
  await setJob(jobId, { ...base, phase: 'downloading', pct: 0, started: Date.now(), again });
  // RedDot fetches a plain file itself. A browser download can't name the page
  // it comes from, and what it gets then is the site's error page, saved as a
  // tiny .htm. (Asking "would the browser get it?" first is no use: while the
  // dock reads other clips of that site, the question itself names the page.)
  const single = candidate.kind === 'file' && !candidate.audioUrl;
  const how = single ? await howToFetch(candidate.url, referrer) : { way: 'named', url: candidate.url, urls: [candidate.url, candidate.audioUrl].filter(Boolean) };
  if ((await jobsNow())[jobId]?.phase === 'cancelled') return jobId;
  if (how.way === 'none') {
    await setJob(jobId, { phase: 'error', message: how.why });
    return jobId;
  }
  const set = await getSettings();
  // Only a very big file that needs no page named goes to the browser's
  // downloads, which can resume one; its size is checked at the end.
  const toFolder = !!set.save.folder && !set.save.ask;
  if (single && !toFolder && how.way === 'plain' && how.size > HUGE) {
    const ext = copyExt({ ...candidate, kind: 'file' });
    const filename = outputName(file || legacyBase(set.save, title, site), { ext, folder: set.save.phFolder || 'RedDot' });
    await download({ jobId, sessionId: null, direct: true, title, url: candidate.url, filename, ext, site, external: true, referrer, size: how.size });
    return jobId;
  }
  const rule = how.way === 'named' ? await sendReferrer(how.urls, referrer).catch(() => null) : null;
  // Fetched by the extension, the copy is held in memory until written: in a
  // private window it waits its turn like a built file (kit/room.js).
  const est = copyEstimate({ size: how.size, bandwidth: candidate.bandwidth, duration: base.duration });
  await admit(jobId, { ...base, rules: rule == null ? [] : [rule], phase: 'start', pct: 0, mem: true, est }, { to: 'sink', op: 'fastpath', jobId, kind: candidate.kind, url: how.url, from: candidate.url, audioUrl: candidate.audioUrl || null, duration: base.duration, sound: !!(sound || candidate.sound), only: candidate.loose === 'sound' || candidate.video === false ? 'sound' : null, title, file, ext: candidate.audioUrl ? 'mp4' : copyExt(candidate), site, name: title || '', referrer, thumb, tags: tags ? { ...tags, link: referrer || '' } : { link: referrer || '' }, output });
  return jobId;
}

// Images (sink/images.js): one save, and one row, for every image picked.
// items: what content/images.js made of each (the addresses to try, or its
// bytes). multi: a page's pick, saved into a folder of its own.
export async function startImages({ items = [], multi = false, page = '', pageTitle = '', tabId = null }) {
  if (!items.length) return { error: 'No images to save' };
  const jobId = crypto.randomUUID();
  const site = hostOf(page);
  const n = items.length;
  const name = n === 1 ? items[0].name || `Image from ${site || 'this page'}` : `${n} images`;
  // The page's address as Referer: image hosts turn away a request from nowhere.
  const urls = [...new Set(items.flatMap((x) => x.tries || []).filter((u) => /^https?:/.test(u)))];
  const rule = urls.length ? await sendReferrer(urls, page).catch(() => null) : null;
  await setJob(jobId, { sessionId: null, direct: true, kind: 'images', title: name, name, site, tabId, referrer: page, count: n, phase: 'downloading', pct: 0, started: Date.now(), rules: rule == null ? [] : [rule] });
  await ensureSink();
  broadcast({ to: 'sink', op: 'images', jobId, items, multi, page, pageTitle, site });
  return { jobId };
}

// The sink saved them (or some): the row says where.
export async function imagesDone({ jobId, path = '', bytes = 0, saved = 0, failed = 0, error = '' }) {
  const job = (await jobsNow())[jobId];
  if (!job || job.phase === 'cancelled') return;
  if (!saved) {
    await setJob(jobId, { phase: 'error', message: error || 'None of the images could be saved.' });
    return;
  }
  await remember({ ...job, jobId, folder: false }, null, path, bytes);
  await setJob(jobId, { phase: 'saved', path, bytes, pct: 1, saved, failed, message: failed ? `${failed} could not be saved` : '' });
}

// A file that goes with a saved one (a sound's cover), written by the
// browser without a row of its own; a failure only leaves it out.
export async function sideFile({ url, filename, saveAs = false }) {
  if (!caps.downloads) {
    await ensureSink();
    await chrome.runtime.sendMessage({ to: 'sink', op: 'anchor', url, filename }).catch(() => null);
    return;
  }
  await chrome.downloads.download({ url, filename, conflictAction: 'uniquify', saveAs: !!saveAs && !caps.mobile }).catch(() => {});
}

// The browser's download of a plain file was refused (often a hotlink or
// cookie check its download does not pass): fetch it through the extension
// instead, which presents the page's address and the user's cookies, then
// hand the result to the browser to write.
async function fetchInstead(job) {
  const rule = await sendReferrer(job.url, job.referrer).catch(() => null);
  await ensureSink();
  await setJob(job.jobId, { phase: 'downloading', pct: 0, downloadId: null, fellBack: true, rules: rule == null ? [] : [rule] });
  broadcast({ to: 'sink', op: 'fastpath', jobId: job.jobId, kind: 'file', url: job.url, title: job.title, file: job.file || '', ext: job.ext || 'mp4', site: job.site || '' });
}

const hostOf = (url) => {
  try {
    return new URL(url).hostname.replace(/^www\./, '');
  } catch {
    return '';
  }
};

// The sink wrote the file into the folder picked in Settings itself.
export async function savedDirect(msg) {
  const known = (await sessionValue('jobs', {}))[msg.jobId] || {};
  if (known.phase === 'cancelled') return;
  await afterSaved({ ...msg, direct: !!known.direct, title: known.title || '', folder: true }, msg.path, msg.bytes || 0);
}

// Cancel a save wherever it is: building or copying in the sink, or being
// written by the browser.
export async function cancelJob(jobId) {
  const job = (await jobsNow())[jobId];
  if (!job || ENDED.has(job.phase)) return { ok: false };
  if (job.downloadId != null) await chrome.downloads.cancel(job.downloadId).catch(() => {});
  broadcast({ to: 'sink', op: 'cancel', jobId });
  await setJob(jobId, { phase: 'cancelled' });
  if (job.sessionId) tellHolder(job.sessionId, { op: 'save-ended' });
  return { ok: true };
}

// ---------------------------------------------------------------- downloads

// The sink's finished blob (or a direct file URL) goes to chrome.downloads.
// The pending download is written down BEFORE anything else happens, and its
// state is checked right away: a blob download can complete before
// download() even resolves, and its "complete" event would then be missed.
export async function handOff(msg) {
  const known = (await sessionValue('jobs', {}))[msg.jobId] || {};
  if (known.phase === 'cancelled') {
    broadcast({ to: 'sink', op: 'revoke', url: msg.url });
    return;
  }
  await setJob(msg.jobId, { phase: 'writing', pct: 1, fellBackFolder: !!msg.fellBackFolder });
  await download({ ...msg, direct: !!known.direct, title: known.title || '' });
}

async function download(job) {
  if (!caps.downloads) return downloadByLink(job);
  let id;
  const set = await getSettings();
  // Ask where to save each file (Settings): the browser's Save as dialog.
  const saveAs = !!set.save.ask && !caps.mobile;
  try {
    id = await chrome.downloads.download({ url: job.url, filename: job.filename, conflictAction: 'uniquify', saveAs });
  } catch (e) {
    if (!job.external) broadcast({ to: 'sink', op: 'revoke', url: job.url });
    await setJob(job.jobId, { phase: 'error', message: String(e?.message || e) });
    return;
  }
  await chrome.storage.session.set({ [DL(id)]: job });
  // The name asked for (the browser may still add " (1)" on a clash).
  await setJob(job.jobId, { downloadId: id, filename: job.filename }, { quiet: true });
  await settleDownload(id);
}

const claimed = new Set();
const HUGE = 1024 ** 3;
const PAGE_TYPE = /^(text\/html|text\/xml|application\/(json|xml|xhtml\+xml))/i;

async function settleDownload(id) {
  const job = await sessionValue(DL(id));
  if (!job || claimed.has(id)) return;
  const [found] = await chrome.downloads.search({ id }).catch(() => []);
  if (!found) return;
  if (found.state === 'in_progress') {
    // Progress of the browser writing it: a direct file's download is the
    // copy itself (pct); a built file's is the writing step (wpct).
    if (found.totalBytes > 0) {
      const share = found.bytesReceived / found.totalBytes;
      await setJob(job.jobId, job.external ? { pct: share } : { wpct: share }, { quiet: true });
    }
    return;
  }
  claimed.add(id);
  await chrome.storage.session.remove(DL(id));
  let item = found;
  if (test.failNext && item.state === 'complete' && !job.external) {
    // tests: the writing fails as a full disk would (jobsTest).
    item = { ...item, state: 'interrupted', error: test.failNext };
    test.failNext = '';
    await chrome.downloads.removeFile(id).catch(() => {});
  }
  // A built file is let go once written or cancelled; one whose writing
  // failed is kept a while if it is whole, so Try again only writes it.
  if (!job.external && (item.state === 'complete' || item.error === 'USER_CANCELED')) broadcast({ to: 'sink', op: 'revoke', url: job.url });
  if (item.state === 'complete' && job.external && (PAGE_TYPE.test(item.mime || '') || (job.size && item.fileSize !== job.size))) {
    // Not the file that was looked at: an error page is no copy.
    await chrome.downloads.removeFile(id).catch(() => {});
    await chrome.downloads.erase({ id }).catch(() => {});
    await fetchInstead(job);
  } else if (item.state === 'complete') await afterSaved({ ...job, downloadId: id }, item.filename || '', item.fileSize || item.totalBytes || 0);
  else if (item.error === 'USER_CANCELED') {
    // Cancelled in the browser's own download UI: not a failure, and a
    // recording's data is untouched.
    await setJob(job.jobId, { phase: 'cancelled', by: 'browser' });
    if (job.sessionId) tellHolder(job.sessionId, { op: 'save-ended' });
  } else if (job.external && !job.fellBack) {
    await fetchInstead(job);
  } else {
    const why = `Download failed (${job.fellBack ? 'the site refused the copy both ways' : item.error || 'interrupted'})`;
    const kept = job.external ? null : await chrome.runtime.sendMessage({ to: 'sink', op: 'hold', url: job.url }).catch(() => null);
    if (kept?.held) {
      const { jobId: _id, ...heldJob } = job;
      await setJob(job.jobId, { phase: 'error', why, message: `${why} · the built file is kept for 30 min: Try again only writes it`, held: true, heldBytes: kept.bytes || job.bytes || 0, heldJob });
    } else await setJob(job.jobId, { phase: 'error', message: why });
    if (job.sessionId) tellHolder(job.sessionId, { op: 'save-ended' });
  }
}

export async function checkDownloads() {
  const all = await chrome.storage.session.get(null);
  await Promise.all(
    Object.keys(all)
      .filter((k) => k.startsWith('dl:'))
      .map((k) => settleDownload(Number(k.slice(3)))),
  );
}

// No download manager (some phone builds): a direct file is fetched by the
// extension, and a finished file is saved by clicking a download link in the
// sink's tab. The browser says nothing back, so the save counts as done once
// the click is made; the browser's own download list shows the rest.
async function downloadByLink(job) {
  if (job.external) {
    if (!job.fellBack) return fetchInstead(job);
    await setJob(job.jobId, { phase: 'error', message: 'This browser has no download manager, and the site refused the copy.' });
    return;
  }
  await ensureSink();
  const res = await chrome.runtime.sendMessage({ to: 'sink', op: 'anchor', url: job.url, filename: job.filename }).catch(() => null);
  if (!res?.ok) {
    await setJob(job.jobId, { phase: 'error', message: `Saving failed (${res?.error || 'no page to save from'})` });
    if (job.sessionId) tellHolder(job.sessionId, { op: 'save-ended' });
    return;
  }
  await setJob(job.jobId, { filename: job.filename }, { quiet: true });
  await afterSaved(job, job.filename.split('/').pop(), job.bytes || 0);
}

chrome.downloads?.onChanged?.addListener((delta) => {
  if (delta.state || delta.error) settleDownload(delta.id);
});

// ---------------------------------------------------------------- after a save

async function afterSaved(job, path, bytes) {
  let session = null;
  if (job.sessionId) {
    const s = await store.getSession(job.sessionId);
    session = s;
    if (s) {
      const sum = new Timeline(s).summary(s.key?.duration ?? null);
      const everything = job.recorded >= sum.recorded - 0.5;
      const holder = attached.get(job.sessionId);
      const tell = (msg) => {
        try {
          holder?.port.postMessage(msg);
        } catch {
          /* gone */
        }
      };
      const finished = async () => {
        tell({ op: 'finished', path });
        attached.delete(job.sessionId);
        // Finished with rough stretches: kept (not deleted) so they can be
        // re-passed later, which is optional. It goes once a re-pass saves it
        // clean, when it is kept as it is, or after the unfinished period.
        if (sum.rough?.length) await store.patchSession(job.sessionId, { state: 'finished', finishedAt: Date.now(), savedRecorded: job.recorded, savedPath: path });
        else await store.deleteSession(job.sessionId);
      };
      if (job.part) {
        // Trim's Save part: the recording itself goes on as it was. A save
        // made in parts that was to finish it does so with its last part.
        tell({ op: 'save-ended' });
        if (job.group?.finish && (await lastPart(s, job.group))) await finished();
      } else if (job.finish || (s.state === 'stopped' && everything)) {
        await finished();
      } else {
        await store.patchSession(job.sessionId, { savedRecorded: job.recorded });
        tell({ op: 'saved', recorded: job.recorded, path });
      }
      broadcast({ type: 'sessions-changed' });
    }
  }
  await remember(job, session, path, bytes);
  await setJob(job.jobId, { phase: 'saved', path, bytes, partial: !!job.partial, pct: 1 });
}

// Which parts of a save in parts are saved, kept on the recording (the job
// rows of early parts may be gone by the time the last one is): true when
// this one was the last.
async function lastPart(s, group) {
  const had = s.partsSaved?.[group.id] || [];
  const now = [...new Set([...had, group.n])];
  await store.patchSession(s.id, { partsSaved: { ...(s.partsSaved || {}), [group.id]: now } });
  return now.length >= group.of;
}

// History for the extension's hub page: one entry per saved file (unless
// Settings, Storage & history turns it off).
async function remember(job, s, path, bytes) {
  const set = await getSettings();
  if (!set.store.history) return;
  const { history = [] } = await chrome.storage.local.get('history');
  // The sink's answer names the file, not the page: that is on the job's row.
  const row = (await jobsNow())[job.jobId] || {};
  history.unshift({
    id: job.jobId,
    at: Date.now(),
    title: s?.title || job.title || '',
    name: s?.name || '',
    path,
    bytes,
    recorded: job.recorded ?? null,
    duration: s?.key?.duration ?? null,
    partial: !!job.partial,
    part: !!job.part,
    direct: !!job.direct,
    folder: !!job.folder,
    downloadId: job.downloadId ?? null,
    sessionId: s && !job.part && s.state !== 'recording' ? s.id : null,
    link: s?.link || s?.key?.url || row.page || job.referrer || row.referrer || null,
    host: s?.key?.host || job.site || row.site || null,
    thumb: s?.thumb || null,
  });
  await chrome.storage.local.set({ history: history.slice(0, HISTORY_MAX) });
}
