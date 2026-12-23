// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Phone or computer. The browser's own answer (User-Agent Client Hints)
// where it gives one, else its user-agent string; a coarse pointer means a
// finger, whatever the device. The dock and the recorder tailor to these.

export function platform() {
  const uad = globalThis.navigator?.userAgentData;
  const ua = globalThis.navigator?.userAgent || '';
  const mobile = uad && typeof uad.mobile === 'boolean' ? uad.mobile : /Android|iPhone|iPad|Mobi/i.test(ua);
  const touch = !!globalThis.matchMedia?.('(pointer: coarse)').matches;
  return { mobile, touch, kind: mobile ? 'phone' : 'computer' };
}
