package com.itsluminous.clearmovie.domain.model

// The closing message (cm-ending-audio): a preset's spoken ending is a voice item on its own voice row, pinned to
// the end of the video over the last photos and videos, instead of a held last frame added to MAIN.

/** Whether [this] is the closing message, pinned to the end of the video: never moved, nudged, resized or split by hand. */
val Clip.isPinnedToEnd: Boolean get() = this is AudioClip && anchor == SpanAnchor.Ending

/** The closing message, or null when the video has none (a video ending, no ending, or Skip). */
fun Project.closingMessage(): AudioClip? =
    tracks
        .firstOrNull { it.presetRole == PresetRole.CLOSING_MESSAGE }
        ?.clips
        ?.firstOrNull { it.isPinnedToEnd } as? AudioClip

/**
 * A project stored before schema 10, read the new way: its spoken ending's
 * held last frame leaves MAIN (the transition into it goes with it), and the
 * closing message row's first sound is pinned to the end of the video again,
 * with no dragged side (it was dragged against a held frame that is gone),
 * keeping its file, trims, volume and fades.
 *
 * With [moveTail], the user's own items that started over the held frame (a
 * "Thank you" caption under the speech, say), which would now be past the
 * video's end where nothing shows them, move earlier by as much as the
 * speech does, so they stay where they were against it (with a speech
 * dragged earlier than the held frame, by the time the frame took); a row where that
 * would make two items overlap keeps its items where they were. Items that
 * follow something (a span, or an item, as an attached caption does) are
 * placed by normalising, as everything else is. The receiver itself when
 * there is nothing to change.
 */
internal fun Project.withSpokenEndingPinned(moveTail: Boolean = true): Project {
    val layout = mainLayout()
    val heldSlots = layout.filter { it.clip is EndingClip && (it.clip as EndingClip).kind == EndingKind.AUDIO }
    val held = heldSlots.map { it.clip.id }.toSet()
    val closingRows = tracks.filter { it.presetRole == PresetRole.CLOSING_MESSAGE }.map { it.id }.toSet()
    if (held.isEmpty() && closingRows.isEmpty()) return this
    // MAIN's last item owns no transition, so the length without the held frame is its end now.
    val newEnd = withTrackClips(main.id, main.clips.filterNot { it.id in held }).totalDurationMs()
    val heldStart = heldSlots.minOfOrNull { it.startMs } ?: newEnd
    // How far the speech moves: from where it was to where it is now; with no speech, the time the held frame took.
    val speech =
        tracks
            .firstOrNull { it.id in closingRows }
            ?.clips
            ?.filterIsInstance<AudioClip>()
            ?.minByOrNull { it.startMs }
    val heldTime = totalDurationMs() - newEnd
    val againstSpeech = speech?.let { it.startMs - (newEnd - minOf(it.trimEndMs - it.trimStartMs, newEnd)) }
    // A speech dragged earlier than the held frame would move nothing: then the held frame's time. Never more than the video.
    val shift = (againstSpeech?.takeIf { it > 0 } ?: heldTime).coerceIn(0L, totalDurationMs())

    fun AudioClip.pinned(): AudioClip =
        if (anchor == SpanAnchor.Ending && detachedStartOffsetMs == null && detachedEndOffsetMs == null) {
            this
        } else {
            copy(anchor = SpanAnchor.Ending, detachedStartOffsetMs = null, detachedEndOffsetMs = null)
        }

    // The user's own item that started over the held frame and follows nothing.
    fun Clip.inTail(): Boolean = startMs >= heldStart && anchor == null && (this as? TextClip)?.attachedTo == null
    val moving = moveTail && held.isNotEmpty() && shift > 0
    var changed = held.isNotEmpty()
    val newTracks =
        tracks.map { track ->
            when {
                track.type == TrackType.MAIN && held.isNotEmpty() -> {
                    track.copy(clips = track.clips.filterNot { it.id in held })
                }

                track.id in closingRows -> {
                    // The row holds the closing message alone; anything else on it (never made by the app) stays as it was.
                    val clips = track.clips.map { if (speech != null && it === speech) speech.pinned() else it }
                    if (clips != track.clips) changed = true
                    track.copy(clips = clips)
                }

                moving && track.presetRole == null && track.type.isTimed && track.clips.any { it.inTail() } -> {
                    val moved =
                        track.clips
                            .map { if (it.inTail()) it.withStartMs((it.startMs - shift).coerceAtLeast(0L)) else it }
                            .sortedBy { it.startMs }
                    if (overlapping(moved)) {
                        track
                    } else {
                        changed = true
                        track.copy(clips = moved)
                    }
                }

                else -> {
                    track
                }
            }
        }
    return if (changed) copy(tracks = newTracks) else this
}

/** Whether two of [sorted] (by start) overlap, items of no length aside: one pass, as `validate` checks a row. */
private fun overlapping(sorted: List<Clip>): Boolean {
    var reach = Long.MIN_VALUE
    for (clip in sorted) {
        if (clip.durationMs <= 0) continue
        if (clip.startMs < reach) return true
        reach = maxOf(reach, clip.endMs)
    }
    return false
}
