// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Ranges as a bar draws them. Anything closer than one step of a 600-step
// bar reads as one, so a recording broken into hundreds of tiny pieces draws
// a few dozen elements, not hundreds: repainting hundreds of striped
// elements several times a second once froze the whole computer.

export function coarse(ranges, scale, steps = 600) {
  const step = (scale || 1) / steps;
  const out = [];
  for (const [s, e] of [...(ranges || [])].sort((a, b) => a[0] - b[0])) {
    const last = out[out.length - 1];
    if (last && s - last[1] < step) last[1] = Math.max(last[1], e);
    else out.push([s, e]);
  }
  return out;
}

// Points (stall marks) closer than one step keep only the first.
export function coarsePoints(points, scale, steps = 600) {
  const step = (scale || 1) / steps;
  const out = [];
  for (const t of [...(points || [])].sort((a, b) => a - b)) if (!out.length || t - out[out.length - 1] >= step) out.push(t);
  return out;
}

// Ranges as time: sorted, and anything that touches (or is within `near`)
// made one.
export function merge(ranges, near = 0) {
  const out = [];
  for (const [s, e] of ranges.filter((r) => r[1] > r[0]).sort((a, b) => a[0] - b[0])) {
    const last = out[out.length - 1];
    if (last && s <= last[1] + near) last[1] = Math.max(last[1], e);
    else out.push([s, e]);
  }
  return out;
}

// What of [s, e] none of the (merged) ranges holds.
export function uncovered(s, e, held) {
  const out = [];
  let at = s;
  for (const [a, b] of held) {
    if (b <= at) continue;
    if (a >= e) break;
    if (a > at) out.push([at, a]);
    at = Math.max(at, b);
  }
  if (at < e) out.push([at, e]);
  return out;
}
