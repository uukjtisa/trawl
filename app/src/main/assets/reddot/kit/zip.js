// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// A small ZIP reader for the updater: the release's RedDot.zip, read in the
// browser with no library. Stored and deflated entries (what every zip tool
// writes), checked against their CRC-32. Reads the central directory, so
// entries written with data descriptors are fine too.

const SIG_EOCD = 0x06054b50;
const SIG_CEN = 0x02014b50;
const SIG_LOC = 0x04034b50;

let crcTable = null;
export function crc32(bytes) {
  if (!crcTable) {
    crcTable = new Uint32Array(256);
    for (let n = 0; n < 256; n++) {
      let c = n;
      for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
      crcTable[n] = c >>> 0;
    }
  }
  let c = 0xffffffff;
  for (let i = 0; i < bytes.length; i++) c = crcTable[(c ^ bytes[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

// The entries of a zip: [{ name, method, size, csize, crc, offset }].
export function listZip(buf) {
  const u8 = buf instanceof Uint8Array ? buf : new Uint8Array(buf);
  const dv = new DataView(u8.buffer, u8.byteOffset, u8.byteLength);
  let eocd = -1;
  for (let i = u8.length - 22; i >= Math.max(0, u8.length - 22 - 65535); i--) {
    if (dv.getUint32(i, true) === SIG_EOCD) {
      eocd = i;
      break;
    }
  }
  if (eocd < 0) throw new Error('Not a zip file');
  const count = dv.getUint16(eocd + 10, true);
  let p = dv.getUint32(eocd + 16, true);
  const dec = new TextDecoder();
  const out = [];
  for (let i = 0; i < count; i++) {
    if (dv.getUint32(p, true) !== SIG_CEN) throw new Error('Broken zip directory');
    const method = dv.getUint16(p + 10, true);
    const crc = dv.getUint32(p + 16, true);
    const csize = dv.getUint32(p + 20, true);
    const size = dv.getUint32(p + 24, true);
    const nlen = dv.getUint16(p + 28, true);
    const xlen = dv.getUint16(p + 30, true);
    const clen = dv.getUint16(p + 32, true);
    const offset = dv.getUint32(p + 42, true);
    const name = dec.decode(u8.subarray(p + 46, p + 46 + nlen)).replace(/\\/g, '/');
    out.push({ name, method, size, csize, crc, offset });
    p += 46 + nlen + xlen + clen;
  }
  return out;
}

async function inflateRaw(data) {
  const ds = new DecompressionStream('deflate-raw');
  const stream = new Blob([data]).stream().pipeThrough(ds);
  return new Uint8Array(await new Response(stream).arrayBuffer());
}

// One entry's bytes, CRC checked.
export async function readEntry(buf, e) {
  const u8 = buf instanceof Uint8Array ? buf : new Uint8Array(buf);
  const dv = new DataView(u8.buffer, u8.byteOffset, u8.byteLength);
  if (dv.getUint32(e.offset, true) !== SIG_LOC) throw new Error(`Broken zip entry: ${e.name}`);
  const nlen = dv.getUint16(e.offset + 26, true);
  const xlen = dv.getUint16(e.offset + 28, true);
  const start = e.offset + 30 + nlen + xlen;
  const raw = u8.subarray(start, start + e.csize);
  let data;
  if (e.method === 0) data = raw.slice();
  else if (e.method === 8) data = await inflateRaw(raw);
  else throw new Error(`Unsupported zip compression (${e.method}) in ${e.name}`);
  if (data.length !== e.size || crc32(data) !== e.crc) throw new Error(`Damaged file in the zip: ${e.name}`);
  return data;
}

// Files only (no folders), with the one top folder they share taken off:
// "RedDot/manifest.json" -> "manifest.json".
export function stripTop(entries) {
  const files = entries.filter((e) => !e.name.endsWith('/'));
  const tops = new Set(files.map((e) => (e.name.includes('/') ? e.name.split('/')[0] : '')));
  const top = tops.size === 1 && !tops.has('') ? `${[...tops][0]}/` : '';
  return files.map((e) => ({ ...e, path: top ? e.name.slice(top.length) : e.name })).filter((e) => e.path && !e.path.split('/').some((s) => s === '..' || s === '.'));
}
