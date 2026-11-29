package com.itsluminous.clearmovie.domain.record

import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.record.RecordingTake.Mode
import com.itsluminous.clearmovie.domain.record.RecordingTake.Sound
import org.junit.Test

/** One recording with its pauses (cm-record-pauses): the items it makes, where they start, and where their sound is cut. */
class RecordingTakeTest {
    private val ms = 1_000_000L
    private val s = 1_000 * ms

    @Test
    fun `without a pause one item starts at the playhead once the picture moves`() {
        val take = RecordingTake(startUs = 4_000_000)
        assertThat(take.canPause).isFalse()
        // The picture is seen moving 10 s into the phone's clock.
        assertThat(take.moved(10 * s)).isEqualTo(Sound.BEGINS)
        assertThat(take.canPause).isTrue()
        assertThat(take.itemStartsUs).containsExactly(4_000_000L)
        // Seen twice is still one run.
        assertThat(take.moved(11 * s)).isNull()
        assertThat(take.run).isEqualTo(RecordingSync.Run(10 * s, 4_000_000))
    }

    @Test
    fun `nothing pauses before the picture has been seen moving`() {
        val take = RecordingTake(startUs = 0)
        assertThat(take.pauseVoice(5 * s)).isFalse()
        assertThat(take.pauseBoth(0, 5 * s)).isNull()
        assertThat(take.resumeVoice(5 * s)).isNull()
        assertThat(take.resume()).isNull()
        assertThat(take.mode).isEqualTo(Mode.VOICE)
    }

    @Test
    fun `pause voice ends the item and resume voice starts a new one where the picture is, with no item in the gap`() {
        val take = RecordingTake(startUs = 2_000_000)
        take.moved(100 * s)
        // 3 s said, then Pause voice: the video plays on.
        assertThat(take.pauseVoice(103 * s)).isTrue()
        assertThat(take.mode).isEqualTo(Mode.VIDEO_ONLY)
        assertThat(take.pauseVoice(104 * s)).isFalse()
        // 4.25 s later the microphone is on again: the picture is at 2 + 7.25 s then.
        assertThat(take.resumeVoice(107 * s + 250 * ms)).isEqualTo(9_250_000L)
        assertThat(take.mode).isEqualTo(Mode.VOICE)
        // Again, later on.
        take.pauseVoice(110 * s)
        assertThat(take.resumeVoice(115 * s)).isEqualTo(17_000_000L)
        assertThat(take.itemStartsUs).containsExactly(2_000_000L, 9_250_000L, 17_000_000L).inOrder()
    }

    @Test
    fun `pause both cuts the item at the tap and resume carries the same item on from where the picture was held`() {
        val take = RecordingTake(startUs = 1_000_000)
        take.moved(50 * s)
        // Tapped 2.5 s after the picture started, with the picture held at 1 + 2.5 s: the sound is cut at the tap.
        assertThat(take.pauseBoth(heldUs = 3_500_000, nowNs = 52 * s + 500 * ms)).isEqualTo(52 * s + 500 * ms)
        assertThat(take.mode).isEqualTo(Mode.PAUSED)
        assertThat(take.canPause).isFalse()
        assertThat(take.run).isNull()
        assertThat(take.runFromUs).isEqualTo(3_500_000)
        // Resume: the same item goes on, from where the picture moves again.
        assertThat(take.resume()).isTrue()
        assertThat(take.moved(80 * s)).isEqualTo(Sound.CONTINUES)
        assertThat(take.run).isEqualTo(RecordingSync.Run(80 * s, 3_500_000))
        // A second Pause both: cut at its own tap, held where the picture is.
        assertThat(take.pauseBoth(heldUs = 5_000_000, nowNs = 81 * s + 500 * ms)).isEqualTo(81 * s + 500 * ms)
        assertThat(take.runFromUs).isEqualTo(5_000_000)
        assertThat(take.resume()).isTrue()
        assertThat(take.moved(90 * s)).isEqualTo(Sound.CONTINUES)
        assertThat(take.itemStartsUs).containsExactly(1_000_000L)
    }

    @Test
    fun `after a hold-up of the picture pause both still keeps everything said up to the tap`() {
        val take = RecordingTake(startUs = 0)
        take.moved(10 * s)
        // The picture fell 0.8 s behind (the next item loading), and is held at 2.2 s when tapped at 13 s.
        assertThat(take.pauseBoth(heldUs = 2_200_000, nowNs = 13 * s)).isEqualTo(13 * s)
        assertThat(take.runFromUs).isEqualTo(2_200_000)
    }

    @Test
    fun `pause both while the voice is paused holds no item, and resume plays the video on with the voice still off`() {
        val take = RecordingTake(startUs = 0)
        take.moved(10 * s)
        take.pauseVoice(12 * s)
        // Nothing to cut: no item is being recorded.
        assertThat(take.pauseBoth(heldUs = 2_000_000, nowNs = 13 * s)).isNull()
        // Resume keeps the user's choice: the video plays on and the microphone stays off.
        assertThat(take.resume()).isFalse()
        assertThat(take.mode).isEqualTo(Mode.VIDEO_ONLY)
        assertThat(take.moved(30 * s)).isNull()
        assertThat(take.run).isEqualTo(RecordingSync.Run(30 * s, 2_000_000))
        // Resume voice then starts a new item where the picture is: 2 s + 1.5 s.
        assertThat(take.resumeVoice(31 * s + 500 * ms)).isEqualTo(3_500_000L)
        assertThat(take.itemStartsUs).containsExactly(0L, 3_500_000L).inOrder()
    }

    @Test
    fun `a pause right as the run starts is cut at the run's start and held where it started, never before`() {
        val take = RecordingTake(startUs = 6_000_000)
        take.moved(20 * s)
        assertThat(take.pauseBoth(heldUs = 5_990_000, nowNs = 20 * s - 5 * ms)).isEqualTo(20 * s)
        assertThat(take.runFromUs).isEqualTo(6_000_000)
    }

    @Test
    fun `resume voice starts where the preview was read, a hold-up while the voice was off included`() {
        val take = RecordingTake(startUs = 0)
        take.moved(10 * s)
        take.pauseVoice(12 * s)
        // Steady playback would be at 5 s at 15 s; the preview says 4.6 s (it was held up 0.4 s).
        assertThat(take.resumeVoice(15 * s, pictureUs = 4_600_000)).isEqualTo(4_600_000L)
        assertThat(take.itemStartsUs).containsExactly(0L, 4_600_000L).inOrder()
    }

    @Test
    fun `the voice paused, the picture's moving start is not an item`() {
        val take = RecordingTake(startUs = 0)
        take.moved(10 * s)
        take.pauseVoice(11 * s)
        take.pauseBoth(heldUs = 2_000_000, nowNs = 12 * s)
        // A run seen while paused counts for nothing.
        assertThat(take.moved(12 * s)).isNull()
        assertThat(take.run).isNull()
    }

    @Test
    fun `after a hold-up a quick resume voice starts after the item before ends, never over it`() {
        val take = RecordingTake(startUs = 0)
        take.moved(10 * s)
        // Pause voice at 30 s: steady playback is at 20 s, where the item's file ends (and its last 46 ms).
        take.pauseVoice(30 * s)
        // Resumed 1 s later, but the preview says 19.5 s: it fell 1.5 s behind on the way.
        assertThat(take.resumeVoice(31 * s, pictureUs = 19_500_000)).isEqualTo(20_000_000L + RecordingTake.TAIL_US)
        // Without a hold-up, where the preview is.
        take.pauseVoice(40 * s)
        assertThat(take.resumeVoice(45 * s, pictureUs = 35_000_000)).isEqualTo(35_000_000L)
    }

    @Test
    fun `the voice of an item reaches as far as was said in time, through its pauses`() {
        // A first item from 0, recording since 10 s: at 12.5 s its voice is 2.5 s in.
        assertThat(RecordingTake.voiceAtUs(0, 0, 10 * s, 12 * s + 500 * ms)).isEqualTo(2_500_000L)
        // Continued after a Pause both that held 2.5 s of it, recording again since 30 s: at 31 s, 3.5 s.
        assertThat(RecordingTake.voiceAtUs(0, 2_500 * ms, 30 * s, 31 * s)).isEqualTo(3_500_000L)
        // A Resume voice item from 7 s, recording since 50 s: at 50.4 s, 7.4 s; held (not recording now), as it was.
        assertThat(RecordingTake.voiceAtUs(7_000_000, 0, 50 * s, 50 * s + 400 * ms)).isEqualTo(7_400_000L)
        assertThat(RecordingTake.voiceAtUs(7_000_000, 400 * ms, null, 99 * s)).isEqualTo(7_400_000L)
    }

    @Test
    fun `held where the voice is, nothing is counted as behind, and with the voice paused nothing is`() {
        val take = RecordingTake(startUs = 0)
        take.moved(10 * s)
        // The preview fell 0.8 s behind, but the editor held it where the voice is.
        take.pauseBoth(heldUs = 3_000_000, nowNs = 13 * s, voiceUs = 3_000_000)
        assertThat(take.behindUs).isEqualTo(0)
        take.resume()
        take.moved(20 * s)
        take.pauseVoice(22 * s, itemEndUs = 5_000_000)
        // The voice paused: a picture held behind steady playback carries no voice ahead of it.
        take.pauseBoth(heldUs = 5_500_000, nowNs = 23 * s)
        assertThat(take.behindUs).isEqualTo(0)
    }

    @Test
    fun `resume voice starts after where the item before really ends, not where steady playback was`() {
        val take = RecordingTake(startUs = 0)
        take.moved(10 * s)
        // Steady playback would be at 20 s; the item's voice reaches 19.2 s (it started behind).
        take.pauseVoice(30 * s, itemEndUs = 19_200_000)
        assertThat(take.resumeVoice(31 * s, pictureUs = 19_400_000)).isEqualTo(19_400_000L)
    }

    @Test
    fun `what the picture fell behind before pause both is counted on into the next run`() {
        val take = RecordingTake(startUs = 0)
        take.moved(10 * s)
        // Tapped at 13 s with the picture held at 2.2 s: 0.8 s behind steady playback.
        take.pauseBoth(heldUs = 2_200_000, nowNs = 13 * s)
        assertThat(take.behindUs).isEqualTo(800_000)
        take.resume()
        take.moved(20 * s)
        // Another 0.5 s behind before the next Pause both.
        take.pauseBoth(heldUs = 3_700_000, nowNs = 22 * s)
        assertThat(take.behindUs).isEqualTo(1_300_000)
    }

    @Test
    fun `a run gives the picture's place at a moment and the moment of a place`() {
        val run = RecordingSync.Run(startNs = 40 * s, startUs = 3_000_000)
        assertThat(run.positionUs(41 * s + 500 * ms)).isEqualTo(4_500_000)
        assertThat(run.wallNsAt(4_500_000)).isEqualTo(41 * s + 500 * ms)
        assertThat(run.wallNsAt(1_000_000)).isEqualTo(40 * s)
    }
}
