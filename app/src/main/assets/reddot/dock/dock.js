// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The dock: the one control surface. It lives in an extension iframe in the
// tab's top frame, talks to the page agents with tabs.sendMessage and to the
// service worker with runtime messages, and never holds recording data.
//
// A floating window (dock/window.js keeps its place and size) or its pill.
// One card per playback on the page, one open at a time; the open card holds
// the controls (#body), including that video's direct copies, Trim, the
// optional re-pass and every save of it. Previews caught in hover mode get a
// section of their own. The page is re-read every second. Cards, rows and
// buttons are keyed and updated in place, never rebuilt wholesale, so a
// click cannot land on a button that was replaced between press and release.

import { applyTokens, tokens } from '../kit/tokens.js';
import { applyTheme, watchSystem } from '../kit/theme.js';
import { getSettings, onSettings, setSetting, withDefaults } from '../kit/settings.js';
import { clock, sameVideo, streamKey, titleFromUrl, copyExt, partSuffix, fileBase, siteOf, outputName, soundBase, SOUND_EXT } from '../kit/names.js';
import { classify, listed, meaningful } from '../kit/shapes.js';
import { shortUrl } from '../kit/links.js';
import { platform } from '../kit/platform.js';
import { coarse, coarsePoints } from '../kit/ranges.js';
import { copyKey, requestKind } from '../kit/media-id.js';
import { assignStreams, leftOver } from '../kit/match.js';
import { processing, running, paintRows, watchStill, ENDED, waitingText } from '../kit/processing.js';
import { recLine, recPill, recNotes, codecName, freedLine } from '../kit/rec-status.js';
import { createLoose } from './loose.js';
import { createImages } from './images.js';
import { createCall } from './call.js';
import { createWindow } from './window.js';

const tabId = Number(new URL(location.href).searchParams.get('tab'));
// Opened by itself because a call began: as the pill, and gone again with the
// call if nobody touched it.
let byItself = new URL(location.href).searchParams.has('pill');
const SCAN_MS = 1000;
const FRAME_STALE_MS = 2500;
const STATUS_STALE_MS = 3000;
const JOB_SHOW_MS = 60000;
const SHOT_GAP_MS = 1500;
const FORGET_NAME_MS = 4000; // a playback gone this long takes its typed name with it
const GRAB_WAIT_MS = 1500; // a grab waits this long for a direct copy before it records
const TRIMS_KEY = 'trims';
// Every catch starts at 1x: Max is never carried over from the last one.
// Older versions kept it under 'catchMax'; that key is dropped on load.
const OLD_MAX_KEY = 'catchMax';
const HOW_KEY = 'recordHow'; // 'rec': film it, even where it could be caught
const FOLD_KEY = 'procFold'; // the Processing strip, folded to one line
const CTL_KEY = 'seekControls'; // the card's Controls row, left open

const $ = (id) => document.getElementById(id);
const el = (tag, props = {}, ...kids) => {
  const n = Object.assign(document.createElement(tag), props);
  n.append(...kids.filter((k) => k != null));
  return n;
};
const setText = (node, text) => {
  if (node.textContent !== text) node.textContent = text;
};
const show = (node, on) => {
  if (node.hidden === !on) return;
  node.hidden = !on;
};
const svg = (html) => {
  const t = document.createElement('template');
  t.innerHTML = html.trim();
  return t.content.firstChild;
};
const RESUME = '<svg viewBox="0 0 12 12" fill="none" stroke="currentColor" stroke-width="1.5"><path d="M10 6a4 4 0 1 1-1.2-2.85"/><path d="M9.6 1.4v2.4H7.2"/></svg>';

const S = {
  fresh: new Map(), // card key -> the unfinished recording Start over was pressed for: Record begins anew
  ctlOpen: false, // the card's Controls row
  paceOpen: false, // Pace's (i) note
  seekHold: null, // { key, t, at, until }: a seek asked for, until the video gets there
  autoSaid: new Set(), // sessions told that Auto stopped
  frames: new Map(), // frameId -> { videos, waiting, manifests, shape, frameUrl, at }
  status: new Map(), // sessionId -> { ...status, frameId, at }
  tabSound: new Map(), // card key -> sessionId of the tab's sound recorded for it (background/tab-sound.js)
  soundWait: null, // the card whose tab-sound recording waits for a click on the icon
  open: null, // key of the open card
  openByUser: false,
  errors: new Map(), // `${frameId}:${videoId}` -> { message, sig }
  sessions: [],
  cands: [],
  candSig: '',
  candAt: 0,
  jobs: new Map(), // jobId -> job (+ seenAt), of every tab
  jobCard: new Map(), // jobId -> card key or `u:${sessionId}` (an Unfinished row)
  sessCard: new Map(), // sessionId -> card key it was last shown on
  moved: new Map(), // jobId -> { pct, at }: when its progress last changed
  snooze: new Map(), // jobId -> time until which "stuck" is not shown
  confirmDiscard: null,
  discarding: new Set(),
  keep: { held: false, needClick: false },
  thumbs: new Map(), // `${frameId}:${videoId}` -> { sig, url, pending }
  shotAt: 0,
  tabTitles: new Map(),
  model: null,
  typed: new Map(), // name key -> the name typed for that playback (this page only)
  kept: new Map(), // the video's link or source -> its typed name (storage.local, survives a reload)
  typedOwner: new Map(), // card key -> name keys typed on it
  seen: new Map(), // card key -> last time it was on the page
  renamed: new Map(), // sessionId -> the name last sent to it
  firsts: new Map(), // card key and source -> when the dock first saw it
  settings: withDefaults(null),
  hover: false,
  caught: new Map(), // card key -> { at, name }
  lit: new Map(), // card key -> until (Infinity while the pointer is on its video)
  grab: null, // { key, at }: a grab waiting for its card
  trims: new Map(), // sessionId -> { on, s, e, parts: [] }
  update: null,
  commands: {},
};

// ------------------------------------------------------------ names
//
// One name per video, shown in its card's header and used for both the
// recording and the direct copy. Typed wins; otherwise the best detected
// name, which keeps following detection: a site's own caption, a heading or
// label near the player, a direct copy's file name when the only other
// choice is the page's title, then the page's title. Names never repeat on
// the page: a handle, the length or a number is added to tell them apart.
//
// A typed name stays through saves and downloads (#10). It is kept under the
// playback AND its recording, so a save that ends the recording leaves it on
// the playback; it goes only when the playback leaves the page. It is also
// stored under the video's own link (or source), so a reload, which brings
// the same video back, keeps it.

const TYPED_KEY = 'typedNames';
const TYPED_MAX = 300;

function linkNameKey(c) {
  const v = c.v;
  const where = v && (v.link || (v.src && streamKey(v.src)));
  return where ? `l:${where}` : null;
}

async function loadTyped() {
  try {
    const got = (await chrome.storage.local.get(TYPED_KEY))[TYPED_KEY] || {};
    for (const [k, x] of Object.entries(got)) if (k.startsWith('l:') && x?.name) S.kept.set(k, x.name);
  } catch {
    /* none yet */
  }
}

let typedSave = null;
function saveTyped() {
  clearTimeout(typedSave);
  typedSave = setTimeout(writeTyped, 150);
}
async function writeTyped() {
  typedSave = null;
  const got = (await chrome.storage.local.get(TYPED_KEY).catch(() => ({})))[TYPED_KEY] || {};
  const out = {};
  for (const [k, x] of Object.entries(got)) if (k.startsWith('l:') && S.kept.has(k)) out[k] = x;
  for (const [k, name] of S.kept) out[k] = { name, at: out[k]?.name === name ? out[k].at : Date.now() };
  const keep = Object.entries(out).sort((a, b) => b[1].at - a[1].at).slice(0, TYPED_MAX);
  await chrome.storage.local.set({ [TYPED_KEY]: Object.fromEntries(keep) }).catch(() => {});
}
// The page going away takes the dock with it: write what is pending first.
addEventListener('pagehide', () => {
  if (typedSave) writeTyped();
});

function videoNameKey(c) {
  const v = c.v;
  if (!v) return null;
  return `v:${c.key}|${v.link || (v.src && streamKey(v.src)) || ''}`;
}
const sessionNameKey = (c) => (c.sessionId ? `s:${c.sessionId}` : null);

function typedFor(c) {
  const sk = sessionNameKey(c);
  if (sk && S.typed.has(sk)) return S.typed.get(sk);
  const s = c.sessionId ? sessionById(c.sessionId) : null;
  if (s?.typed && s.name) return s.name;
  const vk = videoNameKey(c);
  if (vk && S.typed.has(vk)) return S.typed.get(vk);
  const lk = linkNameKey(c);
  return (lk && S.kept.get(lk)) || '';
}

function forgetGoneNames(list) {
  const now = Date.now();
  for (const c of list) S.seen.set(c.key, now);
  for (const [key, at] of S.seen) {
    if (now - at < FORGET_NAME_MS) continue;
    S.seen.delete(key);
    for (const k of S.typedOwner.get(key) || []) {
      S.typed.delete(k);
      if (S.kept.delete(k)) saveTyped();
    }
    S.typedOwner.delete(key);
    S.caught.delete(key);
  }
}

// What a card is called when nothing on the page names its video. Its file
// gets a name made of parts instead (autoName).
const NO_NAME = /^(Embedded player|Main player|Recording|Video \d+)( · .*)?$/;

// The best detected name, before it is made unique. Says on the card
// (c.unnamed) when there was none to find.
function detectedName(c) {
  const v = c.v;
  const s = c.sessionId ? sessionById(c.sessionId) : null;
  c.unnamed = false;
  if (v) {
    const own = v.from && v.from !== 'page' ? v.name : '';
    if (own) return own;
    for (const x of c.cands || []) {
      const t = x.ok && titleFromUrl(x.url);
      if (t) return t;
    }
    if (v.name) return v.name;
    if (v.who) return v.who;
  }
  const n = c.w?.name || (s && !s.typed ? s.name : '') || c.st?.name || '';
  const made = !!(s?.unnamed || c.st?.unnamed) || NO_NAME.test(n);
  if (n && !(v && made)) return n;
  c.unnamed = true;
  if (!v) return s?.title || 'Recording';
  if (c.frameId !== 0) return 'Embedded player';
  return v.main ? 'Main player' : `Video ${c.index}`;
}

// Detected names, made unique across the page's cards.
function nameCards(list) {
  for (const c of list) c.detected = detectedName(c);
  const groups = new Map();
  for (const c of list) {
    const k = c.detected.toLowerCase();
    if (!groups.has(k)) groups.set(k, []);
    groups.get(k).push(c);
  }
  for (const group of groups.values()) {
    if (group.length < 2) continue;
    const tells = [
      (c) => (c.v?.who && !c.detected.includes(c.v.who) ? c.v.who : ''),
      (c) => (cardLength(c) === 'LIVE' ? '' : cardLength(c)),
      (c) => String(c.index),
    ];
    for (const tell of tells) {
      const names = group.map((c) => (tell(c) ? `${c.detected} · ${tell(c)}` : c.detected));
      if (new Set(names.map((n) => n.toLowerCase())).size === group.length || tell === tells[tells.length - 1]) {
        group.forEach((c, i) => (c.detected = names[i]));
        break;
      }
    }
  }
}

// ---- what its file is called (Settings > File name)

// For what has no time of its own: a found copy, or a video whose page still
// runs an older RedDot's script.
function firstSeen(key) {
  if (!S.firsts.has(key)) S.firsts.set(key, Math.max(Date.now(), 1 + Math.max(0, ...S.firsts.values())));
  return S.firsts.get(key);
}

function nameInfo(c) {
  const v = c.v || c.facts || {};
  const s = c.sessionId ? sessionById(c.sessionId) : null;
  return {
    site: siteOf(S.frames.get(0)?.frameUrl || ''),
    at: s?.seen || v.seen || firstSeen(`${c.key}|${v.src || ''}`),
    duration: v.duration,
    width: v.width,
    height: v.height,
    who: v.who,
    page: S.pageTitle || '',
    artist: v.artist || '',
    album: v.album || '',
  };
}
// A name made of parts, for a video the page says nothing about.
const autoName = (c) => fileBase(S.settings.save.unnamed, nameInfo(c));
// The name box's text until something is typed in it.
const untypedName = (c) => (c.unnamed && (c.v || c.facts) ? autoName(c) : c.detected || '');
const boxName = (c) => typedFor(c) || untypedName(c);
// The file's name, without its ending. size: the Output it is saved with
// (a video saved as Audio only is a sound file, and named like one).
function fileOf(c, size = $('size').value) {
  const typed = typedFor(c);
  // Sound: Artist - Title (Settings, File name, for audio).
  if ((isSound(c) || String(size || '').startsWith('a-')) && (c.v || c.facts)) return soundBase(S.settings.save, { ...nameInfo(c), name: typed || c.detected || '' });
  if (!typed && c.unnamed && (c.v || c.facts)) return autoName(c);
  if (!c.v && !c.facts) {
    const s = c.sessionId ? sessionById(c.sessionId) : null;
    if (s?.file && !typed) return s.file;
  }
  return fileBase(S.settings.save.named, { ...nameInfo(c), name: typed || c.detected });
}
const namesOf = (c, size) => ({ name: boxName(c), file: fileOf(c, size), unnamed: !!c.unnamed });

// ------------------------------------------------------------ messaging

const toFrame = (frameId, msg) => chrome.tabs.sendMessage(tabId, msg, { frameId }).catch(() => {});
const toTab = (msg) => chrome.tabs.sendMessage(tabId, msg).catch(() => {});
const toSw = (msg) => chrome.runtime.sendMessage({ to: 'sw', ...msg });

const videoSig = (v) => (v ? `${v.width}x${v.height}|${v.duration}|${v.srcKind}|${v.ready}` : '');

chrome.runtime.onMessage.addListener((msg, sender) => {
  if (!msg || !msg.type) return;
  const fromTab = sender.tab?.id === tabId;
  switch (msg.type) {
    case 'videos':
      if (!fromTab) return;
      S.frames.set(sender.frameId, { ...msg, at: Date.now() });
      refreshCandidates();
      fetchThumbs(sender.frameId, msg.videos || []);
      break;
    case 'status':
      if (!fromTab || !msg.sessionId) return;
      S.status.set(msg.sessionId, { ...msg, frameId: sender.frameId, at: Date.now() });
      if (msg.state !== 'stopped') S.errors.delete(`${sender.frameId}:${msg.videoId}`);
      break;
    case 'rec-error': {
      if (!fromTab) return;
      const v = (S.frames.get(sender.frameId)?.videos || []).find((x) => x.id === msg.videoId);
      S.errors.set(`${sender.frameId}:${msg.videoId}`, { message: msg.message, code: msg.code || '', sig: videoSig(v) });
      break;
    }
    // A tab's sound, recorded in the sink for one card (Continue anyway).
    case 'sound-status':
      if (msg.tabId !== tabId || !msg.sessionId) return;
      if (msg.state === 'stopped') {
        S.status.delete(msg.sessionId);
        for (const [k, id] of S.tabSound) if (id === msg.sessionId) S.tabSound.delete(k);
      } else {
        S.status.set(msg.sessionId, { ...msg, frameId: 0, at: Date.now() });
        if (msg.cardKey) S.tabSound.set(msg.cardKey, msg.sessionId);
      }
      break;
    case 'tab-sound':
      if (msg.tabId !== tabId) return;
      S.soundWait = msg.waiting ? msg.cardKey || null : null;
      if (msg.error) toast(msg.error);
      break;
    case 'job':
      noteJob(msg);
      break;
    case 'job-gone':
      S.jobs.delete(msg.jobId);
      break;
    case 'sessions-changed':
      if (msg.gone) S.discarding.add(msg.gone);
      refreshSessions();
      break;
    case 'keep':
      if (msg.tabId === tabId) refreshKeep();
      return;
    case 'hover-mode':
      if (msg.tabId !== tabId) return;
      S.hover = !!msg.on;
      break;
    // Settings, Dock, Window position, "Put it back" (the hub).
    case 'dock-reset':
      win?.reset();
      return;
    // Hover mode caught a preview (or Alt+Shift+D grabbed one).
    case 'caught': {
      if (!fromTab) return;
      const key = `v:${sender.frameId}:${msg.videoId}`;
      const fresh = !S.caught.has(key);
      S.caught.set(key, { at: S.caught.get(key)?.at || Date.now(), name: msg.name || '' });
      if (msg.grab) {
        S.grab = { key, at: Date.now() };
        S.open = key;
        S.openByUser = true;
        if (win?.min) win.restore();
        scrollToCard(key);
        toast(`Grabbed · ${msg.name || 'video'}`);
      } else if (fresh && !msg.quiet) {
        toast(`Caught · ${msg.name || 'preview'}${msg.auto ? ' · recording' : ''}`);
      }
      break;
    }
    // The pointer is on a video: its card lights up.
    case 'hover-video': {
      if (!fromTab) return;
      const key = `v:${sender.frameId}:${msg.videoId}`;
      if (msg.on) S.lit.set(key, msg.flash ? Date.now() + 1500 : Infinity);
      else S.lit.delete(key);
      if (msg.flash) scrollToCard(key);
      break;
    }
    // A click inside the sight picked a video.
    case 'picked': {
      if (!fromTab) return;
      const key = `v:${sender.frameId}:${msg.videoId}`;
      if (win?.min) win.restore();
      S.open = key;
      S.openByUser = true;
      S.lit.set(key, Date.now() + 1200);
      render();
      scrollToCard(key);
      const c = S.model?.list.find((x) => x.key === key);
      toast(`Picked · ${c ? cardName(c) : 'video'}`);
      return;
    }
    default:
      return;
  }
  render();
});

function noteJob(job) {
  const was = S.jobs.get(job.jobId);
  if (was && ENDED.has(was.phase) && job.phase && !ENDED.has(job.phase)) return;
  const next = { ...was, ...job, seenAt: Date.now() };
  // Progress inside one phase only moves forward. The sink's live messages
  // reach the dock directly, while the worker stores them a tenth at a time
  // (noteSinkJob), so the polled job list lags: taken as-is, it flipped a
  // copy at 67% back to 60% every poll. A refused download that restarts as
  // the extension's own fetch (fellBack) is the one real restart.
  const restart = !!job.fellBack && !was?.fellBack;
  if (was && !restart && (job.phase ?? was.phase) === was.phase) {
    for (const k of ['pct', 'wpct']) if (was[k] != null && next[k] != null && next[k] < was[k]) next[k] = was[k];
  }
  S.jobs.set(job.jobId, next);
  const m = S.moved.get(job.jobId);
  if (!m || m.pct !== next.pct || m.phase !== next.phase) S.moved.set(job.jobId, { pct: next.pct, phase: next.phase, at: Date.now() });
  if (ENDED.has(job.phase) && was?.phase !== job.phase) refreshSessions();
}

const activeJob = running;

async function pollJobs() {
  if (![...S.jobs.values()].some(activeJob)) return;
  try {
    for (const j of (await toSw({ op: 'jobs' })) || []) noteJob(j);
  } catch {
    /* worker restarting */
  }
}

async function refreshSessions() {
  try {
    const list = await toSw({ op: 'list' });
    S.sessions = Array.isArray(list) ? list : []; // an error answer when storage fails
  } catch {
    S.sessions = [];
  }
  for (const id of S.discarding) if (!S.sessions.some((s) => s.id === id)) S.discarding.delete(id);
  for (const s of S.sessions) {
    const other = s.attached && s.attached.tabId !== tabId ? s.attached.tabId : null;
    if (other != null && !S.tabTitles.has(other)) {
      S.tabTitles.set(other, '');
      chrome.tabs.get(other).then((t) => S.tabTitles.set(other, t.title || ''), () => {});
    }
  }
  render();
}

async function refreshKeep() {
  try {
    S.keep = (await toSw({ op: 'keep-state', tabId })) || S.keep;
  } catch {
    /* worker restarting */
  }
  render();
}

async function refreshCandidates() {
  const extra = [];
  const pages = {};
  const vids = [];
  const past = [];
  for (const [frameId, f] of S.frames) {
    pages[frameId] = f.frameUrl || '';
    past.push(...(f.past || []));
    for (const m of f.manifests || []) extra.push({ ...m, frameId });
    for (const v of (f.videos || []).filter(meaningful)) {
      vids.push({ mid: v.mid, ids: v.ids, prints: v.prints });
      // A browser that plays playlists itself has one as the video's address.
      if (v.src) extra.push({ url: v.src, kind: /^(hls|dash)$/.test(requestKind(v.src)) ? requestKind(v.src) : 'file', frameId });
    }
  }
  // Asked again when something new is on the page, and soon while the open
  // card has no copy yet (its stream may only just be loading).
  const sig = JSON.stringify([extra.map((e) => copyKey(e.url)).sort(), vids.map((v) => [v.mid, v.prints]), past.length]);
  const open = openCard();
  const wait = open?.v && !open.cands.length ? 2500 : 15000;
  if (sig === S.candSig && Date.now() - S.candAt < wait) return;
  // One ask at a time: on a busy feed a new one came every second while the
  // last was still reading the same new files, and none came back for seconds.
  if (S.candBusy) {
    S.candAgain = true;
    return;
  }
  S.candSig = sig;
  S.candAt = Date.now();
  S.candBusy = true;
  try {
    S.cands = (await toSw({ op: 'candidates', tabId, extra, videos: vids, pages, past })) || [];
  } catch {
    S.cands = [];
  } finally {
    S.candBusy = false;
  }
  render();
  if (S.candAgain) {
    S.candAgain = false;
    refreshCandidates();
  }
}

function scan() {
  toTab({ type: 'scan' });
}

// ------------------------------------------------------------ thumbnails

// From the page when its pixels can be read (or a poster), else a crop of a
// screenshot of the tab while the video is on screen.
const ASLEEP_EVERY = 5; // of the dock's one-second rounds

function watchFront() {
  const look = async () => {
    try {
      const tab = await chrome.tabs.get(tabId);
      S.pageTitle = tab.title || '';
      const win = await chrome.windows.get(tab.windowId);
      const asleep = !tab.active || win.state === 'minimized';
      if (asleep === S.asleep) return;
      S.asleep = asleep;
      document.documentElement.classList.toggle('asleep', asleep);
      if (!asleep) {
        scan();
        render();
      }
    } catch {
      /* the tab is going */
    }
  };
  chrome.tabs?.onActivated?.addListener(look);
  chrome.windows?.onFocusChanged?.addListener(look);
  setInterval(look, 3000); // a window minimised without losing focus tells nobody
  look();
}

async function fetchThumbs(frameId, vids) {
  if (S.asleep) return;
  const want = vids.filter((v) => {
    const t = S.thumbs.get(`${frameId}:${v.id}`);
    return v.thumb && v.thumb.kind !== 'none' && (!t || (t.sig !== v.thumb.sig && !t.pending));
  });
  if (want.length) {
    for (const v of want) S.thumbs.set(`${frameId}:${v.id}`, { ...S.thumbs.get(`${frameId}:${v.id}`), sig: v.thumb.sig, pending: true });
    const got = await chrome.tabs.sendMessage(tabId, { type: 'thumbs', ids: want.map((v) => v.id) }, { frameId }).catch(() => null);
    for (const v of want) {
      const key = `${frameId}:${v.id}`;
      S.thumbs.set(key, { sig: v.thumb.sig, url: got?.[v.id] || null, pending: false });
    }
    render();
  }
  if (frameId !== 0 || document.visibilityState !== 'visible') return;
  const shot = vids.find((v) => v.thumb?.kind === 'none' && v.width > 0 && v.vis >= 0.6 && S.thumbs.get(`0:${v.id}`)?.sig !== `shot|${v.thumb?.sig || ''}`);
  if (shot && Date.now() - S.shotAt > SHOT_GAP_MS) shotThumb(shot);
}

async function shotThumb(v) {
  S.shotAt = Date.now();
  const key = `0:${v.id}`;
  const sig = `shot|${v.thumb?.sig || ''}`;
  S.thumbs.set(key, { sig, url: null, pending: true });
  try {
    const tab = await chrome.tabs.get(tabId);
    const dataUrl = await chrome.tabs.captureVisibleTab(tab.windowId, { format: 'jpeg', quality: 70 });
    const bmp = await createImageBitmap(await (await fetch(dataUrl)).blob());
    const d = v.dpr || 1;
    const sx = Math.max(0, v.rect.x * d);
    const sy = Math.max(0, v.rect.y * d);
    const sw = Math.min(bmp.width - sx, v.rect.w * d);
    const sh = Math.min(bmp.height - sy, v.rect.h * d);
    if (sw < 8 || sh < 8) throw new Error('off screen');
    const { w, h } = tokens.thumb.capture;
    const canvas = new OffscreenCanvas(w, h);
    const ctx = canvas.getContext('2d');
    const s = Math.min(w / sw, h / sh);
    ctx.fillStyle = tokens.color.black;
    ctx.fillRect(0, 0, w, h);
    ctx.drawImage(bmp, sx, sy, sw, sh, (w - sw * s) / 2, (h - sh * s) / 2, sw * s, sh * s);
    const blob = await canvas.convertToBlob({ type: 'image/jpeg', quality: 0.72 });
    S.thumbs.set(key, { sig, url: URL.createObjectURL(blob), pending: false });
  } catch {
    S.thumbs.set(key, { sig, url: null, pending: false });
  }
  render();
}

// ------------------------------------------------------------ model

function videos() {
  const out = [];
  for (const [frameId, f] of S.frames) for (const v of f.videos || []) out.push({ ...v, frameId });
  return out;
}

function liveStatus(sessionId) {
  const st = S.status.get(sessionId);
  return st && st.state !== 'stopped' && Date.now() - st.at < STATUS_STALE_MS ? st : null;
}

const sessionById = (id) => S.sessions.find((s) => s.id === id) || null;

function buildModel() {
  const all = videos();
  const shape = classify(all, S.frames.get(0)?.frameUrl || '');
  const { cards, more } = listed(all, shape);
  // A caught preview always has a card, wherever it is on the page.
  const shownIds = new Set(cards.map((v) => `v:${v.frameId}:${v.id}`));
  for (const v of all) if (S.caught.has(`v:${v.frameId}:${v.id}`) && !shownIds.has(`v:${v.frameId}:${v.id}`)) cards.push(v);
  const list = cards.map((v) => {
    const key = `v:${v.frameId}:${v.id}`;
    return { key, v, frameId: v.frameId, sessionId: v.sessionId || S.tabSound.get(key) || null };
  });
  const shown = new Set(list.map((c) => c.sessionId).filter(Boolean));
  for (const [frameId, f] of S.frames) {
    for (const w of f.waiting || []) {
      if (shown.has(w.sessionId) || S.discarding.has(w.sessionId)) continue;
      shown.add(w.sessionId);
      list.push({ key: `s:${w.sessionId}`, w, frameId, sessionId: w.sessionId });
    }
  }
  list.forEach((c, i) => {
    c.index = i + 1;
    c.st = c.sessionId ? liveStatus(c.sessionId) : null;
    c.caught = S.caught.has(c.key);
    if (c.sessionId) S.sessCard.set(c.sessionId, c.key);
    c.cands = [];
  });
  assignCandidates(list, all);
  nameCards(list);
  followNames(list);
  forgetGoneNames(list);
  return { list, shape, more: Math.max(0, more), total: all.length };
}

// Which playback a direct copy belongs to (kit/match.js). Every real video of
// the page takes part, not only the ones with a card: a clip scrolled just
// off screen claims its own stream instead of leaving it to its neighbour.
function assignCandidates(list, all) {
  const keyOfVideo = (v) => `v:${v.frameId}:${v.id}`;
  const cards = new Map(list.filter((c) => c.v).map((c) => [c.key, c]));
  const real = all.filter((v) => meaningful(v) || cards.has(keyOfVideo(v)));
  const vids = real.map((v) => ({ ...v, key: keyOfVideo(v), srcKey: v.src ? copyKey(v.src) : null }));
  const found = assignStreams(vids, S.cands);
  S.leftOver = leftOver(vids, S.cands, found);
  for (const [key, cands] of found) if (cards.has(key)) cards.get(key).cands = cands;
}

// Ready to record: a video once it shows a picture, sound once it has loaded.
const loaded = (v) => !!v && (v.width > 0 || (!!v.audio && v.ready >= 1));
const usable = (c) => !!c.st || !!c.w || (loaded(c.v) && !c.v.drm);
// A card for sound with no picture: a sound player, or a recording of one.
const isSound = (c) => (c.v ? !!c.v.audio : !!(c.sessionId && sessionById(c.sessionId)?.output && !sessionById(c.sessionId)?.out));
const onScreen = (c) => !!c.v && c.v.vis >= 0.5;

// One card open at a time. A card the user opened stays open while it
// exists. Otherwise the dock picks: a recording, else the playing, biggest
// video; it moves on when its pick never loaded, and on reel pages it
// follows the clip on screen.
function pickOpen(m) {
  const has = (k) => m.list.some((c) => c.key === k);
  if (S.openByUser && (S.open === null || has(S.open))) return;
  S.openByUser = false;
  // In a call the open card is the call's; each person's stays folded.
  if (S.callHere && !m.list.some((c) => c.st)) {
    S.open = null;
    return;
  }
  const cur = m.list.find((c) => c.key === S.open);
  if (m.shape === 'reel') {
    if (cur && onScreen(cur) && usable(cur)) return;
    const vis = m.list.filter((c) => onScreen(c) && usable(c)).sort((a, b) => b.v.vis * b.v.area - a.v.vis * a.v.area)[0];
    if (vis) {
      S.open = vis.key;
      return;
    }
  }
  if (cur && usable(cur)) return;
  const score = (c) => (c.st ? 4e12 : 0) + (usable(c) ? 2e12 : 0) + (c.v && !c.v.paused ? 1e12 : 0) + (c.v ? c.v.area * Math.max(0.05, c.v.vis) : 0);
  const best = [...m.list].sort((a, b) => score(b) - score(a))[0];
  S.open = best ? best.key : null;
}

const openCard = () => S.model?.list.find((c) => c.key === S.open) || null;

// An unfinished recording of this video (not one finished and kept for a re-pass).
function matchingSession(v) {
  if (!v) return null;
  const how = howFor(v);
  return S.sessions.find((s) => !s.attached && !s.finished && s.method !== 'call' && !S.discarding.has(s.id) && sameVideo(s.key, v.key) && (!how || (s.method || 'rec') === how)) || null;
}

// The unfinished recording Record continues (cont), or, once Start over was
// pressed for it, the one a fresh Record replaces (over). Start over starts
// nothing and deletes nothing: Record does, and "continue instead" undoes it.
function unfinishedFor(c) {
  const m = !c.st && !c.w ? matchingSession(c.v) : null;
  const over = !!m && S.fresh.get(c.key) === m.id;
  return { cont: over ? null : m, over: over ? m : null };
}

// What Record will do with this video: 'catch' its pieces or 'rec' (film it).
// null: it cannot be caught as things are, so a started one decides.
// Sound only (a sound player, or Output: Audio only) needs no resizing, so
// it can be caught like Same as source.
const plainOut = () => $('size').value === 'source' || $('size').value.startsWith('a-');
function howFor(v) {
  if (S.how === 'rec' || !plainOut()) return 'rec';
  return v?.catch === 'yes' ? 'catch' : null;
}

// A finished recording of this video, kept because parts of it came out rough.
function finishedFor(v) {
  if (!v) return null;
  return S.sessions.find((s) => !s.attached && s.finished && s.rough?.length && !S.discarding.has(s.id) && sameVideo(s.key, v.key)) || null;
}

function cardSummary(c) {
  if (c.st?.summary) return c.st.summary;
  const s = c.sessionId ? sessionById(c.sessionId) : null;
  return s ? { recorded: s.recorded, duration: s.duration, gaps: [], covered: [], stalls: [], rough: s.rough || [], scale: s.duration || s.recorded, partialOnly: true } : null;
}

function cardName(c) {
  return typedFor(c) || c.detected || detectedName(c);
}

// A recording that nobody named follows the detected name as it improves
// (a caption that loads after the video, say), and every recording's file
// follows the parts picked in Settings; a typed name never changes.
function followNames(list) {
  for (const c of list) {
    if (!c.sessionId || !c.v || renameTimers.has(c.sessionId)) continue;
    const s = sessionById(c.sessionId);
    if (!s) continue;
    const want = namesOf(c);
    if (s.name === want.name && s.file === want.file) continue;
    const sig = `${want.name}|${want.file}`;
    if (S.renamed.get(c.sessionId) === sig) continue;
    S.renamed.set(c.sessionId, sig);
    toSw({ op: 'rename', sessionId: c.sessionId, ...want, typed: !!typedFor(c) }).catch(() => {});
  }
}

const renameTimers = new Map();
function setTyped(c, name) {
  const clean = name.replace(/\s+/g, ' ').trim();
  const typed = clean && clean !== untypedName(c) ? clean : '';
  const keys = [videoNameKey(c), sessionNameKey(c)].filter(Boolean);
  for (const k of keys) {
    if (typed) S.typed.set(k, typed);
    else S.typed.delete(k);
  }
  const lk = linkNameKey(c);
  if (lk) {
    if (typed) S.kept.set(lk, typed);
    else S.kept.delete(lk);
    keys.push(lk);
    saveTyped();
  }
  if (!S.typedOwner.has(c.key)) S.typedOwner.set(c.key, new Set());
  for (const k of keys) S.typedOwner.get(c.key).add(k);
  if (c.sessionId) {
    const sid = c.sessionId;
    S.renamed.delete(sid);
    clearTimeout(renameTimers.get(sid));
    renameTimers.set(
      sid,
      setTimeout(() => {
        renameTimers.delete(sid);
        toSw({ op: 'rename', sessionId: sid, ...namesOf(c), typed: !!typed }).catch(() => {});
      }, 300),
    );
  }
}

// The pills on a card header: AUDIO on a sound player, its state, then
// CAUGHT, ROUGH and DIRECT.
function cardPills(c) {
  const sum = cardSummary(c);
  const pills = [];
  if (isSound(c)) pills.push(['', 'AUDIO']);
  if (c.caught) pills.push(['caught', 'CAUGHT']);
  if (c.st) pills.push(recPill(c.st, sum));
  else if (c.w) pills.push(['pause', 'WAITING']);
  else if (c.v?.drm) pills.push(['', 'DRM']);
  else if (c.v && !loaded(c.v)) pills.push(['', 'LOADING']);
  else if (!c.caught) pills.push(['ready', 'READY']);
  if (c.caught && S.hover && S.settings.hover.hold && c.v && !c.v.paused && !S.lit.has(c.key)) pills.push(['held', 'HELD']);
  if (sum?.rough?.length || (!c.st && finishedFor(c.v))) pills.push(['rough', 'ROUGH']);
  if (c.cands.some((x) => x.ok)) pills.push(['fast', 'DIRECT']);
  return pills;
}

function cardSub(c) {
  const v = c.v;
  const sum = cardSummary(c);
  if (!v) return sum ? `not on the page now · ${clock(sum.recorded)} recorded` : 'not on the page now';
  if (v.audio) return soundSub(v, sum);
  if (v.drm) return 'cannot be recorded';
  if (!v.width) return 'turns ready by itself';
  const size = `${v.width}x${v.height}`;
  if (sum?.duration) return `${size} · ${Math.min(100, Math.floor((sum.recorded / sum.duration) * 100))}% recorded`;
  if (sum?.recorded) return `${size} · ${clock(sum.recorded)} recorded`;
  return v.live ? `${size} · live` : size;
}

// A sound player's line: who it is by, then what RedDot has of it, or its
// kind (MP3, M4A…) when the address says.
function soundSub(v, sum) {
  let what = '';
  if (v.drm) what = 'locked';
  else if (!loaded(v)) what = 'turns ready by itself';
  else if (sum?.duration) what = `${Math.min(100, Math.floor((sum.recorded / sum.duration) * 100))}% recorded`;
  else if (sum?.recorded) what = `${clock(sum.recorded)} recorded`;
  else if (v.live) what = 'live';
  else what = (SOUND_EXT.exec(v.src || '')?.[1] || '').toUpperCase().replace('OGA', 'OGG');
  return [v.artist, what].filter(Boolean).join(' · ') || 'sound';
}

function cardLength(c) {
  const sum = cardSummary(c);
  if (c.v?.live) return 'LIVE';
  const d = sum?.duration ?? c.v?.duration;
  return d ? clock(d) : '';
}

// ------------------------------------------------------------ jobs

function jobsFor(c) {
  const keys = new Set(c.cands.map((x) => x.key));
  const out = [];
  for (const j of S.jobs.values()) {
    if (j.phase === 'skipped') continue;
    const mine =
      S.jobCard.get(j.jobId) === c.key ||
      (j.sessionId && (j.sessionId === c.sessionId || S.sessCard.get(j.sessionId) === c.key)) ||
      (j.candKey && keys.has(j.candKey));
    if (!mine) continue;
    if (!activeJob(j) && Date.now() - (j.seenAt || 0) > JOB_SHOW_MS) continue;
    out.push(j);
  }
  return out.sort((a, b) => Number(activeJob(b)) - Number(activeJob(a)) || (a.started || 0) - (b.started || 0));
}

function skippedFor(c) {
  return [...S.jobs.values()].find((j) => j.phase === 'skipped' && j.sessionId && (j.sessionId === c.sessionId || S.sessCard.get(j.sessionId) === c.key)) || null;
}

function stuck(j) {
  if (!activeJob(j) || j.phase === 'writing' || j.phase === 'waiting') return false;
  if ((S.snooze.get(j.jobId) || 0) > Date.now()) return false;
  const m = S.moved.get(j.jobId);
  return !!m && Date.now() - m.at > tokens.stuckMs;
}

function jobText(j) {
  if (!j) return '';
  const pct = j.pct != null ? ` ${Math.round(j.pct * 100)}%` : '';
  const name = (j.path || '').split(/[\\/]/).pop();
  return {
    start: 'Starting…',
    waiting: waitingText(j),
    building: `Building the MP4…${pct}`,
    downloading: `Downloading…${pct}`,
    writing: 'Writing the file…',
    saved: `Saved${j.partial ? ' (partial)' : ''}: ${name}`,
    cancelled: 'Cancelled',
    error: `Failed: ${j.message || 'unknown error'}`,
  }[j.phase] || '';
}

const mb = (bytes) => (bytes >= 1e9 ? `${(bytes / 1e9).toFixed(1)} GB` : `${Math.max(1, Math.round(bytes / 1e6))} MB`);

// ------------------------------------------------------------ cards

const cardEls = new Map(); // key -> elements
let cardsMade = 0;

function makeCard(key) {
  const e = { key };
  e.root = el('div', { className: 'card' });
  e.root.trawlModel = () => e.model;
  e.root.style.setProperty('--i', String(Math.min(cardsMade++, 6)));
  e.head = el('button', { className: 'card-head' });
  e.img = el('img', { className: 'thumb', alt: '' });
  e.ph = el('span', { className: 'thumb' });
  e.dur = el('span', { className: 'dur' });
  e.name = el('span', { className: 'card-name' });
  e.pills = el('span', { className: 'card-meta' });
  e.sub = el('span', { className: 'sub' });
  e.chev = el('span', { className: 'chev', textContent: '▶' });
  e.mini = el('div', { className: 'mini' });
  e.slot = el('div');
  e.cover = el('span', { className: 'acover', ariaHidden: 'true' }, el('i'));
  e.cover.hidden = true;
  e.wrap = el('span', { className: 'thumbwrap' }, e.img, e.ph, e.cover, e.dur);
  e.head.append(e.wrap, el('span', { className: 'card-text' }, e.name, e.pills), e.chev);
  e.root.append(e.head, e.mini, el('div', { className: 'cb' }, e.slot));
  e.head.onclick = () => {
    // A held entry (phone) does not also open or close.
    if (S.heldCard === key) {
      S.heldCard = null;
      return;
    }
    S.open = S.open === key ? null : key;
    S.openByUser = true;
    render();
    if (S.open === key) scrollToCard(key);
  };
  e.head.onmouseenter = () => {
    if (e.model?.v && !touch()) toFrame(e.model.frameId, { type: 'highlight', videoId: e.model.v.id, name: cardName(e.model) });
  };
  e.head.onmouseleave = () => {
    if (e.model?.v && !touch()) toFrame(e.model.frameId, { type: 'highlight', videoId: null });
  };
  // Phone: press and hold an entry to see which video it is.
  e.head.addEventListener('pointerdown', (ev) => {
    if (ev.pointerType !== 'touch' || ev.button !== 0) return;
    S.heldCard = null;
    const t = setTimeout(() => {
      S.heldCard = key;
      S.lit.set(key, Date.now() + 1500);
      render();
      const c = e.model;
      if (!c?.v) {
        toast('That video is not on this page any more');
        return;
      }
      chrome.tabs.sendMessage(tabId, { type: 'reveal', videoId: c.v.id }, { frameId: c.frameId }).then(
        (r) => {
          if (!r?.ok) toast('That video is not on this page any more');
        },
        () => toast('That video is not on this page any more'),
      );
    }, tokens.entryHoldMs);
    const end = () => {
      clearTimeout(t);
      e.head.removeEventListener('pointerup', end);
      e.head.removeEventListener('pointerleave', end);
      e.head.removeEventListener('pointercancel', end);
    };
    e.head.addEventListener('pointerup', end);
    e.head.addEventListener('pointerleave', end);
    e.head.addEventListener('pointercancel', end);
  });
  e.head.addEventListener('contextmenu', (ev) => {
    if (touch()) ev.preventDefault();
  });
  return e;
}

function updateCard(e, c) {
  e.model = c;
  e.root.classList.toggle('open', S.open === c.key);
  if (S.open !== c.key) e.root.classList.remove('trim');
  e.root.classList.toggle('rec', !!c.st && !c.st.reason);
  const until = S.lit.get(c.key);
  if (until != null && until < Date.now()) S.lit.delete(c.key);
  e.root.classList.toggle('lit', S.lit.has(c.key));
  const name = cardName(c);
  // A name that changes by itself (detection found a better one, or ↺) is
  // pointed out; one being typed is not.
  if (e.name.textContent && e.name.textContent !== name && document.activeElement !== $('name')) {
    e.name.classList.remove('flash');
    void e.name.offsetWidth;
    e.name.classList.add('flash');
  }
  setText(e.name, name);
  e.head.title = name;
  const pills = cardPills(c);
  const sig = JSON.stringify(pills);
  if (e.pills.dataset.sig !== sig) {
    e.pills.dataset.sig = sig;
    e.pills.replaceChildren(...pills.map(([cls, text]) => el('span', { className: `pill ${cls}`, textContent: text })), e.sub);
  }
  setText(e.sub, cardSub(c));
  const len = cardLength(c);
  setText(e.dur, len);
  show(e.dur, !!len);
  const thumb = c.v ? S.thumbs.get(`${c.frameId}:${c.v.id}`)?.url : sessionById(c.sessionId)?.thumb;
  const sound = isSound(c);
  e.wrap.classList.toggle('athumb', sound);
  show(e.cover, sound);
  if (sound) {
    // The cover is the player's own picture (an address), never a frame.
    const art = c.v?.cover || sessionById(c.sessionId)?.tags?.cover || '';
    if (e.cover.dataset.url !== art) {
      e.cover.dataset.url = art;
      e.cover.style.backgroundImage = art ? `url(${JSON.stringify(art)})` : '';
      e.cover.classList.toggle('none', !art);
      e.cover.firstChild.textContent = art ? '' : '♪';
    }
    show(e.img, false);
    show(e.ph, false);
  } else {
    if (thumb && e.img.getAttribute('src') !== thumb) e.img.src = thumb;
    show(e.img, !!thumb);
    show(e.ph, !thumb);
  }
  const sum = cardSummary(c);
  show(e.mini, !!sum && !sum.partialOnly);
  if (sum && !sum.partialOnly) {
    const scale = sum.scale || 1;
    const msig = JSON.stringify([scale, sum.covered]);
    if (e.mini.dataset.sig !== msig) {
      e.mini.dataset.sig = msig;
      e.mini.replaceChildren(...sum.covered.map(([s, x]) => el('i', { style: `left:${(s / scale) * 100}%;width:${((x - s) / scale) * 100}%` })));
    }
  }
}

function parkBody() {
  const body = $('body');
  if (body.parentNode !== $('scroll')) $('scroll').insertBefore(body, $('others'));
  body.hidden = true;
}

function placeCards(box, list) {
  let prev = null;
  for (const c of list) {
    let e = cardEls.get(c.key);
    if (!e) {
      e = makeCard(c.key);
      cardEls.set(c.key, e);
    }
    const slot = prev ? prev.root.nextSibling : box.firstChild;
    if (slot !== e.root) box.insertBefore(e.root, slot);
    updateCard(e, c);
    prev = e;
  }
}

function renderCards(m) {
  const keys = new Set(m.list.map((c) => c.key));
  for (const [k, e] of cardEls) {
    if (keys.has(k)) continue;
    if (e.root.contains($('body'))) parkBody();
    e.root.remove();
    cardEls.delete(k);
  }
  const caught = m.list.filter((c) => c.caught).sort((a, b) => (S.caught.get(b.key)?.at || 0) - (S.caught.get(a.key)?.at || 0));
  const rest = m.list.filter((c) => !c.caught);
  placeCards($('caught'), caught);
  placeCards($('cards'), rest);
  show($('caughtSec'), caught.length > 0);
  setText($('ccount'), String(caught.length));
  const open = cardEls.get(S.open);
  if (open) {
    if ($('body').parentNode !== open.slot) open.slot.append($('body'));
    $('body').hidden = false;
  } else {
    parkBody();
  }

  const n = rest.length;
  setText($('listTitle'), m.shape === 'feed' ? `Playing on screen · ${n}` : `Playbacks on this page · ${n}`);
  show($('more'), !!m.more);
  setText($('more'), m.more ? `+${m.more} more on this page: scroll to them to see them here.` : '');
  show($('empty'), m.list.length === 0 && !S.callHere);
  if (!m.list.length) setText($('empty'), S.frames.size ? 'No video found on this page yet. Start playing it; it appears here by itself.' : 'Looking for videos…');
  const all = eligibleForAll(m);
  show($('recordAll'), all.length >= 2);
  if (all.length >= 2) {
    setText($('recordAllT'), touch() ? `Record all (${all.length})` : `Record all playing (${all.length})`);
  }
  const call = renderCall.summary();
  const recording = m.list.filter((c) => c.st).length + (call?.time ? 1 : 0);
  const count = $('count');
  show(count, true);
  if (call && recording <= 1 && !m.list.some((c) => c.st)) setText(count, call.time ? `1 ${call.live ? 'REC' : 'paused'}` : '1 call');
  else setText(count, recording ? `${recording} recording${recording === 1 ? '' : 's'}` : `${m.list.length} playback${m.list.length === 1 ? '' : 's'}`);
  count.classList.toggle('live', recording > 0);
  $('logo').classList.toggle('live', !!call?.live || m.list.some((c) => c.st && !c.st.reason));
}

function eligibleForAll(m) {
  return m.list.filter((c) => c.v && !c.st && !c.v.paused && (c.v.audio || c.v.vis >= 0.3) && loaded(c.v) && !c.v.drm && !c.v.live);
}

// Brings a card into view and stays with it while it unfolds: its buttons are
// in the part that is still closed when it is opened. A card taller than the
// list shows its top.
const FOLLOW_MS = 900;
let following = 0;
function scrollToCard(key) {
  const me = ++following;
  const list = $('scroll');
  const t0 = performance.now();
  const still = document.documentElement.classList.contains('motion-off');
  const step = () => {
    const root = cardEls.get(key)?.root;
    const age = performance.now() - t0;
    if (me !== following || age > FOLLOW_MS) return;
    if (root?.isConnected) {
      const edge = parseFloat(getComputedStyle(list).paddingTop) || 0;
      const box = list.getBoundingClientRect();
      const at = root.getBoundingClientRect();
      const head = at.top - edge - box.top; // above the list's edge when negative
      const foot = at.bottom + edge - box.bottom;
      const by = head < 0 ? head : Math.max(0, Math.min(foot, head));
      if (by) list.scrollTop += still || Math.abs(by) < 3 ? by : by * 0.3;
    }
    requestAnimationFrame(step);
  };
  requestAnimationFrame(step);
}
// The user's own scrolling wins.
for (const ev of ['wheel', 'touchstart', 'pointerdown']) $('scroll').addEventListener(ev, () => (following += 1), { passive: true, capture: true });

// ------------------------------------------------------------ open card body


// How it is being recorded, in one line: the site's own video kept as it
// comes, or the picture filmed (and why).
function howLine(rec, v) {
  if (rec.method === 'catch') {
    // Sound only: a sound player's, or a video's whose Output asked for it.
    const what = rec.output || v?.audio ? 'sound' : 'video';
    return rec.mixed && !rec.improving ? `The site’s own ${what}. Its quality changed on the way, so saving takes longer.` : `The site’s own ${what}, no quality loss.`;
  }
  if (rec.size && rec.size !== 'source') return '';
  if (S.how === 'rec') return ''; // as asked
  if (v?.catch === 'reload') return 'Recording: reload the page to catch this one.';
  return v?.srcKind === 'stream' && v.catch === 'no' ? 'Recording: this site can’t be caught.' : '';
}


function renderStatus(c) {
  const rec = c.st;
  const v = c.v;
  const sum = cardSummary(c);
  const dot = $('dot');
  let text;
  let sub = '';
  let other = ''; // the link to the other way of recording
  let cls = 'dot';
  if (rec) {
    // The words are shared with the hub's card (kit/rec-status.js).
    ({ text, cls } = recLine(rec, sum));
    if (!rec.improving && rec.refused && !sum?.complete) other = 'Reload page';
    // Running out of room in a private window: free what is not a recording.
    else if (rec.room) other = 'Free up space';
    sub = [howLine(rec, v), ...recNotes(rec, sum)].filter(Boolean).join(' ');
  } else if (c.w && !v) {
    text = 'Waiting for this clip to come back';
    sub = 'It records on by itself when the clip plays here again. Save keeps what is recorded so far.';
    cls = 'dot pause';
  } else if (v?.drm && v.audio) {
    text = 'Locked music';
    sub = 'This site locks its music. Continue anyway records the sound the tab plays, as it plays.';
  } else if (v?.drm) {
    text = 'DRM-protected video';
    sub = 'Chrome only lets extensions see black frames for this one, so it cannot be recorded.';
  } else if (v && !loaded(v)) {
    text = 'Loading…';
    sub = v.audio ? 'This turns Ready by itself once the sound has loaded.' : 'This turns Ready by itself once the video shows a picture.';
    cls = 'dot hollow';
  } else {
    text = 'Ready';
    const sound = v?.audio || $('size').value.startsWith('a-');
    if (plainOut() && v?.catch === 'yes') {
      const film = S.how === 'rec';
      sub = film ? (sound ? 'Will record the sound as it plays' : 'Will record the picture as it plays') : sound ? 'Will catch the site’s own sound, no quality loss' : 'Will catch the site’s own video, no quality loss';
      other = film ? 'Catch instead' : 'Record instead';
    } else if (plainOut() && v?.catch === 'reload' && S.how !== 'rec') {
      sub = 'This page was opened before RedDot, so it can’t catch the site’s own video yet.';
      other = 'Reload page';
    }
  }
  if (dot.className !== cls) dot.className = cls;
  setText($('statusText'), text);
  setText($('statusSub'), sub);
  setText($('howSwitch'), other);
  $('howSwitch').dataset.act = other === 'Reload page' ? 'reload' : other === 'Free up space' ? 'free' : 'how';
  show($('howSwitch'), !!other);
  show($('statusRow'), !!sub);
}

// Before Record, a video with a length still gets the bar, plain, so it can
// be moved (Settings > Dock > Playback controls on cards).
function previewSum(c) {
  if (S.settings.dock?.seek === false || !c.v || c.v.live || !(c.v.duration > 0)) return null;
  const d = c.v.duration;
  return { preview: true, recorded: 0, duration: d, scale: d, covered: [], rough: [], stalls: [], gaps: [] };
}
const seekSum = (c) => cardSummary(c) || previewSum(c);

function renderCoverage(c) {
  const sum = seekSum(c);
  show($('coverage'), !!sum);
  if (!sum) return;
  const scale = sum.scale || 1;
  const bar = $('bar');
  show($('trimwrap'), !sum.partialOnly);
  show($('scale'), !sum.partialOnly);
  const sig = JSON.stringify([scale, sum.covered, sum.stalls, sum.rough || []]);
  const segs = $('barSegs');
  if (segs.dataset.sig !== sig) {
    segs.dataset.sig = sig;
    const parts = [];
    for (const [s, e] of coarse(sum.covered, scale)) parts.push(el('div', { className: 'seg-covered', style: `left:${(s / scale) * 100}%;width:${((e - s) / scale) * 100}%` }));
    for (const [s, e] of coarse(sum.rough, scale)) parts.push(el('div', { className: 'seg-rough', title: `rough ${clock(s)} - ${clock(e)}`, style: `left:${(s / scale) * 100}%;width:${Math.max(0.6, ((e - s) / scale) * 100)}%` }));
    for (const t of coarsePoints(sum.stalls, scale)) parts.push(el('div', { className: 'seg-stall', style: `left:${(t / scale) * 100}%` }));
    segs.replaceChildren(...parts);
  }
  void bar;
  setText($('scaleEnd'), sum.duration ? clock(sum.duration) : `${clock(scale)} (live)`);
  const gaps = sum.gaps;
  setText(
    $('covText'),
    sum.preview
      ? 'Not recorded yet'
      : sum.duration
      ? `${clock(sum.recorded)} of ${clock(sum.duration)} recorded${gaps.length ? ` · ${gaps.length} gap${gaps.length > 1 ? 's' : ''}` : sum.partialOnly ? '' : ' · complete'}`
      : `${clock(sum.recorded)} recorded`,
  );
  const gsig = JSON.stringify([c.key, gaps]);
  const list = $('gaps');
  if (list.dataset.sig !== gsig) {
    list.dataset.sig = gsig;
    const rows = gaps.slice(0, 4).map(([s, e]) => {
      const go = el('button', { className: 'btn small', textContent: 'Go fill' });
      go.onclick = () => toFrame(c.frameId, { type: 'seek', sessionId: c.sessionId, t: s });
      return el('li', {}, el('span', { className: 'when', textContent: `gap ${clock(s)} - ${clock(e)}` }), go);
    });
    if (gaps.length > 4) rows.push(el('li', {}, el('span', { className: 'when', textContent: `+${gaps.length - 4} more` })));
    list.replaceChildren(...rows);
  }
  renderSeek(c, sum);
}

// ---- The seek bar and Controls: the coverage bar moves the page's video

const AUTO_TITLE = 'RedDot moves the video itself and fetches every gap, muted, then puts you back where you were, paused. Only while catching.';
const PACE_NOTE = {
  catch: [
    ['Pace is how fast the video plays while RedDot catches it, not how fast the file plays.', ' 1x, 1.5x and 2x only set the player’s speed: skip and seek as you like, RedDot follows. Catching keeps the site’s own video, so the file is the same at any pace. Every catch starts at 1x.'],
    ['Auto:', ' RedDot moves the video itself and fetches every gap as fast as the site sends it, the ones behind the video too. The player is muted meanwhile, since it jumps too fast to listen to; the file keeps its sound. You can still seek: it goes on from wherever you put the video. When every gap is in, you’re put back where you were, paused.'],
  ],
  rec: [['Pace is how fast the video plays while RedDot films it.', ' The file still plays at normal speed. Faster can cost quality: at 2x the sound loses its highest notes, and a busy computer can drop frames.']],
};
// Where a seek was asked for, shown until the video's own time catches up:
// the status is up to 250 ms old, and the drag must not jump back meanwhile.
const HOLD_MS = 900;

function seekTime(c) {
  const h = S.seekHold;
  const live = c.st?.time ?? c.v?.time ?? 0;
  if (h && h.key === c.key && Date.now() < h.until && !(Date.now() - h.at > 300 && Math.abs(live - h.t) < 0.4)) return h.t;
  return live;
}

function seekTo(c, t, scale) {
  const to = Math.max(0, Math.min(scale, t));
  S.seekHold = { key: c.key, t: to, at: Date.now(), until: Date.now() + HOLD_MS };
  peek(c, to);
  return to;
}

function renderSeek(c, sum) {
  const wrap = $('trimwrap');
  const can = S.settings.dock?.seek !== false && !!c.v && !c.v.live && !sum.partialOnly;
  wrap.classList.toggle('seek', can);
  show($('ctlBtn'), can);
  show($('seekctl'), can && S.ctlOpen);
  $('ctlBtn').setAttribute('aria-expanded', String(can && S.ctlOpen));
  if (!can) return;
  const scale = sum.scale || 1;
  const t = seekTime(c);
  const ph = $('seekPh');
  const x = Math.max(0, Math.min(100, (t / scale) * 100));
  const was = Number(ph.dataset.x);
  const playing = c.st ? !!c.st.playing : !c.v.paused;
  // Small steps while it plays glide over the gap between reports (250 ms
  // while recording, a second before), so the line moves without stutter;
  // jumps snap.
  ph.style.transitionDuration = c.st ? '' : '1000ms';
  ph.classList.toggle('glide', playing && !wrap.classList.contains('drag') && Number.isFinite(was) && Math.abs(x - was) < (c.st ? 3 : 6));
  ph.dataset.x = String(x);
  ph.style.left = `${x}%`;
  setText(ph.querySelector('.tip'), clock(t));
  const play = $('playBtn');
  play.classList.toggle('playing', playing);
  play.disabled = !!c.st?.max;
  play.title = c.st?.max ? 'Auto is moving the video. Pick 1x to take it back.' : playing ? 'Pause the page’s video' : 'Play the page’s video';
  const box = $('goto');
  if (document.activeElement !== box) box.value = clock(t);
}

function renderPaceNote(c) {
  const note = $('paceNote');
  show(note, !!S.paceOpen);
  $('paceInfo').classList.toggle('on', !!S.paceOpen);
  $('paceInfo').setAttribute('aria-expanded', String(!!S.paceOpen));
  if (!S.paceOpen) return;
  const mode = c.st ? (c.st.method === 'catch' ? 'catch' : 'rec') : howFor(c.v) === 'catch' ? 'catch' : 'rec';
  if (note.dataset.mode === mode) return;
  note.dataset.mode = mode;
  note.replaceChildren(...PACE_NOTE[mode].map(([b, rest]) => el('p', {}, el('b', { textContent: b }), rest)));
}

// Auto stopped because the player won't send the rest: said once, not just
// a button flipping back to 1x.
function autoEnded(c) {
  const id = c.st?.sessionId;
  if (!id) return;
  if (c.st.max) {
    S.autoSaid.delete(id);
    return;
  }
  if (c.st.maxEnded === 'refused' && !S.autoSaid.has(id)) {
    S.autoSaid.add(id);
    toast('Auto stopped: this player won’t send the rest again. Reload the page to go on.');
  }
}

// ---- Trim (recordings only)

function trimScale(c) {
  const sum = cardSummary(c);
  return Math.max(1, sum?.duration || sum?.scale || 1);
}

function canTrim(c) {
  const sum = cardSummary(c);
  return !!c.sessionId && !!sum && !sum.partialOnly && sum.recorded > 0.5;
}

// The part starts as everything recorded so far. Until a handle or a box is
// used (`set`), that default follows the recording: it is taken again when
// Trim opens, or it froze at the first half second (Trim showed 0:00 → 0:01).
function trimDefault(c, t) {
  const sum = cardSummary(c);
  const cov = sum?.covered || [];
  const s = cov.length ? cov[0][0] : 0;
  const e = cov.length ? cov[cov.length - 1][1] : trimScale(c);
  t.s = Math.floor(s);
  t.e = Math.max(t.s + 1, Math.ceil(e));
  return t;
}

function trimOf(c) {
  let t = S.trims.get(c.sessionId);
  if (!t) {
    t = trimDefault(c, { on: false, s: 0, e: 1, set: false, parts: [] });
    S.trims.set(c.sessionId, t);
  }
  return t;
}

let trimsSave = null;
function saveTrims() {
  clearTimeout(trimsSave);
  trimsSave = setTimeout(() => {
    const keep = {};
    for (const [id, t] of S.trims) if (S.sessions.some((s) => s.id === id) || S.status.has(id)) keep[id] = t;
    chrome.storage.local.set({ [TRIMS_KEY]: keep }).catch(() => {});
  }, 300);
}

function setTrim(c, k, v) {
  const t = trimOf(c);
  const max = trimScale(c);
  v = Math.round(Math.max(0, Math.min(max, v)));
  if (k === 's') t.s = Math.min(v, t.e - 1);
  else t.e = Math.max(v, t.s + 1);
  t.set = true;
  renderTrim(c);
}

let peekAt = 0;
let peekT = null;
function peek(c, t) {
  const send = () => {
    peekAt = Date.now();
    toFrame(c.frameId, { type: 'peek', sessionId: c.sessionId, videoId: c.v?.id ?? null, t });
  };
  clearTimeout(peekT);
  if (Date.now() - peekAt > 110) send();
  else peekT = setTimeout(send, 110);
}

// The part of [s, e] not recorded yet.
function missingIn(sum, s, e) {
  let got = 0;
  for (const [a, b] of sum?.covered || []) got += Math.max(0, Math.min(b, e) - Math.max(a, s));
  return Math.max(0, e - s - got);
}

function renderTrim(c) {
  const can = canTrim(c);
  const btn = $('trimBtn');
  show(btn, can);
  const card = cardEls.get(c.key);
  if (!can) {
    card?.root.classList.remove('trim');
    show($('trimctl'), false);
    return;
  }
  const t = trimOf(c);
  btn.classList.toggle('on', t.on);
  card?.root.classList.toggle('trim', t.on);
  show($('trimctl'), t.on);
  if (!t.on) return;
  const max = trimScale(c);
  const sp = (t.s / max) * 100;
  const ep = (t.e / max) * 100;
  $('tsel').style.cssText = `left:${sp}%;width:${ep - sp}%`;
  $('toutL').style.width = `${sp}%`;
  $('toutR').style.width = `${100 - ep}%`;
  $('hS').style.left = `${sp}%`;
  $('hE').style.left = `${ep}%`;
  setText($('hS').querySelector('.tip'), clock(t.s));
  setText($('hE').querySelector('.tip'), clock(t.e));
  for (const i of [$('tinS'), $('tinE')]) if (document.activeElement !== i) i.value = clock(t[i.dataset.h]);
  const missing = missingIn(cardSummary(c), t.s, t.e);
  setText($('tsum'), `Part is ${clock(t.e - t.s)} long · ${missing > 0.5 ? `${clock(missing)} of it not recorded yet` : 'all of it recorded'}`);
  setText($('tsave').querySelector('b'), outputName(fileOf(c), { suffix: partSuffix({ from: t.s, to: t.e }), folder: '', ext: outExt(c) }));
  const html = t.parts.join('|');
  if ($('parts').dataset.h !== html) {
    $('parts').dataset.h = html;
    $('parts').replaceChildren(...t.parts.map((x) => el('span', { className: 'part', textContent: x })));
  }
}

function toggleTrim(c) {
  const t = trimOf(c);
  t.on = !t.on;
  if (t.on && !t.set) trimDefault(c, t);
  toFrame(c.frameId, { type: 'trim-mode', sessionId: c.sessionId, on: t.on });
  saveTrims();
  render();
}

function saveTrimPart(c) {
  const t = trimOf(c);
  const range = { from: t.s, to: t.e };
  toFrame(c.frameId, { type: 'save', sessionId: c.sessionId, range });
  const label = `${clock(t.s)} → ${clock(t.e)}`;
  if (!t.parts.includes(label)) t.parts.push(label);
  saveTrims();
  toast(`Saving part ${label}`);
  render();
}

function parseTime(text) {
  const m = String(text).trim().match(/^(?:(\d+):)?(?:(\d{1,2}):)?(\d{1,2}(?:\.\d+)?)$/);
  if (!m) return null;
  const parts = [m[1], m[2], m[3]].filter((x) => x != null).map(Number);
  return parts.reduce((a, b) => a * 60 + b, 0);
}

// ---- name, controls, actions

function renderName(c) {
  const box = $('name');
  const typed = typedFor(c);
  // Never overwrite what is being typed.
  if (document.activeElement !== box) {
    const want = boxName(c);
    if (box.value !== want) box.value = want;
  }
  box.placeholder = untypedName(c) || 'Name';
  show($('nameUndo'), !!typed);
  show($('nameDetected'), !!typed);
  setText($('nameDetected'), `${c.unnamed ? 'without a name' : 'detected'}: ${untypedName(c) || 'nothing yet'}`);
}

function renderControls(c) {
  renderName(c);
  const rec = c.st;
  for (const b of $('speed').querySelectorAll('button')) {
    const max = b.dataset.rate === 'max';
    b.disabled = !rec || (max && (rec.method !== 'catch' || !!rec.maxBlocked));
    b.classList.toggle('on', rec?.max ? max : Number(b.dataset.rate) === (rec ? rec.rate : 1));
    if (max) b.title = rec && rec.method !== 'catch' ? 'Only while catching.' : rec?.maxBlocked ? 'Nothing left that Auto can get on this page: the player won’t send it again. Reload the page first.' : AUTO_TITLE;
  }
  renderPaceNote(c);
  autoEnded(c);
  const { cont } = unfinishedFor(c);
  const sound = isSound(c);
  outputKind(sound, c);
  $('size').disabled = !!rec || !!cont || !!c.w;
  const src = $('size').querySelector('option[value="source"]');
  if (src) setText(src, c.v?.width ? `Same as source (${c.v.width}x${c.v.height})` : 'Same as source');
  const out = $('size').value;
  const kind = keepsOwn(c) ? 'The site’s own sound, no loss' : 'M4A';
  let note = 'MP4';
  const beside = S.settings.media?.coverFile ? ', cover .jpg beside it' : '';
  if (sound) note = out === 'a-mp3' ? `MP3 · cover and tags in the file${beside}` : `${kind} · cover and tags in the file${beside}`;
  else if (out === 'a-src') note = `${kind} · only the sound, with cover and tags`;
  else if (out === 'a-mp3') note = 'MP3 · only the sound, encoded again, with cover and tags';
  else if (rec?.out) note = `${rec.out.w}x${rec.out.h} · ${codecName(rec.codec)}${rec.hw ? ' · hardware' : ''} · MP4`;
  else if (cont) note = 'Continuing keeps the earlier recording’s size · MP4';
  setText($('sizeNote'), note);
}

// The file a recording becomes: MP4, or sound (Output). A recording's sound
// is AAC (M4A); a catch keeps the site's own, which is AAC on most sites.
function outExt(c) {
  const out = $('size').value;
  if (out === 'a-mp3') return 'mp3';
  if (isSound(c) || out === 'a-src') return 'm4a';
  return 'mp4';
}

// Catching keeps the site's own sound; recording encodes it (AAC, M4A).
const keepsOwn = (c) => howFor(c.v) === 'catch';

// Output lists what fits the card: sizes plus "Sound only" for a video, only
// the sound's two ways for a sound player. Each kind remembers its pick.
let videoOpts = null;
function outputKind(sound, c) {
  const box = $('size');
  videoOpts ||= [...box.children];
  const kind = sound ? 'sound' : 'video';
  const label = sound ? (keepsOwn(c) ? 'As sent' : 'M4A') : '';
  if (box.dataset.kind === kind && (!sound || box.dataset.label === label)) return;
  if (box.dataset.kind === 'video') S.videoOut = box.value;
  else if (box.dataset.kind === 'sound') S.soundOut = box.value;
  box.dataset.kind = kind;
  box.dataset.label = label;
  if (sound) {
    box.replaceChildren(el('option', { value: 'a-src', textContent: label, title: keepsOwn(c) ? 'The sound as the site sent it: nothing encoded again' : 'The sound as it plays, as AAC' }), el('option', { value: 'a-mp3', textContent: 'MP3', title: 'Encoded once as MP3 (256 kbit/s), for players that need it' }));
    box.value = S.soundOut || (S.settings.media?.sound === 'mp3' ? 'a-mp3' : 'a-src');
  } else {
    box.replaceChildren(...videoOpts);
    box.value = S.videoOut || S.settings.rec.size || 'source';
  }
}

function renderActions(c) {
  const rec = c.st;
  const v = c.v;
  const box = $('actions');
  const { cont, over } = unfinishedFor(c);
  const saving = !!rec?.saving || jobsFor(c).some((j) => activeJob(j) && !j.direct);
  const live = rec || c.w;
  const trimming = !!live && canTrim(c) && trimOf(c).on;
  // Catching the site's own video or filming the picture: the button says which.
  const catching = (cont ? cont.method || 'rec' : howFor(v)) === 'catch';
  const sound = isSound(c) || $('size').value.startsWith('a-');
  const unreadable = !live && !!v && S.errors.get(`${c.frameId}:${v.id}`)?.code === 'tabsound';
  const start = catching ? (sound ? 'Catch audio' : 'Catch video') : sound ? 'Record audio' : 'Record';
  const sig = JSON.stringify([c.key, !!live, saving, trimming, !!v, loaded(v), v?.drm, cont?.id, over?.id, cont ? Math.floor(cont.recorded) : 0, catching, sound, !!v?.audio, unreadable, rec?.method]);
  if (box.dataset.sig !== sig) {
    box.dataset.sig = sig;
    if (live) {
      const save = el('button', { className: 'btn primary', textContent: trimming ? 'Save part' : saving ? 'Saving…' : 'Save now', disabled: saving && !trimming });
      // A tab's sound is recorded in the sink, not by the page.
      const tab = rec?.method === 'tab';
      save.onclick = () => {
        const cur = S.model?.list.find((x) => x.key === c.key) || c;
        if (tab) toSw({ op: 'tab-sound-act', sessionId: cur.sessionId, act: 'save' });
        else if (trimming) saveTrimPart(cur);
        else toFrame(cur.frameId, { type: 'save', sessionId: cur.sessionId });
      };
      const stop = el('button', { className: 'btn', textContent: 'Stop' });
      stop.onclick = () => (tab ? toSw({ op: 'tab-sound-act', sessionId: c.sessionId, act: 'stop' }) : toFrame(c.frameId, { type: 'stop', sessionId: c.sessionId }));
      box.replaceChildren(save, stop);
    } else if ((v?.drm && v.audio) || unreadable) {
      // Locked music (his call, 2026-12-20): a reminder, and a way on that
      // records what the tab plays. The site's lock is not undone. Sound
      // another site won't let RedDot read gets the same way on.
      const go = el('button', { className: 'btn', textContent: unreadable ? 'Record the tab’s sound' : 'Continue anyway', title: 'Records the sound the tab plays, as it plays' });
      go.onclick = () => tabSound(c);
      box.replaceChildren(go);
    } else {
      const label = cont ? `${catching ? 'Continue catching' : 'Continue recording'} (${clock(cont.recorded)} done)` : start;
      const switched = box.dataset.how != null && box.dataset.how !== String(catching) && box.dataset.card === c.key;
      box.dataset.how = String(catching);
      box.dataset.card = c.key;
      const go = el('button', { className: `btn rec${catching ? ' catch' : ''}${switched ? ' swap' : ''}`, textContent: label, disabled: !loaded(v) || v.drm });
      go.onclick = () => {
        S.recordPresses = (S.recordPresses || 0) + 1; // the e2e tells a missed click from a lost message
        S.errors.delete(`${c.frameId}:${v.id}`);
        S.open = c.key;
        S.openByUser = true;
        toFrame(c.frameId, { type: 'record', videoId: v.id, size: $('size').value, ...(over ? { fresh: true } : {}), ...namesOf(S.model?.list.find((x) => x.key === c.key) || c), how: howFor(v) });
      };
      box.replaceChildren(go);
    }
  }
  const row = $('continueRow');
  if (cont || over) {
    show(row, true);
    const id = `${c.key}|${(cont || over).id}|${cont ? 'cont' : start}`;
    if (row.dataset.id !== id) {
      row.dataset.id = id;
      const link = el('button', { className: 'link', textContent: cont ? 'start over instead' : 'continue instead' });
      link.onclick = () => {
        if (cont) S.fresh.set(c.key, cont.id);
        else S.fresh.delete(c.key);
        render();
      };
      if (cont) row.replaceChildren('An unfinished recording of this video exists. ', link);
      else row.replaceChildren(`New recording. The unfinished one (${clock(over.recorded)}) is replaced when you press ${start}. `, link);
    }
  } else {
    show(row, false);
    row.dataset.id = '';
  }
}

// ---- re-pass (optional)

const rangesText = (rs) =>
  rs
    .slice(0, 3)
    .map(([s, e]) => `${clock(s)}–${clock(e)}`)
    .join(', ') + (rs.length > 3 ? ` +${rs.length - 3}` : '');

function renderRough(c) {
  const box = $('rough');
  const live = c.st?.summary?.rough?.length ? c.st : null;
  const fin = !c.st && !c.w ? finishedFor(c.v) : null;
  const rs = live ? live.summary.rough : fin ? fin.rough : [];
  show(box, rs.length > 0);
  if (!rs.length) return;
  const n = rs.length;
  setText($('roughT'), `${fin ? 'Saved · ' : ''}${n} rough part${n > 1 ? 's' : ''} · ${rangesText(rs)}`);
  setText(
    $('roughSub'),
    fin
      ? 'The file is saved. Some parts came out choppy or without sound (the page was buffering, or the computer was busy). A re-pass is optional: RedDot plays just those parts again, records them over and saves a new file.'
      : 'Some parts came out choppy or without sound (the page was buffering, or the computer was busy). A re-pass is optional: RedDot plays just those parts again and records them over.',
  );
  show($('keepAsIs'), !!fin);
  $('repass').onclick = () => {
    if (fin) toFrame(c.frameId, { type: 'repass', sessionId: fin.id, videoId: c.v.id });
    else toFrame(c.frameId, { type: 'repass', sessionId: c.sessionId });
    toast(`Re-passing ${n} part${n > 1 ? 's' : ''}`);
  };
  $('keepAsIs').onclick = () => {
    if (!fin) return;
    S.discarding.add(fin.id);
    toSw({ op: 'keep-as-is', sessionId: fin.id }).catch(() => {});
    render();
  };
}

function renderNotes(c) {
  const keep = $('keepNote');
  show(keep, !!c.st && c.st.method !== 'catch' && (S.keep.needClick || S.keep.unsupported));
  if (!keep.hidden)
    setText(
      keep,
      S.keep.unsupported
        ? 'This browser pauses a tab in the background, so keep this tab in front while it records.'
        : `Switching tabs would pause this recording. Click the RedDot icon once (or press ${S.commands._execute_action || 'Alt+Shift+R'}) to keep it recording in the background.`,
    );
  const skipped = skippedFor(c);
  const auto = $('autoNote');
  show(auto, !!skipped);
  if (skipped && auto.dataset.id !== skipped.jobId) {
    auto.dataset.id = skipped.jobId;
    auto.replaceChildren('Not saved automatically: ', el('b', { textContent: 'a direct copy of this video is already saving it.' }), ' Save now if you want the recording too.');
  }
  const err = c.v ? S.errors.get(`${c.frameId}:${c.v.id}`) : null;
  if (err && err.sig !== videoSig(c.v)) S.errors.delete(`${c.frameId}:${c.v.id}`);
  const shown = err && err.sig === videoSig(c.v) ? err.message : '';
  show($('error'), !!shown);
  setText($('error'), shown);
}

// ---- direct copy box

const candLabel = (x, c) => {
  const len = x.duration || (x.kind === 'file' ? c.v?.duration : null);
  return [x.label || (x.kind === 'file' ? 'Video file' : x.kind.toUpperCase()), len ? clock(len) : '', x.sound === false ? 'no sound' : ''].filter(Boolean).join(' · ');
};
const hostOf = (url) => {
  try {
    return new URL(url).hostname;
  } catch {
    return '';
  }
};
const runningCopy = (key) => [...S.jobs.values()].find((j) => j.candKey === key && activeJob(j)) || null;

// A card's picture, for the save's own row: kept with the save, so it has to
// be the picture itself and not this dock's link to it.
async function pictureOf(c) {
  const url = c.thumb || (c.v ? S.thumbs.get(`${c.frameId}:${c.v.id}`)?.url : '') || '';
  if (!url.startsWith('blob:')) return url;
  try {
    const blob = await (await fetch(url)).blob();
    return await new Promise((resolve, reject) => {
      const r = new FileReader();
      r.onload = () => resolve(r.result);
      r.onerror = reject;
      r.readAsDataURL(blob);
    });
  } catch {
    return '';
  }
}

async function startCopy(c, cand) {
  // The page playing it is the Referer the video's host expects.
  const referrer = S.frames.get(cand.frameId ?? c.frameId)?.frameUrl || S.frames.get(0)?.frameUrl || '';
  const t = c.v || {};
  // A sound player's copy: its Output says MP3 or as sent. A video's copy is
  // the video, unless its Output asks for only the sound.
  const out = $('size').value;
  const output = out === 'a-mp3' ? 'mp3' : isSound(c) || out === 'a-src' ? 'audio' : null;
  const res = await toSw({ op: 'fastpath', candidate: cand, title: boxName(c), file: fileOf(c), tabId, duration: cand.duration || c.v?.duration || null, referrer, sound: !!c.v?.sound, thumb: await pictureOf(c), tags: { artist: t.artist || '', album: t.album || '', cover: t.cover || '' }, output });
  if (!res?.jobId) return;
  S.jobCard.set(res.jobId, c.key);
  if (!S.jobs.has(res.jobId)) S.jobs.set(res.jobId, { jobId: res.jobId, candKey: cand.key, direct: true, name: boxName(c), phase: 'start', started: Date.now(), seenAt: Date.now() });
  S.moved.set(res.jobId, { pct: 0, phase: 'start', at: Date.now() });
  render();
}

// ---- a tab's sound (Continue anyway)

async function tabSound(c) {
  const t = c.v || {};
  const out = $('size').value === 'a-mp3' ? 'mp3' : 'audio';
  const res = await toSw({ op: 'tab-sound', tabId, card: { key: c.key, ...namesOf(c), tags: { artist: t.artist || '', album: t.album || '', cover: t.cover || '' }, output: out, link: t.link || S.frames.get(0)?.frameUrl || '' } }).catch(() => null);
  if (res?.needClick) S.soundWait = c.key;
  else if (res?.error) toast(res.error);
  else S.errors.delete(`${c.frameId}:${t.id}`);
  render();
}

// The browser hands out a tab's sound only after a click on RedDot itself.
function renderSoundWait(c) {
  const box = $('soundWait');
  const on = S.soundWait === c.key && !c.st;
  show(box, on);
  if (!on || box.dataset.on === '1') {
    if (!on) box.dataset.on = '';
    return;
  }
  box.dataset.on = '1';
  const cancel = el('button', { className: 'link', textContent: 'Cancel' });
  cancel.onclick = async () => {
    await toSw({ op: 'tab-sound-cancel', tabId }).catch(() => {});
    S.soundWait = null;
    render();
  };
  box.replaceChildren(el('b', { textContent: 'Click the RedDot icon to start. ' }), 'The browser lets RedDot hear a tab only after a click on RedDot itself. ', cancel);
}

function renderDirect(c) {
  const ok = c.cands.filter((x) => x.ok);
  const blocked = c.cands.filter((x) => !x.ok);
  const box = $('dc');
  // A stream whose player this page can't report on, with copies about that
  // could be it: said, rather than guessed (kit/match.js).
  const unread = !ok.length && !blocked.length && c.v?.srcKind === 'stream' && c.v.prints === null && (S.leftOver || []).some((x) => x.ok);
  // Locked music has no copy to offer: what the site sends is locked.
  const locked = !!c.v?.drm && !!c.v.audio;
  show(box, !locked && (ok.length > 0 || blocked.length > 0 || unread));
  if (box.hidden) return;
  // The file a copy is saved as: the card's name (the name box).
  show($('dcSaveAs'), ok.length > 0);
  // A sound's copy made MP3 (its Output) is named so.
  const out = $('size').value;
  if (ok.length) setText($('dcSaveAs').querySelector('b'), outputName(fileOf(c), { ext: out === 'a-mp3' ? 'mp3' : !isSound(c) && out === 'a-src' ? 'm4a' : copyExt(ok[0]), folder: '' }));
  const go = $('dcGo');
  const rows = $('dcRows');
  if (unread) {
    setText($('dcTitle'), 'Not sure which copy');
    setText($('dcSub'), 'This page was opened before this version of RedDot. Reload it and RedDot can tell which copy is this video. Until then, the copies are under Also found.');
    setText(go, 'Reload page');
    go.onclick = () => toSw({ op: 'reload-page', tabId });
    show(go, true);
    show($('dcBusy'), false);
    show(rows, false);
    return;
  }
  if (!ok.length) {
    setText($('dcTitle'), blocked.some((x) => x.why === 'encrypted') ? 'Encrypted stream' : 'Live stream');
    setText($('dcSub'), blocked.some((x) => x.why === 'encrypted') ? 'The stream is encrypted, so recording is the only way.' : 'This is a live stream: recording only.');
    show(go, false);
    show($('dcBusy'), false);
    show(rows, false);
    return;
  }
  if (ok.length === 1) {
    const x = ok[0];
    setText($('dcTitle'), candLabel(x, c));
    const busy = !!runningCopy(x.key);
    setText(go, 'Download instantly');
    show(go, !busy);
    show($('dcBusy'), busy);
    go.onclick = () => startCopy(c, x);
    show(rows, false);
    setText($('dcSub'), `Copies the stream the page already loads, without playing it. Faster than recording, and the quality is the source's. ${hostOf(x.url)}`);
    return;
  }
  setText($('dcTitle'), `${ok.length} copies found for this video`);
  show(go, false);
  show($('dcBusy'), false);
  show(rows, true);
  setText($('dcSub'), 'Best first. Each can be copied on its own; one already copying shows its progress instead of restarting.');
  keyedChildren(
    rows,
    ok.map((x, i) => ({ key: x.key, x, best: i === 0 })),
    () => {
      const btn = el('button', { className: 'btn small', textContent: 'Download' });
      const node = el('div', { className: 'src' }, el('span', { className: 'src-t' }), el('span', { className: 'tag' }), el('span', { className: 'pct' }), btn);
      btn.onclick = () => startCopy(node.model.c, node.model.x);
      return node;
    },
    (node, r) => {
      node.model = { c, x: r.x };
      const t = node.querySelector('.src-t');
      const label = candLabel(r.x, c);
      const sig = `${label}|${r.x.url}`;
      if (t.dataset.sig !== sig) {
        t.dataset.sig = sig;
        t.replaceChildren(el('b', { textContent: label }), el('span', { className: 'sub', textContent: ` · ${hostOf(r.x.url)}` }));
      }
      setText(node.querySelector('.tag'), r.best ? 'best' : '');
      const job = runningCopy(r.x.key);
      setText(node.querySelector('.pct'), job ? `${Math.round((job.pct || 0) * 100)}% copying` : '');
      show(node.querySelector('button'), !job);
    },
  );
}

// ---- save rows

function makeJobRow() {
  const node = el('div', { className: 'job' });
  node.top = el('div', { className: 'job-top' });
  node.what = el('span', { className: 'job-what' });
  node.pct = el('span', { className: 'pct' });
  node.cancel = el('button', { className: 'btn small', textContent: 'Cancel' });
  node.link = el('button', { className: 'gbtn' });
  node.top.append(node.what, node.pct, node.cancel, node.link);
  node.bar = el('div', { className: 'jbar' }, el('i'));
  node.warn = el('div', { className: 'warn' });
  node.wait = el('button', { className: 'btn small ghost', textContent: 'Keep waiting' });
  node.cancel2 = el('button', { className: 'btn small', textContent: 'Cancel' });
  node.stuckRow = el('div', { className: 'actions' }, node.cancel2, node.wait);
  node.note = el('div', { className: 'sub' });
  node.append(node.top, node.bar, node.warn, node.stuckRow, node.note);
  const cancel = () => toSw({ op: 'cancel-job', jobId: node.job.jobId }).then(() => pollJobs());
  node.cancel.onclick = cancel;
  node.cancel2.onclick = cancel;
  node.wait.onclick = () => {
    S.snooze.set(node.job.jobId, Date.now() + tokens.stuckMs * 3);
    render();
  };
  node.link.onclick = () => node.action?.();
  return node;
}

function updateJobRow(node, j, c) {
  node.job = j;
  const what = j.direct ? 'Direct copy' : j.kind === 'part' ? 'Part' : 'Recording';
  const label = j.direct && c.cands.filter((x) => x.ok).length > 1 && j.label ? ` · ${j.label}` : '';
  const isStuck = stuck(j);
  const active = activeJob(j);
  // Writing has its own share (the browser's bytes written), when it reports one.
  const share = j.phase === 'writing' ? j.wpct : j.phase === 'building' || j.phase === 'downloading' ? j.pct : null;
  const waits = j.phase === 'waiting';
  const pct = share != null ? `${Math.round(share * 100)}%` : active && !waits ? '…' : '';
  let phase = {
    start: 'starting',
    waiting: j.group ? 'waiting: too big for one file in a private window, in parts' : waitingText(j).replace(/^W/, 'w'),
    building: 'building the MP4',
    downloading: j.fellBack ? 'the browser was refused; fetching it through the extension' : 'downloading',
    writing: 'writing the file',
  }[j.phase] || '';
  if (isStuck) phase = `not moving for ${Math.round((Date.now() - S.moved.get(j.jobId).at) / 1000)} s`;
  node.className = `job${isStuck ? ' stuck' : ''}${j.phase === 'saved' ? ' done' : ''}${j.phase === 'error' ? ' failed' : ''}`;
  let html;
  const where = j.folder ? '' : j.fellBackFolder ? ` · Downloads › ${j.fellBackFolder} (the folder needs allowing again in Settings)` : '';
  if (j.phase === 'saved') html = [el('b', { textContent: '✓ Saved' }), ` · ${(j.path || '').split(/[\\/]/).pop()}${j.bytes ? ` · ${mb(j.bytes)}` : ''}${where}`];
  else if (j.phase === 'cancelled') html = [el('b', { textContent: what }), j.by === 'browser' ? ' · cancelled in the browser' : ' · cancelled'];
  else if (j.phase === 'error') html = [el('b', { textContent: what }), ` · failed: ${j.message || 'unknown error'}`];
  else html = [el('b', { textContent: what }), `${label} · ${phase}`];
  const sig = JSON.stringify([j.phase, phase, label, j.path, j.bytes, j.message, j.by, where]);
  if (node.what.dataset.sig !== sig) {
    node.what.dataset.sig = sig;
    node.what.replaceChildren(...html);
  }
  setText(node.pct, pct);
  show(node.cancel, active && !isStuck);
  show(node.bar, active && !waits);
  node.bar.classList.toggle('busy', active && share == null);
  node.bar.firstChild.style.width = `${Math.max(2, Math.round((share || 0) * 100))}%`;
  show(node.warn, isStuck);
  show(node.stuckRow, isStuck);
  if (isStuck) {
    setText(
      node.warn,
      j.direct
        ? 'This direct copy may be faulty: the site may be refusing it. Cancel it and record the video instead.'
        : 'Building has stalled. Cancel and save again; nothing recorded is lost.',
    );
  }
  // After the end: one follow-up action per outcome.
  let link = '';
  node.action = null;
  if (j.phase === 'saved' && j.downloadId != null) {
    link = 'Show';
    node.action = () => chrome.downloads.show(j.downloadId);
  } else if (j.phase === 'error' && j.held) {
    // Its built file is kept: Try again only writes it.
    link = 'Try again';
    node.action = () => toSw({ op: 'retry-job', jobId: j.jobId });
  } else if ((j.phase === 'cancelled' || j.phase === 'error') && !j.direct && c.sessionId) {
    link = 'Save again';
    node.action = () => toFrame(c.frameId, { type: 'save', sessionId: c.sessionId });
  } else if ((j.phase === 'cancelled' || j.phase === 'error') && j.direct) {
    const cand = c.cands.find((x) => x.key === j.candKey);
    if (cand) {
      link = 'Copy again';
      node.action = () => startCopy(c, cand);
    }
  }
  setText(node.link, link);
  show(node.link, !!link);
  const note = j.phase === 'cancelled' && !j.direct ? 'Nothing was lost: the recording is still here.' : '';
  setText(node.note, note);
  show(node.note, !!note);
}

// ---- the Processing strip: every save going on, from any tab. A card's own
// save row goes when its video leaves the page; this one stays.

const stillFor = watchStill(tokens.stuckMs);
async function actJob(what, j) {
  if (what === 'show') chrome.downloads.show(j.downloadId);
  if (what === 'cancel') await toSw({ op: 'cancel-job', jobId: j.jobId });
  if (what === 'drop') await toSw({ op: 'drop-job', jobId: j.jobId });
  if (what === 'again') {
    const res = await toSw({ op: 'retry-job', jobId: j.jobId });
    if (res?.error) toast(res.error);
    else if (S.jobCard.has(j.jobId)) S.jobCard.set(res.jobId, S.jobCard.get(j.jobId));
  }
  await pollJobs();
  render();
}

function renderProcessing() {
  const rows = processing(S.jobs.values());
  const box = $('proc');
  const was = box.hidden;
  show(box, rows.length > 0);
  if (!rows.length) return;
  if (was) void box.offsetWidth; // it arrives unfolded, not folding open
  box.classList.toggle('open', !S.procFold);
  $('procHead').setAttribute('aria-expanded', String(!S.procFold));
  setText($('procN'), `· ${rows.length}`);
  const on = rows.filter(activeJob);
  const failed = rows.filter((j) => j.phase === 'error').length;
  const one = on.length === 1 && Number.isFinite(on[0].pct) ? `${Math.round(on[0].pct * 100)}%` : on.length ? `${on.length} running` : '';
  setText($('procSum'), S.procFold ? [one, failed ? `${failed} failed` : '', !on.length && !failed ? 'saved' : ''].filter(Boolean).join(' · ') : '');
  paintRows($('procList'), rows, actJob, (j) => ({
    still: stillFor(j),
    site: j.from != null && j.from !== tabId ? j.site : '', // only where it isn't this page's
    thumb: j.sessionId ? sessionById(j.sessionId)?.thumb : '',
  }));
}

function renderJobs(c) {
  keyedChildren($('jobs'), jobsFor(c).map((j) => ({ key: j.jobId, j })), makeJobRow, (node, r) => updateJobRow(node, r.j, c));
}

function renderBody() {
  const c = openCard();
  if (!c) return;
  renderStatus(c);
  renderCoverage(c);
  renderTrim(c);
  renderRough(c);
  renderControls(c);
  renderActions(c);
  renderSoundWait(c);
  show($('lockNote'), !!c.v?.drm && !!c.v.audio);
  renderNotes(c);
  renderDirect(c);
  renderJobs(c);
}

// A grab: the direct copy when there is one, else a recording.
function runGrab() {
  const g = S.grab;
  if (!g) return;
  const c = S.model?.list.find((x) => x.key === g.key);
  if (!c?.v) {
    if (Date.now() - g.at > GRAB_WAIT_MS * 3) S.grab = null;
    return;
  }
  const ok = c.cands.find((x) => x.ok);
  if (ok) {
    S.grab = null;
    if (!runningCopy(ok.key)) startCopy(c, ok);
    return;
  }
  if (Date.now() - g.at < GRAB_WAIT_MS) return;
  S.grab = null;
  const size = c.v.audio ? (S.settings.media?.sound === 'mp3' ? 'a-mp3' : 'a-src') : S.settings.rec.size || 'source';
  if (!c.st && loaded(c.v) && !c.v.drm) toFrame(c.frameId, { type: 'record', videoId: c.v.id, size, ...namesOf(c, size), how: S.how === 'rec' ? 'rec' : null });
}

// ------------------------------------------------------------ other blocks

// Keyed children: rows are made once per key and updated in place.
function keyedChildren(parent, rows, make, update) {
  const keep = new Set(rows.map((r) => r.key));
  for (const node of [...parent.children]) if (!keep.has(node.dataset.key)) node.remove();
  let prev = null;
  for (const r of rows) {
    let node = [...parent.children].find((x) => x.dataset.key === r.key);
    if (!node) {
      node = make(r);
      node.dataset.key = r.key;
    }
    const slot = prev ? prev.nextSibling : parent.firstChild;
    if (slot !== node) parent.insertBefore(node, slot);
    update(node, r);
    prev = node;
  }
}

const amountOf = (s) => (s.duration ? `${clock(s.recorded)} of ${clock(s.duration)}` : clock(s.recorded));

function renderOthers() {
  const rows = S.sessions.filter((s) => s.attached && s.attached.tabId !== tabId && s.state === 'recording' && !S.discarding.has(s.id)).map((s) => ({ key: s.id, s }));
  show($('others'), rows.length > 0);
  keyedChildren(
    $('othersList'),
    rows,
    () => {
      const go = el('button', { className: 'btn small', textContent: 'Go to tab' });
      const li = el('li', {}, el('span', { className: 'dot rec' }), el('div', { className: 'meta' }, el('div', { className: 'name' }), el('div', { className: 'sub' })), go);
      go.onclick = () => toSw({ op: 'focus-tab', tabId: li.tabId });
      return li;
    },
    (li, { s }) => {
      li.tabId = s.attached.tabId;
      show(li.querySelector('.btn'), !s.app); // an app's window has no tab to go to
      const name = s.name || s.title || 'video';
      setText(li.querySelector('.name'), name);
      li.querySelector('.name').title = name;
      const where = S.tabTitles.get(s.attached.tabId);
      setText(li.querySelector('.sub'), [s.key?.host || '', `${amountOf(s)} recorded`, where && where !== name ? where : ''].filter(Boolean).join(' · '));
    },
  );
}

const hostOfLink = (u) => {
  try {
    return new URL(u).hostname.replace(/^www\./, '');
  } catch {
    return '';
  }
};

function continueTo(id, anchor) {
  const links = sessionById(id)?.links || [];
  if (links.length <= 1) {
    toSw({ op: 'continue', sessionId: id });
    return;
  }
  openPop(
    anchor,
    [
      el('div', { className: 'pop-h', textContent: `Continue on which page? · ${links.length} found` }),
      ...links.map((x) => {
        const b = el(
          'button',
          { className: 'opt' },
          el('span', { className: 'fav', textContent: (hostOfLink(x.url)[0] || '?').toUpperCase() }),
          el('span', { className: 'ot' }, el('b', { textContent: x.label }), el('span', { textContent: shortUrl(x.url) })),
        );
        b.title = x.url;
        b.onclick = () => {
          closePop();
          toSw({ op: 'continue', sessionId: id, url: x.url });
        };
        return b;
      }),
      el('div', { className: 'pop-sep' }),
      (() => {
        const input = el('input', { placeholder: 'Or paste a link', spellcheck: false });
        const go = el('button', { className: 'btn small acc', textContent: 'Go' });
        const run = () => {
          const u = input.value.trim();
          if (!/^https?:\/\//i.test(u)) {
            input.focus();
            return;
          }
          closePop();
          toSw({ op: 'continue', sessionId: id, url: u });
        };
        go.onclick = run;
        input.onkeydown = (e) => {
          if (e.key === 'Enter') run();
        };
        return el('div', { className: 'paste' }, input, go);
      })(),
    ],
  );
}

function renderUnfinished() {
  const onPage = new Set((S.model?.list || []).map((c) => c.sessionId).filter(Boolean));
  // A call that just ended is on its way to a file, not unfinished.
  const building = (s) => s.method === 'call' && [...S.jobs.values()].some((j) => j.sessionId === s.id && activeJob(j));
  const rows = S.sessions
    .filter((s) => !s.attached && !building(s) && !S.discarding.has(s.id) && !onPage.has(s.id) && (s.finished ? s.rough?.length : s.unsaved || s.state === 'stopped'))
    .map((s) => ({ key: s.id, s }));
  show($('unfinished'), rows.length > 0);
  keyedChildren(
    $('unfinishedList'),
    rows,
    (r) => {
      const id = r.s.id;
      const save = el('button', { className: 'btn small save', textContent: 'Save' });
      save.onclick = async () => {
        const s = sessionById(id);
        const res = await toSw({ op: 'save', sessionId: id, finish: s?.state === 'stopped' });
        if (res?.jobId) {
          S.jobCard.set(res.jobId, `u:${id}`);
          S.jobs.set(res.jobId, { jobId: res.jobId, sessionId: id, name: s?.name || s?.title || '', phase: 'start', started: Date.now(), seenAt: Date.now() });
          render();
        }
      };
      const drop = el('button', { className: 'btn small drop', textContent: 'Discard' });
      drop.onclick = () => {
        if (sessionById(id)?.finished) {
          S.discarding.add(id);
          toSw({ op: 'keep-as-is', sessionId: id }).catch(() => {});
          render();
          return;
        }
        if (S.confirmDiscard !== id) {
          S.confirmDiscard = id;
          setTimeout(() => {
            if (S.confirmDiscard === id) {
              S.confirmDiscard = null;
              render();
            }
          }, 3000);
          render();
          return;
        }
        S.confirmDiscard = null;
        S.discarding.add(id);
        render();
        toSw({ op: 'discard', sessionId: id }).catch(() => {});
      };
      // One saved page continues at once; several open a menu to pick from
      // (kit/links.js keeps at most one of each kind per recording).
      const cont = el('button', { className: 'btn small acc cont' });
      cont.onclick = () => continueTo(id, cont);
      const img = el('img', { className: 'thumb', alt: '' });
      return el(
        'li',
        { className: 'ur' },
        el('div', { className: 'ur-top' }, img, el('div', { className: 'meta' }, el('div', { className: 'name' }), el('div', { className: 'sub info' }))),
        el('div', { className: 'ur-acts' }, cont, el('span', { className: 'sp' }), save, drop),
      );
    },
    (li, { s }) => {
      const name = s.name || s.title || 'video';
      setText(li.querySelector('.name'), name);
      li.querySelector('.name').title = name;
      const img = li.querySelector('img');
      if (s.thumb && img.getAttribute('src') !== s.thumb) img.src = s.thumb;
      show(img, !!s.thumb);
      const left = s.leftAt != null && s.state === 'recording' ? `left off at ${clock(s.leftAt)}` : '';
      const why = s.method === 'call' ? 'ended' : s.closedAt ? 'tab closed' : '';
      const j = [...S.jobs.values()].filter((x) => x.sessionId === s.id && (activeJob(x) || Date.now() - (x.seenAt || 0) < JOB_SHOW_MS)).pop();
      const info = j
        ? jobText(j)
        : s.finished
          ? `Saved · ${s.rough.length} rough part${s.rough.length > 1 ? 's' : ''} · a re-pass is optional`
          : [amountOf(s), why, left, s.key?.host || ''].filter(Boolean).join(' · ');
      setText(li.querySelector('.info'), info);
      const links = s.links || [];
      const cont = li.querySelector('.cont');
      show(cont, links.length > 0);
      const csig = `${links.length}|${links[0]?.url || ''}|${!!s.finished}`;
      if (cont.dataset.sig !== csig) {
        cont.dataset.sig = csig;
        cont.replaceChildren(svg(RESUME));
        const verb = s.finished ? 'Re-pass on' : 'Continue on';
        if (links.length > 1) cont.append(s.finished ? 'Re-pass ' : 'Continue ', el('span', { className: 'caret', textContent: '▾' }));
        else cont.append(`${verb} ${hostOfLink(links[0]?.url) || 'its page'}`);
        cont.title = links.length > 1 ? `${links.length} pages found: pick one` : links[0]?.url || '';
      }
      show(li.querySelector('.save'), !s.finished);
      setText(li.querySelector('.drop'), s.finished ? 'Keep as is' : S.confirmDiscard === s.id ? 'Sure?' : 'Discard');
    },
  );
}

// ------------------------------------------------------------ pill, footer, hover bar

function renderPill() {
  const recs = (S.model?.list || []).filter((c) => c.st);
  const rolling = recs.filter((c) => !c.st.reason);
  const call = renderCall.summary();
  const on = rolling.length + (call?.live ? 1 : 0);
  const what = on ? (on > 1 ? `REC ${on}` : 'REC') : recs.length ? 'PAUSED' : call?.what || 'RedDot';
  const one = recs.length === 1 ? recs[0].st.summary : null;
  const time = call?.time || (one ? clock(one.recorded) : '');
  const pct = one?.duration ? Math.min(100, (one.recorded / one.duration) * 100) : null;
  const mutable = canMute && (recs.length > 0 || !!call?.time);
  const sig = `${what}|${time}|${pct != null}|${mutable}`;
  setText($('pWhat'), what);
  setText($('pTime'), time);
  show($('pRing'), pct != null);
  if (pct != null) $('pRing').style.setProperty('--p', pct.toFixed(1));
  $('pLogo').classList.toggle('live', on > 0);
  show($('pMute'), mutable);
  if ($('pill').dataset.sig !== sig) {
    $('pill').dataset.sig = sig;
    win?.pillChanged();
  }
}

function renderFoot() {
  const u = S.update;
  const has = !!u?.available;
  document.documentElement.classList.toggle('has-upd', has);
  setText($('upd'), has ? `v${u.latest} is out` : '');
  $('version').title = has ? `RedDot v${u.latest} is out: open About to update` : 'About RedDot';
}

function renderHoverBar() {
  show($('hoverbar'), S.hover);
  $('hovBtn').classList.toggle('on', S.hover);
  $('chipHold').classList.toggle('on', !!S.settings.hover.hold);
  $('chipAuto').classList.toggle('on', !!S.settings.hover.auto);
}

const renderLoose = createLoose(S, { $, el, setText, show, clock, keyedChildren, makeJobRow, updateJobRow, jobsFor, runningCopy, startCopy, toSw, render });
const renderImages = createImages(S, { $, el, setText, show, keyedChildren, toast: (t) => toast(t), render: () => S.model && render(), siteOf, tabId });

const renderCall = createCall(S, {
  $,
  setText,
  show,
  clock,
  toSw,
  toast: (t) => toast(t),
  render: () => S.model && render(),
  // What the page shows, until the recording has a picture of its own.
  pageShot: () => S.model?.list.map((c) => c.v && S.thumbs.get(`${c.frameId}:${c.v.id}`)?.url).find(Boolean) || '',
  tabId,
});

function render() {
  S.model = buildModel();
  globalThis.__reddotDock = S; // read by the e2e tests
  pickOpen(S.model);
  runGrab();
  renderCall.paint();
  if (byItself && S.hadCall && !S.callHere) parent.postMessage({ reddot: 'close' }, '*');
  S.hadCall ||= S.callHere;
  renderCards(S.model);
  renderBody();
  renderLoose(S.leftOver || [], !!openCard()?.cands.some((x) => x.ok));
  renderImages();
  renderOthers();
  renderUnfinished();
  renderProcessing();
  renderHoverBar();
  renderPill();
  renderFoot();
}

// ------------------------------------------------------------ toast + menu

let toastT = null;
function toast(msg) {
  const t = $('toast');
  setText(t.querySelector('span'), msg);
  t.classList.add('on');
  clearTimeout(toastT);
  toastT = setTimeout(() => t.classList.remove('on'), 2400);
}

let popEl = null;
let popAnchor = null;
function closePop() {
  if (!popEl) return;
  popEl.remove();
  popEl = null;
  popAnchor?.classList.remove('open-pop');
  popAnchor = null;
}

// A menu inside the window, under (or above) its button. Sizes are taken
// relative to the 100px probe, so the browser's way of reporting zoomed
// sizes does not matter.
function openPop(anchor, kids) {
  if (popAnchor === anchor) {
    closePop();
    return;
  }
  closePop();
  const p = el('div', { className: 'pop' }, ...kids);
  $('popLayer').append(p);
  const k = 100 / ($('probe').getBoundingClientRect().width || 100);
  const B = $('win').getBoundingClientRect();
  const a = anchor.getBoundingClientRect();
  const W = B.width * k;
  const H = B.height * k;
  p.style.maxWidth = `${W - 16}px`;
  const w = p.offsetWidth;
  const h = p.offsetHeight;
  let x = (a.left - B.left) * k;
  let y = (a.bottom - B.top) * k + 6;
  let ox = 'left';
  let oy = 'top';
  if (x + w > W - 8) {
    x = Math.max(8, (a.right - B.left) * k - w);
    ox = 'right';
  }
  if (y + h > H - 8) {
    y = Math.max(8, (a.top - B.top) * k - h - 6);
    oy = 'bottom';
  }
  Object.assign(p.style, { left: `${Math.max(8, x)}px`, top: `${Math.max(8, y)}px` });
  p.style.setProperty('--ox', ox);
  p.style.setProperty('--oy', oy);
  popEl = p;
  popAnchor = anchor;
  anchor.classList.add('open-pop');
  p.querySelector('input')?.focus({ preventScroll: true });
}
document.addEventListener(
  'pointerdown',
  (e) => {
    if (popEl && !e.target.closest('.pop') && !popAnchor?.contains(e.target)) closePop();
  },
  true,
);
addEventListener('keydown', (e) => {
  if (e.key === 'Escape') closePop();
});

// ------------------------------------------------------------ wiring

const touch = () => document.documentElement.classList.contains('touch');
let win = null;

function prune() {
  const now = Date.now();
  for (const [id, f] of S.frames) if (now - f.at > FRAME_STALE_MS) S.frames.delete(id);
  for (const [id, st] of S.status) if (now - st.at > STATUS_STALE_MS * 4) S.status.delete(id);
}

function arrive() {
  const w = $('win');
  w.classList.remove('arrive');
  void w.offsetWidth;
  w.classList.add('arrive');
}

// Mute (computer only): the tab goes quiet on this computer, the recording
// keeps its sound (it is taken before the tab's mute). A phone pauses any
// tab that is not in front, so there is nothing to mute for there.
const canMute = platform().kind !== 'phone';
async function paintMute(muted) {
  if (muted == null) muted = !!(await chrome.tabs.get(tabId).catch(() => null))?.mutedInfo?.muted;
  S.muted = muted;
  for (const id of ['muteBtn', 'pMute']) {
    $(id).classList.toggle('on', muted);
    $(id).title = muted ? 'Unmute this tab. The recording keeps its sound either way.' : 'Mute this tab on your computer. The recording keeps its sound.';
  }
}

function wire() {
  // Output changes the card's note, button and status at once.
  $('size').addEventListener('change', () => render());
  win.wire({ bar: $('wbar'), edges: [...document.querySelectorAll('.rz')] });
  show($('muteBtn'), canMute);
  if (canMute) {
    const flip = () => toSw({ op: 'hand-mute', tabId, muted: !S.muted }).then(() => paintMute()).catch(() => {});
    $('muteBtn').onclick = flip;
    $('pMute').onclick = flip;
    chrome.tabs.onUpdated.addListener((id, ch) => {
      if (id === tabId && ch.mutedInfo) paintMute(ch.mutedInfo.muted);
    });
    paintMute();
  }
  $('close').onclick = () => parent.postMessage({ reddot: 'close' }, '*');
  $('minBtn').onclick = () => win.minimise();
  $('pillOpen').onclick = () => {
    win.restore();
    arrive();
  };
  $('pill').addEventListener('click', () => {
    if (!win.min) arrive();
  });
  $('hubBtn').onclick = () => toSw({ op: 'open-hub', hash: 'now' }).catch(() => {});
  $('openHub').onclick = () => toSw({ op: 'open-hub', hash: touch() ? 'unf' : 'now' }).catch(() => {});
  $('version').onclick = () => toSw({ op: 'open-hub', hash: 'set/g-about' }).catch(() => {});
  $('hovBtn').onclick = () => {
    S.hover = !S.hover;
    render();
    toSw({ op: 'hover-set', tabId, on: S.hover }).catch(() => {});
  };
  $('chipHold').onclick = () => setSetting('hover.hold', !S.settings.hover.hold);
  $('chipAuto').onclick = () => setSetting('hover.auto', !S.settings.hover.auto);
  $('clearCaught').onclick = () => {
    S.caught.clear();
    toTab({ type: 'release-caught', all: true });
    render();
  };
  $('procHead').onclick = () => {
    S.procFold = !S.procFold;
    chrome.storage.local.set({ [FOLD_KEY]: S.procFold }).catch(() => {});
    render();
  };
  $('trimBtn').onclick = () => {
    const c = openCard();
    if (c) toggleTrim(c);
  };
  for (const h of [$('hS'), $('hE')]) {
    h.addEventListener('pointerdown', (e) => {
      const c = openCard();
      if (!c || !canTrim(c) || e.button !== 0) return;
      e.preventDefault();
      e.stopPropagation();
      try {
        h.setPointerCapture(e.pointerId);
      } catch {
        /* fine */
      }
      h.classList.add('dragging');
      const k = h.dataset.h;
      const t0 = trimOf(c)[k];
      const sx = e.screenX;
      // Screen px per second of the bar: the window's scale, whatever the page's zoom.
      const perSec = ($('bar').offsetWidth * (win.scale || 1)) / trimScale(c);
      const mv = (ev) => {
        setTrim(c, k, t0 + (ev.screenX - sx) / Math.max(0.001, perSec));
        peek(c, trimOf(c)[k]);
      };
      const up = () => {
        h.classList.remove('dragging');
        h.removeEventListener('pointermove', mv);
        h.removeEventListener('pointerup', up);
        h.removeEventListener('pointercancel', up);
        saveTrims();
      };
      h.addEventListener('pointermove', mv);
      h.addEventListener('pointerup', up);
      h.addEventListener('pointercancel', up);
      peek(c, t0);
    });
  }
  // The seek bar: click or drag anywhere off Trim's handles and the page's
  // video goes there; hover shows where. Scrubbing never presses play.
  const wrap = $('trimwrap');
  const scaleOf = (c) => seekSum(c)?.scale || 1;
  // Only the bar and its row are redrawn while dragging, not the whole dock.
  const paintSeek = (c) => {
    const sum = seekSum(c);
    if (sum) renderSeek(c, sum);
  };
  const tAt = (c, x) => {
    const r = $('bar').getBoundingClientRect();
    return Math.max(0, Math.min(1, (x - r.left) / Math.max(1, r.width))) * scaleOf(c);
  };
  wrap.addEventListener('pointerdown', (e) => {
    const c = openCard();
    if (!c || e.button !== 0 || !wrap.classList.contains('seek') || e.target.closest('.hdl')) return;
    e.preventDefault();
    try {
      wrap.setPointerCapture(e.pointerId);
    } catch {
      /* fine */
    }
    wrap.classList.add('drag');
    seekTo(c, tAt(c, e.clientX), scaleOf(c));
    paintSeek(c);
    const mv = (ev) => {
      seekTo(c, tAt(c, ev.clientX), scaleOf(c));
      paintSeek(c);
    };
    const up = () => {
      wrap.classList.remove('drag');
      wrap.removeEventListener('pointermove', mv);
      wrap.removeEventListener('pointerup', up);
      wrap.removeEventListener('pointercancel', up);
      paintSeek(c);
    };
    wrap.addEventListener('pointermove', mv);
    wrap.addEventListener('pointerup', up);
    wrap.addEventListener('pointercancel', up);
  });
  wrap.addEventListener('pointermove', (e) => {
    const c = openCard();
    if (!c || e.pointerType !== 'mouse' || !wrap.classList.contains('seek') || wrap.classList.contains('drag')) return;
    const on = !e.target.closest('.hdl');
    wrap.classList.toggle('hov', on);
    if (!on) return;
    const t = tAt(c, e.clientX);
    $('seekHov').style.left = `${(t / scaleOf(c)) * 100}%`;
    setText($('seekHov').querySelector('.tip'), clock(t));
  });
  wrap.addEventListener('pointerleave', () => wrap.classList.remove('hov'));
  $('ctlBtn').onclick = () => {
    S.ctlOpen = !S.ctlOpen;
    chrome.storage.local.set({ [CTL_KEY]: S.ctlOpen }).catch(() => {});
    render();
  };
  for (const b of document.querySelectorAll('#seekctl [data-step]')) {
    b.onclick = () => {
      const c = openCard();
      if (!c) return;
      seekTo(c, seekTime(c) + Number(b.dataset.step), scaleOf(c));
      paintSeek(c);
    };
  }
  $('playBtn').onclick = () => {
    const c = openCard();
    if (!c?.v) return;
    const playing = c.st ? !!c.st.playing : !c.v.paused;
    toFrame(c.frameId, { type: 'playpause', sessionId: c.sessionId, videoId: c.v.id, play: !playing });
  };
  const box = $('goto');
  box.addEventListener('focus', () => box.select());
  box.addEventListener('blur', () => render());
  box.addEventListener('keydown', (e) => {
    if (e.key === 'Escape') {
      box.blur();
      return;
    }
    if (e.key !== 'Enter') return;
    const c = openCard();
    const t = parseTime(box.value);
    if (!c || t == null || t > scaleOf(c) + 0.5) {
      box.classList.remove('bad');
      void box.offsetWidth;
      box.classList.add('bad');
      setTimeout(() => box.classList.remove('bad'), 700);
      return;
    }
    seekTo(c, t, scaleOf(c));
    box.blur();
  });
  $('paceInfo').onclick = () => {
    S.paceOpen = !S.paceOpen;
    render();
  };
  for (const i of [$('tinS'), $('tinE')]) {
    i.addEventListener('change', () => {
      const c = openCard();
      if (!c) return;
      const v = parseTime(i.value);
      if (v == null) {
        renderTrim(c);
        return;
      }
      setTrim(c, i.dataset.h, v);
      peek(c, trimOf(c)[i.dataset.h]);
      saveTrims();
    });
    i.addEventListener('keydown', (e) => {
      if (e.key === 'Enter') i.blur();
    });
  }
  for (const b of document.querySelectorAll('.tnow')) {
    b.onclick = async () => {
      const c = openCard();
      if (!c) return;
      const live = await toFrame(c.frameId, { type: 'now', videoId: c.v?.id, sessionId: c.st?.sessionId });
      const now = Number.isFinite(live?.t) ? live.t : (c.st?.time ?? c.v?.time);
      if (now == null) return;
      setTrim(c, b.dataset.h, now);
      saveTrims();
    };
  }
  $('name').oninput = () => {
    const c = openCard();
    if (!c) return;
    setTyped(c, $('name').value);
    render();
  };
  // Emptied and left: back to the detected name.
  $('name').onblur = () => {
    const c = openCard();
    if (c && !$('name').value.trim()) setTyped(c, '');
    render();
  };
  $('name').onkeydown = (e) => {
    if (e.key === 'Enter' || e.key === 'Escape') $('name').blur();
  };
  $('nameUndo').onclick = () => {
    const c = openCard();
    if (!c) return;
    setTyped(c, '');
    $('name').value = untypedName(c);
    render();
  };
  // Reload, then the worker reopens a fresh dock here (as ✕ and the icon would).
  $('reload').onclick = async () => {
    const r = await toSw({ op: 'reload', tabId }).catch(() => chrome.runtime.reload());
    if (r?.busy === 'call') toast('A call is recording. Stop it first.');
  };
  for (const b of $('speed').querySelectorAll('button')) {
    b.onclick = () => {
      const c = openCard();
      if (!c?.st) return;
      const max = b.dataset.rate === 'max';
      toFrame(c.frameId, { type: 'speed', sessionId: c.sessionId, rate: max ? 'max' : Number(b.dataset.rate) });
    };
  }
  $('howSwitch').onclick = () => {
    if ($('howSwitch').dataset.act === 'reload') {
      toSw({ op: 'reload-page', tabId });
      return;
    }
    if ($('howSwitch').dataset.act === 'free') {
      toast('Freeing up space…');
      toSw({ op: 'free-space' }).then(
        (r) => toast(freedLine(r)),
        () => toast(freedLine(null)),
      );
      return;
    }
    S.how = S.how === 'rec' ? 'catch' : 'rec';
    chrome.storage.local.set({ [HOW_KEY]: S.how }).catch(() => {});
    render();
  };
  $('recordAll').onclick = () => {
    for (const c of eligibleForAll(S.model)) toFrame(c.frameId, { type: 'record', videoId: c.v.id, size: $('size').value, ...namesOf(c), how: howFor(c.v) });
  };
  const now = () => {
    scan();
    refreshSessions();
  };
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') now();
  });
  window.addEventListener('focus', now);
  // Trim left on when the dock goes: auto-save must not wait for a dock that is gone.
  addEventListener('pagehide', () => {
    for (const c of S.model?.list || []) {
      if (c.sessionId && S.trims.get(c.sessionId)?.on) toFrame(c.frameId, { type: 'trim-mode', sessionId: c.sessionId, on: false });
    }
  });
  chrome.storage.onChanged.addListener((ch, area) => {
    if (area === 'local' && ch[HOW_KEY]) S.how = ch[HOW_KEY].newValue || 'catch'; // switched in another tab
    if (area === 'local' && ch.update) {
      S.update = ch.update.newValue || null;
      renderFoot();
    }
  });
}

async function readCommands() {
  try {
    for (const c of await chrome.commands.getAll()) S.commands[c.name] = c.shortcut || '';
  } catch {
    /* no commands API */
  }
  setText($('grabKey'), S.commands.grab || 'no key set');
  $('hovBtn').title = `Hover mode: catch previews${S.commands['hover-mode'] ? ` (${S.commands['hover-mode']})` : ''}`;
}

// The page's viewport: in the frame's address from the host (content/
// dock-host.js); asked for only if it is missing. Fresh ones come on resize.
function viewportGiven() {
  const q = new URLSearchParams(location.search);
  const w = Number(q.get('vw'));
  const h = Number(q.get('vh'));
  if (!(w > 0 && h > 0)) return null;
  return { w, h, vvh: Number(q.get('vvh')) || h, fs: q.get('fs') === '1' };
}

function viewportOnce(ms = 400) {
  return new Promise((resolve) => {
    const t = setTimeout(() => resolve(null), ms);
    const on = (e) => {
      if (e.source !== parent || e.data?.reddot !== 'viewport') return;
      clearTimeout(t);
      removeEventListener('message', on);
      resolve(e.data);
    };
    addEventListener('message', on);
    parent.postMessage({ reddot: 'want-viewport' }, '*');
  });
}

async function init() {
  applyTokens();
  // Everything the first paint needs is asked for at once. Each answer comes
  // through the browser's main thread, and on a phone, one after another,
  // they added up to a wait you could see before the dock appeared.
  win = createWindow({ tabId, root: document.documentElement, win: $('win'), pill: $('pill'), probe: $('probe') });
  const gotP = chrome.storage.local.get([TRIMS_KEY, HOW_KEY, FOLD_KEY, CTL_KEY, 'update']).catch(() => null);
  const hoverP = toSw({ op: 'hover-state', tabId }).then(
    (r) => !!r?.on,
    () => null, // worker starting
  );
  const vpP = Promise.resolve(viewportGiven() || viewportOnce());
  const typedP = loadTyped();
  S.settings = await getSettings().catch(() => withDefaults(null));
  applyTheme(document.documentElement, S.settings);
  const [got, vp, hover] = await Promise.all([gotP, vpP, hoverP, typedP]);
  chrome.storage.local.remove(OLD_MAX_KEY).catch(() => {});
  if (got) {
    S.procFold = !!got[FOLD_KEY];
    S.ctlOpen = !!got[CTL_KEY];
    S.how = got[HOW_KEY] || 'catch';
    for (const [id, t] of Object.entries(got[TRIMS_KEY] || {})) S.trims.set(id, { ...t, on: false });
    S.update = got.update || null;
  }
  if (vp) win.viewport(vp);
  await win.init(byItself ? { ...S.settings, dock: { ...S.settings.dock, startMin: true } } : S.settings);
  addEventListener('pointerdown', () => (byItself = false), { capture: true, once: true });
  addEventListener('message', (e) => {
    if (e.source === parent && e.data?.reddot === 'viewport') win.viewport(e.data);
    if (e.source === parent && e.data?.reddot === 'minimise') win.minimise();
    if (e.source === parent && e.data?.reddot === 'restore') win.restore();
  });
  onSettings((s) => {
    // A new default moves the dropdown; a size picked here for now stays.
    if (s.rec.size !== S.settings.rec.size) $('size').value = s.rec.size || 'source';
    S.settings = s;
    applyTheme(document.documentElement, s);
    win.settings(s);
    render();
  });
  watchSystem(() => {
    applyTheme(document.documentElement, S.settings);
    win.settings(S.settings);
  });
  $('size').value = S.settings.rec.size || 'source';
  $('vt').textContent = `v${chrome.runtime.getManifest().version}`;
  document.documentElement.classList.toggle('phone', platform().mobile);
  wire();
  readCommands();
  toSw({ op: 'tab-sound-info', tabId })
    .then((r) => {
      if (r?.waiting) S.soundWait = r.cardKey;
      for (const x of r?.live || []) if (x.cardKey) S.tabSound.set(x.cardKey, x.sessionId);
    })
    .catch(() => {});
  if (hover != null) S.hover = hover;
  render();
  if (!win.min) arrive();
  requestAnimationFrame(() => requestAnimationFrame(() => parent.postMessage({ reddot: 'ready' }, '*')));
  // The top frame already has the agent (it made this dock); other frames
  // join as they get it, and the scan after that picks up their videos.
  scan();
  toSw({ op: 'inject', tabId }).then(scan, () => {});
  refreshSessions();
  refreshKeep();
  renderCall.refresh();
  try {
    for (const j of (await toSw({ op: 'jobs' })) || []) noteJob(j);
  } catch {
    /* worker starting */
  }
  // In a tab nobody is looking at (a captured one still counts as visible),
  // the dock holds its animations and looks around less often: what it draws
  // there only takes time from the videos.
  let beat = 0;
  watchFront();
  setInterval(() => {
    beat += 1;
    if (S.asleep && beat % ASLEEP_EVERY) return;
    prune();
    scan();
    pollJobs();
    render();
  }, SCAN_MS);
  setInterval(() => {
    refreshSessions();
    refreshKeep();
    renderCall.refresh();
  }, 2000);
}

init();
