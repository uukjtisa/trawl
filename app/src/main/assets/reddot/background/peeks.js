// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// First frames for the dock's "Also found" list: asked for while the list is
// open, two at a time, each stream once. The reading itself is the sink's
// (sink/peek.js), with the page's address as Referer like a copy of it.

import { sinkInTab } from './caps.js';
import { ensureSink } from './state.js';
import { sendReferrer, dropRules } from './net.js';
import { howToFetch } from './manifests.js';

const AT_ONCE = 2;
const KEEP = 200;
const done = new Map(); // copy key -> what was found, newest last
const asked = new Map(); // copy key -> its promise
const queue = [];
let running = 0;

export function peek(cand, page) {
  if (done.has(cand.key)) return done.get(cand.key);
  if (!asked.has(cand.key)) asked.set(cand.key, turn(() => read(cand, page)).finally(() => asked.delete(cand.key)));
  return asked.get(cand.key);
}

function turn(fn) {
  return new Promise((resolve) => {
    queue.push(() => fn().then(resolve, (e) => resolve({ media: null, why: String(e?.message || e) })));
    next();
  });
}

function next() {
  while (running < AT_ONCE && queue.length) {
    running += 1;
    queue.shift()().finally(() => {
      running -= 1;
      next();
    });
  }
}

async function read(cand, page) {
  // Without an offscreen document the sink is a tab: none is opened for this.
  if (sinkInTab()) return { media: null, why: 'no page to read it in' };
  let { url } = cand;
  let urls = [url];
  if (cand.kind === 'file') {
    const how = await howToFetch(url, page);
    if (how.way === 'none') return keep(cand.key, { media: null, why: how.why });
    ({ url, urls } = how);
  }
  const rule = await sendReferrer(urls, page, 'look').catch(() => null);
  try {
    await ensureSink();
    const facts = await chrome.runtime.sendMessage({ to: 'sink', op: 'peek', url, kind: cand.kind });
    return keep(cand.key, facts || { media: null });
  } finally {
    dropRules([rule]);
  }
}

function keep(key, facts) {
  done.set(key, facts);
  if (done.size > KEEP) done.delete(done.keys().next().value);
  return facts;
}
