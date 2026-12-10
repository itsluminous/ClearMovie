package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertWithMessage

/** Small builders for model tests. Ids are readable and deterministic. */
object Fixtures {
    val PROJECT_ID = ProjectId("p1")

    fun media(name: String): MediaRef = MediaRef.Store("content://media/external/images/media/$name")

    fun photo(
        id: String,
        ms: Long = 3000,
        pip: PipPlacement? = null,
    ) = PhotoClip(ClipId(id), media(id), ms, pip = pip)

    fun video(
        id: String,
        ms: Long = 4000,
        pip: PipPlacement? = null,
    ) = VideoClip(ClipId(id), media(id), sourceDurationMs = ms, pip = pip)

    fun text(
        id: String,
        start: Long,
        ms: Long = 2000,
    ) = TextClip(ClipId(id), start, ms, "caption $id")

    fun overlay(
        id: String,
        start: Long,
        ms: Long = 2000,
    ) = OverlayClip(ClipId(id), media(id), start, ms, sourceDurationMs = ms, repeat = false)

    fun audio(
        id: String,
        start: Long,
        ms: Long = 2000,
    ) = AudioClip(ClipId(id), media(id), start, ms, sourceDurationMs = ms)

    /** The bundled generic preset's shape, built in code. */
    val preset: Preset =
        Preset(
            id = PresetId("event-frame"),
            displayNameRes = "preset_event_frame_name",
            intro = IntroSpec,
            ending = EndingSpec(EndingKind.AUDIO),
            frame =
                FrameSpec(
                    key = KeySpec(ArgbColor(0xFF00D922), 0.18, 0.08),
                    contentRect = NormRect(0.0094, 0.0222, 0.9813, 0.7741),
                ),
            effects = EffectDefaults(AnimKind.KEN_BURNS_IN, Transition(TransitionKind.CROSSFADE, 600), AnimKind.FADE_IN),
        )

    val presetMedia = PresetMedia(introMs = 6500, frameMs = 304_000, endingMs = 6000)

    /** [preset] with a video ending in place of the spoken one: MAIN ends with it, and the frame stops before it. */
    val videoEndingPreset: Preset = preset.copy(ending = EndingSpec(EndingKind.VIDEO))

    /**
     * The preset project: Text, Frame (which plays its own sound,
     * cm-frame-item-controls), MAIN (the intro), Closing (the spoken ending,
     * pinned to the end of the video).
     * Track ids are t1.., clip ids c1.. (see [ids]).
     */
    fun presetProject(ids: IdSource = SequentialIds("x")): Project = ProjectFactory.fromPreset(PROJECT_ID, preset, presetMedia, ids)

    /** The project of [videoEndingPreset]: Text, Frame, MAIN (intro, ending). */
    fun videoEndingProject(ids: IdSource = SequentialIds("x")): Project =
        ProjectFactory.fromPreset(PROJECT_ID, videoEndingPreset, presetMedia, ids)

    /**
     * [presetProject] as 0.0.7 to 0.0.10 made it (cm-frame-item-controls): the preset frame's sound as a frame music
     * row of its own, just before the closing message, following the frame's span. As an older project reads when
     * its row could not move onto the frame, the frame row is muted, so the sound plays once.
     */
    fun legacyPresetProject(ids: IdSource = SequentialIds("x")): Project = presetProject(ids).withFrameMusicRow()

    /** [this] with a frame music row playing its preset frame's sound, as before cm-frame-item-controls (see [legacyPresetProject]). */
    fun Project.withFrameMusicRow(
        rowId: String = "frame-music",
        clipId: String = "frame-music-1",
    ): Project {
        val frameRow = tracks.single { it.presetRole == PresetRole.FRAME }
        val frame = frameRow.clips.single() as OverlayClip
        val music =
            AudioClip(
                ClipId(clipId),
                frame.media,
                frame.startMs,
                frame.durationMs,
                frame.sourceDurationMs,
                repeat = frame.repeat,
                volumeDb = FrameMusic.DEFAULT_GAIN_DB,
                anchor = frame.anchor,
            )
        val row = Track(TrackId(rowId), TrackType.AUDIO, listOf(music), audioRole = AudioRole.MUSIC, presetRole = PresetRole.FRAME_MUSIC)
        val at = tracks.indexOfFirst { it.presetRole == PresetRole.CLOSING_MESSAGE }.takeIf { it >= 0 } ?: tracks.size
        val screen = tracks.map { if (it.id == frameRow.id) it.copy(muted = true) else it }.toMutableList().apply { add(at, row) }
        return copy(tracks = screen).normalized().assertValid()
    }

    /** A blank project (Text row and MAIN) with [clips] on MAIN. */
    fun blankWith(
        vararg clips: MainClip,
        ids: IdSource = SequentialIds("t"),
    ): Project = ProjectFactory.blank(PROJECT_ID, ids).addToMain(clips.toList(), ids = ids)

    fun Project.trackOfType(
        type: TrackType,
        n: Int = 0,
    ): Track = tracks.filter { it.type == type }[n]

    fun Project.byRole(role: PresetRole): Track = tracks.single { it.presetRole == role }

    fun Project.mainIds(): List<String> = main.clips.map { it.id.value }

    fun Project.assertValid(): Project {
        assertWithMessage("violations").that(validate()).isEmpty()
        return this
    }

    /**
     * The ids [SequentialIds] gives with the numbers in [skip] left out: the
     * factory once asked for ids it no longer does, so an older golden file,
     * read the new way, is [richProject] built with the ids it handed out
     * then.
     */
    fun skippingIds(
        prefix: String,
        skip: Set<Int>,
    ): IdSource {
        val inner = SequentialIds(prefix)
        var n = 0
        return IdSource {
            while (++n in skip) inner.next()
            inner.next()
        }
    }

    /**
     * The ids of the golden files from before cm-ending-audio (schemas 1 to
     * 9): a spoken ending also put a held frame on MAIN, which took the
     * second id, and the frame music row took the seventh and eighth (its
     * item and the row) until cm-frame-item-controls.
     */
    fun legacyIds(prefix: String): IdSource = skippingIds(prefix, setOf(2, 7, 8))

    /** The ids of the schema 10 golden file: its frame music row took the sixth and seventh (cm-frame-item-controls). */
    fun v10Ids(prefix: String): IdSource = skippingIds(prefix, setOf(6, 7))

    /**
     * A project that uses every clip kind, media reference, anchor and
     * optional field at least once: the source of the golden fixture
     * `fixtures/project/rich-v16.json`. With [legacy] its ids are the ones
     * the golden files of schemas 1 to 9 have ([legacyIds]); [ids] gives
     * others (the schema 10 file's, [v10Ids]). With [frameControls] (only
     * schemas 11 and later have them, cm-frame-item-controls) the user's frame
     * is trimmed, sped up, turned, given fades and split, so the second part
     * starts part way into its repeat. With [pipSpot] (only schemas 12 and
     * later have it, cm-pip-touch) the picture in picture was dragged off its
     * corner; with [pipSideBySide] (only schemas 13 and later have it,
     * cm-split-screen) its row is a Two pictures row, and it shares the
     * picture on the left. With [pipShape] (only schemas 14 and later have
     * it, cm-pip-shapes) it is a cloud, its rectangle's way kept as portrait,
     * waiting for when it is a small picture again. With [placed] (only
     * schemas 15 and later have it, cm-place-others) a video on MAIN is zoomed and moved
     * in its picture area, and the user's frame is made smaller and moved.
     * With [repeat] (only schema 16 has it, cm-more-animations) the card
     * swivels in again and again.
     */
    fun richProject(
        legacy: Boolean = false,
        ids: IdSource = if (legacy) legacyIds("g") else SequentialIds("g"),
        frameControls: Boolean = !legacy,
        pipSpot: Boolean = !legacy,
        pipSideBySide: Boolean = !legacy,
        pipShape: Boolean = !legacy,
        placed: Boolean = !legacy,
        repeat: Boolean = !legacy,
    ): Project {
        val pipRow = TrackId("pip")
        val overlayRow = TrackId("overlay")
        val voiceRow = TrackId("voice")
        val copied = MediaRef.Copied("shared/clip_0001.mp4")
        return presetProject(ids)
            .rename("Family day")
            .addToMain(
                listOf(
                    PhotoClip(ClipId("photo1"), media("photo1"), 4000, rotation = Rotation.R90, fit = Fit.FIT_BLUR),
                    VideoClip(ClipId("video1"), copied, 12_000, trimStartMs = 1000, trimEndMs = 9000, speed = Speed.X1_5, volumeDb = -3.5),
                    CardClip(ClipId("card1"), 3000, ArgbColor.parse("#202040")!!, text = "Thank you"),
                    VideoClip(ClipId("video2"), media("video2"), 5000, fit = Fit.FIT_BARS),
                    VideoClip(ClipId("video3"), media("video3"), 2000, loops = 3),
                ),
                ids = ids,
            ).setTransition(ClipId("photo1"), Transition(TransitionKind.CROSSFADE, 800))
            .setTransition(ClipId("card1"), Transition(TransitionKind.SLIDE_LEFT, 600))
            .setAnimation(ClipId("photo1"), AnimSlot.DURING, Anim(AnimKind.KEN_BURNS_IN, seed = 7))
            .setAnimation(ClipId("video2"), AnimSlot.END, Anim(AnimKind.FADE_OUT, 700))
            .splitClip(ClipId("video2"), 4000, ClipId("video2b"))
            .addCaptionFor(ClipId("photo1"), "Welcome", ids)
            .addText("Line one\nLine two", 12_000, 2500, ids)
            .let { p ->
                val caption =
                    p.tracks
                        .flatMap { it.clips }
                        .first { it is TextClip }
                        .id
                p
                    .setCaptionStyle(caption, CaptionStyleOverride(sizePx = 72, align = TextAlign.START, clearBackground = true))
                    .setAnimation(caption, AnimSlot.START, Anim(AnimKind.POP, 400))
            }.addRow(TrackType.VISUAL, id = pipRow)
            .addToTrack(pipRow, photo("pip1", 2500, PipPlacement(Corner.BOTTOM_LEFT, 0.3)), 8000, ids)
            .addRow(TrackType.OVERLAY, id = overlayRow)
            .addToTrack(
                overlayRow,
                OverlayClip(ClipId("sparkle"), MediaRef.Copied("sparkle.mp4"), 0, 3000, 1500, KeySpec(ArgbColor(0xFF00FF00), 0.2, 0.1)),
                10_000,
                ids,
            ).addRow(TrackType.AUDIO, AudioRole.VOICE, id = voiceRow)
            .addToTrack(voiceRow, AudioClip(ClipId("hello"), media("hello"), 0, 2000, 2500, fadeInMs = 200, fadeOutMs = 300), 9000, ids)
            // Under the photos and videos, as the stored fixtures have it (a new picture-in-picture row starts on
            // top, cm-pip-row-on-top).
            .sendToBottom(pipRow)
            .moveRow(voiceRow, 0)
            .let { p ->
                if (!frameControls) {
                    p
                } else {
                    val sparkle = ClipId("sparkle")
                    p
                        .trimFrame(sparkle, 100, 1400)
                        .setFrameSpeed(sparkle, Speed.X2)
                        .rotate(sparkle)
                        .setAudioFades(sparkle, 200, 300)
                        .splitClip(sparkle, 1000, ClipId("sparkle2"))
                }
            }.let { p -> if (pipSpot) p.setPip(ClipId("pip1"), PipPlacement(Corner.BOTTOM_LEFT, 0.3, Spot(0.25, 0.6))) else p }
            .let { p ->
                // Shaped first (cm-pip-shapes), so the shape waits through the Two pictures row below.
                val shaped =
                    if (!pipShape) {
                        p
                    } else {
                        val pip = (p.requireClip(ClipId("pip1")) as MediaClip).pip!!
                        p.setPip(ClipId("pip1"), pip.copy(shape = PipShape.CLOUD, orientation = PipOrientation.PORTRAIT))
                    }
                if (!pipSideBySide) {
                    shaped
                } else {
                    // Its row shares the picture with the main row: the picture keeps its small place for later.
                    val shared =
                        shaped
                            .copy(
                                tracks =
                                    shaped.tracks.map {
                                        if (it.id ==
                                            pipRow
                                        ) {
                                            it.copy(sideBySide = true)
                                        } else {
                                            it
                                        }
                                    },
                            ).normalized()
                    val pip = checkNotNull((shared.requireClip(ClipId("pip1")) as MediaClip).pip)
                    shared.setPip(ClipId("pip1"), pip.copy(sideBySide = SideBySide(SplitSide.LEFT, 0.4)))
                }
            }.let { p ->
                if (!placed) {
                    p
                } else {
                    p
                        .setView(ClipId("video1"), PictureView(1.5, Spot(0.25, 1.0)))
                        .setFramePlace(ClipId("sparkle"), FramePlace(0.6, Spot(1.0, 0.0)))
                }
            }.let { p ->
                if (repeat) p.setAnimation(ClipId("card1"), AnimSlot.START, Anim(AnimKind.SWIVEL, 600, repeat = AnimRepeat(2000))) else p
            }.assertValid()
    }

    /**
     * [richProject] as schema 1 stored it (`rich-v1.json`): before captions
     * could be attached, "Welcome" was a free caption over photo1's whole slot.
     */
    fun richProjectV1(): Project {
        val p = richProject(legacy = true)
        return p.copy(
            tracks =
                p.tracks.map { t ->
                    t.copy(
                        clips =
                            t.clips.map {
                                if (it is TextClip &&
                                    it.text == "Welcome"
                                ) {
                                    it.copy(startMs = 6500, durationMs = 4000, attachedTo = null)
                                } else {
                                    it
                                }
                            },
                    )
                },
        )
    }
}
