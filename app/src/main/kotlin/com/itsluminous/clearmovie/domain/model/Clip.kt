package com.itsluminous.clearmovie.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.sqrt

/** Bounds every clip respects; `validate()` enforces them. */
object Limits {
    /** The shortest clip on any row. */
    const val MIN_CLIP_MS = 100L

    /** Longer than any real media, and small enough that sums of times never overflow. */
    const val MAX_MEDIA_MS = 24L * 60 * 60 * 1000
    const val MAX_LOOPS = 20

    /**
     * Photos and videos (a looped video once per pass) on Two pictures rows in one video (cm-split-screen): each cuts the
     * main row's pictures in up to two places.
     */
    const val MAX_SIDE_BY_SIDE = 300
    const val MIN_VOLUME_DB = -60.0
    const val MAX_VOLUME_DB = 12.0
    const val MAX_TEXT_LENGTH = 500
    const val MAX_NAME_LENGTH = 100

    /** A measured loudness (LUFS) outside this is not a real measurement. */
    const val MIN_LUFS = -120.0
    const val MAX_LUFS = 10.0

    /** A new caption without a clip to follow lasts this long (section 6.1). */
    const val DEFAULT_TEXT_MS = 3000L

    /** Text and colour cards (section 11.6). */
    const val DEFAULT_CARD_MS = 3000L
}

/** How a photo or video fills the frame window (R11). */
@Serializable
enum class Fit {
    @SerialName("fillCrop")
    FILL_CROP,

    @SerialName("fitBlur")
    FIT_BLUR,

    @SerialName("fitBars")
    FIT_BARS,
}

@Serializable
enum class Rotation(
    val degrees: Int,
) {
    @SerialName("0")
    R0(0),

    @SerialName("90")
    R90(90),

    @SerialName("180")
    R180(180),

    @SerialName("270")
    R270(270),
    ;

    /** A quarter turn clockwise. */
    fun next(): Rotation = entries[(ordinal + 1) % entries.size]
}

/** The speeds the editor offers (section 6.3), as exact fractions so durations never drift. */
@Serializable
enum class Speed(
    val numerator: Int,
    val denominator: Int,
) {
    @SerialName("0.25")
    X0_25(1, 4),

    @SerialName("0.5")
    X0_5(1, 2),

    @SerialName("1")
    X1(1, 1),

    @SerialName("1.5")
    X1_5(3, 2),

    @SerialName("2")
    X2(2, 1),

    @SerialName("4")
    X4(4, 1),
    ;

    /** Timeline length of [sourceMs] of media played at this speed. */
    fun timelineMs(sourceMs: Long): Long = sourceMs * denominator / numerator

    /** Media consumed by [timelineMs] of timeline at this speed. */
    fun sourceMs(timelineMs: Long): Long = timelineMs * numerator / denominator
}

@Serializable
enum class Corner {
    @SerialName("topLeft")
    TOP_LEFT,

    @SerialName("topRight")
    TOP_RIGHT,

    @SerialName("bottomLeft")
    BOTTOM_LEFT,

    @SerialName("bottomRight")
    BOTTOM_RIGHT,
}

/**
 * Picture-in-picture placement inside the frame window (its room): a 16:9 box
 * [scale] of the room's width, in [corner] (inset by 3% of the room's width)
 * or, once dragged on the preview (cm-pip-touch), at [spot]. A placement
 * with no spot is in its corner, exactly as before schema 12; choosing a
 * corner again clears the spot. With [sideBySide] (cm-split-screen, schema
 * 13) it shares the window with the main row's photos and videos instead,
 * and its corner, size and spot wait, kept, for when it is a small picture
 * again. Its [shape] and [orientation] (cm-pip-shapes,
 * schema 14) cut the box: a landscape rectangle is the box as before, a
 * portrait one is the same box turned upright, a circle is cut from a
 * square box and a cloud from a 5:4 one. Each shape's box has the area of
 * the landscape box at the same [scale], so a size reads the same in every
 * shape. The [orientation] is the rectangle's; a circle and a cloud keep
 * their own shape and leave it as it was, for when the rectangle is chosen
 * again. Side by side, the item fills its part with no shape; its shape
 * waits too.
 */
@Serializable
data class PipPlacement(
    val corner: Corner = Corner.TOP_RIGHT,
    val scale: Double = DEFAULT_SCALE,
    val spot: Spot? = null,
    val sideBySide: SideBySide? = null,
    val shape: PipShape = PipShape.RECTANGLE,
    val orientation: PipOrientation = PipOrientation.LANDSCAPE,
) {
    /** In its [corner], not moved by hand. */
    val inCorner: Boolean get() = spot == null

    /** Its box's width per unit of height, in pixels: 16:9, 9:16 upright, square for a circle, 5:4 for a cloud. */
    val boxAspect: Double
        get() =
            when (shape) {
                PipShape.RECTANGLE -> if (orientation == PipOrientation.PORTRAIT) 1 / WIDE else WIDE
                PipShape.CIRCLE -> 1.0
                PipShape.CLOUD -> CLOUD_ASPECT
            }

    /**
     * Its box in canvas units inside [room] (the frame window, or the whole
     * canvas) on a canvas [canvasAspect] wide per unit of height: its part of
     * the window when it is [sideBySide]. The export and the preview both
     * draw it here.
     */
    fun rectIn(
        room: NormRect,
        canvasAspect: Double,
    ): NormRect {
        sideBySide?.let { return it.ownRect(room) }
        val (w, h) = sizeIn(room, canvasAspect)
        spot?.let { return it.place(room, w, h) }
        return cornerRect(corner, room, w, h, canvasAspect)
    }

    /** The width and height (canvas units) of its box at its [scale] in [room]: see [sizeAt]. */
    fun sizeIn(
        room: NormRect,
        canvasAspect: Double,
    ): Pair<Double, Double> = sizeAt(scale, room, canvasAspect, boxAspect, keepShape = !isLandscapeBox)

    /** The landscape rectangle, sized exactly as before schema 14. */
    val isLandscapeBox: Boolean get() = shape == PipShape.RECTANGLE && orientation == PipOrientation.LANDSCAPE

    companion object {
        const val DEFAULT_SCALE = 0.35
        const val MIN_SCALE = 0.15
        const val MAX_SCALE = 0.9
        val DEFAULT = PipPlacement()

        /** The inset from a corner, as a share of the room's width (the same distance in pixels each way). */
        const val CORNER_INSET = 0.03

        /** A landscape box's width per unit of height (16:9). */
        const val WIDE = 16.0 / 9.0

        /** A cloud's box's width per unit of height (5:4): round enough that its puffs look even all the way round. */
        const val CLOUD_ASPECT = 5.0 / 4.0

        /**
         * The width and height (canvas units) of a box [scale] of [room]'s width at [boxAspect] (pixels' width
         * per height). By default it is the landscape rectangle's: 16:9, [scale] of the room's width, its height
         * cut to the room's, exactly as before schema 14. With [keepShape] (every other shape) the box has that
         * box's area, before the cut, at its own aspect, and is made smaller as a whole where it would not fit,
         * so a circle stays round and a cloud keeps its shape.
         */
        fun sizeAt(
            scale: Double,
            room: NormRect,
            canvasAspect: Double,
            boxAspect: Double = WIDE,
            keepShape: Boolean = false,
        ): Pair<Double, Double> {
            val w = (room.w * scale).coerceAtMost(room.w)
            if (!keepShape) return w to (w * canvasAspect * 9.0 / 16.0).coerceAtMost(room.h)
            // In pixels of a canvas one unit high: the landscape box's area at this aspect, then fitted to the room.
            val area = (w * canvasAspect) * (w * canvasAspect * 9.0 / 16.0)
            val pw = sqrt(area * boxAspect)
            val ph = sqrt(area / boxAspect)
            val fit = minOf(1.0, room.w * canvasAspect / pw, room.h / ph)
            return pw * fit / canvasAspect to ph * fit
        }

        /** A box [w] x [h] in [corner] of [room], inset by [CORNER_INSET] of its width (as before schema 12). */
        fun cornerRect(
            corner: Corner,
            room: NormRect,
            w: Double,
            h: Double,
            canvasAspect: Double,
        ): NormRect {
            val mx = room.w * CORNER_INSET
            val my = (mx * canvasAspect).coerceAtMost((room.h - h) / 2)
            val left = corner == Corner.TOP_LEFT || corner == Corner.BOTTOM_LEFT
            val top = corner == Corner.TOP_LEFT || corner == Corner.TOP_RIGHT
            val x = if (left) room.x + mx else room.x + room.w - mx - w
            val y = if (top) room.y + my else room.y + room.h - my - h
            return NormRect(x.coerceAtLeast(room.x), y.coerceAtLeast(room.y), w, h)
        }
    }
}

/** Chroma key settings for a green-screen overlay. */
@Serializable
data class KeySpec(
    val color: ArgbColor,
    val tolerance: Double,
    val softness: Double,
)

/**
 * A clip whose time span follows the project instead of being set by the
 * user. The model re-computes it after every edit; trimming or moving the
 * clip by hand clears the anchor and it becomes an ordinary clip.
 */
@Serializable
sealed interface SpanAnchor {
    /**
     * The preset frame's span: from the end of the intro (or 0) to the end of
     * the video, or to the start of the ending when [coverEnding] is false.
     */
    @Serializable
    @SerialName("frame")
    data class Frame(
        val startAfterIntro: Boolean,
        val coverEnding: Boolean,
    ) : SpanAnchor

    /**
     * The closing message (a preset's spoken ending, cm-ending-audio): pinned
     * to the end of the video. It ends where the last photo or video ends and
     * starts its own length before that, over the last items; in a video
     * shorter than it, it starts at 0 and is cut at the end. It is never
     * moved, nudged or resized by hand, so it has no detached sides. Before
     * schema 10 it followed a MAIN ending that held the last frame.
     */
    @Serializable
    @SerialName("ending")
    data object Ending : SpanAnchor
}

@Serializable
enum class EndingKind {
    /** A video drawn full frame. */
    @SerialName("video")
    VIDEO,

    /**
     * A spoken message (`visual = holdLast` in a preset): the closing
     * message, a voice item pinned to the end of the video over the last
     * items. Only a project stored before schema 10 had it on MAIN too.
     */
    @SerialName("audio")
    AUDIO,
}

/**
 * A timeline item. On MAIN, [startMs] is always 0 and the real start comes
 * from the clip order (see `Timeline`); on every other row it is the item's
 * start time. [durationMs] is the item's length on the timeline.
 */
@Serializable
sealed interface Clip {
    val id: ClipId
    val startMs: Long
    val durationMs: Long
    val animations: Animations

    val endMs: Long get() = startMs + durationMs

    fun withStartMs(ms: Long): Clip

    fun withAnimations(animations: Animations): Clip

    fun withId(id: ClipId): Clip
}

/** A clip that can sit on the MAIN row and own the transition to the next one. */
@Serializable
sealed interface MainClip : Clip {
    val transitionToNext: Transition?

    fun withTransition(transition: Transition?): MainClip
}

/** A photo or video: on MAIN, or on a picture-in-picture row with a [pip] placement. */
@Serializable
sealed interface MediaClip : MainClip {
    val media: MediaRef
    val fit: Fit
    val rotation: Rotation
    val pip: PipPlacement?

    /** On MAIN, how it is zoomed and moved in its picture area (cm-place-others); null as its fill or fit gives it. */
    val view: PictureView?

    fun withPip(pip: PipPlacement?): MediaClip

    fun withView(view: PictureView?): MediaClip

    fun withFit(fit: Fit): MediaClip

    fun withRotation(rotation: Rotation): MediaClip
}

@Serializable
@SerialName("photo")
data class PhotoClip(
    override val id: ClipId,
    override val media: MediaRef,
    override val durationMs: Long,
    override val startMs: Long = 0,
    override val rotation: Rotation = Rotation.R0,
    override val fit: Fit = Fit.FILL_CROP,
    override val pip: PipPlacement? = null,
    override val transitionToNext: Transition? = null,
    override val animations: Animations = Animations.NONE,
    override val view: PictureView? = null,
) : MediaClip {
    override fun withStartMs(ms: Long) = copy(startMs = ms)

    override fun withAnimations(animations: Animations) = copy(animations = animations)

    override fun withId(id: ClipId) = copy(id = id)

    override fun withTransition(transition: Transition?) = copy(transitionToNext = transition)

    override fun withPip(pip: PipPlacement?) = copy(pip = pip)

    override fun withView(view: PictureView?) = copy(view = view)

    override fun withFit(fit: Fit) = copy(fit = fit)

    override fun withRotation(rotation: Rotation) = copy(rotation = rotation)
}

/**
 * A video. It plays [trimStartMs]..[trimEndMs] of the source at [speed],
 * [loops] times. Clips made by a split share a [splitGroup] and have
 * adjacent trims, which is what makes them joinable. [hasSound] is whether
 * its file has a sound track, as read when it was added (null: not known,
 * as for every video added before cm-frame-audio); one without lowers no
 * music under it.
 */
@Serializable
@SerialName("video")
data class VideoClip(
    override val id: ClipId,
    override val media: MediaRef,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0,
    val trimEndMs: Long = sourceDurationMs,
    val speed: Speed = Speed.X1,
    val loops: Int = 1,
    val splitGroup: String? = null,
    val volumeDb: Double = 0.0,
    override val startMs: Long = 0,
    override val rotation: Rotation = Rotation.R0,
    override val fit: Fit = Fit.FILL_CROP,
    override val pip: PipPlacement? = null,
    override val transitionToNext: Transition? = null,
    override val animations: Animations = Animations.NONE,
    val hasSound: Boolean? = null,
    override val view: PictureView? = null,
) : MediaClip {
    override val durationMs: Long get() = speed.timelineMs((trimEndMs - trimStartMs) * loops)

    override fun withStartMs(ms: Long) = copy(startMs = ms)

    override fun withAnimations(animations: Animations) = copy(animations = animations)

    override fun withId(id: ClipId) = copy(id = id)

    override fun withTransition(transition: Transition?) = copy(transitionToNext = transition)

    override fun withPip(pip: PipPlacement?) = copy(pip = pip)

    override fun withView(view: PictureView?) = copy(view = view)

    override fun withFit(fit: Fit) = copy(fit = fit)

    override fun withRotation(rotation: Rotation) = copy(rotation = rotation)
}

/** A text card or colour card on MAIN: optional large text on a solid colour (section 11.6). */
@Serializable
@SerialName("card")
data class CardClip(
    override val id: ClipId,
    override val durationMs: Long,
    val color: ArgbColor,
    val text: String? = null,
    val style: CaptionStyleOverride = CaptionStyleOverride.NONE,
    override val startMs: Long = 0,
    override val transitionToNext: Transition? = null,
    override val animations: Animations = Animations.NONE,
) : MainClip {
    override fun withStartMs(ms: Long) = copy(startMs = ms)

    override fun withAnimations(animations: Animations) = copy(animations = animations)

    override fun withId(id: ClipId) = copy(id = id)

    override fun withTransition(transition: Transition?) = copy(transitionToNext = transition)
}

/**
 * The preset intro, pinned first on MAIN. [media] is the preset's own intro,
 * or the video the user chose instead for this video only (preset review).
 */
@Serializable
@SerialName("intro")
data class IntroClip(
    override val id: ClipId,
    override val durationMs: Long,
    override val startMs: Long = 0,
    override val transitionToNext: Transition? = null,
    override val animations: Animations = Animations.NONE,
    val media: MediaRef = MediaRef.Preset(PresetSlot.INTRO),
) : MainClip {
    override fun withStartMs(ms: Long) = copy(startMs = ms)

    override fun withAnimations(animations: Animations) = copy(animations = animations)

    override fun withId(id: ClipId) = copy(id = id)

    override fun withTransition(transition: Transition?) = copy(transitionToNext = transition)
}

/**
 * The preset's video ending, pinned last on MAIN. [media] is the video
 * played: the preset's own, or the one the user chose instead for this video
 * only. [kind] is always [EndingKind.VIDEO]: a spoken ending is the closing
 * message alone ([SpanAnchor.Ending], cm-ending-audio); the held last frame a
 * project stored before schema 10 had for it on MAIN is dropped on reading.
 */
@Serializable
@SerialName("ending")
data class EndingClip(
    override val id: ClipId,
    override val durationMs: Long,
    val kind: EndingKind,
    override val startMs: Long = 0,
    override val transitionToNext: Transition? = null,
    override val animations: Animations = Animations.NONE,
    val media: MediaRef = MediaRef.Preset(PresetSlot.ENDING),
) : MainClip {
    override fun withStartMs(ms: Long) = copy(startMs = ms)

    override fun withAnimations(animations: Animations) = copy(animations = animations)

    override fun withId(id: ClipId) = copy(id = id)

    override fun withTransition(transition: Transition?) = copy(transitionToNext = transition)
}

/**
 * Ties a caption to a photo or video ("Add caption" on that item): the
 * caption moves with the item when MAIN is reordered or the item is moved
 * in time, stays inside the item's span when the item is trimmed or its
 * speed changes, and is deleted with it. With [whole] it covers the item's
 * whole span and follows its length; otherwise it starts [offsetMs] into
 * the span and lasts [lengthMs], both cut to fit inside the span while it is
 * shorter (the wanted values are kept, so lengthening the item, or moving
 * the caption back, gives them back). The span of a MAIN item runs between the
 * middles of the transitions into and out of it (see `attachSpan`), so the
 * captions of two items joined by a crossfade meet, without overlapping,
 * halfway through it.
 *
 * A [whole] caption's two sides follow the item separately (cm-timeline-
 * handles): dragging its start handle detaches the start, which then keeps
 * its distance [detachedStartOffsetMs] from the item's start (negative:
 * before it) wherever the item goes, while the end still follows the item's
 * end; [detachedEndOffsetMs] is the end's distance from the item's end. Both
 * detached is a free caption (no attachment, its own times). Neither set is
 * the caption as it always was.
 */
@Serializable
data class CaptionAttachment(
    val clip: ClipId,
    val offsetMs: Long = 0,
    val whole: Boolean = true,
    val lengthMs: Long? = null,
    val detachedStartOffsetMs: Long? = null,
    val detachedEndOffsetMs: Long? = null,
) {
    /** True when one side no longer follows the item. */
    val partlyDetached: Boolean get() = detachedStartOffsetMs != null || detachedEndOffsetMs != null
}

/**
 * A caption on a TEXT row. [style] holds only the user's changes to the
 * preset style. [attachedTo] is set for a caption made with "Add caption"
 * on a photo or video; a caption made on a text row ("+", "Add here")
 * is free and keeps its own times.
 */
@Serializable
@SerialName("text")
data class TextClip(
    override val id: ClipId,
    override val startMs: Long,
    override val durationMs: Long,
    val text: String,
    val style: CaptionStyleOverride = CaptionStyleOverride.NONE,
    override val animations: Animations = Animations.NONE,
    val attachedTo: CaptionAttachment? = null,
) : Clip {
    override fun withStartMs(ms: Long) = copy(startMs = ms)

    override fun withAnimations(animations: Animations) = copy(animations = animations)

    override fun withId(id: ClipId) = copy(id = id)
}

/**
 * A frame or overlay video on an OVERLAY row: the preset's frame, or one the
 * user added. It plays [trimStartMs]..[trimEndMs] of its file at [speed],
 * turned by [rotation] (cm-frame-item-controls); with [repeat] (Loop) that
 * part repeats to fill [durationMs] and the last copy is cut, otherwise
 * [durationMs] is at most what is left of it once ([onceMs]). A frame starts
 * [phaseMs] (file ms) into its part, so the second half of a split carries
 * on where the first stopped; repeating, every copy after the first plays the
 * whole part again, so turning Loop off and on again changes nothing else.
 * [key] keys out its green window (null draws it as it is). While it has an
 * [anchor], a side dragged by its handle keeps its distance
 * [detachedStartOffsetMs] from the span's start, or [detachedEndOffsetMs]
 * from its end, and the other side keeps following the span (see
 * [CaptionAttachment]).
 *
 * [area] (cm-frame-area) is where photos and videos go while this frame is
 * shown, in units of the frame's own picture before it is turned (0..1, y
 * down): the part the frame leaves free. Null for a frame the user added and
 * never set one for (photos then fill the canvas); on the preset frame, null
 * means the preset's own window.
 *
 * [place] (cm-place-others) is where it is drawn once moved or made smaller
 * on the preview or with Position: null where it always was.
 *
 * Its sound is the frame video's own (cm-frame-audio): it plays under the
 * video like music, at [volumeDb], with [fadeInMs] and [fadeOutMs], in step
 * with its picture, lowered while people talk as its row's Lower for talk
 * says, and silent while its row is muted. The preset's frame plays its sound
 * this way too since cm-frame-item-controls (before, it was a frame music
 * row of its own), starting at the preset's frame music level, and a frame
 * the user added at [FrameMusic.DEFAULT_GAIN_DB]. [soundLufs] is its sound's
 * measured loudness, kept once measured so the preview and the export play it
 * at one level; null until then, and for a file without sound (the preset's
 * own frame is measured when it is bound).
 */
@Serializable
@SerialName("overlay")
data class OverlayClip(
    override val id: ClipId,
    val media: MediaRef,
    override val startMs: Long,
    override val durationMs: Long,
    val sourceDurationMs: Long,
    val key: KeySpec? = null,
    val repeat: Boolean = true,
    val anchor: SpanAnchor? = null,
    override val animations: Animations = Animations.NONE,
    val detachedStartOffsetMs: Long? = null,
    val detachedEndOffsetMs: Long? = null,
    val area: NormRect? = null,
    val volumeDb: Double = FrameMusic.DEFAULT_GAIN_DB,
    val soundLufs: Double? = null,
    val trimStartMs: Long = 0,
    val trimEndMs: Long = sourceDurationMs,
    val speed: Speed = Speed.X1,
    val phaseMs: Long = 0,
    val rotation: Rotation = Rotation.R0,
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
    val place: FramePlace? = null,
) : Clip {
    /** The part of its file it plays, in file ms. */
    val partMs: Long get() = trimEndMs - trimStartMs

    /** One pass of its part on the timeline, at its speed. */
    val passMs: Long get() = speed.timelineMs(partMs)

    /** Its part played once from where it starts in it ([phaseMs]), on the timeline. */
    val onceMs: Long get() = speed.timelineMs(partMs - phaseMs)

    /** The longest it can be: its part once from where it starts, or without end while it repeats. */
    val longestMs: Long get() = if (repeat) Limits.MAX_MEDIA_MS else onceMs

    override fun withStartMs(ms: Long) = copy(startMs = ms)

    override fun withAnimations(animations: Animations) = copy(animations = animations)

    override fun withId(id: ClipId) = copy(id = id)
}

/**
 * Sound on an AUDIO row. It plays [trimStartMs]..[trimEndMs] of the source;
 * with [repeat] that range repeats to fill [durationMs], otherwise
 * [durationMs] is at most the range. Audio clips have no animations, only fades.
 * [detachedStartOffsetMs] and [detachedEndOffsetMs] are an anchored clip's
 * dragged sides, as distances from its span's edges, as on [OverlayClip].
 */
@Serializable
@SerialName("audio")
data class AudioClip(
    override val id: ClipId,
    val media: MediaRef,
    override val startMs: Long,
    override val durationMs: Long,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0,
    val trimEndMs: Long = sourceDurationMs,
    val repeat: Boolean = false,
    val volumeDb: Double = 0.0,
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
    val anchor: SpanAnchor? = null,
    val detachedStartOffsetMs: Long? = null,
    val detachedEndOffsetMs: Long? = null,
    /** Its words spoken in another voice (cm-voice-choice), or null for a plain sound. */
    val voiceOver: VoiceOver? = null,
) : Clip {
    override val animations: Animations get() = Animations.NONE

    override fun withStartMs(ms: Long) = copy(startMs = ms)

    override fun withAnimations(animations: Animations) = this

    override fun withId(id: ClipId) = copy(id = id)
}
