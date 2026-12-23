// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// HLS playlist reading, just enough to decide whether the fast path can take
// a stream: is it a master or media playlist, which variant is best, is it
// encrypted, is it live.

export function parseAttrs(text) {
  const out = {};
  const re = /([A-Z0-9-]+)=("[^"]*"|[^,]*)/g;
  let m;
  while ((m = re.exec(text))) out[m[1]] = m[2].startsWith('"') ? m[2].slice(1, -1) : m[2];
  return out;
}

function resolve(ref, base) {
  try {
    return new URL(ref, base).href;
  } catch {
    return ref;
  }
}

export function parseM3u8(text, baseUrl) {
  const lines = String(text).split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
  if (!lines.length || !lines[0].startsWith('#EXTM3U')) return null;
  const res = {
    kind: 'hls',
    master: false,
    variants: [],
    audio: [],
    segments: 0,
    duration: 0,
    endList: false,
    encrypted: false,
    live: false,
    map: null, // { url, range } of the init segment
    first: null, // { url, range } of the first segment
  };
  let inf = null;
  let range = null;
  for (const line of lines) {
    if (line.startsWith('#EXT-X-STREAM-INF:')) {
      inf = parseAttrs(line.slice(18));
      res.master = true;
    } else if (line.startsWith('#EXT-X-MEDIA:')) {
      const a = parseAttrs(line.slice(13));
      if (a.TYPE === 'AUDIO') res.audio.push({ group: a['GROUP-ID'], name: a.NAME, uri: a.URI ? resolve(a.URI, baseUrl) : null });
    } else if (line.startsWith('#EXT-X-KEY:') || line.startsWith('#EXT-X-SESSION-KEY:')) {
      const a = parseAttrs(line.slice(line.indexOf(':') + 1));
      if (a.METHOD && a.METHOD !== 'NONE') res.encrypted = true;
    } else if (line.startsWith('#EXTINF:')) {
      const d = parseFloat(line.slice(8));
      if (Number.isFinite(d)) res.duration += d;
      res.segments += 1;
    } else if (line.startsWith('#EXT-X-MAP:')) {
      const a = parseAttrs(line.slice(11));
      if (a.URI && !res.map) res.map = { url: resolve(a.URI, baseUrl), range: a.BYTERANGE || null };
    } else if (line.startsWith('#EXT-X-BYTERANGE:')) {
      range = line.slice(17);
    } else if (line === '#EXT-X-ENDLIST') {
      res.endList = true;
    } else if (!line.startsWith('#') && inf) {
      const [w, h] = String(inf.RESOLUTION || '').split('x').map(Number);
      res.variants.push({
        url: resolve(line, baseUrl),
        bandwidth: Number(inf.BANDWIDTH) || 0,
        width: w || 0,
        height: h || 0,
        codecs: inf.CODECS || '',
        audioGroup: inf.AUDIO || null,
      });
      inf = null;
    } else if (!line.startsWith('#') && !res.first) {
      res.first = { url: resolve(line, baseUrl), range };
    }
  }
  if (!res.master) res.live = !res.endList;
  res.variants.sort((a, b) => b.height - a.height || b.bandwidth - a.bandwidth);
  return res;
}

export function qualityLabel(height) {
  if (!height) return '';
  if (height >= 2100) return '4K';
  if (height >= 1400) return '1440p';
  return `${height}p`;
}
