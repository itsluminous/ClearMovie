package com.itsluminous.clearmovie.domain.model

// Before schema 11 the preset frame's sound played as a frame music row of its own; since cm-frame-item-controls the
// frame plays it, as every frame does.

/**
 * A project stored before schema 11, read the new way: the preset frame plays its own sound, and the frame music row
 * that played it goes, its volume, fades, Mute row and Lower for talk moving onto the frame and its row. That is
 * done only where the frame then plays exactly what the row did: one music item on the row, playing the frame's
 * file at the frame's times (following the video as the frame does), all of the file, and repeated as the frame is.
 * A frame switched off keeps playing its sound, as its music row did ([Track.playsSound]). Anything else (the music
 * trimmed or dragged apart from the frame) keeps its row as it was, and the frame stays silent, so the video plays
 * as it did. A preset frame whose music row was deleted stays silent too. The receiver
 * itself when there is nothing to change.
 */
internal fun Project.withFrameSoundFolded(): Project {
    val frameRow = tracks.firstOrNull { it.type == TrackType.OVERLAY && it.presetRole == PresetRole.FRAME } ?: return this
    val musicRows = tracks.filter { it.type == TrackType.AUDIO && it.presetRole == PresetRole.FRAME_MUSIC }
    val frame = frameRow.clips.singleOrNull() as? OverlayClip
    val musicRow = musicRows.singleOrNull()
    val music = musicRow?.clips?.singleOrNull() as? AudioClip
    val folds =
        frame != null && musicRow != null && music != null &&
            music.media == frame.media &&
            music.startMs == frame.startMs &&
            music.durationMs == frame.durationMs &&
            music.repeat == frame.repeat &&
            music.anchor == frame.anchor &&
            music.detachedStartOffsetMs == frame.detachedStartOffsetMs &&
            music.detachedEndOffsetMs == frame.detachedEndOffsetMs &&
            music.trimStartMs == 0L &&
            music.trimEndMs == music.sourceDurationMs &&
            music.sourceDurationMs == frame.sourceDurationMs &&
            frame.trimStartMs == 0L &&
            frame.trimEndMs == frame.sourceDurationMs &&
            frame.speed == Speed.X1 &&
            frame.phaseMs == 0L &&
            music.voiceOver == null &&
            musicRow.enabled
    if (!folds) {
        // The frame's sound stays where it played: the row, if there is one, and none from the frame.
        if (frameRow.muted) return this
        return copy(tracks = tracks.map { if (it.id == frameRow.id) it.copy(muted = true) else it })
    }
    val sounding = frame.copy(volumeDb = music.volumeDb, fadeInMs = music.fadeInMs, fadeOutMs = music.fadeOutMs)
    val row =
        frameRow.copy(
            clips = listOf(sounding),
            muted = musicRow.muted,
            lowerWhenTalking = musicRow.lowerWhenTalking,
            lowerToDb = musicRow.lowerToDb,
        )
    return copy(
        tracks = tracks.filterNot { it.id == musicRow.id }.map { if (it.id == frameRow.id) row else it },
        stacking = stacking - musicRow.id,
    )
}
