// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Every setting the hub's Settings page shows, with its default, kept in
// chrome.storage.local under one key. Any context (page agent, dock, hub,
// worker, sink) reads them with getSettings() and hears changes with
// onSettings(). Writes go through setSetting(path, value), which merges, so
// two pages changing different settings never undo each other.

import { cleanParts } from './names.js';
import { tokens } from './tokens.js';

export const DEFAULTS = {
  save: {
    auto: true, // save by itself when a recording has every second
    ask: false, // the browser's Save as dialog for each file (PC)
    folder: null, // label of the folder picked with Choose folder (PC), or null for Downloads > RedDot
    phFolder: 'RedDot', // the folder inside Downloads (phones, and the PC fallback name)
    // File name parts, in order (kit/names.js): for videos with a name, for
    // videos without one, for sound (Artist - Title) and for images.
    named: ['name'],
    unnamed: ['site', 'date', 'time', 'length'],
    audio: ['artist', 'name'],
    image: ['name'],
  },
  // Sound and images (Settings, Audio & images). Sound comes as the site sent
  // it (M4A, MP3 or Opus) unless MP3 is picked; images as their exact bytes
  // unless PNG or JPG is.
  media: {
    sound: 'src', // src | mp3
    cover: true, // the cover inside a sound file
    coverFile: false, // and saved beside it as .jpg (off: one file, everything in it)
    square: true, // wide thumbnails cropped to their middle square
    tags: true, // title, artist, album and page link in sound files
    videoTags: true, // title, uploader, page link and cover in video files
    image: 'original', // original | png | jpg
    imageTags: true, // page link and title in each saved image
  },
  rec: {
    size: 'source', // default output size
    sound: true,
    background: true, // keep recording in background tabs (PC)
    mute: 'bg', // off | bg (in the background) | all (always)
    handMute: 'keep', // a tab muted with the dock's button after its recording: keep | unmute
  },
  dock: {
    autoOpen: false,
    startMin: false,
    direct: true, // show direct copies
    seek: true, // a seek bar and Controls on every card, not only while recording
    motion: 'full', // full | reduced | off
    size: 'normal', // compact | normal | large
    surf: 'glass', // glass | solid
    corn: 14, // corner radius
  },
  // Live calls (PC). agreed: when "I agree" was pressed, once ever. country:
  // '' until picked, then it is guessed (kit/consent.js).
  call: { notice: true, mic: false, folder: null, country: '', size: '1080', agreed: 0, hide: false, follow: true },
  hover: { hold: true, auto: true },
  store: { history: true, keepDays: 14 },
  look: { theme: 'dark', palette: 'sight', own: tokens.ownAccent },
  hl: { style: 'sight', anim: 'lock', col: 'accent', own: tokens.ownHighlight, thick: 3, click: 'pick', dim: false, dash: true },
  upd: { auto: true },
};

const KEY = 'settings';
const isObj = (x) => x && typeof x === 'object' && !Array.isArray(x);

function merge(base, over) {
  const out = { ...base };
  if (!isObj(over)) return out;
  for (const [k, v] of Object.entries(over)) {
    if (!(k in base)) continue;
    out[k] = isObj(base[k]) ? merge(base[k], v) : v;
  }
  return out;
}

export function withDefaults(stored) {
  const out = merge(DEFAULTS, stored || {});
  // Before 1.2.14 the file name was a switch: name, name + site, name + date.
  const old = stored?.save?.fileName;
  if (!Array.isArray(stored?.save?.named) && (old === 's' || old === 'd')) out.save.named = ['name', old === 's' ? 'site' : 'date'];
  out.save.named = cleanParts(out.save.named, true);
  out.save.unnamed = cleanParts(out.save.unnamed, false);
  out.save.audio = cleanParts(out.save.audio, 'audio');
  out.save.image = cleanParts(out.save.image, 'image');
  return out;
}

// The sink is an offscreen document, and those get chrome.runtime only: no
// chrome.storage. It asks the worker for what is stored. (Reading storage
// there threw, and every setting the sink used was silently its default:
// Save to, Ask where, the Calls folder, all of Audio & images.)
export async function getSettings() {
  try {
    if (!globalThis.chrome?.storage?.local) return withDefaults(await chrome.runtime.sendMessage({ to: 'sw', op: 'settings' }));
    const got = await chrome.storage.local.get(KEY);
    return withDefaults(got[KEY]);
  } catch {
    return withDefaults(null);
  }
}

// setSetting('hl.style', 'ring') or setSetting('dock', { size: 'large' }).
let chain = Promise.resolve();
export function setSetting(path, value) {
  chain = chain.then(async () => {
    const got = await chrome.storage.local.get(KEY);
    const cur = isObj(got[KEY]) ? got[KEY] : {};
    const parts = path.split('.');
    let node = cur;
    for (const p of parts.slice(0, -1)) {
      if (!isObj(node[p])) node[p] = {};
      node = node[p];
    }
    const last = parts[parts.length - 1];
    node[last] = isObj(value) && isObj(node[last]) ? { ...node[last], ...value } : value;
    await chrome.storage.local.set({ [KEY]: cur });
  });
  return chain;
}

export async function resetSettings(path) {
  const got = await chrome.storage.local.get(KEY);
  const cur = isObj(got[KEY]) ? got[KEY] : {};
  if (path) delete cur[path];
  await chrome.storage.local.set({ [KEY]: path ? cur : {} });
}

export function onSettings(cb) {
  const fn = (changes, area) => {
    if (area === 'local' && changes[KEY]) cb(withDefaults(changes[KEY].newValue));
  };
  try {
    chrome.storage.onChanged.addListener(fn);
  } catch {
    /* no extension context */
  }
  return () => chrome.storage.onChanged.removeListener(fn);
}

export const get = (s, path) => path.split('.').reduce((n, p) => (n == null ? n : n[p]), s);
