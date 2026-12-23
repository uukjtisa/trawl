// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// "Call on this page": one card that records the whole call, above the
// playbacks (which, in a call, are one person's picture each). The worker
// says whether there is a call here and the sink how its recording goes; this
// only shows it and passes the buttons on.

import { askFirst } from '../kit/consent.js';
import { callNames } from '../kit/call-sites.js';
import { setSetting } from '../kit/settings.js';

const STALE_MS = 3000;
const SIZES = ['1080', '720', '480'];
const FILES_MAX = 4; // kit/views.js

// ui: the dock's own helpers. tabId: the tab this dock is in.
export function createCall(S, ui) {
  const { $, setText, show, clock, toSw, toast, render, pageShot, tabId } = ui;
  let info = null; // the worker's answer about this tab
  let live = null; // the sink's last word on the recording here
  let liveAt = 0;
  let open = true;
  let typed = '';
  let mic = null; // the switch, before a recording; null: as Settings say
  let busy = false;
  let trouble = '';
  let wantMic = false; // turned on, the browser is being asked
  let views = null; // the page's word on its pictures (content/feeds.js, through the worker)
  let expiry = null; // the click Chrome wants is waited for this long

  const rec = () => (live && Date.now() - liveAt < STALE_MS ? live : null);
  const here = () => !!info && !info.off && !!(info.seen || info.waiting || rec());
  const micOn = () => (rec() ? rec().mic : (mic ?? S.settings.call.mic));
  const seenAt = () => info?.session?.seen || info?.seen?.at || Date.now();
  const names = () => callNames(S.settings.save, { typed, title: info?.title, site: info?.site, at: seenAt(), page: info?.page, shape: rec()?.out });

  const ask = askFirst({
    onAgree: () => {
      S.settings.call.agreed = Date.now();
      setSetting('call.agreed', S.settings.call.agreed);
      render();
    },
    onCountry: (c) => setSetting('call.country', c),
  });
  $('callAsk').append(ask);

  async function refresh() {
    const r = await toSw({ op: 'call-info', tabId }).catch(() => null);
    if (!r) return;
    info = r;
    views = r.views || views;
    clearTimeout(expiry);
    if (r.waiting) expiry = setTimeout(refresh, r.waitLeft + 300);
    if (r.live) {
      live = r.live;
      liveAt = Date.now();
    }
    // A recording running here already has its name.
    if (r.session && document.activeElement !== $('callName')) typed = r.session.typed ? r.session.name : '';
    S.callHere = here();
    render();
  }

  const blame = (error) => {
    trouble = error === 'mic' ? 'The browser said no to your microphone. Turn My mic off, or allow it and press again.' : error || '';
  };

  async function start() {
    if (busy) return;
    busy = true;
    trouble = '';
    render();
    const r = await toSw({ op: 'call-start', tabId, typed, size: $('callSize').value, mic: micOn(), seen: seenAt() }).catch((e) => ({ error: String(e?.message || e) }));
    busy = false;
    blame(r?.error);
    refresh();
  }

  const act = (what, on) => toSw({ op: 'call-act', sessionId: rec()?.sessionId, act: what, on }).catch(() => null);

  async function flipMic() {
    const on = !micOn();
    if (on && info?.mic !== 'granted') {
      wantMic = true;
      toSw({ op: 'mic-ask' }).catch(() => {});
      render();
      return;
    }
    wantMic = false;
    if (rec()) {
      const r = await act('mic', on);
      if (r?.ok) live.mic = on;
      else toast('Your microphone can’t be used right now');
    } else mic = on;
    render();
  }

  const feeds = (cmd, more = {}) => toSw({ op: 'call-feeds', tabId, cmd, ...more }).catch(() => null);
  $('callCancel').onclick = async () => {
    await toSw({ op: 'call-cancel', tabId }).catch(() => null);
    refresh();
  };
  for (const b of $('callView').querySelectorAll('button')) {
    b.onclick = () => {
      if (views?.picking) return feeds('cancel');
      if (b.dataset.v === 'wide') feeds('wide');
      else feeds('pick', { purpose: 'focus' });
    };
  }
  $('callFollow').onclick = () => {
    S.settings.call.follow = !S.settings.call.follow;
    setSetting('call.follow', S.settings.call.follow);
    render();
  };
  $('callAdd').onclick = () => (views?.picking ? feeds('cancel') : feeds('pick', { purpose: 'file' }));
  $('callFiles').onclick = (e) => {
    const chip = e.target.closest('.chip[data-key]');
    if (chip) feeds('drop', { key: chip.dataset.key });
  };

  $('callHead').onclick = () => {
    open = !open;
    render();
  };
  $('callGo').onclick = start;
  $('callPause').onclick = () => act('pause', rec()?.state !== 'paused');
  $('callStop').onclick = async () => {
    const b = $('callStop');
    b.disabled = true;
    await act('stop');
    b.disabled = false;
    live = null;
    typed = '';
    toast('Saving the call');
    refresh();
  };
  $('callMic').onclick = flipMic;
  $('callDir').onclick = () => toSw({ op: 'open-hub', hash: 'set/g-call' }).catch(() => {});
  $('callSize').onchange = () => setSetting('call.size', $('callSize').value);
  let renaming = null;
  $('callName').oninput = () => {
    const text = $('callName').value.replace(/\s+/g, ' ').trim();
    typed = '';
    if (text !== names().name) typed = text;
    const id = rec()?.sessionId;
    if (id) {
      clearTimeout(renaming);
      renaming = setTimeout(() => toSw({ op: 'rename', sessionId: id, ...names(), typed: !!typed }).catch(() => {}), 300);
    }
    render();
  };
  $('callName').onblur = () => render();
  $('callName').onkeydown = (e) => {
    if (e.key === 'Enter' || e.key === 'Escape') $('callName').blur();
  };

  chrome.runtime.onMessage.addListener((msg) => {
    if (msg?.type === 'call-status' && msg.tabId === tabId) {
      const fresh = !rec();
      live = msg;
      liveAt = Date.now();
      if (fresh) refresh();
      else paint();
    }
    if (msg?.type === 'call' && msg.tabId === tabId) {
      live = null;
      if (msg.error != null) blame(msg.error);
      refresh();
    }
    if (msg?.type === 'call-views' && msg.tabId === tabId) {
      views = msg.views;
      render();
    }
    if (msg?.type === 'call-hiding' && msg.tabId === tabId) toast('Recording. RedDot steps out of the video; the RedDot icon (REC) brings it back.');
    if (msg?.type === 'call-note' && msg.tabId === tabId) toast(msg.text);
    if (msg?.type === 'mic') {
      if (info) info.mic = msg.state;
      if (msg.state === 'granted' && wantMic) flipMic();
      else render();
    }
  });

  function paint() {
    const on = here();
    S.callHere = on;
    show($('callSec'), on);
    show($('callHint'), on && (S.model?.list.length || 0) > 0);
    if (!on) return;
    const r = rec();
    const paused = r?.state === 'paused';
    const ending = r?.state === 'ending';
    const agreed = !!S.settings.call.agreed;
    const time = r ? clock(r.recorded) : '';
    const n = names();
    $('callCard').classList.toggle('open', open);
    $('callCard').classList.toggle('rec', !!r && !paused && !ending);
    $('callHead').setAttribute('aria-expanded', String(open));
    setText($('callTitle'), n.unnamed ? `Call on ${info.site}` : n.name);
    $('callHead').title = n.unnamed ? '' : n.name;
    const state = r ? (ending ? ['pause', 'SAVING'] : paused ? ['pause', 'PAUSED'] : ['rec', 'REC']) : ['ready', 'READY'];
    $('callState').className = `pill ${state[0]}`;
    setText($('callState'), state[1]);
    setText($('callSite'), info.site);
    setText($('callDur'), time);
    show($('callDur'), !!r);
    const pic = info.session?.thumb || pageShot();
    if (pic && $('callImg').getAttribute('src') !== pic) $('callImg').src = pic;
    show($('callImg'), !!pic);
    show($('callPh'), !pic);

    $('callDot').className = `dot${r ? (paused || ending ? ' pause' : ' rec') : info.waiting ? ' pause' : ''}`;
    setText($('callStatus'), r ? `${ending ? 'Stopping, then saving' : paused ? 'Paused' : 'Recording'} · ${time}` : info.waiting ? 'One more click' : busy ? 'Starting…' : 'Ready');
    // The click Chrome insists on, as a step: where it is depends on the window.
    const waiting = !r && info.waiting;
    show($('callStep'), waiting);
    show($('callSub'), !waiting);
    if (waiting) {
      setText($('callWhere'), info.popup ? 'Right-click this window, then pick Record this call' : info.pinned ? 'Click RedDot in the toolbar ↗' : 'Click the puzzle piece in the toolbar ↗, then RedDot');
      setText($('callKey'), !info.popup && info.key ? `or press ${info.key}` : '');
      show($('callKey'), !info.popup && !!info.key);
    }
    setText($('callSub'), r ? (r.sound ? 'Keeps going when you switch tabs. Saves by itself if the call’s tab closes.' : 'This tab has sent no sound yet.') : 'Records everything this tab shows and everyone’s sound.');
    ask.paint(S.settings);

    show($('callLevels'), !!r);
    if (r) {
      $('callLvC').style.width = `${paused ? 0 : Math.round(r.call * 100)}%`;
      $('callLvM').style.width = `${paused ? 0 : Math.round(r.my * 100)}%`;
      $('callLvMw').classList.toggle('off', !r.mic);
    }
    if (document.activeElement !== $('callName')) $('callName').value = typed || (r && info.session ? info.session.name : n.name);
    const m = micOn();
    $('callMic').classList.toggle('on', m);
    $('callMic').setAttribute('aria-checked', String(m));
    setText($('callMicT'), wantMic && !m ? 'Allow the microphone in the small window that opened.' : m ? 'On. It hears you even while the call has you muted.' : 'Off. Only the others are recorded.');
    if (!r && !$('callSize').dataset.set) {
      $('callSize').value = SIZES.includes(S.settings.call.size) ? S.settings.call.size : SIZES[0];
      $('callSize').dataset.set = '1';
    }
    $('callSize').disabled = !!r;
    setText($('callSizeN'), r?.out ? `${r.out.w}x${r.out.h} · MP4` : 'MP4');
    const save = S.settings.save;
    setText($('callDirT'), S.settings.call.folder || (save.ask ? 'Asked when it’s done' : save.folder || `Downloads/${save.phFolder || 'RedDot'}`));
    show($('callDir'), !r);

    paintViews(r);

    show($('callGo'), !r && !waiting);
    $('callGo').disabled = !agreed || busy;
    $('callGo').title = agreed ? '' : 'Press I agree first';
    show($('callPause'), !!r);
    show($('callStop'), !!r);
    $('callPause').disabled = ending;
    $('callStop').disabled = ending;
    setText($('callPause'), paused ? 'Resume' : 'Pause');
    const hide = !!S.settings.call.hide && !info.popup;
    const note = info.popup
      ? 'This window has no RedDot icon, so while it records the dock stays here as the small pill, and the pill is in your video.'
      : hide
        ? 'The dock hides while it records, so it isn’t in your video. The RedDot icon brings it back.'
        : 'While it records the dock shrinks to the small REC pill, which is in your video. Drag it to a corner.';
    setText($('callNote'), r ? `The dock is in your video while it’s open. ${hide ? 'Close' : 'Minimise'} it when you’re done here.` : note);
    show($('callErr'), !!trouble && !r);
    setText($('callErr'), trouble);
  }

  // Picture (whole call or one picture) and People (pictures with a file of their own).
  function paintViews(r) {
    const v = views || { mode: 'wide', list: [] };
    const picking = v.picking;
    const follow = S.settings.call.follow !== false;
    for (const b of $('callView').querySelectorAll('button')) b.classList.toggle('on', picking ? picking === 'focus' && b.dataset.v === 'focus' : b.dataset.v === (v.mode === 'focus' ? 'focus' : 'wide'));
    show($('callFollow'), v.mode !== 'focus' && !picking);
    $('callFollow').classList.toggle('on', follow);
    let say;
    if (picking === 'focus') say = 'Click the picture to focus on. Esc cancels.';
    else if (v.mode === 'focus') say = v.main ? 'Focused. Goes back to the whole call by itself if it’s gone.' : 'Your picture can’t be seen right now, so the whole call goes in until it’s back.';
    else if (v.fell) say = 'The picture you focused on is gone, so it’s back on the whole call.';
    else if (follow && r && v.auto) say = 'On a shared screen now. Back to the whole call when it ends.';
    else if (follow) say = 'Zooms in on a shared screen by itself, and back out when it ends.';
    else say = 'Everything the tab shows.';
    setText($('callViewT'), say);

    const box = $('callFiles');
    const want = v.list.map((f) => `${f.key}:${f.n}:${f.seen}`).join('|');
    if (box.dataset.sig !== want) {
      box.dataset.sig = want;
      for (const c of [...box.querySelectorAll('.chip')]) c.remove();
      for (const f of v.list) {
        const c = document.createElement('button');
        c.className = `chip${f.seen ? '' : ' off'}`;
        c.dataset.key = f.key;
        c.title = 'Stop this person’s own file';
        c.append(`Person ${f.n}`);
        const x = document.createElement('span');
        x.className = 'x';
        x.textContent = '✕';
        c.append(x);
        box.insertBefore(c, $('callAdd'));
      }
    }
    show($('callAdd'), v.list.length < FILES_MAX || picking === 'file');
    setText($('callAdd'), picking === 'file' ? 'Cancel' : '+ Add');
    const away = v.list.filter((f) => !f.seen).map((f) => `Person ${f.n}`);
    setText(
      $('callFilesT'),
      picking === 'file'
        ? 'Click the person who gets a file of their own. Esc cancels.'
        : away.length
          ? `${away.join(', ')} can’t be seen right now, so their file shows the whole call until they’re back.`
          : v.list.length
            ? 'Each is its own file, with the call’s sound, saved with the call.'
            : 'Anyone you add gets a file of their own, with the call’s sound.',
    );
  }

  // What the title bar's count and the pill say about it.
  function summary() {
    const r = rec();
    if (r) return { live: r.state === 'rec', what: r.state === 'ending' ? 'SAVING' : r.state === 'paused' ? 'PAUSED' : 'REC', time: `${clock(r.recorded)}${r.focus ? ' ⌖' : ''}` };
    return here() ? { live: false, what: 'Call found', time: '' } : null;
  }

  return { paint, refresh, summary };
}
