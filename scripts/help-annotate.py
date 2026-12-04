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
      "crop": {"top": 0.4, "bottom": 1.0},     optional, fractions of the screen's height,
                                               or {"fit": "content"}: just the words and buttons
      "marks": [
        {"n": 2, "target": {"string": "export_quality_small"}, "box": true, "side": "left"}
      ]
    }

A target is {"string": name} (a node whose words or description are that
string), {"contains": name} (a node whose words include it), or
{"at": [x, y]} (fractions of the screen, for what has no words). Add
"nth": 1 to take the second match. A mark covers the button or card the
words are on (the smallest tappable node around them); "area": "text"
covers only the words. "side" asks for the number left, right,
above or below the target (auto when left out); without it the number goes
to the first spot that covers no word, button or icon (the screen dump and
the pixels both checked), and the run fails when there is none. "side" may
differ per language ({"all": "below", "hi-Latn": "above"}): a side given that
way is checked against the words and buttons only, and "none" rings the
target with no number. "box": true rings the target too. A target that is not on the screen fails the run, so a picture
never shows a mark in the wrong place. Each spec it draws gets "takenFrom":
the commit the screenshots were taken from (build.txt, written by
help-shots.sh), so a picture always says which code it shows.

Needs Python 3 with Pillow (PIL). Nothing is drawn from personal media:
the screenshots come from the test fixtures (scripts/help-shots.sh).
"""
import argparse
import glob
import json
import math
import os
import re
import sys

try:
    from PIL import Image, ImageChops, ImageDraw, ImageFont, ImageStat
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
SMALL = 20  # a smaller number, for the margin beside a box
RING = 5
GAP = 10
INK = 200  # a screenshot pixel darker than this (grey level) is ink a halo must not cover
CALM = 6  # the most a spot may vary (grey levels, standard deviation) and still be "empty"


class SpecError(Exception):
    pass


def load_builder():
    # The page builder: the same reading of strings.xml, so a mark and a step name one text.
    import importlib.util

    sys.dont_write_bytecode = True  # no __pycache__ in scripts/
    spec = importlib.util.spec_from_file_location("build_help", os.path.join(ROOT, "scripts", "build-help.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


BUILD = load_builder()


def load_strings():
    return BUILD.load_strings()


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
            if n.get("click") and n.get("layer", 0) == hit.get("layer", 0) and n.get("app", True) and n.get("visible", True)
            and n["bounds"][0] <= l and n["bounds"][1] <= t and n["bounds"][2] >= r and n["bounds"][3] >= b
            and (n["bounds"][2] - n["bounds"][0]) * (n["bounds"][3] - n["bounds"][1]) <= limit
        ]
        if around:
            hit = min(around, key=lambda n: (n["bounds"][2] - n["bounds"][0]) * (n["bounds"][3] - n["bounds"][1]))
    l, t, r, b = hit["bounds"]
    return (max(l, 0), max(t, 0), min(r, w), min(b, h))


def place(box, side, area, others, gray, forced=False):
    """Where the number goes, and how big: beside the target, inside [area], on nothing else. Not on
    another word or button the screen lists ([others], placed numbers included), and only on calm
    pixels of [gray] (the picture in grey), which also keeps it off icons, radio circles and other
    cards the screen dump cannot see. Beside the target first, then a smaller number beside it (it
    fits the margin beside a box), then above or below. Returns (x, y, radius); fails when no spot
    is clean, so a picture never hides a control the reader is not meant to tap."""
    l, t, r, b = box
    x0, y0, x1, y1 = area
    cy = (t + b) / 2
    cx = (l + r) / 2

    def spots(radius):
        d, m = radius + GAP, radius + RING
        return {
            "left": (l - d, cy),
            "right": (r + d, cy),
            "above": (cx, t - d),
            "below": (cx, b + d),
            "above-left": (l + m, t - d),
            "below-left": (l + m, b + d),
            "above-right": (r - m, t - d),
            "below-right": (r - m, b + d),
        }

    def why(p, radius):
        m = radius + RING
        if not (x0 + m <= p[0] <= x1 - m and y0 + m <= p[1] <= y1 - m):
            return "no room"
        cl, ct, cr, cb = p[0] - m, p[1] - m, p[0] + m, p[1] + m
        if any(min(cr, o[2]) > max(cl, o[0]) and min(cb, o[3]) > max(ct, o[1]) for o in others):
            return "covers a word or button"
        region = gray.crop((round(cl), round(ct), round(cr), round(cb)))
        spread = ImageStat.Stat(region).stddev[0]
        return "clean" if spread < CALM else f"busy pixels ({spread:.0f})"

    def clean(p, radius, pixels=True):
        verdict = why(p, radius)
        return verdict == "clean" or (not pixels and verdict.startswith("busy"))

    beside = ["left", "right"]
    around = ["above", "below", "above-left", "below-left", "above-right", "below-right"]
    tries = [(side, RADIUS), (side, SMALL)] if side in spots(RADIUS) else []
    tries += [(n, RADIUS) for n in beside] + [(n, SMALL) for n in beside]
    tries += [(n, RADIUS) for n in around] + [(n, SMALL) for n in around]
    if side in spots(RADIUS) and forced:
        # The spec chose this spot for this language: it is checked against the words and buttons
        # only, because a spot across a box's edge looks busy to the pixel check but hides nothing.
        for radius in (RADIUS, SMALL):
            p = spots(radius)[side]
            if clean(p, radius, pixels=False):
                return p[0], p[1], radius
        raise SpecError(f"the {side} spot covers a word or a button")
    for name, radius in tries:
        p = spots(radius)[name]
        if clean(p, radius):
            return p[0], p[1], radius
    report = ", ".join(f"{n}: {why(spots(RADIUS)[n], RADIUS)}" for n in beside + around)
    raise SpecError(f"no clean spot for the number ({report}); choose one with \"side\" for this language")


def draw_marks(image, marks, fonts):
    d = ImageDraw.Draw(image)
    rings = [box for box, number, ring in marks if ring]
    pad = 6

    def frame(box):
        l, t, r, b = box[:4]
        return (l - pad, t - pad, r + pad, b + pad)

    def inside(box):
        l, t, r, b = box[:4]
        return (max(0, math.floor(l)), max(0, math.floor(t)), min(image.width, math.ceil(r)), min(image.height, math.ceil(b)))

    # The white halo is drawn inward from each ring and reaches 3 px into the box it rings (and into a
    # neighbour's box when two are close). A Hindi word's matras reach the very top of its box, and the
    # halo erased them. So after every halo, the screenshot's ink inside each ringed box (what stands
    # out from the halo's white: letters, icons, a field's outline) is put back, and only then are the
    # rings drawn: the halo still clears the background, as before, and never covers what was marked.
    kept = [at for at in map(inside, rings) if at[2] > at[0] and at[3] > at[1]]
    before = [(at, image.crop(at)) for at in kept]
    for box in rings:
        d.rounded_rectangle(frame(box), radius=14, outline=HALO, width=RING + 4)
    for at, pixels in before:
        ink = pixels.convert("L").point(lambda v: 255 if v < INK else 0)
        image.paste(pixels, at[:2], ink)
    for box in rings:
        d.rounded_rectangle(frame(box), radius=14, outline=MARK, width=RING)
    for box, number, ring in marks:
        if number is None:
            continue
        x, y, radius = box[4], box[5], box[6]
        d.ellipse((x - radius - 3, y - radius - 3, x + radius + 3, y + radius + 3), fill=HALO)
        d.ellipse((x - radius, y - radius, x + radius, y + radius), fill=MARK)
        d.text((x, y + 1), str(number), font=fonts[radius], fill=HALO, anchor="mm")


def others_than(nodes, target, scale, full):
    """The boxes of the screen's other words and buttons: not the target, nor what holds it, nor
    anything as big as a quarter of the screen (a sheet or a list)."""
    tl, tt, tr, tb = target
    limit = full[0] * full[1] / 4
    out = []
    for n in nodes:
        if not n.get("app", True) or not n.get("visible", True):
            continue
        l, t, r, b = n["bounds"]
        if not 0 < (r - l) * (b - t) <= limit or (l <= tl and t <= tt and r >= tr and b >= tb):
            continue
        if not (n.get("text") or n.get("desc") or n.get("click")):
            continue
        out.append(tuple(v * scale for v in (l, t, r, b)))
    return out


def content_span(image, nodes, scale, pad):
    """The rows of the picture that differ from the plain background around a box (sampled at the
    left edge, halfway down), between the status bar and the navigation bar, as fractions, with
    [pad]. From the pixels, so a box's icon or edge is never cut off."""
    h = image.height
    status = max([n["bounds"][3] * scale for n in nodes if not n.get("app", True) and n["bounds"][1] < h * 0.1] or [0])
    top_limit, bottom_limit = round(status) + 1, round(h * 0.95)
    background = image.getpixel((2, h // 2))
    plain = Image.new("RGB", image.size, background)
    diff = ImageChops.difference(image, plain).convert("L").point(lambda v: 255 if v > 16 else 0)
    box = diff.crop((0, top_limit, image.width, bottom_limit)).getbbox()
    if not box:
        return 0.0, 1.0
    top = (box[1] + top_limit) / h - pad
    bottom = (box[3] + top_limit) / h + pad
    return max(0.0, top), min(1.0, bottom)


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


def render(spec_path, shots, strings, fonts):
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
        fit = crop.get("fit") == "content"
        if fit:
            top, bottom = content_span(image, screen["nodes"], scale, crop.get("pad", 0.02))
        else:
            top, bottom = crop.get("top", 0.0), crop.get("bottom", 1.0)
        if not 0 <= top < bottom <= 1:
            raise SpecError(f"{where}: crop needs 0 <= top < bottom <= 1")
        area = (0, round(top * image.height), image.width, round(bottom * image.height))
        # A crop to the content grows to take in its numbers; a fixed crop keeps them inside.
        room = (0, 0, image.width, image.height) if fit else area
        gray = image.convert("L")
        marks, placed = [], []
        for i, mark in enumerate(spec.get("marks", [])):
            raw = find(screen["nodes"], mark["target"], lang, strings, full, f"{where} mark {i + 1}")
            box = tuple(v * scale for v in raw)
            if box[3] <= area[1] or box[1] >= area[3]:
                raise SpecError(f"{where} mark {i + 1}: the target is outside the crop")
            others = others_than(screen["nodes"], raw, scale, full) + placed
            side = mark.get("side", "auto")
            side = side.get(lang, side.get("all", "auto")) if isinstance(side, dict) else side
            number = None if side == "none" else mark.get("n")
            if number is None:
                # A ring with no number: for a button whose number has no clean spot ("side": "none").
                x, y, radius = 0, 0, RADIUS
            else:
                try:
                    # "side" may differ per language: {"en": "below", "hi-Latn": "above-right"}; a side
                    # given for this language is used as given (checked against words and buttons).
                    side = mark.get("side", "auto")
                    forced = isinstance(side, dict) and side.get(lang, side.get("all", "auto")) != "auto"
                    side = side.get(lang, side.get("all", "auto")) if isinstance(side, dict) else side
                    x, y, radius = place(box, side, room, others, gray, forced)
                except SpecError as e:
                    raise SpecError(f"{where} mark {i + 1}: {e}") from e
                m = radius + RING
                placed.append((x - m, y - m, x + m, y + m))
                print(f"  {name} {lang}: number {mark['n']} at {round(x)},{round(y)} (radius {radius})")
                if fit:
                    edge = m + 8
                    area = (0, max(0, round(min(area[1], y - edge, box[1] - 12))), image.width,
                            min(image.height, round(max(area[3], y + edge, box[3] + 12))))
            marks.append((box + (x, y, radius), number, mark.get("box", False) or number is None))
        draw_marks(image, marks, fonts)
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
    # Which code each picture shows: one entry when every language came from the same commit, and
    # what it was drawn from (the spec and the app strings it marks), so the build can tell a
    # picture that is out of date.
    same = len({t["commit"] for t in taken.values()}) == 1
    spec.pop("takenFrom", None)
    spec["takenFrom"] = dict(taken["en"] if same else taken, inputs=BUILD.picture_inputs(spec, strings))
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
    fonts = {RADIUS: ImageFont.truetype(FONT, 30), SMALL: ImageFont.truetype(FONT, 24)}
    failed = 0
    for spec in specs:
        try:
            for out, size, (w, h) in render(spec, args.shots, strings, fonts):
                print(f"{os.path.relpath(out, ROOT)}  {w}x{h}  {size // 1024} KB")
        except (SpecError, KeyError, ValueError, OSError) as e:
            failed += 1
            print(f"help-annotate: {e}", file=sys.stderr)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
