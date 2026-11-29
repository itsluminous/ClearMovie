package com.itsluminous.clearmovie.data

import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.data.preset.AndroidMediaProbe
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * How long the loudness check takes for a long video, to keep its deadline
 * ([AndroidMediaProbe.LOUDNESS_TOTAL_NS]) far above it. Run by hand: put a
 * video of 16 minutes or more, `long-16min.mp4`, in the app's external
 * files folder under `realmedia/` (run the test once first so the app makes
 * that folder, then `adb push` into it); without it the test is skipped, so
 * CI never runs it. Never commit such media.
 */
@RunWith(AndroidJUnit4::class)
class LongLoudnessTimingTest {
    @Test
    fun aSixteenMinuteVideoIsMeasuredWellWithinTheDeadline() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Made by the app, so a file `adb push`ed into it is readable by the app.
        val external = context.getExternalFilesDir(null)
        assumeTrue("no external storage", external != null)
        val dir = File(checkNotNull(external), "realmedia").apply { mkdirs() }
        val file = File(dir, "long-16min.mp4")
        assumeTrue("long video not provided", file.isFile)
        val probe = AndroidMediaProbe(context = context)
        repeat(RUNS) { run ->
            val bindStart = System.nanoTime()
            val facts = runBlocking { probe.probe(file, emptyList(), measureLoudness = true) }
            val bindMs = (System.nanoTime() - bindStart) / 1_000_000
            val linkStart = System.nanoTime()
            val lufs = runBlocking { probe.loudnessOf(context, Uri.fromFile(file)) }
            val linkMs = (System.nanoTime() - linkStart) / 1_000_000
            Log.i(TAG, "run $run: probe with loudness ${bindMs}ms (${facts?.loudnessLufs} LUFS), loudnessOf ${linkMs}ms ($lufs LUFS)")
            assertThat(facts?.loudnessLufs).isNotNull()
            assertThat(lufs).isNotNull()
            // A tenth of the deadline at most, so a phone ten times slower still finishes.
            assertThat(maxOf(bindMs, linkMs)).isLessThan(AndroidMediaProbe.LOUDNESS_TOTAL_NS / 1_000_000 / 10)
        }
    }

    private companion object {
        const val TAG = "LongLoudnessTiming"
        const val RUNS = 3
    }
}
