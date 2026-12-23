// Trawl's shield inside a page: hides the boxes adverts came in, and disarms the scripts that
// bring them back. Runs before anything of the page's own, in every frame.
(() => {
  const door = window.trawlDoor;
  try { delete window.trawlDoor; } catch (e) {}
  if (!door || !/^https?:/.test(location.href)) return;
  picker(door);
  let rules;
  try { rules = JSON.parse(door.page(location.href)); } catch (e) { return; }

  let sheet;
  const hide = (list) => {
    try {
      if (!sheet) {
        sheet = new CSSStyleSheet();
        document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
      }
    } catch (e) { return; }
    // One at a time: a selector this engine does not know would take the others down with it.
    for (const s of list) try { sheet.insertRule(s + '{display:none!important}', sheet.cssRules.length); } catch (e) {}
  };
  hide(rules.hide || []);
  hide(rules.mine || []);

  if (rules.script) {
    let run;
    try { run = new Function(rules.script); } catch (e) { if (window === top) door.refused(location.href); }
    try { run && run(); } catch (e) {}
  }
  if (!rules.generic) return;

  // The general rules are tens of thousands. Only those for names this page uses are asked for.
  const known = new Set();
  let classes = [], ids = [], due = 0;
  const see = (e) => {
    if (e.id && !known.has('#' + e.id)) known.add('#' + e.id), ids.push(e.id);
    for (const c of e.classList || []) if (!known.has('.' + c)) known.add('.' + c), classes.push(c);
  };
  const ask = () => {
    due = 0;
    if (!classes.length && !ids.length) return;
    const seen = JSON.stringify({ classes: classes.splice(0, 2000), ids: ids.splice(0, 2000), except: rules.except || [] });
    try { hide(JSON.parse(door.general(seen))); } catch (e) {}
    if (classes.length || ids.length) later();
  };
  const later = () => { due = due || setTimeout(ask, 120); };
  new MutationObserver((changes) => {
    for (const c of changes) {
      if (c.type === 'attributes') see(c.target);
      for (const n of c.addedNodes) if (n.nodeType === 1) {
        see(n);
        for (const e of n.getElementsByTagName('*')) see(e);
      }
    }
    later();
  }).observe(document, { subtree: true, childList: true, attributes: true, attributeFilter: ['class', 'id'] });

  // "Hide something": the finger outlines what it is on, and lifting it picks that. The page hears
  // none of it. Only the top page has it; what lies in a frame is picked as the frame.
  function picker(door) {
    if (window !== top) return;
    let box = null;
    const plain = (s) => /^[A-Za-z][\w-]{0,50}$/.test(s) && !/\d{4,}|[a-z\d]{18,}/i.test(s);
    // By its id, else by its classes, else by its place among its parent's children.
    const nameOf = (e) => {
      if (e.id && plain(e.id)) return '#' + CSS.escape(e.id);
      const own = [...e.classList].filter(plain).slice(0, 3).map((c) => '.' + CSS.escape(c)).join('');
      if (own && document.querySelectorAll(e.localName + own).length < 4) return e.localName + own;
      const up = e.parentElement;
      if (!up || up === document.documentElement) return e.localName;
      return nameOf(up) + ' > ' + e.localName + ':nth-of-type(' + ([...up.children].filter((x) => x.localName === e.localName).indexOf(e) + 1) + ')';
    };
    const at = (t) => {
      if (box) box.style.display = 'none';
      let e = document.elementFromPoint(t.clientX, t.clientY);
      if (box) box.style.display = '';
      // A link's picture is the link; a box that only holds one thing is that box.
      e = e && (e.closest('a,iframe') || e);
      while (e && e.parentElement && e.parentElement !== document.body && e.parentElement.children.length === 1) e = e.parentElement;
      return e && e !== document.body && e !== document.documentElement ? e : null;
    };
    window.__trawlPick = () => {
      if (box) return;
      box = document.createElement('div');
      box.style.cssText = 'all:initial;position:fixed;pointer-events:none;z-index:2147483647;border:3px solid #34e3c8;background:#34e3c844;border-radius:6px;box-sizing:border-box';
      document.documentElement.append(box);
      let on = null;
      const show = (t) => {
        on = at(t);
        const r = on ? on.getBoundingClientRect() : { left: 0, top: 0, width: 0, height: 0 };
        Object.assign(box.style, { left: r.left + 'px', top: r.top + 'px', width: r.width + 'px', height: r.height + 'px' });
      };
      const done = () => {
        for (const k of kinds) removeEventListener(k, eat, opt);
        box.remove();
        box = null;
      };
      const eat = (e) => {
        e.preventDefault();
        e.stopImmediatePropagation();
        const t = e.touches?.[0] || e.changedTouches?.[0] || e;
        if (e.type === 'touchstart' || e.type === 'touchmove') show(t);
        else if (e.type === 'touchend') {
          if (on) door.picked(nameOf(on), (on.getAttribute('aria-label') || on.innerText || on.localName).trim().replace(/\s+/g, ' ').slice(0, 60));
          // The click that follows the finger is still to come.
          setTimeout(done, 400);
        }
      };
      const kinds = ['touchstart', 'touchmove', 'touchend', 'pointerdown', 'pointerup', 'mousedown', 'mouseup', 'click'];
      const opt = { capture: true, passive: false };
      for (const k of kinds) addEventListener(k, eat, opt);
    };
  }
})();
