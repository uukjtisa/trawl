// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Is this the file the player was given? A player that loads a plain file
// cuts it up for the browser but leaves the frames as they are, so a run of
// frame sizes seen on the way into the player (content/catch-page.js) stands
// in that file's own index, and in no other's. Lengths only suggest: two
// clips of a feed can be 14.33 and 14.53 s long.

const VARIED = 6; // a still picture's frames are all one size, which says nothing

export const printKey = (print) => print.join();

// Which of the page's players a file was given. prints: the players on the
// page now, past: the ones gone (both Map key -> print). gone: only a player
// that has gone, so a clip scrolled past.
export function playedBy(frames, prints, past) {
  const played = [...prints].filter(([, p]) => holds(frames, p)).map(([k]) => k);
  return { played, gone: !played.length && [...past.values()].some((p) => holds(frames, p)) };
}

// frames: every frame size of a file, in order. print: a run of them.
export function holds(frames, print) {
  if (!frames?.length || !print?.length || new Set(print).size < VARIED) return false;
  for (let i = 0; i + print.length <= frames.length; i++) {
    let n = 0;
    while (n < print.length && frames[i + n] === print[n]) n += 1;
    if (n === print.length) return true;
  }
  return false;
}
