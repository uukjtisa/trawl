// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// What this browser offers. Every Chromium browser installs the extension,
// but not every one implements every API: a phone build may have no tab
// capture or download manager, an older one no offscreen documents. A
// missing API turns off only its own feature, and never stops the worker
// from loading (an unguarded listener on a missing API would).

export const caps = {
  offscreen: !!globalThis.chrome?.offscreen?.createDocument,
  contexts: !!globalThis.chrome?.runtime?.getContexts,
  tabCapture: !!globalThis.chrome?.tabCapture?.getMediaStreamId,
  downloads: !!globalThis.chrome?.downloads?.download,
  dnr: !!globalThis.chrome?.declarativeNetRequest?.updateSessionRules,
  webRequest: !!globalThis.chrome?.webRequest?.onHeadersReceived,
  webNavigation: !!globalThis.chrome?.webNavigation?.onCompleted,
  alarms: !!globalThis.chrome?.alarms?.create,
  // A phone browser (Kiwi, Edge or Yandex on Android...): no Save as dialog,
  // no folder picker, no tab capture to keep background tabs going.
  mobile: !!globalThis.navigator?.userAgentData?.mobile || /Android|Mobile/i.test(globalThis.navigator?.userAgent || ''),
};

// The sink runs in an offscreen document where it can; otherwise (no
// offscreen API, or no download manager, which then needs a page that can
// click a download link) in a tab of its own.
// (Read at call time: the e2e tests switch capabilities off to try the fallbacks.)
export const sinkInTab = () => !caps.offscreen || !caps.contexts || !caps.downloads;
