// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Puts a player's pieces back into whole parts.
//
// A player appends its stream in any sizes it likes (YouTube sends a few KB
// at a time), so a part can start in one piece and end three later. Splitter
// takes the pieces of one track in order and gives back:
//   { kind: 'init', bytes }  what describes the stream (codec, size)
//   { kind: 'part', bytes }  one fragment or cluster: frames that can be read
//                            once an init is put in front (withInit)
// MP4: init = ftyp + moov, part = moof + mdat. WebM: init = the EBML header,
// an open-ended Segment, Info and Tracks; part = one Cluster.

const join = (list) => {
  const out = new Uint8Array(list.reduce((n, u) => n + u.length, 0));
  let at = 0;
  for (const u of list) {
    out.set(u, at);
    at += u.length;
  }
  return out;
};
export const withInit = (init, part) => join([init, part]);

const EBML = 0x1a45dfa3;
const SEGMENT = 0x18538067;
const CLUSTER = 0x1f43b675;
const INFO = 0x1549a966;
const TRACKS = 0x1654ae6b;
// What can follow a cluster that does not say how long it is.
const TOP = new Set([EBML, SEGMENT, CLUSTER, INFO, TRACKS, 0x114d9b74, 0x1c53bb6b, 0x1254c367, 0x1043a770, 0x1941a469]);
const OPEN_SEGMENT = Uint8Array.of(0x18, 0x53, 0x80, 0x67, 0x01, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff);
// No real part is this big: a size past it means the reading went wrong.
const PART_MAX = 256 * 1024 * 1024;

function ebml(u, at) {
  const b = u[at];
  if (b === undefined) return null;
  const idLen = Math.clz32(b) - 23;
  if (idLen > 4 || idLen < 1) return { bad: true };
  if (at + idLen >= u.length) return null;
  let id = 0;
  for (let i = 0; i < idLen; i++) id = id * 256 + u[at + i];
  const s = u[at + idLen];
  const sLen = Math.clz32(s) - 23;
  if (sLen > 8 || sLen < 1) return { bad: true };
  if (at + idLen + sLen > u.length) return null;
  let size = s & (0xff >> sLen);
  let open = size === 0xff >> sLen;
  for (let i = 1; i < sLen; i++) {
    const x = u[at + idLen + i];
    size = size * 256 + x;
    if (x !== 0xff) open = false;
  }
  return { id, head: idLen + sLen, size: open ? null : size };
}

const u32 = (u, at) => ((u[at] << 24) | (u[at + 1] << 16) | (u[at + 2] << 8) | u[at + 3]) >>> 0;

export class Splitter {
  constructor(mime = '') {
    this.type(mime);
  }

  type(mime) {
    this.webm = /webm/i.test(mime);
    this.reset();
  }

  // The player dropped a half-sent part (abort), or pieces are missing.
  reset() {
    this.rest = [];
    this.have = 0;
    this.want = 8;
    this.head = [];
    this.moof = null;
    this.broken = false;
  }

  push(piece) {
    const u = piece instanceof Uint8Array ? piece : new Uint8Array(piece);
    if (this.broken) return [];
    this.rest.push(u);
    this.have += u.length;
    if (this.have < this.want) return []; // still inside one big part: no copying yet
    const all = this.rest.length === 1 ? this.rest[0] : join(this.rest);
    const out = [];
    const used = this.webm ? this.readWebm(all, out) : this.readMp4(all, out);
    this.rest = used < all.length ? [all.subarray(used)] : [];
    this.have = all.length - used;
    return out;
  }

  need(n, at, all) {
    this.want = Math.max(8, n - at);
    if (this.want > PART_MAX) this.broken = true;
    return at > all.length ? all.length : at;
  }

  readMp4(u, out) {
    let at = 0;
    for (;;) {
      if (at + 8 > u.length) return this.need(at + 8, at, u);
      let size = u32(u, at);
      const type = String.fromCharCode(u[at + 4], u[at + 5], u[at + 6], u[at + 7]);
      if (!/^[\w ©-]{4}$/.test(type)) {
        this.broken = true;
        return u.length;
      }
      if (size === 1) {
        if (at + 16 > u.length) return this.need(at + 16, at, u);
        size = u32(u, at + 8) * 4294967296 + u32(u, at + 12);
      }
      if (size < 8) {
        this.broken = true;
        return u.length;
      }
      if (at + size > u.length) return this.need(at + size, at, u);
      const box = u.slice(at, at + size);
      at += size;
      if (type === 'ftyp') this.head = [box];
      else if (type === 'moov') out.push({ kind: 'init', bytes: join([...this.head, box]) });
      else if (type === 'moof') this.moof = box;
      else if (type === 'mdat' && this.moof) {
        out.push({ kind: 'part', bytes: join([this.moof, box]) });
        this.moof = null;
      }
    }
  }

  readWebm(u, out) {
    let at = 0;
    for (;;) {
      const e = ebml(u, at);
      if (!e) return this.need(at + 12, at, u);
      if (e.bad) {
        this.broken = true;
        return u.length;
      }
      if (e.id === SEGMENT) {
        at += e.head;
        continue;
      }
      let end = e.size == null ? null : at + e.head + e.size;
      if (end == null) {
        // Open-ended cluster: it ends where the next top element starts.
        let p = at + e.head;
        for (;;) {
          const x = ebml(u, p);
          if (!x || x.bad || x.size == null || TOP.has(x.id)) {
            if (x && !x.bad && TOP.has(x.id)) end = p;
            break;
          }
          p += x.head + x.size;
        }
        if (end == null) return this.need(u.length + 1, at, u);
      }
      if (end > u.length) return this.need(end, at, u);
      const el = u.slice(at, end);
      at = end;
      if (e.id === EBML) this.head = [el, OPEN_SEGMENT];
      else if (e.id === INFO && this.head.length) this.head.push(el);
      else if (e.id === TRACKS && this.head.length) {
        this.head.push(el);
        out.push({ kind: 'init', bytes: join(this.head) });
      } else if (e.id === CLUSTER) out.push({ kind: 'part', bytes: el });
    }
  }
}
