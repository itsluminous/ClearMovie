package com.itsluminous.clearmovie.domain.record

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.record.RecordingSync.Sample
import org.junit.Assert.assertThrows
import org.junit.Test

/** Lining a voice recording up with the picture: the latency it measures and takes off (cm-record-voice). */
class RecordingSyncTest {
    private val ms = 1_000_000L

    /** A preview that was asked to play at 0 ns, sat still for [lagMs], then played at real speed from [startUs]. */
    private fun samples(
        startUs: Long,
        lagMs: Long,
        jitterUs: (Int) -> Long = { 0 },
    ): List<Sample> =
        (0 until 60).map { i ->
            val wall = i * 8 * ms
            val moved = ((wall - lagMs * ms) / 1000).coerceAtLeast(0)
            Sample(wall, startUs + moved + if (moved > 0) jitterUs(i) else 0)
        }

    @Test
    fun `the picture's start is found however long the player took to start`() {
        for (lag in listOf(0L, 37L, 180L, 420L)) {
            val start = RecordingSync.playbackStartNs(samples(12_000_000, lag), 12_000_000)
            assertThat(start).isEqualTo(lag * ms)
        }
    }

    @Test
    fun `one late reading of the position does not move the start`() {
        val noisy =
            samples(5_000_000, 200) { i ->
                if (i == 30) {
                    -90_000
                } else if (i % 2 == 0) {
                    2_000
                } else {
                    -2_000
                }
            }
        val start = requireNotNull(RecordingSync.playbackStartNs(noisy, 5_000_000))
        assertThat(start).isIn(
            com.google.common.collect.Range
                .closed(198 * ms, 202 * ms),
        )
    }

    @Test
    fun `nothing is known before the picture has moved`() {
        val still = (0 until 10).map { Sample(it * 10 * ms, 3_000_000 + 10_000) }
        assertThat(RecordingSync.playbackStartNs(still, 3_000_000)).isNull()
        assertThat(RecordingSync.playbackStartNs(emptyList(), 0)).isNull()
    }

    @Test
    fun `the microphone frame at a moment comes from its timestamp`() {
        // Frame 22050 reached the microphone at 1.5 s; 0.5 s later is 22050 more frames at 44.1 kHz.
        assertThat(RecordingSync.frameAt(2_000 * ms, 22_050, 1_500 * ms, 44_100)).isEqualTo(44_100)
        // Before the timestamp too (the picture started before the latest timestamp was taken).
        assertThat(RecordingSync.frameAt(1_000 * ms, 22_050, 1_500 * ms, 44_100)).isEqualTo(0)
        // Rounded to the nearest frame.
        assertThat(RecordingSync.frameAt(10_000, 0, 0, 48_000)).isEqualTo(0)
        assertThat(RecordingSync.frameAt(11_000, 0, 0, 48_000)).isEqualTo(1)
        assertThrows(IllegalArgumentException::class.java) { RecordingSync.frameAt(0, 0, 0, 0) }
    }

    @Test
    fun `the whole chain puts the first kept frame where the first picture showed`() {
        // The microphone started 3.2 s before the picture (the countdown) and its input runs 15 ms late.
        val rate = 44_100
        val micStartNs = -3_200 * ms
        val inputLatencyNs = 15 * ms
        val pictureNs = requireNotNull(RecordingSync.playbackStartNs(samples(8_000_000, 250), 8_000_000))
        // A timestamp read at 1 s: frame n reached the microphone at micStart + latency + n / rate.
        val anchorFrame = 4_096L * 46
        val anchorNs = micStartNs + inputLatencyNs + anchorFrame * 1_000_000_000L / rate
        val first = RecordingSync.frameAt(pictureNs, anchorFrame, anchorNs, rate)
        // Sound captured at the picture's start: 3.2 s + 0.25 s after the microphone started, less its latency.
        val expected = ((pictureNs - micStartNs - inputLatencyNs) * rate / 1_000_000_000L)
        assertThat(first).isIn(
            com.google.common.collect.Range
                .closed(expected - 1, expected + 1),
        )
    }

    @Test
    fun `lengths and times of frames`() {
        assertThat(RecordingSync.msOf(44_100, 44_100)).isEqualTo(1000)
        assertThat(RecordingSync.msOf(22_049, 44_100)).isEqualTo(499)
        assertThat(RecordingSync.msOf(0, 44_100)).isEqualTo(0)
        assertThat(RecordingSync.msOf(5, 0)).isEqualTo(0)
        assertThat(RecordingSync.ptsUs(44_100, 44_100)).isEqualTo(1_000_000)
        assertThat(RecordingSync.ptsUs(1024, 44_100)).isEqualTo(23_219)
    }

    @Test
    fun `a moved or held-up preview ends the recording, a short hold-up does not`() {
        val startNs = 100 * ms

        fun at(
            wallMs: Long,
            posUs: Long,
        ) = RecordingSync.leftTheRecording(Sample(wallMs * ms, posUs), startNs, 2_000_000)
        assertThat(at(1_100, 3_000_000)).isFalse()
        // The next item took 1 s to load: still recording.
        assertThat(at(2_100, 3_000_000)).isFalse()
        // Moved on by a seek.
        assertThat(at(1_100, 3_600_000)).isTrue()
        // Moved back, or held for over 3 s (a call).
        assertThat(at(1_100, 1_000_000)).isFalse()
        assertThat(at(4_200, 1_000_000)).isTrue()
        assertThat(at(5_200, 3_000_000)).isTrue()
    }

    @Test
    fun `a file's first session drops the encoder's priming, a later one carries the file on from its exact frame`() {
        // The first session: frame 44100 was captured as the picture showed, so the file (after its 2048 frames of
        // priming) starts with frame 44100 + 2048.
        assertThat(RecordingSync.keepFromFrame(44_100, firstSession = true, encoderDelayFrames = 2048)).isEqualTo(46_148)
        // After Pause both, the file goes on with the frame captured as the picture moved again.
        assertThat(RecordingSync.keepFromFrame(8_000, firstSession = false, encoderDelayFrames = 2048)).isEqualTo(8_000)
        // A microphone that started after that moment: below 0, that much silence goes first.
        assertThat(RecordingSync.keepFromFrame(-300, firstSession = false, encoderDelayFrames = 2048)).isEqualTo(-300)
    }

    @Test
    fun `a pause cuts at the frame captured then, the end keeps the priming's worth more`() {
        assertThat(RecordingSync.keepUntilFrame(88_200, atPause = true, encoderDelayFrames = 2048)).isEqualTo(88_200)
        assertThat(RecordingSync.keepUntilFrame(88_200, atPause = false, encoderDelayFrames = 2048)).isEqualTo(90_248)
    }

    @Test
    fun `two seconds before a pause and one after it play as three seconds, lined up with the picture`() {
        // Session one: the picture started at 10 s, the frame captured then is 22050 (the microphone started 0.5 s
        // before). Held at 2 s of picture: cut at the frame captured at 12 s.
        val rate = 44_100
        val ns = 1_000_000_000L
        val run1 = RecordingSync.Run(10 * ns, 0)
        val from1 = RecordingSync.keepFromFrame(RecordingSync.frameAt(run1.startNs, 0, 9 * ns + ns / 2, rate), true, 2048)
        val until1 = RecordingSync.keepUntilFrame(RecordingSync.frameAt(run1.wallNsAt(2_000_000), 0, 9 * ns + ns / 2, rate), true, 2048)
        // Session two: a new microphone from 30 s; the picture moves again at 30.2 s; Stop at 31.2 s.
        val from2 = RecordingSync.keepFromFrame(RecordingSync.frameAt(30 * ns + ns / 5, 0, 30 * ns, rate), false, 2048)
        val until2 = RecordingSync.keepUntilFrame(RecordingSync.frameAt(31 * ns + ns / 5, 0, 30 * ns, rate), false, 2048)
        // The file: the priming, then both sessions' frames, with nothing between them.
        val frames = 2048 + (until1 - from1) + (until2 - from2)
        assertThat(frames).isEqualTo(3L * rate + 2048)
        // The pause falls 2 s into the file, where the picture was held.
        assertThat(2048 + (until1 - from1)).isEqualTo(2L * rate)
    }

    @Test
    fun `the picture's place now is the median of what the latest readings say, so one late reading changes nothing`() {
        val readings =
            listOf(
                Sample(100 * ms, 3_000_000),
                Sample(150 * ms, 3_050_000),
                // Read late: says 80 ms less than it should.
                Sample(200 * ms, 3_020_000),
                Sample(250 * ms, 3_150_000),
                Sample(300 * ms, 3_200_000),
            )
        assertThat(RecordingSync.positionAt(readings, 400 * ms)).isEqualTo(3_300_000)
        assertThat(RecordingSync.positionAt(readings.take(2), 400 * ms)).isEqualTo(3_300_000)
        assertThat(RecordingSync.positionAt(emptyList(), 400 * ms)).isNull()
    }
}
