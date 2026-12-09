package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** A box's place in its room (cm-pip-touch), and picture-in-picture rectangles from a corner or a place. */
class SpotTest {
    private val room = NormRect(0.1, 0.2, 0.6, 0.5)

    private fun assertRect(
        actual: NormRect,
        expected: NormRect,
    ) {
        assertThat(actual.x).isWithin(EPS).of(expected.x)
        assertThat(actual.y).isWithin(EPS).of(expected.y)
        assertThat(actual.w).isWithin(EPS).of(expected.w)
        assertThat(actual.h).isWithin(EPS).of(expected.h)
    }

    @Test
    fun `a spot is a share of the room left beside the box`() {
        assertRect(Spot(0.0, 0.0).place(room, 0.2, 0.1), NormRect(0.1, 0.2, 0.2, 0.1))
        assertRect(Spot(1.0, 1.0).place(room, 0.2, 0.1), NormRect(0.5, 0.6, 0.2, 0.1))
        assertRect(Spot.CENTRE.place(room, 0.2, 0.1), NormRect(0.3, 0.4, 0.2, 0.1))
        assertRect(Spot(0.25, 0.75).place(room, 0.2, 0.1), NormRect(0.2, 0.5, 0.2, 0.1))
        // A box as big as its room has no room to move: it fills it, whatever the spot.
        assertRect(Spot(0.9, 0.1).place(room, 0.6, 0.5), room)
        // A box larger than its room is centred on it.
        assertRect(Spot(0.0, 1.0).place(room, 0.8, 0.7), NormRect(0.0, 0.1, 0.8, 0.7))
    }

    @Test
    fun `a box's spot is read back from where it is, and one past an edge is taken back to it`() {
        val spot = Spot(0.3, 0.8)
        val box = spot.place(room, 0.2, 0.1)
        val back = Spot.of(box, room)
        assertThat(back.x).isWithin(EPS).of(0.3)
        assertThat(back.y).isWithin(EPS).of(0.8)
        assertThat(Spot.of(NormRect(-0.5, 0.9, 0.2, 0.1), room)).isEqualTo(Spot(0.0, 1.0))
        // No room one way: the middle.
        assertThat(Spot.of(NormRect(0.1, 0.3, 0.6, 0.1), room).x).isEqualTo(0.5)
    }

    @Test
    fun `a spot is valid only inside 0 to 1 each way`() {
        assertThat(Spot(0.0, 1.0).isValid).isTrue()
        assertThat(Spot.CENTRE.isValid).isTrue()
        assertThat(Spot(-0.01, 0.5).isValid).isFalse()
        assertThat(Spot(0.5, 1.01).isValid).isFalse()
        assertThat(Spot(Double.NaN, 0.5).isValid).isFalse()
        assertThat(Spot(0.5, Double.POSITIVE_INFINITY).isValid).isFalse()
    }

    /** The rectangle every version before schema 12 drew for a corner and a scale, copied as it was. */
    private fun before12(
        pip: PipPlacement,
        window: NormRect,
        canvasAspect: Double,
    ): NormRect {
        val w = (window.w * pip.scale).coerceAtMost(window.w)
        val h = (w * canvasAspect * 9.0 / 16.0).coerceAtMost(window.h)
        val mx = window.w * 0.03
        val my = (mx * canvasAspect).coerceAtMost((window.h - h) / 2)
        val left = pip.corner == Corner.TOP_LEFT || pip.corner == Corner.BOTTOM_LEFT
        val top = pip.corner == Corner.TOP_LEFT || pip.corner == Corner.TOP_RIGHT
        val x = if (left) window.x + mx else window.x + window.w - mx - w
        val y = if (top) window.y + my else window.y + window.h - my - h
        return NormRect(x.coerceAtLeast(window.x), y.coerceAtLeast(window.y), w, h)
    }

    @Test
    fun `a picture in picture with no spot is exactly where it was before schema 12`() {
        val windows = listOf(NormRect.FULL, NormRect(0.0094, 0.0222, 0.9813, 0.7741), room, NormRect(0.2, 0.0, 0.3, 1.0))
        val aspects = listOf(16.0 / 9, 9.0 / 16, 1.0)
        val scales = listOf(PipPlacement.MIN_SCALE, 0.3, PipPlacement.DEFAULT_SCALE, 0.6, PipPlacement.MAX_SCALE)
        for (w in windows) {
            for (a in aspects) {
                for (s in scales) {
                    for (c in Corner.entries) {
                        val pip = PipPlacement(c, s)
                        assertThat(pip.rectIn(w, a)).isEqualTo(before12(pip, w, a))
                    }
                }
            }
        }
    }

    @Test
    fun `a picture in picture with a spot sits there at its size, inside its room`() {
        val pip = PipPlacement(Corner.TOP_LEFT, 0.5, Spot(1.0, 0.5))
        val r = pip.rectIn(room, 16.0 / 9)
        val (w, h) = pip.sizeIn(room, 16.0 / 9)
        assertRect(r, NormRect(room.x + room.w - w, room.y + (room.h - h) / 2, w, h))
        assertThat(w).isWithin(EPS).of(0.3)
        assertThat(h).isWithin(EPS).of(0.3)
        assertThat(pip.inCorner).isFalse()
        // Every spot, at every size, in every shape: inside the room.
        for (a in listOf(16.0 / 9, 9.0 / 16, 1.0)) {
            for (s in listOf(PipPlacement.MIN_SCALE, 0.5, PipPlacement.MAX_SCALE)) {
                for (x in listOf(0.0, 0.33, 1.0)) {
                    for (y in listOf(0.0, 0.5, 1.0)) {
                        val b = PipPlacement(scale = s, spot = Spot(x, y)).rectIn(room, a)
                        assertThat(b.x).isAtLeast(room.x - EPS)
                        assertThat(b.y).isAtLeast(room.y - EPS)
                        assertThat(b.x + b.w).isAtMost(room.x + room.w + EPS)
                        assertThat(b.y + b.h).isAtMost(room.y + room.h + EPS)
                    }
                }
            }
        }
    }

    @Test
    fun `setPip keeps a valid spot and refuses one outside its room or on an item that is not picture in picture`() {
        val p = Fixtures.richProject()
        val moved = p.setPip(ClipId("pip1"), PipPlacement(Corner.BOTTOM_LEFT, 0.4, Spot(0.1, 0.9)))
        assertThat((moved.requireClip(ClipId("pip1")) as MediaClip).pip?.spot).isEqualTo(Spot(0.1, 0.9))
        assertThat(moved.validate()).isEmpty()
        val bad = (p.requireClip(ClipId("pip1")) as MediaClip).withPip(PipPlacement(spot = Spot(2.0, 0.5)))
        val broken = p.copy(tracks = p.tracks.map { t -> t.copy(clips = t.clips.map { if (it.id == bad.id) bad else it }) })
        assertThat(broken.validate()).isNotEmpty()
    }

    private companion object {
        const val EPS = 1e-9
    }
}
