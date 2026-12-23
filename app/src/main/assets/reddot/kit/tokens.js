// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// THE design tokens. The only file in the extension allowed to hold a colour,
// a font stack or a shadow literal (scripts/check-standard.mjs enforces it).
// Pages read them as CSS variables via applyTokens() and applyTheme(); the
// in-page parts (coverage strip, sight) read the object directly.
//
// Round B (2026-12-15) adds: the accent and its palettes, the light theme,
// glass, motion curves, the floating window's geometry and the sight.

export const tokens = {
  color: {
    surface: '#15171c',
    surfaceRaised: '#1d2027',
    line: '#2b303a',
    text: '#e9ebef',
    textDim: '#9aa3b1',
    rec: '#e5484d',
    catch: '#8b6cf0', // catching the site's own video: not red (filming), not the accent (downloads)
    covered: '#3fb37f',
    stall: '#f5a524',
    missing: '#353b46',
    button: '#272b34',
    buttonHover: '#323845',
    primary: '#e9ebef',
    onPrimary: '#15171c',
    focus: '#34e3c8',
    danger: '#ff6b6b',
    black: '#000000',
    white: '#ffffff',
    lineStrong: '#3a4150',
    // Pills: a tint of the state colour behind text in that colour.
    recSoft: 'rgba(229, 72, 77, 0.16)',
    recText: '#ff8a8d',
    stallSoft: 'rgba(245, 165, 36, 0.15)',
    coveredSoft: 'rgba(63, 179, 127, 0.14)',
    focusSoft: 'rgba(52, 227, 200, 0.15)',
    focusWash: 'rgba(52, 227, 200, 0.06)',
    stallLine: 'rgba(245, 165, 36, 0.5)',
    roughLine: 'rgba(245, 165, 36, 0.85)',
    scrim: 'rgba(0, 0, 0, 0.72)',
    // Round B
    glass: 'rgba(21, 23, 28, 0.78)',
    headTop: 'rgba(255, 255, 255, 0.035)',
    page: '#0b0c0f',
    pageCard: '#14161b',
    skel: '#1f232b',
    accent: '#34e3c8',
    accentSoft: 'rgba(52, 227, 200, 0.15)',
    accentWash: 'rgba(52, 227, 200, 0.06)',
    onAccent: '#06201b',
    hl: '#34e3c8',
    hlGlow: 'rgba(52, 227, 200, 0.55)',
    hlSoft: 'rgba(52, 227, 200, 0.18)',
    hlDash: '#f5a524',
    trimOut: 'rgba(0, 0, 0, 0.5)',
    trimOut2: 'rgba(0, 0, 0, 0.28)',
    handleShadow: 'rgba(0, 0, 0, 0.4)',
    recRing: 'rgba(229, 72, 77, 0.25)',
    recRingGlow: 'rgba(229, 72, 77, 0.8)',
    recRingLine: 'rgba(229, 72, 77, 0.7)',
    dimPage: 'rgba(0, 0, 0, 0.35)',
    struckTop: 'rgba(255, 255, 255, 0.07)',
    struckBottom: 'rgba(0, 0, 0, 0.18)',
    lightPool: 'rgba(255, 255, 255, 0.055)',
    hoverScrim: 'rgba(0, 0, 0, 0.45)',
    hoverBtn: 'rgba(255, 255, 255, 0.92)',
    sigMuted: '#7b878c',
  },
  // The light theme: only what differs from the dark one.
  light: {
    surface: '#f7f8fa',
    surfaceRaised: '#ffffff',
    line: '#e2e5ea',
    lineStrong: '#cdd2da',
    text: '#15171c',
    textDim: '#5d6573',
    recSoft: 'rgba(229, 72, 77, 0.12)',
    recText: '#c8323a',
    catch: '#6f4fd6',
    coveredSoft: 'rgba(63, 179, 127, 0.14)',
    covered: '#23905f',
    stallSoft: 'rgba(245, 165, 36, 0.16)',
    stall: '#b97508',
    missing: '#dfe3e9',
    button: '#eef0f3',
    buttonHover: '#e3e6eb',
    primary: '#15171c',
    onPrimary: '#ffffff',
    glass: 'rgba(250, 251, 252, 0.8)',
    headTop: 'rgba(0, 0, 0, 0.02)',
    page: '#eceef2',
    pageCard: '#ffffff',
    skel: '#e2e5ea',
    hlDash: '#d08a00',
    struckTop: 'rgba(255, 255, 255, 0.5)',
    struckBottom: 'rgba(0, 0, 0, 0.06)',
    lightPool: 'rgba(255, 255, 255, 0.4)',
  },
  // Accent palettes: [name, dark-theme colour, light-theme colour].
  palettes: {
    sight: ['Sight', '#34e3c8', '#0b9c86'],
    ember: ['Ember', '#ff8a3d', '#c25410'],
    violet: ['Violet', '#a78bfa', '#6b4ad6'],
    ocean: ['Ocean', '#5aa9ff', '#1d6ccf'],
    rose: ['Rose', '#ff5c8a', '#cc2a5b'],
  },
  // Defaults of the two colour settings (Appearance): your own accent, your own highlight.
  ownAccent: '#ff5c8a',
  ownHighlight: '#ffd23f',
  onAccentDark: '#08130f',
  rainbow: 'conic-gradient(#ff5c8a, #ffb23d, #7cf29a, #34e3c8, #5aa9ff, #a78bfa, #ff5c8a)',
  radius: { s: '6px', m: '10px', l: '14px', pill: '999px' },
  space: { 1: '4px', 2: '8px', 3: '12px', 4: '16px' },
  font: {
    family: 'system-ui, -apple-system, "Segoe UI", Roboto, sans-serif',
    mono: 'ui-monospace, "Cascadia Mono", Consolas, monospace',
    serif: '"SigFraunces", Georgia, serif',
    xs: '10px',
    s: '11px',
    m: '12.5px',
    l: '14px',
    regular: '400',
    medium: '550',
    bold: '650',
  },
  shadow: '0 10px 30px rgba(0, 0, 0, 0.45)',
  shadowCard: '0 6px 18px rgba(0, 0, 0, 0.35)',
  shadowWin: '0 24px 60px rgba(0, 0, 0, 0.55), 0 2px 8px rgba(0, 0, 0, 0.35)',
  shadowTag: '0 4px 14px rgba(0, 0, 0, 0.35)',
  shadowHandle: '0 2px 6px rgba(0, 0, 0, 0.4)',
  shadowToggle: '0 1px 3px rgba(0, 0, 0, 0.35)',
  shadowCardLight: '0 6px 18px rgba(20, 24, 32, 0.1)',
  shadowWinLight: '0 24px 60px rgba(20, 24, 32, 0.22), 0 2px 8px rgba(20, 24, 32, 0.12)',
  glowRec: '0 0 0 3px rgba(229, 72, 77, 0.18)',
  motion: { fast: '150ms', med: '220ms', slow: '320ms', blink: '1.2s', slide: '1.1s' },
  ease: {
    out: 'cubic-bezier(.2,.8,.2,1)',
    emph: 'cubic-bezier(.2,0,0,1)',
    spring: 'cubic-bezier(.34,1.45,.64,1)',
  },
  dock: {
    width: 340, // the desktop window's default width (Normal)
    widths: { compact: 310, normal: 340, large: 390 },
    top: 16,
    margin: 12, // distance from the screen edge
    snap: 28, // a window this close to an edge snaps to it
    pill: { w: 150, h: 40 },
    // Desktop limits are shares of the screen width, never under the layout's 300px.
    desktop: { minW: 300, minShare: 0.2, maxShare: 0.45, minH: 240, minHShare: 0.3 },
    // Touch screens: one layout DOCK_W wide, scaled to the window (zoom = width / layoutW).
    layoutW: 405,
    zMin: 2 / 3, // never drawn smaller: entry names stay 8px or more
    phoneShort: 600, // a touch screen whose short side is under this is a phone
    touch: { phone: { min: 0.85, def: 1, max: 1 }, tablet: { min: 0.4, def: 0.5, max: 0.65 } },
    touchMargin: 8,
    touchMinH: 110,
    touchMinHShare: 0.16,
    phoneHeights: { compact: 0.24, normal: 0.29, large: 0.37 },
    tabWidth: 64,
    tabHeight: 96,
  },
  strip: { height: 4 },
  // Card thumbnails: drawn at w x h in the dock, captured at twice that.
  thumb: { w: 64, h: 36, capture: { w: 128, h: 72 } },
  // A save that has not moved for this long is called stuck.
  stuckMs: 20000,
  outline: { width: 3, glow: '0 0 0 9999px rgba(0, 0, 0, 0.25)' },
  // Press and hold, on touch screens: a preview (catch mode), an entry (shows its video).
  holdMs: 450,
  entryHoldMs: 400,
  z: 2147483647,
};

// "#rrggbb" + alpha -> an rgba() string.
export function alpha(hex, a) {
  const n = parseInt(String(hex).replace('#', '').slice(0, 6), 16);
  if (!Number.isFinite(n)) return `rgba(0, 0, 0, ${a})`;
  return `rgba(${n >> 16}, ${(n >> 8) & 255}, ${n & 255}, ${a})`;
}

// Relative luminance (WCAG), 0..1.
export function luminance(hex) {
  const n = parseInt(String(hex).replace('#', '').slice(0, 6), 16) || 0;
  const c = [n >> 16, (n >> 8) & 255, n & 255].map((v) => {
    v /= 255;
    return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
}

// Text on an accent: near-black on a light accent, white on a dark one.
export const onAccent = (hex) => (luminance(hex) > 0.35 ? tokens.onAccentDark : tokens.color.white);

export function applyTokens(el = document.documentElement) {
  const set = (name, value) => el.style.setProperty(name, String(value));
  for (const [k, v] of Object.entries(tokens.color)) set(`--c-${k}`, v);
  for (const [k, v] of Object.entries(tokens.radius)) set(`--r-${k}`, v);
  for (const [k, v] of Object.entries(tokens.space)) set(`--s-${k}`, v);
  for (const [k, v] of Object.entries(tokens.font)) set(`--f-${k}`, v);
  set('--shadow', tokens.shadow);
  set('--shadow-card', tokens.shadowCard);
  set('--shadow-win', tokens.shadowWin);
  set('--shadow-tag', tokens.shadowTag);
  set('--shadow-handle', tokens.shadowHandle);
  set('--shadow-toggle', tokens.shadowToggle);
  set('--glow-rec', tokens.glowRec);
  set('--rainbow', tokens.rainbow);
  for (const [k, v] of Object.entries(tokens.motion)) set(`--m-${k}`, v);
  for (const [k, v] of Object.entries(tokens.ease)) set(`--e-${k}`, v);
  set('--dock-width', `${tokens.dock.width}px`);
  set('--dock-r', '14px');
  set('--thumb-w', `${tokens.thumb.w}px`);
  set('--thumb-h', `${tokens.thumb.h}px`);
  set('--hl-t', '3px');
}
