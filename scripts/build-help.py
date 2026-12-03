#!/usr/bin/env python3
"""Builds the ClearMovie help pages from help/ (help/README.md).

    scripts/build-help.py [--out <dir>]      build (default: site/help, not committed)
    scripts/build-help.py --check            validate and build into a temporary folder

The help is written once per section in help/sections/<id>.json, with the
English, Hindi and Hinglish text side by side, and help/chapters.json gives
the order. Button names are never typed: [[string_name]] puts in the app's
own string from app/src/main/res/values*/strings.xml, in the language of the
text, so the help always says what the app shows. The build fails on a
string that does not exist, a text missing a language, Devanagari in
Hinglish, an id used twice, or a picture missing for a language.

Every page holds all three languages; help/site/lang.js shows one before the
page is drawn, and the ids of headings are the same in every language, so a
link works whatever language the reader has chosen. Python 3 only, no
packages, so it runs on CI and on a Mac alike.
"""
import argparse
import html
import json
import os
import re
import shutil
import struct
import sys
import tempfile
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
HELP = os.path.join(ROOT, "help")
RES = os.path.join(ROOT, "app", "src", "main", "res")
LANGS = ["en", "hi", "hi-Latn"]
LANG_NAMES = {"en": "English", "hi": "हिन्दी", "hi-Latn": "Hinglish"}
RES_DIRS = {"en": "values", "hi": "values-hi", "hi-Latn": "values-b+hi+Latn"}
ID = re.compile(r"^[a-z0-9]+(-[a-z0-9]+)*$")
DEVANAGARI = re.compile(r"[\u0900-\u097F]")
TOKEN = re.compile(r"\[\[(.+?)\]\]")
PLACEHOLDER = re.compile(r"%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[a-zA-Z%]")
# Ids the pages use themselves: a section may not take one.
RESERVED = {"top", "main", "results", "results-list", "results-none", "results-failed", "results-head", "missing", "toast", "toast-text",
            "toast-link", "toast-close", "q", "q-clear", "lang-select", "search-form", "cm-data", "index"}
MARKER = ".built-by-build-help"

# Small line icons (24 x 24, drawn with the text colour), for [[icon:name]] and the page itself.
ICONS = {
    "more": '<circle cx="12" cy="5" r="1.8" fill="currentColor" stroke="none"/><circle cx="12" cy="12" r="1.8" fill="currentColor" stroke="none"/><circle cx="12" cy="19" r="1.8" fill="currentColor" stroke="none"/>',
    "settings": '<circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z"/>',
    "help": '<circle cx="12" cy="12" r="9.5"/><path d="M9.3 9.2a2.8 2.8 0 0 1 5.4 1c0 1.9-2.7 2.5-2.7 4"/><circle cx="12" cy="17.6" r="0.6" fill="currentColor"/>',
    "add": '<path d="M12 5v14M5 12h14"/>',
    "play": '<path d="M8 5.5v13l10.5-6.5z" fill="currentColor"/>',
    "back": '<path d="M19 12H5m6-6-6 6 6 6"/>',
    "share": '<circle cx="18" cy="5" r="3"/><circle cx="6" cy="12" r="3"/><circle cx="18" cy="19" r="3"/><path d="m8.6 13.5 6.8 4M15.4 6.5l-6.8 4"/>',
    "export": '<path d="M12 15V4m0 0-4.5 4.5M12 4l4.5 4.5M5 14v5h14v-5"/>',
    "send": '<path d="M4 12 20 4l-4 16-4.5-6.5z M11.5 13.5 20 4"/>',
    "undo": '<path d="M9 14 4 9l5-5"/><path d="M4 9h10.5a5.5 5.5 0 0 1 0 11H11"/>',
    "delete": '<path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13"/>',
    "mic": '<rect x="9" y="3" width="6" height="11" rx="3"/><path d="M5.5 11a6.5 6.5 0 0 0 13 0M12 17.5V21"/>',
    "link": '<path d="M10 14a4.5 4.5 0 0 0 6.4 0l3-3a4.5 4.5 0 0 0-6.4-6.4l-1.2 1.2"/><path d="M14 10a4.5 4.5 0 0 0-6.4 0l-3 3a4.5 4.5 0 0 0 6.4 6.4l1.2-1.2"/>',
    "search": '<circle cx="10.5" cy="10.5" r="6.5"/><path d="m15.5 15.5 5 5"/>',
    "globe": '<circle cx="12" cy="12" r="9.5"/><path d="M2.5 12h19M12 2.5c2.6 2.6 3.9 5.8 3.9 9.5s-1.3 6.9-3.9 9.5c-2.6-2.6-3.9-5.8-3.9-9.5S9.4 5.1 12 2.5z"/>',
    "list": '<path d="M8 6h13M8 12h13M8 18h13"/><circle cx="3.5" cy="6" r="1" fill="currentColor"/><circle cx="3.5" cy="12" r="1" fill="currentColor"/><circle cx="3.5" cy="18" r="1" fill="currentColor"/>',
    "wait": '<path d="M7 3h10M7 21h10M8 3c0 5 8 5 8 9s-8 4-8 9M16 3c0 5-8 5-8 9s8 4 8 9"/>',
    "check": '<circle cx="12" cy="12" r="9.5"/><path d="m7.5 12.5 3 3 6-6.5"/>',
    "info": '<circle cx="12" cy="12" r="9.5"/><path d="M12 11v6"/><circle cx="12" cy="7.6" r="0.6" fill="currentColor"/>',
    "close": '<path d="M6 6l12 12M18 6 6 18"/>',
    "prev": '<path d="m15 5-7 7 7 7"/>',
    "next": '<path d="m9 5 7 7-7 7"/>',
    "up": '<path d="m5 15 7-7 7 7"/>',
}


class HelpError(Exception):
    pass


def icon(name, cls="ic"):
    return (
        f'<svg class="{cls}" viewBox="0 0 24 24" aria-hidden="true" focusable="false" fill="none" '
        f'stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">{ICONS[name]}</svg>'
    )


def esc(text):
    return html.escape(text, quote=True)


def load_json(path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError) as e:
        raise HelpError(f"{os.path.relpath(path, ROOT)}: {e}") from e


# ---- the app's strings ---------------------------------------------------------------------

def android_text(element):
    """The text Android shows for a <string>: quotes, escapes and spaces as aapt reads them."""
    raw = "".join(element.itertext())
    out, i, quoted = [], 0, False
    while i < len(raw):
        c = raw[i]
        if c == "\\" and i + 1 < len(raw):
            n = raw[i + 1]
            if n == "u" and re.fullmatch(r"[0-9a-fA-F]{4}", raw[i + 2:i + 6]):
                out.append(chr(int(raw[i + 2:i + 6], 16)))
                i += 6
                continue
            out.append({"n": "\n", "t": "\t"}.get(n, n))
            i += 2
            continue
        if c == '"':
            quoted = not quoted
        elif c.isspace() and not quoted:
            if not out or out[-1] != " ":
                out.append(" ")
        else:
            out.append(c)
        i += 1
    return "".join(out).strip()


def load_strings():
    strings = {}
    for lang, folder in RES_DIRS.items():
        table = {}
        directory = os.path.join(RES, folder)
        for name in sorted(os.listdir(directory)):
            if not (name.startswith("strings") and name.endswith(".xml")):
                continue
            for element in ET.parse(os.path.join(directory, name)).getroot().findall("string"):
                table[element.get("name")] = android_text(element)
        strings[lang] = table
    # Untranslated names (product names, URLs) show the English text in every language.
    for lang in ("hi", "hi-Latn"):
        for key, value in strings["en"].items():
            strings[lang].setdefault(key, value)
    return strings


# ---- text ----------------------------------------------------------------------------------

class Text:
    """Renders one language's text: tokens become the app's button names or icons."""

    def __init__(self, strings, lang, where):
        self.strings, self.lang, self.where = strings, lang, where

    def ui_name(self, token):
        if token.startswith('"') and token.endswith('"') and len(token) > 2:
            return token[1:-1]
        value = self.strings[self.lang].get(token)
        if value is None:
            raise HelpError(f"{self.where}: [[{token}]] is not a string in {RES_DIRS[self.lang]}/strings*.xml")
        if PLACEHOLDER.search(value):
            raise HelpError(f"{self.where}: [[{token}]] has a placeholder; write that text out instead")
        return value

    def html(self, text):
        parts, last = [], 0
        for m in TOKEN.finditer(text):
            parts.append(esc(text[last:m.start()]))
            token = m.group(1).strip()
            if token.startswith("icon:"):
                name = token[5:]
                if name not in ICONS:
                    raise HelpError(f"{self.where}: [[{token}]]: no such icon (icons: {', '.join(sorted(ICONS))})")
                parts.append(icon(name, "ic inline"))
            else:
                parts.append(f'<span class="ui">\u201c{esc(self.ui_name(token))}\u201d</span>')
            last = m.end()
        parts.append(esc(text[last:]))
        return "".join(parts)

    def plain(self, text):
        def sub(m):
            token = m.group(1).strip()
            return "" if token.startswith("icon:") else f"\u201c{self.ui_name(token)}\u201d"

        flat = re.sub(r"\s+", " ", TOKEN.sub(sub, text))
        return re.sub(r" ([.,;:!?\u0964])", r"\1", flat).strip()


def check_text(value, where):
    if not isinstance(value, dict) or set(value) != set(LANGS):
        raise HelpError(f"{where}: needs exactly {', '.join(LANGS)}")
    for lang in LANGS:
        text = value[lang]
        if not isinstance(text, str) or not text.strip():
            raise HelpError(f"{where}: {lang} is empty")
        outside = TOKEN.sub("", text)
        if lang == "hi-Latn" and DEVANAGARI.search(outside):
            raise HelpError(f"{where}: Hinglish is written in Latin letters (Devanagari found)")
        if lang == "hi" and not DEVANAGARI.search(text):
            raise HelpError(f"{where}: the Hindi text has no Devanagari")
        if "[[" in outside or "]]" in outside:
            raise HelpError(f"{where}: {lang} has an unclosed [[ ]]")
    return value


def tri(value, render, tag="span", cls="t"):
    """One element per language; the stylesheet shows the reader's language only."""
    return "".join(
        f'<{tag} class="{cls}" data-l="{lang}" lang="{lang}">{render(lang, value[lang])}</{tag}>' for lang in LANGS
    )


# ---- pictures ------------------------------------------------------------------------------

def webp_size(path):
    with open(path, "rb") as f:
        head = f.read(30)
    if head[:4] != b"RIFF" or head[8:12] != b"WEBP":
        raise HelpError(f"{os.path.relpath(path, ROOT)} is not a WebP file")
    kind = head[12:16]
    if kind == b"VP8X":
        return 1 + int.from_bytes(head[24:27], "little"), 1 + int.from_bytes(head[27:30], "little")
    if kind == b"VP8 ":
        w, h = struct.unpack("<HH", head[26:30])
        return w & 0x3FFF, h & 0x3FFF
    if kind == b"VP8L":
        b = int.from_bytes(head[21:25], "little")
        return (b & 0x3FFF) + 1, ((b >> 14) & 0x3FFF) + 1
    raise HelpError(f"{os.path.relpath(path, ROOT)}: unknown WebP kind")


def picture_inputs(spec, strings):
    """A fingerprint of what a picture is drawn from: its spec (without takenFrom) and, in every
    language, the app strings its marks look for. help-annotate.py stores it; the build compares."""
    import hashlib

    # The alt text never reaches the pixels, so it may change without drawing again.
    body = {k: v for k, v in spec.items() if k not in ("takenFrom", "alt")}
    keys = sorted(
        {m["target"][k] for m in spec.get("marks", []) for k in ("string", "contains") if k in m.get("target", {})}
    )
    texts = {lang: [strings[lang].get(k) for k in keys] for lang in LANGS}
    blob = json.dumps({"spec": body, "strings": texts}, ensure_ascii=False, sort_keys=True)
    return hashlib.sha256(blob.encode("utf-8")).hexdigest()[:16]


class Pictures:
    def __init__(self, strings):
        self.strings = strings
        self.used = {}

    def figure(self, name, where):
        if not ID.match(name):
            raise HelpError(f"{where}: picture name {name!r} must be lower-case words joined by -")
        spec_path = os.path.join(HELP, "shots", f"{name}.json")
        if not os.path.isfile(spec_path):
            raise HelpError(f"{where}: no picture spec help/shots/{name}.json")
        spec = load_json(spec_path)
        alt = check_text(spec.get("alt"), f"help/shots/{name}.json alt")
        taken = spec.get("takenFrom")
        if not isinstance(taken, dict) or not (
            re.fullmatch(r"[0-9a-f]{40}", str(taken.get("commit", "")))
            or all(re.fullmatch(r"[0-9a-f]{40}", str(taken.get(lang, {}).get("commit", ""))) for lang in LANGS)
        ):
            raise HelpError(f"help/shots/{name}.json: no takenFrom: draw its pictures with scripts/help-shots.sh")
        if taken.get("inputs") != picture_inputs(spec, self.strings):
            raise HelpError(
                f"help/shots/{name}.json: the spec or an app string it marks changed since its pictures were "
                "drawn: draw them again with scripts/help-shots.sh"
            )
        display = spec.get("display", "screen")
        if display not in ("screen", "detail"):
            raise HelpError(f"help/shots/{name}.json: display is screen or detail")
        out = []
        for lang in LANGS:
            path = os.path.join(HELP, "img", lang, f"{name}.webp")
            if not os.path.isfile(path):
                raise HelpError(f"{where}: help/img/{lang}/{name}.webp is missing (scripts/help-shots.sh makes it)")
            w, h = webp_size(path)
            self.used[(lang, name)] = path
            out.append(
                f'<figure class="shot {display} t" data-l="{lang}" lang="{lang}"><img src="img/{lang}/{name}.webp" '
                f'width="{w}" height="{h}" alt="{esc(Text(self.strings, lang, where).plain(alt[lang]))}" '
                f'loading="lazy" decoding="async"></figure>'
            )
        return "".join(out)


# ---- pages ---------------------------------------------------------------------------------

class Site:
    def __init__(self):
        self.strings = load_strings()
        self.ui = load_json(os.path.join(HELP, "ui.json"))
        for lang in LANGS:
            if lang not in self.ui:
                raise HelpError(f"help/ui.json: no {lang}")
            missing = set(self.ui["en"]) - set(self.ui[lang])
            if missing:
                raise HelpError(f"help/ui.json: {lang} lacks {', '.join(sorted(missing))}")
        book = load_json(os.path.join(HELP, "chapters.json"))
        self.base = book["baseUrl"]
        if not self.base.startswith("https://") or not self.base.endswith("/"):
            raise HelpError("help/chapters.json: baseUrl is an https URL ending in /")
        self.pictures = Pictures(self.strings)
        self.ids = {}
        self.chapters = []
        listed = set()
        for chapter in book["chapters"]:
            self.claim(chapter["id"], "chapter", "help/chapters.json")
            check_text(chapter["title"], f"chapter {chapter['id']} title")
            sections = []
            for sid in chapter["sections"]:
                self.claim(sid, "section", "help/chapters.json")
                listed.add(sid)
                path = os.path.join(HELP, "sections", f"{sid}.json")
                if os.path.isfile(path):
                    sections.append(self.read_section(sid, path))
            self.chapters.append({"id": chapter["id"], "title": chapter["title"], "sections": sections})
        folder = os.path.join(HELP, "sections")
        for name in sorted(os.listdir(folder)) if os.path.isdir(folder) else []:
            if name.endswith(".json") and name[:-5] not in listed:
                raise HelpError(f"help/sections/{name}: not listed in help/chapters.json")
        for lang in LANGS:
            folder = os.path.join(HELP, "img", lang)
            for name in sorted(os.listdir(folder)) if os.path.isdir(folder) else []:
                if not os.path.isfile(os.path.join(HELP, "shots", os.path.splitext(name)[0] + ".json")):
                    raise HelpError(f"help/img/{lang}/{name}: no spec in help/shots/; remove the picture or add its spec")
        self.ready = [c for c in self.chapters if c["sections"]]
        self.complete = all(len(c["sections"]) == len(b["sections"]) for c, b in zip(self.chapters, book["chapters"]))

    def claim(self, ident, kind, where):
        if not isinstance(ident, str) or not ID.match(ident):
            raise HelpError(f"{where}: {kind} id {ident!r} must be lower-case words joined by -")
        if ident in RESERVED:
            raise HelpError(f"{where}: {kind} id {ident!r} is used by the pages themselves; choose another")
        if ident in self.ids:
            raise HelpError(f"{where}: id {ident!r} is used twice ({self.ids[ident]} and {kind})")
        self.ids[ident] = kind

    def read_section(self, sid, path):
        where = f"help/sections/{sid}.json"
        s = load_json(path)
        if s.get("id") != sid:
            raise HelpError(f"{where}: id must be {sid!r}, as its file name")
        unknown = set(s) - {"id", "title", "summary", "keywords", "blocks"}
        if unknown:
            raise HelpError(f"{where}: unknown {', '.join(sorted(unknown))}")
        check_text(s.get("title"), f"{where} title")
        if "summary" in s:
            check_text(s["summary"], f"{where} summary")
        if "keywords" in s:
            check_text(s["keywords"], f"{where} keywords")
        blocks = s.get("blocks")
        if not isinstance(blocks, list) or not blocks:
            raise HelpError(f"{where}: blocks is a list of steps, sub, note and image blocks")
        for i, b in enumerate(blocks):
            at = f"{where} block {i + 1}"
            kind = b.get("type")
            allowed = {"steps": {"steps"}, "sub": {"id", "title"}, "note": {"text"}, "image": {"image"}}.get(kind, set())
            unknown = set(b) - allowed - {"type"}
            if unknown:
                raise HelpError(f"{at}: a {kind} block has no {', '.join(sorted(unknown))}")
            if kind == "steps":
                if not b.get("steps"):
                    raise HelpError(f"{at}: steps is empty")
                for j, step in enumerate(b["steps"]):
                    check_text(step.get("text"), f"{at} step {j + 1}")
                    if "result" in step:
                        check_text(step["result"], f"{at} step {j + 1} result")
                    extra = set(step) - {"text", "result", "image", "wait"}
                    if extra:
                        raise HelpError(f"{at} step {j + 1}: unknown {', '.join(sorted(extra))}")
                    if "wait" in step and not isinstance(step["wait"], bool):
                        raise HelpError(f"{at} step {j + 1}: wait is true or false")
            elif kind == "sub":
                self.claim(b.get("id"), "subsection", at)
                check_text(b.get("title"), f"{at} title")
            elif kind == "note":
                check_text(b.get("text"), at)
            elif kind == "image":
                if not b.get("image"):
                    raise HelpError(f"{at}: image needs a name")
            else:
                raise HelpError(f"{at}: type is steps, sub, note or image")
        return s

    # -- rendering --

    def t(self, where):
        def render(lang, text):
            return Text(self.strings, lang, where).html(text)

        return render

    def ui_tri(self, key, tag="span"):
        return tri({lang: self.ui[lang][key] for lang in LANGS}, lambda _l, v: esc(v), tag)

    def heading(self, level, ident, title, where, target=None, inner=None, row=""):
        """A heading with its link button; [target] is the page it links to when not this part of this page,
        and [row] another class for its row."""
        href = target or f"#{ident}"
        text = inner or tri(title, self.t(where))
        attr = f' id="{ident}" class="anchor-target"' if ident else ""
        return (
            f'<div class="hrow h{level}row{" " + row if row else ""}"><h{level}{attr}>{text}</h{level}>'
            f'<a class="hlink" href="{href}" data-aria="linkTo" aria-label="{esc(self.ui["en"]["linkTo"])}">'
            f'{icon("link")}</a></div>'
        )

    def section_html(self, s):
        where = f"help/sections/{s['id']}.json"
        out = ['<section class="sec">', self.heading(2, s["id"], s["title"], where)]
        if "summary" in s:
            out.append(f'<div class="summary">{tri(s["summary"], self.t(where), "p")}</div>')
        for b in s["blocks"]:
            kind = b["type"]
            if kind == "sub":
                out.append(self.heading(3, b["id"], b["title"], where))
            elif kind == "note":
                out.append(
                    f'<aside class="note">{icon("info", "ic note-ic")}<div><p class="label">{self.ui_tri("note")}</p>'
                    f'{tri(b["text"], self.t(where), "p")}</div></aside>'
                )
            elif kind == "image":
                out.append(self.pictures.figure(b["image"], where))
            else:
                out.append('<ol class="steps">')
                for step in b["steps"]:
                    cls = "step wait" if step.get("wait") else "step"
                    body = [tri(step["text"], self.t(where), "p", "t stext")]
                    if step.get("wait"):
                        body.insert(0, f'<p class="waitlabel">{icon("wait")}{self.ui_tri("wait")}</p>')
                    if "result" in step:
                        body.append(
                            f'<p class="result">{icon("check")}<span><span class="rl">{self.ui_tri("result")}</span> '
                            f'{tri(step["result"], self.t(where))}</span></p>'
                        )
                    if step.get("image"):
                        body.append(self.pictures.figure(step["image"], where))
                    out.append(f'<li class="{cls}"><div class="sbody">{"".join(body)}</div></li>')
                out.append("</ol>")
        out.append(f'<p class="totop"><a href="#top">{icon("up")}{self.ui_tri("backToTop")}</a></p>')
        out.append("</section>")
        return "\n".join(out)

    def page(self, name, titles, body, *, home=False):
        blob = {"ui": self.ui, "titles": titles, "base": self.base, "page": name, "home": home}
        data = js_safe(json.dumps(blob, ensure_ascii=False))
        options = "".join(
            f'<option value="{lang}" lang="{lang}">{esc(LANG_NAMES[lang])}</option>' for lang in LANGS
        )
        lead = (
            f'<span class="brand">{icon("help")}<span>{self.ui_tri("siteTitle")}</span></span>'
            if home
            else f'<a class="home" href="index.html">{icon("list")}<span>{self.ui_tri("contents")}</span></a>'
        )
        return f"""<!doctype html>
<html lang="en" data-lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; base-uri 'none'; form-action 'none'">
<meta name="referrer" content="no-referrer">
<title>{esc(titles["en"])}</title>
<link rel="canonical" href="{esc(self.base + name)}">
<meta name="color-scheme" content="light dark">
<script src="assets/lang.js"></script>
<link rel="stylesheet" href="assets/help.css">
<script src="assets/help.js" defer></script>
</head>
<body>
<header class="top" id="top">
  <div class="row">
    {lead}
    <label class="lang">{icon("globe")}<span class="sr">{self.ui_tri("language")}</span>
      <select id="lang-select" data-aria="language" aria-label="{esc(self.ui["en"]["language"])}">{options}</select></label>
  </div>
</header>
<div class="searchbar">
  <form class="search" role="search" id="search-form">
    <label class="sr" for="q">{self.ui_tri("search")}</label>
    {icon("search", "ic search-ic")}
    <input id="q" type="search" autocomplete="off" autocapitalize="off" spellcheck="false" enterkeyhint="search"
      maxlength="80" placeholder="{esc(self.ui["en"]["searchHint"])}">
    <button type="button" id="q-clear" class="clear" hidden data-aria="clearSearch" aria-label="{esc(self.ui["en"]["clearSearch"])}">{icon("close")}</button>
  </form>
</div>
<div class="results" id="results" hidden>
  <p class="rhead" id="results-head">{self.ui_tri("results")}</p>
  <ol id="results-list"></ol>
  <p id="results-none" class="none" hidden>{self.ui_tri("noResults")}</p>
  <p id="results-failed" class="none" hidden>{self.ui_tri("searchFailed")}</p>
</div>
<p class="missing" id="missing" hidden>{self.ui_tri("notFound")} <a href="index.html">{self.ui_tri("contents")}</a></p>
<main id="main">
{body}
</main>
<footer class="foot"><p>{self.ui_tri("footer")}</p></footer>
<div class="toast" id="toast" role="status" hidden>
  <p id="toast-text"></p>
  <input id="toast-link" type="text" readonly aria-labelledby="toast-text">
  <button type="button" id="toast-close" class="clear" data-aria="close" aria-label="{esc(self.ui["en"]["close"])}">{icon("close")}</button>
</div>
<script type="application/json" id="cm-data">{data}</script>
</body>
</html>
"""

    def chapter_page(self, index, chapter):
        where = f"chapter {chapter['id']}"
        toc = "".join(
            f'<li><a href="#{s["id"]}">{tri(s["title"], self.t(where))}</a></li>' for s in chapter["sections"]
        )
        body = [
            self.heading(1, chapter["id"], chapter["title"], where),
            f'<nav class="toc" data-aria="inThisChapter" aria-label="{esc(self.ui["en"]["inThisChapter"])}"><p class="label">{self.ui_tri("inThisChapter")}</p><ul>{toc}</ul></nav>',
        ]
        body += [self.section_html(s) for s in chapter["sections"]]
        pager = []
        if index > 0:
            prev = self.ready[index - 1]
            pager.append(f'<a class="prev" href="{prev["id"]}.html">{icon("prev")}<span><small>{self.ui_tri("previous")}</small>'
                         f'{tri(prev["title"], self.t(where))}</span></a>')
        if index + 1 < len(self.ready):
            nxt = self.ready[index + 1]
            pager.append(f'<a class="next" href="{nxt["id"]}.html"><span><small>{self.ui_tri("next")}</small>'
                         f'{tri(nxt["title"], self.t(where))}</span>{icon("next")}</a>')
        if pager:
            body.append(f'<nav class="pager">{"".join(pager)}</nav>')
        titles = {lang: f'{Text(self.strings, lang, where).plain(chapter["title"][lang])} - {self.ui[lang]["siteTitle"]}'
                  for lang in LANGS}
        return self.page(f'{chapter["id"]}.html', titles, "\n".join(body))

    def index_page(self):
        cards = []
        for chapter in self.ready:
            where = f"chapter {chapter['id']}"
            items = "".join(
                f'<li><a href="{chapter["id"]}.html#{s["id"]}">{tri(s["title"], self.t(where))}</a></li>'
                for s in chapter["sections"]
            )
            link = f'<a href="{chapter["id"]}.html">{tri(chapter["title"], self.t(where))}</a>'
            cards.append(
                f'<section class="card">{self.heading(2, None, None, where, chapter["id"] + ".html", link)}'
                f"<ul>{items}</ul></section>"
            )
        soon = "" if self.complete else f'<p class="soon">{icon("info")}{self.ui_tri("moreSoon")}</p>'
        body = (
            # site-h1: inside the app, whose top bar already says Help, this heading is for screen readers only.
            f'{self.heading(1, None, None, "index", "index.html", self.ui_tri("siteTitle"), row="site-h1")}'
            f'<p class="lead">{self.ui_tri("intro")}</p>{soon}'
            f'<div class="cards">{"".join(cards)}</div>'
        )
        return self.page("index.html", {lang: self.ui[lang]["siteTitle"] for lang in LANGS}, body, home=True)

    def search_index(self, lang):
        items = []
        for chapter in self.ready:
            chapter_title = Text(self.strings, lang, chapter["id"]).plain(chapter["title"][lang])
            for s in chapter["sections"]:
                plain = Text(self.strings, lang, s["id"]).plain
                current = {
                    "id": s["id"],
                    "page": f'{chapter["id"]}.html',
                    "title": plain(s["title"][lang]),
                    "chapter": chapter_title,
                    "text": [],
                    "keys": plain(s["keywords"][lang]) + " " if "keywords" in s else "",
                }
                if lang != "en":
                    current["keys"] += plain(s["title"]["en"])
                if "summary" in s:
                    current["text"].append(plain(s["summary"][lang]))
                items.append(current)
                for b in s["blocks"]:
                    if b["type"] == "sub":
                        current = {"id": b["id"], "page": f'{chapter["id"]}.html', "title": plain(b["title"][lang]),
                                   "chapter": f'{chapter_title} \u203a {plain(s["title"][lang])}',
                                   "text": [], "keys": plain(b["title"]["en"]) if lang != "en" else ""}
                        items.append(current)
                    elif b["type"] == "note":
                        current["text"].append(plain(b["text"][lang]))
                    elif b["type"] == "steps":
                        for step in b["steps"]:
                            current["text"].append(plain(step["text"][lang]))
                            if "result" in step:
                                current["text"].append(plain(step["result"][lang]))
        for item in items:
            item["keys"] = item["keys"].strip()
        data = js_safe(json.dumps(items, ensure_ascii=False, separators=(",", ":")))
        return f'(window.CMHelpSearch = window.CMHelpSearch || {{}})["{lang}"] = {data};\n'

    def build(self, out):
        if os.path.lexists(out):
            # Only ever a folder this script made: never delete anything else.
            if not os.path.isfile(os.path.join(out, MARKER)) or os.path.islink(out):
                raise HelpError(f"{out} exists and was not made by build-help.py; remove it yourself or choose another --out")
            shutil.rmtree(out)
        os.makedirs(os.path.join(out, "assets"))
        write(os.path.join(out, MARKER), "Made by scripts/build-help.py; deleted and made again on each build.\n")
        for i, chapter in enumerate(self.ready):
            write(os.path.join(out, f'{chapter["id"]}.html'), self.chapter_page(i, chapter))
        write(os.path.join(out, "index.html"), self.index_page())
        for lang in LANGS:
            write(os.path.join(out, "assets", f"search-{lang}.js"), self.search_index(lang))
        for name in ("help.css", "help.js", "lang.js"):
            shutil.copyfile(os.path.join(HELP, "site", name), os.path.join(out, "assets", name))
        for (lang, name), path in sorted(self.pictures.used.items()):
            os.makedirs(os.path.join(out, "img", lang), exist_ok=True)
            shutil.copyfile(path, os.path.join(out, "img", lang, f"{name}.webp"))


def js_safe(text):
    """JSON that is safe inside a script element and in older JavaScript engines."""
    return text.replace("<", "\\u003c").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")


def write(path, text):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", default=os.path.join(ROOT, "site", "help"))
    parser.add_argument("--check", action="store_true", help="validate and build into a temporary folder")
    args = parser.parse_args()
    try:
        site = Site()
        if args.check:
            with tempfile.TemporaryDirectory() as tmp:
                site.build(os.path.join(tmp, "help"))
        else:
            out = os.path.abspath(args.out)
            if os.path.basename(out) != "help" or out == HELP:
                raise HelpError(f"--out must be a folder named help, other than help/ itself, not {out}")
            site.build(out)
    except HelpError as e:
        print(f"build-help: {e}", file=sys.stderr)
        return 1
    sections = sum(len(c["sections"]) for c in site.chapters)
    print(f"build-help: {sections} sections in {len(site.ready)} chapters, {len(site.pictures.used)} pictures"
          + ("" if args.check else f", written to {os.path.relpath(os.path.abspath(args.out), ROOT)}"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
