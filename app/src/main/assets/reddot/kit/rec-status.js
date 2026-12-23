// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// What a running recording is doing, in words, from its recorder's status
// (content/recorder.js, Recorder.status): the dock's card and the hub's card
// both say it from here, so the two never tell it differently.

import { size } from './processing.js';

export const REASONS = {
  buffering: 'Paused: buffering',
  seeking: 'Paused: seeking',
  paused: 'Paused: video paused',
  hidden: 'Paused: tab hidden',
  other: 'Paused: a different clip is playing (ad?)',
  ended: 'Video ended',
  left: 'Paused: page left',
};

const CODECS = { avc: 'H.264', hev: 'HEVC', hvc: 'HEVC', av0: 'AV1', vp0: 'VP9', vp8: 'VP8' };
export const codecName = (codec) => CODECS[(codec || '').slice(0, 3)] || codec || '';

// The status line: { text, cls } (cls: the dot's class).
export function recLine(rec, sum) {
  if (sum?.complete && !rec.improving) return { text: 'Complete: every second recorded', cls: 'dot done' };
  if (rec.reason) return { text: REASONS[rec.reason] || 'Paused', cls: 'dot pause' };
  const doing = rec.method === 'catch' ? 'Catching' : 'REC';
  const text = rec.max ? 'Catching on Auto pace' : rec.rate !== 1 ? `${doing} at ${rec.rate}x, following the timeline` : `${doing}, following the timeline`;
  return { text, cls: 'dot rec' };
}

// The card header's pill: [class, label].
export function recPill(rec, sum) {
  if (!rec.reason) return ['rec', 'REC'];
  if (sum?.complete) return ['done', 'COMPLETE'];
  return ['pause', 'PAUSED'];
}

// The notes under the status line, in the order the dock shows them.
export function recNotes(rec, sum) {
  const notes = [];
  if (rec.long && !rec.room) notes.push('Long recordings are safer in a normal window: a private window holds them in memory, so a big one saves on its own or in parts.');
  if (rec.room) notes.push(`This private window has room for about ${size(rec.room.left)} more, and the rest of this video needs about ${size(rec.room.need)}. Save now to keep what is in, or catch it in a normal window.`);
  if (rec.improving) notes.push('Every second is in. The parts that came smaller are being asked for again.');
  else if (rec.refused && !sum?.complete) notes.push('This player won’t send a skipped part twice. Reload the page and press Record: it carries on from here.');
  else if (rec.stuck) notes.push('The player has stopped loading here. Press 1x and let it play on.');
  if (rec.resumed && rec.summary?.recorded > 0) notes.push('Continuing your earlier recording.');
  if (rec.audio === 'off') notes.push('No audio track: recording video only.');
  if (rec.skippedRatio > 0.1 && rec.rate > 1) notes.push('Frames are dropping at this speed; a lower speed gives a cleaner copy.');
  if (rec.holdAuto && sum?.complete) notes.push('Auto-save waits while Trim is on.');
  return notes;
}

// What the file will be, in short: "H.264 · MP4", or the sound it keeps
// (its size is said apart, on the card's head).
export function fileLine(rec) {
  if (rec.output === 'mp3') return 'MP3';
  if (rec.output || rec.sound) return 'sound only';
  return [codecName(rec.codec), 'MP4'].filter(Boolean).join(' · ');
}

// ---------------------------------------------------------------- space

// What RedDot holds besides recordings (worker extras.js spaceNow), and what
// Free up space did: Settings, the hub's Recordings tab and the dock's
// low-room note all say it from here.
export function heldLine(sp) {
  if (!sp) return '';
  const room = sp.room != null ? `room for ${size(sp.room)} more${sp.private ? ' in this private window' : ''}` : '';
  return [sp.kept > 0 ? `${size(sp.kept)} of built files kept for Try again` : 'No built files kept', sp.leftovers > 0 ? `${size(sp.leftovers)} of leftover pieces` : 'no leftovers', room].filter(Boolean).join(' · ');
}

export function freedLine(r) {
  if (!r || r.error) return 'Couldn’t free up space';
  const parts = [r.freed > 0 ? `Freed ${size(r.freed)}` : 'Nothing hidden to free'];
  if (r.room != null) parts.push(`room for ${size(r.room)} more`);
  if (!(r.freed > 0) && r.unfinished) parts.push(`${r.unfinished} unfinished recording${r.unfinished > 1 ? 's hold' : ' holds'} ${r.unfinishedBytes ? size(r.unfinishedBytes) : 'the rest'}`);
  return parts.join(' · ');
}
