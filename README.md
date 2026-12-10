# ClearMovie

[![Android CI](https://github.com/itsluminous/ClearMovie/actions/workflows/android.yml/badge.svg)](https://github.com/itsluminous/ClearMovie/actions/workflows/android.yml)
[![Latest release](https://img.shields.io/github/v/release/itsluminous/ClearMovie?sort=semver&include_prereleases)](https://github.com/itsluminous/ClearMovie/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/itsluminous/ClearMovie/total?logo=github&label=downloads&color=success)](https://github.com/itsluminous/ClearMovie/releases)
[![Min Android](https://img.shields.io/badge/Android-10%2B-3ddc84?logo=android&logoColor=white)](docs/building.md)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7f52ff?logo=kotlin&logoColor=white)](docs/building.md)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue)](LICENSE)
[![Stars](https://img.shields.io/github/stars/itsluminous/ClearMovie?style=flat&color=gold)](https://github.com/itsluminous/ClearMovie/stargazers)
[![Forks](https://img.shields.io/github/forks/itsluminous/ClearMovie?style=flat&color=blue)](https://github.com/itsluminous/ClearMovie/forks)

**ClearMovie** is a simple, private video maker for Android, built for people who
just want to turn the photos and videos from an event into a finished video. Pick a
preset (an intro, a green-screen frame overlay that runs across the whole video, and
an ending), add your photos and videos, drop in a few captions, and export. Encoding
uses your phone's hardware, and everything stays on your device unless you turn on
Gemini voices.

> **Status: early releases.** What the newest version does and what to know is in the
> notes of the [latest release](https://github.com/itsluminous/ClearMovie/releases/latest).
> The checklist below shows what is done on `main` and what is still to come.

<a href="https://github.com/itsluminous/ClearMovie/releases/latest">
  <img alt="Get it on GitHub" height="80"
       src="docs/badges/get-it-on-github.png" />
</a>
<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.itsluminous.ClearMovie%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fitsluminous%2FClearMovie%22%2C%22author%22%3A%22itsluminous%22%2C%22name%22%3A%22ClearMovie%22%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Afalse%2C%5C%22apkFilterRegEx%5C%22%3A%5C%22%5EClearMovie-%5B0-9.%5D%2B%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D">
  <img alt="Get it on Obtainium" height="80"
       src="docs/badges/get-it-on-obtainium.png" />
</a>
<!-- F-Droid badge goes here once the app is listed:
<a href="https://f-droid.org/packages/com.itsluminous.ClearMovie/">
  <img alt="Get it on F-Droid" height="80" src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" />
</a>
-->

Website: [itsluminous.github.io/ClearMovie](https://itsluminous.github.io/ClearMovie/)

### Download

[Download the latest release](https://github.com/itsluminous/ClearMovie/releases/latest)
and open the APK on your phone to install it. Each release is one file,
`ClearMovie-<version>.apk`, that works on every phone. (The first release alone had
one file per processor type.) ClearMovie needs Android 10 or newer.

Obtainium (the button above) installs ClearMovie and keeps it up to date. When
ClearMovie first came out, the button set the APK filter `arm64-v8a`, and no file in a
newer release matches it. If your ClearMovie entry in Obtainium has that filter, edit
the entry and clear it.

### Help

The [ClearMovie help](https://itsluminous.github.io/ClearMovie/help/) explains each part
of the app step by step, with pictures, in English, Hindi and Hinglish. In ClearMovie, the
question mark on Home opens the same pages, and so does Help in the editor's More options.

## Screenshots

ClearMovie from `main` on an Android 16 emulator, making a short video from three
clips with a preset called Spasht Dhaara and its caption.

| Pick a preset | Check the preset | Add photos and videos | Arrange the timeline |
| :---: | :---: | :---: | :---: |
| ![Home screen: the Spasht Dhaara preset with an Edit button, Start without a preset, New preset, and the video under My videos, all on cards of the same size](site/screenshots/home.webp) | ![What this preset adds: the intro and frame (the ending is further down), each with Play, Replace and Skip](site/screenshots/preset-review.webp) | ![The Android photo picker with three videos selected](site/screenshots/media-pick.webp) | ![The editor: back, title, undo and redo and More options at the top, the caption on the frame's blue strip, Play and Export under the preview, and about 10 seconds of the timeline, with a waveform on the music and the Ending on the voice row, each row with a + at its right end](site/screenshots/editor.webp) |

| Add a caption | Choose a transition | Choose a size | Share it |
| :---: | :---: | :---: | :---: |
| ![Caption editor, Font tab with English and Hindi letters, and handles on the caption's box](site/screenshots/caption.webp) | ![Transition picker with previews, Wipe Left chosen](site/screenshots/transitions.webp) | ![Save your video: Best, Good or Small](site/screenshots/export.webp) | ![Your video is ready, with Share and Play](site/screenshots/export-done.webp) |

| Make a preset | Set up the frame | Place the picture | Edit a preset |
| :---: | :---: | :---: | :---: |
| ![New preset, scrolled down: the video shape, Fill or fit, Keep a copy of the files, and Create](site/screenshots/preset-create.webp) | ![Set up this frame, Screen colour tab: the green screen tapped and removed, with Colour chosen](site/screenshots/frame-setup.webp) | ![Set up this frame, Picture area tab: a box with handles shows where photos and videos go](site/screenshots/frame-area.webp) | ![Edit preset, scrolled down: a preview of its caption and Fill or fit for new photos and videos](site/screenshots/preset-edit.webp) |

| Set its caption style | The caption, selected | Trim on the timeline | Lower for talk |
| :---: | :---: | :---: | :---: |
| ![Change caption style, Animation tab: None, Fade in, Zoom in, Pop, Bounce or Slide in, with Fade in chosen](site/screenshots/preset-caption-style.webp) | ![The caption selected in the editor, with handles on its box and Edit text, Animation, Earlier, Later, Other row and Delete below](site/screenshots/editor-caption.webp) | ![A video selected on the timeline with a handle at each end to trim it, a + before and after it, and Trim, Split, Add caption, Rotate and Fill or fit below, with more to the right](site/screenshots/item-handles.webp) | ![Lower for talk on the frame's sound: lower it under other sound, switched on, to 10%](site/screenshots/talk-level.webp) |

| Record voice | Choose a shape | More options | Settings |
| :---: | :---: | :---: | :---: |
| ![Add to a voice row: Music or sound, Record voice while the video plays, or Record from another app](site/screenshots/record-voice.webp) | ![What shape should your video be? Landscape, Portrait or Square](site/screenshots/shape-first.webp) | ![The editor's More options menu: Rename video, Video shape, Help, Settings and Delete video](site/screenshots/editor-menu.webp) | ![Settings, scrolled to Voice: Change voice on and Gemini voices off, then Storage with a row each for Hindi HD and Standard Hindi, both with Download](site/screenshots/settings.webp) |

<table>
  <tr><th>Dark theme</th><th>In Hindi</th><th colspan="2">Sideways too</th></tr>
  <tr>
    <td width="25%"><img src="site/screenshots/editor-dark.webp" alt="The editor in the dark theme"></td>
    <td width="25%"><img src="site/screenshots/editor-hindi.webp" alt="The editor in Hindi"></td>
    <td colspan="2" width="50%"><img src="site/screenshots/editor-landscape.webp" alt="The editor held sideways: preview on the left, timeline on the right"></td>
  </tr>
</table>

## Features

What ClearMovie on `main` does:

- **Presets** - one tap sets up the intro, the frame overlay (with its green window
  keyed out so your photos and videos show through) and the ending, which can be a
  video or a closing voice clip. A closing voice clip is one Ending item on the preset's
  voice row. It plays over the last photos and videos and stays at the end by itself. You
  can replace any part for a single video, or skip it.
- **Your own presets** - make a new preset from Home, and edit or delete any preset there.
  A new install starts with none: Home shows your presets, then Start without a preset and
  New preset, each on a card the same size as a video under My videos. An install that had
  the preset older versions came with keeps it like any other. A new
  preset can use your files where they are, or keep a copy of them. Each
  preset keeps a caption style (words, place, size, font, colour, outline, band and the
  animation it comes in with) that new captions start from, with a live preview, a
  Fill or fit choice for new photos and videos, a default animation for new photos, a
  default transition between new items, and a default language and voice for new voice
  recordings (with Change voice on), each of which can still be changed in the editor.
- **Set up the frame** - tap the frame's screen colour (like a green screen) to remove it, and
  drag the picture area to where your photos and videos should show. A frame item on the
  timeline has Colour and Area buttons to change them for one video, and the frame's own
  sound is part of the item, with no row of its own.
- **Video shapes** - landscape, portrait or square. A preset has its shape; without a preset,
  ClearMovie asks once, and More options > Video shape changes it later.
- **Share from your gallery** - select photos and videos in the gallery, tap Share, and
  choose ClearMovie. They open on the timeline in the order they were taken. Songs and
  recordings can be shared too, from Files, a music app or a chat: ClearMovie asks
  whether they go on the Music row or the Voice row. Then pick a preset, Start without a
  preset, or one of your videos. In a video you already made, the photos and videos go
  after its last photo or video, and a sound goes right after the last sound on its row.
  With no sound there yet, it starts with the first photo or video, after the intro.
- **A timeline that stays simple** - photos and videos on one row you reorder by dragging,
  plus as many text, music, voice, picture-in-picture and frame rows as you want. Each row has an
  icon, rows can be rearranged, and you choose which one shows on top. A new
  picture-in-picture row starts over every other picture, the frame included. Only
  captions that already show over all the pictures stay over it. The timeline opens at
  the start, with about 10 seconds across a phone held upright, so a 3-second photo shows as
  one whole picture. Pinch to zoom, or use the zoom buttons. Fit all shows the whole video,
  and Spread all, which then takes its place, goes back to the zoom the video opened with.
  When the upright line that marks the playhead is scrolled off the screen, a small
  arrow at that end of the times above the rows points to it. Tap the arrow to bring the
  line back. Each row, the frame row too, has a "+" at its right end to add to it. Every
  music, sound and voice item, and every frame with sound, shows a waveform of what it
  plays, with its trim, volume and fades, or a warning sign when its file can't be opened.
  A selected photo or video has a "+" before and after it to add something right there, and
  a selected item has a narrow handle at each end to trim it. The selected item has a cream outline
  with a soft glow all the way round, so it is easy to see. When an item is very thin, as at
  Fit all on a long video, its handles and outline go just outside it, so it stays in sight.
  With the video stopped, tap a photo, video, caption, frame or picture-in-picture item to
  see that moment in the preview. While the video plays, tap any item to carry on from there.
  The small bow tie between two items marks a transition. A tap on it selects the item under
  it, and the item's Transition button opens the transition.
- **Big, labelled buttons** - tap any item for a toolbar of icons with names under them
  (trim, split, rotate, fill or fit, speed, loop, photo duration, volume, text, transition,
  animation, replace, delete). It scrolls sideways when there are more. A video's toolbar
  starts with Trim, Split, Add caption, Rotate and Fill or fit, and a photo's with Duration,
  Fill or fit, Add caption and Rotate. Both then have Position. A frame's toolbar has its own
  buttons first (Show frame on the preset's frame, then Colour, Area and Position), then Trim,
  Split, Rotate, Speed, Loop, Replace, Duplicate, Earlier, Later and Delete. A frame with sound
  also has Volume, Fade and Lower for talk. Loop is a switch: on, the frame
  repeats to fill its time, and off, it plays once. Duplicate puts a copy right after the
  frame, and is greyed out when the frame already runs to the end of the video.
- **Replace** - on music, a sound, a picture-in-picture photo or video, or a frame, Replace
  picks another file and keeps the item's start, row and most of its settings, such as its
  volume, fades or fill or fit. A frame keeps its colour, picture area, turn and Loop, and
  asks for its colour again. A sound, a video or a frame keeps its trim too when the new file
  is long enough, and the item never runs past its old end. Photos and videos on the photos and
  videos row have their own Replace. Music or a sound whose file can't be opened shows a
  warning sign, and any of these items whose file can't be opened has Replace and Delete
  first in its buttons.
- **Split and rotate** - Split cuts a video (on the photos and videos row or in picture in
  picture), music, a sound, a voice item or a frame in two, and the two parts play what the
  one did. Rotate turns a photo, a video or a frame a quarter turn clockwise with each tap,
  picture-in-picture ones too. A frame turned on its side shows whole at its new shape, and
  its picture area turns with it.
- **Fill or fit** - on every photo and video, picture-in-picture ones too:
  fill the frame, fit over a blurred copy of itself, or fit with black bars. A video's
  blurred copy moves with it, in the preview and in the saved video. A preset can set which
  one new photos and videos start with.
- **Picture in picture where you want it** - with the video stopped or playing, put a finger
  on a small photo or video in the preview and slide it anywhere inside the picture, or pinch
  it with two fingers to make it bigger or smaller. Near the middle or a corner it settles
  there. Each slide or pinch is one Undo. Position at the bottom still has the four corners
  and a size slider, and shows what your fingers did. Shape, next to Position, makes it a
  landscape or a portrait rectangle (whatever the video's shape), a circle or a soft cloud.
  The photo or video fills the shape, from its middle, and the thin white border follows
  the edge, in the preview and in the saved video.
- **Two videos side by side** - Add row has a Two pictures row. While a photo or video on it
  plays, it and the main photos and videos share the picture: side by side on a landscape or
  square video, one above the other on an upright one, each cropped to fill its part. Drag the
  line between the two to give one more room, from 20% to 80% of the picture. Two pictures, in
  the bar of either one, chooses Side by side or Top and bottom, swaps their places and sets the
  room with a slider. To swap them by hand, hold either one still for a moment, then slide it to
  the other side: once your finger is past the line between them, they change places, with a
  light buzz. When the second one ends, the main photos and videos fill the picture again. Both
  keep their own sound.
- **Frames, photos and videos where you want them** - the same slide and pinch work on the
  rest of the picture. On a photo or video, two fingers zoom it inside the frame's window and
  one finger shows another part of it. One that fills the window never moves so far that its
  edge shows. On a frame's border, or anywhere once the frame is selected, two fingers make the
  frame smaller and one finger moves it, with its window and the photos in it. A tap selects
  the item on top. A slide or pinch moves the selected item when your fingers are on it, and
  otherwise the item on top. While a Two pictures item plays, the main photo or video zooms and
  moves in its own part of the picture. Position at
  the bottom does the same with a size or zoom slider, Left, Middle and Right, Top, Middle and
  Bottom, and Back to normal.
- **Captions** - start from the preset's position, font and size, then change any of
  them. Drag a caption's box to move it, or a handle on its edge to make it wider or
  narrower; the words wrap again at their size. Pinch the words with two fingers to make
  them and their box bigger or smaller together. Hindi (Devanagari) and English fonts are
  included.
- **Transitions and animations** - crossfades, fades, wipes, slides and zooms between
  items, and gentle zooms or fade-ins on single items, each with a live preview. An item
  can also swivel in, swinging like a door on its left edge, or come in like the TV news:
  Fast slide, Punch in, Reveal, Flip in and Flash. Turn on Repeat above the start
  animations and it comes in, waits 3 seconds (or 1 to 5, as you choose), goes back the
  same way, waits, and comes in again while the item shows. It is back in place before
  the item's end animation or the change to the next item. An item too short for that
  comes in once, and the panel says how long it needs to be.
- **Background music and ducking** - the frame's own music plays under the whole video,
  in step with the frame through trim, split, speed and Loop. Show frame hides only the
  frame's picture, and its music plays on. Sound is lowered automatically, one layer under
  another: a frame's sound under your music, music under your videos' own sound, and all of
  them under a recorded voice;
  everything is lowered for the closing voice. Lower for talk on a row sets how low it
  goes, or turns it off. A frame you add with its own sound plays it too. Every frame with
  sound has Volume and Lower for talk. A video made with an earlier version opens with the
  frame's music row moved into the frame, with its volume and fades, when the two played in
  step. If you changed that row by itself, it stays a row of its own, so the video sounds as
  it did.
- **Record voice** - add a voice row, tap its "+" and choose Record voice to speak while the
  video plays, lined up with the picture. Pause voice turns the microphone off while the
  video plays on, and Resume voice starts a new voice item. Pause both stops the microphone
  and the video, and Resume carries the same item on.
- **Record from another app** - on a voice row's "+", Record from another app records the
  sound another app plays, such as a video, music or a page read aloud in the browser. Android
  asks to share the screen each time, and ClearMovie keeps only the sound. A small Record button
  floats over the other app. Drag it anywhere on the screen and it stays there, next time too.
  When notifications are allowed, the notification has Record, Stop and End as well. Each
  clip goes on a voice row at the playhead, one after another, and coming back to ClearMovie
  or turning the screen off ends the session. While the Record button shows, the screen does
  not turn off by itself, and if nothing is recorded for 5 minutes, the session ends by itself.
  Android lets no app record the Gemini app's own speech, calls or some apps' sound, and
  ClearMovie says so when a clip hears nothing.
- **Change voice, only if you want it** - Settings > Voice > Change voice. Off, every
  recording keeps your own voice, and no voice list shows. A new install
  starts with it off. An install that already had the voice pack starts with it on.
- **Voice in the video** - with Change voice on, say a voice item in a British, Indian or
  American voice, male or female, like a TV anchor: speak the words, or type them. Record
  voice first opens a sheet with Language, then Voice in the video, then Continue, and the
  video remembers the pick for its next recording. Type the words asks for the language and
  voice above the words. Spoken words are found on the
  phone and shown to check first. Hindi words are said in the Indian voices, and numbers,
  dates and times among them are said in Hindi words. While ClearMovie finds the words or
  makes the voice, it shows what it is doing, with a progress bar and Stop. No change keeps
  your own recording.
- **The phone's own voices** - the voice list also has the phone's offline voices for Hindi
  and for Indian, British and American English, under On this phone, such as "Phone voice,
  Hindi". ClearMovie gives the words to a speech engine that came with the phone, and lists
  only the voices that the engine says need no internet. Typed words in a phone voice need
  nothing from the voice pack.
- **The voice pack** - the pack's own voices, and finding the words
  in a recording, need the free voice pack (about 150 MB). When a voice first needs it, ClearMovie offers to download it from this
  repository's [voice-packs](voice-packs/v1/) folder. Tap Download, then Hide to keep
  editing while it works. ClearMovie tells you first when you are on mobile data, and
  shows a progress bar. If the connection drops, trying again carries on from where it
  stopped. You can also download the files in a browser and add them. Files that an
  earlier version downloaded for voices ClearMovie no longer has are removed by themselves.
- **Hindi HD** - more accurate Hindi speech recognition, from
  the [hindi-hd-v1](voice-packs/hindi-hd-v1/) folder. On a phone with 4 GB of memory or
  more, the first time Hindi words are needed (when you record or type in Hindi with Change
  voice on), ClearMovie asks whether to download Hindi HD or the smaller standard Hindi, and suggests
  Hindi HD when there is room for it. To change the choice later, Settings > Storage has a
  row for each, with Download while Change voice is on, and Remove where removing it still
  leaves one Hindi on the phone. Download there asks first, and says when you are on
  mobile data. A phone with 8 GB of memory or more gets the most accurate model (about 1.6 GB to download), and one with
  4 GB or more a lighter one (about 350 MB). A phone with less keeps the standard Hindi
  recognition.
- **Gemini voices** - for more natural voices, turn on Change voice and then Gemini voices
  in Settings, and add your own free Gemini API key from Google AI Studio. Four voices, two male and two female,
  say English and Hindi. Google makes them over the internet, so ClearMovie first tells you
  what is sent and asks you to agree. The key stays encrypted on the phone, and Settings
  shows only its last four characters. Settings turns Gemini voices off, and removes the
  key, at any time. ClearMovie sends the words of a voice item in as few requests as it can.
  When the key's per-minute limit is reached or Google is busy, ClearMovie counts down to its
  next try, up to four times and at most five minutes for one voice item, and Stop ends the
  wait. If Google refuses the key or stays busy, if the day's
  limit or the prepaid credit is used up, or if there is no connection, ClearMovie says so
  and offers Try again. For the day's limit, it also says when the limit resets.
- **Help in the app** - the question mark on Home and Help in the editor's More options open
  the help, with its pictures, inside ClearMovie and in the app's language. Help in the
  editor opens the chapter on arranging photos and videos. Without the internet, ClearMovie
  says it can't open the help and offers Try again.
- **Light and dark, with your colours** - follows your phone's dark mode, takes its
  colours from your wallpaper on Android 12+, and has a themed icon.
- **Portrait and landscape** - in the editor, landscape puts the preview on the left and the
  timeline on the right. The home and preset screens use the extra width too. A wide window
  on a tablet, foldable or in split-screen gets the same layout.
- **The screen stays on** - while ClearMovie is open, on any of its screens, the screen does
  not turn off by itself. In the background, the phone's own screen timeout applies.
- **Autosave** - work is saved as you go and recovered after a crash. After a crash
  ClearMovie starts at Home, and Settings > About offers to share what went wrong;
  nothing is sent unless you share it. Your videos are
  listed under "My videos"; tap a video's title in the editor to give it a name.
  More options > Delete video removes it from "My videos" after asking; videos you
  already saved to the gallery stay there.
- **Hardware-accelerated export** - tap Export in the play bar under the preview, then choose Best
  (1080p), Good (720p) or Small (480p). The video is saved to your gallery, ready to play
  or share.

## Feature checklist

What has shipped, and what is still to come:

**Making a video**
- [x] Preset picker, with "Start without a preset", on cards the size of a video card
- [x] One-time preset setup (choose the intro, frame and ending files on your phone) with a friendly repair screen if a file goes missing
- [x] Preset review: replace or skip the intro, frame or ending for this video
- [x] A spoken ending plays over the last photos and videos, and stays at the end
- [x] Make your own presets, edit and delete any preset, each with its own caption style, fill or fit, default animation, default transition and default language and voice
- [x] Set up a frame: tap its screen colour to remove it and place the picture area
- [x] Video shapes: landscape, portrait or square, per preset or asked once without one
- [x] Presets can use your files where they are, or keep a copy
- [x] Add photos and videos with the system photo picker
- [x] Share photos and videos from the gallery straight into a new video
- [x] Share songs and recordings too, onto the Music or Voice row, and add a share to a video you already made

**Editing**
- [x] Drag-to-reorder main row, with Move left and Move right buttons as well
- [x] Several rows of each kind (text, music, picture in picture, frame), with type icons, rearranging, and "Show on top" / "Send backward"
- [x] A new picture-in-picture row starts over every other picture and the frame, and under captions that show over all of them
- [x] "+" at the end of each row, and before and after a selected photo or video, to insert photos, videos, text cards or music
- [x] Timeline that opens with about 10 seconds across a phone held upright, with pinch to zoom, zoom buttons, Fit all, and Spread all back to that opening zoom
- [x] Tap an item on the timeline to go to that moment
- [x] An arrow on the times shows which side the playhead is on when it is scrolled off the screen, and a tap on it scrolls back to the playhead
- [x] Transitions between items and animations on items
- [x] Swivel and TV news animations, and Repeat for a start animation
- [x] Trim, split (videos, music, sounds, voice items and frames), join, speed (0.25x-4x), loop
- [x] Rotate on every photo, video and frame, picture in picture too
- [x] A frame has a video's controls: trim, split, rotate, volume, speed, loop, replace, duplicate, earlier, later and delete, with its own sound in the frame item
- [x] Photo duration
- [x] Fill or fit on every photo and video (picture in picture too): fill the frame window (default), fit with a blurred background, or fit with black bars
- [x] Picture in picture placed by touch: slide it on the preview, pinch it to resize, or use Position's corners and size
- [x] Two photos or videos side by side, or one above the other, with a line you drag to share the space, and either one held and slid across to swap them
- [x] Picture in picture as a landscape or portrait rectangle, a circle or a cloud, with its border following the shape
- [x] Captions, frames, photos and videos placed by touch too: slide and pinch them on the preview, or use Position
- [x] Audio overlay with volume, fade and automatic ducking
- [x] Lower for talk: choose how low music, a frame's sound or your videos' sound goes under the layers above it
- [x] Trim handles at both ends of a selected item, just outside it when it is very thin
- [x] A cream outline with a soft glow all round the selected item
- [x] Replace on music, sounds, picture-in-picture photos and videos, and frames, keeping most of their settings
- [x] Record voice: speak over the video as it plays, lined up with the picture, with Pause voice and Pause both
- [x] Record from another app: a video's, music's or the browser's sound, with a floating Record button you can move and Record, Stop and End in the notification
- [x] A waveform on every music, sound and voice item and every frame with sound, or a warning sign when its file can't be opened
- [x] Change voice in Settings: off keeps your own voice and hides the voice list
- [x] Voice in the video: say a voice item in another voice, spoken or typed, in English or Hindi
- [x] The phone's own offline voices
- [x] A progress bar, with Stop, while words are found or a voice is made
- [x] Download the voice pack in the app, or add files downloaded in a browser
- [x] Hindi HD (better Hindi speech recognition) or standard Hindi: chosen on a phone with 4 GB of memory or more, and changed in Settings > Storage
- [x] Gemini voices with your own key: off until you agree to a notice, with the key kept encrypted and removable
- [x] Captions with preset defaults, drag-to-place, drag-to-resize, fonts, size, colours, outline and background
- [x] Undo and redo for every change
- [x] Preview that shrinks, or floats as a small window, when all rows need room

**Saving and export**
- [x] Autosave and crash recovery
- [x] After a crash, start at Home, with crash details to share from Settings if you want
- [x] Named projects in "My videos": tap the title in the editor, or More options > Rename video
- [x] Delete a video from More options; what you saved to the gallery stays
- [x] Export at Best, Good or Small size with hardware encoding; keeps running if you rotate or leave the app
- [x] Saved to Movies/ClearMovie, then Play and Share buttons

**Everywhere**
- [ ] Portrait and landscape on every screen; tablets and foldables
- [x] Light and dark themes, wallpaper colours (Android 12+), themed icon
- [x] English, Hindi and Hinglish, with an in-app language picker
- [x] Help with pictures in English, Hindi and Hinglish, opened from Home's question mark or the editor's More options
- [x] The screen stays on while ClearMovie is open, and while the floating Record button shows

## Privacy Principles

- **The internet only for the voice pack, Gemini voices and the help.** ClearMovie uses the
  internet for three things, and only when you ask. It downloads the optional voice pack
  (and Hindi HD, if you want it) from this repository on
  GitHub, after you tap Download.
  Each file is checked against a SHA-256 fingerprint built into the app before it is used.
  If you turn on Gemini voices in Settings, ClearMovie sends the words of each Gemini voice
  item to Google's Gemini API, with your own key and the voice and language chosen, to make
  that voice. Before you turn them on, ClearMovie tells you what that means and asks you to agree: on Google's free tier,
  people at Google may read the words, and Google may use them to improve its products.
  Google's terms also say you must be 18 or older. Your key is kept encrypted on the phone
  and never goes into a backup, and Settings removes it at any time. When you tap the
  question mark on Home, or Help in the editor's More options, ClearMovie opens the help's
  pages from this repository's website on GitHub Pages (itsluminous.github.io). The address
  it opens names only the page and the app's language, and says that the app opened it.
  The help screen loads nothing from any other site, and a link to another site opens in
  your browser. A language you pick in the help is kept on the phone. Like any website,
  GitHub and Google see your phone's internet address, model and Android version when they
  answer. Nothing else is ever uploaded. ClearMovie has no servers, no accounts, no
  telemetry, no analytics and no ads. CI fails any build in which other code uses the
  network, or that trusts any site but those three.
- **Your media stays put.** Photos and videos are read from your gallery where they are.
  The only files copied into the app are preset files you chose to keep a copy of, and
  photos, videos, music and sounds that can't be shared with the app permanently.
- **The microphone only when you record.** It is asked for the first time you tap
  Record voice or Record from another app. Record voice uses it only while the recording
  panel shows. Record from another app never turns it on, but Android asks for it before any
  app records another app's sound. Recordings stay inside the app and never leave the phone.
  A voice from the voice pack is made on the phone, by the pack's engine running inside
  ClearMovie, and its words and sound never leave the phone. A phone voice is made by a
  speech engine that came with the phone, which is another app: ClearMovie gives it the
  words, and offers only the voices that the engine says need no internet. What that app does with the words is up to it. A Gemini voice sends its words, never your recording, to Google.
- **Other apps' sound only when you ask.** Record from another app records only in a session
  you start, from your Record until your Stop or the end of the session, and only the sound,
  never the picture. While it records, it hears every app that plays sound and allows it, not
  only the one on the screen. Android shows that the screen is shared for as long as the
  session lasts. While the small Record button shows, the phone does not turn its screen off or
  lock by itself until nothing has been recorded for 5 minutes, and then the session ends. So
  end the session when you are done. The clips stay inside the app and never leave the phone.
  For this, ClearMovie has two more permissions. One keeps the session running, with its
  notification, while ClearMovie is in the background. The other, Display over other apps,
  shows the small Record button. While ClearMovie's notifications are on, you can skip it and
  use the notification instead.
- **No proprietary dependencies.** It is built on AndroidX and Jetpack Media3, with no Firebase or Play Services.
  Gemini voices use Google's web API directly, with no Google library in the app.
  The voice pack uses open-source engines: Vosk finds spoken words, and Kokoro (run by
  sherpa-onnx) makes the other voices. Voices that earlier versions made with the Piper
  Hindi voices are for non-commercial use only (CC BY-NC-SA 4.0).
- **No watermarks.**

## Building

Requirements, build and test commands, and how to run tests on an emulator are in
[docs/building.md](docs/building.md). How the code is laid out is in
[docs/architecture.md](docs/architecture.md), and release signing in
[docs/release-signing.md](docs/release-signing.md).

## Fonts

Captions use four bundled font pairs, so English, Hindi and Hinglish look of a
piece and Hindi conjuncts and matras are drawn properly in the preview and in
the video. All are from the [Noto project](https://notofonts.github.io/) and
licensed under the [SIL Open Font License 1.1](https://openfontlicense.org/);
the licence texts ship in the app (`app/src/main/assets/licenses/`).

| In the app | Latin | Devanagari |
| --- | --- | --- |
| Plain | Noto Sans Regular | Noto Sans Devanagari Regular |
| Bold | Noto Sans Bold | Noto Sans Devanagari Bold |
| Classic | Noto Serif Regular | Noto Serif Devanagari Regular |
| Classic bold | Noto Serif Bold | Noto Serif Devanagari Bold |

The files are the unhinted static TTFs from the notofonts releases
[NotoSans-v2.015 and NotoSerif-v2.015](https://github.com/notofonts/latin-greek-cyrillic/releases),
[NotoSansDevanagari-v2.007](https://github.com/notofonts/devanagari/releases/tag/NotoSansDevanagari-v2.007) and
[NotoSerifDevanagari-v2.006](https://github.com/notofonts/devanagari/releases/tag/NotoSerifDevanagari-v2.006),
renamed to Android resource names in `app/src/main/res/font/`.
Copyright 2022 The Noto Project Authors.

## Translations

ClearMovie launches in three languages. Untranslated strings fall back to English.

| Language | Code | Status |
| --- | --- | --- |
| English | `values` (default) | complete |
| Hindi (हिन्दी) | `hi` | complete |
| Hinglish | `b+hi+Latn` | complete |

How to add or improve a translation is in [docs/translating.md](docs/translating.md).

## License

[Apache License 2.0](LICENSE)
