// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The thin coverage strip along the top edge of the recorded video, so the
// covered / missing / stalled parts are visible on the player itself. It
// never takes clicks and sits at the top so the site's own scrub bar stays
// reachable.

import { tokens } from '../kit/tokens.js';
import { coarse, coarsePoints } from '../kit/ranges.js';

export class Strip {
  constructor(video) {
    this.v = video;
    this.host = document.createElement('reddot-strip');
    this.host.style.cssText = `all: initial; position: fixed; left: 0; top: 0; width: 0; height: ${tokens.strip.height}px; z-index: ${tokens.z}; pointer-events: none; display: none;`;
    this.root = this.host.attachShadow({ mode: 'closed' });
    this.bar = document.createElement('div');
    this.bar.style.cssText = `position: absolute; inset: 0; background: ${tokens.color.missing}; opacity: 0.92; overflow: hidden;`;
    this.root.append(this.bar);
    this.place();
    this.timer = setInterval(() => this.reposition(), 200);
    this.onFs = () => this.place();
    document.addEventListener('fullscreenchange', this.onFs);
    this.reposition();
  }

  // Inside a fullscreen container the strip must live in that container to
  // stay visible. When the <video> itself is fullscreen nothing can overlay it.
  place() {
    const fs = document.fullscreenElement;
    const parent = fs && fs !== this.v && fs.contains(this.v) ? fs : document.documentElement;
    if (this.host.parentNode !== parent) parent.append(this.host);
  }

  reposition() {
    const r = this.v.getBoundingClientRect();
    const visible = r.width > 40 && r.height > 20 && r.bottom > 0 && r.top < innerHeight && this.v.isConnected && document.fullscreenElement !== this.v;
    this.host.style.display = visible ? 'block' : 'none';
    if (!visible) return;
    this.host.style.left = `${r.left}px`;
    this.host.style.top = `${Math.max(0, r.top)}px`;
    this.host.style.width = `${r.width}px`;
  }

  update(summary) {
    if (!summary) return;
    const sig = JSON.stringify([summary.scale, summary.covered, summary.stalls]);
    if (sig === this.sig) return;
    this.sig = sig;
    const scale = summary.scale || 1;
    const frag = document.createDocumentFragment();
    const seg = (start, end, color, minPx = 0) => {
      const d = document.createElement('div');
      const left = (start / scale) * 100;
      const width = ((end - start) / scale) * 100;
      d.style.cssText = `position: absolute; top: 0; bottom: 0; left: ${left}%; width: max(${minPx}px, ${width}%); background: ${color};`;
      frag.append(d);
    };
    for (const [s, e] of coarse(summary.covered, scale)) seg(s, e, tokens.color.covered);
    for (const t of coarsePoints(summary.stalls, scale)) seg(t, t, tokens.color.stall, 2);
    this.bar.replaceChildren(frag);
  }

  destroy() {
    clearInterval(this.timer);
    document.removeEventListener('fullscreenchange', this.onFs);
    this.host.remove();
  }
}
