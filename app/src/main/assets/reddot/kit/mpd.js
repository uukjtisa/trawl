// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// MPEG-DASH manifest reading for the fast path: picks the best video and
// audio representation and lists every segment URL. Handles SegmentTemplate
// (with or without SegmentTimeline), SegmentList and single-file
// representations (SegmentBase or bare BaseURL). Live (type="dynamic") and
// encrypted (ContentProtection) manifests are reported, not downloaded.

// Minimal XML reader: elements, attributes, text. Namespace prefixes are
// dropped so "mpd:Period" and "Period" read the same.
export function parseXml(text) {
  const root = { name: '#root', attrs: {}, children: [], text: '' };
  const stack = [root];
  const re = /<!--[\s\S]*?-->|<\?[\s\S]*?\?>|<!\[CDATA\[([\s\S]*?)\]\]>|<!DOCTYPE[^>]*>|<\/([\w:.-]+)\s*>|<([\w:.-]+)((?:\s+[\w:.-]+\s*=\s*(?:"[^"]*"|'[^']*'))*)\s*(\/?)>|([^<]+)/g;
  let m;
  while ((m = re.exec(text))) {
    const top = stack[stack.length - 1];
    if (m[1] !== undefined) top.text += m[1];
    else if (m[2]) {
      if (stack.length > 1) stack.pop();
    } else if (m[3]) {
      const el = { name: m[3].replace(/^.*:/, ''), attrs: {}, children: [], text: '' };
      const ar = /([\w:.-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')/g;
      let a;
      while ((a = ar.exec(m[4] || ''))) el.attrs[a[1].replace(/^.*:/, '')] = decode(a[2] ?? a[3]);
      top.children.push(el);
      if (!m[5]) stack.push(el);
    } else if (m[6]) top.text += decode(m[6]);
  }
  return root;
}

function decode(s) {
  return s.replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&amp;/g, '&');
}

const kids = (el, name) => (el ? el.children.filter((c) => c.name === name) : []);
const kid = (el, name) => kids(el, name)[0] || null;

export function isoDuration(text) {
  if (!text) return null;
  const m = /^P(?:(\d+(?:\.\d+)?)D)?(?:T(?:(\d+(?:\.\d+)?)H)?(?:(\d+(?:\.\d+)?)M)?(?:(\d+(?:\.\d+)?)S)?)?$/.exec(text.trim());
  if (!m) return null;
  const [, d, h, mi, s] = m.map((x) => (x === undefined ? 0 : Number(x)));
  return d * 86400 + h * 3600 + mi * 60 + s;
}

function join(base, el) {
  const b = kid(el, 'BaseURL');
  if (!b || !b.text.trim()) return base;
  try {
    return new URL(b.text.trim(), base).href;
  } catch {
    return base;
  }
}

function fill(template, vars) {
  return template.replace(/\$(RepresentationID|Number|Bandwidth|Time)(?:%0(\d+)d)?\$|\$\$/g, (all, name, width) => {
    if (!name) return '$';
    const v = String(vars[name] ?? '');
    return width ? v.padStart(Number(width), '0') : v;
  });
}

function mergeTemplate(...els) {
  const out = { attrs: {}, timeline: null };
  for (const el of els) {
    if (!el) continue;
    Object.assign(out.attrs, el.attrs);
    const tl = kid(el, 'SegmentTimeline');
    if (tl) out.timeline = kids(tl, 'S').map((s) => ({ t: s.attrs.t, d: Number(s.attrs.d), r: Number(s.attrs.r || 0) }));
  }
  return out;
}

function segmentsFor(rep, set, period, periodDuration) {
  const base = rep.base;
  const vars = { RepresentationID: rep.id, Bandwidth: rep.bandwidth };
  const tplEl = mergeTemplate(kid(period, 'SegmentTemplate'), kid(set, 'SegmentTemplate'), kid(rep.el, 'SegmentTemplate'));
  if (tplEl.attrs.media) {
    const a = tplEl.attrs;
    const timescale = Number(a.timescale || 1);
    const startNumber = Number(a.startNumber ?? 1);
    const media = [];
    if (tplEl.timeline) {
      let time = 0;
      let number = startNumber;
      const end = periodDuration ? periodDuration * timescale : Infinity;
      for (const s of tplEl.timeline) {
        if (s.t !== undefined) time = Number(s.t);
        const repeat = s.r < 0 ? Math.max(0, Math.ceil((end - time) / s.d) - 1) : s.r;
        for (let i = 0; i <= repeat; i++) {
          media.push(new URL(fill(a.media, { ...vars, Number: number, Time: time }), base).href);
          time += s.d;
          number += 1;
        }
      }
    } else {
      const segDur = Number(a.duration || 0);
      if (!segDur || !periodDuration) return null;
      const count = Math.ceil((periodDuration * timescale) / segDur - 1e-9);
      for (let i = 0; i < count; i++) {
        media.push(new URL(fill(a.media, { ...vars, Number: startNumber + i, Time: i * segDur }), base).href);
      }
    }
    const init = a.initialization ? new URL(fill(a.initialization, vars), base).href : null;
    return { init, media };
  }
  const list = kid(rep.el, 'SegmentList') || kid(set, 'SegmentList');
  if (list) {
    const initEl = kid(list, 'Initialization');
    const init = initEl?.attrs.sourceURL ? new URL(initEl.attrs.sourceURL, base).href : null;
    const media = kids(list, 'SegmentURL').map((s) => new URL(s.attrs.media || '', base).href);
    return { init, media };
  }
  return { single: base };
}

function repsOf(set, setBase) {
  return kids(set, 'Representation').map((el) => ({
    el,
    id: el.attrs.id || '',
    bandwidth: Number(el.attrs.bandwidth || 0),
    width: Number(el.attrs.width || set.attrs.width || 0),
    height: Number(el.attrs.height || set.attrs.height || 0),
    codecs: el.attrs.codecs || set.attrs.codecs || '',
    mimeType: el.attrs.mimeType || set.attrs.mimeType || '',
    base: join(setBase, el),
  }));
}

function setType(set) {
  const t = set.attrs.contentType || set.attrs.mimeType || kid(set, 'Representation')?.attrs.mimeType || '';
  if (t.startsWith('video')) return 'video';
  if (t.startsWith('audio')) return 'audio';
  return '';
}

export function parseMpd(text, mpdUrl) {
  const doc = parseXml(String(text));
  const mpd = kid(doc, 'MPD');
  if (!mpd) return null;
  const live = mpd.attrs.type === 'dynamic';
  const total = isoDuration(mpd.attrs.mediaPresentationDuration);
  const periods = kids(mpd, 'Period');
  if (!periods.length) return null;
  // Several periods usually means inserted ads: take the longest one.
  const timed = periods.map((p) => ({ p, d: isoDuration(p.attrs.duration) ?? (periods.length === 1 ? total : null) }));
  timed.sort((a, b) => (b.d ?? 0) - (a.d ?? 0));
  const { p: period, d: periodDuration } = timed[0];
  const mpdBase = join(mpdUrl, mpd);
  const periodBase = join(mpdBase, period);

  let encrypted = false;
  const pick = { video: null, audio: null };
  const files = []; // every representation that is one whole file
  for (const set of kids(period, 'AdaptationSet')) {
    const type = setType(set);
    if (!type) continue;
    const setBase = join(periodBase, set);
    const reps = repsOf(set, setBase);
    const protectedSet = kids(set, 'ContentProtection').length > 0 || reps.some((r) => kids(r.el, 'ContentProtection').length > 0);
    for (const rep of reps) {
      if (![period, set, rep.el].some((el) => kid(el, 'SegmentTemplate') || kid(el, 'SegmentList'))) files.push(rep.base);
      const better = !pick[type] || (type === 'video'
        ? rep.height > pick[type].rep.height || (rep.height === pick[type].rep.height && rep.bandwidth > pick[type].rep.bandwidth)
        : rep.bandwidth > pick[type].rep.bandwidth);
      if (better) pick[type] = { rep, set, protectedSet };
    }
  }
  for (const k of ['video', 'audio']) if (pick[k]?.protectedSet) encrypted = true;

  const describe = (p) => {
    if (!p) return null;
    const segs = segmentsFor(p.rep, p.set, period, periodDuration);
    return {
      id: p.rep.id,
      bandwidth: p.rep.bandwidth,
      width: p.rep.width,
      height: p.rep.height,
      codecs: p.rep.codecs,
      mimeType: p.rep.mimeType,
      ...(segs || { unsupported: true }),
    };
  };

  return {
    kind: 'dash',
    live,
    encrypted,
    duration: periodDuration ?? total,
    files,
    video: describe(pick.video),
    audio: describe(pick.audio),
  };
}
