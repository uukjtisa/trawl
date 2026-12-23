// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// A WritableStream target for the MP4 muxer that keeps the file as Blobs.
//
// Chrome keeps large Blob data in browser-side storage and pages it to disk,
// so a long recording never has to fit in one JS heap. The muxer writes
// sequentially except for a few back-patches (the mdat size in the header);
// those are recorded and spliced in when the final Blob is built.

export class BlobWriter {
  constructor(flushBytes = 8 * 1024 * 1024) {
    this.flushBytes = flushBytes;
    this.parts = [];
    this.base = 0;
    this.buf = [];
    this.bufLen = 0;
    this.patches = [];
    this.writable = new WritableStream({
      write: (chunk) => this.write(chunk.data, chunk.position),
    });
  }

  get size() {
    return this.base + this.bufLen;
  }

  write(data, position) {
    const copy = data.slice();
    if (position === undefined || position === this.size) {
      this.append(copy);
    } else if (position < this.size) {
      this.patches.push({ position, data: copy });
    } else {
      this.append(new Uint8Array(position - this.size));
      this.append(copy);
    }
  }

  append(bytes) {
    this.buf.push(bytes);
    this.bufLen += bytes.length;
    if (this.bufLen >= this.flushBytes) this.flush();
  }

  flush() {
    if (!this.bufLen) return;
    this.parts.push(new Blob(this.buf));
    this.base += this.bufLen;
    this.buf = [];
    this.bufLen = 0;
  }

  toBlob(type = 'video/mp4') {
    this.flush();
    let blob = new Blob(this.parts, { type });
    for (const { position, data } of this.patches) {
      const end = position + data.length;
      blob = new Blob([blob.slice(0, position), data, blob.slice(Math.min(end, blob.size))], { type });
    }
    return blob;
  }
}
