package com.itsluminous.clearmovie.render.plan

import com.itsluminous.clearmovie.domain.model.ArgbColor
import com.itsluminous.clearmovie.domain.model.CanvasShape
import com.itsluminous.clearmovie.domain.model.CaptionStyle
import com.itsluminous.clearmovie.domain.model.Fit
import com.itsluminous.clearmovie.domain.model.KeySpec
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.domain.model.PictureView
import com.itsluminous.clearmovie.domain.model.PipShape
import com.itsluminous.clearmovie.domain.model.Rotation
import com.itsluminous.clearmovie.domain.model.Speed
import com.itsluminous.clearmovie.domain.model.TrackId

/**
 * Everything needed to draw and mix a project (ARCHITECTURE section 7), as
 * plain data. `CompositionFactory` turns it into one Media3 `Composition` for
 * Transformer (the export, and render tests of a [slice]). The
 * live editor preview draws the same plan in layers instead.
 *
 * Every time is in microseconds on the video's timeline. Every layer covers
 * exactly [0, [durationUs]): gaps are explicit transparent [VisualSegment.Fill]s
 * or [AudioSegment.Silence]s, never missing time.
 *
 * [visual] is in DRAWING order, bottom first (it follows `Project.stacking`,
 * with MAIN expanded into its A and B lanes). [audio] is mixed.
 */
data class RenderPlan(
    val width: Int,
    val height: Int,
    val fps: Int,
    val durationUs: Long,
    val visual: List<VisualLayer>,
    val audio: List<AudioLayer>,
) {
    /** The canvas's short side: what the export quality names (cm-aspect-ratio). */
    val shortSide: Int get() = minOf(width, height)

    /** The canvas's shape, from its size. */
    val shape: CanvasShape get() = CanvasShape.suiting(width, height) ?: CanvasShape.LANDSCAPE

    /**
     * The part of this plan from [fromUs] to [toUs], as a plan of its own that
     * starts at 0, for rendering a short part of the video (render tests).
     * Pictures and sounds cut at the front start later in their media and in
     * their clip (so transitions and envelopes stay in step).
     */
    fun slice(
        fromUs: Long,
        toUs: Long,
    ): RenderPlan {
        val from = fromUs.coerceIn(0, durationUs)
        val to = toUs.coerceIn(from, durationUs)
        require(to > from) { "Empty slice" }
        return copy(
            durationUs = to - from,
            visual = visual.map { layer -> layer.copy(segments = layer.segments.mapNotNull { it.sliced(from, to) }) },
            audio = audio.map { layer -> layer.copy(segments = layer.segments.mapNotNull { it.sliced(from, to) }) },
        )
    }

    /** How many video decoders are open at [timeUs]: the count risk 5 limits. */
    fun videoDecodersAt(timeUs: Long): Int =
        visual.count { layer -> layer.segmentAt(timeUs)?.let { it is VisualSegment.Picture && it.source is Source.Video } == true }

    /**
     * How many audio decoders are open at [timeUs]. A video's sound is planned
     * as its own audio layer, so Media3 opens a separate audio decoder (and
     * extractor) for it next to the video decoder.
     */
    fun audioDecodersAt(timeUs: Long): Int =
        audio.count { layer -> layer.segments.firstOrNull { timeUs >= it.startUs && timeUs < it.endUs } is AudioSegment.Sound }
}

/** What a visual layer comes from. MAIN_B exists only when MAIN has a transition. */
enum class LayerRole { MAIN, MAIN_B, VISUAL, OVERLAY, TEXT }

data class VisualLayer(
    val trackId: TrackId,
    val role: LayerRole,
    val segments: List<VisualSegment>,
) {
    fun segmentAt(timeUs: Long): VisualSegment? = segments.firstOrNull { timeUs >= it.startUs && timeUs < it.endUs }
}

sealed interface VisualSegment {
    val startUs: Long
    val durationUs: Long
    val endUs: Long get() = startUs + durationUs

    /** Nothing is drawn: the layers below show through. */
    data class Fill(
        override val startUs: Long,
        override val durationUs: Long,
    ) : VisualSegment

    /** This segment's part of [fromUs]..[toUs], moved so [fromUs] is 0; null when outside. */
    fun sliced(
        fromUs: Long,
        toUs: Long,
    ): VisualSegment? {
        val start = maxOf(startUs, fromUs)
        val end = minOf(endUs, toUs)
        if (end <= start) return null
        return when (this) {
            is Fill -> Fill(start - fromUs, end - start)
            is Picture -> trimmedFront(start - startUs).copy(startUs = start - fromUs, durationUs = end - start)
        }
    }

    /**
     * A picture on the canvas. One timeline clip can become several
     * segments (a looped video, a repeated frame); [clipOffsetUs] is where
     * this segment starts inside its clip, so a transition or animation
     * written in clip time ([motion]) spans the copies correctly.
     */
    data class Picture(
        override val startUs: Long,
        override val durationUs: Long,
        val source: Source,
        val placement: Placement,
        val key: KeySpec? = null,
        val motion: PictureMotion? = null,
        val clipOffsetUs: Long = 0,
    ) : VisualSegment {
        /** How the picture is drawn at [clipUs] of clip time, on a canvas [aspect] wide per unit of height. */
        fun motionAt(
            clipUs: Long,
            aspect: Double = 16.0 / 9.0,
        ): MotionFrame = motion?.let { MotionMath.frameAt(it, clipUs, aspect) } ?: MotionFrame.STILL

        /** Opacity at [clipUs] of clip time. */
        fun alphaAt(clipUs: Long): Float = motionAt(clipUs).alpha

        /** The same picture with its first [frontUs] cut off: later in its clip and, for a video, in its file. */
        fun trimmedFront(frontUs: Long): Picture {
            if (frontUs <= 0) return this
            val src =
                if (source is Source.Video) {
                    source.copy(clipStartUs = minOf(source.clipEndUs, source.clipStartUs + source.speed.sourceUs(frontUs)))
                } else {
                    source
                }
            return copy(startUs = startUs + frontUs, durationUs = durationUs - frontUs, source = src, clipOffsetUs = clipOffsetUs + frontUs)
        }
    }
}

/** Where a picture's pixels come from. */
sealed interface Source {
    /** A video, playing [clipStartUs]..[clipEndUs] of the file at [speed]. Its sound is planned separately. */
    data class Video(
        val media: MediaRef,
        val sourceDurationUs: Long,
        val clipStartUs: Long,
        val clipEndUs: Long,
        val speed: Speed = Speed.X1,
    ) : Source

    data class Photo(
        val media: MediaRef,
    ) : Source

    /** One frame of a video, as a still (the preview and thumbnails). */
    data class VideoFrame(
        val media: MediaRef,
        val atUs: Long,
    ) : Source

    /** A caption drawn into its box. */
    data class Caption(
        val text: String,
        val style: CaptionStyle,
    ) : Source

    /** A text or colour card. */
    data class Card(
        val color: ArgbColor,
        val text: String?,
        val style: CaptionStyle,
    ) : Source
}

/** Where a picture goes on the canvas. Rectangles are normalised (0..1, y down). */
sealed interface Placement {
    /** The whole canvas, stretched (the intro, a video ending, the frame). */
    data object FullFrame : Placement

    /**
     * Into the frame window (or the whole canvas without a frame), by [fit] (R11), zoomed and moved in it by [view]
     * (cm-place-others; null or plain: as its fit alone gives it).
     */
    data class Window(
        val rect: NormRect,
        val fit: Fit,
        val rotation: Rotation = Rotation.R0,
        val view: PictureView? = null,
    ) : Placement

    /**
     * Picture in picture: into [rect] by [fit] (cm-fit-type: cover-cropped, or
     * all of it over its own blurred copy or black), with a thin white border
     * around [rect] unless it shares the picture side by side (cm-split-screen:
     * no [border], its part of the frame window cover-cropped). It is cut to
     * [shape] (cm-pip-shapes: [rect] itself, or the circle or cloud of
     * [com.itsluminous.clearmovie.domain.model.PipOutline] in it), the border
     * just outside that edge. Side by side it is never shaped: it fills its
     * part, so the preview and the export, which read [shape] apart, agree.
     */
    data class Pip(
        val rect: NormRect,
        val rotation: Rotation = Rotation.R0,
        val fit: Fit = Fit.FILL_CROP,
        val border: Boolean = true,
        val shape: PipShape = PipShape.RECTANGLE,
    ) : Placement {
        init {
            require(border || shape == PipShape.RECTANGLE) { "A picture side by side fills its part, with no shape" }
        }
    }

    /**
     * Stretched into [rect]: a caption bitmap drawn at its box size, or a frame at its own shape; a frame turned by
     * [rotation] (cm-frame-item-controls) is turned first, then stretched into [rect].
     */
    data class Box(
        val rect: NormRect,
        val rotation: Rotation = Rotation.R0,
    ) : Placement
}

/** Why an audio layer exists, for the ducking rules (section 7). */
enum class AudioLayerRole { CLIP, MUSIC, VOICE, CLOSING_MESSAGE, EFFECT }

data class AudioLayer(
    val trackId: TrackId,
    val role: AudioLayerRole,
    val segments: List<AudioSegment>,
)

sealed interface AudioSegment {
    val startUs: Long
    val durationUs: Long
    val endUs: Long get() = startUs + durationUs

    data class Silence(
        override val startUs: Long,
        override val durationUs: Long,
    ) : AudioSegment

    /** This segment's part of [fromUs]..[toUs], moved so [fromUs] is 0; null when outside. */
    fun sliced(
        fromUs: Long,
        toUs: Long,
    ): AudioSegment? {
        val start = maxOf(startUs, fromUs)
        val end = minOf(endUs, toUs)
        if (end <= start) return null
        return when (this) {
            is Silence -> {
                Silence(start - fromUs, end - start)
            }

            is Sound -> {
                val front = start - startUs
                copy(
                    startUs = start - fromUs,
                    durationUs = end - start,
                    clipStartUs = minOf(clipEndUs, clipStartUs + speed.sourceUs(front)),
                    gain = gain.slice(front, front + (end - start)),
                )
            }
        }
    }

    /**
     * [clipStartUs]..[clipEndUs] of a file at [speed]. [gain] is in this
     * segment's own time (0 at [startUs]) on the timeline, i.e. after the
     * speed change, which is the time the audio processors see.
     */
    data class Sound(
        override val startUs: Long,
        override val durationUs: Long,
        val media: MediaRef,
        val sourceDurationUs: Long,
        val clipStartUs: Long,
        val clipEndUs: Long,
        val speed: Speed,
        val gain: GainEnvelope,
    ) : AudioSegment
}
