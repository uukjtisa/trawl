// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// The update check (About > Version): asks GitHub for RedDot's latest release
// and keeps the answer in storage.local ("update"), where the dock's footer
// and the hub read it. The release carries RedDot.zip: the extension folder,
// named RedDot. Installing it is the hub's job (hub/updater.js), because it
// needs the folder picker and a click.

export const REPO = 'uukjtisa/reddot';
export const RELEASES = `https://github.com/${REPO}/releases/latest`;

// "1.10.0" > "1.9.2"
export function newer(a, b) {
  const pa = String(a || '').replace(/^v/i, '').split('.').map((x) => parseInt(x, 10) || 0);
  const pb = String(b || '').replace(/^v/i, '').split('.').map((x) => parseInt(x, 10) || 0);
  for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
    const d = (pa[i] || 0) - (pb[i] || 0);
    if (d) return d > 0;
  }
  return false;
}

export async function checkUpdate() {
  const current = chrome.runtime.getManifest().version;
  const res = await fetch(`https://api.github.com/repos/${REPO}/releases/latest`, {
    headers: { Accept: 'application/vnd.github+json' },
    cache: 'no-store',
  });
  let info;
  if (res.status === 404) {
    info = { checkedAt: Date.now(), current, latest: null, available: false, page: RELEASES, zip: null };
  } else {
    if (!res.ok) throw new Error(`GitHub answered ${res.status}`);
    const j = await res.json();
    const latest = String(j.tag_name || '').replace(/^v/i, '');
    const asset = (j.assets || []).find((a) => /^reddot.*\.zip$/i.test(a.name)) || (j.assets || []).find((a) => /\.zip$/i.test(a.name));
    info = {
      checkedAt: Date.now(),
      current,
      latest,
      available: newer(latest, current),
      page: j.html_url || RELEASES,
      zip: asset?.browser_download_url || null,
      zipSize: asset?.size || null,
      notes: String(j.body || '').slice(0, 4000),
    };
  }
  await chrome.storage.local.set({ update: info });
  return info;
}
