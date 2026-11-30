package com.itsluminous.clearmovie.domain.waveform

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The waveform shows the part of the file that plays, as heard
 * (cm-audio-waveform): a file of one second each of silence, -30 dB and
 * -6 dB, then -6 dB to its end at 6 s.
 */
class WaveformPlanTest {
    private val steps = listOf(Peaks.SILENT_DB, -30.0, -6.0, -6.0, -6.0, -6.0)
    private val peaks = Peaks(Peaks.BUCKET_US, ByteArray(600) { Peaks.quantize(steps[it / 100]) })
    private val whole = SoundShape(0, 6000, repeat = false, volumeDb = 0.0, fadeInMs = 0, fadeOutMs = 0)

    private fun level(
        shape: SoundShape,
        startMs: Long,
        endMs: Long,
        fromMs: Double,
        toMs: Double = fromMs + 50,
    ) = WaveformPlan.level(peaks, shape, startMs, endMs, fromMs, toMs)

    @Test
    fun `silence is flat, quiet is small and loud is tall`() {
        val silent = level(whole, 0, 6000, 500.0)
        val quiet = level(whole, 0, 6000, 1500.0)
        val loud = level(whole, 0, 6000, 2500.0)
        assertThat(silent).isEqualTo(0f)
        assertThat(quiet).isWithin(0.02f).of(WaveformPlan.heightOf(-30.0))
        assertThat(loud).isWithin(0.02f).of(WaveformPlan.heightOf(-6.0))
        assertThat(quiet).isLessThan(0.5f)
        assertThat(loud).isGreaterThan(0.8f)
    }

    @Test
    fun `a trimmed item starts where its trim starts, and an item later on the timeline is shifted`() {
        val trimmed = whole.copy(trimStartMs = 1000, trimEndMs = 3000)
        // At 10 s on the timeline; its first second is the file's quiet one, its second the loud one.
        assertThat(level(trimmed, 10_000, 12_000, 10_500.0)).isWithin(0.02f).of(WaveformPlan.heightOf(-30.0))
        assertThat(level(trimmed, 10_000, 12_000, 11_500.0)).isWithin(0.02f).of(WaveformPlan.heightOf(-6.0))
        // Nothing outside the item.
        assertThat(level(trimmed, 10_000, 12_000, 9_000.0)).isEqualTo(0f)
        assertThat(level(trimmed, 10_000, 12_000, 12_100.0)).isEqualTo(0f)
    }

    @Test
    fun `the two parts of a split item each show their own stretch`() {
        // Split at 1.5 s: the first part plays 0..1.5 s of the file, the second 1.5..6 s from 1.5 s on.
        val first = whole.copy(trimEndMs = 1500)
        val second = whole.copy(trimStartMs = 1500)
        assertThat(level(first, 0, 1500, 200.0)).isEqualTo(0f)
        assertThat(level(second, 1500, 6000, 1600.0)).isWithin(0.02f).of(WaveformPlan.heightOf(-30.0))
        assertThat(level(second, 1500, 6000, 3000.0)).isWithin(0.02f).of(WaveformPlan.heightOf(-6.0))
    }

    @Test
    fun `volume moves every bar, and the lowest volume flattens it`() {
        val down = whole.copy(volumeDb = -20.0)
        assertThat(level(down, 0, 6000, 2500.0)).isWithin(0.02f).of(WaveformPlan.heightOf(-26.0))
        assertThat(level(whole.copy(volumeDb = -60.0), 0, 6000, 2500.0)).isEqualTo(0f)
        // Louder than full scale is drawn full.
        assertThat(level(whole.copy(volumeDb = 12.0), 0, 6000, 2500.0)).isEqualTo(1f)
    }

    @Test
    fun `fades rise from flat and fall to flat in amplitude`() {
        val faded = whole.copy(trimStartMs = 2000, fadeInMs = 1000, fadeOutMs = 1000)
        // Half way up the fade the amplitude is half: 6 dB down.
        assertThat(level(faded, 0, 4000, 475.0)).isWithin(0.03f).of(WaveformPlan.heightOf(-12.0))
        assertThat(level(faded, 0, 4000, 0.0, 10.0)).isLessThan(0.2f)
        assertThat(level(faded, 0, 4000, 2000.0)).isWithin(0.02f).of(WaveformPlan.heightOf(-6.0))
        assertThat(level(faded, 0, 4000, 3990.0, 4000.0)).isLessThan(0.2f)
        assertThat(WaveformPlan.fadeDb(faded, 4000.0, 4000.0)).isEqualTo(Peaks.SILENT_DB)
    }

    @Test
    fun `a repeated item shows its range again after each join`() {
        val loop = whole.copy(trimStartMs = 500, trimEndMs = 1500, repeat = true)
        // Each copy: 0.5 s of silence, then 0.5 s quiet.
        assertThat(level(loop, 0, 3000, 200.0)).isEqualTo(0f)
        assertThat(level(loop, 0, 3000, 700.0)).isWithin(0.02f).of(WaveformPlan.heightOf(-30.0))
        assertThat(level(loop, 0, 3000, 1200.0)).isEqualTo(0f)
        assertThat(level(loop, 0, 3000, 1700.0)).isWithin(0.02f).of(WaveformPlan.heightOf(-30.0))
        // A narrow bar on a join is flat (the sound dips there); a wide one over it shows the sound beside it.
        assertThat(level(loop, 0, 3000, 990.0, 1010.0)).isEqualTo(0f)
        assertThat(level(loop, 0, 3000, 700.0, 1300.0)).isWithin(0.02f).of(WaveformPlan.heightOf(-30.0))
        assertThat(level(loop, 0, 3000, 0.0, 2500.0)).isWithin(0.02f).of(WaveformPlan.heightOf(-30.0))
    }

    @Test
    fun `a repeated item dips to flat at each join, as it plays`() {
        // The loud part of the file (2..6 s), repeated over 12 s: joins at 4 s and 8 s, each dipping over 1 s.
        val loop = whole.copy(trimStartMs = 2000, trimEndMs = 6000, repeat = true)
        assertThat(level(loop, 0, 12_000, 3990.0, 4010.0)).isLessThan(0.1f)
        assertThat(level(loop, 0, 12_000, 3500.0)).isWithin(0.03f).of(WaveformPlan.heightOf(-12.0))
        assertThat(level(loop, 0, 12_000, 2000.0)).isWithin(0.02f).of(WaveformPlan.heightOf(-6.0))
        // No dip at the start or after the last copy's end.
        assertThat(level(loop, 0, 12_000, 0.0, 50.0)).isWithin(0.02f).of(WaveformPlan.heightOf(-6.0))
    }

    @Test
    fun `while its start handle is dragged, a straight item keeps its sound where it is`() {
        val trimmed = whole.copy(trimStartMs = 1000)
        val shown = WaveformPlan.shownShape(trimmed, 10_000, 10_500)
        assertThat(shown.trimStartMs).isEqualTo(1500)
        // The same timeline moment reads the same part of the file either way.
        assertThat(level(shown, 10_500, 15_000, 11_200.0)).isEqualTo(level(trimmed, 10_000, 15_000, 11_200.0))
        // Dragged back before the file's start, it stays at the file's start.
        assertThat(WaveformPlan.shownShape(trimmed, 10_000, 8_000).trimStartMs).isEqualTo(0)
        // A repeated item's range starts at its new start.
        val loop = trimmed.copy(repeat = true)
        assertThat(WaveformPlan.shownShape(loop, 10_000, 10_500)).isEqualTo(loop)
    }

    @Test
    fun `a file shorter than its item is silent past its end`() {
        assertThat(level(whole, 0, 8000, 7000.0)).isEqualTo(0f)
    }
}
