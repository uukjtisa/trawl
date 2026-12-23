// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The page an image came from, written into the image file (Settings, Audio
// & images: "Page link and title in images"). Only text is added, in the
// place each format keeps it; the picture's own bytes are never touched.
//
//   PNG   iTXt chunks "Title" and "Source" (UTF-8), after IHDR
//   JPEG  an XMP packet (dc:title, dc:source) and a comment, after JFIF/EXIF
//   WebP  an XMP chunk, when the file is the extended kind (VP8X); a simple
//         WebP is left as it is
//   GIF   a comment block, after the colour table
//   SVG   an XML comment before the drawing
// Anything else (AVIF, BMP...) is saved as it came.

const enc = new TextEncoder();

let table = null;
function crc32(bytes) {
  if (!table) {
    table = new Uint32Array(256);
    for (let n = 0; n < 256; n++) {
      let c = n;
      for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
      table[n] = c >>> 0;
    }
  }
  let c = 0xffffffff;
  for (const b of bytes) c = table[(c ^ b) & 255] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

const be32 = (n) => [(n >>> 24) & 255, (n >>> 16) & 255, (n >>> 8) & 255, n & 255];
const le32 = (n) => [n & 255, (n >>> 8) & 255, (n >>> 16) & 255, (n >>> 24) & 255];
const join = (...parts) => {
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let at = 0;
  for (const p of parts) {
    out.set(p, at);
    at += p.length;
  }
  return out;
};
const xmlText = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

export function imageKind(b) {
  if (b.length < 12) return '';
  if (b[0] === 0x89 && b[1] === 0x50 && b[2] === 0x4e && b[3] === 0x47) return 'png';
  if (b[0] === 0xff && b[1] === 0xd8 && b[2] === 0xff) return 'jpg';
  if (b[0] === 0x47 && b[1] === 0x49 && b[2] === 0x46 && b[3] === 0x38) return 'gif';
  const at = (i, n) => String.fromCharCode(...b.subarray(i, i + n));
  if (at(0, 4) === 'RIFF' && at(8, 4) === 'WEBP') return 'webp';
  if (at(4, 4) === 'ftyp' && /^(avif|avis)$/.test(at(8, 4))) return 'avif';
  if (b[0] === 0x42 && b[1] === 0x4d) return 'bmp';
  const head = new TextDecoder().decode(b.subarray(0, 512)).trimStart();
  if (/^(<\?xml[^>]*>\s*)?(<!--[\s\S]*?-->\s*)*(<!DOCTYPE[^>]*>\s*)?<svg[\s>]/i.test(head)) return 'svg';
  return '';
}

function xmp({ title, link }) {
  return (
    '<?xpacket begin="\ufeff" id="W5M0MpCehiHzreSzNTczkc9d"?>' +
    '<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">' +
    '<rdf:Description rdf:about="" xmlns:dc="http://purl.org/dc/elements/1.1/">' +
    (title ? `<dc:title><rdf:Alt><rdf:li xml:lang="x-default">${xmlText(title)}</rdf:li></rdf:Alt></dc:title>` : '') +
    (link ? `<dc:source>${xmlText(link)}</dc:source>` : '') +
    '</rdf:Description></rdf:RDF></x:xmpmeta><?xpacket end="w"?>'
  );
}

function png(b, { title, link }) {
  // Signature (8) + IHDR (4 length, 4 type, 13 data, 4 CRC).
  if (String.fromCharCode(...b.subarray(12, 16)) !== 'IHDR') return b;
  const end = 8 + 12 + ((b[8] << 24) | (b[9] << 16) | (b[10] << 8) | b[11]);
  const itxt = (key, text) => {
    const body = join(enc.encode('iTXt'), enc.encode(key), new Uint8Array([0, 0, 0, 0, 0]), enc.encode(text));
    return join(new Uint8Array(be32(body.length - 4)), body, new Uint8Array(be32(crc32(body))));
  };
  const add = [title ? itxt('Title', title) : null, link ? itxt('Source', link) : null].filter(Boolean);
  return join(b.subarray(0, end), ...add, b.subarray(end));
}

function jpg(b, { title, link }) {
  // After SOI and any APP0 (JFIF) / APP1 (EXIF) that must come first.
  let at = 2;
  while (at + 4 <= b.length && b[at] === 0xff && (b[at + 1] === 0xe0 || b[at + 1] === 0xe1)) at += 2 + ((b[at + 2] << 8) | b[at + 3]);
  const seg = (marker, body) => (body.length + 2 > 0xffff ? null : join(new Uint8Array([0xff, marker, (body.length + 2) >> 8, (body.length + 2) & 255]), body));
  const x = seg(0xe1, join(enc.encode('http://ns.adobe.com/xap/1.0/\0'), enc.encode(xmp({ title, link }))));
  const com = seg(0xfe, enc.encode([title, link].filter(Boolean).join(' — ')));
  return join(b.subarray(0, at), ...[x, com].filter(Boolean), b.subarray(at));
}

function webp(b, { title, link }) {
  // Only the extended form can carry XMP: its VP8X chunk says so with a flag.
  if (String.fromCharCode(...b.subarray(12, 16)) !== 'VP8X') return b;
  const out = Uint8Array.from(b);
  out[20] |= 0x04; // the XMP flag
  const data = enc.encode(xmp({ title, link }));
  const pad = data.length & 1 ? new Uint8Array([0]) : new Uint8Array(0);
  const chunk = join(enc.encode('XMP '), new Uint8Array(le32(data.length)), data, pad);
  const all = join(out, chunk);
  all.set(le32(all.length - 8), 4);
  return all;
}

function gif(b, { title, link }) {
  const packed = b[10];
  const table = packed & 0x80 ? 3 * 2 ** ((packed & 7) + 1) : 0;
  const at = 13 + table;
  const text = enc.encode([title, link].filter(Boolean).join(' — '));
  const blocks = [0x21, 0xfe];
  for (let i = 0; i < text.length; i += 255) {
    const part = text.subarray(i, i + 255);
    blocks.push(part.length, ...part);
  }
  blocks.push(0);
  return join(b.subarray(0, at), new Uint8Array(blocks), b.subarray(at));
}

function svg(b, { title, link }) {
  const text = new TextDecoder().decode(b);
  const note = `<!-- ${[title, link].filter(Boolean).join(' — ').replace(/--/g, '- -')} -->\n`;
  const decl = /^\s*<\?xml[^>]*\?>\s*/.exec(text);
  const out = decl ? decl[0] + note + text.slice(decl[0].length) : note + text;
  return enc.encode(out);
}

// bytes with the page's link and title in them, or as they were.
export function tagImage(bytes, { title = '', link = '' } = {}) {
  const b = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  if (!title && !link) return b;
  const t = String(title).slice(0, 300);
  const fn = { png, jpg, webp, gif, svg }[imageKind(b)];
  try {
    return fn ? fn(b, { title: t, link }) : b;
  } catch {
    return b;
  }
}
