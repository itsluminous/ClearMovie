/* ClearMovie help: the language menu, search, and heading links (help/README.md).
 * Everything the page shows from the address, the search box or the index is
 * put in as text (textContent, setAttribute on known names), never as HTML. */
(function () {
  "use strict";
  var L = window.CMHelpLang;
  if (!L) return;
  var data = JSON.parse(document.getElementById("cm-data").textContent);
  var ID = /^[a-z0-9]+(-[a-z0-9]+)*$/;
  var $ = function (id) { return document.getElementById(id); };
  var select = $("lang-select"), q = $("q"), clear = $("q-clear");
  var results = $("results"), list = $("results-list"), none = $("results-none"), failed = $("results-failed"), rhead = $("results-head");
  var toast = $("toast"), toastText = $("toast-text"), toastLink = $("toast-link");
  var loading = {}, toastTimer = null, searchTimer = null;

  function ui(key) { return data.ui[L.current()][key]; }

  // ---- language ------------------------------------------------------------------------------

  function applyLang() {
    var lang = L.current();
    select.value = lang;
    document.title = data.titles[lang];
    q.setAttribute("placeholder", ui("searchHint"));
    var labelled = document.querySelectorAll("[data-aria]");
    for (var i = 0; i < labelled.length; i++) {
      var text = data.ui[lang][labelled[i].getAttribute("data-aria")];
      if (!text) continue;
      // A heading's link button is named after its heading, in the language shown.
      if (labelled[i].classList.contains("hlink")) {
        var shown = labelled[i].parentNode.querySelector('.t[data-l="' + lang + '"]');
        if (shown) text += ": " + shown.textContent;
      }
      labelled[i].setAttribute("aria-label", text);
    }
  }

  /** The heading at the top of the screen, and how far below the top it is. */
  function topHeading() {
    // Headings, steps, notes and cards, in page order: the one at the top of the screen.
    var heads = document.querySelectorAll(".anchor-target, ol.steps > li, .note, .summary, .card, .lead"), best = null;
    var below = document.querySelector(".top").getBoundingClientRect().bottom + 24;
    for (var i = 0; i < heads.length; i++) {
      if (heads[i].getBoundingClientRect().top <= below) best = heads[i]; else break;
    }
    return best ? { el: best, top: best.getBoundingClientRect().top } : null;
  }

  select.addEventListener("change", function () {
    var keep = topHeading();
    L.choose(select.value);
    applyLang();
    // The same part of the help stays on the screen in the new language.
    if (keep) window.scrollBy({ top: keep.el.getBoundingClientRect().top - keep.top, behavior: "instant" });
    if (q.value.trim()) withIndex(runSearch);
  });

  // ---- search --------------------------------------------------------------------------------

  /** Loads the shown language's search index (assets/search-<lang>.js) once, then calls back. */
  function withIndex(then) {
    var lang = L.current();
    // Called back only while that language is still the one shown.
    var call = function (index) { if (L.current() === lang) then(index); };
    var have = window.CMHelpSearch && window.CMHelpSearch[lang];
    if (have) { call(have); return; }
    if (!loading[lang]) {
      loading[lang] = [];
      var s = document.createElement("script");
      s.src = "assets/search-" + lang + ".js";
      s.onload = s.onerror = function () {
        var cbs = loading[lang]; loading[lang] = null;
        // null: the index could not be loaded (no connection), which is not "nothing found".
        var index = (window.CMHelpSearch || {})[lang] || null;
        for (var i = 0; i < cbs.length; i++) cbs[i](index);
      };
      document.head.appendChild(s);
    }
    loading[lang].push(call);
  }

  /** Lower case, no accents, and the spellings Hinglish varies in (aa/a, ee/i, oo/u, w/v) made one. */
  function norm(text) {
    var t = String(text).normalize("NFC").toLowerCase();
    t = t.normalize("NFD").replace(/[\u0300-\u036f]/g, "").normalize("NFC");
    t = t.replace(/[\u200c\u200d\u093c]/g, "").replace(/\u0901/g, "\u0902");
    t = t.replace(/[\u201c\u201d"'`.,;:!?()\[\]\u0964]/g, " ");
    return t.replace(/aa/g, "a").replace(/ee|ii/g, "i").replace(/oo|uu/g, "u").replace(/w/g, "v").replace(/\s+/g, " ");
  }

  function score(item, terms) {
    if (!item._n) {
      item._n = true;
      item._t = norm(item.title);
      item._k = norm(item.keys || "");
      item._s = item.text.map(norm);
      item._a = item._s.join(" ");
    }
    var total = 0;
    for (var i = 0; i < terms.length; i++) {
      var t = terms[i], hit = 0;
      if (item._t.indexOf(t) >= 0) hit = 6;
      else if (item._k.indexOf(t) >= 0) hit = 4;
      else if (item._a.indexOf(t) >= 0) hit = 1;
      if (!hit) return 0;
      total += hit;
    }
    return total;
  }

  function snippet(item, terms) {
    for (var i = 0; i < item._s.length; i++) {
      for (var j = 0; j < terms.length; j++) {
        if (item._s[i].indexOf(terms[j]) >= 0) {
          var s = item.text[i];
          return s.length > 160 ? s.slice(0, 157) + "\u2026" : s;
        }
      }
    }
    return item.text[0] || "";
  }

  function runSearch(index) {
    var text = q.value.trim();
    clear.hidden = !text;
    while (list.firstChild) list.removeChild(list.firstChild);
    if (norm(text).trim().length < 2) { results.hidden = true; return; }
    failed.hidden = index !== null;
    rhead.hidden = index === null;
    if (index === null) { none.hidden = true; results.hidden = false; return; }
    var terms = norm(text).trim().split(" ");
    var found = [];
    for (var i = 0; i < index.length; i++) {
      var sc = score(index[i], terms);
      if (sc) found.push({ item: index[i], sc: sc, at: i });
    }
    found.sort(function (a, b) { return b.sc - a.sc || a.at - b.at; });
    found = found.slice(0, 20);
    for (var k = 0; k < found.length; k++) {
      var it = found[k].item;
      if (!ID.test(it.id) || !/^[a-z0-9-]+\.html$/.test(it.page)) continue;
      var li = document.createElement("li");
      var a = document.createElement("a");
      a.href = it.page + "#" + it.id;
      var title = document.createElement("strong");
      title.textContent = it.title;
      var where = document.createElement("span");
      where.className = "where";
      where.textContent = it.chapter;
      var snip = document.createElement("span");
      snip.className = "snip";
      snip.textContent = snippet(it, terms);
      a.appendChild(title); a.appendChild(where); a.appendChild(snip);
      li.appendChild(a);
      list.appendChild(li);
    }
    none.hidden = found.length > 0;
    results.hidden = false;
  }

  q.addEventListener("input", function () {
    clearTimeout(searchTimer);
    searchTimer = setTimeout(function () { withIndex(runSearch); }, 120);
  });
  $("search-form").addEventListener("submit", function (e) {
    e.preventDefault();
    withIndex(runSearch);
    q.blur();
  });
  clear.addEventListener("click", function () {
    q.value = "";
    results.hidden = true;
    clear.hidden = true;
    q.focus();
  });
  list.addEventListener("click", function () { results.hidden = true; q.blur(); });
  document.addEventListener("keydown", function (e) {
    if (e.key === "Escape" && !results.hidden) { results.hidden = true; q.blur(); }
  });

  // ---- heading links -------------------------------------------------------------------------

  /** [stay]: the link is there to copy by hand, so it stays until closed. */
  function showToast(message, link, stay) {
    toastText.textContent = message;
    toastLink.value = link;
    toast.hidden = false;
    clearTimeout(toastTimer);
    if (!stay) toastTimer = setTimeout(function () { toast.hidden = true; }, 10000);
  }
  $("toast-close").addEventListener("click", function () { toast.hidden = true; });
  toastLink.addEventListener("focus", function () { toastLink.select(); });

  document.addEventListener("click", function (e) {
    var a = e.target.closest ? e.target.closest("a.hlink") : null;
    if (!a) { carryLanguage(e); return; }
    var m = /^(?:([a-z0-9-]+\.html))?(?:#([a-z0-9-]+))?$/.exec(a.getAttribute("href"));
    if (!m || !(m[1] || m[2]) || (m[2] && !ID.test(m[2]))) return;
    e.preventDefault();
    // The public address of this part, whether the page came from the website or from inside
    // the app, with the language shown now as a hint (?hl=): it opens in that language unless
    // the reader has chosen one of their own.
    var page = m[1] || data.page, id = m[2];
    var link = data.base + page + "?hl=" + encodeURIComponent(L.current()) + (id ? "#" + id : "");
    if (id && !m[1]) {
      try { history.replaceState(history.state, "", "#" + id); } catch (err) { /* file:// */ }
      document.getElementById(id).scrollIntoView();
    }
    var done = function () { showToast(ui("linkCopied"), link, false); };
    var shown = function () { showToast(ui("linkShow"), link, true); toastLink.focus(); };
    if (navigator.clipboard && window.isSecureContext) {
      navigator.clipboard.writeText(link).then(done, shown);
    } else {
      shown();
    }
  });

  /** The help's own links carry the language shown, for a WebView that keeps no storage. */
  function carryLanguage(e) {
    var a = e.target.closest ? e.target.closest("a[href]") : null;
    if (!a || e.defaultPrevented || e.button || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
    var m = /^([a-z0-9-]+\.html)(#[a-z0-9-]+)?$/.exec(a.getAttribute("href"));
    if (!m) return;
    e.preventDefault();
    if (m[1] === data.page && m[2]) location.hash = m[2];
    else location.href = m[1] + "?hl=" + encodeURIComponent(L.current()) + (m[2] || "");
  }

  function go(page, id) {
    location.replace(page + "?hl=" + encodeURIComponent(L.current()) + (id ? "#" + id : ""));
  }

  // ---- an address with a part of the help in it ---------------------------------------------

  function followHash() {
    var id;
    try { id = decodeURIComponent(location.hash.slice(1)); } catch (e) { id = "?"; }
    if (!id) return;
    if (!ID.test(id)) { $("missing").hidden = false; return; }
    if (document.getElementById(id)) return;
    // A link to the contents page with a part's id: go to the page that has it.
    withIndex(function (index) {
      if (index === null) return; // no index (no connection): not a reason to say the part is missing
      for (var i = 0; i < index.length; i++) {
        if (index[i].id === id && /^[a-z0-9-]+\.html$/.test(index[i].page)) {
          go(index[i].page, id);
          return;
        }
        if (index[i].page === id + ".html") {
          go(id + ".html", id);
          return;
        }
      }
      $("missing").hidden = false;
    });
  }

  applyLang();
  followHash();
  window.addEventListener("pageshow", function (e) { if (e.persisted) { L.refresh(); applyLang(); } });
  window.addEventListener("hashchange", function () { $("missing").hidden = true; followHash(); });
})();
