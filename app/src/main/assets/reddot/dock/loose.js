// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// "Also found": the direct copies no video could be matched to. Each is
// shown with its first frame, so the user can tell what it is, and says what
// is off about it: no sound, only sound, or perhaps no video at all.

const SHOWN = 6; // newest first; the rest behind "Show all"

const hostOf = (url) => {
  try {
    return new URL(url).hostname;
  } catch {
    return '';
  }
};
const fileOf = (url) => {
  try {
    return decodeURIComponent(new URL(url).pathname.split('/').filter(Boolean).pop() || '') || hostOf(url);
  } catch {
    return hostOf(url);
  }
};

// ui: the dock's own helpers and rows, so a copy from here looks and behaves
// like a copy from a card.
export function createLoose(S, ui) {
  const { $, el, setText, show, clock, keyedChildren, makeJobRow, updateJobRow, jobsFor, runningCopy, startCopy, toSw, render } = ui;
  const seen = new Map(); // copy key -> first frame and facts, or 'asked'
  const cards = new Map(); // copy key -> the card-like thing its save belongs to
  let chosen = null; // open or folded, once the user has said so
  let auto = null; // else decided when the list first has something in it
  let all = false;
  let order = [];

  const isOpen = () => chosen ?? !!auto;

  $('looseHead').onclick = () => {
    chosen = !isOpen();
    render();
  };
  $('looseAll').onclick = () => {
    all = !all;
    render();
  };

  // What is known of one: the site's own answer first, then what its first
  // frame told.
  function facts(x) {
    const p = seen.get(x.key);
    const known = p && p !== 'asked' ? p : {};
    const maybe = known.media === true ? false : x.loose === 'maybe' || known.media === false;
    const sound = !maybe && (x.loose === 'sound' || (known.media && known.video === false));
    const len = x.duration || known.duration || 0;
    const tall = Math.min(x.width || known.width || 0, x.height || known.height || 0) || x.height || 0;
    const label = x.label || (known.media && known.video && tall ? `MP4 ${tall}p` : '');
    const title = [len ? clock(len) : '', sound ? '' : label].filter(Boolean).join(' · ') || (sound ? 'Sound' : fileOf(x.url));
    const pill = maybe ? ['maybe', 'MAY NOT BE A VIDEO'] : sound ? ['', 'SOUND ONLY'] : x.sound === false ? ['', 'NO SOUND'] : null;
    return { maybe, sound, len, width: x.width || known.width || 0, height: tall, title, pill, thumb: known.thumb || '', glyph: maybe ? '?' : sound ? '♪' : '▶' };
  }

  function cardOf(x) {
    const f = facts(x);
    const c = cards.get(x.key) || { key: `x:${x.key}`, v: null, frameId: x.frameId ?? 0 };
    // No video to take a name from: its file is named like any unnamed one
    // (site, date, time, length), and the time is when it was found.
    Object.assign(c, { detected: 'Found copy', unnamed: true, thumb: f.thumb, facts: { src: x.key, duration: f.len || null, width: f.width || f.height, height: f.height }, cands: [{ ...x, ok: true, kind: x.kind === 'hls' || x.kind === 'dash' ? x.kind : 'file', loose: f.sound ? 'sound' : null }] });
    cards.set(x.key, c);
    return c;
  }

  function ask(rows) {
    for (const { x } of rows) {
      if (seen.has(x.key)) continue;
      seen.set(x.key, 'asked');
      const referrer = S.frames.get(x.frameId)?.frameUrl || S.frames.get(0)?.frameUrl || '';
      toSw({ op: 'peek', candidate: { key: x.key, url: x.url, kind: x.kind }, referrer }).then(
        (p) => {
          seen.set(x.key, p || {});
          render();
        },
        () => seen.delete(x.key), // the worker restarted: asked again next time
      );
    }
  }

  function makeRow() {
    const li = el('li', { className: 'ur' });
    li.img = el('img', { className: 'thumb', alt: '' });
    li.ph = el('span', { className: 'thumb q' });
    li.name = el('div', { className: 'name' });
    li.pill = el('span', { className: 'pill' });
    li.host = el('span', { className: 'sub' });
    li.go = el('button', { className: 'btn small' });
    li.jobs = el('div', { className: 'jobs' });
    li.go.onclick = () => startCopy(li.card, li.card.cands[0]);
    li.append(el('div', { className: 'ur-top' }, li.img, li.ph, el('div', { className: 'meta' }, li.name, el('div', { className: 'why' }, li.pill, li.host)), li.go), li.jobs);
    return li;
  }

  function updateRow(li, { x }) {
    const f = facts(x);
    const c = cardOf(x);
    li.card = c;
    setText(li.name, f.title);
    li.title = `${hostOf(x.url)}\n${fileOf(x.url)}`;
    if (f.thumb && li.img.getAttribute('src') !== f.thumb) li.img.src = f.thumb;
    show(li.img, !!f.thumb);
    show(li.ph, !f.thumb);
    setText(li.ph, f.glyph);
    show(li.pill, !!f.pill);
    if (f.pill) {
      li.pill.className = `pill ${f.pill[0]}`;
      setText(li.pill, f.pill[1]);
    }
    setText(li.host, hostOf(x.url));
    setText(li.go, f.maybe ? 'Try it' : 'Download');
    const jobs = jobsFor(c);
    show(li.go, !runningCopy(x.key));
    show(li.jobs, jobs.length > 0);
    keyedChildren(li.jobs, jobs.map((j) => ({ key: j.jobId, j })), makeJobRow, (node, r) => updateJobRow(node, r.j, c));
  }

  // list: the copies left over (kit/match.js leftOver). matched: the open
  // card's video already has a copy of its own.
  return function renderLoose(list, matched) {
    const rows = list.map((x) => ({ key: x.key, x }));
    // One being copied stays, even when the page has moved on.
    for (const [key, c] of cards) {
      if (rows.some((r) => r.key === key)) continue;
      if (runningCopy(key) && !S.model.list.some((m) => m.cands.some((y) => y.key === key))) rows.push({ key, x: c.cands[0] });
      else cards.delete(key);
    }
    const box = $('loose');
    show(box, rows.length > 0);
    if (!rows.length) {
      auto = null;
      order = [];
      return;
    }
    if (auto == null) auto = !matched;
    const open = isOpen();
    box.classList.toggle('open', open);
    $('looseHead').setAttribute('aria-expanded', String(open));
    setText($('looseN'), `· ${rows.length}`);
    // Nothing moves under the pointer: a new row waits until it has left.
    if (order.length && $('looseList').matches(':hover')) {
      const at = (r) => (order.includes(r.key) ? order.indexOf(r.key) : Infinity);
      rows.sort((a, b) => at(a) - at(b));
    }
    order = rows.map((r) => r.key);
    const shown = all ? rows : rows.slice(0, SHOWN);
    show($('looseAll'), rows.length > SHOWN);
    setText($('looseAll'), all ? 'Show fewer' : `Show all ${rows.length}`);
    if (!open) return;
    keyedChildren($('looseList'), shown, makeRow, updateRow);
    if (!S.asleep) ask(shown);
  };
}
