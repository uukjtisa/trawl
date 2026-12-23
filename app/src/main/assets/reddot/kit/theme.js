// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The look the Appearance settings ask for, applied to a page or a shadow
// root host: theme (dark / light / system), accent palette or own colour,
// the highlight's colour and thickness, animations, dock size, surface and
// corners. Every RedDot surface calls applyTheme() with the same settings,
// so a change in the hub shows in every open dock and sight at once.

import { tokens, alpha, onAccent } from './tokens.js';

export function isLight(look) {
  if (look.theme === 'light') return true;
  if (look.theme === 'system') {
    try {
      return matchMedia('(prefers-color-scheme: light)').matches;
    } catch {
      return false;
    }
  }
  return false;
}

export function accentOf(look, light) {
  if (look.palette === 'own') return look.own || tokens.ownAccent;
  const p = tokens.palettes[look.palette] || tokens.palettes.sight;
  return light ? p[2] : p[1];
}

// Animations: Full plays as Reduced when the system asks for less motion.
export function motionOf(dock) {
  let reduce = false;
  try {
    reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
  } catch {
    /* no media queries */
  }
  if (dock.motion === 'full' && reduce) return 'reduced';
  return dock.motion || 'full';
}

// CSS variables for these settings.
export function themeVars(s) {
  const light = isLight(s.look);
  const vars = {};
  for (const [k, v] of Object.entries(tokens.color)) vars[`--c-${k}`] = v;
  if (light) for (const [k, v] of Object.entries(tokens.light)) vars[`--c-${k}`] = v;
  const acc = accentOf(s.look, light);
  vars['--c-accent'] = acc;
  vars['--c-accentSoft'] = alpha(acc, light ? 0.14 : 0.16);
  vars['--c-accentWash'] = alpha(acc, light ? 0.07 : 0.06);
  vars['--c-onAccent'] = onAccent(acc);
  // The v1.1 "focus" colour (direct copies, progress, focus rings) is the accent now.
  vars['--c-focus'] = acc;
  vars['--c-focusSoft'] = vars['--c-accentSoft'];
  vars['--c-focusWash'] = vars['--c-accentWash'];
  const hc = s.hl.col === 'own' ? s.hl.own || tokens.ownHighlight : acc;
  vars['--c-hl'] = hc;
  vars['--c-hlGlow'] = alpha(hc, 0.55);
  vars['--c-hlSoft'] = alpha(hc, 0.2);
  vars['--c-onHl'] = onAccent(hc);
  vars['--hl-t'] = `${Math.max(2, Math.min(5, Number(s.hl.thick) || 3))}px`;
  vars['--dock-r'] = `${Number(s.dock.corn) || 14}px`;
  vars['--shadow-card'] = light ? tokens.shadowCardLight : tokens.shadowCard;
  vars['--shadow-win'] = light ? tokens.shadowWinLight : tokens.shadowWin;
  return { vars, light, accent: acc, motion: motionOf(s.dock) };
}

// Sets the variables on el and the matching classes on cls (often the same
// element): light, motion-reduced / motion-off, dock-compact / dock-large,
// surface-glass.
export function applyTheme(el, s, cls = el) {
  const t = themeVars(s);
  for (const [k, v] of Object.entries(t.vars)) el.style.setProperty(k, v);
  const c = cls.classList;
  c.toggle('light', t.light);
  c.remove('motion-reduced', 'motion-off');
  if (t.motion !== 'full') c.add(`motion-${t.motion}`);
  c.remove('dock-compact', 'dock-large');
  if (s.dock.size !== 'normal') c.add(`dock-${s.dock.size}`);
  c.toggle('surface-glass', s.dock.surf === 'glass');
  try {
    el.style.colorScheme = t.light ? 'light' : 'dark';
  } catch {
    /* fine */
  }
  return t;
}

// Re-apply when the system theme or motion preference changes.
export function watchSystem(fn) {
  const qs = ['(prefers-color-scheme: light)', '(prefers-reduced-motion: reduce)'];
  for (const q of qs) {
    try {
      matchMedia(q).addEventListener('change', fn);
    } catch {
      /* no media queries */
    }
  }
}
