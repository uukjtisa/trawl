// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The page agent. One copy runs in every frame of a tab once the extension
// is activated there (or once a page with a recording in progress comes
// back). It reports every video to the dock each second, runs one recorder
// per recorded video, keeps the coverage strip on each, and in the top frame
// hosts the dock.
//
// "Remember" lives here too: the agent keeps a list of recordings it is meant
// to be on (wants). Whenever one of them has no element, it looks for a video
// that is the same clip and reattaches. That covers a replaced <video>, an ad
// or another reel swapped into the same element, a reload and a redirect back.

import { Recorder, RecError } from './recorder.js';
import { Catcher, PageLink } from './catcher.js';
import { Strip } from './strip.js';
import { DockHost } from './dock-host.js';
import { Sight } from './sight.js';
import { HoverTool } from './hover.js';
import { ImageList, ImageChip, saveItem } from './images.js';
import { Feeds } from './feeds.js';
import { idOf, allMedia, isAudio, findVideo, describeAll, keyOf, linkOf, nameOf, nameInfo, seenAt, thumbNow, thumbsFor, fingerprint, forgetNames, soundInfo } from './describe.js';
import { sameVideo, hamming, soundBase, siteOf } from '../kit/names.js';
import { requestKind } from '../kit/media-id.js';
import { getSettings, onSettings, withDefaults } from '../kit/settings.js';

const IS_TOP = window === window.top;
// A different clip must stay in the element this long before the recording
// lets go of it (a source switch blinks through "no duration" first).
const OTHER_GRACE_MS = 1000;
// A reel swiped away before this much was recorded was a misclick; drop it.
const MIN_REEL_SECONDS = 1;
// An ad is shorter than this. A recording of one that gives way to a longer
// clip on the same page moves over to that clip (see gaveWay).
const AD_MAX_SECONDS = 90;
const AD_AFTER_MS = 15000;
// The way Record was last told to go in the dock: 'rec', or catch when it can.
const HOW_KEY = 'recordHow';
// How long a caught recording waits for the player's pieces to be in reach.
const CATCH_WAIT_MS = 5000;
// Picture hashes this far apart (of 64 bits) are different clips.
const FP_DIFFERENT = 24;

// An extension reload orphans the previous agent: it keeps running in the
// page with no extension behind it, and its dock, strips and outline stay
// drawn. The new agent tells it to retire (an event on the shared DOM; the
// two cannot see each other's variables), then clears whatever is left,
// which covers agents too old to listen.
const REPLACED = 'reddot-agent-replaced';
document.dispatchEvent(new CustomEvent(REPLACED));
for (const tag of ['reddot-dock', 'reddot-guides', 'reddot-shield', 'reddot-strip', 'reddot-outline']) document.querySelectorAll(tag).forEach((n) => n.remove());

// False once this copy of the agent belongs to an extension that was
// reloaded or removed; it then retires instead of throwing every second.
const alive = () => !!globalThis.chrome?.runtime?.id;
let retired = false;

// Stop everything this agent runs. The recordings themselves are safe: their
// data is already stored, and the new agent picks them up where they are.
function retire() {
  if (retired) return;
  retired = true;
  clearInterval(ticker);
  for (const h of recs.values()) {
    h.rec.orphaned = true;
    h.rec.shutdown('orphaned');
    h.strip?.destroy();
  }
  recs.clear();
  sight.destroy();
  hover.destroy();
  chip.destroy();
  images.destroy();
  feeds?.destroy();
  offSettings?.();
  pageLink.close();
  dock?.destroy();
  dock = null;
}
document.addEventListener(REPLACED, retire);

const recs = new Map(); // sessionId -> { rec, v, strip, otherSince }
// Sound players whose recording let go of one track for the next (an album):
// the next one is recorded too, as a file of its own. element -> opts
const following = new Map();
const starting = new Set(); // videos a recorder is being started on
const pageLink = new PageLink(); // to the pieces a page's players are given
pageLink.connect();
const uncatchable = new WeakMap(); // video -> the source whose pieces could not be read
let adEnded = null; // a short clip recorded to its end: { v, href, dur, opts, at }
let wants = []; // [{ sessionId, key, name, link, fp }]
let watching = []; // [{ sessionId, key, fp, seek }] offered after a navigation
let dock = null;
let settings = withDefaults(null);
const sight = new Sight({ onPick: (v) => send({ type: 'picked', videoId: idOf(v), frameUrl: location.href }) });
// Images on this page (images.js): the dock's list, kept as the page scrolls.
const images = new ImageList();
// Saved through the worker, which makes one save of them (sink/images.js).
// multi: a page's pick goes into a folder of its own.
async function saveImages(items, multi = false) {
  if (!items.length) throw new Error('Those images are not on the page any more.');
  const res = await chrome.runtime.sendMessage({ to: 'sw', op: 'images-save', items, multi, page: location.href, pageTitle: document.title });
  if (!res?.jobId) throw new Error(res?.error || 'RedDot could not start the save.');
  return res;
}
const saveImage = async (el) => saveImages([await saveItem(el)]);
const chip = new ImageChip({ onSave: saveImage });
const hover = new HoverTool({
  sight,
  idOf,
  nameOf,
  settings,
  chip,
  saveImage,
  send: (msg) => send({ ...msg, frameUrl: location.href }),
  record: async (v) => {
    const got = await chrome.storage.local.get(HOW_KEY).catch(() => ({}));
    if (!recOf(v)) startRecording(v, { size: settings.rec.size || 'source', how: got[HOW_KEY] === 'rec' ? 'rec' : null });
  },
});
let offSettings = null;
getSettings().then((s) => {
  settings = s;
  sight.apply(s);
  chip.apply(s);
  hover.apply(s);
  feeds?.apply(s);
});
offSettings = onSettings((s) => {
  settings = s;
  sight.apply(s);
  chip.apply(s);
  hover.apply(s);
  feeds?.apply(s);
});
// Hover mode is per tab and kept by the worker: a frame loaded later (or a
// reload) picks it up.
try {
  chrome.runtime.sendMessage({ to: 'sw', op: 'hover-state' }).then((r) => hover.setMode(!!r?.on), () => {});
} catch {
  /* orphaned */
}

const recOf = (v) => [...recs.values()].find((h) => h.v === v && !h.rec.closed) || null;
const sessionOf = (v) => recOf(v)?.rec.session?.id || null;
const send = (msg) => {
  try {
    return chrome.runtime.sendMessage(msg).catch(() => {});
  } catch {
    /* extension reloaded: this agent is an orphan */
  }
};
// A call's pictures: Focus, and the ones that get a file of their own.
const feeds = IS_TOP ? new Feeds({ send, dock: () => dock, settings: () => settings, quiet: () => sight.hide(true) }) : null;

// ------------------------------------------------------------ reporting

function report() {
  const manifests = performance
    .getEntriesByType('resource')
    .map((e) => ({ url: e.name, kind: requestKind(e.name), at: Math.round(performance.timeOrigin + e.startTime) }))
    .filter((e) => e.kind)
    .slice(-60);
  const { videos, shape } = describeAll(sessionOf);
  for (const d of videos) {
    const v = findVideo(d.id);
    d.catch = catchState(v);
    d.prints = pageLink.prints(v);
  }
  const waiting = wants
    .filter((w) => !recs.has(w.sessionId))
    .map((w) => ({ sessionId: w.sessionId, name: w.name, key: w.key, link: w.link }));
  const past = pageLink.pastPrints(new Set(allMedia().map((v) => v.currentSrc).filter(Boolean)));
  send({ type: 'videos', frameUrl: location.href, top: IS_TOP, shape, videos, waiting, manifests, past });
}

// Can this one be caught? 'reload': its pieces went by before RedDot was in
// the page. '' for what is no stream at all.
function catchState(v) {
  if (!v?.currentSrc?.startsWith('blob:') || v.mediaKeys) return '';
  if (!pageLink.port) return 'reload';
  return uncatchable.get(v) !== v.currentSrc && pageLink.can(v) ? 'yes' : 'no';
}

function sendStatus(rec, status) {
  const h = rec.session ? recs.get(rec.session.id) : null;
  h?.strip?.update(status.summary);
  send({ type: 'status', frameUrl: location.href, videoId: idOf(rec.v), ...status });
}

// ------------------------------------------------------------ wants

function upsertWant(w) {
  const i = wants.findIndex((x) => x.sessionId === w.sessionId);
  if (i >= 0) wants[i] = { ...wants[i], ...w };
  else wants.push(w);
}

function dropWant(sessionId) {
  wants = wants.filter((w) => w.sessionId !== sessionId);
  watching = watching.filter((w) => w.sessionId !== sessionId);
}

// ------------------------------------------------------------ recorders

// Caught when the pieces are in reach and nothing has to be resized, filmed
// otherwise, or when the dock was told to (how). One that is being continued
// goes on the way it began.
async function methodFor(v, { sessionId = null, size = 'source', fresh = false, how = null }) {
  if (!sessionId && how === 'rec') return 'rec';
  if (!sessionId && how === 'catch' && catchState(v) === 'yes') return 'catch';
  const asked = fresh
    ? null
    : await Promise.race([
        chrome.runtime.sendMessage({ to: 'sw', op: 'method-for', key: keyOf(v), sessionId }).catch(() => null),
        new Promise((r) => setTimeout(r, 3000, null)),
      ]);
  if (asked?.method === 'rec') return 'rec';
  const plain = size === 'source' || soundOut(v, size);
  if (asked?.method !== 'catch') return plain && catchState(v) === 'yes' ? 'catch' : 'rec';
  for (let n = 0; n * 250 < CATCH_WAIT_MS; n++) {
    if (pageLink.can(v)) return 'catch';
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new RecError('nolink', 'This one was being caught from the page’s player, which RedDot can’t reach right now. Reload the page, then press Record again.');
}

// What a recording keeps: null (picture and sound), 'audio' (the sound as
// the site sent it) or 'mp3'. A sound player keeps only sound; a video only
// when Output says Audio only.
function soundOut(v, size) {
  if (size === 'a-mp3') return 'mp3';
  if (size === 'a-src' || isAudio(v)) return 'audio';
  return null;
}

async function startRecording(v, opts = {}) {
  const held = recOf(v);
  if (held) {
    if (!opts.sessionId || held.rec.session?.id === opts.sessionId) return;
    held.rec.shutdown('replaced');
  }
  if (starting.has(v)) return;
  starting.add(v);
  let rec = null;
  const make = (Kind) => {
    const r = new Kind(v, {
      keyOf,
      fingerprint,
      linkOf,
      link: pageLink,
      onStatus: (st) => sendStatus(r, st),
      onEnd: (reason) => onRecEnd(r, reason),
    });
    return r;
  };
  try {
    const how = await methodFor(v, opts);
    rec = make(how === 'catch' ? Catcher : Recorder);
    // An embedded player's own address is a bare player; continuing should
    // open the page around it (the worker fills that in from the tab).
    const output = soundOut(v, opts.size);
    const tags = soundInfo(v);
    const begin = { ...opts, name: opts.name || nameOf(v), seen: seenAt(v), link: linkOf(v) || (IS_TOP ? location.href : ''), thumb: thumbNow(v), output, tags };
    try {
      await rec.start(begin);
    } catch (e) {
      if (e?.code !== 'nocatch') throw e;
      // Its pieces are of no use here: nothing is kept of the try, and the
      // picture is filmed instead.
      uncatchable.set(v, v.currentSrc);
      if (rec.session) await send({ to: 'sw', op: 'discard', sessionId: rec.session.id });
      rec = make(Recorder);
      await rec.start(begin);
    }
    const id = rec.session.id;
    recs.set(id, { rec, v, strip: isAudio(v) ? null : new Strip(v), otherSince: 0, href: location.href, dur: v.duration, fresh: !rec.resumed, opts, sound: isAudio(v) });
    upsertWant({ sessionId: id, key: rec.session.key, name: rec.session.name || rec.session.title, link: rec.session.link, fp: rec.fps });
    if (opts.seek != null && Math.abs(v.currentTime - opts.seek) > 2) {
      v.currentTime = opts.seek;
      v.play().catch(() => {});
    }
    report();
    return rec;
  } catch (e) {
    try {
      rec?.port?.disconnect();
    } catch {
      /* gone */
    }
    const code = typeof e?.code === 'string' ? e.code : 'error';
    if (code === 'discarded' && opts.sessionId) {
      dropWant(opts.sessionId);
      return null;
    }
    send({ type: 'rec-error', code, message: String(e?.message || e), videoId: idOf(v) });
    return null;
  } finally {
    starting.delete(v);
  }
}

function onRecEnd(rec, reason) {
  const id = rec.session?.id;
  if (!id || reason === 'orphaned') return;
  const h = recs.get(id);
  if (reason === 'finished' && h?.fresh && h.dur <= AD_MAX_SECONDS) adEnded = { v: h.v, href: h.href, dur: h.dur, opts: h.opts, at: Date.now() };
  if (h?.rec === rec) {
    h.strip?.destroy();
    recs.delete(id);
  }
  if (reason === 'stopped' || reason === 'finished' || reason === 'discarded' || reason === 'error' || reason === 'full') dropWant(id);
  if (reason === 'full') send({ type: 'rec-error', code: 'full', message: rec.writeError || 'There is no room left to record.', videoId: idOf(rec.v) });
  // Swiped past a reel right after pressing Record: nothing worth keeping.
  if (reason === 'other' && rec.session.key?.reel) {
    const sum = rec.summary();
    if (sum && sum.recorded < MIN_REEL_SECONDS && !rec.savedRecorded) {
      dropWant(id);
      send({ to: 'sw', op: 'discard', sessionId: id });
    }
  }
  report();
}

// A followed track's file name, from the sound list (Settings, File name).
function soundFile(v) {
  const info = nameInfo(v);
  const t = soundInfo(v);
  return soundBase(settings.save, { name: info.name, artist: t.artist, album: t.album, site: siteOf(location.href), at: seenAt(v), duration: v.duration, page: document.title });
}

// Does the clip in this element look like the remembered one? Only reels
// carry hashes, and only a clear mismatch rejects (no nearby hash = accept).
function fpMatches(v, fp) {
  if (!fp || v.readyState < 2) return true;
  const sec = Math.floor(v.currentTime);
  const near = [sec - 2, sec - 1, sec, sec + 1, sec + 2].map((s) => fp[s]).filter(Boolean);
  if (!near.length) return true;
  const now = fingerprint(v);
  if (!now) return true;
  return near.some((h) => hamming(h, now) <= FP_DIFFERENT);
}

// Record pressed during an ad records the ad. No site says which clip is one,
// so length decides: the clip a fresh recording began on is replaced, in the
// same player on the same page, by a longer one.
function gaveWay({ rec, v, href, dur, fresh }) {
  return fresh && !rec.session?.key?.reel && rec.pauseReason() === 'other' && location.href === href && v.videoWidth > 0 && Number.isFinite(v.duration) && Number.isFinite(dur) && v.duration > dur + 1;
}

// The recording goes on with the longer clip. What it had is thrown away only
// when it was short enough to be an ad; else it waits under Unfinished.
function moveOver({ rec, v, dur, opts }) {
  const id = rec.session.id;
  const name = rec.session.name || '';
  dropWant(id);
  rec.shutdown('replaced');
  send({ to: 'sw', op: dur <= AD_MAX_SECONDS ? 'discard' : 'stop', sessionId: id });
  startRecording(v, { ...opts, sessionId: null, fresh: false, name, max: !!rec.wasMax });
}

// Every second: let go of elements that left the page or now show another
// clip, and reattach remembered recordings whose clip is (back) on the page.
function tick() {
  if (!alive()) {
    retire();
    return;
  }
  let detached = false;
  for (const h of recs.values()) {
    const rec = h.rec;
    if (rec.closed) continue;
    // A sound player that was never on the page (new Audio()) stays alive
    // as long as it plays; only a picture's element leaving ends it.
    if (!h.v.isConnected && !h.sound) {
      rec.shutdown('element-gone');
      continue;
    }
    // A reel lets go of an element that now shows another clip, so that clip
    // can be recorded too. An ordinary video stays attached and paused (an
    // inline ad): it resumes on the very frame the video comes back, where
    // reattaching would lose about a second.
    // The grace covers the moment mid-swap when the element has no length
    // yet; once the new clip's length is known it is plainly another clip.
    if (rec.pauseReason() === 'other' && rec.session?.key?.reel) {
      h.otherSince ||= Date.now();
      if (Number.isFinite(h.v.duration) || Date.now() - h.otherSince > OTHER_GRACE_MS) {
        rec.shutdown('other');
        detached = true;
        // An album: the player went on to the next track. That one is
        // recorded too, into a file of its own, named after it.
        if (h.sound) following.set(h.v, { size: h.opts?.size || 'source', how: h.opts?.how || null, max: !!rec.wasMax });
      }
    } else {
      h.otherSince = 0;
      if (gaveWay(h)) moveOver(h);
    }
  }
  if (detached) report();
  for (const [v, opts] of following) {
    if (recOf(v) || starting.has(v)) {
      following.delete(v);
      continue;
    }
    // The next track's length is known and it plays: a new recording, fresh.
    if (v.readyState >= 1 && Number.isFinite(v.duration) && !v.paused) {
      following.delete(v);
      startRecording(v, { ...opts, fresh: true, sessionId: null, name: '', file: soundFile(v) });
    }
  }
  if (adEnded) {
    const { v, href, dur, opts, at } = adEnded;
    if (Date.now() - at > AD_AFTER_MS || !v.isConnected || location.href !== href) adEnded = null;
    else if (v.videoWidth && v.duration > dur + 1 && !recOf(v) && !starting.has(v)) {
      adEnded = null;
      startRecording(v, opts);
    }
  }
  const pending = [
    ...wants.filter((w) => !recs.has(w.sessionId)).map((w) => ({ ...w, from: 'want' })),
    ...watching.filter((w) => !recs.has(w.sessionId) && !wants.some((x) => x.sessionId === w.sessionId)).map((w) => ({ ...w, from: 'watch' })),
  ];
  if (!pending.length) return;
  const free = allMedia().filter((v) => v.readyState >= 1 && (v.videoWidth || isAudio(v)) && !recOf(v) && !starting.has(v));
  for (const t of pending) {
    const v = free.find((x) => sameVideo(keyOf(x, { reel: !!t.key?.reel }), t.key) && fpMatches(x, t.fp));
    if (!v) continue;
    free.splice(free.indexOf(v), 1);
    if (t.from === 'watch') watching = watching.filter((w) => w.sessionId !== t.sessionId);
    startRecording(v, { sessionId: t.sessionId, seek: t.seek }).then((rec) => {
      if (rec && t.from === 'watch') send({ to: 'sw', op: 'open-dock' });
    });
  }
}
const ticker = setInterval(tick, 1000);

// A single-page site changes its address without loading a page (YouTube's
// home after a video, a swipe to the next reel): names and links are worked
// out afresh and reported at once, never carried over.
let lastHref = location.href;
const navCheck = setInterval(() => {
  if (retired) {
    clearInterval(navCheck);
    return;
  }
  if (location.href === lastHref) return;
  lastHref = location.href;
  forgetNames();
  report();
}, 400);
// A clip swapped into an element is acted on at once, not at the next tick:
// a reel lets go of the old clip and a returning clip is picked back up
// before more of it plays unrecorded.
let quickAt = 0;
for (const type of ['loadedmetadata', 'playing']) {
  document.addEventListener(
    type,
    (e) => {
      if (retired || !(e.target instanceof HTMLMediaElement) || Date.now() - quickAt < 150) return;
      quickAt = Date.now();
      tick();
    },
    true,
  );
}

// ------------------------------------------------------------ dock

function toggleDock(tabId, forceOpen = false, pill = false) {
  if (!IS_TOP) return;
  if (dock && dock.open) {
    // Still opening (not painted yet): a repeated click must not close it.
    if (!forceOpen && dock.ready) dock.destroy();
    return;
  }
  dock = new DockHost(tabId, { pill });
  hover.dockOpen = true;
  dock.onClose = () => {
    dock = null;
    hover.dockOpen = false;
    sight.hide(true);
  };
}

const bySession = (id) => recs.get(id)?.rec || null;

function reveal(v) {
  const r = v.getBoundingClientRect();
  const box = IS_TOP && dock ? dock.rect() : null;
  let dy = 0;
  if (box) {
    const dockAtTop = box.top + box.height / 2 < innerHeight / 2;
    const freeTop = dockAtTop ? box.bottom + 8 : 8;
    const freeBottom = dockAtTop ? innerHeight - 8 : box.top - 8;
    if (r.top < freeTop || r.bottom > freeBottom) dy = r.top - freeTop;
  } else if (r.top < 0 || r.bottom > innerHeight) {
    dy = r.top - (innerHeight - r.height) / 2;
  }
  if (Math.abs(dy) > 2) window.scrollBy({ top: dy, behavior: 'smooth' });
  setTimeout(() => sight.show(v, { name: nameOf(v), ms: 2600 }), Math.abs(dy) > 2 ? 280 : 0);
}

chrome.runtime.onMessage.addListener((msg, sender, respond) => {
  if (!msg || !msg.type) return false;
  switch (msg.type) {
    case 'toggle-dock':
      toggleDock(msg.tabId);
      break;
    case 'open-dock':
      toggleDock(msg.tabId, true, !!msg.pill);
      break;
    // A call starts recording: the dock would be in its picture.
    case 'hide-dock':
      if (!msg.pill) dock?.destroy();
      else if (dock?.open) dock.minimise();
      else toggleDock(msg.tabId, true, true);
      break;
    case 'scan':
      report();
      for (const h of recs.values()) if (!h.rec.closed) h.rec.emitStatus();
      break;
    case 'record': {
      const v = findVideo(msg.videoId);
      if (v) startRecording(v, { fresh: !!msg.fresh, size: msg.size || 'source', sessionId: msg.sessionId || null, name: msg.name || '', file: msg.file || '', unnamed: !!msg.unnamed, max: !!msg.max, how: msg.how || null });
      break;
    }
    case 'stop': {
      const rec = bySession(msg.sessionId);
      dropWant(msg.sessionId);
      if (rec) rec.stop();
      else send({ to: 'sw', op: 'stop', sessionId: msg.sessionId });
      report();
      break;
    }
    case 'save': {
      const rec = bySession(msg.sessionId);
      const range = msg.range || null;
      // A complete recording saved by hand is finished like the auto-save
      // (a part from Trim never finishes it).
      if (rec) rec.save({ finish: !range && !!rec.summary()?.complete, range });
      else send({ to: 'sw', op: 'save', sessionId: msg.sessionId, range });
      break;
    }
    // Trim is open in the dock: auto-save at 100% waits for it.
    case 'trim-mode': {
      const rec = bySession(msg.sessionId);
      if (rec) {
        rec.holdAuto = !!msg.on;
        rec.emitStatus();
      }
      break;
    }
    // The card's Controls: play or pause the page's own player.
    case 'playpause': {
      const v = bySession(msg.sessionId)?.v || (msg.videoId != null ? findVideo(msg.videoId) : null);
      if (v) {
        if (msg.play) v.play().catch(() => {});
        else v.pause();
      }
      break;
    }
    // Trim's handles and the seek bar: show that moment in the page's own player.
    case 'peek': {
      const rec = bySession(msg.sessionId);
      if (rec) rec.peek(Number(msg.t) || 0);
      else {
        const v = msg.videoId != null ? findVideo(msg.videoId) : null;
        if (v) v.currentTime = Math.max(0, Number(msg.t) || 0);
      }
      break;
    }
    // Re-pass the rough parts (optional). A finished recording comes back
    // onto its video first.
    case 'repass': {
      const rec = bySession(msg.sessionId);
      if (rec) {
        rec.repass();
        break;
      }
      const v = msg.videoId != null ? findVideo(msg.videoId) : null;
      if (v) startRecording(v, { sessionId: msg.sessionId, repass: true }).then((r) => r?.repass());
      break;
    }
    case 'speed':
      bySession(msg.sessionId)?.setRate(msg.rate === 'max' ? 'max' : Number(msg.rate) || 1);
      break;
    case 'seek':
      bySession(msg.sessionId)?.seek(Number(msg.t) || 0);
      break;
    case 'highlight': {
      if (feeds?.picking) break; // a picture of the call is being picked
      const v = msg.videoId != null ? findVideo(msg.videoId) : null;
      if (v) sight.show(v, { name: msg.name || nameOf(v), ms: msg.ms || 4000 });
      else sight.hide();
      break;
    }
    // Phone: an entry held in the dock. Bring its video into view, clear of
    // the dock, and show the sight on it.
    case 'reveal': {
      const v = msg.videoId != null ? findVideo(msg.videoId) : null;
      if (!v) {
        respond({ ok: false });
        return false;
      }
      reveal(v);
      respond({ ok: true });
      return false;
    }
    case 'hover-mode':
      hover.setMode(!!msg.on);
      break;
    case 'feeds':
      respond(feeds ? feeds.on(msg) : { ok: false });
      return false;
    case 'grab':
      hover.grab();
      break;
    case 'release-caught': {
      const v = msg.videoId != null ? findVideo(msg.videoId) : null;
      if (v) hover.release(v);
      else if (msg.all) hover.clear();
      break;
    }
    case 'dock-state':
      hover.dockOpen = !!msg.open;
      break;
    case 'thumbs':
      respond(thumbsFor(msg.ids || []));
      return false;
    // The dock's "Images on this page", and its Save.
    case 'images':
      respond({ images: images.list() });
      return false;
    case 'images-save':
      images
        .items(msg.ids || [])
        .then((items) => saveImages(items, !!msg.multi))
        .then(
          (r) => respond(r),
          (e) => respond({ error: String(e?.message || e) }),
        );
      return true;
    // Trim's "Set to now": the live time of the video the card stands for,
    // read when pressed (a status can be a moment old, or from an element
    // the site has since swapped out).
    case 'now': {
      const v = (msg.videoId != null && findVideo(msg.videoId)) || bySession(msg.sessionId)?.v || null;
      respond({ t: v && Number.isFinite(v.currentTime) ? v.currentTime : null });
      return false;
    }
    case 'resume-watch':
      for (const s of msg.sessions || []) {
        const sessionId = s.sessionId || s.id;
        if (wants.some((w) => w.sessionId === sessionId)) continue;
        const entry = { sessionId, key: s.key, fp: s.fp || null, seek: s.seek ?? null };
        watching = [...watching.filter((w) => w.sessionId !== sessionId), entry];
      }
      tick();
      break;
    case 'forget':
      dropWant(msg.sessionId);
      break;
    default:
      break;
  }
  return false;
});
