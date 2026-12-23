// NEW FILE (Trawl project, 2026-12-23). What Trawl adds to RedDot's dock on a phone, where the panel
// covers the page: the open card's picture is the video as it plays, and it opens into a player.
const $ = (id) => document.getElementById(id);
const tab = Number(new URLSearchParams(location.search).get('tab'));
const BIG = '<svg viewBox="0 0 12 12" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M7 1.5h3.5V5M5 10.5H1.5V7M10.5 1.5L7 5M1.5 10.5L5 7"/></svg>';
const SMALL = '<svg viewBox="0 0 12 12" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="M10.5 5H7V1.5M1.5 7H5v3.5M7 5l3.5-3.5M5 7l-3.5 3.5"/></svg>';

const box = document.createElement('div');
box.id = 'mini';
box.innerHTML = `<button class="big" aria-label="Play or pause"></button><button class="shr" aria-label="Make it small">${SMALL}</button><span class="tt"></span><span class="ln"><i></i></span>`;
$('wbar').after(box);
const [big, small, time, line] = box.children;

let on = null; // { frame, video, key } while the player is up
const openCard = () => document.querySelector('#cards .card.open, #caught .card.open');
const modelOf = (card) => card?.trawlModel?.();
const tell = (frame, msg) => chrome.tabs.sendMessage(tab, msg, { frameId: frame }).catch(() => null);

function decorate() {
  for (const card of document.querySelectorAll('#cards .card, #caught .card')) {
    const wrap = card.querySelector('.thumbwrap');
    if (!wrap || wrap.querySelector('.exp')) continue;
    const e = document.createElement('span');
    e.className = 'exp';
    e.innerHTML = BIG;
    wrap.append(e);
    wrap.addEventListener('click', (ev) => {
      const m = modelOf(card);
      if (!m?.v || m.v.audio) return;
      ev.stopPropagation();
      if (!card.classList.contains('open')) card.querySelector('.card-head').click();
      if (on?.video === m.v.id && on.frame === m.frameId) shut();
      else open(m);
    });
  }
}

// The window's place, as shares of the page behind: the panel may be shorter than it.
function windowAt() {
  const r = box.getBoundingClientRect();
  return { left: r.left / innerWidth, width: r.width / innerWidth, top: r.top, height: r.height, view: innerHeight };
}

async function open(m) {
  if (on) await shut();
  on = { frame: m.frameId, video: m.v.id, key: `trawl-${crypto.randomUUID()}` };
  document.documentElement.classList.add('staged');
  // Laid out first: its place is only known then.
  await new Promise((r) => setTimeout(r, 260));
  const now = on;
  const r = await chrome.trawl.pageShare(windowAt());
  if (on !== now || !r) return;
  await tell(null, { type: 'trawl-expect', key: now.key });
  const ok = await tell(now.frame, { type: 'trawl-stage', on: true, video: now.video, r, key: now.key });
  if (!ok && on === now) shut();
}
async function shut() {
  const was = on;
  on = null;
  document.documentElement.classList.remove('staged');
  if (was) await tell(was.frame, { type: 'trawl-stage', on: false, key: was.key });
}
addEventListener('pagehide', shut);
chrome.trawl.onHide(() => {
  shut();
  document.documentElement.classList.remove('rise');
});
// The cards come up along with the panel, each time it is opened.
chrome.trawl.onShow(() => {
  const root = document.documentElement;
  root.classList.remove('rise');
  void root.offsetWidth;
  root.classList.add('rise');
});

// The app's bar is the panel's title, so the title's own two buttons are drawn and pressed there.
let toldHead = '';
function tellHead() {
  const mute = $('muteBtn');
  const h = { mute: !mute.hidden, muted: mute.classList.contains('on') || mute.classList.contains('muted'), catching: $('hovBtn').classList.contains('on') };
  const said = JSON.stringify(h);
  if (said !== toldHead) chrome.trawl.head(h);
  toldHead = said;
}
new MutationObserver(tellHead).observe($('wbar'), { attributes: true, subtree: true, attributeFilter: ['class', 'hidden'] });
tellHead();

small.onclick = shut;
big.onclick = () => {
  const m = modelOf(openCard());
  const playing = $('playBtn').classList.contains('playing');
  if (on) tell(on.frame, { type: 'playpause', videoId: on.video, sessionId: m?.sessionId, play: !playing });
};
let drag = false;
const seek = (e) => {
  const m = modelOf(openCard());
  const len = m?.v?.duration;
  const r = line.getBoundingClientRect();
  if (on && len > 0) tell(on.frame, { type: 'peek', videoId: on.video, sessionId: m.sessionId, t: Math.max(0, Math.min(1, (e.clientX - r.left) / r.width)) * len });
};
line.onpointerdown = (e) => {
  drag = true;
  line.setPointerCapture(e.pointerId);
  seek(e);
};
line.onpointermove = (e) => drag && seek(e);
line.onpointerup = line.onpointercancel = () => (drag = false);

new MutationObserver(decorate).observe($('scroll'), { childList: true, subtree: true });
decorate();

// Four looks a second: enough to follow, little enough for a phone that is also recording.
let busy = false;
setInterval(async () => {
  if (document.hidden || busy || chrome.trawl.resting()) return;
  const card = openCard();
  const m = modelOf(card);
  const playing = $('playBtn').classList.contains('playing');
  big.classList.toggle('playing', playing);
  if (on && m?.v) {
    if (m.v.id !== on.video) return void open(m);
    const at = $('seekPh').style.left;
    line.firstChild.style.width = at || '0';
    time.textContent = `${$('goto').value || '0:00'} / ${$('scaleEnd').textContent || ''}`;
  }
  if (on || !playing || !m?.v || m.v.audio) return;
  busy = true;
  const pic = await tell(m.frameId, { type: 'trawl-shot', video: m.v.id });
  busy = false;
  const img = card.querySelector('.thumbwrap img.thumb');
  if (pic && img && !img.hidden) img.src = pic;
}, 250);
