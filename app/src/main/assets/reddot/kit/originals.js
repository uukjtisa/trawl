// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// Where the original of an image a page shows is. Pages show a smaller copy
// than they have: a srcset or <picture> lists bigger ones, a link around the
// image goes to the full file, a lazy-loading attribute holds the real
// address, and some sites name their sizes in the address (a known-sites
// table). Every address here is only a guess until the sink has fetched it
// and found an image at least as big as the one shown (sink/images.js);
// what is shown is always the last one tried.
//
// facts (content/images.js): { shown, srcset: [text...], lazy: [url...],
// link, w, h } with addresses already made absolute.

// Attributes lazy loaders keep the real address in, most specific first.
export const LAZY_ATTRS = ['data-orig-file', 'data-full', 'data-fullsrc', 'data-full-src', 'data-hi-res-src', 'data-zoom-image', 'data-large-file', 'data-large', 'data-original', 'data-src', 'data-lazy-src', 'data-lazy'];
export const LAZY_SRCSET = ['data-srcset', 'data-lazy-srcset'];

export const IMAGE_EXT = /\.(jpe?g|png|gif|webp|avif|bmp|svg|jxl|tiff?)(\?|#|$)/i;

// "a.jpg 480w, b.jpg 960w" -> [{ url, w, x }]. Commas inside an address
// (a CDN's "w_400,h_300") are kept: an entry ends at a comma that follows
// whitespace-free text and a descriptor, or the end.
export function parseSrcset(text, base = undefined) {
  const out = [];
  const s = String(text || '').trim();
  let i = 0;
  while (i < s.length) {
    while (i < s.length && /[\s,]/.test(s[i])) i++;
    let j = i;
    while (j < s.length && !/\s/.test(s[j])) j++;
    let url = s.slice(i, j);
    let desc = '';
    if (url.endsWith(',')) url = url.replace(/,+$/, '');
    else {
      const k = s.indexOf(',', j);
      desc = s.slice(j, k < 0 ? s.length : k).trim();
      j = k < 0 ? s.length : k + 1;
    }
    i = j;
    if (!url) continue;
    const w = /(\d+)w/.exec(desc)?.[1];
    const x = /([\d.]+)x/.exec(desc)?.[1];
    try {
      out.push({ url: new URL(url, base).href, w: w ? Number(w) : 0, x: x ? Number(x) : w ? 0 : 1 });
    } catch {
      /* not an address */
    }
  }
  return out;
}

// The biggest entry of every srcset given (a <picture>'s sources and the
// image's own): by width when they say it, else by density.
export function largest(srcsets, base) {
  let best = null;
  for (const text of srcsets || []) {
    for (const e of parseSrcset(text, base)) {
      if (!best || e.w > best.w || (e.w === best.w && e.x > best.x)) best = e;
    }
  }
  return best;
}

// Sites that name an image's size in its address: the address of the
// biggest. Guesses, each checked before it is kept.
const KNOWN = [
  // X (Twitter): ?format=jpg&name=small, or the older "id.jpg:large".
  [/^https:\/\/pbs\.twimg\.com\/media\//i, (u) => {
    const m = /^(.*\/media\/[^.?:]+)\.(jpe?g|png|webp)(?::\w+)?$/i.exec(u.origin + u.pathname);
    if (m) return `${m[1]}?format=${m[2].toLowerCase()}&name=orig`;
    if (u.searchParams.has('format')) {
      u.searchParams.set('name', 'orig');
      return u.href;
    }
    return null;
  }],
  // Pinterest: i.pinimg.com/236x/ab/cd/ef/x.jpg -> /originals/...
  [/^https:\/\/i\.pinimg\.com\/\d+x(\d+)?(_\w+)?\//i, (u) => `${u.origin}${u.pathname.replace(/^\/\d+x(\d+)?(_\w+)?\//, '/originals/')}`],
  // Reddit: preview.redd.it/x.jpg?width=640&... -> i.redd.it/x.jpg
  [/^https:\/\/preview\.redd\.it\//i, (u) => `https://i.redd.it${u.pathname}`],
  // Wikimedia: .../thumb/a/ab/File.jpg/220px-File.jpg -> .../a/ab/File.jpg
  [/^https:\/\/upload\.wikimedia\.org\/.*\/thumb\//i, (u) => {
    const m = /^(.*)\/thumb\/(.+)\/[^/]+$/.exec(u.pathname);
    return m ? `${u.origin}${m[1]}/${m[2]}` : null;
  }],
  // Imgur: abcdefgm.jpg (a size letter after the 7-letter id) -> abcdefg.jpg
  [/^https:\/\/i\.imgur\.com\/\w{8}\./i, (u) => {
    const m = /^\/(\w{7})[smlthb]\.(\w+)$/.exec(u.pathname);
    return m ? `${u.origin}/${m[1]}.${m[2]}` : null;
  }],
  // Unsplash: the photo without its resize asks.
  [/^https:\/\/images\.unsplash\.com\/photo-/i, (u) => (u.search ? `${u.origin}${u.pathname}` : null)],
  // Google's image hosts (Photos, Blogger, YouTube channel art): =s640 etc.
  [/^https:\/\/(lh\d|[a-z0-9-]+\.googleusercontent)\.com\/.+=[swh]\d+/i, (u) => u.href.replace(/=[swh]\d+[^/?#]*$/, '=s0')],
];

export function knownOriginal(url) {
  let u;
  try {
    u = new URL(url);
  } catch {
    return null;
  }
  for (const [test, make] of KNOWN) {
    if (!test.test(u.href)) continue;
    try {
      const out = make(new URL(u.href));
      return out && out !== url ? out : null;
    } catch {
      return null;
    }
  }
  return null;
}

// Every address to try, in order: what a known site says is the original,
// the file the image links to, the biggest srcset entry, what lazy loading
// kept, and last what is shown. Once each.
export function candidates(facts) {
  const seen = new Set();
  const out = [];
  const add = (url, why) => {
    if (!url || seen.has(url) || !/^(https?:|data:image\/|blob:)/i.test(url)) return;
    seen.add(url);
    out.push({ url, why });
  };
  const big = largest(facts.srcset || [], facts.shown);
  const link = facts.link && IMAGE_EXT.test(facts.link) ? facts.link : '';
  for (const u of [link, big?.url, ...(facts.lazy || []), facts.shown]) add(knownOriginal(u), 'site');
  add(link, 'link');
  add(big?.url, 'srcset');
  for (const u of facts.lazy || []) add(u, 'lazy');
  add(facts.shown, 'shown');
  return out;
}

// The size a tile says: the biggest the page lists, else what it holds.
export function bestSize(facts) {
  const big = largest(facts.srcset || [], facts.shown);
  if (big?.w && facts.w && facts.h) return { w: big.w, h: Math.round((big.w * facts.h) / facts.w) };
  return { w: facts.w || 0, h: facts.h || 0 };
}

// An image's own words for a file name: its alt text, or a file name that
// reads like a title. '' when it has none (site · date · time then).
export function imageName(facts, titleFromUrl) {
  const alt = String(facts.alt || facts.title || '').replace(/\s+/g, ' ').trim();
  if (alt.length >= 3 && !/^(image|photo|picture|img|logo|icon|avatar|thumbnail)$/i.test(alt)) return alt.slice(0, 80);
  return titleFromUrl ? titleFromUrl(facts.link && IMAGE_EXT.test(facts.link) ? facts.link : facts.shown || '') : '';
}
