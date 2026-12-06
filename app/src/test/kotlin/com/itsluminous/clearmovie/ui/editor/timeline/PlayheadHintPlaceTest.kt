package com.itsluminous.clearmovie.ui.editor.timeline

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Which ruler labels give way to the playhead's arrow (cm-playhead-offscreen-hint): whole, never cut in half. */
class PlayheadHintPlaceTest {
    /** A phone held upright: 6 dp + 329 dp of time span + 28 dp after it. */
    private val box = 363.0

    private fun hides(
        side: PlayheadSide?,
        start: Double,
        width: Double = 22.0,
    ) = PlayheadHintPlace.hidesLabel(side, start, width, box)

    @Test
    fun `with no arrow every label shows`() {
        for (x in listOf(0.0, 9.0, 200.0, 340.0)) assertThat(hides(null, x)).isFalse()
    }

    @Test
    fun `the arrow on the left hides a label starting under its box or within 8 dp of it, and no other`() {
        // The 0:00 label starts at 9 dp (6 dp of room, 3 dp in from its tick): under the 28 dp box.
        assertThat(hides(PlayheadSide.BEFORE, 9.0)).isTrue()
        assertThat(hides(PlayheadSide.BEFORE, 35.9)).isTrue()
        assertThat(hides(PlayheadSide.BEFORE, 36.0)).isFalse()
        // A label well into the view, and the one at the right end, stay.
        assertThat(hides(PlayheadSide.BEFORE, 200.0)).isFalse()
        assertThat(hides(PlayheadSide.BEFORE, 340.0)).isFalse()
    }

    @Test
    fun `the arrow on the right hides a label that would reach under it, whatever its width`() {
        // The box starts 28 dp from the right (335 dp); a label must end 8 dp before it, at 327 dp.
        assertThat(hides(PlayheadSide.AFTER, 305.0)).isFalse()
        assertThat(hides(PlayheadSide.AFTER, 305.1)).isTrue()
        // A wider label (larger text, or 10:00) gives way sooner.
        assertThat(hides(PlayheadSide.AFTER, 290.0, width = 40.0)).isTrue()
        // A label that would show half under the box.
        assertThat(hides(PlayheadSide.AFTER, 315.0)).isTrue()
        // Labels on the left stay.
        assertThat(hides(PlayheadSide.AFTER, 9.0)).isFalse()
    }

    @Test
    fun `a touch is on the arrow only within its 28 dp at its own edge, and never with no arrow`() {
        for (x in listOf(0.0, 14.0, 27.9)) assertThat(PlayheadHintPlace.tapsHint(PlayheadSide.BEFORE, x, box)).isTrue()
        for (x in listOf(-0.1, 28.0, 200.0, 350.0)) assertThat(PlayheadHintPlace.tapsHint(PlayheadSide.BEFORE, x, box)).isFalse()
        for (x in listOf(335.1, 350.0, 363.0)) assertThat(PlayheadHintPlace.tapsHint(PlayheadSide.AFTER, x, box)).isTrue()
        for (x in listOf(0.0, 14.0, 335.0, 363.1)) assertThat(PlayheadHintPlace.tapsHint(PlayheadSide.AFTER, x, box)).isFalse()
        for (x in listOf(0.0, 14.0, 350.0)) assertThat(PlayheadHintPlace.tapsHint(null, x, box)).isFalse()
    }
}
