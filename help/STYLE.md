# Writing the ClearMovie help

ClearMovie is for people who are new to phones. Write each section so that
someone who has never used an editing app can follow it on their own, one tap at
a time, without help from anyone. [README.md](README.md) says how the files fit
together; this page says how to write them.

## A section

A section is one task, named the way the reader would ask for it: "Save your
video and send it on WhatsApp", "Record your voice", "Change the voice". Never
name a section after a screen or a feature ("The export sheet").

1. **Title**: the task, as a short instruction.
2. **Summary**: one or two sentences on what the task does for the reader.
3. **Steps**: a numbered list. Start where the reader already is (Home, or the
   editor with a video open) and say so in the first step if it is not obvious.
4. **Subsections** (`"type": "sub"`) for a second task that follows on, such as
   sending the video once it is saved. Each has its own numbered steps.
5. **Notes** (`"type": "note"`) for what is good to know but is not a step.

Keep a section to about 10 steps. If it needs more, split it into subsections.

## A step

- **One action per step.** "Tap Export." Then the next step: "Tap Small."
- **Button names exactly as the app shows them, in quotes.** Never type a button
  name: write `[[editor_export]]` and the build puts in the app's own text in the
  language of the step, quoted and highlighted, as “Export”, “एक्सपोर्ट” or
  “Export”. Find the name in `app/src/main/res/values/strings.xml`. For text the
  app does not own (WhatsApp, Android's own screens) write it in quotes inside the
  brackets: `[["WhatsApp"]]`, `[["Allow"]]`, in the words that app shows.
- **Say where the button is**: at the bottom, at the top right, below the big
  picture, in the list. Use the same words each time (the table below).
- **Icons**: when a button is only a picture, name it and show it:
  "the three dots [[icon:more]] at the top right". The icons are `more`,
  `settings`, `help`, `add`, `play`, `back`, `share`, `export`, `send`, `undo`,
  `delete`, `mic` (`scripts/build-help.py` has the list).
- **Say what happens next** in `"result"` when the screen changes, so the reader
  knows the tap worked: "A box opens from the bottom: Save your video." It shows
  as "What happens:", "क्या होगा:" or "Kya hoga:".
- **Say every wait**, and about how long: `"wait": true` on the step, and the time
  in the words ("A short video takes a few minutes"). Say whether the reader can
  leave the app meanwhile.
- **No jargon.** Not "timeline", "export", "render", "clip" or "track" in the
  words around the button names: say "the row of photos and videos", "save",
  "photo or video". The app's own button names are fine, because the reader sees
  them.
- **No "simply", "just" or "easy".** If it were easy for the reader they would not
  be reading the help.
- Talk to the reader politely: "Tap", "दबाइए", "dabaiye".

## The three languages

Write all three for every text; the build refuses a text without them. They say
the same thing, step for step, but each reads as if it were written in that
language, never word for word.

| | English | Hindi | Hinglish |
| --- | --- | --- | --- |
| Script | Latin | Devanagari | Latin only (the build checks) |
| Tap | Tap | दबाइए | dabaiye |
| Choose | Choose | चुनिए | chuniye |
| Wait | Wait | इंतज़ार कीजिए | intezaar kariye |
| Open | Open | खोलिए | kholiye |
| Type | Type | लिखिए | likhiye |
| Slide | Slide | खिसकाइए | khiskaiye |
| At the bottom | at the bottom | नीचे | neeche |
| At the top right | at the top right | ऊपर दाईं तरफ़ | upar right side me |
| On the left | on the left | बाईं तरफ़ | left side me |
| The box that opens | the box | डिब्बा | dabba |

- **Hindi**: everyday Hindi in Devanagari, polite *आप* with *-इए / कीजिए*
  ("दबाइए", "इंतज़ार कीजिए"). English words people use as they are (WhatsApp,
  वीडियो, फ़ोटो) stay, in Devanagari where the app writes them so.
- **Hinglish**: Hindi in Latin letters, the way people write it in chats, with the
  polite *kariye / dabaiye* forms, like this:
  "Neeche [[export_save]] dabaiye." English nouns for things on the phone (video,
  photo, button, list, app, settings), Hindi for the rest. Spellings: hai, nahi,
  me (not mein), aap, kariye, dabaiye, chuniye, toh, ke liye, neeche, upar.
- **English**: plain British spelling, as the app uses (colour, favourite).

## Ids and links

- Every section and subsection has an id: lower-case English words joined by
  hyphens (`save-video`, `share-on-whatsapp`). It is the same in every language
  and is the part's public address, so choose it once and never rename it.
- A section's id is its file name (`sections/save-video.json`) and is listed in
  `chapters.json`. Ids are unique across the whole help.

## Pictures

- One picture for each step where the screen changes or the button is hard to
  find. Not every step needs one.
- Mark the button with a numbered circle whose number is the step's number, and
  a ring around the button (`"box": true`). At most three marks in one picture.
  Number only what the reader taps; a picture of what appears next has no marks.
  A number never covers another word, button or icon: `help-annotate.py` refuses
  the picture when it finds no clean spot, and names the spots it tried. Then
  choose a side for that language (`"side": {"all": "left", "hi-Latn": "above"}`),
  or ring the button with no number (`"side": {"hi-Latn": "none"}`, or leave out
  `n`), and let the step's words name it.
- Put a picture under the step whose action or result it shows.
- Every picture has `alt` text in all three languages: what the screen shows and
  what is marked.
- Phone screens show whole (`"display": "screen"`). A part of a screen, cropped,
  shows wider (`"display": "detail"`): use it when the button is small in a full
  screen.
- Light theme, a phone held upright, the app's own colours, normal text size
  (`scripts/help-shots.sh` sets them). Test fixtures only, never personal media.
- Always from the latest code: rebase onto a freshly fetched `origin/main`, then
  run `scripts/help-shots.sh`, which builds the app from that checkout. Never use
  a published release APK, which lacks what was added since. The spec's
  `takenFrom` records the commit; never edit it by hand.

## Template

Copy this into `sections/<id>.json`, list the id in `chapters.json`, and run
`python3 scripts/build-help.py --check`.

```json
{
  "id": "my-task",
  "title": {"en": "Do the task", "hi": "काम कीजिए", "hi-Latn": "Kaam kariye"},
  "summary": {"en": "What it does for you.", "hi": "...", "hi-Latn": "..."},
  "keywords": {"en": "other words people search for", "hi": "...", "hi-Latn": "..."},
  "blocks": [
    {
      "type": "steps",
      "steps": [
        {
          "text": {"en": "At the bottom, tap [[editor_export]].", "hi": "नीचे [[editor_export]] दबाइए।", "hi-Latn": "Neeche [[editor_export]] dabaiye."},
          "result": {"en": "A box opens.", "hi": "एक डिब्बा खुलेगा।", "hi-Latn": "Ek dabba khulega."},
          "image": "my-task-first"
        },
        {
          "wait": true,
          "text": {"en": "Wait about a minute.", "hi": "करीब एक मिनट इंतज़ार कीजिए।", "hi-Latn": "Kareeb ek minute intezaar kariye."}
        }
      ]
    },
    {"type": "sub", "id": "my-task-next", "title": {"en": "Then do this", "hi": "...", "hi-Latn": "..."}},
    {"type": "note", "text": {"en": "Good to know.", "hi": "...", "hi-Latn": "..."}}
  ]
}
```

`keywords` are only searched, never shown: add the words a reader might type
that the steps do not use (for Hindi and Hinglish the English title is searched
too). [sections/save-video.json](sections/save-video.json) is a finished section
to copy from.
