package com.itsluminous.clearmovie.domain.model

import kotlinx.serialization.Serializable
import kotlin.math.abs

/**
 * How a photo or video on MAIN sits in its picture area (cm-place-others):
 * [zoom] times the size its fill or fit gives it, at [spot]. [Spot.x] and
 * [Spot.y] are shares of the room beside the picture each way, as for a
 * [Spot], except that a picture larger than its area that way is moved
 * across it: 0 shows its left (or top) edge at the area's, 1 its right (or
 * bottom) edge at the area's. So a zoomed or cropped picture always covers
 * its area, and a fitted one stays inside it. No view (null) is the
 * picture as before schema 14: its fill or fit, in the middle.
 */
@Serializable
data class PictureView(
    val zoom: Double = 1.0,
    val spot: Spot = Spot.CENTRE,
) {
    /** A zoom in range and a spot in 0..1. */
    val isValid: Boolean get() = zoom.isFinite() && zoom in MIN_ZOOM..MAX_ZOOM && spot.isValid

    /** The picture as its fill or fit alone gives it: the same as no view. */
    val isPlain: Boolean get() = abs(zoom - 1.0) < EPSILON && abs(spot.x - 0.5) < EPSILON && abs(spot.y - 0.5) < EPSILON

    /**
     * Where the picture lands (canvas units) when its fill or fit makes it
     * [fitW] x [fitH] in [window]: zoomed, at [spot]. It may reach past the
     * window, which then clips it.
     */
    fun rectIn(
        window: NormRect,
        fitW: Double,
        fitH: Double,
    ): NormRect {
        val w = fitW * zoom
        val h = fitH * zoom
        return NormRect(window.x + (window.w - w) * spot.x, window.y + (window.h - h) * spot.y, w, h)
    }

    companion object {
        const val MIN_ZOOM = 1.0
        const val MAX_ZOOM = 4.0
        val PLAIN = PictureView()
        private const val EPSILON = 1e-9

        /** The view, at [zoom], that puts the picture at [rect] in [window] (where [rect] reaches past an edge, back to it). */
        fun of(
            rect: NormRect,
            window: NormRect,
            zoom: Double,
        ): PictureView = PictureView(zoom, Spot(share(rect.x - window.x, window.w - rect.w), share(rect.y - window.y, window.h - rect.h)))

        private fun share(
            offset: Double,
            left: Double,
        ): Double = if (abs(left) <= EPSILON) 0.5 else (offset / left).coerceIn(0.0, 1.0) + 0.0 // never -0.0

        /**
         * The size (canvas units) a picture [pictureAspect] wide per unit of
         * height, as it is shown (turned), takes in [window] on a canvas
         * [canvasAspect] wide per unit of height: covering it ([Fit.FILL_CROP])
         * or inside it.
         */
        fun fitted(
            fit: Fit,
            pictureAspect: Double,
            window: NormRect,
            canvasAspect: Double,
        ): Pair<Double, Double> {
            // In units of the canvas height, both ways.
            val ww = window.w * canvasAspect
            val wh = window.h
            if (!(pictureAspect > 0.0) || !pictureAspect.isFinite() || ww <= 0.0 || wh <= 0.0) return window.w to window.h
            val wider = pictureAspect > ww / wh
            val byWidth = if (fit == Fit.FILL_CROP) !wider else wider
            val (w, h) = if (byWidth) ww to ww / pictureAspect else wh * pictureAspect to wh
            return w / canvasAspect to h
        }
    }
}

/**
 * Where a frame is drawn on the video (cm-place-others): [scale] times its
 * usual size, at [spot] on the whole canvas (see [Spot]), so it is always
 * inside the picture. Its picture area, where photos and videos go, moves
 * and scales with it. No place (null) is the frame as before schema 14.
 */
@Serializable
data class FramePlace(
    val scale: Double = 1.0,
    val spot: Spot = Spot.CENTRE,
) {
    /** A scale in range and a spot in 0..1. */
    val isValid: Boolean get() = scale.isFinite() && scale in MIN_SCALE..MAX_SCALE && spot.isValid

    /** At its usual size, in the middle: the same as no place. */
    val isPlain: Boolean get() = abs(scale - 1.0) < EPSILON && abs(spot.x - 0.5) < EPSILON && abs(spot.y - 0.5) < EPSILON

    /** The frame drawn at [usual] (its box before it was placed), at this place. */
    fun rectIn(usual: NormRect): NormRect = spot.place(NormRect.FULL, usual.w * scale, usual.h * scale)

    companion object {
        const val MIN_SCALE = 0.3
        const val MAX_SCALE = 1.0
        private const val EPSILON = 1e-9

        /** The place that puts a frame usually at [usual] at [rect]: its scale, and its spot on the canvas. */
        fun of(
            rect: NormRect,
            usual: NormRect,
        ): FramePlace = FramePlace(if (usual.w > 0.0) rect.w / usual.w else 1.0, Spot.of(rect, NormRect.FULL))
    }
}
