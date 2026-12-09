package com.itsluminous.clearmovie.domain.model

// The editing operations (ROADMAP cm-model, ARCHITECTURE sections 6 and 11.6).
// Each one is pure: it returns a new, normalised project and leaves the
// receiver alone. An operation the UI should never offer (a clip that is not
// there, a photo trimmed like a video) throws IllegalArgumentException;
// ProjectEditor then keeps the project unchanged. Operations that create
// rows or clips take their ids from an IdSource.

/** Which side of an item a "+" inserts on. */
enum class Side { BEFORE, AFTER }

// ---------------------------------------------------------------- MAIN row

/**
 * Adds photos, videos or cards to MAIN at content position [index] (0 is
 * just after the intro), or before the ending when [index] is null. This is
 * what the Photo Picker and a share do.
 */
fun Project.addToMain(
    clips: List<MainClip>,
    index: Int? = null,
    ids: IdSource = RandomIds,
): Project {
    clips.forEach { requireContentClip(it) }
    require(clips.map { it.id }.toSet().size == clips.size && clips.none { clip(it.id) != null }) { "Clip id already used" }
    val current = main.clips
    val firstContent = if (current.firstOrNull() is IntroClip) 1 else 0
    val lastContent = if (current.lastOrNull() is EndingClip) current.lastIndex else current.size
    val at =
        if (index ==
            null
        ) {
            lastContent
        } else {
            (firstContent + index).also { require(it in firstContent..lastContent) { "No such place" } }
        }
    val placed = current.toMutableList().apply { addAll(at, clips.map { it.withStartMs(0) }) }
    return withTrackClips(main.id, placed).normalized()
}

/** A caption's or card's text must pass [TextRules.isValidText] before it goes in. */
private fun requireUsableText(clip: Clip) {
    val text =
        when (clip) {
            is TextClip -> clip.text
            is CardClip -> clip.text
            else -> null
        }
    require(text == null || TextRules.isValidText(text)) { "That text can't be used" }
}

private fun requireContentClip(clip: Clip) {
    require(
        clip is PhotoClip || clip is VideoClip || clip is CardClip,
    ) { "Only photos, videos and cards go between the intro and the ending" }
    require(clip !is MediaClip || clip.pip == null) { "A MAIN item has no picture-in-picture placement" }
    requireUsableText(clip)
}

/**
 * Moves a MAIN content clip to content position [toIndex] (0 is just after
 * the intro). The moved clip loses the transition it owned; the clip that
 * used to lead into it keeps its own, which now leads to its new neighbour
 * (section 6.4).
 */
fun Project.moveMainClip(
    clipId: ClipId,
    toIndex: Int,
): Project {
    val clips = main.clips
    val from = clips.indexOfFirst { it.id == clipId }
    require(from >= 0) { "No such clip on the MAIN row" }
    val clip = clips[from] as MainClip
    requireContentClip(clip)
    val firstContent = if (clips.first() is IntroClip) 1 else 0
    val lastContent = if (clips.last() is EndingClip) clips.lastIndex - 1 else clips.lastIndex
    val to = firstContent + toIndex
    require(to in firstContent..lastContent) { "No such place" }
    if (to == from) return this
    val moved = clips.toMutableList().apply { removeAt(from) }
    moved.add(to, clip.withTransition(null))
    return withTrackClips(main.id, moved).normalized()
}

// ---------------------------------------------------------------- insert

/**
 * Inserts [clip] before or after the item [anchorClipId] on row [trackId]
 * (section 11.6):
 * - On MAIN it goes exactly before or after the item and every later clip
 *   moves later.
 * - On any other row it is placed at the boundary: before an item it ends
 *   where that item starts (never before 0), after an item it starts where the
 *   item ends. If that would overlap another clip on the row, it goes on the
 *   highest free row of the same type, or on a new row.
 */
fun Project.insertAt(
    trackId: TrackId,
    anchorClipId: ClipId,
    side: Side,
    clip: Clip,
    ids: IdSource = RandomIds,
): Project {
    val track = requireTrack(trackId)
    val anchor = requireNotNull(track.clips.firstOrNull { it.id == anchorClipId }) { "No such item on that row" }
    require(clip(clip.id) == null) { "Clip id already used" }
    if (track.type == TrackType.MAIN) {
        require(clip is MainClip) { "That item does not go on the MAIN row" }
        requireContentClip(clip)
        require(!(anchor is IntroClip && side == Side.BEFORE)) { "Nothing goes before the intro" }
        require(!(anchor is EndingClip && side == Side.AFTER)) { "Nothing goes after the ending" }
        val at = track.clips.indexOf(anchor) + if (side == Side.AFTER) 1 else 0
        val placed = track.clips.toMutableList().apply { add(at, clip.withStartMs(0)) }
        return withTrackClips(trackId, placed).normalized()
    }
    require(track.accepts(clip)) { "That item does not go on this row" }
    requireUsableText(clip)
    val start =
        when (side) {
            Side.BEFORE -> (anchor.startMs - clip.durationMs).coerceAtLeast(0)
            Side.AFTER -> anchor.endMs
        }
    return placeTimed(clip.withStartMs(start), preferred = trackId, role = track.audioRole, ids = ids).first.normalized()
}

/**
 * Adds a timed clip (with its start time set) by the section 6.1 rule: on the
 * highest free row of its type (for sound, of [role]), or on a new row.
 * "Add text", "Add music or voice", "Add overlay" and "Add picture in
 * picture" all use it.
 */
fun Project.addTimedClip(
    clip: Clip,
    role: AudioRole? = null,
    ids: IdSource = RandomIds,
): Project {
    require(clip(clip.id) == null) { "Clip id already used" }
    val type = clip.timedTrackType()
    require(Track(TrackId("probe"), type).accepts(clip)) { "That item does not go on that kind of row" }
    require((type == TrackType.AUDIO) == (role != null)) { "Sound needs a role, other items none" }
    requireUsableText(clip)
    return placeTimed(clip, preferred = null, role = role, ids = ids).first.normalized()
}

/** "Add text": a caption from [startMs] lasting [durationMs], on the highest free text row (section 6.1). */
fun Project.addText(
    text: String,
    startMs: Long,
    durationMs: Long = Limits.DEFAULT_TEXT_MS,
    ids: IdSource = RandomIds,
): Project = addTimedClip(TextClip(ids.clipId(), startMs, durationMs, text), ids = ids)

/**
 * "Add caption" on a photo or video, on MAIN or a picture-in-picture row: a
 * caption attached to that item, covering it whole (see [CaptionAttachment]),
 * on the highest free text row or a new one. [style] is the user's changes
 * to the preset style, if any.
 */
fun Project.addCaptionFor(
    itemId: ClipId,
    text: String,
    ids: IdSource = RandomIds,
    captionId: ClipId = ids.clipId(),
    style: CaptionStyleOverride = CaptionStyleOverride.NONE,
): Project {
    val (start, end) = requireNotNull(attachSpan(itemId)) { "Only a photo or video takes a caption" }
    val caption = TextClip(captionId, start, end - start, text, style, attachedTo = CaptionAttachment(itemId))
    return addTimedClip(caption, ids = ids)
}

/**
 * Puts a timed clip on a chosen row at [startMs] ("Add here" on a row). If
 * that row is busy then, it falls back to the section 6.1 rule.
 */
fun Project.addToTrack(
    trackId: TrackId,
    clip: Clip,
    startMs: Long,
    ids: IdSource = RandomIds,
): Project {
    val track = requireTrack(trackId)
    require(track.type.isTimed) { "Use addToMain for the MAIN row" }
    require(track.accepts(clip)) { "That item does not go on this row" }
    require(clip(clip.id) == null) { "Clip id already used" }
    requireUsableText(clip)
    return placeTimed(clip.withStartMs(startMs), preferred = trackId, role = track.audioRole, ids = ids).first.normalized()
}

// ---------------------------------------------------------------- delete and move

/**
 * Deletes a clip. A row left empty is removed in the same step, except MAIN
 * (section 6.1). Deleting the preset frame, or a part of it, deletes that
 * frame, and its row with its last one (cm-frame-item-controls; Undo brings
 * them back, and Show frame is the switch that only hides it). Deleting the
 * intro or ending skips it for this video; for a spoken ending that is
 * deleting the closing message (Skip on it).
 */
fun Project.deleteClip(clipId: ClipId): Project {
    val track = requireNotNull(trackOf(clipId)) { "No such clip" }
    val clip = requireClip(clipId)
    // The preset's frame (or a part of it) goes; with its last part, its row (cm-frame-item-controls).
    if (track.presetRole == PresetRole.FRAME) return withoutPresetFrame(track, clipId)
    // A photo's or video's captions go with it, in the same step (undo brings both back).
    val captioned = if (clip is MediaClip) withoutCaptionsOf(setOf(clipId)) else this
    val home = captioned.requireTrack(track.id)
    return captioned.withTrackClips(home.id, home.clips.filterNot { it.id == clipId }).afterRemovingFrom(home.id).normalized()
}

/** Removes row [trackId] if an edit just emptied it (the preset frame row too); never MAIN. */
private fun Project.afterRemovingFrom(trackId: TrackId): Project {
    val track = track(trackId) ?: return this
    if (track.clips.isNotEmpty() || track.type == TrackType.MAIN) return this
    return if (track.isRemovable) {
        dropTrack(trackId)
    } else {
        copy(
            tracks =
                tracks.map {
                    if (it.id ==
                        trackId
                    ) {
                        it.copy(enabled = false)
                    } else {
                        it
                    }
                },
        )
    }
}

private fun Project.dropTrack(trackId: TrackId): Project =
    copy(
        tracks = tracks.filterNot { it.id == trackId },
        stacking =
            stacking - trackId,
    )

/**
 * Moves a timed clip in time and, optionally, to another row of the same
 * type. When the target row is busy at that time, the clip goes on a new row
 * of that type (section 6.1). A row left empty is removed. A clip on a row
 * the preset manages (the frame, its music) moves only in time, on its own
 * row, and moving it by hand detaches it from the span it followed. The
 * closing message is never moved: it stays at the end of the video.
 */
fun Project.moveClip(
    clipId: ClipId,
    startMs: Long,
    targetTrackId: TrackId? = null,
    ids: IdSource = RandomIds,
): Project {
    val source = requireNotNull(trackOf(clipId)) { "No such clip" }
    require(source.type.isTimed) { "Use moveMainClip on the MAIN row" }
    require(!requireClip(clipId).isPinnedToEnd) { "The closing message stays at the end of the video" }
    val target = requireTrack(targetTrackId ?: source.id)
    require(target.type == source.type) { "A clip moves only to a row of the same kind" }
    require(source.type != TrackType.AUDIO || target.audioRole == source.audioRole) { "Sound moves only to a row of the same kind" }
    val clip = placedByHand(requireClip(clipId).detached(), startMs)
    if (source.presetRole != null) {
        require(target.id == source.id) { "This item stays on its own row" }
        require(startMs >= 0) { "A clip can't start before the video" }
        return withTrackClips(source.id, source.clips.map { if (it.id == clipId) clip else it }).normalized()
    }
    val without = withTrackClips(source.id, source.clips.filterNot { it.id == clipId })
    val (placed, landed) = without.placeTimed(clip, preferred = target.id, role = source.audioRole, ids = ids, allowExisting = false)
    val cleaned = if (landed == source.id) placed else placed.afterRemovingFrom(source.id)
    return cleaned.normalized()
}

/**
 * "Move to another row" with **A new row**: the timed clip keeps its time
 * and goes on a new row of its type (for sound, of its role), at that type's
 * default screen and stacking positions. Its old row goes if it is left
 * empty. A clip on a row the preset manages stays where it is.
 */
fun Project.moveClipToNewRow(
    clipId: ClipId,
    ids: IdSource = RandomIds,
): Project {
    val source = requireNotNull(trackOf(clipId)) { "No such clip" }
    require(source.type.isTimed) { "Photos and videos on the main row stay on it" }
    require(source.presetRole == null) { "This item stays on its own row" }
    val clip = requireClip(clipId).detached()
    val without = withTrackClips(source.id, source.clips.filterNot { it.id == clipId })
    val (placed, _) = without.placeTimed(clip, preferred = null, role = source.audioRole, ids = ids, allowExisting = false)
    return placed.afterRemovingFrom(source.id).normalized()
}

/**
 * "Earlier" and "Later" on a timed clip: moves it by [deltaMs] on its own
 * row, stopping at the start and end of the video and at its neighbours, so
 * it never jumps to another row or out of the video. Refused when it can't move that way at all.
 */
fun Project.nudgeClip(
    clipId: ClipId,
    deltaMs: Long,
): Project {
    val track = requireNotNull(trackOf(clipId)) { "No such clip" }
    require(track.type.isTimed) { "Use moveMainClip on the MAIN row" }
    require(deltaMs != 0L) { "No move" }
    require(!requireClip(clipId).isPinnedToEnd) { "The closing message stays at the end of the video" }
    val target = requireNotNull(nudgedStart(clipId, deltaMs)) { "No room to move that way" }
    val clip = placedByHand(requireClip(clipId).detached(), target)
    return withTrackClips(track.id, track.clips.map { if (it.id == clipId) clip else it }).normalized()
}

/** Where [nudgeClip] would put the clip's start, or null when it can't move that way. */
fun Project.nudgedStart(
    clipId: ClipId,
    deltaMs: Long,
): Long? {
    val track = trackOf(clipId) ?: return null
    if (!track.type.isTimed || deltaMs == 0L) return null
    val clip = requireClip(clipId)
    if (clip.isPinnedToEnd) return null
    val others = track.clips.filter { it.id != clipId && it.durationMs > 0 }
    val target =
        if (deltaMs < 0) {
            val floor = others.filter { it.endMs <= clip.startMs }.maxOfOrNull { it.endMs } ?: 0L
            (clip.startMs + deltaMs).coerceAtLeast(floor)
        } else {
            // Never past its next neighbour, nor past the end of the video, where it would not be seen.
            val ceiling = others.filter { it.startMs >= clip.endMs }.minOfOrNull { it.startMs } ?: totalDurationMs()
            (clip.startMs + deltaMs).coerceAtMost(ceiling - clip.durationMs)
        }
    // A move only ever goes the way asked: "Later" never ends up earlier (a video that got shorter, say).
    val forward = deltaMs > 0
    return target.takeIf { it >= 0 && if (forward) it > clip.startMs else it < clip.startMs }
}

/** [clip] moved to [startMs] by hand; an attached caption stays on its item while it starts inside it. */
private fun Project.placedByHand(
    clip: Clip,
    startMs: Long,
): Clip = if (clip is TextClip) reattached(clip, startMs, clip.wantedMs) else clip.withStartMs(startMs)

/** The clip with its span anchor removed: the user has taken control of its timing. */
private fun Clip.detached(): Clip =
    when (this) {
        is OverlayClip -> copy(anchor = null, detachedStartOffsetMs = null, detachedEndOffsetMs = null)
        is AudioClip -> copy(anchor = null, detachedStartOffsetMs = null, detachedEndOffsetMs = null)
        else -> this
    }

// ---------------------------------------------------------------- rows

/** "Add row": an empty row of [type], at the default screen and stacking positions for that type. */
fun Project.addRow(
    type: TrackType,
    role: AudioRole? = null,
    id: TrackId = RandomIds.trackId(),
): Project {
    require(type != TrackType.MAIN) { "A project has one MAIN row" }
    require((type == TrackType.AUDIO) == (role != null)) { "Sound rows need a role, other rows none" }
    return withNewTrack(Track(id = id, type = type, audioRole = role))
}

/**
 * "Add row" for photos and videos that share the picture with the main row's while both play (cm-split-screen): a
 * picture-in-picture row whose items are drawn side by side with them ([Track.sharesPicture]).
 */
fun Project.addSideBySideRow(id: TrackId = RandomIds.trackId()): Project =
    withNewTrack(Track(id = id, type = TrackType.VISUAL, sideBySide = true))

/**
 * "Remove row", with its clips. MAIN and the preset frame row can't be removed this way (Show frame switches the
 * preset frame off; deleting its last part removes its row, cm-frame-item-controls).
 */
fun Project.removeRow(trackId: TrackId): Project {
    val track = requireTrack(trackId)
    require(track.isRemovable) { "This row can't be removed" }
    // The captions of its photos and videos go with them.
    val captioned =
        withoutCaptionsOf(
            track.clips
                .filterIsInstance<MediaClip>()
                .map { it.id }
                .toSet(),
        )
    return captioned.dropTrack(trackId).normalized()
}

/** Moves a row on screen to [toIndex]. The stacking order, and so the video, is unchanged. */
fun Project.moveRow(
    trackId: TrackId,
    toIndex: Int,
): Project {
    val from = tracks.indexOfFirst { it.id == trackId }
    require(from >= 0) { "No such row" }
    require(toIndex in tracks.indices) { "No such place" }
    if (from == toIndex) return this
    val moved = tracks.toMutableList().apply { add(toIndex, removeAt(from)) }
    return copy(tracks = moved)
}

/** Switches a row on or off (the preset frame's On/Off). */
fun Project.setTrackEnabled(
    trackId: TrackId,
    enabled: Boolean,
): Project = updateTrack(trackId) { it.copy(enabled = enabled) }

/** Mutes or unmutes a row's sound. */
fun Project.setTrackMuted(
    trackId: TrackId,
    muted: Boolean,
): Project = updateTrack(trackId) { it.copy(muted = muted) }

/**
 * Lower for talk on a MUSIC row, a frame row for its frames' own sound (cm-frame-audio), or a photo-and-video row
 * for its videos' own sound (cm-voice-ducking): whether it is lowered under the rows above it ([SoundRank]).
 */
fun Project.setLowerWhenTalking(
    trackId: TrackId,
    lower: Boolean,
): Project =
    updateTrack(trackId) {
        require(it.isLoweredForTalk) { "Only music, frame and photo-and-video rows are lowered" }
        it.copy(lowerWhenTalking = lower)
    }

/**
 * The "Lower for talk" popup on a row [Track.isLoweredForTalk] allows:
 * whether its sound is lowered under the rows above it ([SoundRank]),
 * and to what level ([levelDb], from
 * [Limits.MIN_VOLUME_DB], silent, to 0 dB, not lowered). A null level keeps
 * the project's own levels.
 */
fun Project.setTalkLowering(
    trackId: TrackId,
    lower: Boolean,
    levelDb: Double?,
): Project {
    require(levelDb == null || (levelDb.isFinite() && levelDb in Limits.MIN_VOLUME_DB..0.0)) { "Level out of range" }
    return updateTrack(trackId) {
        require(it.isLoweredForTalk) { "Only music, frame and photo-and-video rows are lowered" }
        it.copy(lowerWhenTalking = lower, lowerToDb = levelDb)
    }
}

private fun Project.updateTrack(
    trackId: TrackId,
    change: (Track) -> Track,
): Project {
    requireTrack(trackId)
    return copy(tracks = tracks.map { if (it.id == trackId) change(it) else it })
}

// ---------------------------------------------------------------- stacking (section 6.2)

/** "Show on top". Changes the stacking order only. */
fun Project.bringToTop(trackId: TrackId): Project = restack(trackId) { _, size -> size - 1 }

/** "Bring forward": one step up the stack. */
fun Project.bringForward(trackId: TrackId): Project = restack(trackId) { i, size -> minOf(i + 1, size - 1) }

/** "Send backward": one step down the stack. */
fun Project.sendBackward(trackId: TrackId): Project = restack(trackId) { i, _ -> maxOf(i - 1, 0) }

/** "Show at bottom". */
fun Project.sendToBottom(trackId: TrackId): Project = restack(trackId) { _, _ -> 0 }

private fun Project.restack(
    trackId: TrackId,
    to: (index: Int, size: Int) -> Int,
): Project {
    val from = stacking.indexOf(trackId)
    require(from >= 0) { "Only picture rows have a stacking position" }
    val target = to(from, stacking.size)
    if (target == from) return this
    return copy(stacking = stacking.toMutableList().apply { add(target, removeAt(from)) })
}

// ---------------------------------------------------------------- per-clip edits

/**
 * Replaces one clip through [change]. The changed clip must still suit its
 * row and, on a timed row, must not overlap its neighbours.
 */
private fun Project.updateClip(
    clipId: ClipId,
    change: (Clip) -> Clip,
): Project {
    val track = requireNotNull(trackOf(clipId)) { "No such clip" }
    val changed = change(requireClip(clipId))
    require(changed.id == clipId) { "A clip keeps its id" }
    require(track.accepts(changed)) { "That change does not suit this row" }
    if (track.type.isTimed) {
        require(changed.startMs >= 0) { "A clip can't start before the video" }
        require(track.isFree(changed.startMs, changed.endMs, except = clipId)) { "That would overlap another item on this row" }
    }
    return withTrackClips(track.id, track.clips.map { if (it.id == clipId) changed else it }).normalized()
}

private inline fun <reified T : Clip> Project.updateTyped(
    clipId: ClipId,
    what: String,
    crossinline change: (T) -> Clip,
): Project =
    updateClip(clipId) {
        require(it is T) { "Only $what can do that" }
        change(it)
    }

/** Trims a video to [startMs]..[endMs] of its source. */
fun Project.trimVideo(
    clipId: ClipId,
    startMs: Long,
    endMs: Long,
): Project =
    updateTyped<VideoClip>(clipId, "videos") {
        requireTrim(startMs, endMs, it.sourceDurationMs)
        it.copy(trimStartMs = startMs, trimEndMs = endMs).requireSensibleLength()
    }

/**
 * Trims a sound to [startMs]..[endMs] of its source; its length follows unless it repeats. The closing message stays
 * pinned to the end of the video; any other anchored sound becomes the user's own.
 */
fun Project.trimAudio(
    clipId: ClipId,
    startMs: Long,
    endMs: Long,
): Project =
    updateTyped<AudioClip>(clipId, "sounds") {
        requireTrim(startMs, endMs, it.sourceDurationMs)
        val length = if (it.repeat) it.durationMs else endMs - startMs
        it.copy(
            trimStartMs = startMs,
            trimEndMs = endMs,
            durationMs = length,
            anchor = it.anchor.takeIf { a -> a == SpanAnchor.Ending },
            detachedStartOffsetMs = null,
            detachedEndOffsetMs = null,
        )
    }

private fun requireTrim(
    startMs: Long,
    endMs: Long,
    sourceMs: Long,
) {
    require(startMs >= 0 && endMs <= sourceMs) { "Trim is outside the media" }
    require(endMs - startMs >= Limits.MIN_CLIP_MS) { "Too short" }
}

/** Speed for a video (section 6.3: 0.25x to 4x, pitch kept). */
fun Project.setSpeed(
    clipId: ClipId,
    speed: Speed,
): Project = updateTyped<VideoClip>(clipId, "videos") { it.copy(speed = speed).requireSensibleLength() }

/** Loop: play the trimmed range [loops] times. */
fun Project.setLoops(
    clipId: ClipId,
    loops: Int,
): Project {
    require(loops in 1..Limits.MAX_LOOPS) { "Loops out of range" }
    return updateTyped<VideoClip>(clipId, "videos") { it.copy(loops = loops).requireSensibleLength() }
}

private fun VideoClip.requireSensibleLength(): VideoClip {
    require(durationMs in Limits.MIN_CLIP_MS..Limits.MAX_MEDIA_MS) { "Length out of range" }
    return this
}

/** How long a photo, or a text or colour card, is shown. */
fun Project.setPhotoDuration(
    clipId: ClipId,
    durationMs: Long,
): Project {
    require(durationMs in Limits.MIN_CLIP_MS..Limits.MAX_MEDIA_MS) { "Duration out of range" }
    return updateClip(clipId) {
        when (it) {
            is PhotoClip -> it.copy(durationMs = durationMs)
            is CardClip -> it.copy(durationMs = durationMs)
            else -> throw IllegalArgumentException("Only photos and cards have a duration")
        }
    }
}

/** A quarter turn clockwise: a photo, a video or a frame (cm-frame-item-controls). */
fun Project.rotate(clipId: ClipId): Project =
    updateClip(clipId) {
        when (it) {
            is MediaClip -> it.withRotation(it.rotation.next())
            is OverlayClip -> it.copy(rotation = it.rotation.next())
            else -> throw IllegalArgumentException("Only photos, videos and frames turn")
        }
    }

/** Fill and crop, fit with a blurred background, or fit with bars (R11). */
fun Project.setFit(
    clipId: ClipId,
    fit: Fit,
): Project = updateTyped<MediaClip>(clipId, "photos and videos") { it.withFit(fit) }

/** Picture-in-picture corner or place (cm-pip-touch), and size, or its share of the picture side by side (cm-split-screen). */
fun Project.setPip(
    clipId: ClipId,
    pip: PipPlacement,
): Project {
    require(pip.scale in PipPlacement.MIN_SCALE..PipPlacement.MAX_SCALE) { "Size out of range" }
    require(pip.spot?.isValid != false) { "Place out of range" }
    require(pip.sideBySide?.isValid != false) { "Share out of range" }
    return updateTyped<MediaClip>(clipId, "photos and videos") {
        require(it.pip != null) { "Only picture-in-picture items have a placement" }
        it.withPip(pip)
    }
}

/**
 * How a MAIN photo or video is zoomed and moved in its picture area (cm-place-others); a plain view is stored as
 * none, so the item is exactly as before.
 */
fun Project.setView(
    clipId: ClipId,
    view: PictureView?,
): Project {
    require(view?.isValid != false) { "Zoom or place out of range" }
    require(main.clips.any { it.id == clipId }) { "Only photos and videos on the main row are zoomed this way" }
    return updateTyped<MediaClip>(clipId, "photos and videos") { it.withView(view?.takeUnless { v -> v.isPlain }) }
}

/** Volume of a video's own sound, of a sound clip, or of a frame video's own sound (cm-frame-audio). */
fun Project.setVolume(
    clipId: ClipId,
    volumeDb: Double,
): Project {
    require(volumeDb.isFinite() && volumeDb in Limits.MIN_VOLUME_DB..Limits.MAX_VOLUME_DB) { "Volume out of range" }
    return updateClip(clipId) {
        when (it) {
            is VideoClip -> it.copy(volumeDb = volumeDb)
            is AudioClip -> it.copy(volumeDb = volumeDb)
            is OverlayClip -> it.copy(volumeDb = volumeDb)
            else -> throw IllegalArgumentException("Only videos, sounds and frames have a volume")
        }
    }
}

/**
 * Whether each video's file has a sound track ([answers], by file), kept on
 * every video of that file that has no answer yet (cm-frame-audio). Not an
 * edit the user makes: the editor keeps it without an undo step.
 */
fun Project.withVideoSound(answers: Map<MediaRef, Boolean>): Project =
    copy(
        tracks =
            tracks.map { t ->
                if (t.clips.none { it is VideoClip && it.hasSound == null && it.media in answers }) {
                    t
                } else {
                    t.copy(
                        clips =
                            t.clips.map {
                                if (it is VideoClip &&
                                    it.hasSound == null
                                ) {
                                    answers[it.media]?.let { a -> it.copy(hasSound = a) } ?: it
                                } else {
                                    it
                                }
                            },
                    )
                }
            },
    )

/**
 * The measured loudness [lufs] of [media]'s sound, kept on every frame that
 * plays it and has none yet (cm-frame-audio). Not an edit the user makes:
 * the editor keeps it without an undo step.
 */
fun Project.withFrameLoudness(
    media: MediaRef,
    lufs: Double,
): Project {
    require(lufs.isFinite() && lufs in Limits.MIN_LUFS..Limits.MAX_LUFS) { "Loudness out of range" }
    return copy(
        tracks =
            tracks.map { t ->
                if (t.type != TrackType.OVERLAY || t.clips.none { it is OverlayClip && it.media == media && it.soundLufs == null }) {
                    t
                } else {
                    t.copy(
                        clips =
                            t.clips.map {
                                if (it is OverlayClip && it.media == media &&
                                    it.soundLufs == null
                                ) {
                                    it.copy(soundLufs = lufs)
                                } else {
                                    it
                                }
                            },
                    )
                }
            },
    )
}

/**
 * A frame's look (cm-frame-area): the colour keyed out of it ([key]) and
 * where photos and videos go while it shows ([area], in units of the
 * frame's picture; null on the preset frame for the preset's own window).
 */
fun Project.setFrameLook(
    clipId: ClipId,
    key: KeySpec,
    area: NormRect?,
): Project {
    require(key.tolerance in 0.0..1.0 && key.softness in 0.0..1.0) { "Key out of range" }
    require(area == null || KeyMath.isUsableArea(area)) { "Picture area out of range" }
    return updateTyped<OverlayClip>(clipId, "frames") { it.copy(key = key, area = area) }
}

/** Fade in and out on a sound clip, or on a frame's sound (cm-frame-item-controls); together they fit inside it. */
fun Project.setAudioFades(
    clipId: ClipId,
    fadeInMs: Long,
    fadeOutMs: Long,
): Project =
    updateClip(clipId) {
        require(fadeInMs >= 0 && fadeOutMs >= 0 && fadeInMs + fadeOutMs <= it.durationMs) { "Fades don't fit" }
        when (it) {
            is AudioClip -> it.copy(fadeInMs = fadeInMs, fadeOutMs = fadeOutMs)
            is OverlayClip -> it.copy(fadeInMs = fadeInMs, fadeOutMs = fadeOutMs)
            else -> throw IllegalArgumentException("Only sounds and frames have fades")
        }
    }

/** Changes a caption's or card's text. */
fun Project.setText(
    clipId: ClipId,
    text: String,
): Project {
    require(TextRules.isValidText(text)) { "That text can't be used" }
    return updateClip(clipId) {
        when (it) {
            is TextClip -> it.copy(text = text)
            is CardClip -> it.copy(text = text)
            else -> throw IllegalArgumentException("Only captions and cards have text")
        }
    }
}

/** "Show from/to" for a caption. */
fun Project.setTextTiming(
    clipId: ClipId,
    startMs: Long,
    durationMs: Long,
): Project {
    require(durationMs >= Limits.MIN_CLIP_MS) { "Too short" }
    return updateTyped<TextClip>(clipId, "captions") { reattached(it, startMs, durationMs) }
}

/** Overrides parts of a caption's or card's preset style; [CaptionStyleOverride.NONE] is **Reset to preset**. */
fun Project.setCaptionStyle(
    clipId: ClipId,
    style: CaptionStyleOverride,
): Project =
    updateClip(clipId) {
        when (it) {
            is TextClip -> it.copy(style = style)
            is CardClip -> it.copy(style = style)
            else -> throw IllegalArgumentException("Only captions and cards have a style")
        }
    }

/** **Reset to preset** for a caption or card style. */
fun Project.resetCaptionStyle(clipId: ClipId): Project = setCaptionStyle(clipId, CaptionStyleOverride.NONE)

/** Names the project; null makes it a draft again. */
fun Project.rename(name: String?): Project {
    val trimmed = name?.trim()
    require(trimmed == null || TextRules.isValidName(trimmed)) { "That name can't be used" }
    return copy(name = trimmed)
}

// ---------------------------------------------------------------- split and join (section 6.3)

/**
 * Splits a video or a sound [atMs] into its own timeline length, on any row
 * (cm-split-all-audio-video): two items on the same row that together play
 * exactly what it played. Video halves share a split group and have
 * adjacent trims; the second half keeps the transition to the old
 * neighbour, with none between the halves; the first keeps the start
 * animation, the second the end one, and both the during one. A sound's
 * first part keeps its fade-in and the second its fade-out (a cut never falls
 * inside a fade, so each plays as it did); both parts of a voice item keep its
 * voice and the file made for it. A frame splits as [splitFrame] says
 * (cm-frame-item-controls). Refused where [splitRange] has no cut: a looped
 * video, a repeating or anchored sound, an item on a row the preset manages
 * other than a frame, or a cut too close to an edge or inside a fade.
 */
fun Project.splitClip(
    clipId: ClipId,
    atMs: Long,
    newId: ClipId = RandomIds.clipId(),
): Project {
    val track = requireNotNull(trackOf(clipId)) { "No such clip" }
    val clip = requireClip(clipId)
    require(!clip.isPinnedToEnd) { "The closing message stays whole at the end of the video" }
    require(clip is VideoClip || clip is AudioClip || clip is OverlayClip) { "Only videos, sounds and frames can be split" }
    require(clip !is VideoClip || clip.loops == 1) { "Turn loop off before splitting" }
    require(clip(newId) == null) { "Clip id already used" }
    val range = requireNotNull(splitRange(clipId)) { "This item can't be split" }
    require(atMs in range) { "Too close to the edge" }
    val (first, second) =
        when (clip) {
            is VideoClip -> splitVideo(clip, atMs, newId, track.type.isTimed)
            is AudioClip -> splitSound(clip, atMs, newId)
            is OverlayClip -> splitFrame(clip, atMs, newId)
            else -> error("unreachable")
        }
    val index = track.clips.indexOfFirst { it.id == clipId }
    val clips =
        track.clips
            .toMutableList()
            .apply { set(index, first) }
            .apply { add(index + 1, second) }
    return withTrackClips(track.id, clips).captionsAfterSplit(clipId, newId).normalized()
}

/**
 * Where [clipId] can be cut, in timeline ms from its start, or null when it
 * can't be split: only videos, sounds and frames split, each part at least
 * [Limits.MIN_CLIP_MS] long (in the file too, for a video at another speed),
 * and a sound's cut outside its fades, which have no way to start or end
 * part way up. A looped video, a sound that repeats or follows the video (an
 * older project's frame music, the closing message) and any other item on a
 * row the preset manages have none; a frame, the preset's too, has one
 * whether it repeats or not ([frameSplitRange], cm-frame-item-controls).
 */
fun Project.splitRange(clipId: ClipId): LongRange? {
    val track = trackOf(clipId) ?: return null
    val clip = clip(clipId)
    // A frame splits on any frame row, the preset's too (cm-frame-item-controls).
    if (clip is OverlayClip) return clip.frameSplitRange()
    if (track.presetRole != null) return null
    return when (clip) {
        is VideoClip -> {
            if (clip.loops != 1) return null
            // A cut is a whole step of the speed fraction in the file, so the first cut is that far in.
            val min = Limits.MIN_CLIP_MS * clip.speed.denominator
            val max = clip.durationMs - min
            (min..max).takeIf { max >= min && videoCut(clip, min) != null && videoCut(clip, max) != null }
        }

        is AudioClip -> {
            if (clip.repeat || clip.anchor != null) return null
            val min = maxOf(Limits.MIN_CLIP_MS, clip.fadeInMs)
            val max = minOf(clip.durationMs - Limits.MIN_CLIP_MS, clip.durationMs - clip.fadeOutMs)
            (min..max).takeIf { max >= min }
        }

        else -> {
            null
        }
    }
}

/**
 * The cut in a video's file for a split [atMs] into it, rounded down to a
 * whole step of the speed fraction so the two halves add up to exactly the
 * original length; null when a half would be too short.
 */
private fun videoCut(
    clip: VideoClip,
    atMs: Long,
): Long? {
    val sourceIn = clip.speed.sourceMs(atMs).let { it - it % clip.speed.numerator }
    val cut = clip.trimStartMs + sourceIn
    val firstMs = clip.speed.timelineMs(sourceIn)
    val secondMs = clip.durationMs - firstMs
    val ok =
        firstMs >= Limits.MIN_CLIP_MS && secondMs >= Limits.MIN_CLIP_MS &&
            sourceIn >= Limits.MIN_CLIP_MS && clip.trimEndMs - cut >= Limits.MIN_CLIP_MS
    return cut.takeIf { ok }
}

private fun splitVideo(
    clip: VideoClip,
    atMs: Long,
    newId: ClipId,
    timed: Boolean,
): Pair<VideoClip, VideoClip> {
    val cut = requireNotNull(videoCut(clip, atMs)) { "Too close to the edge" }
    val group = clip.splitGroup ?: clip.id.value
    val a = clip.animations
    val first =
        clip.copy(
            trimEndMs = cut,
            splitGroup = group,
            transitionToNext = null,
            animations = a.copy(end = null),
        )
    val second =
        clip.copy(
            id = newId,
            trimStartMs = cut,
            splitGroup = group,
            startMs = if (timed) clip.startMs + first.durationMs else 0,
            animations = a.copy(start = null),
        )
    return first to second
}

/**
 * A sound cut [atMs] into it ([splitRange] keeps the cut outside its fades):
 * the first part plays up to the cut, with the fade-in, and the second from
 * the cut on, with the fade-out. Both parts of a voice item keep its voice
 * and the file made for it, as long as its recording, so each plays its own
 * stretch of it. Spoken words ([VoiceOver.phrases], at times in the
 * recording) stay with both parts, as they do with a trimmed item, so a
 * voice made again for either part says each word where it was. Typed words
 * are the item's own and are said again from its start, so each part keeps
 * the words heard in it: those that start in it, and for the second part the
 * one still being said at the cut (a phrase lasts until the next starts).
 */
private fun splitSound(
    clip: AudioClip,
    atMs: Long,
    newId: ClipId,
): Pair<AudioClip, AudioClip> {
    val cut = clip.trimStartMs + atMs
    val secondMs = clip.durationMs - atMs
    val over = clip.voiceOver
    val first =
        clip.copy(
            trimEndMs = cut,
            durationMs = atMs,
            fadeOutMs = 0,
            voiceOver = over?.typedPart(clip.sourceDurationMs, keepFirst = true) { start, _ -> start < cut },
        )
    val second =
        clip.copy(
            id = newId,
            startMs = clip.startMs + atMs,
            durationMs = secondMs,
            trimStartMs = cut,
            fadeInMs = 0,
            voiceOver = over?.typedPart(clip.sourceDurationMs) { _, end -> end > cut },
        )
    return first to second
}

/**
 * A typed item's words that [keep] says are heard in a split part, given each
 * phrase's start and end (the next phrase's start, or [fileMs] for the last);
 * spoken words stay whole. A first part cut before its first word
 * ([keepFirst]) keeps that word, so it still has words to say in another
 * voice (a typed item can't go back to a recording).
 */
private fun VoiceOver.typedPart(
    fileMs: Long,
    keepFirst: Boolean = false,
    keep: (start: Long, end: Long) -> Boolean,
): VoiceOver {
    if (source != WordsSource.TYPED) return this
    val kept = phrases.filterIndexed { i, p -> keep(p.startMs, phrases.getOrNull(i + 1)?.startMs ?: fileMs) }
    return copy(phrases = if (kept.isEmpty() && keepFirst) phrases.take(1) else kept)
}

/**
 * Joins two halves of a split back into one clip. They must be neighbours on
 * the same row, from the same split, with continuous trims, the same speed
 * and no loop. The inner transition goes; the joined clip keeps the second
 * half's transition to the next clip.
 */
fun Project.joinClips(
    firstId: ClipId,
    secondId: ClipId,
): Project {
    require(canJoin(firstId, secondId)) { "Those clips can't be joined" }
    val track = trackOf(firstId)!!
    val first = requireClip(firstId) as VideoClip
    val second = requireClip(secondId) as VideoClip
    val joined =
        first.copy(
            trimEndMs = second.trimEndMs,
            transitionToNext = second.transitionToNext,
            animations = first.animations.copy(end = second.animations.end),
        )
    val clips = track.clips.filterNot { it.id == secondId }.map { if (it.id == firstId) joined else it }
    return captionsBeforeJoin(firstId, secondId).withTrackClips(track.id, clips).normalized()
}

/** Whether "Join" is offered for these two clips (section 11.2). */
fun Project.canJoin(
    firstId: ClipId,
    secondId: ClipId,
): Boolean {
    val track = trackOf(firstId) ?: return false
    if (trackOf(secondId)?.id != track.id) return false
    val first = clip(firstId) as? VideoClip ?: return false
    val second = clip(secondId) as? VideoClip ?: return false
    val i = track.clips.indexOf(first)
    val neighbours = track.clips.getOrNull(i + 1) == second && (!track.type.isTimed || second.startMs == first.endMs)
    return neighbours &&
        isContinuousSplit(first, second) &&
        first.speed == second.speed &&
        first.loops == 1 &&
        second.loops == 1
}

// ---------------------------------------------------------------- transitions and animations (section 6.4)

/**
 * Sets the transition from MAIN clip [clipId] into the next one; null or NONE
 * removes it. It is fitted to the two clips (at most half the shorter one).
 * Changing one junction ends **Apply to all**.
 */
fun Project.setTransition(
    clipId: ClipId,
    transition: Transition?,
): Project {
    val clips = main.clips
    val i = clips.indexOfFirst { it.id == clipId }
    require(i >= 0) { "Transitions are between MAIN items" }
    require(i < clips.lastIndex) { "The last item has nothing to lead into" }
    val wanted = transition?.takeUnless { it.kind == TransitionKind.NONE }
    wanted?.let { require(it.durationMs in Transition.MIN_MS..Transition.MAX_MS) { "Length out of range" } }
    val changed = clips.mapIndexed { j, c -> if (j == i) (c as MainClip).withTransition(wanted) else c }
    val forAll = transitionForAll?.takeIf { it == wanted }
    return withTrackClips(main.id, changed).copy(transitionForAll = forAll).normalized()
}

/** **Apply to all**: the same transition on every MAIN junction, as one edit. Null or NONE removes them all. */
fun Project.applyTransitionToAll(transition: Transition?): Project {
    val wanted = transition?.takeUnless { it.kind == TransitionKind.NONE }
    wanted?.let { require(it.durationMs in Transition.MIN_MS..Transition.MAX_MS) { "Length out of range" } }
    val cleared = withTrackClips(main.id, main.clips.map { (it as MainClip).withTransition(null) })
    return cleared.copy(transitionForAll = wanted).normalized()
}

/**
 * Sets or clears ([anim] null) one of a clip's animations. Sounds have none;
 * Ken Burns is for photos, Pop, Bounce and Pulse for captions and cards, and
 * each kind goes only in its own slot. Only a START animation may repeat.
 */
fun Project.setAnimation(
    clipId: ClipId,
    slot: AnimSlot,
    anim: Anim?,
): Project =
    updateClip(clipId) { clip ->
        require(clip !is AudioClip) { "Sounds have fades, not animations" }
        if (anim != null) {
            require(slot in anim.kind.slots) { "That animation goes in another slot" }
            require(anim.kind.allowedOn(clip)) { "That animation is for another kind of item" }
            require(anim.durationMs in Anim.MIN_MS..Anim.MAX_MS) { "Length out of range" }
            anim.repeat?.let { r ->
                require(slot == AnimSlot.START) { "Only a start animation repeats" }
                require(r.holdMs in AnimRepeat.MIN_HOLD_MS..AnimRepeat.MAX_HOLD_MS) { "Wait out of range" }
            }
        }
        clip.withAnimations(clip.animations.with(slot, anim))
    }

// ---------------------------------------------------------------- duplicate and replace (section 11.2)

/**
 * "Duplicate": a copy of a MAIN photo, video or card right after it. The
 * copy takes over the transition to the next item (as the second half of a
 * split does), the original keeps none, and the copy belongs to no split.
 */
fun Project.duplicateClip(
    clipId: ClipId,
    newId: ClipId = RandomIds.clipId(),
): Project {
    val clips = main.clips
    val i = clips.indexOfFirst { it.id == clipId }
    require(i >= 0) { "No such clip on the MAIN row" }
    require(clip(newId) == null) { "Clip id already used" }
    val original = clips[i] as MainClip
    requireContentClip(original)
    val copy =
        when (original) {
            is VideoClip -> original.copy(id = newId, splitGroup = null)
            else -> original.withId(newId) as MainClip
        }
    val placed =
        clips.toMutableList().apply {
            set(i, original.withTransition(null))
            add(i + 1, copy)
        }
    return withTrackClips(main.id, placed).captionsForDuplicate(clipId, newId).normalized()
}

/**
 * "Replace" on a MAIN photo, video or card: [replacement] takes its place
 * and its id (so it stays selected), with the transition into the next item,
 * the fit, the zoom and place in its window and, for an item of the same kind, the animations. A photo's
 * length comes from the replacement; a video plays whole.
 */
fun Project.replaceMainItem(
    clipId: ClipId,
    replacement: MainClip,
): Project {
    val clips = main.clips
    val i = clips.indexOfFirst { it.id == clipId }
    require(i >= 0) { "No such clip on the MAIN row" }
    val old = clips[i] as MainClip
    requireContentClip(old)
    requireContentClip(replacement)
    var next = (replacement.withId(old.id) as MainClip).withTransition(old.transitionToNext)
    // Its fill or fit, and its zoom and place in the frame's window (cm-place-others), as a picture-in-picture item keeps
    // its corner and size: a zoom and place fit any picture, since they never show past its edge.
    if (old is MediaClip && next is MediaClip) next = next.withFit(old.fit).withView(old.view)
    if (old::class == next::class) next = next.withAnimations(old.animations) as MainClip
    val placed = clips.toMutableList().apply { set(i, next.withStartMs(0)) }
    return withTrackClips(main.id, placed).normalized()
}

/**
 * "Replace (this video only)" for the intro, a video ending or the closing
 * message (a spoken ending): plays [media], [durationMs] long, instead. The
 * closing message plays all of the new sound and stays pinned to the end of
 * the video, keeping its volume and fades.
 */
fun Project.replacePresetPart(
    clipId: ClipId,
    media: MediaRef,
    durationMs: Long,
): Project {
    require(media !is MediaRef.Preset) { "A replacement is the user's own file" }
    require(durationMs in Limits.MIN_CLIP_MS..Limits.MAX_MEDIA_MS) { "A replacement needs a usable length" }
    closingMessage()?.takeIf { it.id == clipId }?.let { closing ->
        val renewed = closing.copy(media = media, sourceDurationMs = durationMs, trimStartMs = 0, trimEndMs = durationMs, voiceOver = null)
        return updateClip(clipId) { renewed }
    }
    val clips = main.clips
    val i = clips.indexOfFirst { it.id == clipId }
    require(i >= 0) { "No such clip on the MAIN row" }
    val part = clips[i]
    val project =
        when (part) {
            is IntroClip -> {
                withTrackClips(
                    main.id,
                    clips.toMutableList().apply { set(i, part.copy(media = media, durationMs = durationMs)) },
                )
            }

            is EndingClip -> {
                withTrackClips(
                    main.id,
                    clips.toMutableList().apply { set(i, part.copy(media = media, durationMs = durationMs)) },
                )
            }

            else -> {
                throw IllegalArgumentException("Only the intro and the ending are replaced this way")
            }
        }
    return project.normalized()
}

/**
 * Replace on music or a sound on its own row (cm-music-access): the item plays [media], [sourceDurationMs] long,
 * where it is, with its volume, fades, repeat and row kept. Its trim is kept when the new file holds all of it, so
 * picking the same file again keeps everything, its changed voice too; a different, longer file plays the same
 * stretch. Otherwise it plays the new file from its start, and a changed voice, timed to the old trim, is dropped.
 * It never grows past its old end, so it can't run into the next item. The closing message has its own Replace
 * ([replacePresetPart]), and a preset's own sound (its frame music) is not replaced.
 */
fun Project.replaceSound(
    clipId: ClipId,
    media: MediaRef,
    sourceDurationMs: Long,
): Project {
    require(media !is MediaRef.Preset) { "A replacement is the user's own file" }
    require(sourceDurationMs in Limits.MIN_CLIP_MS..Limits.MAX_MEDIA_MS) { "A replacement needs a usable length" }
    require(closingMessage()?.id != clipId) { "The closing message is replaced as a preset part" }
    require(trackOf(clipId)?.presetRole == null) { "A preset's own sound stays the preset's" }
    val old = requireClip(clipId) as? AudioClip ?: throw IllegalArgumentException("Only music or a sound is replaced this way")
    val played = old.trimEndMs - old.trimStartMs
    val kept = old.trimStartMs + played <= sourceDurationMs
    val start = if (kept) old.trimStartMs else 0
    val end = minOf(sourceDurationMs, start + played)
    val length = if (old.repeat) old.durationMs else minOf(old.durationMs, end - start)
    // Fades keep their lengths when they still fit, and shrink together when the item got shorter.
    val fades = old.fadeInMs + old.fadeOutMs
    val scale = if (fades > length && fades > 0) length.toDouble() / fades else 1.0
    val renewed =
        old.copy(
            media = media,
            sourceDurationMs = sourceDurationMs,
            trimStartMs = start,
            trimEndMs = end,
            durationMs = length,
            fadeInMs = (old.fadeInMs * scale).toLong(),
            fadeOutMs = (old.fadeOutMs * scale).toLong(),
            voiceOver = old.voiceOver.takeIf { kept },
        )
    return updateClip(clipId) { renewed }
}

/**
 * Replace on a picture-in-picture photo or video (cm-music-access): [replacement] takes its place, keeping its id,
 * start, corner and size and fill or fit, and its rotation and animations when it is the same kind (a rotation fixes
 * one file's orientation). A photo keeps the old item's length. A video replacing a video keeps its trim, speed,
 * loops and volume when the new file holds the old trim, so picking the same file again keeps everything and a
 * different, longer file plays the same stretch; otherwise it plays from its start, at normal speed, for at most
 * the old length. It never grows past the old item's end, so it can't run into the next item.
 */
fun Project.replacePipItem(
    clipId: ClipId,
    replacement: MediaClip,
): Project {
    val old = requireClip(clipId) as? MediaClip ?: throw IllegalArgumentException("Only a photo or video is replaced this way")
    val pip = requireNotNull(old.pip) { "Only a picture-in-picture item is replaced this way" }
    require(replacement.media !is MediaRef.Preset) { "A replacement is the user's own file" }
    val span = old.durationMs
    val placed: MediaClip =
        when (replacement) {
            is PhotoClip -> {
                replacement.copy(durationMs = span.coerceIn(Limits.MIN_CLIP_MS, Limits.MAX_MEDIA_MS))
            }

            is VideoClip -> {
                val was = old as? VideoClip
                if (was != null && was.trimEndMs <= replacement.sourceDurationMs) {
                    replacement.copy(
                        trimStartMs = was.trimStartMs,
                        trimEndMs = was.trimEndMs,
                        speed = was.speed,
                        loops = was.loops,
                        splitGroup = null,
                        volumeDb = was.volumeDb,
                    )
                } else {
                    replacement.copy(
                        trimStartMs = 0,
                        trimEndMs = minOf(replacement.sourceDurationMs, span),
                        speed = Speed.X1,
                        loops = 1,
                        splitGroup = null,
                        volumeDb = was?.volumeDb ?: replacement.volumeDb,
                    )
                }
            }
        }
    var next = (placed.withId(old.id) as MediaClip).withPip(pip).withFit(old.fit)
    if (old::class == next::class) next = (next.withAnimations(old.animations) as MediaClip).withRotation(old.rotation)
    val renewed = next.withStartMs(old.startMs)
    return updateClip(clipId) { renewed }
}

/** The background colour of a text or colour card; it must be opaque, as a card fills the window. */
fun Project.setCardColor(
    clipId: ClipId,
    color: ArgbColor,
): Project {
    require(color.alpha == 0xFF) { "A card's colour is opaque" }
    return updateTyped<CardClip>(clipId, "cards") { it.copy(color = color) }
}
