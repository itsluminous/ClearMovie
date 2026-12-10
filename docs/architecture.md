# ClearMovie architecture

This page describes the code that exists today. It grows as features land.

## Modules and packages

One Gradle module, `:app`, as in ClearSMS. Layers are packages under
`com.itsluminous.clearmovie`, and `PackageLayeringConventionTest` enforces
their imports.

| Package | Owns | May not import |
| --- | --- | --- |
| `domain.model` | The project and preset model (below), `ThemeMode`, `AppSettings`: pure Kotlin | `android.*`, `androidx.*`, or any other app layer |
| `render.plan` | `RenderPlanBuilder` and the `RenderPlan` it makes, and the preview's `PreviewSchedule`: pure Kotlin | `android.*`, `androidx.*`, Media3, or any other app layer but `domain` |
| `domain.voice` | The voice choice's rules (cm-voice-choice): `Phrases` and `PhraseFit` (a recording's words as timed phrases, and fitting each voiced phrase before the next), `Phonemizer` (English through the pack's dictionary, unknown words by rule, numbers as words; Hindi through `HindiPhonemes`), `VoicePackManifest`; `PhoneVoices` (which of the phone's own voices are offered, cm-voice-phone-tts): pure Kotlin | `android.*`, `androidx.*`, or any other app layer |
| `domain.record` | `RecordingSync`: lining a voice recording up with the picture: pure Kotlin | `android.*`, `androidx.*`, or any other app layer |
| `domain.export` | The export's rules: the three sizes (`ExportQuality`), the free-space rule, the gallery file name, the time left: pure Kotlin | `android.*`, `androidx.*`, or any other app layer |
| `render.media3` | The Media3 mapping: `CompositionFactory`, the GL effects, the gain processor, `RenderExporter`, `VideoExport` (hardware first, then software) | |
| `render.preview` | The layered editor preview (`LayeredPreviewEngine`, `StillLoader`) | |
| `data.settings` | `SettingsRepository` and its DataStore implementation | `ui` |
| `data.db` | The Room database `ClearMovieDatabase` (projects, session, preset bindings and definitions, persisted link grants) | `ui` |
| `data.project` | `ProjectRepository` (autosave, named save, recovery), `AutosaveGuard`, `NewVideos` (new drafts), `ShareDrafts` (a share's pending draft), `ProjectMedia` (a project's files) | `ui` |
| `data.preset` | `PresetStore`, the key-colour check, `LoudnessMeter`, `MediaProbe` | `ui` |
| `data.media` | `MediaAccess`, `MediaResolver`, `MediaCopier`, `CopyBudget`, `MediaPermissions`, persisted grants, `newMainItems` (picked items to clips); for shares `ShareLinks`, `ShareTypes`, `CaptureOrder` and `CaptureDates`, `PendingShare` | `ui` |
| `data.voice` | `VoicePackStore` (the voice pack on the phone, and taking in downloaded files), `VoiceEngine` (Vosk and Kokoro from the pack), `VoiceTools` / `PackVoiceTools` (a recording's words, and words to a new voice file); `VoiceSource` and `VoiceSources` (where voices come from), `SpokenVoices` (the phrase fitting and file every source shares), `PhoneVoiceSource`, `PhoneTts` / `AndroidPhoneTts` and `Wav` (the phone's own voices, cm-voice-phone-tts); `GeminiVoiceSource`, `GeminiSpeech` (the Gemini API client), `GeminiKeyStore` and `KeystoreCipher` (Google Gemini's voices with the user's own key, cm-voice-gemini); the pack download (cm-voice-pack-download): `PackDownloader`, `PackDownloadJob`, `PackDownloads`. `PackDownloader` and `GeminiSpeech` are the only code here that uses the network (the help's `HelpBrowser`, in `ui.help`, is the third) | `ui` |
| `data.record` | `VoiceRecorder` (microphone to AAC in M4A), `MicSource` and `AudioRecordMic`, `VoiceRecordings` (the files, and removing unused ones); for Record from another app (cm-record-other-app) `PlaybackCaptureMic` (another app's sound through Android's audio playback capture) and `OtherAppRecorder` (one session's Record and Stop clips) | `ui` |
| `data.files` | `AppFiles` (where files live), `SafeFileName`, `StorageUsage` | `ui` |
| `data.export` | `ExportStore`: the export's hidden-then-shown entry in `Movies/ClearMovie` | `ui` |
| `work` | `ExportWorker` (the foreground worker), `ExportPipeline` (what one export does), its notifications and Stop receiver; `VoicePackDownloadWorker` and `WorkPackDownloads` (the voice pack download), its notifications and Cancel receiver | |
| `capture` | Record from another app's session (cm-record-other-app): `OtherAppCaptureService` (the mediaProjection foreground service that holds the user's screen-share consent, reads no picture and ends on End, the return to ClearMovie, the screen turning off or Android ending the share), `FloatingRecordButton` (the movable Record / Stop bar over other apps) and `OtherAppNotifications` | |
| `di` | Hilt modules (the settings DataStore, the database, the storage classes, the app scope) | |
| `ui.theme` | `ClearMovieTheme`, the branded fallback colour schemes, `MediaColors` | |
| `ui.navigation` | `ClearMovieApp` (the navigation graph), `NewVideoFlow` (which screen follows which), `Routes` | |
| `ui.layout` | `WindowClass`: Material window size classes from the space the screen has | |
| `ui.home`, `ui.preset`, `ui.pick`, `ui.share`, `ui.editor`, `ui.export`, `ui.settings` | The screens and their view models; `AppLanguage` (the in-app language picker) | |
| `ui.editor.timeline` | The editor timeline (`TimelineView`) and the pure pieces it runs on: `TimelineZoom`, `TimelineGeometry`, `TimelineGestureArbiter`, `PreviewLayoutReducer`, `ClipActions`, `TrimMath`, `ThumbPlan`, `TapSeek` | |
| `ui.help` | The in-app help (cm-tut-in-app-help): `HelpPages` (the help's address on GitHub Pages and which addresses belong to it, pure Kotlin), `HelpBrowser` (its web view, the only `ui` code that uses the network), `HelpRoute` / `HelpScreen` | |
| `ui.media`, `ui.components` | The photo-access explainer, the copy dialogs and `MediaIntake`; progress and play-a-file dialogs | |

`ClearMovieApplication` (`@HiltAndroidApp`), `MainActivity` and the share entry `ShareActivity` sit at the root.

## Start-up

`MainActivity` is the only activity with a screen (`AppCompatActivity`, `singleTask`, so there is only ever one, in ClearMovie's own task). It
installs the `core-splashscreen` splash (`Theme.ClearMovie.Starting`) and keeps
it on screen until `MainViewModel` has read the settings, so the content never
appears in the wrong theme first. It then draws edge to edge, with system
bar icons that follow the app's theme rather than only the phone's.

## Theme

The Theme override is applied app-wide through
`AppCompatDelegate.setDefaultNightMode` (in `ClearMovieApplication` at start
and on every change), so the window, `values-night` resources and dialogs
follow it too; only the Android 12+ cold-start splash, drawn before the app
runs, follows the phone's own setting.

`ClearMovieTheme(themeMode, dynamicColor)` uses Material You colours from the
wallpaper on Android 12+ when "Colours from wallpaper" is on, and the amber
fallback schemes otherwise (always on Android 10 and 11). `ThemeMode` is
System, Light or Dark. Both settings live in DataStore Preferences
(`settings.preferences_pb`). `MediaColors` holds fixed colours for media
surfaces that do not follow the palette; `MediaColorsContrastTest` checks
4.5:1 contrast for them and for the fallback schemes.

The launcher icon is an adaptive icon (`mipmap-anydpi/ic_launcher.xml`) with
background, foreground and monochrome layers, so Android 13+ themed icons work.

## Languages

Strings live in `values/` (English), `values-hi/` (Hindi) and
`values-b+hi+Latn/` (Hinglish); see [translating.md](translating.md).
`generateLocaleConfig` builds the system's per-app language list from those
folders. The in-app picker (`AppLanguage`) calls
`AppCompatDelegate.setApplicationLocales`: on Android 13+ the system's
LocaleManager stores the choice, and on Android 10-12 AppCompat stores it
(`AppLocalesMetadataHolderService` with `autoStoreLocales`). The picker's list
comes from `supported_language_tags`, each language named in its own script.

Lint makes `HardcodedText`, `MissingTranslation` and `ExtraTranslation` errors
(`app/lint.xml`). `UserVisibleLabelConventionTest` rejects literal text in
Compose code, and `StringKeyParityTest` checks that the three languages have
the same keys and placeholders, with no Devanagari in Hinglish.

## Project model

`domain.model` holds the video being edited as immutable data, with no
Android types, so all of it is tested on the JVM.

- **Rows.** A `Project` has a list of `Track`s in **screen order** and a
  separate `stacking` list, the **drawing order** of the picture rows (bottom
  first). Moving a row on screen never changes the video; Show on top, Bring
  forward, Send backward and Show at bottom change only `stacking`. Row types
  are MAIN (exactly one: the photos and videos that set the video's length,
  with the intro first and a video ending last), VISUAL (picture in picture),
  TEXT, OVERLAY (frames) and AUDIO (music, voice or effect), as many of each
  as wanted. A new row goes on screen directly above the rows of its type, and
  into `stacking` by type: text on top, frames under the lowest text row,
  picture in picture over the highest picture row (MAIN, a frame or another
  picture in picture) and so under only the text rows above every picture
  (cm-pip-row-on-top), and a Two pictures row just above MAIN, where it shares
  the main row's picture under the frame. Opening a project never restacks it.
- **Clips.** MAIN clips (`PhotoClip`, `VideoClip`, `CardClip`, `IntroClip`,
  `EndingClip`) have no start time: `Timeline` derives it from their order. Every
  other clip has a start time, and clips on one row never overlap.
  `MediaRef` points at a `content://` item, a file copied into the project's
  own folder (a checked relative path), or a preset slot.
- **Transitions** are stored on the leading MAIN clip and overlap the next, so
  each one shortens the video by its length; `Timeline.fit` keeps it between
  0.3 s and 2 s and at most half the shorter clip. **Apply to all** keeps every
  junction, new ones included, on one transition. **Animations** are stored per
  clip, by slot (start, end, during).
- **Edits** (`Edits.kt`) are pure functions such as `insertAt`, `addText`,
  `moveClip`, `splitClip`, `setTransition` and `bringForward`. Each returns a
  normalised project (`normalized()`): transitions and animations refitted,
  and the preset frame and the closing message re-spanned to follow
  MAIN (once a new frame takes over part of the preset frame, `addFrameFrom`,
  the preset frame keeps fixed times and the new frame follows the video's
  end from the cut). Inserting on MAIN shifts later clips; on any other row the clip goes at
  the item's edge, or onto the highest free row of that type, or a new row,
  when it would overlap. The rows a preset manages (its frame, the closing
  message, and an older project's frame music row) hold only what the preset
  put there, which moves only in time on its own row, so the user's items
  always get rows of their own; the preset frame row also holds the parts of
  its frame that Split and Duplicate make (`Track.mayHold`). A row emptied by a
  delete or move is removed in the same step, except MAIN; deleting the preset
  frame's last part removes its row too, and Show frame is the switch that only
  hides it (cm-frame-item-controls).
- **A frame's controls** (cm-frame-item-controls, `FrameItemEdits.kt`). A
  frame, the preset's or one the user added, has a video's controls: Trim
  (`trimFrame`: the part of its file it plays, `trimStartMs`..`trimEndMs`),
  Split, Rotate, Volume, Speed (`setFrameSpeed`), Loop (`setFrameLoop`, its
  `repeat`: on, the part repeats to fill its time; off, it plays once and is
  at most one pass, `passMs`), Replace (`replaceFrame`: another video,
  keeping its colour, picture area, turn, volume, fades and Loop, and its trim
  and speed when the new file holds the part), Duplicate (`duplicateFrame`: a
  copy right after it on its row, greyed where there is no room before the
  next item or the end of the video, as for the preset frame until it is
  trimmed or split), Earlier, Later and Delete; no Add caption, Fill or fit,
  Transition or Animation. A repeating frame's part starts `phaseMs` in, so
  the second half of a split carries on where the first stopped. A frame that
  follows the video keeps following it through Trim, Speed, Loop, Rotate and
  Replace; split, its first part keeps its times and the second still runs to
  the video's end, its start held where the cut is; moved by hand, it keeps
  its times. Its handles, played once, take file at that side as a video's
  do. Its Trim and Speed panels are a video's (`OverlayClip.asVideo`).
- **The closing message** (cm-ending-audio, `ClosingMessage.kt`). A
  preset's spoken ending is one voice item on its own voice row (the preset's
  Closing message row), and nothing on MAIN: it is pinned to the end of the
  video (`SpanAnchor.Ending`, `pinnedToEnd`), ending where the last photo or
  video ends and starting its own length before that, over the last items,
  so it moves by itself whenever MAIN's length changes. In a video shorter
  than it, it starts at 0 and is cut at the end (its trims are kept, so it
  comes back whole). It is never moved, nudged, resized or split by hand (no
  handles; a drag leaves it, as the preset's other rows); Trim plays less of
  it and keeps it at the end. Its bar has Play, Volume, Trim, Fade, Replace
  and Skip; Skip deletes it and its row. A video ending stays on MAIN as
  before. Before schema 10 a spoken ending also held the last frame on MAIN
  for its length; reading such a project drops that held frame (and the
  transition into it) and pins the closing message row's sound again
  (`withSpokenEndingPinned`), keeping its file, trims, volume and fades.
- **Split** (`splitClip`, cm-split-all-audio-video). Every video and sound
  splits, on any row: two items on the same row that meet at the cut and
  together play what the one did. `splitRange` gives where it may cut (each
  part at least 0.1 s, in the file too at another speed, and a sound's cut
  outside its fades, which cannot start or end part way up) and is null for
  a looped video, a sound that repeats or follows the video (`anchor`, an
  older project's frame music and the closing message, wherever that sits) and
  any other item on a row the preset manages; a frame splits whether it repeats
  or not (`frameSplitRange`); the bar greys Split where an item can't be
  cut (and on a voice item while words are found or a voice made) and
  leaves it out on the preset's own sounds. Video halves share a split group (Join, on
  MAIN), the start animation stays on the first and the end one goes to the
  second. A sound's fade-in stays on the first part and its fade-out on the
  second. Both parts of a voice item keep its voice and the file made for it
  (as long as the recording, so each part plays its own stretch) and its
  spoken words, which are at times in the recording, as with a trimmed item;
  typed words are the item's own, said again from its start, so each part
  keeps those heard in it. Volume, Fill or fit, rotation and placement
  are copied; Lower for talk is the row's. In the plan (`SoundLane`) a sound
  that carries on from the one before (same file and speed, from where it
  stopped, no time between) is joined to it, so the export decodes the two
  parts as one item: as two, the second started about 30 ms late and every
  cut, MAIN's too, had a gap. Where the parts' levels differ at the cut the
  second's is reached over 10 ms. A video's bar is Trim, Split, Add caption,
  Rotate (fourth on every photo and video bar, whole on a 360 dp phone),
  then Fill or fit; a sound's has Split right after Trim.
- **Captions** (`Attachments.kt`). "Add caption" on a photo or video makes
  a caption attached to it (`TextClip.attachedTo`): normalising places it
  where its item plays, between the middles of the transitions into and out
  of it, so it moves when MAIN is reordered or a picture-in-picture item is
  moved, stays inside the item when it is trimmed or sped up, and a caption
  that lands on another goes to a free text row. Deleting the item (or its
  row) deletes its captions in the same step; split copies a whole-item
  caption onto both parts, join merges them, duplicate copies them. Placed
  by hand inside its item, a caption keeps an offset; placed outside, it is
  free. Captions made on a text row ("+", "Add here") are free and keep
  their times. Dragging a whole caption's handle detaches only that side
  (`CaptionAttachment.detachedStartOffsetMs` / `detachedEndOffsetMs`, its
  distance from that edge of the item): it keeps that distance wherever the
  item goes or however it is trimmed, while the other side follows the item,
  and follows it again when let go exactly on the item's edge. Both detached,
  the caption is free and keeps its times. While
  one side is detached, Match item gives it both sides back.
- **Handles** (`Resize.kt`). Every item off MAIN can be resized by side:
  `resizeRange` gives each handle's limits (neighbours on its row, the
  video's start and end, 0.5 s or 0.3 s for video and sound, and its file
  for media that does not repeat) and `resizeClip` applies one. The preset's
  frame and the closing message keep following the video on the
  side that was not dragged, and the dragged side keeps its distance from
  that edge of the span (`detachedStartOffsetMs` / `detachedEndOffsetMs` on
  the clip, next to its `anchor`).
- **Lower for talk.** Sound is lowered on one ladder (`SoundRank`, on
  `Track`): frame sound is lowest (every frame row's own sound, the preset
  frame's among them, and an older project's frame music row), then music
  rows, then the sound of
  photo-and-video rows (MAIN and picture in picture), then voice rows. While
  a row's sound plays, every row below it with Lower for talk on
  (`lowerWhenTalking`) goes down to its `lowerToDb`, or without one to the
  project's `DuckingSpec` levels (-20 dB under a voice, -12 dB under a
  video or music). The closing message lowers every other row: to
  `speechDuckDb` (-20 dB), or to the row's own `lowerToDb` when Lower for
  talk is on with one, as a music row's level always did. Music, frame and
  photo-and-video rows have the setting (photo-and-video rows since schema
  7), and a frame its own `volumeDb` (schema 6). A
  style stores only what differs from the preset's
  (`CaptionStyleOverride.between`), so Reset to preset clears it.
- **Undo.** `ProjectEditor` applies one edit per undo step (50 kept), and
  accepts a result only if `validate()` finds no broken invariant.
- **Presets.** `PresetParser` reads `preset.json` (schema 1) field by field,
  with size, nesting and range limits, because a user's own preset file is
  untrusted; `ProjectFactory.fromPreset` builds the default rows (Text, Frame,
  MAIN, Music, Closing message). The only preset in the repo is the generic
  `assets/presets/event-frame/preset.json`, named through the
  `preset_event_frame_name` string. It is not offered on its own: it is the
  template a new preset starts from (see Presets under Storage).
- **Storage format.** `ProjectCodec` writes canonical JSON with a
  `schemaVersion` and every value (defaults included, so a later change to a
  default never changes a saved project). On reading it works out stale
  derived values again (spans and fits, flagged as `repaired`), never moving,
  adding or dropping an item, and refuses files that are too large, too
  deeply nested, from a newer app or otherwise invalid. `ProjectMigrations` upgrades older
  versions one step at a time (schema 2 added `attachedTo`; the 1 to 2
  step rewrites nothing, so a schema 1 caption reads as a free one; schema
  4 added detached sides and `lowerToDb`, and its step rewrites nothing
  either; schema 5 keeps a detached side as a distance from its item's edge,
  and its step renames the schema 4 keys and turns their times into
  distances; schema 6 added a frame's `volumeDb`, and its step rewrites
  nothing, so an older frame reads at the frame music's -8 dB; schema 7
  gave photo-and-video rows Lower for talk, and its step rewrites nothing:
  every older row already carries `lowerWhenTalking`, so a row the user
  turned off stays off and the rest take the ladder; schema 8 added a
  voice item's `voiceOver`, and its step rewrites nothing, so an older
  voice item plays its recording; schema 9 lets a voice be the phone's own
  or Piper's (whose ids now read as the Indian voices, cm-voice-trim); schema 10 makes a spoken ending the closing message alone,
  and its step rewrites nothing in the JSON: reading pins it after decoding,
  above, and flags the project to be saved back; schema 11 gives a frame a
  video's controls (its trim, speed, `phaseMs`, rotation and its sound's
  fades) and has the preset frame play its own sound, and its step rewrites
  nothing in the JSON either: reading moves an older frame music row onto the
  preset frame where that plays the same, its one item playing all of the
  frame's file at the frame's times as the frame repeats, keeping its volume,
  fades, Mute row and Lower for talk (`withFrameSoundFolded`); any other such
  row stays, with the frame row muted, so the video sounds as it did, and a
  preset frame whose music row was deleted is muted too); schema 16 lets a
  start animation repeat (`Anim.repeat`, cm-more-animations), and its step
  rewrites nothing, so an older animation plays once). Golden files under `app/src/test/resources/fixtures/project/` must
  round-trip byte for byte.

## Rendering

Rendering has two layers, both under `render`:

- **`render.plan`** (pure Kotlin, JVM-tested). `RenderPlanBuilder` turns a
  `Project` (and its `Preset`) into a `RenderPlan`: visual layers in
  `stacking` order, bottom first, and audio layers. Every layer covers the
  whole video, with transparent `Fill`s (or `Silence`) in its gaps, so an
  empty stretch of a row never hides the rows below it. MAIN becomes two
  lanes, A and B (B just above A), when it has a transition: the lane switches
  at each transition so the two clips overlap. Each picture carries a
  `PictureMotion`: its start, end and during animations and its part in the
  transitions into and out of it (lane B, drawn over A, carries the fade or the
  mask; both lanes move). `MotionMath` holds the curves (crossfade, fade
  through black or white, wipes, slides, circle, zoom; fade, slide and zoom
  in and out, gentle zoom (Ken Burns) on photos, pop, bounce and pulse on
  text; Swivel, hinged on its left edge, and Flip in, turned in
  perspective by one 3 x 3 matrix (`turnMatrix`), and the TV news ones,
  Fast slide, Punch in, Reveal and Flash, on every item that takes
  animations) and is the one source the export shader, the preview and the
  picker's moving tiles draw. A start animation with Repeat plays in, waits,
  plays back out, waits and plays in again over its item
  (`repeatProgress`): every wait is the chosen length, and the last wait in
  takes what is left, before any end animation or transition out. Photos and videos go into the frame's window while the preset
  frame row is on; picture in picture goes in its corner of the window, or
  at its own place once dragged (`PipPlacement.rectIn`, below), a
  16:9 box it fills or fits by its own fit, as MAIN's items do, with the
  white border round the box. An item on a Two pictures row (cm-split-screen,
  below) takes its part of the window instead, cover-cropped round its middle
  with no border, and while it plays MAIN's photos, videos and cards are cut
  where it starts and ends (`halvedBy`, `SideBySidePlan.kt`) and drawn
  cover-cropped in the rest of that window; the preset's intro and video
  ending stay whole. Where two play at once, the one drawn on top decides.
  A cut nearer than 50 ms to an item's edge is not made, so the export never
  gets a sliver of a video. Each piece keeps its clip time, so a transition
  or animation runs on across the cut, moving in the piece's own part. The
  frame repeats and its last copy is cut. A spoken ending adds no picture:
  the last items play on under the closing message. Sound is planned per row with a `GainEnvelope` in each item's own
  time: volume, loudness normalisation, fades, an equal-power crossfade (a
  dip to silence for a fade through black or white), and
  ducking computed from the timeline on the Lower for talk ladder (frame
  sound under music, both under videos' own sound, all three under voices,
  everything under the closing message; no row lowered by one below it),
  with the project's 300 ms ramps, straight in dB. A video whose file has no
  sound track (the intro and a video ending too) lowers nothing, nor does a
  music or voice item turned down to -40 dB or lower, nor a muted row. A video keeps the answer
  (`VideoClip.hasSound`), read when it is added; for older videos and the
  preset's parts the editor and the export read it with one function
  (`readSoundTracks`, `METADATA_KEY_HAS_AUDIO` through `UriGuard`), only
  when a music or frame row would be lowered, and the editor keeps it on
  the videos. A file that can't be read lowers music as before. A frame plays its video's
  own sound as a music layer of its row (cm-frame-audio, and the preset's
  frame since cm-frame-item-controls): at the frame's `volumeDb` (a frame the
  user adds starts at -8 dB, the preset's at its frame music level) with its
  fades, after the music's loudness normalisation, from the same copies of its
  part as its picture (so trim, split, speed and Loop keep them together), a
  dip at each join, and lowered by its row's Lower for talk. A frame the user
  added plays only with a measured loudness, so one without sound gets no
  sound layer; the preset's frame plays unnormalised when its loudness is not
  known, as its frame music row did, and plays on while Show frame is off
  (`Track.playsSound`). A frame turned a quarter (`rotation`) is drawn whole at
  its turned shape, centred (`frameRect`, `Placement.Box` with its rotation),
  and its picture area turns with it (`frameAreaOnCanvas`). The editor offers a frame's Volume and Lower for talk
  as soon as a quick look finds a sound track in its file, measures its
  loudness in the background with the export's own meter (`SoundLoudness`)
  and keeps it on the frame (`OverlayClip.soundLufs`, no undo step), so a
  frame is measured once and the preview and the export play it at one
  level; an export of a frame not measured yet measures it itself. The
  preset's own frame file was measured when it was bound. `RenderPlan.slice`
  cuts a plan to a part of the video
  (render tests use it).
- **`render.media3`** maps a plan to one Media3 `Composition` for Transformer
  (`CompositionFactory`, `RenderExporter`). Media3's compositor draws the
  first sequence on top, so layers are emitted top first, under one
  transparent full-length layer that clocks every export at the plan's frame
  rate. Every video and sound item is checked against its file's real length
  first, because a sequence item that comes out short moves every later item
  in that row. Every picture ends in `PlacementEffect`, which draws it onto a
  transparent canvas-sized frame (cover crop, fit with bars, fit over a
  blurred copy, picture in picture with a border, or a caption box) and undoes
  Android's premultiplied alpha for bitmaps; `ChromaKeyEffect` keys the
  frame's green; `MotionEffect` draws each frame's `MotionMath` result
  (scale, move, fade, tint, wipe or circle mask; GLSL ES 1.0, so it runs on
  SwiftShader as on a phone). Every effect leaves texture unit 0 active after
  it draws (`SinglePassShaderProgram`): all layers share one GL context, and
  while placements left unit 1 active, exports on the emulator's SwiftShader
  GL had single frames whose frame layer showed a clip's picture
  (`ActiveTextureRenderTest`, `LayerSwitchRenderTest`);
  `GainEnvelopeAudioProcessor` applies the sound envelope. Captions and cards
  are drawn as bitmaps by `CaptionBitmapRenderer` and kept in
  `noBackupFilesDir/render/` by a hash of their content (and the renderer's
  `VERSION`), trimmed to 64 MB. It lays text out with `StaticLayout` in the
  bundled Noto fonts (`CaptionTypefaces`: Noto Sans or Serif for Latin with
  Noto Sans or Serif Devanagari as the first fallback, then the system
  fonts), so the platform's HarfBuzz shaping forms Devanagari conjuncts and
  matras, and shrinks text that does not fit its box. Font ids map to the
  app's own `res/font` files through a fixed table; an unknown id draws in
  the default font.
  `FileMediaResolver` and `UriGuard` let the renderer read only other apps'
  `content://` media and files inside the app's own folders. Building a
  composition reads files and draws bitmaps, so it runs off the main thread.
  A video's picture and sound are separate sequences, so each video clip opens
  a video and an audio decoder; trimmed sound can start up to one AAC frame
  (about 21 ms) after its picture.

Export colour does not trust the device. Media3 turns SDR video into RGB
with the GPU's `samplerExternalOES`, so the YUV-to-RGB matrix is the
driver's, and the encoder chooses its own RGB-to-YUV matrix. Both Android
emulators decode BT.709 video with the BT.601 matrix, and the Android 10
emulator's encoder writes BT.601 YUV under a BT.709 tag. `ColourCalibration`
therefore exports a 1 s, 1280x720 flat BT.709 clip once per build fingerprint
(cached in `noBackupFilesDir/render`) with a Standard export's encoder
settings: a GL readback gives the decode matrix and the output's raw YUV gives
the encoder's. The BT.601 tag is asked for only when an export opens the
encoder that was measured. High and Small exports reuse the 720p answer:
Android's size defaults for untagged video put 854x480, 1280x720 and
1920x1080 in the same BT.709 class, so an encoder or decoder that falls back
to them answers alike at all three sizes. Low drafts (below 854x480) and SD
BT.709-tagged sources on a decoder that ignores the tag are outside that
argument; they reuse the answer unmeasured. A source's matrix comes, in the
decoder's order, from an H.264 stream's own matrix coefficients (SPS VUI; the
matrix, not the primaries, decides the decode), else from what Media3
configures the decoder with: the SPS primaries, else the `colr` box's
primaries (Media3 reads no matrix there, for any codec), else from the same
size rule (`RetrieverProbe.classify`). HEVC, VP9 and AV1 stream tags are not
read, and a `colr` box before `avcC` (rare) is used although Media3 drops it. On a GPU that misdecodes, every
BT.709 video item starts with `Bt709Correction`; on an encoder that writes
BT.601, the export asks for BT.601 so the file's tag matches its YUV. A
calibration that fails or cannot tell changes nothing. Colours whose BT.601
decode falls outside 0..255 (the most saturated ones) are clipped by the GPU
before any effect runs, so on a misdecoding GPU they stay off after the
correction.

The live editor preview does not play this composition: Media3's multi-input
`CompositionPlayer` (1.11.1) shows no frame after a seek and freezes when a
lower layer goes from a video to a photo. The editor therefore previews MAIN
in a plain player with the other rows drawn over it.

### The layered preview

`PreviewSchedule.of(plan)` reads the same `RenderPlan` the export renders and
lays it out for players:

- **MAIN** becomes one ExoPlayer playlist and is the clock. A video is a
  clipped item; anything else (a photo, a card) is a silent gap in the
  player, drawn by the UI over it.
  Where a transition overlaps two items, the end of the outgoing one (the
  schedule's tail) plays in a second player, picture and sound, under or
  over the incoming one as the export's lanes are, and the UI draws both
  with the same `MotionMath` curves every frame.
- **Frame rows** each play in a muted ExoPlayer with the export's
  `ChromaKeyEffect` (plus `PremultiplyEffect`, since a TextureView blends
  premultiplied colour) on a non-opaque TextureView over MAIN, in stacking order.
- **Sound rows** (the closing message, each frame row's own sound, and an
  older project's frame music row) each play in an audio-only player; the
  frame's keyed picture player stays muted. A follower plays each entry at its
  speed (a frame's, cm-frame-item-controls). Every player's volume follows the plan's gain envelopes,
  so every row ducks as it will in the export: while playing, the volumes are
  set every 20 ms (`VOLUME_TICK_MS`) between the 100 ms syncs, so a 300 ms
  ramp plays in steps of about 1.3 dB (the export ramps sample by sample).
- **Captions** are the export's own images: `CaptionBitmapRenderer` draws
  each at its box's size on the 1080-line canvas and the preview scales it
  to its box, so wrapping, size, outline and band match the export. A
  schedule that differs only in its captions is taken without reloading any
  player (`LayeredPreviewEngine.updateCaptions`), so typing and styling show
  at once. While the caption editor is open, or a caption is selected and
  shows at the paused playhead, its box is outlined on the preview with
  handles (`ui/components/ResizableRect.kt`, shared with the preset's
  caption style editor), in the selected item's cream with its glow: the
  box moves inside the frame window's safe area (`CaptionPlaces`), snapping
  to the preset's place, and a handle resizes it.
  A resize keeps the text size: the box is never made shorter than its
  words need at the new width (`CaptionBitmapRenderer.boxHeightFor`, the
  export's own measurement), so the preview and every export size wrap it
  alike. A preset's caption style also sets `effects.textStart`, the start
  animation new captions get (`withEffectDefaultsFor`). The preset editor's
  Animation and transition card sets the other two effect defaults
  (cm-preset-motion-defaults): `effects.photoDuring`, the "all through"
  animation new photos get (None or a gentle zoom; videos have none), and
  `effects.mainTransition`, the transition at every junction a new item makes
  (None or any kind, keeping the preset's length, which the row shows). Both
  choices show the editor's own tiles (`AnimationChoices`,
  `TransitionChoices`) on sample pictures. New preset opens this editor right
  after Create, so they are chosen there, as the caption style is. Its
  Default language and voice card (cm-preset-voice-default,
  cm-voice-pick-sheet; on New preset too) sets `Preset.voiceLanguage` and
  `Preset.voice`, the language and voice a new voice recording starts in,
  Language first, from the voice sheet's own fields (`VoiceFields`);
  `preset.json` keeps the voice as `defaultVoice`, a `VoiceChoice` id written
  only when it is not No change, and a file without one, or with an id this
  version does not know, reads as No change; the language as
  `defaultVoiceLanguage` (`en` or `hi`), written only once one is chosen, and
  a file without one starts as before (English, or the only language the
  voice speaks). Its
  Fill or fit card (cm-fit-type), on New preset too, sets `Preset.defaultFit`,
  how new photos and videos fill the frame: Fill, Fit with a blurred
  background, or Fit with black bars (`FitOptions`, the editor's own three
  fits); `preset.json` has always kept it as `defaultFit`, and a file without
  one reads as Fill. A project
  copies the preset's defaults when it is made (the voice as
  `Project.defaultVoice` and its language as `Project.defaultVoiceLanguage`,
  left out of the JSON while null, so older projects keep their bytes and
  schema), so a later change to the preset reaches only videos made after it.

`LayeredPreviewEngine` keeps the followers within 200 ms of MAIN. In the last
1.5 s before one of its parts (the frame after the intro, the outgoing video of
a transition, a sound row's next sound) a follower waits, paused, at that
part's start and starts when MAIN reaches it, its picture already decoded:
crossing from silence into the file mid-play, it started late and was then
moved back in step again and again. Further away it plays its silence and
holds no decoder, which an export running beside the editor may need. A
paused seek within a gap leaves a keyed frame player where it is in its
silence: one moved within its silence and then to its file stayed buffering,
and the paused preview showed no frame. Every preview player has Media3's
dynamic scheduling off: with it on, a player that plays only sound (MAIN over
a photo, a card or the held last frame) updated its position about four times
a second, so the motion drawn from MAIN's clock moved in steps and the
followers looked out of step. The preview picks MAIN's item by the clock, not
by the player's last report (the next item's first picture can be on screen a
moment before the player says it moved on), and draws MAIN's surface hidden
from a photo, card or gap on until the next video's first picture, as the
surface still holds the last picture of the video before. It takes its
players from a `PreviewPlayerFactory` (`ExoPreviewPlayers` in the app), so
`LayeredPreviewEngineTest` checks its playlists, seeks, speeds, drift
correction, volumes and error handling with fake players. It is owned
by `EditorViewModel`, so a rotation keeps playing and only the surfaces are
attached again; the playhead and play state go into the saved state for a
process death. Only MAIN asks for audio focus. When the system takes the sound
(a call rings or is answered, another app plays; not when it only lowers it
for a notification), the engine pauses the whole preview as Pause does, and it
stays paused when the sound comes back: Play plays on from there
(cm-call-preview-freeze). Before, only MAIN was held back, and the followers
played on and were moved back to it every tick, so the same moment was shown
and heard again and again under a Pause button. While MAIN is held back for
any other reason (none happens on a phone today), the followers wait with it.
Two device facts shape it: a player with video effects shows nothing after a
seek until it plays, so a paused seek plays the frame player until its first
frame lands; and a TextureView that is never drawn stops taking pictures and
stalls its player, so a hidden layer is drawn almost transparent rather than
not at all.

## Export

The editor's Export button (the upload arrow at the end of the playback strip, beside Play) opens the export sheet (`ui.export`): three sizes,
**Best** (1080p30, about 12 Mb/s), **Good** (720p30, about 6 Mb/s, suggested)
and **Small** (480p30, about 2.5 Mb/s), each with its estimated size and, when
the phone is too full for it, how much to free. Save starts `ExportWorker`
through WorkManager as unique work named `export`, so one export runs at a
time on the phone (a second video asks before replacing it). The sheet only
watches that work; hiding it, rotating, leaving the app or closing the editor
never stops the export.

`ExportWorker` is a Hilt `CoroutineWorker` promoted to a foreground service
(type `mediaProcessing` on Android 15+, `dataSync` before) with a quiet
progress notification whose Stop button reaches the app's own unexported
`ExportStopReceiver` through an immutable PendingIntent. If the process is
killed, WorkManager runs it again from the start and the sheet says so.
`ExportPipeline` does the work:

1. removes what a killed export left (this app's hidden gallery entries in
   `Movies/ClearMovie`, its temporary files);
2. reads the project as it is (`ProjectRepository.read`, without opening it),
   and refuses with a plain reason when a preset file it plays changed or a
   photo or video is missing;
3. measures the loudness of any sound that was not measured when it was bound
   (a replaced spoken ending), so it is evened out like the preset's own;
4. builds the plan and composition at the chosen height, with the colour
   calibration measured again when this process only had an unclear answer
   (at most three times per process);
5. applies the free-space rule: 2.2 times the estimate plus 200 MB for a
   temporary file that is then copied into the gallery, else 1.2 times for
   writing straight into the hidden gallery entry (Media3's MP4 muxer on its
   file descriptor), else it says how much to free;
6. encodes with `VideoExport`: hardware encoders first; when an encoder fails,
   the output is emptied and the export runs once more with software encoders
   only. Decoders fall back to the next one when the first will not start
   (an Android 10 phone out of hardware decoder instances). The log names the
   encoders and the most decoders the plan keeps open at once next to the
   phone's H.264 instance limits;
7. shows the entry in the gallery only when it is complete. A Stop or a
   failure removes the entry and the temporary file.

**Keeping the screen on** (cm-screen-always-on). `MainActivity` sets
`FLAG_KEEP_SCREEN_ON` on its own window in `onCreate` (no wake lock, no
permission), so the screen stays on whichever screen ClearMovie shows,
playing or not. Android honours the flag only while the window is shown, so
the phone's own screen timeout applies again the moment the app goes to the
background, and nothing has to clear it. The dialogs and sheets are windows
of their own but translucent, so the activity window beneath them still
counts. Android's photo picker is a sheet over ClearMovie, so the hold goes
on there too. A full screen of another app that ClearMovie opens, such as
Android's settings, covers that window, and there the phone's own screen
timeout applies. The floating Record button of Record from another app
(`FloatingRecordButton`) gives its overlay window the same flag, so the
screen stays on while it shows over another app, from the moment it appears
until the session ends and it is removed. So that a session nobody records
in does not hold the screen and the share forever, `endWhenIdle` ends it
once the button has waited 5 minutes at Record (`Ready`). The wait starts
again after each clip, and there is none while it records or saves. Without
"Display over other apps" there is no button, and the phone's screen timeout
applies (and turning the screen off ends the session). The export runs on in
the background as before.

The gallery name comes from the project's name (`ExportFileName`): path and
reserved characters become spaces, invisible and direction-changing
characters are dropped, a leading dot cannot hide it, letters of every script
stay, and the extension is always `.mp4`. An unnamed draft uses the editor's
title. The result offers Play (the app's own player) and Share (the phone's
share sheet, with read access to that one video), and the notification does
the same.

## Screens and navigation

Home (the presets, Start without a preset, New preset, My videos; with no
presets yet, New preset first, then Start without a preset; every card is
the one `HomeCard`, a video card's size, 80 dp at the usual text size, with a
40 dp picture or icon (cm-home-preset-size), and the cards above My videos
take the height of the tallest when large text needs more) leads to preset setup or
repair when a file is not ready (a missing file never crashes: it opens the
repair heading), then preset review (Play, Replace or Skip for this video for
the intro, frame and ending; the choices rebuild the new draft from the
track template), then the photo step (the one-time access explainer, Try
again after a refusal, the system Photo Picker, the intake), then the editor
(below; Export in its playback strip opens the export sheet).
`NewVideoFlow` decides the order: with `EntryMode.MEDIA_CHOSEN` (shares, from
cm-share) the preset pick goes straight to the editor.

Layouts follow `WindowClass`: two panes for medium or expanded width, or
compact height. State survives rotation and process death: the back stack,
the review's choices, the picked links until they are on MAIN, whether the
picker was already opened (so it never opens again by itself), and the
editor's playhead. On a fresh start, `ProjectRepository.launchDecision`
reopens the editor when the app stopped with a video open in it, except
right after a crash (Recovery, below).

## Share from the gallery

`ShareActivity` holds the `SEND` and `SEND_MULTIPLE` filters (`image/*` and
`video/*` only). Android starts a share target inside the sharing app's
task, so it shows nothing: it reads the intent as untrusted
(`ShareLinks`: `content://` links only, each once, at most 500; `file://`
and malformed entries are counted, never read), hands only those links on
to `MainActivity` in ClearMovie's own task (in the ClipData, with a read
grant), and finishes. A share while the app is open, in front or in the
background, so reaches the one `MainActivity` through `onNewIntent`.
`MainActivity` takes shares only in that handed-on form. Questions to the
sharing app's provider (the type, a video's length) have a 5 s limit on a
few threads of their own, so a provider that hangs costs only its items.

`ShareViewModel` (one per activity) runs the share:

- **Routing.** Shares are handled one at a time, in the order they came. A
  video open in the editor (or an earlier share still on its preset pick)
  is asked about first: "Add to this video", "Start a new video" (the open
  one is closed, saved in My videos) or Cancel.
- **Intake, at once.** Share grants last only as long as the activity, so
  the items are taken in straight away with `MediaIntake` (cm-storage):
  MediaStore links are kept as links, other apps' files are matched to
  MediaStore by name and size or copied into the project within the copy
  budget. Items whose type is clearly not a photo or video (a PDF, text)
  are skipped and counted; links that can't be opened are counted. More
  than 100 items show a length notice (Continue or Cancel) first.
- **Order.** `CaptureOrder`: by capture time (MediaStore `DATE_TAKEN`, else
  EXIF `DateTimeOriginal`, else the video's creation time), oldest first;
  an item with no time keeps its shared place, and ties keep the shared
  order.
- **Pending draft.** A new video's items go onto the MAIN row of a blank
  draft (`ShareDrafts`), written before the share's preset pick shows and
  left out of the session. The pick (`HomeScreen` with a share header)
  then rebuilds the draft from the chosen preset, keeping its id, copies and
  grants, and opens the editor; a preset file that is not ready opens setup
  or repair first, whose Done does the same. Cancel or Back drops the share
  and its draft.
- **Process death.** Where the flow is, the draft id and the notes are in
  the saved state; the links are in a small file (`PendingShare`), so a
  share half taken in is taken in again (its grants belong to the activity
  record, which Android keeps), and one on its preset pick comes back as it
  was. A share replayed from Recents (`FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`)
  is ignored.

## The editor

`EditorScreen` has the top bar, Material's small top app bar (Back, the title,
Undo and Redo side by side, and More options; the bar is always 64 dp
tall, 56 dp on a phone held sideways, so the title shrinks to stay on one line, down to 14 sp (less at the
largest text sizes, so two lines still fit), before it takes a second line). A tap on the title, or More options > Rename video, opens the
rename dialog (`RenameDialog`); the new name is an edit like any other, so Undo
takes it back. More options also holds Video shape, Settings, which opens
the settings screen over the editor (Back returns to it as it was), and Delete
video (cm-delete-project). Delete asks first (`DeleteVideoDialog`), and says to
wait instead while an export of the video is waiting or running
(`ExportsInProgress`); on Delete the view model stops any intake, deletes the
project through `ProjectRepository.delete` and goes Home. It is not an undo
step, and no edit, undo or autosave can write the video back afterwards. Below the
bar come the preview with Play, the time and Export, the timeline, and the
contextual bar (with Zoom out / Zoom in / Fit all, or Spread all after Fit all)
or, while one is open, the panel of the
action in use. Its on-screen state (`EditorScreenState`: selection, open panel,
zoom and scroll, "Show all rows", the floating preview's corner) is saved with
the screen; the playhead is saved by `EditorViewModel`.

- **Layout.** `PreviewLayoutReducer` places the preview from the window, the
  bars' measured heights and the rows' heights (which grow with the font
  size). Every row is always on the timeline, which scrolls up and down when
  they don't fit. Two panes are Docked, with no "Show all rows"; stacked, the
  preview is Full, Shrunk (down to 180 dp, or 28% of the window when that is
  more and the natural preview is taller), Partial (the minimum preview, the
  rows scrolling under it, and "Show all rows (N more)" for the rows below
  those that fit), or Floating: when all rows are asked for and don't fit,
  the preview is a small window over them that drags and snaps to a corner,
  with Move and Close buttons. The contextual bar is 56 dp with one-line
  labels, as tall as the Play bar. In a window under 480 dp tall (a phone
  held sideways) the rows are slimmer (`RowMetrics.compact`: MAIN 64 dp, the
  others 40 dp, 4 dp apart), so four rows show on a 411 dp tall phone. The
  selected row, or MAIN with nothing selected, is scrolled into view when the
  selection or the rows' room changes.
- **Timeline.** A ruler, the playhead and the rows in screen order, each with
  its type icon and name. MAIN shows each item with a thumbnail strip
  (re-planned per zoom step by `ThumbPlan`, the old pictures drawn until the
  new ones load), its type and length, and trim handles on the selected item.
  The selected item, on every row, has one outline
  (`ui/components/SelectionOutline.kt`, cm-selection-glow): a 3 dp cream line
  inside its edge, a 1 dp dark keyline on each side of it and a soft glow
  outside, with its trim handles drawn in the same cream, so the outline runs
  unbroken through them. The colours are fixed `MediaColors`, not the
  theme's: the cream stands out on the dark items and rows, the keyline on
  the light ones (`SelectionColorsContrastTest`). The selected item is drawn
  over its neighbours, and its handles over it. Each handle is 12 dp wide
  (cm-handles-outside). Its 48 dp touch area reaches 12 dp past the outer
  side of the drawn handle and the rest inward, over the handle and the
  item. An item narrower than 48 dp (`TimelineGeometry.OUTSIDE_BELOW_DP`;
  at Fit all on a long video an item is a few dp) has its handles drawn
  just outside its edges and the outline drawn round it and them
  (`SelectionRing`), with the item's own corners square, so all of the
  item shows, laid out at least 5 dp wide (`MIN_SHOWN_DP`; under 1 dp at
  Fit all on a 20-minute video) except while a handle is dragged; one
  without handles (the intro, the ending) gets the outline alone round
  it. `TimelineGeometry.handleXs` places the handles for both the drawing
  and the touch areas, and never over the item: at the very
  start of the video the row icons hide part of an outside start handle
  until selecting the item moves the view for its "+", and its touch area
  moves in off the icons. Its "+" points move out by a handle more
  (`displace`). Through a trim the handles stay on the side of the edge
  where they began (`outsideWhileTrimming`), unless handles that began
  inside would meet (`INSIDE_MIN_DP`, 26 dp); then they stay outside until
  the trim ends.
  An item keeps the pictures loaded for its file through a trim, a new length
  or speed, or the items before it moving (cm-trim-thumb-delay): a cell shows
  a loaded picture within half a picture's step of its time, from the part
  still shown (`ThumbPlan.reuse`), and only a cell with none asks for one,
  once the item has held still for 150 ms; until then it shows the nearest.
  A new item for a file already shown (a split's second part, a duplicate, a
  deleted item brought back) starts with the pictures the timeline loaded
  lately for that file (`StripPool`, 96 at most), so it never starts blank.
  The editor opens at a normal scale (`TimelineZoom.opening`, cm-timeline-default-zoom):
  32 dp a second from 0:00, so a 3 s photo is 96 dp, one whole picture (a
  strip has the nearest whole number of pictures, each stretched a little to
  fill it), even beside a long video, and the rest is a scroll away; a video that fits the
  width at that scale opens at fit all. Until the user zooms (a pinch, a zoom
  button, Fit all) a new length or width works it out again (`ZoomState.opening`),
  so media taken in after the editor shows, or a long video added later, is
  not squeezed to fit. Every opening of a video starts there; the zoom is not
  kept with the project, only with the screen (a rotation, a process death).
  Fit all sets `ZoomState.fitAllPressed` (cm-spread-all), kept until a zoom
  leaves the widest scale. While it is set, the scale is the widest (the whole
  video, or a view moved a little past an end for a selected item's "+"), and
  the opening zoom would show it wider (`TimelineZoom.canSpread`), the bar shows
  Spread all in Fit all's place, one button there, never both: it goes back
  to the opening zoom with the playhead where it is on screen
  (`TimelineZoom.spread`). A video that fits at the opening zoom never shows
  it, as it would change nothing.
  Every row has its own "+" floating over its right edge, its 48 dp touch
  area flush with the timeline's edge, the same place on every row; items
  run on under it, and held or dragged there they are still the item. It
  adds to the right of the cursor (`RowEndPlus`): at the cursor where the new
  item fits, else right after the item under it (on rows other than MAIN,
  past any items that leave no room; on MAIN later items move later), never
  starting later than the item's length before the video's end. The time is
  fixed when the "+" is tapped (`OpenPanel.atMs`, shown in the chooser's
  title), and opening a chooser pauses the preview. A frame row's "+" adds a
  new frame from the cursor: the frame under it ends there and the new one
  takes over its time (`addFrameFrom`). A row that never takes what it would
  add (the preset's music, a row switched off) adds at the cursor on another
  row of its kind and says so. On the row of the selected item it gives way
  to that item's own "+" on each side, which `TimelineGeometry` and
  `TimedRowGeometry` place clear of its trim handles.
- **Gestures.** One pointer handler feeds `TimelineGestureArbiter`: a second
  finger before a long-press is a pinch (zoom around the fingers, clamped
  between Fit all and 1 s per 240 dp, `TimelineZoom`, but never so close that
  the whole video is wider than `MAX_SPAN_DP`, 30,000 dp: a MAIN item is laid
  out at its full width, and Compose cannot measure a box wider than 262,143
  px; an item on another row, which can run past the video's end, lays out
  only its part on screen), movement is a scroll
  (one way per gesture: up and down the rows when it starts more upright than
  sideways and the rows scroll, otherwise along the time), a trim from a
  handle (unless clearly upright) or a scrub from the ruler, a hold then a drag moves an
  item, a hold and release opens its menu, and a quick release is a tap. Each
  gesture has a button: the zoom buttons, the bar's Move left and Move right,
  the Trim panel, TalkBack actions on the items and the time.
- **A tap on an item** selects it and (`TapSeek`) moves the cursor to the time
  tapped, kept inside the item: while playing on any row, and play goes on
  from there; while paused only on the rows the preview shows (MAIN, text,
  frames, picture in picture, switched on), so the preview shows that item
  there. A tap on a sound while paused only selects it. A tap on a "+" keeps
  its own meaning. A transition marker is a small mark drawn only, so a tap on
  it is a tap on the item under it (the bar's Transition opens the
  transition); a tap on a trim handle keeps the
  item selected and is a tap on the item (on a narrow item the handles' touch
  areas cover it). Where a handle's touch area reaches past the drawn
  handle over a neighbouring item, a tap there selects the neighbour, a
  hold and release opens its menu (with no "picked up" buzz), and a drag,
  held first or not, trims (cm-handles-outside); on the drawn handle
  itself, outside the item too, a touch is only the handle. A "+" never
  shares a spot with a touch area.
  TalkBack's click only selects (it has no point to move to). While
  playing the view follows the playhead until the view is moved along the
  time by hand (a swipe, a pinch) or an item is moved or held (a drag, a
  trim, a long-press); moving the cursor (a tap on an item, a tap or a scrub
  on the ruler) starts the following again. A selection made while the view
  follows gets its "+" brought into view when playing stops. A seek with the
  video stopped at its end leaves it paused there (`LayeredPreviewEngine`).
  While the playhead is out of view, a bold chevron in its colour sits at
  that edge of the ruler, pointing out of the screen (`PlayheadHint`,
  `TimelineZoom.playheadSide`), never while the view follows it; ruler labels
  under it are left out whole. A tap on it (28 dp across, the ruler's
  height) slides the view to the playhead without moving it and starts the
  following again; a move from it under twice the touch slop is still a tap,
  a longer one scrolls (`GestureStart.HINT`, never a scrub), and TalkBack
  offers it as a button.
- **Picture in picture by touch** (cm-pip-touch). `PlaceTouchLayer` is the box
  round the preview and what is drawn over it. A finger on a picture in
  picture showing at the playhead (`PipTouch.targetsAt`, the top row first,
  each box held over at least 48 dp, the selected one kept out of the system's
  Back swipe, playing or not) drags it, two fingers pinch it bigger or smaller
  (also when they come down astride it), and a tap selects it; a touch
  anywhere else, or on the selected caption's box, is left alone, unconsumed.
  The layer is always the preview's parent, switched off in the caption editor
  and while a voice is recorded, so the preview is never made again. A gesture
  pauses the video, selects the item and is one undo step (`pipMergeKey`), or
  joins the Position panel's visit while that is open for the item: the panel
  shows each choice at once, Done (or Back) keeps the visit and Cancel takes
  it back. The preview draws the white border just outside the box, as the
  export does. `PipTouch.transformed` keeps the box inside the frame window,
  snaps it to the window's middle lines (dashed guides while held) and back
  into a corner within 12 dp, with a light tick of the phone. The model is a
  `PipPlacement`: a corner and a width scale as before, plus an optional
  `Spot` (schema 12), the box's share of the room left beside it each way, so
  it stays inside the window at any size and shape. With no spot it is the
  rectangle every earlier version drew. The preview draws a picture in picture
  itself, so a move needs no player reload
  (`PreviewSchedule.differsOnlyInDrawing`, which also leaves out where MAIN's
  pictures sit in the window, so the line between two pictures side by side
  moves without a reload). The gestures come from
  `placeGestures`, a modifier for any box the preview places; it starts a
  gesture only past the touch slop, so the preview's taps work as before.
- **Two pictures** (cm-split-screen, schema 13). Add row offers a Two
  pictures row: a picture-in-picture row with `Track.sideBySide`, whose items
  share the picture with MAIN's while both play (`PipPlacement.sideBySide`, a
  `SideBySide`: the side the item takes and its share of the window, 20% to
  80%). Normalising gives every item on such a row a side (the right on a
  landscape or square video, the bottom on an upright one, half each) and
  takes it from items on other rows, so an item moved between the two kinds
  of row takes the new row's way and keeps its small place; validation
  refuses a mismatch, which reading repairs. When the item ends, MAIN fills
  the window again; when MAIN's item changes under it, the next one takes
  its part. Two pictures, in the bar of the item (in Fill or fit's place,
  with no Position) and of any MAIN item it plays over
  (`Project.sideBySideWith`), opens its panel: Side by side or Top and
  bottom, Swap places, and the share; each shows at once, and the visit is
  one undo step that Cancel takes back. Changing the video's shape between
  wide and upright lays every one out again (`setShape`). While the video is
  paused, `PlaceTouchLayer` draws the line between the two with a grip, and
  only then a drag within 24 dp of it moves it (`PipTouch.lineHit`,
  `movedLine`), settling at the middle with a tick, without changing what is
  selected; a drag or pinch on the item's part only selects it. Where two
  Two pictures items play at once, the top one decides both parts and the
  other is drawn in its part, under it (`sideItemPieces`). Both videos sound by the existing rules (the same rank, so
  neither lowers the other).
- **Picture-in-picture shapes** (cm-pip-shapes). A `PipPlacement` also has
  a `PipShape` (rectangle, circle or cloud) and a `PipOrientation` for the
  rectangle (landscape or portrait, whatever the video's shape), schema 14;
  an older one is the landscape rectangle it was. `rectIn` stays the
  shape's box, and drag, pinch and the 48 dp hit test use it as before. The
  landscape rectangle keeps the old size rule exactly; every other shape's
  box (9:16, square, or 5:4 for the cloud) has the landscape box's area at
  its own aspect, made smaller as a whole where the window is too small, so
  a circle stays round. `PipOutline` is the edge, in pixels of the box: the
  box's largest circle, or a cloud of eight equal round puffs all the way
  round, their middles evenly spaced on an ellipse inset by a puff's
  radius, each joined to the next by a round valley. The preview clips to that outline
  (`PipShapeMask.path`) and draws the border as a ring from half a pixel
  inside the edge to the border's width outside it (`PipShapeMask.Ring`);
  the export's `PlacementEffect` draws a mask once from the
  same path (red the shape, alpha the shape and its border, one pixel per
  canvas pixel) and cuts with it, so the two show the same edge. The
  picture fills the box exactly as for a rectangle (centred, by its fit),
  and the shape only cuts it. The Shape button, after Position, opens
  `PipShapePanel`: four tiles side by side (two rows of two when a name
  would not fit), each a choice applied at once as one undo step. An item
  on a Two pictures row has no Shape: it fills its part, and its shape
  waits, kept, for when it is a small picture again.
- **Captions, frames, photos and videos by touch** (cm-place-others). The same
  `PlaceTouchLayer` holds everything showing at the playhead
  (`PlaceTouch.targetsAt`, top first: captions, pictures in picture, frames,
  then the photo or video on MAIN; rows under MAIN offer nothing but a
  Two pictures item's part). While a Two pictures item plays, the photo or
  video on MAIN is held, zoomed and moved in its own part, cropped to fill it
  (`halvedBy` keeps its `view`). A touch
  holds the selected item when it is on it, else the top one; a frame is held
  by its border, outside its picture area (through which the photo under it is
  held), or anywhere once selected. A photo or video zooms (1x to 4x) and moves
  inside its window as a `PictureView` (`zoom`, and a `Spot` across the room
  beside it, or the overhang of a picture bigger than its window), so a filled
  picture always covers its window and a fitted one stays inside it; the
  export applies it in `PlacementGeometry` (content and source rectangles) and
  the preview with a scale and offset in the same window, a still from its
  bitmap and a video's surface alike. A frame moves and shrinks (30% to 100%)
  as a `FramePlace` on the canvas, and its picture area moves with it
  (`placedFrameRect`, `frameAreaOnCanvas`), so the photos under it follow. A
  caption's box and words grow together (`CaptionPlaces.pinched`, about its
  middle, within the room a resize has); its handles stay with
  `CaptionBoxOverlay`, which leaves the body to the layer. Each gesture is one
  undo step (`placeMergeKey`, or `captionBoxMergeKey`), and Position on a frame,
  photo or video (`PlacePanel`) does the same with taps, one visit one step.
  Both fields are optional (schema 15): none is the picture as before, and
  normal is stored as none. Moving any of them needs no player reload
  (`withoutDrawing`, `differsOnlyInDrawing`).
- **Edits.** The bar's actions and the panels change the model through
  `EditSession` (one undo step each, 50 kept; a change from elsewhere is a
  step too). "+" opens a chooser: photos and videos from the gallery, a text
  card or a colour card, put exactly before or after the item. Gallery picks
  for "+", Replace and Add are taken in by the view model with `MediaIntake`
  and `newMainItems`, and the links are kept in the saved state until they are
  on MAIN.
- **Record voice.** A voice row's chooser ("+" or Add here) also offers
  Record voice. The microphone permission is asked for only then, after a
  plain-language explanation; refused for good, a dialog says where in
  Settings to allow it. `VoiceRecordingController` (owned by the view model,
  so a rotation keeps recording) opens the microphone with a 3 s countdown on
  screen, then plays the preview from the playhead with its sound off
  (`LayeredPreviewEngine.monitorGain`, so nothing goes back into the
  microphone; the export is unchanged). It reads the preview's position every
  8 ms until the picture has moved, and `RecordingSync` works out the moment
  the first picture showed (the median over a dozen readings); the
  microphone's capture timestamps (`AudioRecord.getTimestamp`, or the arrival
  times when there are none) give the frame captured then, and
  `VoiceRecorder` drops every frame before it, plus the AAC encoder's 2048
  frames of priming (46 ms at 44.1 kHz), which players decode as silence at
  the start. The recording ends at Stop, Back, the end of the video, a
  preview that is moved or held up for more than 3 s, a call or another app
  taking the sound (the preview pauses, `LayeredPreviewEngine.pausedBySystem`),
  a phone call taking the microphone, or the app going to the background,
  and keeps what was said up to then. While it runs the panel shows the
  time, Pause voice and Pause both, a large Stop and Cancel, and the rest of
  the editor takes no touches.
  The two pauses (cm-record-pauses, `RecordingTake` in `domain.record`, which
  says where each item starts and where its sound is cut): Pause voice lets
  go of the microphone while the video plays on, and ends the item there;
  Resume voice opens a new microphone and a new file, and the new item starts
  where the picture was once the microphone was on, so the voice row gets
  separate items and no item of silence between them. Pause both pauses the preview and the
  microphone: `VoiceRecorder.pauseAt` keeps the sound up to the
  tap and lets go of the microphone (before it encodes the last 200 ms it
  held back), the file staying open; Resume opens a new one (`resume`),
  plays the preview, and the file goes on with the sound captured as the
  picture moved again (`continueAt`, found as at the start), so it stays one
  item with no gap, lined up. Cut at the tap, nothing said before it is lost;
  the picture is held where the voice is (a preview that fell behind it, as a
  slow phone's does, is moved there, `ALIGN_SLACK_US`), so what is said after
  Resume lines up with its picture. Resume voice opens its microphone only once
  the item before has let go of its own (`awaitMicOff`), and the new item
  starts where the preview is read to be the moment the microphone is on;
  the panel says "Starting the microphone"
  meanwhile. Resume after the voice was paused first plays the video on with
  the voice still off, as the user had it. A call while
  the voice is paused pauses the preview, which ends the recording and keeps
  its items, as it does while recording; with both paused nothing runs for a
  call to stop, and the recording waits for Resume or Stop. The items
  are cut where the next one starts (`recordingClips`) and go in as one
  change (`addRecordings`, each after the first preferring the row the one
  before went to), so one undo takes them all away; with a voice chosen,
  their words are found in one job, the first item with words opens to check
  them, and each Make voice (or No change) there opens the next one; closing
  a panel leaves the rest with their words waiting for that voice, as a
  single recording's are.
  The clip goes at the
  playhead, never moved in time, on the voice row it was asked from when it
  is free, else the first free voice row, else a new one (`addRecording`),
  as one undo step. The file is `voice-<token>.m4a` (mono AAC-LC, 96 kbit/s)
  in the project's own media folder, written as `.part` and renamed when
  complete; `VoiceRecordings.sweepUnused` removes recordings the video no
  longer plays when the editor opens or leaves it (no undo can bring them
  back then), never while an export runs. The sync is checked by
  `VoiceRecorderSyncTest` (a click 1 s after the picture is 1 s into the
  file) and by hand with `RecordVoiceRealCheck` (`-e cm.recordsync true`),
  which records over real clips through the editor and exports.
- **Record from another app** (cm-record-other-app). A voice row's chooser
  also offers Record from another app, beside Record voice. A dialog says
  first that Android will ask to share the screen and that ClearMovie keeps
  only the sound, and which sound can be recorded (`RecordOtherApp.kt`). Then,
  each only when needed: the microphone permission (Android requires it for
  any sound capture, though the microphone stays off), notifications on
  Android 13+, and once ever "Display over other apps", explained first and
  skippable. Last comes Android's screen-share question (the whole screen on
  Android 14+, so no app list). On Yes, `OtherAppCaptureService` starts as a
  mediaProjection foreground service and ClearMovie moves to the back. Each
  Record makes a `PlaybackCaptureMic`, an `AudioRecord` with an
  `AudioPlaybackCaptureConfiguration` for media, game and unknown sound (the
  only kinds Android hands over, from apps that allow it), and
  `OtherAppRecorder` records it with `VoiceRecorder` into a `voice-*.m4a` in
  the video's folder, as Record voice does. No virtual display is ever made.
  A clip whose loudest sample stays under about -60 dBFS heard nothing
  (`OtherAppTake.SILENT_PEAK`): the Gemini app's read-aloud plays as
  assistant sound, which Android never hands over. Its file is dropped, a
  toast says so over the other app, and the editor says why on the return.
  `OtherAppPlacement` (in the view model) puts each clip on the voice row
  whose "+" started it, at the playhead, as one undo step each, and the next
  one where the last ended, or back at the playhead on another free row once
  the video is used up. A clip is cut where the video ends and the file keeps
  all of it, as a voice recording's does. The session ends, keeping a clip
  being recorded, on End in the notification, on Back to ClearMovie in the
  floating bar or any other return to ClearMovie (`ProcessLifecycleOwner`),
  on `ACTION_SCREEN_OFF`, and when Android ends the share
  (`MediaProjection.Callback.onStop`). The service is `START_NOT_STICKY`
  and not exported, and Record, Stop and End do nothing without a session.
  The floating bar (`FloatingRecordButton`, a Compose view in a
  `TYPE_APPLICATION_OVERLAY` window that is not focusable) has Record, or
  Stop with the time recorded, and Back to ClearMovie. A finger that moves
  past the touch slop drags it and cancels the button under it
  (`FloatingPosition.isDrag`). It is kept whole on the screen, clear of the
  status and navigation bars and cutouts, and stays where it is let go. Its
  place is kept as a fraction of the room it moves in, so it comes back
  there the next session and after a turn. Without the overlay permission
  the notification's Record and Stop do the same.
- **Voice choice** (cm-voice-choice, cm-voice-pick-sheet). A voice row's
  sheet offers only what it adds: Music or sound, Record voice, Record from
  another app and, with Change voice on, Type the words. With Change voice
  on, Record voice opens the voice sheet (`Panel.VOICE_PICK`,
  `VoicePickPanel`): "Language" (English or Hindi) and under it "Voice in
  the video" (an exposed dropdown of the voices that say it: No change, then
  British, Indian and American voices, male and female, and the other
  sources'; `VoiceChoice` in `domain.model`, ids a preset can store; only
  the Indian voices say Hindi), then Continue opens the recording panel;
  with it off, Record voice records at once. Type the words picks its voice
  the same way, language first, in its own panel, and so does a voice
  item's Change voice panel. A voice row's "+" sheet, the voice sheet,
  Type the words and a voice item's panel may take 43% of an upright window
  (other panels 30%), and at least 380 dp as long as that is at most half
  the window, so a voice row's four choices, the voice sheet and Type the
  words show whole on a 1080 x 2400 phone, also at a larger display size
  (360 dp wide), where the timeline rows fold under "Show all rows" while
  one shows. Each language or voice the
  user picks in the voice sheet or Type the words (`choose`, `speakIn`) is
  kept with the video at once as `Project.voicePick` (`VoicePick`: the
  voice, No change too, and the language); a voice item's own voice is the
  item's, not the pick. Continue records in the voice the sheet shows
  (`takeShownChoice`: a saved phone or Gemini voice still waiting for its
  source's list, or one coming back to the menu, does not take over while
  it records) and leaves the kept pick as it is (the rest of that visit
  starts at what was shown; the next visit, or Change voice turned on
  again, at the kept pick). The pick is written
  without an undo step (`EditSession.settle`), and Undo and Redo keep the
  pick of the moment (`keepingPickOf`). Type the words starts at the voice
  picked, else the first one made on the phone, never a Gemini voice: with
  only those, none is picked and it says to
  choose one. A `voicePick` or `defaultVoiceLanguage` this version cannot
  read (a later app's voice or language in the same schema) is left out
  when the project is read (`withKnownVoicePrefs`), so the video still
  opens. `voicePick` is left out of the JSON while null, and the schema
  stays 10: an older app ignores
  it and only forgets the pick. A
  recording made with a voice chosen has its words found on the phone and
  its "Change voice" panel opens to check them (speech recognition
  mishears, the panel says so); Make voice says them in the voice. Typed
  words become a new item of their own length. `AudioClip.media` stays the
  recording: `AudioClip.voiceOver` holds the voice, language, the words as
  phrases timed in the recording, and `generated`, a new
  `voice-<token>.m4a` as long as the recording, so trims, splits and
  handles stay right; the plan, the loudness and the missing-file check
  play `playedMedia`, and the sweep keeps both files. No change keeps the
  words and plays the recording. Each phrase is voiced at its first word,
  up to 1.3x faster if it would run into the next, and ends where the next
  starts. `VoiceChoiceController` (owned by the view model) runs one job
  at a time off the main thread and applies it as one undo step only if
  the item is unchanged. When the editor opens a video with no choice kept
  with the screen, the voice sheet starts at the video's own `voicePick`
  (`restorePick`, which a declined pack dialog leaves alone), else at its
  `defaultVoice` in its `defaultVoiceLanguage` (`preselect`), without
  asking for the pack: a recording made without it
  stays as recorded, and the pack dialog shows when its words are to be
  found, right after it; once the pack is added, the item's Find the words
  and Make voice use that voice. Closing that dialog without the pack sets
  the choice back to No change, so later recordings are not asked about a
  voice the user never picked.
  The engine is Vosk (speech to words, with word times) and Kokoro
  through sherpa-onnx (words to voice; it reads phonemes, which the app
  makes itself, since it silently skips words its dictionary lacks), all
  Apache-2.0 or MIT, inside the app's own process; nothing they do uses
  the network. They are about 150 MB, so they are not in the APK: they
  are the voice pack, the `voice-packs/v1/` folder of the repo (zips under
  GitHub's 100 MB limit, and `manifest.json`), outside the app build.
  The app carries the same manifest (`assets/voice-pack/manifest-v1.json`,
  checked equal by a unit test). Choosing a voice without the pack shows
  its size and Download (cm-voice-pack-download, below). "Download in the
  browser instead" keeps the older way: the folder's page, the files, and
  "Add the downloaded files": each chosen file is copied privately while its
  SHA-256 is worked out. Either way, only a listed file for this phone's
  processor is unzipped, through a staging folder, entry by entry inside
  its part's folder and within the listed count and size, into
  `filesDir/voice-pack/v1/`, then made read-only. The engine's native
  libraries load from there by path (`System.load`; JNA finds `libvosk`),
  so the APK keeps only JNA's dispatcher, and the vendored sherpa-onnx
  Kotlin API (`src/vendor/`) has no `loadLibrary`. Engines are loaded per
  job and released (Kokoro alone grows to about 800 MB). On a phone whose
  processor the pack has no engine for, only No change is offered.
  Checked by hand with `VoiceChoiceDeviceTest` (`-e cm.voicepack true`).
- **Hindi HD** (cm-hindi-voices). An add-on pack in `voice-packs/hindi-hd-v1/`
  with its own manifest (`assets/voice-pack/manifest-hindi-hd-v1.json`,
  checked equal by a unit test), merged into the v1 manifest at start-up
  with each file marked by its folder, so its files unpack into the same
  `filesDir/voice-pack/v1/` and one Remove takes everything. It had a
  third part, `voices-hi-hd` (a voices.bin with Kokoro hf_beta and hm_psi
  beside the six of v1, for the second Indian voices, which the app no
  longer offers, cm-voice-trim). The folder and both copies of its manifest
  no longer hold it, and older versions reach it at their pinned commit.
  The part name stays as a guard (`fitsPhone` refuses it and
  `withoutRetiredVoices` drops it, should a manifest list it), in
  `HINDI_HD_PARTS`, and for `clearRetired`. Its parts now:
  `speech-hi-hd` (Vosk `vosk-model-hi-0.22` without rescoring: am, conf,
  graph, ivector) and `speech-hi-hd-rescore` (its rescore and rnnlm
  folders), both into the one model folder `asr/hi-hd`. A zip over 100 MB
  is listed with `pieces` (`<file>.001` and on, 95,000,000 bytes each, each
  with its SHA-256): the download checks each piece as it ends and fetches a
  bad one once more; `addDownloaded` re-checks every piece and unzips them
  read in order. `HindiModel` comes from the phone's total memory: under
  3.4 GB the small recognizer only, from 3.4 GB the light model, from
  7 GB (phones sold with 8 GB) also the rescoring files, which a phone below
  that never takes in. Hindi asks for a model only when no Hindi recognizer
  is there yet. On a phone that runs Hindi HD (cm-hindi-hd-choice), the pack
  dialog then offers `HindiModel.choices`: Hindi HD (the best the phone runs,
  recommended and picked first) or standard Hindi, each with what it adds to
  the download; the files follow the pick (`VoiceTools.missingFor`, never
  more than the phone runs), and the pick is kept with the screen. A phone
  that runs only the small model is not asked. Settings > Storage shows Hindi
  HD (Download, which asks first with the pack dialog's own notice for no
  room, no connection, mobile data or a metered connection,
  `PackDownloadNotice`; or Remove, which takes its model and rescoring files)
  and, on a phone that runs Hindi HD, standard
  Hindi (Download the same way, to switch back; Remove once Hindi HD is
  there). The download worker tags its work with the file names it fetches
  (`voice_pack_file:<name>`), so each row shows only its own download. The
  dialog recommends Hindi HD unless only standard Hindi fits; Download takes
  the files of the Hindi shown picked, and only then drops what was
  downloaded of the other one's files. Each Storage row is a label with its
  value at the end (sizes in primary, statuses in onSurfaceVariant, both
  titleMedium, read with the label as one by TalkBack), and supporting lines
  in bodyMedium.
  The phonemizer reads numbers as Hindi words (years 1100-1999 in
  hundreds; a leading zero or more than nine digits digit by digit) and an
  anusvara after a short vowel before a stop as that stop's nasal.
- **Change voice** (cm-voice-toggle). Settings' Voice section has one
  switch, Change voice, which every part above sits behind.
  `VoiceChangeSetting` (`StoredVoiceChange`, `voice_change` in the settings
  DataStore) is read once for the whole app from launch, so screens open
  with it known (`peek`). An install that never chose decides once: on
  where an older version added the pack (its voices and an engine for this
  processor are here, `StoredVoiceChange.packAdded`), off everywhere else,
  a new install among them; the answer is stored, so removing the pack
  later changes nothing, and a pack that cannot be checked decides nothing.
  Off (or not read yet), the `VoiceChoiceController` keeps the choice at No
  change and nothing that needs the pack runs or is offered (`choose`,
  `askForPack`, `restorePackAsk`, `afterRecording`), so the voice row's
  sheet has no Type the words and Record voice records at once, a
  recording is kept as recorded, words are
  never found and the pack dialog cannot show; a voice item's bar has no
  Change voice, and New preset and Edit preset have no Default language and
  voice card (the preset and
  the video keep their voice, unused). Items already made in another voice
  play and export their `generated` file as before. Turned off in Settings,
  which opens over the editor, the sheet loses Type the words at once, an
  open voice sheet or voice panel closes, and a voice job stops quietly and puts nothing in; a
  pack download goes on (its parts are kept for resuming) and the editor no
  longer reports it. Turned on there, the voice sheet starts at the
  video's own pick, else the preset's default (`keepProjectPick`,
  `keepPresetVoice`, both kept also when a choice saved with the screen won). With it off, Storage shows the voice
  pack only while it is on the phone, and Hindi HD and standard Hindi only
  while they are, with Remove and nothing to download (`canDownload`).
- **Voice sources and the phone's own voices** (cm-voice-phone-tts).
  `VoiceChoice` is a sealed interface: `BuiltInVoice` (No change and the
  pack's speakers, the ids as before) and `PhoneVoice`, one of the phone's
  text-to-speech voices, stored as `phone:<locale>:<engine>:<voice>`
  (`hi-IN`, `en-IN`, `en-GB` or `en-US`; a malformed or unknown id is
  refused as an unknown enum value was; schema 9). A `VoiceSource` speaks
  the voices of its `kind`: `VoiceTools` (the pack) and the `VoiceSources`
  list from `RecordModule`, today `PhoneVoiceSource` then `GeminiVoiceSource`;
  a new source adds its own kind of `VoiceChoice` and goes into
  that list (`usesPack` is true for No change and the pack only). The controller asks
  the voice's own source to speak it, and every source makes its file
  through `SpokenVoices` (each phrase at its time, up to 1.3x faster,
  AAC-LC in M4A), so the plan, loudness and ducking treat them alike.
  `VoiceMenu` is the one list every voice dropdown reads: No change, the
  pack's voices where it runs, then the other sources' voices, under "Voice
  pack" and "On this phone" headers when both show; a long name shrinks,
  then takes two lines. "Language" shows whenever there is a voice, and
  moves a phone voice to the phone's voice for the other language.
  The phone's voices are listed (TextToSpeech, which the manifest's
  `<queries>` for `TTS_SERVICE` lets the app see) only while Change voice
  is on, once per editor or Edit preset screen, and again when a sheet or
  panel opens if an engine could not be read. Only engines that came with
  the phone (a system app, updated or not) are offered, and no other is
  ever started. Only offline voices are (`PhoneVoices.offline`: not
  `isNetworkConnectionRequired`, no `networkTts` or `notInstalled`
  feature, and not Google's language alias `legacySetLanguageVoice`;
  Google lists `networkTimeoutMs` and `networkRetriesCount` on every voice,
  its `-local` ones too, so those do not count), checked again before each
  phrase with its locale, so the words go to that engine app on the phone.
  Each is named by its language and region, numbered when the phone has
  several ("Phone voice, Hindi 2"), since engines do not say whether a
  voice is male or female. `AndroidPhoneTts` writes each phrase with
  `synthesizeToFile` (with the older on-phone hints) into
  `cacheDir/phone-voice/`, a file per phrase opened by the app (the engine
  gets only the descriptor) and stopped past 35 MB; `Wav` reads it back
  (mono or stereo up to 48 kHz, PCM 8 to 32 bits or float, mixed to mono)
  and it is deleted; a rate the AAC encoder may not take is resampled up to
  the next one. Typed words in a phone voice need nothing from the pack; a
  recording's words still need its engine and recognizer, never its voices
  file (`VoicePackStore.missing` with `voices` false), and where the pack
  cannot run the field says so before recording. Settings' Change voice
  works where the pack cannot run, since the phone's voices may. A voice
  the phone no longer has is told once (`VOICE_GONE`); an engine that could
  not be reached offers Try again; an item already made in it plays its
  file. `VoiceRecorder.AacEncoder` ends every file with four AAC frames of
  silence not counted as sound: Android 14's `c2.android.aac.encoder` drops
  about three frames at the end, which made voice files shorter than their
  items. Tested with a fake engine (`RecordModule.testPhoneTts`, debug
  builds only): `PhoneVoiceDeviceTest`; `PhoneTtsRealCheck` (`-e
  cm.phonetts true`) renders with the device's real engine.
- **Retired voices** (cm-voice-trim). Piper's two Hindi voices
  (cm-voice-piper) and Hindi HD's second Indian voices are no longer
  offered. Their ids (`piper_hindi_male`, `piper_hindi_female`,
  `indian_male_2`, `indian_female_2`) read as the pack's Indian voice of
  the same gender (`VoiceChoice.fromId`), in projects, presets and saved
  screen state alike, and are never written again. The schema stays 10,
  since every id written is one older versions read. A voice item made in
  one keeps its `generated` file, so it plays and exports as before. Only
  making it again uses the Indian voice. At start-up the app clears what
  earlier versions added for them inside the pack's folder
  (`VoicePackStore.clearRetired`: `tts-piper/`, `tts-hd/`, their markers,
  downloads and staging folders), so nobody has to find and remove them.
  Their zips are no longer in the repository's folders
  (`voice-packs/piper-hindi-v1/` is gone, and `voice-packs/hindi-hd-v1/`
  keeps only its speech recognition). The released versions that took them
  download them at their pinned commits, which keep them: 0.0.8 takes
  Piper's at a15b8fb9, and 0.0.6 to 0.0.8 take Hindi HD's voices file at
  4ffa7dae. Their licence notes are in the folders' READMEs as they were
  before the removal
  ([piper-hindi-v1](https://github.com/itsluminous/ClearMovie/blob/a85317b97c214de9a29654f517f7785a8b1f0372/voice-packs/piper-hindi-v1/README.md),
  [hindi-hd-v1](https://github.com/itsluminous/ClearMovie/blob/a85317b97c214de9a29654f517f7785a8b1f0372/voice-packs/hindi-hd-v1/README.md)).
- **Gemini voices** (cm-voice-gemini). `GeminiVoice` (`Source.GEMINI`,
  stored as `gemini_charon`, `gemini_kore`, `gemini_orus` and
  `gemini_aoede`, in schema 9) is four of the Gemini API's prebuilt voices,
  shown as "Gemini, male", "Gemini, female", "Gemini, male 2" and "Gemini,
  female 2" under their own "Gemini, online" header. Each says English and
  Hindi. They are opt-in: Settings > Voice has a Gemini voices switch
  (`GeminiRows`) that turns on only after its notice is agreed to (the
  words of a Gemini voice item go to Google; on Google's free tier people
  at Google may read them and Google may use them to improve its products;
  Google's terms are for people of 18 or older), and a field for the user's
  own AI Studio key. `GeminiAccess` (`StoredGeminiAccess`) keeps the
  agreement in the settings DataStore and the key in `GeminiKeyStore`:
  sealed with AES-256-GCM by a key in the Android Keystore
  (`KeystoreCipher`), in `noBackupFilesDir/gemini/key`, which neither a
  backup nor a device transfer takes (`allowBackup` is off and the
  extraction rules exclude everything). The key is never logged and is shown
  back only by its last four characters; Remove deletes the file and the
  Keystore key. Turning the switch off, removing the key or Stop closes a
  request that waits on Google, and no further one is sent. The switch
  can be turned on only with Change voice on, and off (and the key removed)
  always. `GeminiVoiceSource` lists the voices only while the switch is on
  and a key is saved, and tells the editor when that changes (`changes`),
  so a menu open over Settings lists again and drops a Gemini voice no
  longer offered. It sends a voice item to `GeminiSpeech` in as few requests
  as fit (cm-gemini-rate-limit, `GeminiBatches`: its phrases joined with
  Google's `<long pause>` tag, at most 1,000 letters a request) and cuts each
  answer back into its phrases at those pauses; when they cannot be told
  apart, each half is asked for again, down to single phrases. `GeminiSpeech`
  POSTs to `https://generativelanguage.googleapis.com/v1beta/interactions`
  (model `gemini-3.8-flash-tts`, `speech_config` with the voice and
  `hi-IN` or `en-IN`, a `speech_metadata` style, `response_format` raw
  16-bit PCM at 24 kHz, `store: false`), with the key in `x-goog-api-key`,
  follows no redirect, and reads the last `model_output` audio part (raw
  PCM or WAV). A phrase fitted faster before the next one is sped up on the
  phone (`Tempo`, Media3's Sonic), never asked for again; then the shared
  phrase fit and AAC file (`SpokenVoices`). A per-minute limit (429) or a
  busy server is waited out up to four times: as long as Google asks
  (Retry-After or RetryInfo, a second more, at most 90 s), or 10, 20, 40 and
  60 s when it does not say, with up to a second of jitter, and at most
  five minutes in all for one voice item; the voice status
  counts the wait down (`VoiceWaits`, `VoiceWork.Voicing.waitS`) and Stop
  ends it. A key Google refuses (401, 403), a used-up day (429
  `quota_exceeded`, or a quota named per day, with the next midnight Pacific
  time as `VoiceTrouble.resetsAtMs`), used-up prepaid credit (402), words
  Google will not say (its blocked codes), no connection and a slow answer
  each end the job with their own `VoiceFailure.Reason`, which
  `VoiceTrouble.why` turns into a plain message with Try again. Finding a recording's words still
  uses the pack's recognizer on the phone, and recording never waits on the
  network. `GeminiVoiceDeviceTest` runs the real pipeline and export against
  `FakeGeminiServer` (an in-process connection: no test reaches Google, and
  no key is real), and takes its screens with `-e geminishots <prefix>`.
- **Voice pack download** (cm-voice-pack-download). The internet is used
  for this and for Gemini voices only. Download in the pack dialog starts the unique
  `VoicePackDownloadWorker` (WorkManager, a `dataSync` foreground worker
  that needs a connection, with a notification and Cancel), so it goes on
  while the user edits or leaves the editor. It fetches the files this phone
  needs: `voices.zip`, the engine for its processor type, and the words
  file of the language in use ("Language", English unless Hindi was
  chosen); the other language's file comes later, the same way, if its
  words are to be found. `PackDownloader`, one of the three classes allowed
  to use the network (with `GeminiSpeech` and `HelpBrowser`), opens only `https://raw.githubusercontent.com/itsluminous/ClearMovie/<commit>/voice-packs/<folder>/<file>`
  at the commit pinned in `VoicePackSource` (so a later push cannot change
  the bytes), follows no redirect, takes no more than the listed size, and
  resumes a part on disk with a Range request. A dropped connection is
  tried again after 2, 5 and 10 s (a try that got bytes starts the count
  again), a lost connection pauses the worker until WorkManager runs it
  again, and Cancel stops it before the next file. Each finished file goes to
  `VoicePackStore.addDownloaded`, which works out its SHA-256 and unzips it
  only if it is the file the app's own manifest lists (a manifest is never
  fetched), then deletes the zip; a mismatch is downloaded once more from
  the start, and a match without room to unpack it is kept for Try again. Before downloading, the dialog checks free space (everything
  unpacked, the largest zip and 50 MB), and warns on mobile data or without
  a connection. Parts live in `filesDir/voice-pack/v1/.download/`; Cancel
  and Settings' Remove delete them, once the worker has stopped
  (`VoicePackDownloadWorker.active`), so a stopping worker cannot add a
  file back into a removed pack. The network security config
  (`res/xml/network_security_config.xml`) allows no plain HTTP and trusts
  only `raw.githubusercontent.com`, `generativelanguage.googleapis.com` and
  `itsluminous.github.io` (the in-app help, below).
  `NetworkUseConventionTest` fails the build if any other source uses
  networking APIs, a networking library is added, or `GeminiSpeech` or
  `HelpPages` names any address but its own; `scripts/verify-release-apks.sh` checks the
  release APK's exact permissions, its network security config, that every
  network call in its code is the downloader's, the Gemini client's, the
  help's web view's or a known library method the app never reaches, and (`scripts/check-native-network.py`) that no native library
  in the APK or the pack's engines imports socket, name lookup or TLS
  functions, since native code is not bound by the network security config.
- **In-app help.** Home's "?" (left of Settings) and the editor's More
  options > Help open `HelpRoute`, a web view of the help the website
  publishes from `help/` (help/README.md), at
  `https://itsluminous.github.io/ClearMovie/help/index.html?lang=<language>&app=1`
  (the editor's opens its chapter, `arrange.html`); `app=1` makes the page
  leave out its own title and heading link buttons, which repeat the
  screen's top bar. The language is the one
  the app's screens show, mapped to `en`, `hi` or `hi-Latn`
  (`HelpPages.language`); a language picked in the help's own menu lasts until
  the app's language changes. A web view does not obey the network security
  config's trust anchors, so `HelpBrowser` holds the line itself: JavaScript
  and DOM storage on (the help's search and language menu) but no JavaScript
  bridge, no file or content access, no geolocation or mixed content, no
  `WebChromeClient` (so no permission, file or window requests) and no
  download listener; `shouldOverrideUrlLoading` keeps only the help's own
  pages inside (`HelpPages.isHelp`: https, exactly that host, a plain path in
  `/ClearMovie/help/`), opens another https link the reader tapped in the
  browser and drops the rest (http, `intent:`, `javascript:`, redirects away);
  `shouldInterceptRequest` (and a service worker client, for a service
  worker's own requests) answers every request outside the help's folder
  with an empty 403. The pages' own Content-Security-Policy allows only their
  own files, which also covers what the web view does not report to either
  client (subresource redirects, WebSockets, connection hints). Safe Browsing is off and the manifest opts out of the web view's
  metrics, so the view sends nothing to Google. When a page can't be opened
  (no internet, an HTTP or certificate error, a redirect away from the help,
  or a renderer that stopped), the screen shows its own message with Try
  again instead of the error page.
  Back goes back in the help's history, then leaves the screen; the history
  survives a rotation (`WebView.saveState`).
- **Fit with blur.** The export blurs the background with a separable
  Gaussian at an eighth of the window (`BlurPasses`, two passes before
  `PlacementEffect`'s own), from every frame of a video; the preview draws the
  picture shrunk and stretched behind the fitted one. For a video it takes
  that picture from the player's own surface (`TextureView.getBitmap` at a
  small size, about 15 times a second while playing, and for 3 s after a
  stopped seek; shrunk off the main thread and redrawn only when it changes),
  so the background follows the video as the export's does (cm-fit-type).
  After a new item or a stopped seek a read counts only once the surface's
  timestamp has moved, so its last picture of an earlier moment is never
  taken; until then the background is the item's first frame.

## Persistence

**Projects.** `ClearMovieDatabase` (Room, `clearmovie.db`) keeps each project
as one row: the whole model as `ProjectCodec` JSON plus its id, name, preset
and times. Schemas are exported to `app/schemas/`; every version step needs a
migration in `ClearMovieDatabase.MIGRATIONS` and there is no destructive
fallback. A model schema bump (a new `ProjectMigrations` step) is applied when
a project is opened and the row is saved back; a row from a newer app, or one
that cannot be read, is never overwritten.

**Autosave.** The editor changes the open project through
`ProjectRepository.update`. Writes are debounced (500 ms, at most 2 s apart
while edits continue), each in one transaction, so a kill mid-write leaves
the previous row. `AutosaveGuard` writes on `ProcessLifecycleOwner` ON_STOP
(before any low-memory kill) and from the crash handler, which waits at most
1.5 s. A failed write (a full phone) keeps the edit and sets `saveFailed`.
A draft has no name; **Save** names it in place.

**Recovery.** The session row names the project open in the editor and when
the user last saw it there (opened, or the app went to the background). At
launch, a session left behind by a kill reopens the editor at that project
with no question; "We brought back your last video" shows only when it has
edits newer than that time. A session naming an unreadable project starts at
Home. After a crash the launch starts at Home too (cm-crash-after-media-pick):
the crash handler keeps the crash in `CrashLog` (`noBackupFilesDir/crash`,
the app and phone, the time and the trace, its start and end when it is
long) with a mark, and the next process clears the session in
`Application.onCreate`, before a screen or a share asks which video is open,
taking the mark only once that worked (`launchDecision` opens Home while it
is there). So a video whose editor crashes on opening is not reopened at
every launch; its edits were written and it stays in My videos. Any uncaught
crash does this, not only one in the editor. Settings > About then shows
Share crash details (only for a crash kept by this version, by version code), which sends the text
through the share sheet: the app has no internet permission, so nothing
leaves the phone unless the user shares it. The timeline lays out
with the stored zoom fitted to the current length (`TimelineZoom.forLayout`):
the zoom kept while the editor waits for its project is fit all of an empty
video, and 0.0.5 drew a long video's rows at that scale in the frame the
project arrived, too wide to lay out.

**Presets.** `PresetStore` offers only stored definitions: the presets the
user made, and on an install made before cm-home-presets the Event frame,
which `seedOnce` stores once (the app was updated rather than newly
installed, or the preset has files or videos) as an ordinary preset the user
can edit or delete; `filesDir/presets-seeded` records that this was decided,
so a deleted preset never comes back. A new install starts with none. A video
made from a preset the app ships, on an install with no copy of it, reads
the app's own definition, which is never put back on the list. The user's
own `preset.json` may only replace a preset with the id of one the app
ships; it is size-limited, strict UTF-8, parsed by `PresetParser` and
re-checked every time it is read. Each slot's file (intro, frame, ending) is copied into
`filesDir/presets/<id>/` with its SHA-256, size, length and loudness
(`LoudnessMeter`, BS.1770). Launch checks are cheap (the file exists with its
size); before an export a file modified after it was bound is hashed again.
The frame is sampled at 10, 50 and 90 % of its length with the stream's own
YUV matrix (`YuvFrameDecoder`); if the window's green is more than Delta E 6
from the preset's key colour (a chat app re-encoded it), the binding keys out
the measured green instead.

**Gallery media.** `MediaAccess.plan` resolves each picked or shared link
(`MediaResolver`): a MediaStore item stays a link; a local Photo Picker id, a
media document (`MediaStore.getMediaUri`, Android 10-11) or another app's
file with the same name and size (and capture date when several match) is
replaced by its MediaStore link when the app has full access. Either way the
link is kept only for an image or a video: photo and video access does not let
the app read music or a sound later (the Files app's Audio view hands out such
documents), so those go on to the next steps. Otherwise a
link whose read grant can be persisted is kept with that grant (Android caps
these, so the app stops 16 short and copies instead, and gives a grant back
when no project uses it); anything else is copied while the grant lasts. The
copy budget asks before an intake copies more than 1 GB or leaves under 2 GB
free. `MediaCopier` writes `<name>.part`, syncs and renames, and a cancelled
or failed copy leaves no file. Names on disk come from `SafeFileName` (a
random prefix, an ASCII stem, an extension from the MIME type) and every path
is checked to stay in its folder. `MediaAccess.check` marks clips whose media
is gone (`MISSING`) or unreadable (`NO_ACCESS`); the timeline draws either in
the error colour with no picture, its bar starts with Replace, and an export
waits until it is replaced or taken out. Under partial access (Android 14+) the
Photo Picker still offers every photo and video, and what is picked is kept by
a persisted grant (copied only past the grant cap above, or when a provider
refuses the grant); the copy question offers Allow all photos when a big copy
is needed. A MediaStore link kept under full access stops opening when access
is lowered or turned off: the editor then shows a note above the rows, "ClearMovie
can't see all your photos", with the number of such items and Allow all photos
(Open Settings once Android won't ask again), and the export says the same
instead of "moved or deleted" (`noAccessNote`, `ExportBlock.NO_ACCESS`).

**Files.** `filesDir/projects/<id>/media/` (copies), `filesDir/presets/<id>/`
(preset files), `cacheDir/thumbs/`. Deleting a project removes its row, its own
folder and thumbnail (`AppFiles.deleteProjectFiles`, which never follows a link)
and the link permissions no other project uses; gallery items, exported videos
and preset files are never in that folder, so they stay. Leftover `.part` files and unreferenced
preset files older than an hour are removed at launch. Settings -> Storage
reads `StorageUsage`.

DataStore Preferences holds the settings, and whether the app has asked for
photo and video access (`MediaPermissions` turns that and Android's answers
into `MediaAccessState`).

## Build and release

See [building.md](building.md) and [release-signing.md](release-signing.md):
one APK for every processor type with `versionCode = base × 10`, and the CI
workflow `.github/workflows/android.yml` with `check`, `instrumented`
(API 29 and 36 emulators) and `release` jobs, plus a tag-only `publish` job.
