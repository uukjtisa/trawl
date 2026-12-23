// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Copy already-encoded tracks into one MP4 without re-encoding. Used by the
// fast path (HLS variants, DASH video + audio files).

import {
  Output,
  Mp4OutputFormat,
  StreamTarget,
  EncodedVideoPacketSource,
  EncodedAudioPacketSource,
  EncodedPacketSink,
} from '../vendor/mediabunny/mediabunny.min.mjs';
import { BlobWriter } from './blob-writer.js';

// tracks: InputTrack[] (one video, optionally one audio). Returns a Blob.
export async function remuxToMp4(tracks, { onProgress, duration } = {}) {
  const writer = new BlobWriter();
  const output = new Output({ format: new Mp4OutputFormat({ fastStart: false }), target: new StreamTarget(writer.writable) });
  const lanes = [];
  for (const track of tracks) {
    const codec = await track.getCodec();
    if (!codec) throw new Error(`Unsupported ${track.type} codec in this stream`);
    const source = track.type === 'video' ? new EncodedVideoPacketSource(codec) : new EncodedAudioPacketSource(codec);
    if (track.type === 'video') output.addVideoTrack(source);
    else output.addAudioTrack(source);
    lanes.push({ track, source, config: await track.getDecoderConfig(), iter: new EncodedPacketSink(track).packets(), head: null, first: true });
  }
  await output.start();

  for (const lane of lanes) lane.head = await lane.iter.next();
  const live = () => lanes.filter((l) => !l.head.done);
  const base = Math.min(...lanes.filter((l) => !l.head.done).map((l) => l.head.value.timestamp));
  let lastReport = 0;

  for (;;) {
    const open = live();
    if (!open.length) break;
    open.sort((a, b) => a.head.value.timestamp - b.head.value.timestamp);
    const lane = open[0];
    const packet = lane.head.value;
    const moved = packet.clone({ timestamp: packet.timestamp - base });
    await lane.source.add(moved, lane.first ? { decoderConfig: lane.config } : undefined);
    lane.first = false;
    if (onProgress && duration && packet.timestamp - lastReport > 1) {
      lastReport = packet.timestamp;
      onProgress(Math.min(0.99, (packet.timestamp - base) / duration));
    }
    lane.head = await lane.iter.next();
  }
  await output.finalize();
  return writer.toBlob();
}
