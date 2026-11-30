package com.itsluminous.clearmovie.data

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.media.AndroidWaveformDecoder
import com.itsluminous.clearmovie.data.media.AndroidWaveforms
import com.itsluminous.clearmovie.render.RenderHarness
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The waveform decoder on a real phone's codecs (cm-audio-waveform): the
 * frame fixture's soundtrack is a 1 kHz tone at an amplitude of 0.1 for its
 * whole 12 s (scripts/make-fixtures.sh), so every second after the first
 * reads about -23 dBFS RMS, and its picture-only file has no levels.
 */
@RunWith(AndroidJUnit4::class)
class WaveformDecoderDeviceTest {
    @Test
    fun aKnownToneReadsAtItsLevelForItsWholeLength(): Unit =
        runBlocking {
            val file = File(RenderHarness.fixtureDir, "frame.mp4")
            val peaks = checkNotNull(AndroidWaveformDecoder(RenderHarness.context).decode(Uri.fromFile(file)))
            assertThat(peaks.durationUs).isAtLeast(11_900_000)
            // From the second second: the encoder's first 0.3 s wobble up to 3 dB louder (ffmpeg reads that second
            // as -22.9 dB too), and the loudest 10 ms of a range is what a bar shows.
            for (s in 1 until 11) {
                assertThat(peaks.maxDb(s * 1_000_000L + 100_000, s * 1_000_000L + 900_000)).isWithin(1.5).of(-23.0)
            }
        }

    @Test
    fun aFileWithoutSoundHasNoLevels(): Unit =
        runBlocking {
            val file = File(RenderHarness.fixtureDir, "frame_neargreen.mp4")
            assertThat(AndroidWaveformDecoder(RenderHarness.context).decode(Uri.fromFile(file))).isNull()
        }

    @Test
    fun theStoreKeepsTheLevelsInTheAppsCache(): Unit =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val root = File(RenderHarness.context.cacheDir, "waveform-test").apply { deleteRecursively() }
                val uri = Uri.fromFile(File(RenderHarness.fixtureDir, "intro.mp4"))
                val first = checkNotNull(AndroidWaveforms(RenderHarness.context, root, scope).peaks(uri))
                assertThat(root.listFiles()!!.single().name).endsWith(".wave")
                val again = checkNotNull(AndroidWaveforms(RenderHarness.context, root, scope).peaks(uri))
                assertThat(again.bytes()).isEqualTo(first.bytes())
                root.deleteRecursively()
            } finally {
                scope.cancel()
            }
        }
}
