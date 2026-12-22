// Trawl's shield inside a page: hides the boxes adverts came in, and disarms the scripts that
// bring them back. Runs before anything of the page's own, in every frame.
(() => {
  const door = window.trawlDoor;
  try { delete window.trawlDoor; } catch (e) {}
  if (!door || !/^https?:/.test(location.href)) return;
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
})();
