// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The saves going on right now, in every tab: files being built from a
// recording and direct copies being downloaded. The dock lists them in its
// Processing strip and the hub on its Active tab, each on a row of its own,
// so one whose video has left the page is never lost from sight. Both build
// their rows here.

export const ENDED = new Set(['saved', 'error', 'cancelled', 'skipped']);
export const running = (j) => !!j?.phase && !ENDED.has(j.phase);
// A finished one stays this long, then it is in History; a failed one stays
// until it is tried again or dismissed.
const SAVED_SHOW_MS = 60000;

// Which saves are listed now: running ones in the order they began, then
// the failed ones, then those just saved.
export function processing(jobs, now = Date.now()) {
  const rank = (j) => (running(j) ? 0 : j.phase === 'error' ? 1 : 2);
  return [...jobs]
    .filter((j) => running(j) || j.phase === 'error' || (j.phase === 'saved' && now - (j.at || j.seenAt || 0) < SAVED_SHOW_MS))
    .sort((a, b) => rank(a) - rank(b) || (a.started || 0) - (b.started || 0) || (a.jobId < b.jobId ? -1 : 1));
}

// How far along it is, 0 to 1; null while there is nothing to measure.
export function shareOf(j) {
  const p = j.phase === 'writing' ? j.wpct : j.phase === 'building' || j.phase === 'downloading' ? j.pct : null;
  return Number.isFinite(p) ? Math.min(1, Math.max(0, p)) : null;
}

export const size = (n) => (n >= 1e9 ? `${(n / 1e9).toFixed(1)} GB` : n >= 1e7 ? `${Math.round(n / 1e6)} MB` : `${Math.max(0.1, n / 1e6).toFixed(1)} MB`);

// What it is doing, in a few words. still: seconds without progress, once
// that is long enough to say.
export function stateOf(j, still = 0) {
  if (j.phase === 'saved') return `✓ Saved${j.partial ? ' (partial)' : ''}${j.bytes ? ` · ${size(j.bytes)}` : ''}`;
  if (j.phase === 'error') return `Failed: ${j.message || 'unknown error'}`;
  if (j.phase === 'cancelled') return 'Cancelled';
  if (j.phase === 'waiting') return waitingText(j);
  if (still) return `Not moving for ${still} s`;
  if (j.phase === 'writing') return 'Writing the file';
  if (j.phase === 'start') return 'Starting';
  return j.direct ? 'Downloading' : j.kind === 'part' ? 'Building the part' : 'Building MP4';
}

// A save waiting its turn (kit/room.js): how many go before it, and why.
export function waitingText(j) {
  if (j.group) return 'Waiting: too big for one file in a private window';
  const turn = j.ahead > 0 ? `Waiting: ${j.ahead} save${j.ahead > 1 ? 's' : ''} ahead` : 'Waiting its turn';
  return j.waitWhy === 'private' ? `${turn} · a private window builds big files one at a time` : turn;
}
// On a waiting row: why big saves take turns.
export const TURNS = 'Big files are built and downloaded a couple at a time (one at a time on a phone), so the browser keeps up. Small ones go side by side.';
// On a row of a save made in parts.
export const IN_PARTS = 'Too big for one file in a private window, so it is saved in parts. Long recordings are safer in a normal window.';

const nameOf = (j) => j.name || j.title || (j.direct ? 'Direct copy' : 'Recording');

const X = '<svg viewBox="0 0 14 14" width="11" height="11" stroke="currentColor" stroke-width="1.8" fill="none"><path d="M3.5 3.5l7 7M10.5 3.5l-7 7"/></svg>';

// One row. It is made once and updated in place, so a press never lands on
// a button that was just replaced. act(what, job): cancel, again, show, drop.
function makeRow(act) {
  const add = (tag, cls, parent) => {
    const n = document.createElement(tag);
    n.className = cls;
    parent?.append(n);
    return n;
  };
  const row = add('div', 'prow');
  row.shot = add('span', 'pshot', row);
  const meta = add('div', 'pmeta', row);
  const top = add('div', 'ptop', meta);
  row.name = add('b', 'pname', top);
  row.site = add('span', 'psite', top);
  row.pct = add('span', 'pct', top);
  const line = add('div', 'pline', meta);
  row.what = add('span', 'pwhat', line);
  row.bar = add('div', 'jbar', line);
  add('i', '', row.bar);
  row.btn = add('button', 'btn small', line);
  row.drop = add('button', 'icon pdrop', line);
  row.drop.innerHTML = X;
  row.drop.title = 'Dismiss';
  row.btn.onclick = () => row.act && act(row.act, row.job);
  row.drop.onclick = () => act('drop', row.job);
  return row;
}

const put = (node, text) => {
  if (node.textContent !== text) node.textContent = text;
};

function updateRow(row, j, { still = 0, site = '', thumb = '' } = {}) {
  row.job = j;
  const on = running(j);
  const share = shareOf(j);
  row.className = `prow${still ? ' stuck' : ''}${j.phase === 'saved' ? ' done' : ''}${j.phase === 'error' ? ' failed' : ''}`;
  put(row.name, nameOf(j));
  row.name.title = nameOf(j);
  put(row.site, site);
  row.site.hidden = !site;
  put(row.pct, on && share != null ? `${Math.round(share * 100)}%` : '');
  put(row.what, stateOf(j, still));
  row.what.title = j.phase === 'error' ? stateOf(j) : j.group ? IN_PARTS : j.phase === 'waiting' ? TURNS : '';
  row.bar.hidden = !on || j.phase === 'waiting';
  row.bar.classList.toggle('busy', on && share == null);
  row.bar.firstChild.style.width = `${Math.max(2, Math.round((share || 0) * 100))}%`;
  const pic = j.thumb || thumb || '';
  if (row.shot.dataset.src !== pic) {
    row.shot.dataset.src = pic;
    row.shot.style.backgroundImage = pic ? `url("${pic.replace(/"/g, '%22')}")` : '';
  }
  row.act = on ? 'cancel' : j.phase === 'error' && j.again ? 'again' : j.phase === 'saved' && j.downloadId != null ? 'show' : '';
  put(row.btn, { cancel: 'Cancel', again: 'Try again', show: 'Show' }[row.act] || '');
  row.btn.hidden = !row.act;
  row.drop.hidden = j.phase !== 'error';
}

// Fills box with a row per save. about(j): { still, site, thumb } of each.
export function paintRows(box, jobs, act, about = () => ({})) {
  const ids = new Set(jobs.map((j) => j.jobId));
  for (const n of [...box.children]) if (!ids.has(n.dataset.job)) n.remove();
  let prev = null;
  for (const j of jobs) {
    let row = [...box.children].find((n) => n.dataset.job === j.jobId);
    if (!row) {
      row = makeRow(act);
      row.dataset.job = j.jobId;
    }
    const slot = prev ? prev.nextSibling : box.firstChild;
    if (slot !== row) box.insertBefore(row, slot);
    updateRow(row, j, about(j));
    prev = row;
  }
}

// Since when each save's progress has stood still, from one look to the next.
export function watchStill(limitMs) {
  const seen = new Map();
  return (j, now = Date.now()) => {
    if (!running(j) || j.phase === 'writing' || j.phase === 'waiting') {
      seen.delete(j.jobId);
      return 0;
    }
    const at = `${j.phase}|${j.pct}`;
    const was = seen.get(j.jobId);
    if (!was || was.at !== at) {
      seen.set(j.jobId, { at, since: now });
      return 0;
    }
    const ms = now - was.since;
    return ms > limitMs ? Math.round(ms / 1000) : 0;
  };
}
