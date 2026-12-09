package com.itsluminous.clearmovie.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

/** A photo's or video's zoom and place in its picture area, and a frame's place (cm-place-others). */
class PlacingTest {
    private val window = NormRect(0.1, 0.1, 0.8, 0.6)

    @Test
    fun `a picture's fill or fit size covers or fits its window by its shape`() {
        // A 16:9 canvas, a window 0.8 x 0.6 of it: 1.4222 x 0.6 in units of the canvas height.
        val aspect = 16.0 / 9
        val (fw, fh) = PictureView.fitted(Fit.FILL_CROP, 1.0, window, aspect)
        // A square picture covers it by width: as wide as the window, taller than it.
        assertThat(fw).isWithin(1e-9).of(0.8)
        assertThat(fh).isWithin(1e-9).of(0.8 * aspect)
        val (bw, bh) = PictureView.fitted(Fit.FIT_BARS, 1.0, window, aspect)
        // Fitted, it is as tall as the window.
        assertThat(bh).isWithin(1e-9).of(0.6)
        assertThat(bw).isWithin(1e-9).of(0.6 / aspect)
        // No shape known: it fills the window exactly.
        assertThat(PictureView.fitted(Fit.FILL_CROP, Double.NaN, window, aspect)).isEqualTo(0.8 to 0.6)
    }

    @Test
    fun `a zoomed picture moves across its window from edge to edge and always covers it`() {
        val view = PictureView(2.0, Spot(0.0, 1.0))
        val r = view.rectIn(window, 0.8, 0.6)
        assertThat(r.w).isWithin(1e-9).of(1.6)
        // Its left edge at the window's left, its bottom edge at the window's bottom.
        assertThat(r.x).isWithin(1e-9).of(window.x)
        assertThat(r.y + r.h).isWithin(1e-9).of(window.y + window.h)
        assertThat(PictureView(2.0, Spot(1.0, 0.0)).rectIn(window, 0.8, 0.6).let { it.x + it.w }).isWithin(1e-9).of(window.x + window.w)
        // A fitted, smaller picture moves inside its window instead.
        val small = PictureView(1.0, Spot(0.0, 0.5)).rectIn(window, 0.4, 0.6)
        assertThat(small.x).isWithin(1e-9).of(window.x)
        // Back from a rectangle: the same view, and one past an edge is taken back to it.
        assertThat(PictureView.of(r, window, 2.0)).isEqualTo(view)
        val past = PictureView.of(NormRect(r.x + 0.5, r.y - 0.9, r.w, r.h), window, 2.0)
        assertThat(past.spot).isEqualTo(Spot(0.0, 1.0))
        // As wide as its window: in the middle that way, whatever the rectangle says.
        assertThat(PictureView.of(NormRect(0.3, 0.1, 0.8, 0.6), window, 1.0).spot).isEqualTo(Spot.CENTRE)
    }

    @Test
    fun `a plain view and a plain place are none, and only values in range are valid`() {
        assertThat(PictureView.PLAIN.isPlain).isTrue()
        assertThat(PictureView(1.0, Spot(0.5, 0.5)).isPlain).isTrue()
        assertThat(PictureView(1.0, Spot(0.0, 0.5)).isPlain).isFalse()
        assertThat(PictureView(1.2).isPlain).isFalse()
        assertThat(PictureView(0.99).isValid).isFalse()
        assertThat(PictureView(4.01).isValid).isFalse()
        assertThat(PictureView(Double.NaN).isValid).isFalse()
        assertThat(PictureView(2.0, Spot(-0.1, 0.0)).isValid).isFalse()
        assertThat(FramePlace().isPlain).isTrue()
        assertThat(FramePlace(0.29).isValid).isFalse()
        assertThat(FramePlace(1.01).isValid).isFalse()
        assertThat(FramePlace(0.3, Spot(1.0, 1.0)).isValid).isTrue()
    }

    @Test
    fun `a frame is made smaller and moved inside the canvas, and its place read back`() {
        val usual = NormRect(0.125, 0.0, 0.75, 1.0)
        val place = FramePlace(0.5, Spot(1.0, 0.0))
        val r = place.rectIn(usual)
        assertThat(r.w).isWithin(1e-9).of(0.375)
        assertThat(r.h).isWithin(1e-9).of(0.5)
        assertThat(r.x + r.w).isWithin(1e-9).of(1.0)
        assertThat(r.y).isWithin(1e-9).of(0.0)
        assertThat(FramePlace.of(r, usual)).isEqualTo(place)
        // Full size in the middle is where it always was.
        assertThat(FramePlace().rectIn(usual)).isEqualTo(usual)
        assertThat(FramePlace().rectIn(NormRect.FULL)).isEqualTo(NormRect.FULL)
    }

    @Test
    fun `a view goes only on a photo or video on MAIN, a place only on a frame, and normal is stored as none`() {
        val rich = Fixtures.richProject(placed = false)
        val zoomed = rich.setView(ClipId("photo1"), PictureView(2.5, Spot(0.2, 0.8)))
        assertThat((zoomed.requireClip(ClipId("photo1")) as MediaClip).view).isEqualTo(PictureView(2.5, Spot(0.2, 0.8)))
        assertThat(zoomed.validate()).isEmpty()
        assertThat((zoomed.setView(ClipId("photo1"), PictureView.PLAIN).requireClip(ClipId("photo1")) as MediaClip).view).isNull()
        assertThrows(IllegalArgumentException::class.java) { rich.setView(ClipId("card1"), PictureView(2.0)) }
        assertThrows(IllegalArgumentException::class.java) { rich.setView(ClipId("pip1"), PictureView(2.0)) }
        val moved = rich.setFramePlace(ClipId("sparkle"), FramePlace(0.4, Spot(0.0, 0.0)))
        assertThat((moved.requireClip(ClipId("sparkle")) as OverlayClip).place).isEqualTo(FramePlace(0.4, Spot(0.0, 0.0)))
        assertThat((moved.setFramePlace(ClipId("sparkle"), FramePlace()).requireClip(ClipId("sparkle")) as OverlayClip).place).isNull()
        assertThrows(IllegalArgumentException::class.java) { rich.setFramePlace(ClipId("photo1"), FramePlace(0.5)) }
        // A view and a place go with the item: a duplicate, a split and a replaced frame keep them.
        val split = zoomed.setView(ClipId("video1"), PictureView(2.0)).splitClip(ClipId("video1"), 2000, ClipId("video1b"))
        assertThat((split.requireClip(ClipId("video1b")) as MediaClip).view).isEqualTo(PictureView(2.0))
        val replaced = moved.replaceFrame(ClipId("sparkle"), MediaRef.Copied("other.mp4"), 3000)
        assertThat((replaced.requireClip(ClipId("sparkle")) as OverlayClip).place).isEqualTo(FramePlace(0.4, Spot(0.0, 0.0)))
        val copied = zoomed.duplicateClip(ClipId("photo1"))
        assertThat(copied.mainClips.filterIsInstance<PhotoClip>().count { it.view == PictureView(2.5, Spot(0.2, 0.8)) }).isEqualTo(2)
        // Replace on a MAIN photo keeps its zoom and place, as it keeps its fill or fit.
        val swapped = zoomed.replaceMainItem(ClipId("photo1"), PhotoClip(ClipId("new"), Fixtures.media("new"), 3000))
        assertThat((swapped.requireClip(ClipId("photo1")) as MediaClip).view).isEqualTo(PictureView(2.5, Spot(0.2, 0.8)))
        // Off MAIN a zoom means nothing: a file with one is refused.
        val pip =
            rich.copy(
                tracks =
                    rich.tracks.map { t ->
                        t.copy(
                            clips =
                                t.clips.map {
                                    if (it.id ==
                                        ClipId("pip1")
                                    ) {
                                        (it as MediaClip).withView(PictureView(2.0))
                                    } else {
                                        it
                                    }
                                },
                        )
                    },
            )
        assertThat(pip.validate()).isNotEmpty()
    }
}
