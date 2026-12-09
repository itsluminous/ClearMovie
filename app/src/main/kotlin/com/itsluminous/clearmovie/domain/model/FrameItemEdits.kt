package com.itsluminous.clearmovie.domain.model

// A frame's own controls, as a video's (cm-frame-item-controls): Trim, Split, Rotate, Speed, Loop, Replace and
// Duplicate on the preset's frame and on a frame the user added. Each is one undo step. A frame keeps following the
// video (its anchor) through every one of them but Split, Duplicate and the moves, which give it times of its own.

/**
 * Trims frame [clipId] to [startMs]..[endMs] of its file (Trim): that part is what it plays, repeated with Loop on,
 * and once with it off, when its length is that part's at its speed (at most up to the next item on its row). A
 * repeating frame starts again from the start of its part. It keeps following the video, if it did.
 */
fun Project.trimFrame(
    clipId: ClipId,
    startMs: Long,
    endMs: Long,
): Project {
    val clip = requireFrame(clipId)
    require(startMs >= 0 && endMs <= clip.sourceDurationMs) { "Trim is outside the media" }
    require(endMs - startMs >= Limits.MIN_CLIP_MS) { "Too short" }
    val trimmed = clip.copy(trimStartMs = startMs, trimEndMs = endMs, phaseMs = 0)
    return updateFrame(clipId) { trimmed.copy(durationMs = lengthFor(trimmed, clip.durationMs)).requirePlayable() }
}

/**
 * Speed for a frame, picture and sound together. A repeating frame keeps its length (each pass is shorter or
 * longer); one played once lasts one pass at the new speed, at most up to the next item on its row.
 */
fun Project.setFrameSpeed(
    clipId: ClipId,
    speed: Speed,
): Project {
    val clip = requireFrame(clipId)
    val sped = clip.copy(speed = speed)
    return updateFrame(clipId) { sped.copy(durationMs = lengthFor(sped, clip.durationMs)).requirePlayable() }
}

/**
 * Loop on a frame: [on], its part repeats to fill its time (a frame that follows the video covers its whole span
 * again); off, it plays its part once, from where it shows now to the part's end, and is no longer than that. A frame
 * the user placed keeps its length when Loop goes on. Its part and where it starts in it are kept, so Loop on again
 * repeats what it did.
 */
fun Project.setFrameLoop(
    clipId: ClipId,
    on: Boolean,
): Project {
    val clip = requireFrame(clipId)
    if (clip.repeat == on) return this
    val changed =
        if (on) {
            clip.copy(repeat = true)
        } else {
            // It goes on showing what it showed at its start, to the end of its part.
            val once = clip.copy(repeat = false)
            once.copy(durationMs = minOf(clip.durationMs, once.onceMs)).requirePlayable()
        }
    return updateFrame(clipId) { changed }
}

/**
 * Replace on a frame: it plays [media], [sourceDurationMs] long, where it is, keeping its colour, picture area,
 * turn, volume, fades and Loop, and following the video if it did. Its trim and speed are kept when the new file
 * holds all of its part (so picking the same file again keeps everything); otherwise it plays the whole new file at
 * normal speed. Played once, it never grows past its old end. Its sound is measured again.
 */
fun Project.replaceFrame(
    clipId: ClipId,
    media: MediaRef,
    sourceDurationMs: Long,
): Project {
    require(media !is MediaRef.Preset) { "A replacement is the user's own file" }
    require(sourceDurationMs in Limits.MIN_CLIP_MS..Limits.MAX_MEDIA_MS) { "A replacement needs a usable length" }
    val old = requireFrame(clipId)
    val kept = old.trimEndMs <= sourceDurationMs
    val renewed =
        old.copy(
            media = media,
            sourceDurationMs = sourceDurationMs,
            trimStartMs = if (kept) old.trimStartMs else 0,
            trimEndMs = if (kept) old.trimEndMs else sourceDurationMs,
            speed = if (kept) old.speed else Speed.X1,
            phaseMs = if (kept) old.phaseMs else 0,
            soundLufs = null,
        )
    val length = if (renewed.repeat) old.durationMs else minOf(old.durationMs, renewed.onceMs)
    return updateFrame(clipId) { renewed.copy(durationMs = length).requirePlayable() }
}

/**
 * Where Duplicate puts a copy of frame [clipId]: right after it on its own row, as long as that leaves at least
 * [Limits.MIN_CLIP_MS] before the next item on the row and the end of the video; null when there is no such room
 * (a frame that runs to the end of the video, as the preset's does until it is trimmed or split).
 */
fun Project.duplicateFrameRoom(clipId: ClipId): LongRange? {
    val track = trackOf(clipId) ?: return null
    val clip = clip(clipId) as? OverlayClip ?: return null
    if (clip.durationMs <= 0) return null
    val next = track.clips.filter { it.id != clipId && it.durationMs > 0 && it.startMs >= clip.endMs }.minOfOrNull { it.startMs }
    val end = minOf(next ?: Long.MAX_VALUE, totalDurationMs())
    return (clip.endMs until end).takeIf { end - clip.endMs >= Limits.MIN_CLIP_MS }
}

/**
 * Duplicate on a frame: a copy right after it on its row ([duplicateFrameRoom]), as long as it is or as long as the
 * room there, showing what it shows, with its own times (it follows nothing).
 */
fun Project.duplicateFrame(
    clipId: ClipId,
    newId: ClipId = RandomIds.clipId(),
): Project {
    require(clip(newId) == null) { "Clip id already used" }
    val room = requireNotNull(duplicateFrameRoom(clipId)) { "No room after this frame" }
    val track = requireNotNull(trackOf(clipId))
    val clip = requireFrame(clipId)
    val copy =
        clip.copy(
            id = newId,
            startMs = room.first,
            durationMs = minOf(clip.durationMs, room.last + 1 - room.first),
            anchor = null,
            detachedStartOffsetMs = null,
            detachedEndOffsetMs = null,
        )
    return withTrackClips(track.id, (track.clips + copy).sortedBy { it.startMs }).normalized()
}

/**
 * Where a frame can be cut, in timeline ms from its start: each part at least [Limits.MIN_CLIP_MS] long (in its file
 * too, when it plays once), and the cut outside its sound's fades. Null when it can't be.
 */
internal fun OverlayClip.frameSplitRange(): LongRange? {
    if (durationMs <= 0) return null
    val min = maxOf(Limits.MIN_CLIP_MS * speed.denominator, fadeInMs)
    val max = minOf(durationMs - Limits.MIN_CLIP_MS * speed.denominator, durationMs - fadeOutMs)
    if (max < min) return null
    if (!repeat && (frameCut(min) == null || frameCut(max) == null)) return null
    return min..max
}

/**
 * The cut in the file of a frame played once, for a split [atMs] into it (from where it starts in its part), on a
 * whole step of its speed; null when a part would be too short.
 */
private fun OverlayClip.frameCut(atMs: Long): Long? {
    val sourceIn = speed.sourceMs(atMs).let { it - it % speed.numerator }
    val cut = trimStartMs + phaseMs + sourceIn
    return cut.takeIf { sourceIn >= Limits.MIN_CLIP_MS && trimEndMs - cut >= Limits.MIN_CLIP_MS }
}

/**
 * Frame [clip] cut [atMs] into it ([frameSplitRange]), on its own row: the two parts meet at the cut and together
 * show and play what it did. A repeating frame's second part carries on in its part where the first stopped
 * ([OverlayClip.phaseMs]); one played once has its file cut there. The first part keeps the sound's fade-in and the
 * second its fade-out. A frame that followed the video: the first part keeps its times, and the second still follows
 * the video's end, its start held at the cut's time from the video's start (so changing the intro later moves
 * neither part).
 */
internal fun Project.splitFrame(
    clip: OverlayClip,
    atMs: Long,
    newId: ClipId,
): Pair<OverlayClip, OverlayClip> {
    val cutAt = clip.startMs + atMs
    val anchor = clip.anchor as? SpanAnchor.Frame
    val secondFollows = anchor != null && clip.detachedEndOffsetMs == null
    val free = clip.copy(anchor = null, detachedStartOffsetMs = null, detachedEndOffsetMs = null)
    val first: OverlayClip
    val second: OverlayClip
    if (clip.repeat) {
        val firstSpeed = clip.speed.sourceMs(atMs)
        val phase = if (clip.partMs > 0) (clip.phaseMs + firstSpeed) % clip.partMs else 0L
        first = free.copy(durationMs = atMs, fadeOutMs = 0)
        second = free.copy(id = newId, startMs = cutAt, durationMs = clip.durationMs - atMs, phaseMs = phase, fadeInMs = 0)
    } else {
        val cut = requireNotNull(clip.frameCut(atMs)) { "Too close to the edge" }
        val firstMs = clip.speed.timelineMs(cut - clip.trimStartMs - clip.phaseMs)
        first = free.copy(trimEndMs = cut, durationMs = firstMs, fadeOutMs = 0)
        second =
            free.copy(
                id = newId,
                startMs = clip.startMs + firstMs,
                durationMs = clip.durationMs - firstMs,
                trimStartMs = cut,
                phaseMs = 0,
                fadeInMs = 0,
            )
    }
    // As a new frame taking over part of the preset frame does (addFrameFrom): the second part's start is held from
    // the video's start, so changing the intro afterwards moves neither part onto the other.
    val followed =
        if (secondFollows) {
            second.copy(anchor = anchor.copy(startAfterIntro = false), detachedStartOffsetMs = second.startMs.takeUnless { it == 0L })
        } else {
            second
        }
    return first to followed
}

/**
 * Deleting a frame of the preset's frame row: that frame goes. When it was the last one on the row, the row goes
 * too (Undo brings both back); its Show frame switch only hides it.
 */
internal fun Project.withoutPresetFrame(
    track: Track,
    clipId: ClipId,
): Project {
    val rest = track.clips.filterNot { it.id == clipId }
    if (rest.isNotEmpty()) return withTrackClips(track.id, rest).normalized()
    return copy(tracks = tracks.filterNot { it.id == track.id }, stacking = stacking - track.id).normalized()
}

/**
 * The length a frame changed in place takes: its own while it repeats; else its part once, up to the next item on
 * its row and the end of the video.
 */
private fun Project.lengthFor(
    changed: OverlayClip,
    wasMs: Long,
): Long {
    if (changed.repeat) return wasMs
    val track = trackOf(changed.id)
    val next =
        track
            ?.clips
            ?.filter {
                it.id != changed.id && it.durationMs > 0 && it.startMs >= changed.startMs + wasMs
            }?.minOfOrNull { it.startMs }
    // Never past the end of the video either (or its own end, where it already runs past it).
    val end = minOf(next ?: Long.MAX_VALUE, maxOf(totalDurationMs(), changed.startMs + wasMs))
    require(end - changed.startMs >= Limits.MIN_CLIP_MS) { "No room for it there" }
    return minOf(changed.onceMs, end - changed.startMs)
}

/**
 * A frame whose part, at its speed, is long enough to show: one played once is never under [Limits.MIN_CLIP_MS], and
 * one that repeats never needs [MAX_FRAME_COPIES] copies or more to fill its time (the export opens each one).
 */
private fun OverlayClip.requirePlayable(): OverlayClip {
    require(passMs >= 1 && onceMs >= 1 && (repeat || anchor != null || durationMs >= Limits.MIN_CLIP_MS)) { "Too short" }
    require(!repeat || durationMs / passMs < MAX_FRAME_COPIES) { "Too short to repeat over that long" }
    return this
}

/** As many copies of a repeating frame as the export takes in one row (RenderPlanBuilder.MAX_SEGMENTS_PER_LAYER). */
const val MAX_FRAME_COPIES = 2_000L

/** Room left under [MAX_FRAME_COPIES] for the gaps between a row's frames and for rounding. */
private const val COPY_MARGIN = 10L

/**
 * Whether [this] takes a frame row over the pieces the export can hold in one row (its frames' copies and the gaps
 * between them, [MAX_FRAME_COPIES]), where [before] had it under, or fewer pieces on it. The editors refuse such an
 * edit (adding photos under a frame that repeats a tiny part, Loop on, Duplicate, Split); a project already over it
 * still opens, and edits that don't grow that row still apply. The count is never under what the export builds.
 */
fun Project.growsFrameRowPastLimit(before: Project): Boolean {
    val was = before.framePieces()
    return framePieces().any { (row, n) -> n > MAX_FRAME_COPIES - COPY_MARGIN && n > (was[row] ?: 0L) }
}

/** Whether any frame row is over the limit (see [growsFrameRowPastLimit]). */
fun Project.framesOverCopyLimit(): Boolean = framePieces().values.any { it > MAX_FRAME_COPIES - COPY_MARGIN }

/** Each frame row's pieces in the export: its frames' copies and a gap before, between and after them. */
private fun Project.framePieces(): Map<TrackId, Long> =
    tracks
        .filter { it.type == TrackType.OVERLAY }
        .associate { t -> t.id to t.clips.filterIsInstance<OverlayClip>().sumOf { it.copyCount() } + t.clips.size + 1 }

/** How many copies of its part [this] plays: the first from where it starts, then whole passes (see RenderPlanBuilder). */
private fun OverlayClip.copyCount(): Long {
    if (durationMs <= 0 || partMs <= 0) return 0
    if (!repeat) return 1
    val pass = passMs.coerceAtLeast(1)
    val first = minOf(durationMs, onceMs.coerceAtLeast(1))
    return 1 + (durationMs - first + pass - 1) / pass
}

/**
 * Where frame [clipId] is drawn (cm-place-others): moved and made smaller, always inside the picture, its picture area
 * with it. Its usual size in the middle is stored as no place, so it is exactly as before.
 */
fun Project.setFramePlace(
    clipId: ClipId,
    place: FramePlace?,
): Project {
    require(place?.isValid != false) { "Size or place out of range" }
    return updateFrame(clipId) { it.copy(place = place?.takeUnless { p -> p.isPlain }) }
}

private fun Project.requireFrame(clipId: ClipId): OverlayClip = requireNotNull(clip(clipId) as? OverlayClip) { "Only frames can do that" }

/** Frame [clipId] changed in place, then normalised (a frame that follows the video is placed on its span again). */
private fun Project.updateFrame(
    clipId: ClipId,
    change: (OverlayClip) -> OverlayClip,
): Project {
    val track = requireNotNull(trackOf(clipId)) { "No such clip" }
    val changed = change(requireFrame(clipId))
    require(changed.id == clipId) { "A clip keeps its id" }
    require(track.isFree(changed.startMs, changed.endMs, except = clipId)) { "That would overlap another item on this row" }
    return withTrackClips(track.id, track.clips.map { if (it.id == clipId) changed else it }).normalized()
}
