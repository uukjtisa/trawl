// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Builds the MP4 for a recording session straight from storage.
//
// Runs are laid end to end in media order. Inside a run every packet keeps
// its distance from the run's start, so the output plays the video's own
// timeline with the unfilled holes cut out. A run cut by a re-pass appears as
// several pieces, each opening on a key frame (timeline.js). A range (Trim's
// Save part) keeps only that stretch.

import {
  Output,
  Mp4OutputFormat,
  StreamTarget,
  EncodedVideoPacketSource,
  EncodedAudioPacketSource,
  EncodedPacket,
} from '../vendor/mediabunny/mediabunny.min.mjs';
import { BlobWriter } from '../kit/blob-writer.js';
import { fromB64 } from '../kit/b64.js';
import { readChunks } from '../background/store.js';
import { Timeline } from '../content/timeline.js';

const MIN_DUR = 1e-4;

function videoConfig(v) {
  return {
    codec: v.codec,
    codedWidth: v.codedWidth,
    codedHeight: v.codedHeight,
    ...(v.description ? { description: fromB64(v.description) } : {}),
  };
}

function audioConfig(a) {
  return {
    codec: a.codec,
    sampleRate: a.sampleRate,
    numberOfChannels: a.numberOfChannels,
    ...(a.description ? { description: fromB64(a.description) } : {}),
  };
}

export async function muxSession(session, { onProgress, signal, range = null, tags = null } = {}) {
  if (!session.video) throw new Error('Nothing recorded yet');
  const timeline = new Timeline(session);
  const spans = timeline.spans(range);
  const total = spans.reduce((s, x) => s + (x.end - x.start), 0) || 1;

  const writer = new BlobWriter();
  const output = new Output({ format: new Mp4OutputFormat({ fastStart: false }), target: new StreamTarget(writer.writable) });
  const vsrc = new EncodedVideoPacketSource(session.video.mb);
  output.addVideoTrack(vsrc);
  let asrc = null;
  if (session.audio) {
    asrc = new EncodedAudioPacketSource(session.audio.mb);
    output.addAudioTrack(asrc);
  }
  if (tags) output.setMetadataTags(tags);
  await output.start();

  const vcfg = videoConfig(session.video);
  const acfg = session.audio ? audioConfig(session.audio) : null;
  let firstV = true;
  let firstA = true;
  let offset = 0;
  let written = 0;

  for (const { run, start, end } of spans) {
    // Audio of one run is small (~25 KB/s); load it whole and merge it in by time.
    const audio = [];
    if (asrc) for await (const c of readChunks(session.id, run.id, 'a')) audio.push(c);
    let ai = 0;
    const flushAudio = async (until) => {
      while (ai < audio.length && audio[ai].t < until) {
        const c = audio[ai++];
        if (c.t < start || c.t >= end) continue;
        const dur = Math.max(MIN_DUR, Math.min(c.d || 0.02, end - c.t));
        const packet = new EncodedPacket(new Uint8Array(c.data), 'key', offset + (c.t - start), dur);
        await asrc.add(packet, firstA ? { decoderConfig: acfg } : undefined);
        firstA = false;
      }
    };

    let prev = null;
    let any = false;
    const addVideo = async (c, nextT) => {
      if (!any && !c.key) return; // a run must open on a key frame
      const dur = Math.max(MIN_DUR, Math.min(nextT, end) - c.t);
      const packet = new EncodedPacket(new Uint8Array(c.data), c.key ? 'key' : 'delta', offset + (c.t - start), dur);
      await vsrc.add(packet, firstV ? { decoderConfig: vcfg } : undefined);
      firstV = false;
      any = true;
    };

    for await (const c of readChunks(session.id, run.id, 'v')) {
      if (signal?.aborted) throw new DOMException('Cancelled', 'AbortError');
      if (c.t < start - 0.002) continue; // an earlier piece of this run
      if (c.t >= end) break; // written after the saved run metadata; next save gets it
      if (prev) {
        await flushAudio(prev.t);
        await addVideo(prev, c.t);
      }
      prev = c;
      written += 1;
      if (onProgress && written % 60 === 0) onProgress(Math.min(0.99, (offset + (c.t - start)) / total));
    }
    if (prev) {
      await flushAudio(prev.t);
      await addVideo(prev, end);
    }
    if (!any) continue; // nothing usable in this run: leave no hole for it
    await flushAudio(end);
    offset += end - start;
  }

  if (firstV) throw new Error('Nothing recorded yet');
  await output.finalize();
  const summary = timeline.summary(session.key?.duration ?? null);
  // A part is a choice, not a missing stretch, and a call has no length of its
  // own to fall short of: neither is ever called partial.
  return { blob: writer.toBlob(), recorded: summary.recorded, partial: range || session.method === 'call' ? false : !summary.complete, seconds: offset };
}
