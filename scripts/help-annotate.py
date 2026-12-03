#!/usr/bin/env python3
"""Draws the help's pictures: app screenshots with numbered circles and boxes.

    scripts/help-annotate.py --shots <shots-dir> [help/shots/<image>.json ...]

<shots-dir> holds one folder of screenshots per language, as
scripts/help-shots.sh takes them: help-en, help-hi and help-hl, each with
<name>.png and <name>.nodes.json (what the screen showed, as text with
bounds). Each spec in help/shots/ (all of them when none are named) becomes
help/img/<lang>/<image>.webp for every language.

A mark finds its place by the app's own string, looked up in the language
of the picture, so one spec fits every language:

    {
      "source": "export-choose",               the screenshot's name
      "display": "screen",                     screen (a whole phone screen) or detail (a part of it)
      "alt": {"en": "...", "hi": "...", "hi-Latn": "..."},
      "crop": {"top": 0.4, "bottom": 1.0},     optional, fractions of the screen's height
      "marks": [
        {"n": 2, "target": {"string": "export_quality_small"}, "box": true, "side": "left"}
      ]
    }

A target is {"string": name} (a node whose words or description are that
string), {"contains": name} (a node whose words include it), or
{"at": [x, y]} (fractions of the screen, for what has no words). Add
"nth": 1 to take the second match. A mark covers the button or card the
words are on (the smallest tappable node around them); "area": "text"
covers only the words. "side" places the number left, right,
above, below or on the target (auto when left out); "box": true rings the
target too. A target that is not on the screen fails the run, so a picture
never shows a mark in the wrong place. Each spec it draws gets "takenFrom":
the commit the screenshots were taken from (build.txt, written by
help-shots.sh), so a picture always says which code it shows.

Needs Python 3 with Pillow (PIL). Nothing is drawn from personal media:
the screenshots come from the test fixtures (scripts/help-shots.sh).
"""
import argparse
import glob
import json
import os
import re
import sys

try:
    from PIL import Image, ImageDraw, ImageFont
except ImportError:
    sys.exit("help-annotate: needs Pillow (python3 -c 'import PIL')")

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LANGS = {"en": "help-en", "hi": "help-hi", "hi-Latn": "help-hl"}
RES_DIRS = {"en": "values", "hi": "values-hi", "hi-Latn": "values-b+hi+Latn"}
FONT = os.path.join(ROOT, "app", "src", "main", "res", "font", "noto_sans_bold.ttf")
MARK = (214, 66, 0)      # deep orange: stands out on the app's light and amber colours
HALO = (255, 255, 255)
MAX_WIDTH = 540
RADIUS = 26
RING = 5
GAP = 10


class SpecError(Exception):
    pass


def load_strings():
    # The same reading of strings.xml as the page builder, so a mark and a step name one text.
    import importlib.util

    sys.dont_write_bytecode = True  # no __pycache__ in scripts/
    spec = importlib.util.spec_from_file_location("build_help", os.path.join(ROOT, "scripts", "build-help.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module.load_strings()


def find(nodes, target, lang, strings, size, where):
    w, h = size
    if "at" in target:
        x, y = target["at"]
        return (x * w - 1, y * h - 1, x * w + 1, y * h + 1)
    if "string" in target:
        key, exact = target["string"], True
    elif "contains" in target:
        key, exact = target["contains"], False
    else:
        raise SpecError(f"{where}: a target is string, contains or at")
    value = strings[lang].get(key)
    if value is None:
        raise SpecError(f"{where}: {key} is not a string in {RES_DIRS[lang]}")
    hits = []
    for node in nodes:
        # Only the app's own windows (never the status or navigation bar), and what is on screen.
        if not node.get("app", True) or not node.get("visible", True):
            continue
        texts = [node.get("text", "").strip(), node.get("desc", "").strip()]
        if any((t == value) if exact else (value in t) for t in texts if t):
            l, t, r, b = node["bounds"]
            if r > l and b > t:
                hits.append(node)
    if not hits:
        raise SpecError(f'{where}: "{value}" ({key}) is not on the {lang} screen')
    top = max(n.get("layer", 0) for n in hits)
    hits = [n for n in hits if n.get("layer", 0) == top]
    nth = target.get("nth", 0)
    if nth >= len(hits):
        raise SpecError(f'{where}: only {len(hits)} "{value}" on the {lang} screen')
    hit = hits[nth]
    if target.get("area", "button") == "button":
        # The words sit in a button or a card: mark the whole thing that is tapped.
        l, t, r, b = hit["bounds"]
        # Not a whole-screen scrim or sheet: at most a quarter of the screen.
        limit = w * h / 4
        around = [
            n for n in nodes
            if n.get("click") and n.get("layer", 0) == hit.get("layer", 0) and n.get("app", True)
            and n["bounds"][0] <= l and n["bounds"][1] <= t and n["bounds"][2] >= r and n["bounds"][3] >= b
            and (n["bounds"][2] - n["bounds"][0]) * (n["bounds"][3] - n["bounds"][1]) <= limit
        ]
        if around:
            hit = min(around, key=lambda n: (n["bounds"][2] - n["bounds"][0]) * (n["bounds"][3] - n["bounds"][1]))
    return tuple(hit["bounds"])


def place(box, side, area):
    """Where the number goes: beside the target, inside [area] (the part of the picture kept)."""
    l, t, r, b = box
    x0, y0, x1, y1 = area
    cy = (t + b) / 2
    cx = (l + r) / 2
    d = RADIUS + GAP
    options = {
        "left": (l - d, cy),
        "right": (r + d, cy),
        "above": (cx, t - d),
        "below": (cx, b + d),
        "on": (cx, cy),
    }
    m = RADIUS + RING

    def fits(p):
        return x0 + m <= p[0] <= x1 - m and y0 + m <= p[1] <= y1 - m

    # The side asked for, else the first side with room, else on the target.
    order = ([side] if side != "auto" else []) + ["left", "right", "above", "below"]
    x, y = next((options[n] for n in order if fits(options[n])), options["on"])
    return min(max(x, x0 + m), x1 - m), min(max(y, y0 + m), y1 - m)


def draw_marks(image, marks, font):
    d = ImageDraw.Draw(image)
    for box, number, ring in marks:
        if ring:
            l, t, r, b = box[:4]
            pad = 6
            rect = (l - pad, t - pad, r + pad, b + pad)
            d.rounded_rectangle(rect, radius=14, outline=HALO, width=RING + 4)
            d.rounded_rectangle(rect, radius=14, outline=MARK, width=RING)
    for box, number, ring in marks:
        if number is None:
            continue
        x, y = box[4], box[5]
        d.ellipse((x - RADIUS - 3, y - RADIUS - 3, x + RADIUS + 3, y + RADIUS + 3), fill=HALO)
        d.ellipse((x - RADIUS, y - RADIUS, x + RADIUS, y + RADIUS), fill=MARK)
        d.text((x, y + 1), str(number), font=font, fill=HALO, anchor="mm")


def build_of(folder, where):
    """The commit the screenshots in [folder] were taken from (help-shots.sh writes build.txt)."""
    path = os.path.join(folder, "build.txt")
    if not os.path.isfile(path):
        raise SpecError(f"{where}: no build.txt in {folder}: take the screenshots with scripts/help-shots.sh")
    with open(path, encoding="utf-8") as f:
        fields = dict(line.split(" ", 1) for line in f.read().splitlines() if " " in line)
    if not re.fullmatch(r"[0-9a-f]{40}", fields.get("commit", "")):
        raise SpecError(f"{where}: {path} has no commit")
    return {"commit": fields["commit"], "main": fields.get("origin/main", ""), "taken": fields.get("taken", "")}


def render(spec_path, shots, strings, font):
    name = os.path.splitext(os.path.basename(spec_path))[0]
    with open(spec_path, encoding="utf-8") as f:
        spec = json.load(f)
    written = []
    taken = {}
    for lang, folder in LANGS.items():
        where = f"help/shots/{name}.json ({lang})"
        taken[lang] = build_of(os.path.join(shots, folder), where)
        png = os.path.join(shots, folder, f'{spec["source"]}.png')
        dump = os.path.join(shots, folder, f'{spec["source"]}.nodes.json')
        if not os.path.isfile(png) or not os.path.isfile(dump):
            raise SpecError(f"{where}: no {spec['source']}.png with its .nodes.json in {os.path.join(shots, folder)}")
        image = Image.open(png).convert("RGB")
        with open(dump, encoding="utf-8") as f:
            screen = json.load(f)
        scale = screen.get("scale", image.width / screen["width"])
        full = (screen["width"], screen["height"])
        crop = spec.get("crop") or {}
        top, bottom = crop.get("top", 0.0), crop.get("bottom", 1.0)
        if not 0 <= top < bottom <= 1:
            raise SpecError(f"{where}: crop needs 0 <= top < bottom <= 1")
        area = (0, round(top * image.height), image.width, round(bottom * image.height))
        marks = []
        for i, mark in enumerate(spec.get("marks", [])):
            raw = find(screen["nodes"], mark["target"], lang, strings, full, f"{where} mark {i + 1}")
            box = tuple(v * scale for v in raw)
            if box[3] <= area[1] or box[1] >= area[3]:
                raise SpecError(f"{where} mark {i + 1}: the target is outside the crop")
            x, y = place(box, mark.get("side", "auto"), area)
            marks.append((box + (x, y), mark.get("n"), mark.get("box", False)))
        draw_marks(image, marks, font)
        image = image.crop(area)
        if image.width > MAX_WIDTH:
            image = image.resize((MAX_WIDTH, round(image.height * MAX_WIDTH / image.width)), Image.LANCZOS)
        written.append((os.path.join(ROOT, "help", "img", lang, f"{name}.webp"), image))
    # Written only once every language has drawn, so a failure never leaves a mixed set.
    done = []
    for out, image in written:
        os.makedirs(os.path.dirname(out), exist_ok=True)
        image.save(out, "WEBP", quality=80, method=6)
        done.append((out, os.path.getsize(out), image.size))
    # Which code each picture shows: one entry when every language came from the same commit.
    same = len({t["commit"] for t in taken.values()}) == 1
    spec["takenFrom"] = taken["en"] if same else taken
    with open(spec_path, "w", encoding="utf-8") as f:
        f.write(json.dumps(spec, ensure_ascii=False, indent=2) + "\n")
    return done


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--shots", required=True)
    parser.add_argument("specs", nargs="*")
    args = parser.parse_args()
    specs = args.specs or sorted(glob.glob(os.path.join(ROOT, "help", "shots", "*.json")))
    strings = load_strings()
    font = ImageFont.truetype(FONT, 30)
    failed = 0
    for spec in specs:
        try:
            for out, size, (w, h) in render(spec, args.shots, strings, font):
                print(f"{os.path.relpath(out, ROOT)}  {w}x{h}  {size // 1024} KB")
        except (SpecError, KeyError, ValueError, OSError) as e:
            failed += 1
            print(f"help-annotate: {e}", file=sys.stderr)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
