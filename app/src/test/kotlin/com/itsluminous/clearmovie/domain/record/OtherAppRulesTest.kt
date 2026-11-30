package com.itsluminous.clearmovie.domain.record

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.record.FloatingPosition.Area
import org.junit.Test

/** Record from another app's rules (cm-record-other-app): silence, where clips go, and the floating button's place. */
class OtherAppRulesTest {
    private val phone = Area(width = 1080, height = 2400, top = 110, bottom = 66)

    @Test
    fun `a clip under about -60 dBFS heard nothing, a quiet one did`() {
        // -90 dBFS (the Gemini app on a phone) is a peak of about 1; -40 dBFS about 328.
        assertThat(OtherAppTake.isSilent(0)).isTrue()
        assertThat(OtherAppTake.isSilent(1)).isTrue()
        assertThat(OtherAppTake.isSilent(32)).isTrue()
        assertThat(OtherAppTake.isSilent(33)).isFalse()
        assertThat(OtherAppTake.isSilent(328)).isFalse()
        assertThat(OtherAppTake.isSilent(32767)).isFalse()
    }

    @Test
    fun `a Stop before the capture opened, or straight after Record, is too short even when the encoder wrote its padding`() {
        // Seen on CI: the capture opened after Stop and a 47 ms clip of padding was saved.
        val ms = 1_000_000L

        fun outcome(
            ok: Boolean,
            tapMs: Long,
            openMs: Long,
            loudest: Int = 20_000,
        ) = OtherAppTake.outcome(ok, tapMs * ms, openMs * ms, loudest)
        assertThat(outcome(true, tapMs = 300, openMs = -200)).isEqualTo(OtherAppTake.Outcome.TOO_SHORT)
        assertThat(outcome(true, tapMs = 2_000, openMs = -1)).isEqualTo(OtherAppTake.Outcome.TOO_SHORT)
        assertThat(outcome(true, tapMs = 499, openMs = 400)).isEqualTo(OtherAppTake.Outcome.TOO_SHORT)
        assertThat(outcome(false, tapMs = 100, openMs = 50, loudest = 0)).isEqualTo(OtherAppTake.Outcome.TOO_SHORT)
    }

    @Test
    fun `a capture that opened late still keeps a real clip`() {
        val ms = 1_000_000L
        // 0.5 s after the tap, though only 0.1 s after a slow capture opened: kept.
        assertThat(OtherAppTake.outcome(true, 500 * ms, 100 * ms, 20_000)).isEqualTo(OtherAppTake.Outcome.SAVE)
        assertThat(OtherAppTake.outcome(true, 2_000 * ms, 1_600 * ms, 20_000)).isEqualTo(OtherAppTake.Outcome.SAVE)
        assertThat(OtherAppTake.outcome(true, 2_000 * ms, 1_600 * ms, 0)).isEqualTo(OtherAppTake.Outcome.SILENT)
        assertThat(OtherAppTake.outcome(false, 2_000 * ms, 1_600 * ms, 20_000)).isEqualTo(OtherAppTake.Outcome.FAILED)
    }

    @Test
    fun `clips follow one another, then go back to the playhead when the video is used up`() {
        assertThat(OtherAppTake.nextStart(cursorMs = 4_000, startMs = 2_000, videoEndMs = 20_000)).isEqualTo(4_000)
        // Under a second left where the last one ended: at the playhead the session started from, on another row.
        assertThat(OtherAppTake.nextStart(cursorMs = 19_500, startMs = 2_000, videoEndMs = 20_000)).isEqualTo(2_000)
        assertThat(OtherAppTake.nextStart(cursorMs = 19_500, startMs = 19_200, videoEndMs = 20_000)).isNull()
        assertThat(OtherAppTake.nextStart(cursorMs = 19_000, startMs = 0, videoEndMs = 20_000)).isEqualTo(19_000)
    }

    @Test
    fun `a finger that moves less than the touch slop is a tap, further is a drag`() {
        val slop = 24f
        assertThat(FloatingPosition.isDrag(0f, 0f, slop)).isFalse()
        assertThat(FloatingPosition.isDrag(10f, 10f, slop)).isFalse()
        assertThat(FloatingPosition.isDrag(24f, 0f, slop)).isFalse()
        assertThat(FloatingPosition.isDrag(18f, 18f, slop)).isTrue()
        assertThat(FloatingPosition.isDrag(0f, -30f, slop)).isTrue()
    }

    @Test
    fun `the button is kept whole on the screen, clear of the status and navigation bars`() {
        val w = 300
        val h = 150
        assertThat(FloatingPosition.clamp(-50, -50, w, h, phone)).isEqualTo(0 to 110)
        assertThat(FloatingPosition.clamp(5_000, 5_000, w, h, phone)).isEqualTo(780 to 2184)
        assertThat(FloatingPosition.clamp(400, 900, w, h, phone)).isEqualTo(400 to 900)
        // A cutout at the side of a phone held sideways.
        val sideways = Area(width = 2400, height = 1080, top = 60, bottom = 0, left = 110, right = 66)
        assertThat(FloatingPosition.clamp(0, 2_000, w, h, sideways)).isEqualTo(110 to 930)
        assertThat(FloatingPosition.clamp(3_000, 0, w, h, sideways)).isEqualTo(2034 to 60)
    }

    @Test
    fun `a button bigger than its room stays at the top left of the free area`() {
        assertThat(FloatingPosition.clamp(500, 500, 2_000, 3_000, phone)).isEqualTo(0 to 110)
        assertThat(FloatingPosition.fromFraction(1f, 1f, 2_000, 3_000, phone)).isEqualTo(0 to 110)
    }

    @Test
    fun `its place is remembered as a part of the screen and comes back there`() {
        val (fx, fy) = FloatingPosition.toFraction(390, 1147, 300, 150, phone)
        assertThat(FloatingPosition.fromFraction(fx, fy, 300, 150, phone)).isEqualTo(390 to 1147)
        // Turned sideways: the same part of the screen.
        val sideways = Area(width = 2400, height = 1080, top = 60, bottom = 0)
        val (x, y) = FloatingPosition.fromFraction(fx, fy, 300, 150, sideways)
        assertThat(x).isEqualTo(1050)
        assertThat(y).isEqualTo(495)
    }

    @Test
    fun `a new install puts it at the right edge, a third of the way down`() {
        val (x, y) = FloatingPosition.fromFraction(FloatingPosition.DEFAULT_FX, FloatingPosition.DEFAULT_FY, 300, 150, phone)
        assertThat(x).isEqualTo(780)
        assertThat(y).isEqualTo(110 + Math.round(0.33f * (2400 - 66 - 150 - 110)))
    }
}
