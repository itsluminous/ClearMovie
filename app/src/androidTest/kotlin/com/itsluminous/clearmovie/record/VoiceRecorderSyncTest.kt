package com.itsluminous.clearmovie.record

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.data.record.VoiceRecorder
import com.itsluminous.clearmovie.render.RenderHarness
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * A voice recording starts with the sound captured as the first picture
 * showed (cm-record-voice): the microphone runs from before that moment,
 * the frames before it are dropped, and the AAC encoder's own delay is
 * taken off. A click "said" exactly 1 s after the picture started must be
 * 1 s into the file as a player decodes it.
 */
@RunWith(AndroidJUnit4::class)
class VoiceRecorderSyncTest {
    @Test
    fun theFileStartsWithTheSoundCapturedAsThePictureStarted() {
        val mic = FakeMic()
        val file = File(RenderHarness.outDir, "record-sync.m4a").apply { delete() }
        val recorder = VoiceRecorder(mic, file)
        assertThat(recorder.start()).isTrue()
        // The countdown: the microphone is running before the picture moves.
        Thread.sleep(600)
        val pictureNs = System.nanoTime()
        mic.clicksAtNs += pictureNs + CLICK_AFTER_MS * 1_000_000
        recorder.startAt(pictureNs)
        Thread.sleep(2_000)
        val result = recorder.finish(wallNs = pictureNs + 2_000L * 1_000_000)
        assertThat(result.ok).isTrue()
        assertThat(result.timestamps).isEqualTo("microphone")
        assertThat(mic.released).isTrue()
        // What was recorded up to the stop (the file plays it after the encoder's priming), and nothing after it.
        assertThat(abs(result.durationMs - 2_000 - VoiceRecorder.ENCODER_DELAY_FRAMES * 1000 / 44_100)).isAtMost(30)

        val pcm = RenderHarness.decodeAudio(file)
        val onset = pcm.mono.indexOfFirst { abs(it) > 0.3f }
        assertWithMessage("no click in the file").that(onset).isAtLeast(0)
        val onsetMs = onset * 1000.0 / pcm.sampleRate
        val offsetMs = onsetMs - CLICK_AFTER_MS
        RenderHarness.report("record-sync: click at %.1f ms, wanted %d ms, offset %.1f ms".format(onsetMs, CLICK_AFTER_MS, offsetMs))
        assertWithMessage("click at $onsetMs ms").that(abs(offsetMs)).isAtMost(MAX_OFFSET_MS)
    }

    /**
     * Pause both (cm-record-pauses): the file is held where the picture was held, the
     * microphone is let go of, and after Resume a new one carries the same file on from the
     * moment the picture moved again. A click said 0.5 s before the pause and one 0.5 s after the
     * resume land 0.5 s either side of the pause in the file: one item, no gap, lined up.
     */
    @Test
    fun pauseBothCarriesTheFileOnLinedUpWithNoGap() {
        val mics = mutableListOf<FakeMic>()
        val file = File(RenderHarness.outDir, "record-sync-pause.m4a").apply { delete() }
        val recorder = VoiceRecorder(FakeMic().also { mics += it }, file, nextMic = { FakeMic().also { mics += it } })
        assertThat(recorder.start()).isTrue()
        Thread.sleep(600)
        val pictureNs = System.nanoTime()
        recorder.startAt(pictureNs)
        mics[0].clicksAtNs += pictureNs + 500L * 1_000_000
        Thread.sleep(1_100)
        // The picture was held 1 s after it started; the pause is asked for a moment later, as the editor does.
        recorder.pauseAt(pictureNs + 1_000L * 1_000_000)
        Thread.sleep(300)
        assertThat(mics[0].released).isTrue()
        // Paused for a while: nothing of it goes in the file.
        Thread.sleep(1_500)
        assertThat(recorder.resume()).isTrue()
        assertThat(mics).hasSize(2)
        Thread.sleep(300)
        val againNs = System.nanoTime()
        recorder.continueAt(againNs)
        mics[1].clicksAtNs += againNs + 500L * 1_000_000
        Thread.sleep(1_200)
        val result = recorder.finish(wallNs = againNs + 1_000L * 1_000_000)
        assertThat(result.ok).isTrue()
        assertThat(mics[1].released).isTrue()
        val pcm = RenderHarness.decodeAudio(file)
        val onsets = clickOnsetsMs(pcm)
        RenderHarness.report(
            "record-sync-pause: clicks at %s ms, wanted 500 and 1500; %d ms".format(
                onsets.map {
                    "%.1f".format(it)
                },
                result.durationMs,
            ),
        )
        // 1 s before the pause and 1 s after it, and the priming.
        assertThat(abs(result.durationMs - 2_000 - VoiceRecorder.ENCODER_DELAY_FRAMES * 1000 / 44_100)).isAtMost(30)
        assertThat(onsets).hasSize(2)
        assertWithMessage("first click at ${onsets[0]} ms").that(abs(onsets[0] - 500)).isAtMost(MAX_OFFSET_MS)
        assertWithMessage("second click at ${onsets[1]} ms").that(abs(onsets[1] - 1_500)).isAtMost(MAX_OFFSET_MS)
    }

    /** Stop while held by Pause both: the file ends where it was held, and no microphone is open. */
    @Test
    fun stopWhileHeldKeepsTheFileUpToThePause() {
        val mics = mutableListOf<FakeMic>()
        val file = File(RenderHarness.outDir, "record-sync-held-stop.m4a").apply { delete() }
        val recorder = VoiceRecorder(FakeMic().also { mics += it }, file, nextMic = { FakeMic().also { mics += it } })
        assertThat(recorder.start()).isTrue()
        Thread.sleep(400)
        val pictureNs = System.nanoTime()
        recorder.startAt(pictureNs)
        Thread.sleep(1_000)
        recorder.pauseAt(System.nanoTime())
        recorder.awaitMicOff()
        assertThat(mics.single().released).isTrue()
        Thread.sleep(500)
        val result = recorder.finish()
        assertThat(result.ok).isTrue()
        assertThat(recorder.ended).isTrue()
        assertThat(mics).hasSize(1)
        // About the 1 s said before the pause, and the priming; nothing of the held time.
        assertThat(result.durationMs).isIn(
            com.google.common.collect.Range
                .closed(1_000L, 1_150L),
        )
    }

    /** Cancel while held, or after Resume opened a new microphone: everything goes, every microphone is let go of. */
    @Test
    fun cancelWhileHeldOrAfterResumeDeletesTheFileAndLetsGoOfEveryMicrophone() {
        repeat(2) { round ->
            val mics = mutableListOf<FakeMic>()
            val file = File(RenderHarness.outDir, "record-sync-held-cancel.m4a").apply { delete() }
            val recorder = VoiceRecorder(FakeMic().also { mics += it }, file, nextMic = { FakeMic().also { mics += it } })
            assertThat(recorder.start()).isTrue()
            recorder.startAt(System.nanoTime())
            Thread.sleep(500)
            recorder.pauseAt(System.nanoTime())
            recorder.awaitMicOff()
            if (round == 1) assertThat(recorder.resume()).isTrue()
            recorder.cancel()
            assertThat(file.exists()).isFalse()
            assertThat(mics.all { it.released }).isTrue()
            assertThat(recorder.ended).isTrue()
            // Nothing can be resumed after that.
            assertThat(recorder.resume()).isFalse()
        }
    }

    /** Ended (Stop) while Resume opens a microphone: it is let go of at once and never records. */
    @Test
    fun anEndWhileResumingNeverHandsTheNewMicrophoneOver() {
        val mics = mutableListOf<FakeMic>()
        val file = File(RenderHarness.outDir, "record-sync-held-end.m4a").apply { delete() }
        lateinit var recorder: VoiceRecorder
        recorder =
            VoiceRecorder(FakeMic().also { mics += it }, file, nextMic = {
                // Stop lands while the new microphone opens.
                recorder.endAt(System.nanoTime())
                FakeMic().also { mics += it }
            })
        assertThat(recorder.start()).isTrue()
        recorder.startAt(System.nanoTime())
        Thread.sleep(500)
        recorder.pauseAt(System.nanoTime())
        recorder.awaitMicOff()
        assertThat(recorder.resume()).isFalse()
        assertThat(mics).hasSize(2)
        assertThat(mics.all { it.released }).isTrue()
        assertThat(recorder.finish().ok).isTrue()
    }

    /** Where each loud click starts in [pcm], in ms. */
    private fun clickOnsetsMs(pcm: RenderHarness.Pcm): List<Double> {
        val onsets = mutableListOf<Double>()
        var i = 0
        while (i < pcm.mono.size) {
            if (abs(pcm.mono[i]) > 0.3f) {
                onsets += i * 1000.0 / pcm.sampleRate
                // A click lasts 20 ms: the next one is well after it.
                i += pcm.sampleRate / 10
            } else {
                i++
            }
        }
        return onsets
    }

    private companion object {
        const val CLICK_AFTER_MS = 1_000L

        /** About one video frame at 30 per second. */
        const val MAX_OFFSET_MS = 15.0
    }
}
