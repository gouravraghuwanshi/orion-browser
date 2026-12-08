// Ember cosmetic filtering. Injected at document start in every frame.
// Asks the native adblock engine (window.__emberAb) for hide rules for this page,
// then watches the DOM for new class / id names and asks for matching generic rules.
(function () {
  'use strict';
  if (window.__emberCosmeticRan) return;
  window.__emberCosmeticRan = true;
  var ab = window.__emberAb;
  if (!ab || !/^https?:/.test(location.href)) return;

  var res;
  try { res = JSON.parse(ab.cosmetic(location.href)); } catch (e) { return; }
  if (!res || !res.hide) return;

  var style = document.createElement('style');
  style.setAttribute('data-ember', '');
  var sheet = null;
  var pending = [];
  var added = Object.create(null);

  function attach() {
    var root = document.head || document.documentElement;
    if (!root) return false;
    if (!style.isConnected) root.appendChild(style);
    sheet = style.sheet;
    return !!sheet;
  }

  function hide(selectors) {
    for (var i = 0; i < selectors.length; i++) {
      var s = selectors[i];
      if (added[s]) continue;
      added[s] = 1;
      pending.push(s);
    }
    flush();
  }

  function flush() {
    if (!pending.length || (!sheet && !attach())) return;
    var list = pending; pending = [];
    for (var i = 0; i < list.length; i++) {
      // One rule per selector so a single invalid selector can't break the rest.
      try { sheet.insertRule(list[i] + '{display:none!important}', sheet.cssRules.length); } catch (e) {}
    }
  }

  hide(res.hide);

  if (res.script) {
    try {
      var sc = document.createElement('script');
      sc.textContent = res.script;
      (document.head || document.documentElement).appendChild(sc);
      sc.remove();
    } catch (e) {}
  }

  if (res.generichide) return;

  // ---- generic class / id rules ----
  var exceptions = JSON.stringify(res.exceptions || []);
  var seenC = Object.create(null), seenI = Object.create(null);
  var newC = [], newI = [];
  var timer = 0;

  function collect(el) {
    if (el.nodeType !== 1) return;
    if (el.id && !seenI[el.id]) { seenI[el.id] = 1; newI.push(el.id); }
    var cl = el.classList;
    if (cl) for (var i = 0; i < cl.length; i++) {
      var c = cl[i];
      if (!seenC[c]) { seenC[c] = 1; newC.push(c); }
    }
  }

  function scan(root) {
    collect(root);
    if (root.querySelectorAll) {
      var all = root.querySelectorAll('[id],[class]');
      for (var i = 0; i < all.length; i++) collect(all[i]);
    }
  }

  function ask() {
    timer = 0;
    if (!newC.length && !newI.length) return;
    var c = newC, i = newI; newC = []; newI = [];
    try { hide(JSON.parse(ab.generic(JSON.stringify(c), JSON.stringify(i), exceptions))); } catch (e) {}
  }

  function schedule() { if (!timer) timer = setTimeout(ask, 50); }

  var mo = new MutationObserver(function (muts) {
    for (var m = 0; m < muts.length; m++) {
      var mu = muts[m];
      if (mu.type === 'attributes') collect(mu.target);
      else for (var n = 0; n < mu.addedNodes.length; n++) scan(mu.addedNodes[n]);
    }
    if (!style.isConnected) attach();
    flush();
    schedule();
  });

  function start() {
    attach(); flush();
    if (document.documentElement) scan(document.documentElement);
    schedule();
    mo.observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'id'] });
  }

  if (document.documentElement) start();
  else document.addEventListener('readystatechange', start, { once: true });
})();
