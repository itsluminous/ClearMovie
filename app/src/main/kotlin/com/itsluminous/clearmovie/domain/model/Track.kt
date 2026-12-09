package com.itsluminous.clearmovie.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The kinds of timeline row (ARCHITECTURE section 6). */
@Serializable
enum class TrackType {
    /** The one photo/video row that sets the video's length: magnetic, no gaps, intro first and ending last. */
    @SerialName("main")
    MAIN,

    /** Extra photo/video rows, drawn picture in picture. */
    @SerialName("visual")
    VISUAL,

    /** Caption rows. */
    @SerialName("text")
    TEXT,

    /** Frame rows: the preset frame and any extra overlays. */
    @SerialName("overlay")
    OVERLAY,

    /** Music, voice and sound-effect rows. They are mixed, never stacked. */
    @SerialName("audio")
    AUDIO,
    ;

    /** Visual rows are drawn in `Project.stacking` order. */
    val isVisual: Boolean get() = this != AUDIO

    /** Rows whose clips carry their own start time (everything but MAIN). */
    val isTimed: Boolean get() = this != MAIN
}

/** What an AUDIO row holds; it decides the ducking rules (section 7). */
@Serializable
enum class AudioRole {
    @SerialName("music")
    MUSIC,

    @SerialName("voice")
    VOICE,

    @SerialName("effect")
    EFFECT,
}

/** Rows a preset creates and the model keeps in step with the video. */
@Serializable
enum class PresetRole {
    /**
     * The preset frame. Remove row does not remove it (Show frame switches it off); deleting its last part does, in
     * one undo step (cm-frame-item-controls).
     */
    @SerialName("frame")
    FRAME,

    /**
     * The frame video's own music, as a music row of its own: how projects stored before schema 11
     * (cm-frame-item-controls) played the preset frame's sound. A new project has none, as the frame plays its own
     * sound; reading an older one moves this row's sound onto the frame when it still played in step with it.
     */
    @SerialName("frameMusic")
    FRAME_MUSIC,

    /** The spoken ending: one voice item, pinned to the end of the video over the last items (cm-ending-audio). */
    @SerialName("closingMessage")
    CLOSING_MESSAGE,
}

/**
 * Where a row's sound sits in the ducking ladder (cm-voice-ducking): while
 * a row's sound plays, every row of a lower rank with Lower for talk on is
 * lowered under it. Frame sound is lowest (every frame row's own sound, the
 * preset frame's among them, and an older project's frame music row), then
 * music rows, then the sound of photo-and-video rows, then voice rows. The
 * closing message lowers every other row (`DuckingSpec.speechDuckDb`, or a
 * row's own level), as it always has.
 */
enum class SoundRank {
    FRAME,
    MUSIC,
    VIDEO,
    VOICE,
}

/**
 * One timeline row. Its index in `Project.tracks` is its screen position; its
 * drawing position is its index in `Project.stacking`. [enabled] is the
 * row's On/Off switch (the preset frame is switched off rather than
 * removed); [muted] silences an audio row. [lowerWhenTalking] is a row's
 * Lower for talk: whether its sound is lowered under the rows above it in
 * the [SoundRank] ladder, and [lowerToDb] how far, under every one of them
 * alike; null keeps the project's levels (`DuckingSpec`: -20 dB under a
 * voice, -12 dB under a video or music), as every row made before
 * cm-timeline-handles does. Music rows have it, frame rows (OVERLAY) for
 * their frames' own sound (cm-frame-audio), and photo-and-video rows for
 * their videos' own sound (cm-voice-ducking).
 */
@Serializable
data class Track(
    val id: TrackId,
    val type: TrackType,
    val clips: List<Clip> = emptyList(),
    val muted: Boolean = false,
    val enabled: Boolean = true,
    val audioRole: AudioRole? = null,
    val presetRole: PresetRole? = null,
    val lowerWhenTalking: Boolean = true,
    val lowerToDb: Double? = null,
    /**
     * A second photos-and-videos row (cm-split-screen, schema 13): true on a picture-in-picture row whose items share
     * the picture with the main row's while both play, side by side or one above the other, instead of showing small
     * over it; null on every other row (and so left out of the file).
     */
    val sideBySide: Boolean? = null,
) {
    /** A row whose photos and videos share the picture with the main row's ([sideBySide]). */
    val sharesPicture: Boolean get() = type == TrackType.VISUAL && sideBySide == true

    /**
     * This row's place in the ducking ladder, or null for a row whose sound
     * neither lowers nor is lowered by it (text and sound effects). Every
     * frame row, the preset's too, and an older project's frame music row
     * are frame sound, below the user's own music.
     */
    val soundRank: SoundRank?
        get() =
            when (type) {
                TrackType.MAIN, TrackType.VISUAL -> {
                    SoundRank.VIDEO
                }

                TrackType.OVERLAY -> {
                    SoundRank.FRAME
                }

                TrackType.TEXT -> {
                    null
                }

                TrackType.AUDIO -> {
                    when (audioRole) {
                        AudioRole.MUSIC -> if (presetRole == PresetRole.FRAME_MUSIC) SoundRank.FRAME else SoundRank.MUSIC
                        AudioRole.VOICE -> SoundRank.VOICE
                        AudioRole.EFFECT, null -> null
                    }
                }
            }

    /** A row that something else can lower (music, a frame row, photos and videos): Lower for talk applies to it. */
    val isLoweredForTalk: Boolean
        get() = soundRank.let { it != null && it < SoundRank.VOICE }

    /**
     * Whether this row's sound is heard: it is not muted, and it is switched on, or it is the preset frame row,
     * whose Show frame switch (and the shape's) hides only its picture, as it did while its sound was a frame music
     * row of its own (cm-frame-item-controls).
     */
    val playsSound: Boolean get() = !muted && (enabled || presetRole == PresetRole.FRAME)

    /** MAIN and the preset frame row can't be removed. */
    val isRemovable: Boolean get() = type != TrackType.MAIN && presetRole != PresetRole.FRAME

    /** Whether [clip] is a kind this row can hold. */
    fun accepts(clip: Clip): Boolean =
        when (type) {
            TrackType.MAIN -> clip is MainClip && (clip !is MediaClip || clip.pip == null)
            TrackType.VISUAL -> clip is MediaClip && clip.pip != null
            TrackType.TEXT -> clip is TextClip
            TrackType.OVERLAY -> clip is OverlayClip
            TrackType.AUDIO -> clip is AudioClip
        }

    /**
     * True when no clip on this timed row overlaps the half-open span
     * [startMs, endMs), ignoring [except]. Empty spans never overlap.
     */
    fun isFree(
        startMs: Long,
        endMs: Long,
        except: ClipId? = null,
    ): Boolean =
        endMs <= startMs ||
            clips.none { it.id != except && it.durationMs > 0 && it.startMs < endMs && startMs < it.endMs }
}
