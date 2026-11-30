package com.itsluminous.clearmovie.render

import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PresetMedia
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.closingMessage
import com.itsluminous.clearmovie.domain.model.totalDurationMs
import com.itsluminous.clearmovie.render.RenderHarness.fixture
import com.itsluminous.clearmovie.render.RenderHarness.frameAt
import com.itsluminous.clearmovie.render.RenderHarness.report
import com.itsluminous.clearmovie.render.RenderHarness.rgb
import com.itsluminous.clearmovie.render.RenderHarness.savePng
import com.itsluminous.clearmovie.render.RenderHarness.toneDb
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/**
 * A video made with a preset like Spasht Dhaara (an intro, a keyed frame over the whole video and a spoken ending,
 * the bundled preset with the test files), exported (cm-ending-audio): the spoken ending plays over the last video,
 * which goes on playing and sounding under it, lowered; the video ends with that video, with no held frame and no
 * time added after it. Timeline: intro 0-2 s, photo 2-5 s, video 5-8 s (550 Hz), the closing message's 300 Hz
 * speech 5-8 s.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class ClosingMessageRenderTest {
    @Test
    fun theSpokenEndingPlaysOverTheLastVideoAndTheVideoEndsWithIt() {
        val ids = SequentialIds("cm")
        val project =
            ProjectFactory
                .fromPreset(ProjectId("closing"), RenderHarness.preset, PresetMedia(introMs = 2000, frameMs = 12000, endingMs = 3000), ids)
                .addToMain(
                    listOf(
                        PhotoClip(ids.clipId(), fixture("photo_quadrants.png"), 3000),
                        VideoClip(ids.clipId(), fixture("clip_light.mp4"), sourceDurationMs = 3000),
                    ),
                    ids = ids,
                )
        assertThat(project.totalDurationMs()).isEqualTo(8000)
        assertThat(project.closingMessage()!!.startMs to project.closingMessage()!!.endMs).isEqualTo(5000L to 8000L)
        val out = RenderHarness.export(RenderPlanBuilder(RenderHarness.preset).build(project), "closing-message")
        val failures = mutableListOf<String>()

        // No tail: the file ends with the last video (one frame and an AAC frame of slack).
        val videoUs = RenderHarness.durationUs(out.file)
        report("closing-message duration %.3f s, want 8.000".format(Locale.ROOT, videoUs / 1e6))
        if (videoUs !in 7_900_000L..8_100_000L) failures += "the video is ${videoUs / 1000} ms long, want 8000"

        // The last video is on screen under the speech, in the frame's window, up to the end.
        val window = RenderHarness.preset.frame!!.contentRect
        val light = rgb(frameAt(File(RenderHarness.fixtureDir, "clip_light.mp4"), 2_500_000), 0.5, 0.6)
        for (t in listOf(5.5, 7.5, 7.9)) {
            val f = frameAt(out.file, (t * 1_000_000).toLong())
            savePng(f, "closing-message-t%.1f".format(Locale.ROOT, t))
            val got = rgb(f, window.x + window.w * 0.5, window.y + window.h * 0.6)
            report("closing-message t=$t window ${got.toList()} video ${light.toList()}")
            if (!RenderHarness.close(got, light, 14)) failures += "t=$t shows ${got.toList()}, not the last video ${light.toList()}"
        }

        // The speech plays at its file's level over the video, whose own sound goes on under it, lowered 20 dB.
        val pcm = RenderHarness.decodeAudio(out.file)
        val speech = toneDb(pcm, 300.0, 5.9, 6.8)
        val speechFile = toneDb(RenderHarness.decodeAudio(File(RenderHarness.fixtureDir, "speech.m4a")), 300.0, 0.9, 1.8)
        val videoSound = toneDb(pcm, 550.0, 5.9, 6.8)
        val photoTime = toneDb(pcm, 300.0, 2.9, 3.8)
        report(
            "closing-message speech %.2f dBFS (file %.2f), video 550 Hz under it %.2f dBFS, 300 Hz before it %.2f dBFS"
                .format(Locale.ROOT, speech, speechFile, videoSound, photoTime),
        )
        if (kotlin.math.abs(speech - speechFile) > 2.0) failures += "the speech is $speech dB, its file $speechFile dB"
        // The clip's -20 dBFS tone, lowered by the closing message's -20 dB.
        if (kotlin.math.abs(videoSound - -40.0) > 3.0) failures += "the video's sound under the speech is $videoSound dB, want -40"
        // Nothing of the speech before it starts.
        if (photoTime > speech - 30) failures += "300 Hz before the closing message is $photoTime dB"
        assertWithMessage(failures.joinToString("; ")).that(failures).isEmpty()
    }
}
