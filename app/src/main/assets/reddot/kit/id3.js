// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Tags for an MP3 that is kept exactly as the site sent it: an ID3v2.3 tag
// in front (title, artist, album, the page's address, the cover), and the
// file's own tag at the front, if it had one, taken off. The sound itself is
// never touched.

const enc = new TextEncoder();

const size32 = (n) => [(n >>> 24) & 255, (n >>> 16) & 255, (n >>> 8) & 255, n & 255];
const synchsafe = (n) => [(n >>> 21) & 127, (n >>> 14) & 127, (n >>> 7) & 127, n & 127];

// UTF-16 with a byte-order mark (ID3v2.3 encoding 1): any language's letters.
function utf16(text) {
  const out = [0xff, 0xfe];
  for (const ch of String(text)) {
    const c = ch.codePointAt(0);
    if (c > 0xffff) {
      const v = c - 0x10000;
      const hi = 0xd800 + (v >> 10);
      const lo = 0xdc00 + (v & 0x3ff);
      out.push(hi & 255, hi >> 8, lo & 255, lo >> 8);
    } else out.push(c & 255, c >> 8);
  }
  return out;
}

function frame(id, body) {
  return [...enc.encode(id), ...size32(body.length), 0, 0, ...body];
}

const textFrame = (id, text) => frame(id, [1, ...utf16(text), 0, 0]);

// tags: { title, artist, album, comment (the page's address), images: [{ data, mimeType }] }
export function id3Tag(tags = {}) {
  const frames = [];
  if (tags.title) frames.push(...textFrame('TIT2', tags.title));
  if (tags.artist) frames.push(...textFrame('TPE1', tags.artist));
  if (tags.album) frames.push(...textFrame('TALB', tags.album));
  if (tags.comment) {
    // An empty description, then the text: each string with its own BOM.
    frames.push(...frame('COMM', [1, ...enc.encode('eng'), 0xff, 0xfe, 0, 0, ...utf16(tags.comment), 0, 0]));
    if (/^https?:\/\//i.test(tags.comment)) frames.push(...frame('WXXX', [0, 0, ...enc.encode(tags.comment)]));
  }
  const img = tags.images?.[0];
  if (img?.data?.length) frames.push(...frame('APIC', [0, ...enc.encode(img.mimeType || 'image/jpeg'), 0, 3, 0, ...img.data]));
  if (!frames.length) return new Uint8Array(0);
  return Uint8Array.from([...enc.encode('ID3'), 3, 0, 0, ...synchsafe(frames.length), ...frames]);
}

// How many bytes at the front are an ID3v2 tag (0 when there is none).
export function id3Length(head) {
  if (head.length < 10 || head[0] !== 0x49 || head[1] !== 0x44 || head[2] !== 0x33) return 0;
  const n = ((head[6] & 127) << 21) | ((head[7] & 127) << 14) | ((head[8] & 127) << 7) | (head[9] & 127);
  return 10 + n + (head[5] & 0x10 ? 10 : 0);
}

// The MP3 with its new tag in front, as a Blob; the sound bytes unchanged.
export async function tagMp3(blob, tags) {
  const tag = id3Tag(tags || {});
  if (!tag.length) return blob;
  const skip = id3Length(new Uint8Array(await blob.slice(0, 10).arrayBuffer()));
  return new Blob([tag, blob.slice(skip)], { type: 'audio/mpeg' });
}
