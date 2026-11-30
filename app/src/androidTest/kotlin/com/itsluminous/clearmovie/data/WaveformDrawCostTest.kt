package com.itsluminous.clearmovie.data

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.waveform.Peaks
import com.itsluminous.clearmovie.domain.waveform.SoundShape
import com.itsluminous.clearmovie.domain.waveform.WaveformPlan
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.random.Random

/**
 * What drawing the waveforms costs a frame on a phone (cm-audio-waveform):
 * the levels of every bar of a screenful of sound rows, as SoundWave works
 * them out each frame while the timeline scrolls, zooms or plays. Six rows of
 * 130 bars (a phone held upright, 3 dp a bar), from an hour-long song, at the
 * opening zoom, Fit all and the closest zoom. It must stay far under a frame
 * (16 ms), on a slow emulator too.
 */
@RunWith(AndroidJUnit4::class)
class WaveformDrawCostTest {
    @Test
    fun aScreenOfBarsCostsAFractionOfAFrame() {
        val random = Random(1)
        val peaks = Peaks(Peaks.BUCKET_US, ByteArray(360_000) { random.nextInt(256).toByte() })
        val shape = SoundShape(0, 3_600_000, repeat = false, volumeDb = -3.0, fadeInMs = 2000, fadeOutMs = 2000)
        val bars = 130
        val rows = 6
        // ms a bar covers: the closest zoom (3 dp at 240 dp/s), the opening zoom (32 dp/s), Fit all of the hour.
        for ((name, barMs) in listOf("close" to 12.5, "opening" to 93.75, "fit-all" to 3_600_000.0 / bars)) {
            repeat(50) { frame(peaks, shape, rows, bars, barMs, 0.0) }
            val frames = 200
            val start = System.nanoTime()
            var sum = 0f
            for (f in 0 until frames) sum += frame(peaks, shape, rows, bars, barMs, f * barMs * 7)
            val perFrameUs = (System.nanoTime() - start) / 1000.0 / frames
            Log.i(TAG, "$name: ${"%.0f".format(perFrameUs)} us a frame for $rows rows of $bars bars (check $sum)")
            assertThat(perFrameUs).isLessThan(4_000.0)
        }
    }

    private fun frame(
        peaks: Peaks,
        shape: SoundShape,
        rows: Int,
        bars: Int,
        barMs: Double,
        scrollMs: Double,
    ): Float {
        var sum = 0f
        for (r in 0 until rows) {
            for (k in 0 until bars) {
                val from = scrollMs + k * barMs
                sum += WaveformPlan.level(peaks, shape, 0, 3_600_000, from, from + barMs)
            }
        }
        return sum
    }

    private companion object {
        const val TAG = "WaveformDrawCost"
    }
}
