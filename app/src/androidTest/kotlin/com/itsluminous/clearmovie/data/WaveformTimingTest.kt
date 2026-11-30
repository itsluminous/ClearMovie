package com.itsluminous.clearmovie.data

import android.net.Uri
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.media.AndroidWaveformDecoder
import com.itsluminous.clearmovie.data.media.AndroidWaveforms
import com.itsluminous.clearmovie.data.preset.AndroidMediaProbe
import com.itsluminous.clearmovie.domain.waveform.Peaks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.concurrent.thread

/**
 * How long, and how much memory, reading an hour of sound's levels takes
 * (cm-audio-waveform), to keep it inside [AndroidWaveformDecoder.TOTAL_NS] and
 * no slower than the app's own loudness decode of the same sound.
 * Run by hand: put an hour-long sound, `long-60min.m4a` (a quiet tone with a
 * loud first second every minute), in the app's external files folder under
 * `realmedia/`; without it the test is skipped, so CI never runs it. Never
 * commit such media.
 */
@RunWith(AndroidJUnit4::class)
class WaveformTimingTest {
    @Test
    fun anHourIsReadOnceWellWithinTheDeadlineAndInLittleMemory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val external = context.getExternalFilesDir(null)
        assumeTrue("no external storage", external != null)
        // `-e waveFile <name>` measures another file in the same folder (a shorter one to compare).
        val name = InstrumentationRegistry.getArguments().getString("waveFile") ?: "long-60min.m4a"
        val file = File(File(checkNotNull(external), "realmedia").apply { mkdirs() }, name)
        val minutes = name.removePrefix("long-").substringBefore("min").toIntOrNull() ?: 60
        assumeTrue("long sound not provided", file.isFile)
        val uri = Uri.fromFile(file)
        // The codec's own speed on this device, for comparison: the app's loudness meter decodes the first 10 minutes.
        val baseStart = System.nanoTime()
        val lufs = runBlocking { AndroidMediaProbe(context = context).loudnessOf(context, uri) }
        val baseMs = (System.nanoTime() - baseStart) / 1_000_000
        Log.i(TAG, "codec baseline: loudness of the first 10 minutes ${baseMs}ms ($lufs LUFS)")
        val runtime = Runtime.getRuntime()
        runtime.gc()
        val heapBefore = runtime.totalMemory() - runtime.freeMemory()
        val nativeBefore = Debug.getNativeHeapAllocatedSize()
        var peakHeap = heapBefore
        var sampling = true
        val sampler =
            thread {
                while (sampling) {
                    peakHeap = maxOf(peakHeap, runtime.totalMemory() - runtime.freeMemory())
                    Thread.sleep(50)
                }
            }
        val start = System.nanoTime()
        val peaks = runBlocking { AndroidWaveformDecoder(context).decode(uri) }
        val decodeMs = (System.nanoTime() - start) / 1_000_000
        sampling = false
        sampler.join()
        val nativeAfter = Debug.getNativeHeapAllocatedSize()
        checkNotNull(peaks)
        Log.i(
            TAG,
            "decode ${decodeMs}ms for ${peaks.durationUs / 1_000_000}s of sound, ${peaks.size} levels; " +
                "Java heap peak +${(peakHeap - heapBefore) / 1024} KB over ${heapBefore / 1024} KB, " +
                "native heap ${(nativeAfter - nativeBefore) / 1024} KB after",
        )
        assertThat(peaks.durationUs).isAtLeast(minutes * 60_000_000L - 1_000_000)
        // The loud first second of each minute, and the quiet rest.
        for (minute in listOf(0, minutes / 3, minutes - 1)) {
            val at = minute * 60_000_000L
            assertThat(peaks.maxDb(at + 100_000, at + 900_000)).isGreaterThan(-12.0)
            assertThat(peaks.maxDb(at + 5_000_000, at + 55_000_000)).isLessThan(-25.0)
        }
        // Drawing the whole hour at Fit all (about 120 bars) asks the table a few thousand steps, not 360 000 reads.
        val drawStart = System.nanoTime()
        repeat(120) { i -> peaks.maxDb(i * minutes * 500_000L, (i + 1) * minutes * 500_000L) }
        val drawUs = (System.nanoTime() - drawStart) / 1000
        Log.i(TAG, "120 bars across the hour: ${drawUs}us")
        // Inside the deadline with room to spare, and no slower than the app's existing decode on this device.
        assertThat(decodeMs).isLessThan(AndroidWaveformDecoder.TOTAL_NS / 1_000_000 / 2)
        // The codec sets the pace: within half as long again as the loudness check's decode of the same sound.
        assertThat(decodeMs).isLessThan(baseMs * maxOf(minutes, 10) / 10 * 3 / 2)
        assertThat(peakHeap - heapBefore).isLessThan(16L * 1024 * 1024)
        assertThat(drawUs).isLessThan(16_000)

        // The second time it comes from the phone's cache.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val root = File(context.cacheDir, "waveform-timing").apply { deleteRecursively() }
            val first = System.nanoTime()
            runBlocking { AndroidWaveforms(context, root, scope).peaks(uri) }
            val firstMs = (System.nanoTime() - first) / 1_000_000
            val again = System.nanoTime()
            val cached: Peaks? = runBlocking { AndroidWaveforms(context, root, scope).peaks(uri) }
            val againMs = (System.nanoTime() - again) / 1_000_000
            Log.i(
                TAG,
                "store: first ${firstMs}ms, from the phone's cache ${againMs}ms, file ${root.listFiles()?.sumOf { it.length() }} bytes",
            )
            assertThat(cached?.bytes()).isEqualTo(peaks.bytes())
            assertThat(againMs).isLessThan(2_000)
            root.deleteRecursively()
        } finally {
            scope.cancel()
        }
    }

    private companion object {
        const val TAG = "WaveformTiming"
    }
}
