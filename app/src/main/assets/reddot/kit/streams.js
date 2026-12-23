// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// From everything a page requested to the copies worth offering. A player
// asks for a master playlist, then for the picture and the sound of it as
// separate playlists; some sites serve the two as separate files. Offered
// as they come, the halves look like more copies, and saving one gives a
// video without sound. Here the halves go under their master, and halves
// whose master was never seen are joined back together.

const EDGE = 1; // s: the picture and the sound of one clip differ a little

const shares = (a, b) => (a.ids || []).some((t) => (b.ids || []).includes(t));

// The same clip, as far as the addresses can tell.
export function sameMedia(a, b) {
  if (a.mid || b.mid) return a.mid === b.mid;
  return shares(a, b);
}

// Two rows become one: what is known to be playing either plays the one kept.
const also = (kept, c) => {
  if (c.played?.length) kept.played = [...new Set([...(kept.played || []), ...c.played])];
  kept.gone = !!kept.gone && !!c.gone && !kept.played?.length;
};

const near = (a, b) => !a.duration || !b.duration || Math.abs(a.duration - b.duration) <= EDGE;

// list: probed entries { key, url, kind, ok, height, duration, mid, ids,
// master, parts: [keys of what it is made of], video, audio (true, false or
// null when unknown), at }.
// Returns the copies to offer; `sound` says whether the copy has any, and
// `sure` whether that is the site's own word (a full manifest) rather than
// "its sound was not found".
export function foldStreams(list) {
  const under = new Set(list.flatMap((c) => c.parts || []));
  const top = list.filter((c) => !under.has(c.key));
  const whole = [];
  const pictures = [];
  const sounds = [];
  for (const c of top) {
    if (/^(piece|part|text)$/.test(c.why || '')) continue;
    if (!c.ok || c.master || c.own || c.kind === 'dash') whole.push({ ...c, sound: c.audio ?? null, sure: true });
    else if (c.video === false && c.audio === false) continue;
    else if (c.video === false) sounds.push(c);
    else if (c.audio === false) pictures.push(c);
    else whole.push({ ...c, sound: c.audio ?? null, sure: true });
  }
  // One picture per clip: the tallest. A clip that is offered whole needs no
  // halves.
  pictures.sort((a, b) => (b.height || 0) - (a.height || 0) || (b.bitrate || 0) - (a.bitrate || 0) || (b.at || 0) - (a.at || 0));
  const done = [];
  for (const p of pictures) {
    const had = whole.find((w) => w.ok && sameMedia(w, p) && near(w, p)) || done.find((d) => sameMedia(d, p) && near(d, p));
    if (had) {
      also(had, p);
      continue;
    }
    const s = sounds
      .filter((x) => x.kind === p.kind && sameMedia(x, p) && near(x, p))
      .sort((a, b) => (b.bitrate || 0) - (a.bitrate || 0) || (b.at || 0) - (a.at || 0))[0];
    done.push(s ? { ...p, audioUrl: s.url, sound: true, sure: true } : { ...p, sound: false, sure: false });
  }
  // The same stream under two addresses (a player that asks for its master
  // in two flavours): one row.
  const out = [];
  for (const c of [...whole, ...done]) {
    const twin = c.ok && c.mid && out.find((o) => o.ok && o.mid === c.mid && o.kind === c.kind && (o.height || 0) === (c.height || 0) && near(o, c));
    if (twin) {
      also(twin, c);
      continue;
    }
    out.push(c);
  }
  return out;
}

const folderOf = (url) => String(url).replace(/[?#].*$/, '').replace(/[^/]*$/, '');
const nameOf = (url) => String(url).replace(/[?#].*$/, '').split('/').pop();

// What folding left out and is still worth showing apart (the dock's "Also
// found"), never as a video's own copy (ok stays false):
//   loose: 'sound'  a sound track no picture was found for
//   loose: 'maybe'  named like a video, unreadable as one, and not plainly
//                   text or a part of a stream; one per folder and name
export function looseEnds(list, whole) {
  const ok = whole.filter((c) => c.ok);
  const under = new Set(list.flatMap((c) => c.parts || []));
  const used = new Set(whole.flatMap((c) => [c.url, c.audioUrl]));
  const out = [];
  for (const c of list) {
    if (!c.ok || under.has(c.key) || used.has(c.url) || c.video !== false || c.audio !== true) continue;
    if ([...ok, ...out].some((w) => sameMedia(w, c) && (w.mid || w.ids?.length) && near(w, c))) continue;
    out.push({ ...c, ok: false, loose: 'sound', sound: true });
  }
  const folders = new Set(ok.map((c) => folderOf(c.url)));
  const names = new Set();
  for (const c of [...list].sort((a, b) => (b.at || 0) - (a.at || 0))) {
    if (c.ok || under.has(c.key) || !/^(piece|not a manifest)$/.test(c.why || '') || folders.has(folderOf(c.url)) || names.has(nameOf(c.url))) continue;
    if (c.mid && ok.some((w) => w.mid === c.mid)) continue;
    folders.add(folderOf(c.url));
    names.add(nameOf(c.url));
    out.push({ ...c, loose: 'maybe' });
  }
  return out;
}
