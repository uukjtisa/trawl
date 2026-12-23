// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// "Images on this page": every frame's images (content/images.js), biggest
// first, as square tiles with their real size. Folded on a page with players
// (the videos come first there), open on a page of pictures. Icons and
// avatars under 150 px wait behind "+N small". Nothing is picked: a tile is
// its own save button (↓, then a turning ring, then ✓), and Download all, at
// the top, saves every tile shown. The sink saves the original of each; all
// of them go into a folder of the page's own, one goes into the folder itself
// (sink/images.js).

const ASK_OPEN_MS = 2000; // the list is asked for this often while it is open
const ASK_FOLDED_MS = 6000; // and this often folded (the count still shows)

const pad = (n) => String(n).padStart(2, '0');
const today = (d = new Date()) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
const KIND_TAG = { bg: 'BG', svg: 'SVG', canvas: 'CANVAS' };

// ui: the dock's helpers.
export function createImages(S, ui) {
  const { $, el, setText, show, keyedChildren, toast, render, siteOf, tabId } = ui;
  const byFrame = new Map(); // frameId -> [image]
  const saving = new Map(); // `${frameId}:${id}` -> { jobId, at }, until its save ends
  const done = new Set(); // tiles saved while this page is open: their ✓ stays
  let chosen = null; // open or folded, once the user has said so
  let small = false;
  let askedAt = 0;
  let asking = false;
  let savingAll = false;

  const isOpen = () => chosen ?? !(S.model?.list.length > 0);
  const keyOf = (x) => `${x.frameId}:${x.id}`;

  $('imgsHead').onclick = () => {
    chosen = !isOpen();
    askedAt = 0;
    render();
  };
  $('iSmall').onclick = () => {
    small = !small;
    render();
  };
  $('iAll').onclick = () => save(shown(), true);

  async function ask() {
    if (asking) return;
    asking = true;
    askedAt = Date.now();
    try {
      const frames = [...S.frames.keys()];
      const got = await Promise.all(frames.map((frameId) => chrome.tabs.sendMessage(tabId, { type: 'images' }, { frameId }).catch(() => null)));
      frames.forEach((frameId, i) => {
        if (got[i]?.images) byFrame.set(frameId, got[i].images.map((x) => ({ ...x, frameId })));
      });
      for (const f of [...byFrame.keys()]) if (!S.frames.has(f)) byFrame.delete(f);
    } finally {
      asking = false;
    }
    render();
  }

  // The same picture in two frames (or as an <img> and a background) once.
  function everything() {
    const seen = new Set();
    const out = [];
    for (const list of byFrame.values()) {
      for (const x of list) {
        if (seen.has(x.key)) continue;
        seen.add(x.key);
        out.push(x);
      }
    }
    return out.sort((a, b) => b.w * b.h - a.w * a.h);
  }
  const shown = () => everything().filter((x) => small || !x.small);

  function makeTile() {
    const b = el('button', { className: 'itile', type: 'button' });
    b.append(el('span', { className: 'ipic' }), el('span', { className: 'iget', ariaHidden: 'true' }));
    b.onclick = () => {
      const x = everything().find((y) => keyOf(y) === b.dataset.key);
      if (x) save([x]);
    };
    return b;
  }

  // A save ends when its row in the jobs says so. One that never got a row
  // (the page went away under it) lets its tiles go after a while.
  function settle() {
    for (const [k, { jobId, at }] of saving) {
      const j = jobId ? S.jobs.get(jobId) : null;
      if (j?.phase === 'saved') {
        saving.delete(k);
        done.add(k);
      } else if (j?.phase === 'error' || j?.phase === 'cancelled' || (!j && Date.now() - at > 30000)) saving.delete(k);
    }
  }

  function updateTile(b, x) {
    const k = keyOf(x);
    b.dataset.key = k;
    const busy = saving.has(k);
    const got = !busy && done.has(k);
    b.classList.toggle('busy', busy);
    b.classList.toggle('done', got);
    b.classList.toggle('small', !!x.small);
    b.classList.toggle('svg', x.kind === 'svg');
    const size = x.w && x.h ? `${x.w}×${x.h}` : '';
    const what = [x.name, size].filter(Boolean).join(' · ') || 'Image';
    b.title = busy ? `Saving · ${what}` : got ? `Saved · ${what} · click to save it again` : `Save · ${what}`;
    b.setAttribute('aria-label', b.title);
    const pic = b.querySelector('.ipic');
    if (pic.dataset.src !== (x.thumb || '')) {
      pic.dataset.src = x.thumb || '';
      pic.style.backgroundImage = x.thumb ? `url(${JSON.stringify(x.thumb)})` : '';
    }
    const tag = KIND_TAG[x.kind] || '';
    let kind = b.querySelector('.ikind');
    if (tag && !kind) b.append((kind = el('span', { className: 'ikind' })));
    if (kind) {
      setText(kind, tag);
      show(kind, !!tag);
    }
    let sz = b.querySelector('.isz');
    if (!sz) b.append((sz = el('span', { className: 'isz' })));
    setText(sz, size);
    show(sz, !!size);
  }

  // list: the images to save; all: Download all (into the page's folder when
  // there are several). A tile already saving is not asked twice.
  async function save(list, all = false) {
    const want = list.filter((x) => !saving.has(keyOf(x)));
    if (!want.length || (all && savingAll)) return;
    const at = Date.now();
    for (const x of want) saving.set(keyOf(x), { jobId: null, at });
    if (all) savingAll = true;
    render();
    const multi = all && want.length > 1;
    const frames = new Map();
    for (const x of want) frames.set(x.frameId, [...(frames.get(x.frameId) || []), x]);
    try {
      await Promise.all(
        [...frames].map(async ([frameId, xs]) => {
          const r = await chrome.tabs.sendMessage(tabId, { type: 'images-save', ids: xs.map((x) => x.id), multi }, { frameId }).catch((e) => ({ error: String(e?.message || e) }));
          for (const x of xs) r?.jobId ? saving.set(keyOf(x), { jobId: r.jobId, at }) : saving.delete(keyOf(x));
          if (!r?.jobId) toast(r?.error || 'RedDot could not save that image.');
        }),
      );
    } finally {
      if (all) savingAll = false;
      render();
    }
  }

  return function renderImages() {
    const box = $('imgs');
    const all = everything();
    const big = all.filter((x) => !x.small);
    const open = isOpen();
    if (!S.asleep && Date.now() - askedAt > (open ? ASK_OPEN_MS : ASK_FOLDED_MS)) ask();
    show(box, all.length > 0);
    if (!all.length) return;
    box.classList.toggle('open', open);
    $('imgsHead').setAttribute('aria-expanded', String(open));
    setText($('imgsN'), `· ${big.length || all.length}`);
    settle();
    const smalls = all.length - big.length;
    show($('iSmall'), smalls > 0);
    setText($('iSmall'), small ? 'Hide small' : `+ ${smalls} small`);
    $('igrid').classList.toggle('small', small);
    if (!open) return;
    keyedChildren($('igrid'), all.map((x) => ({ ...x, key: keyOf(x) })), makeTile, updateTile);
    const n = shown().length;
    const each = $('iAll');
    each.disabled = !n || savingAll;
    setText(each, savingAll ? 'Saving…' : `↓ Download all ${n}`);
    const conv = S.settings.media?.image;
    const how = conv === 'png' ? 'WebP and AVIF as PNG' : conv === 'jpg' ? 'WebP and AVIF as JPG' : 'as sent';
    const folder = S.settings.save.folder || S.settings.save.phFolder || 'RedDot';
    const site = siteOf(S.frames.get(0)?.frameUrl || '') || 'this page';
    $('iTo').replaceChildren('All go to ', el('b', { textContent: `${folder} › ${site} ${today()}` }), ', one to ', el('b', { textContent: folder }), ` · the original of each, ${how}`);
  };
}
