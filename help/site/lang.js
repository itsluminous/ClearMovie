/* ClearMovie help: picks the language before the page is drawn (help/README.md).
 *
 * ?lang= is the app's own language (the app opens the help with it). It wins,
 * unless the reader chose another language here while that same ?lang= was
 * given: then the reader's choice wins. So the help follows the app's
 * language, and a choice made in the help is kept until the app's language
 * changes. Which ?lang= a choice was made under is this visit's ?lang=, or,
 * inside the app (?app=1) when this visit has lost it, the last ?lang= the app
 * gave: the app's web view starts a new visit when the phone turns, with the
 * address but not the visit's storage. A browser keeps to this visit's.
 *
 * ?hl= is a softer hint: a copied link carries the language it was copied in,
 * and the help's own links carry the language shown (for a WebView without
 * storage). It is used only when this visit has no language yet and the reader
 * has no choice of their own, and it never clears that choice.
 *
 * Otherwise: the language of this visit, then the reader's last choice, then
 * the browser's language. Only the three known codes are ever used; anything
 * else in the address is ignored. The address then keeps only ?hl= of the
 * language shown, so Back and reload keep it even without storage.
 *
 * ?app=1 says the page is inside the app (the app adds it; the help's link
 * button never does): the page then leaves out what the app's own top bar
 * already shows (help.css, html[data-app]). The address and the help's own
 * links keep it. */
(function () {
  "use strict";
  var LANGS = ["en", "hi", "hi-Latn"];
  var MANUAL = "cmHelpManual", VISIT = "cmHelpLang", BASE = "cmHelpBase", APP_BASE = "cmHelpAppBase";

  function known(l) { return LANGS.indexOf(l) >= 0 ? l : null; }
  function read(area, key) { try { return window[area].getItem(key); } catch (e) { return null; } }
  function write(area, key, value) {
    try { if (value === null) window[area].removeItem(key); else window[area].setItem(key, value); } catch (e) { /* no storage */ }
  }
  function readManual() {
    try {
      var m = JSON.parse(read("localStorage", MANUAL) || "null");
      if (m && known(m.lang) && (m.base === null || known(m.base))) return m;
    } catch (e) { /* bad value */ }
    return null;
  }
  function browserLang() {
    var list = navigator.languages || [navigator.language || ""];
    for (var i = 0; i < list.length; i++) if (/^hi\b/i.test(String(list[i]))) return "hi";
    return "en";
  }

  var param = null, hint = null, url = null, inApp = false;
  try {
    url = new URL(window.location.href);
    param = known(url.searchParams.get("lang"));
    hint = known(url.searchParams.get("hl"));
    inApp = url.searchParams.get("app") === "1";
    url.searchParams.delete("app");
    if (inApp) url.searchParams.set("app", "1");
  } catch (e) { url = null; }
  var manual = readManual();
  var lang;
  if (param) {
    if (manual && manual.base === param) {
      lang = manual.lang;
    } else {
      lang = param;
      if (manual) write("localStorage", MANUAL, null);
    }
    write("sessionStorage", BASE, param);
    if (inApp) write("localStorage", APP_BASE, param);
  } else {
    lang = known(read("sessionStorage", VISIT)) || (manual && manual.lang) || hint || browserLang();
  }
  write("sessionStorage", VISIT, lang);
  function keepInAddress(l) {
    if (!url) return;
    url.searchParams.delete("lang");
    url.searchParams.set("hl", l);
    try { history.replaceState(history.state, "", url.pathname + url.search + url.hash); } catch (e) { /* file:// */ }
  }
  keepInAddress(lang);

  var root = document.documentElement;
  root.setAttribute("data-lang", lang);
  root.setAttribute("lang", lang);
  if (inApp) root.setAttribute("data-app", "");

  window.CMHelpLang = {
    langs: LANGS.slice(),
    current: function () { return root.getAttribute("data-lang"); },
    /** The query a link to another help page carries: the language shown, and ?app=1 inside the app. */
    query: function () { return "?hl=" + encodeURIComponent(root.getAttribute("data-lang")) + (inApp ? "&app=1" : ""); },
    /** A page brought back from the browser's back-forward cache shows this visit's language. */
    refresh: function () {
      var l = known(read("sessionStorage", VISIT));
      if (l) { root.setAttribute("data-lang", l); root.setAttribute("lang", l); }
    },
    /** The reader picked a language in the help: show it, and keep it until the app's language changes. */
    choose: function (l) {
      if (!known(l)) return;
      var base = known(read("sessionStorage", BASE)) || (inApp ? known(read("localStorage", APP_BASE)) : null);
      write("localStorage", MANUAL, JSON.stringify({ lang: l, base: base }));
      write("sessionStorage", VISIT, l);
      try { url = new URL(window.location.href); } catch (e) { url = null; }
      keepInAddress(l);
      root.setAttribute("data-lang", l);
      root.setAttribute("lang", l);
    }
  };
})();
