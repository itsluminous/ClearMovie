package com.itsluminous.clearmovie.domain.record

/**
 * The rules of Record from another app (cm-record-other-app), as plain
 * Kotlin: when a clip heard nothing, and where on the video each clip of a
 * session goes.
 */
object OtherAppTake {
    /**
     * A clip whose loudest sample stays under this (about -60 dBFS of full
     * scale, 32768) heard nothing: what Android hands over when the sound
     * playing may not be recorded, such as the Gemini app's read-aloud (about
     * -90 dBFS measured on a phone), while a video or music reads near -10.
     */
    const val SILENT_PEAK = 33

    /** Less video than this after a clip's start is too little to put it on (as for Record voice). */
    const val MIN_ROOM_MS = 1_000L

    fun isSilent(loudest: Int): Boolean = loudest < SILENT_PEAK

    /** A take stopped this soon after the tap on Record is too short, and keeps no file. */
    const val TOO_SHORT_NS = 500_000_000L

    /** What becomes of one clip. */
    enum class Outcome { TOO_SHORT, SILENT, SAVE, FAILED }

    /**
     * One clip's outcome: [ok] whether the file was written whole, [stopAfterTapNs] how long after
     * the tap on Record Stop was tapped, [stopAfterOpenNs] how long after the capture opened
     * (negative when before), [loudest] its loudest sample. Stopped before the capture opened, the
     * file holds only the encoder's padding; stopped straight after Record, nothing worth keeping.
     * A failure within that time is said as too short too (nothing was recorded either way).
     */
    fun outcome(
        ok: Boolean,
        stopAfterTapNs: Long,
        stopAfterOpenNs: Long,
        loudest: Int,
    ): Outcome =
        when {
            stopAfterOpenNs <= 0 || stopAfterTapNs < TOO_SHORT_NS -> Outcome.TOO_SHORT
            ok && isSilent(loudest) -> Outcome.SILENT
            ok -> Outcome.SAVE
            else -> Outcome.FAILED
        }

    /**
     * Where the next clip of a session goes: where the last one ended
     * ([cursorMs]), so clips recorded one after another play one after
     * another; when the video has no room left there, at the playhead the
     * session started from ([startMs]), on another free voice row; null when
     * there is no room there either.
     */
    fun nextStart(
        cursorMs: Long,
        startMs: Long,
        videoEndMs: Long,
    ): Long? =
        when {
            videoEndMs - cursorMs >= MIN_ROOM_MS -> cursorMs.coerceAtLeast(0)
            videoEndMs - startMs >= MIN_ROOM_MS -> startMs.coerceAtLeast(0)
            else -> null
        }
}
