// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The sight: RedDot's highlight on a video in the page (replaces the v1.1
// outline). Shown on a video while its card in the dock is hovered, when
// hover mode catches a preview, and on a phone when a video is tapped or an
// entry is held. Settings, Appearance: style (sight / glow ring / frame),
// animation (lock on / sweep / pulse / none; every one works with every
// style), colour, thickness, dashed outline (on by default), dimming (off by
// default) and what a click inside it does.
//
// It never takes the pointer (the page keeps its hover, so a preview keeps
// playing). A click that lands inside it, when "Picks the video" is set, is
// caught before the page sees it and picks the video in the dock.

import { applyTokens, tokens } from '../kit/tokens.js';
import { applyTheme } from '../kit/theme.js';

export const SIGHT_CSS = `
:host{all:initial}
.hl{position:fixed;left:0;top:0;width:0;height:0;pointer-events:none;opacity:0;transition:opacity var(--m-fast);font-family:var(--f-family);z-index:1}
.hl.on{opacity:1}
.br{position:absolute;width:24px;height:24px;border:var(--hl-t) solid var(--c-hl);filter:drop-shadow(0 0 6px var(--c-hlGlow));box-sizing:border-box}
.br.tl{left:-7px;top:-7px;border-right:0;border-bottom:0;border-top-left-radius:7px;--bx:-3px;--by:-3px}
.br.tr{right:-7px;top:-7px;border-left:0;border-bottom:0;border-top-right-radius:7px;--bx:3px;--by:-3px}
.br.bl{left:-7px;bottom:-7px;border-right:0;border-top:0;border-bottom-left-radius:7px;--bx:-3px;--by:3px}
.br.brr{right:-7px;bottom:-7px;border-left:0;border-top:0;border-bottom-right-radius:7px;--bx:3px;--by:3px}
.ret{position:absolute;left:50%;top:50%;width:12px;height:12px;margin:-6px 0 0 -6px;border-radius:50%;background:var(--c-rec);box-shadow:0 0 0 3px var(--c-recRing),0 0 14px var(--c-recRingGlow)}
.ret::after{content:'';position:absolute;inset:-9px;border-radius:50%;border:1.5px solid var(--c-recRingLine);animation:ring 1.6s var(--e-out) infinite}
@keyframes ring{0%{transform:scale(.4);opacity:.9}100%{transform:scale(1.5);opacity:0}}
.tag{position:absolute;left:-7px;top:-2.9em;display:flex;align-items:center;padding:.27em .8em .27em .64em;border-radius:999px;background:var(--c-hl);color:var(--c-onHl);font-size:clamp(14px,1.7vmin,24px);font-weight:650;line-height:1.45;white-space:nowrap;max-width:calc(100% + 14px);overflow:hidden;box-shadow:var(--shadow-tag);box-sizing:border-box}
.tag::before{content:'';width:.6em;height:.6em;border-radius:50%;background:var(--c-rec);margin-right:.5em;flex:none}
.hl.tagin .tag{top:.6em;left:.6em;max-width:calc(100% - 16px)}
.hlname{overflow:hidden;text-overflow:ellipsis}
.tv:not(:empty){margin-right:4px}
.hl.on.a-lock{animation:lockon 460ms var(--e-spring)}
@keyframes lockon{from{transform:scale(1.18);opacity:0}}
.hl.on.a-lock .br{animation:breathe 1.6s ease-in-out .46s infinite}
.hl.on.a-pulse .br{animation:breathe 1.4s ease-in-out infinite,glow 1.4s ease-in-out infinite}
@keyframes glow{50%{filter:drop-shadow(0 0 16px var(--c-hlGlow));opacity:.6}}
@keyframes flash{0%,35%{filter:drop-shadow(0 0 18px var(--c-hl)) brightness(1.6)}}
@keyframes breathe{50%{transform:translate(var(--bx),var(--by))}}
.sweep{position:absolute;inset:0;overflow:hidden;border-radius:6px;display:none}
.hl.a-sweep .sweep{display:block}
.sweep::after{content:'';position:absolute;left:0;right:0;height:34%;background:linear-gradient(180deg,transparent,var(--c-hlSoft),transparent);animation:sweep 1.8s linear infinite}
@keyframes sweep{from{top:-34%}to{top:100%}}
.hl.s-ring .br,.hl.s-frame .br{display:none}
.hl.s-ring::before{content:'';position:absolute;inset:-5px;border-radius:12px;padding:var(--hl-t);background:conic-gradient(from var(--ang,0deg),var(--c-hl),transparent 30%,var(--c-hl) 50%,transparent 80%,var(--c-hl));-webkit-mask:linear-gradient(black 0 0) content-box,linear-gradient(black 0 0);-webkit-mask-composite:xor;mask-composite:exclude;filter:drop-shadow(0 0 6px var(--c-hlGlow))}
.hl.s-ring:not(.a-sweep)::before{background:var(--c-hl)}
.hl.s-ring.a-sweep::before{animation:spin 1.8s linear infinite}
@property --ang{syntax:'<angle>';inherits:false;initial-value:0deg}
@keyframes spin{to{--ang:360deg}}
.hl.s-frame::before{content:'';position:absolute;inset:-4px;border:var(--hl-t) solid var(--c-hl);border-radius:8px;filter:drop-shadow(0 0 6px var(--c-hlGlow))}
.hl.on.a-lock.s-ring::before,.hl.on.a-lock.s-frame::before{animation:flash 700ms var(--e-out)}
.hl.on.a-pulse.s-ring::before,.hl.on.a-pulse.s-frame::before{animation:glow 1.4s ease-in-out infinite}
.hl.dim{box-shadow:0 0 0 9999px var(--c-dimPage)}
.dash{position:absolute;inset:-3px;border:1.5px dashed var(--c-hlDash);pointer-events:none}
.hl.nodash .dash{display:none}
.press{position:fixed;width:44px;height:44px;margin:-22px 0 0 -22px;border-radius:50%;opacity:0;pointer-events:none;background:conic-gradient(var(--c-white) calc(var(--hp,0)*1%),var(--c-hoverScrim) 0);-webkit-mask:radial-gradient(farthest-side,transparent calc(100% - 4px),black calc(100% - 4px));mask:radial-gradient(farthest-side,transparent calc(100% - 4px),black calc(100% - 4px))}
.press.on{opacity:1;animation:hold var(--hold) linear forwards}
@property --hp{syntax:'<number>';inherits:false;initial-value:0}
@keyframes hold{to{--hp:100}}
:host(.motion-off) *,:host(.motion-off) *::before,:host(.motion-off) *::after{animation:none!important;transition:none!important}
:host(.motion-reduced) .sweep::after,:host(.motion-reduced) .br,:host(.motion-reduced) .hl.s-ring::before,:host(.motion-reduced) .ret::after{animation:none!important}
`;

const LINGER_MS = 4000;
// Room the label needs above the video: it is sized to the window (CSS above).
const tagRoom = () => Math.max(36, Math.min(Math.max(14, Math.min(innerWidth, innerHeight) * 0.017), 24) * 2.9);

export class Sight {
  constructor({ onPick } = {}) {
    this.onPick = onPick || (() => {});
    this.settings = null;
    this.v = null;
    this.until = 0;
    this.touch = matchMedia('(pointer: coarse)').matches;
    this.swallow = false;
    this.guard = (e) => this.onPointer(e);
    for (const t of ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click']) window.addEventListener(t, this.guard, true);
  }

  build() {
    if (this.host) return;
    this.host = document.createElement('reddot-outline');
    this.host.style.cssText = `all: initial; position: fixed; inset: 0; z-index: ${tokens.z}; pointer-events: none; display: block;`;
    // The page has none of RedDot's base values (font, shadows, timings): the
    // theme only adds colours, so without these the label fell back to serif.
    applyTokens(this.host);
    const root = this.host.attachShadow({ mode: 'closed' });
    const style = document.createElement('style');
    style.textContent = SIGHT_CSS;
    this.box = document.createElement('div');
    this.box.className = 'hl';
    this.box.innerHTML =
      '<span class="br tl"></span><span class="br tr"></span><span class="br bl"></span><span class="br brr"></span>' +
      '<span class="sweep"></span><span class="dash"></span><span class="ret"></span><span class="tag"><span class="tv"></span><span class="hlname"></span></span>';
    this.ring = document.createElement('div');
    this.ring.className = 'press';
    this.ring.style.setProperty('--hold', `${tokens.holdMs}ms`);
    root.append(style, this.box, this.ring);
    this.name = this.box.querySelector('.hlname');
    this.tv = this.box.querySelector('.tv');
    if (this.settings) this.apply(this.settings);
  }

  apply(settings) {
    this.settings = settings;
    if (!this.host) return;
    applyTheme(this.host, settings);
    const hl = settings.hl;
    const c = this.box.classList;
    c.remove('s-sight', 's-ring', 's-frame', 'a-lock', 'a-sweep', 'a-pulse', 'a-none');
    c.add(`s-${hl.style}`, `a-${hl.anim}`);
    c.toggle('dim', !!hl.dim);
    c.toggle('nodash', !hl.dash);
    this.tv.textContent = hl.click === 'pick' ? (this.touch ? 'Tap to pick ·' : 'Click to pick ·') : '';
  }

  attach() {
    const fs = document.fullscreenElement;
    const parent = fs && !(fs instanceof HTMLMediaElement) ? fs : document.documentElement;
    if (this.host.parentNode !== parent) parent.append(this.host);
  }

  // Show on a video for ms (a hover keeps renewing it).
  show(v, { name = '', ms = LINGER_MS } = {}) {
    if (!v) return;
    this.build();
    this.attach();
    const again = this.v !== v || !this.box.classList.contains('on');
    this.v = v;
    this.until = Date.now() + ms;
    this.name.textContent = name;
    this.place();
    if (again) {
      // Replays the arrival animation for a new target.
      this.box.classList.remove('on');
      void this.box.offsetWidth;
      this.box.classList.add('on');
    }
    if (!this.raf) this.loop();
  }

  loop() {
    this.raf = requestAnimationFrame(() => {
      this.raf = null;
      if (!this.v) return;
      if (!this.v.isConnected || Date.now() > this.until) {
        this.hide(true);
        return;
      }
      this.place();
      this.loop();
    });
  }

  rect() {
    return this.v ? this.v.getBoundingClientRect() : null;
  }

  place() {
    const r = this.rect();
    if (!r) return;
    Object.assign(this.box.style, { left: `${r.left}px`, top: `${r.top}px`, width: `${r.width}px`, height: `${r.height}px` });
    // Where it is, readable from the page (the shadow root is closed): the e2e suite checks it.
    const box = `${Math.round(r.left)},${Math.round(r.top)},${Math.round(r.width)},${Math.round(r.height)}`;
    if (this.host.dataset.box !== box) this.host.dataset.box = box;
    // No room above: the label goes inside.
    this.box.classList.toggle('tagin', r.top < tagRoom());
  }

  // soon: fade out shortly (the pointer left a card), unless shown again.
  hide(now = false) {
    if (!this.host) return;
    if (!now) {
      this.until = Math.min(this.until, Date.now() + 350);
      return;
    }
    cancelAnimationFrame(this.raf);
    this.raf = null;
    this.v = null;
    this.box.classList.remove('on');
    delete this.host.dataset.box;
  }

  showing(v) {
    return !!this.v && (!v || this.v === v) && this.box?.classList.contains('on') && Date.now() < this.until;
  }

  inside(x, y) {
    const r = this.rect();
    return !!r && x >= r.left && x <= r.right && y >= r.top && y <= r.bottom;
  }

  // A click inside a shown sight picks its video; the page never sees it.
  onPointer(e) {
    if (e.type === 'pointerdown' || e.type === 'mousedown') {
      this.downIn = this.showing() && this.settings?.hl.click === 'pick' && this.inside(e.clientX, e.clientY);
      if (e.type === 'pointerdown' && !this.downIn) this.swallow = false;
    }
    if (this.swallow) {
      e.preventDefault();
      e.stopImmediatePropagation();
      if (e.type === 'click') this.swallow = false;
      return;
    }
    if (!this.downIn) return;
    e.preventDefault();
    e.stopImmediatePropagation();
    if (e.type === 'click') {
      this.downIn = false;
      const v = this.v;
      if (v) this.onPick(v);
    }
  }

  // Swallow the rest of this press (a held preview: the page must not open it).
  swallowPress() {
    this.swallow = true;
  }

  // The press-and-hold ring at a touch point (catch mode on a phone).
  pressAt(x, y) {
    this.build();
    this.attach();
    Object.assign(this.ring.style, { left: `${x}px`, top: `${y}px` });
    this.ring.classList.remove('on');
    void this.ring.offsetWidth;
    this.ring.classList.add('on');
  }

  pressEnd() {
    this.ring?.classList.remove('on');
  }

  destroy() {
    for (const t of ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click']) window.removeEventListener(t, this.guard, true);
    cancelAnimationFrame(this.raf);
    this.host?.remove();
    this.host = null;
  }
}
