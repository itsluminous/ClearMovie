package com.itsluminous.clearmovie.domain.model

// Where shared sounds go (cm-share-into-movie): after the last sound of their kind, or at the start of the
// photos and videos when there is none yet.

/**
 * Where the next shared sound of [role] starts, and on which row: just
 * after the sound of that kind that ends last (on the row holding it), or,
 * with no such sound yet, where the first photo or video after the intro
 * starts ([contentStartMs], 0 without an intro) on the top row of that kind,
 * or on a new row when there is none (a null row). Only the user's own rows
 * that are switched on count: the closing message's voice row and an older
 * project's frame music row are the preset's, and never take shared sounds.
 */
fun Project.soundAppendPoint(role: AudioRole): Pair<TrackId?, Long> {
    // The rows a new sound may go on, as `placeTimed` picks them: switched on, and not the preset's.
    val rows = tracks.filter { it.type == TrackType.AUDIO && it.audioRole == role && it.presetRole == null && it.enabled }
    var lastRow: Track? = null
    var lastEnd = Long.MIN_VALUE
    for (row in rows) {
        for (clip in row.clips) {
            // Ties go to the row higher on the screen, which is met first.
            if (clip.durationMs > 0 && clip.endMs > lastEnd) {
                lastEnd = clip.endMs
                lastRow = row
            }
        }
    }
    return if (lastRow != null) lastRow.id to lastEnd else rows.firstOrNull()?.id to contentStartMs()
}

/**
 * Adds [sounds], in their order, one after another from [soundAppendPoint]
 * for [role], on that row (a new row of [role] when there is none). Their
 * own start times are ignored; their lengths, trims and settings are kept.
 * A sound may start after the video's end: it is kept there, as the rule
 * says, and is heard once the video is long enough.
 */
fun Project.appendSounds(
    sounds: List<AudioClip>,
    role: AudioRole,
    ids: IdSource = RandomIds,
): Project {
    if (sounds.isEmpty()) return this
    require(sounds.map { it.id }.toSet().size == sounds.size && sounds.none { clip(it.id) != null }) { "Clip id already used" }
    require(sounds.none { it.anchor != null || it.media is MediaRef.Preset }) { "A shared sound follows nothing" }
    var (row, start) = soundAppendPoint(role)
    var p = this
    for (sound in sounds) {
        val placed = sound.copy(startMs = start, detachedStartOffsetMs = null, detachedEndOffsetMs = null)
        val (next, landed) = p.placeTimed(placed, preferred = row, role = role, ids = ids)
        p = next
        row = landed
        start = placed.endMs
    }
    return p.normalized()
}

/** Whether one of the sounds [ids] starts at or after the video's end, so it is not heard until the video is longer. */
fun Project.soundsStartAfterEnd(ids: Collection<ClipId>): Boolean {
    val end = totalDurationMs()
    val wanted = ids.toSet()
    return tracks.any { row -> row.clips.any { it.id in wanted && it.startMs >= end } }
}
