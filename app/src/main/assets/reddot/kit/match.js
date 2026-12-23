// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Which video a direct copy belongs to. A feed loads the streams of every
// clip you scroll past, so "some stream of this page" says nothing: each
// copy has to prove it belongs to the video it is offered under, and one
// that cannot is not offered at all. From the strongest proof down:
//
//   3  it is the address the video is playing, or the file whose frames its
//      player was given (kit/print.js)
//   2  the video's own addresses (poster, link, player) carry the clip's id
//   1  same length, same picture shape, and loaded before the video was
//      ready; the nearest length wins. Never a plain file known to be another
//      one than the player's: clips of a feed are often of nearly one length
//   0  the page has one video and nothing speaks against it

import { otherClip } from './media-id.js';
import { printKey } from './print.js';
import { sameMedia } from './streams.js';

// How far a stream's own length may be from what the video reports.
// Measured on real pages: X 0.00, Pinterest 0.00, Instagram 0.04, TikTok
// 0.13 to 0.16. Feeds are full of clips of nearly one length, so there it is
// tight; a page with a single player can afford more.
const FIT = 0.25;
const FIT_ONE = 1.5;
const SAME_LENGTH = 0.002; // two qualities of one clip agree to the millisecond
const READY_SLACK = 500; // ms

const gap = (v, c) => (v.duration && c.duration ? Math.abs(v.duration - c.duration) : null);

// The picture's shape rules a stream out; its size cannot (the player may
// show any quality).
function shapeDiffers(v, c) {
  const sizes = c.sizes?.length ? c.sizes : c.width && c.height ? [[c.width, c.height]] : [];
  if (!v.width || !v.height || !sizes.length) return false;
  const is = v.width / v.height;
  return sizes.every(([w, h]) => Math.abs(w / h / is - 1) > 0.04);
}

// A video that already has its length has loaded its playlist, so a stream
// first asked for after that is another clip's.
const tooLate = (v, c) => !!v.readyAt && !!c.at && c.at > v.readyAt + READY_SLACK;

const plays = (v, c) => !!c.played?.length && (v.prints || []).some((p) => c.played.includes(printKey(p)));

// A plain file says how long it is to the frame, and several of different
// lengths are several clips, whatever the number of players.
const severalFiles = (cands) => {
  const lengths = cands.filter((c) => c.ok && c.counted && c.duration).map((c) => c.duration);
  return lengths.length > 1 && Math.max(...lengths) - Math.min(...lengths) > FIT;
};

function proof(v, c, one, several) {
  if (c.key === v.srcKey) return { level: 3, off: 0 };
  const d = gap(v, c);
  if (plays(v, c) && (d == null || d <= FIT_ONE)) return { level: 3, off: 0 };
  if (otherClip(v.mid, c.mid)) return null;
  const limit = one && !c.counted ? Math.max(FIT_ONE, (v.duration || 0) * 0.005) : FIT;
  if (c.mid && v.mid === c.mid) return { level: 2, off: 0 };
  const shared = (c.ids || []).filter((t) => v.ids?.includes(t)).length;
  if (shared && (d == null || d <= FIT_ONE)) return { level: 2, off: 0, shared };
  // From here on it is the player's own stream (a blob: address); a video
  // playing a plain address has told us what it plays.
  if (v.srcKind === 'file') return null;
  // Its player was given another file; or that is not known (the page was open
  // before RedDot) and there are several it could be.
  if (c.counted && (v.prints?.length || several)) return null;
  if (d != null) return d <= limit && !shapeDiffers(v, c) && !tooLate(v, c) ? { level: 1, off: d } : null;
  return one && !shapeDiffers(v, c) && (v.srcKind === 'stream' || !c.ok) ? { level: 0, off: 0 } : null;
}

// A copy known to have no sound is only offered when that is how the video
// is: the site's own manifest says so, or it has played without any.
const silentTrap = (v, c) => c.sound === false && (v.sound || !(c.sure || v.quiet));

// videos: every real video of the page, not only the ones with a card, so a
// clip just off screen claims its own stream. { key, frameId, srcKey,
// srcKind, mid, ids, prints, duration, width, height, readyAt, sound, quiet }.
// Returns a Map: video key -> its copies, best first.
export function assignStreams(videos, cands) {
  const out = new Map(videos.map((v) => [v.key, []]));
  const one = videos.length === 1;
  const several = severalFiles(cands);
  const players = videos.filter((v) => v.audio);
  for (const raw of cands) {
    // A stream of sound alone (streams.js looseEnds) is no video's copy, but
    // it is a sound player's: SoundCloud plays every song as an HLS stream
    // of sound alone, as long as the <audio> playing it. Only sound players
    // may take one, on the same proof as any copy.
    const alone = raw.loose === 'sound';
    if (!raw.ok && !alone && raw.why !== 'encrypted' && raw.why !== 'live') continue;
    const c = alone ? { ...raw, ok: true } : raw;
    const pool = alone ? players : videos;
    const inFrame = pool.filter((v) => c.frameId == null || v.frameId === c.frameId);
    let fits = (inFrame.length ? inFrame : pool).map((v) => ({ v, p: proof(v, c, alone ? players.length === 1 : one, several) })).filter((x) => x.p);
    if (!fits.length) continue;
    const best = Math.max(...fits.map((x) => x.p.level));
    fits = fits.filter((x) => x.p.level === best);
    // An id many clips of the page share (an author's) names none of them:
    // the most in common wins.
    const most = Math.max(...fits.map((x) => x.p.shared || 0));
    if (best === 2) fits = fits.filter((x) => (x.p.shared || 0) === most || (c.mid && x.v.mid === c.mid));
    if (best === 1) fits = [fits.sort((a, b) => a.p.off - b.p.off)[0]];
    for (const { v, p } of fits) if (!silentTrap(v, c)) out.get(v.key).push({ c, ...p });
  }
  for (const [key, list] of out) {
    let keep = list;
    if (list.some((x) => x.level >= 2)) {
      keep = list.filter((x) => x.level >= 2);
      const most = Math.max(...keep.map((x) => x.shared || 0));
      keep = keep.filter((x) => x.level === 3 || !x.shared || x.shared === most);
    } else if (!list.some((x) => x.level === 1)) {
      // Nothing to tell them apart by: offered only when they all agree.
      const lengths = list.filter((x) => x.c.ok && x.c.duration).map((x) => x.c.duration);
      if (lengths.length && Math.max(...lengths) - Math.min(...lengths) > FIT_ONE) keep = list.filter((x) => !x.c.ok);
    } else {
      keep = list.filter((x) => x.level === 1).sort((a, b) => a.off - b.off);
      const first = keep[0];
      // Only the nearest clip, in whatever qualities it came. On a page with
      // one player a close fit of another kind (a playlist beside a file) is
      // another source of it; two of one kind are two clips.
      const same = (x) => Math.abs((x.c.duration || 0) - (first.c.duration || 0)) <= SAME_LENGTH || sameMedia(x.c, first.c);
      keep = keep.filter((x) => same(x) || (one && x.c.kind !== first.c.kind && x.off <= Math.max(1, first.off)));
    }
    out.set(
      key,
      keep
        .map((x) => x.c)
        .sort((a, b) => Number(b.ok) - Number(a.ok) || (b.height || 0) - (a.height || 0) || a.key.localeCompare(b.key)),
    );
  }
  return out;
}

// The copies no video was given (the dock's "Also found"): shown apart, so a
// copy that cannot be matched is neither guessed at nor hidden. Not the files
// of clips scrolled past (gone): those are known, and a feed piles them up.
// found: what
// assignStreams returned. Readable ones first, newest first.
export function leftOver(videos, cands, found) {
  const given = [...found.values()].flat();
  const keys = new Set([...given.map((c) => c.key), ...videos.map((v) => v.srcKey).filter(Boolean)]);
  const clips = new Set([...given.filter((c) => c.ok).map((c) => c.mid)].filter(Boolean));
  return cands
    .filter((c) => (c.ok || c.loose) && !c.gone && !keys.has(c.key) && !clips.has(c.mid))
    .sort((a, b) => Number(a.loose === 'maybe') - Number(b.loose === 'maybe') || (b.at || 0) - (a.at || 0) || a.key.localeCompare(b.key));
}
