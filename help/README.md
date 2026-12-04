# The ClearMovie help

The step-by-step help that the website shows at
[itsluminous.github.io/ClearMovie/help](https://itsluminous.github.io/ClearMovie/help/),
in English, Hindi and Hinglish. How to write it is in [STYLE.md](STYLE.md).

## Files

| File | What it is | Who changes it |
| --- | --- | --- |
| `chapters.json` | The chapters, in reading order, and the ids of their sections | Only to add or move a section |
| `sections/<id>.json` | One section: its title, steps, subsections and notes, in all three languages | The section's writer |
| `shots/<picture>.json` | How one picture is made: which screenshot, and where its numbers and rings go | The section's writer |
| `img/<lang>/<picture>.webp` | The finished pictures, one per language (made by `scripts/help-shots.sh`) | Made, never drawn by hand |
| `ui.json` | The help's own words: search, language, "What happens:" and the rest | Rarely |
| `site/` | The pages' stylesheet and scripts | Rarely |

Name a section's pictures after the section: `save-video-sizes` belongs to `save-video`.

## Building the pages

```sh
python3 scripts/build-help.py           # writes site/help/ (not committed)
python3 scripts/build-help.py --check   # checks everything, writes nothing
```

The build puts the app's own text in for every `[[string_name]]`, so a renamed
or missing string fails the build instead of reaching the help. (A string not
yet translated shows in English, as it does in the app.) The build also fails on
a text missing a language, Devanagari in Hinglish, an id used twice or one the
pages use themselves, an unknown field, a section not listed in `chapters.json`,
or a picture missing for a language or not drawn by `help-shots.sh`. Android CI runs `--check` on every change, and the website deploy
(`.github/workflows/pages.yml`) builds the pages from `main`.

A section whose file does not exist yet is left out, and a chapter with no
sections yet does not show. Until every section is written, the contents page
says that more topics are coming.

To look at the pages, build them and serve `site/` on your own computer only:

```sh
python3 scripts/build-help.py && python3 -m http.server 8000 --bind 127.0.0.1 --directory site
```

then open `http://127.0.0.1:8000/help/`.

## Links and languages

Every heading has the same id in every language, and each page holds all three
languages, so one link (`save.html#share-on-whatsapp`) opens the same part in
whatever language the reader has chosen. `index.html#<id>` goes to the page that
has that id, so a link needs only the id. The link button beside each heading
copies the public address with the language shown as a hint (`?hl=hi-Latn`).

Ids are public addresses: never rename one once it is on `main`. To retire a
section, keep its id as a subsection of the section that replaces it.

The language shown (`site/lang.js`):

1. `?lang=en`, `?lang=hi` or `?lang=hi-Latn` in the address: the app passes its
   own language this way. It wins, unless the reader picked another language in the help's menu while
   that same `?lang=` was given; then the reader's pick wins. So the help follows
   the app's language, and a pick made in the help lasts until the app's language
   changes.
2. Without `?lang=`: the language of this visit, then the reader's last pick,
   then `?hl=` (the hint a copied link or the help's own links carry), then Hindi
   if the browser asks for Hindi, else English. A hint never clears a pick.

The in-app screen opens `index.html` (or, from the editor, `arrange.html`) with `?lang=<the app's language>&app=1`. Its WebView must
turn DOM storage on so a pick is remembered. The `?lang=` a pick was made under is
this visit's, or, inside the app when the visit lost it, the last `?lang=` the app
gave: the app's WebView starts a new visit when the phone turns, keeping the address
but not the visit's storage, and a pick made then still counts as made under the
app's language. A browser keeps to the visit's own `?lang=`.

`app=1` says the page is inside the app (the help's own links and the address keep
it; the link button beside a heading never adds it). The page then leaves out what the app's top bar
already shows: the contents page's title (still there for screen readers) and the
link button beside each heading. The language menu, search and topics stay. In a
browser, without `app=1`, the pages look as they always do. Without it the language still holds:
the address keeps `?hl=` of the language shown (`?lang=` is replaced by it), and
the help's own links carry it too, so links and reload keep the language; Back
returns to a page in the language it had then.

The pick is kept in the browser's own storage on the phone. Nothing is sent
anywhere: the pages load no fonts, scripts or pictures from other sites, and
their Content-Security-Policy allows only their own files.

## Pictures

```sh
ANDROID_SERIAL=emulator-5750 scripts/help-shots.sh /tmp/clearmovie-help-shots
```

The pictures always show the latest code, never a published release, because a
release lacks what was added since. `help-shots.sh` fetches `origin`, refuses a
checkout that does not contain the fetched `origin/main` or has uncommitted
changes under `app/`, and builds and installs the debug app and its test APK from
the checkout itself. It then takes screenshots with UxTour (an instrumented test,
`scripts/ux-screens.sh`) in each language, on a phone-sized screen in the light
theme, and `help-annotate.py` draws every spec in `shots/`, writing the commit the
screenshots came from into the spec as `takenFrom`, with the `origin/main` they
contain and a fingerprint of the spec (all but its `alt`) and the app strings it
marks. The build fails when that fingerprint no longer matches (the spec was edited,
or a marked string changed), or when a picture has no spec. A change to how a screen
looks is not caught this way: whoever changes a screen takes its pictures again.
`HELP_SKIP_SHOTS=1` draws again from screenshots already taken, and refuses when
`origin/main` has changed anything under `app/` since they were taken. `commit` may be a branch commit (a part's own test class on top of
main); `main` is the main it was based on. Beside each
screenshot UxTour saves what the screen showed as text (`<name>.nodes.json`),
and a spec finds where to draw by the app's own string, so one spec fits all
three languages:

```json
{
  "source": "export-choose",
  "display": "screen",
  "alt": {"en": "...", "hi": "...", "hi-Latn": "..."},
  "marks": [
    {"n": 2, "target": {"string": "export_quality_small"}, "box": true, "side": "left"}
  ]
}
```

`n` is the step's number, `box` rings the button too, and `side` asks for the
number left, right, above or below it. The number never covers another word or
button: when the side asked for would, it goes on the first side that covers
nothing (or inside a wide card's empty end). A picture of what happens next, with
nothing to tap, has no marks. `"crop": {"top": 0.5, "bottom": 1}` keeps part of
the screen, and `"crop": {"fit": "content"}` keeps just the part with words and
buttons (a box over an empty background); use `"display": "detail"` for those. The full format is at the top of
`scripts/help-annotate.py`. A target that is not on the screen fails the run.

- Use an emulator of your own: `ux-screens.sh` clears ClearMovie's data and
  changes the display settings of the device it is given, and both scripts refuse
  a real phone.
- The pictures use the test fixtures only. `help-shots.sh` refuses to run with
  `UX_MEDIA` set: never use personal photos or videos.
- `UX_ONLY=editor,export` takes only the states the pictures need. A state UxTour
  does not reach can come from a test class of its own under
  `app/src/androidTest/kotlin/com/itsluminous/clearmovie/ui/help/`, run with
  `UX_TESTS="help.MyShots#tour"`; save its pictures with `ScreenNodes` beside them,
  as UxTour's `shot()` does.
- Needs Python 3 with Pillow. The pictures are WebP, at most 540 pixels wide.
