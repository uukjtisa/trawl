// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Notices that this page is in a live call. Runs in the page's own world
// (Settings, Calls, "Show RedDot when a call starts"; not there when off).
//
// It looks at the page's call connections and says one thing to the watcher
// beside it (call-watch.js): someone's sound or picture is coming in, and
// whether the user's own sound goes out. It reads nothing of the call, keeps
// nothing and changes nothing the page does.
//
// A classic script on purpose (content scripts cannot be modules).
(() => {
  const proto = window.RTCPeerConnection?.prototype;
  if (!proto?.setRemoteDescription || window.__reddotCall) return;
  Object.defineProperty(window, '__reddotCall', { value: true });
  const LOOK_MS = 2000;
  const GONE_MS = 6000; // a call that reconnects is still the same call
  const open = new Set();
  let timer = 0;
  let said = '';
  let lastOn = 0;

  const say = (on, sending) => {
    const text = JSON.stringify({ on, sending });
    if (text === said) return;
    said = text;
    document.dispatchEvent(new CustomEvent('reddot-call', { detail: text }));
  };

  function look() {
    let on = false;
    let sending = false;
    for (const pc of open) {
      if (pc.connectionState === 'closed' || pc.connectionState === 'failed') {
        open.delete(pc);
        continue;
      }
      if (pc.connectionState !== 'connected') continue;
      if (pc.getReceivers().some((r) => r.track?.readyState === 'live' && !r.track.muted)) on = true;
      if (pc.getSenders().some((s) => s.track?.kind === 'audio' && s.track.readyState === 'live')) sending = true;
    }
    if (on) {
      lastOn = Date.now();
      say(true, sending);
    } else if (said && Date.now() - lastOn > GONE_MS) say(false, false);
    if (!open.size && !said.includes('true')) {
      clearInterval(timer);
      timer = 0;
    }
  }

  const real = proto.setRemoteDescription;
  proto.setRemoteDescription = function setRemoteDescription(...args) {
    try {
      open.add(this);
      timer ||= setInterval(look, LOOK_MS);
    } catch {
      /* the page's call goes on */
    }
    return real.apply(this, args);
  };
})();
