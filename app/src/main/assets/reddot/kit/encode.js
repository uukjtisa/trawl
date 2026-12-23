// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// What a recording is encoded with: its size, its codecs and their settings.
// One place, so a video recorded on a page (content/recorder.js) and a call
// recorded from a tab or a window (sink/call.js) choose the same way.

export const AUDIO_RATE = 48000;

// Output size: "source" (the default) = the video's own size, nothing
// scaled; "auto" = 1080p on the short side, more when the source has more.
// Never above 4K-class pixel counts.
export function fitSize(srcW, srcH, choice = 'source') {
  if (!srcW || !srcH) return { w: 1920, h: 1080 };
  const short = Math.min(srcW, srcH);
  let target = short;
  if (choice === 'auto') target = Math.max(1080, short);
  else if (choice !== 'source') target = Number(choice) || short;
  let scale = target / short;
  const maxArea = 3840 * 2160;
  if (srcW * srcH * scale * scale > maxArea) scale = Math.sqrt(maxArea / (srcW * srcH));
  const even = (x) => Math.max(2, Math.round(x / 2) * 2);
  return { w: even(srcW * scale), h: even(srcH * scale) };
}

function avcLevel(w, h) {
  const area = w * h;
  if (area <= 1280 * 720) return '64001F';
  if (area <= 1920 * 1088) return '64002A';
  if (area <= 2560 * 1600) return '640032';
  return '640033';
}

// Hardware first: a software encoder at 1440p and up takes the CPU (and a
// copy of every frame off the GPU) from the page's own player, which is what
// made high-quality videos stutter as soon as recording began. Above 1080p
// the encoder also runs in realtime mode, so it never holds frames back to
// look ahead. A session keeps the acceleration it started with (`accel`):
// runs from two different encoders do not belong in one track.
export async function pickVideoConfig(w, h, prefer, accel = null) {
  const bitrate = Math.round(Math.min(40e6, Math.max(1.5e6, w * h * 30 * 0.12)));
  const big = w * h > 1920 * 1088;
  const base = { width: w, height: h, bitrate, bitrateMode: 'variable', framerate: 30, latencyMode: big ? 'realtime' : 'quality' };
  const accels = accel ? [accel] : ['prefer-hardware', 'no-preference'];
  const options = [
    prefer,
    `avc1.${avcLevel(w, h)}`,
    'avc1.4D0033',
    'avc1.420033',
    'vp09.00.51.08',
    'av01.0.12M.08',
  ].filter(Boolean);
  for (const codec of options) {
    for (const hardwareAcceleration of accels) {
      const cfg = { ...base, codec, hardwareAcceleration, ...(codec.startsWith('avc1') ? { avc: { format: 'avc' } } : {}) };
      try {
        const { supported } = await VideoEncoder.isConfigSupported(cfg);
        if (supported) return cfg;
      } catch {
        /* try the next */
      }
    }
  }
  // The acceleration this session started with is not here (another machine).
  if (accel) return pickVideoConfig(w, h, prefer, null);
  throw Object.assign(new Error('This browser cannot encode video at this size.'), { code: 'codec' });
}

export function mbVideoCodec(codec) {
  if (codec.startsWith('avc')) return 'avc';
  if (codec.startsWith('vp09')) return 'vp9';
  if (codec.startsWith('av01')) return 'av1';
  if (codec.startsWith('hev') || codec.startsWith('hvc')) return 'hevc';
  return 'avc';
}

export async function pickAudioConfig(prefer) {
  const options = [
    prefer,
    'mp4a.40.2',
    'opus',
  ].filter(Boolean);
  for (const codec of options) {
    const cfg = { codec, sampleRate: AUDIO_RATE, numberOfChannels: 2, bitrate: codec === 'opus' ? 128000 : 160000 };
    try {
      const { supported } = await AudioEncoder.isConfigSupported(cfg);
      if (supported) return cfg;
    } catch {
      /* next */
    }
  }
  return null;
}

export const mbAudioCodec = (codec) => (codec.startsWith('mp4a') ? 'aac' : 'opus');
