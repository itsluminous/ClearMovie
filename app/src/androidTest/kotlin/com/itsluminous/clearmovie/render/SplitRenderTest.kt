package com.itsluminous.clearmovie.render

import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.AudioClip
import com.itsluminous.clearmovie.domain.model.AudioRole
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.Corner
import com.itsluminous.clearmovie.domain.model.MediaRef
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.PipPlacement
import com.itsluminous.clearmovie.domain.model.Project
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.SpokenLanguage
import com.itsluminous.clearmovie.domain.model.VideoClip
import com.itsluminous.clearmovie.domain.model.VoiceChoice
import com.itsluminous.clearmovie.domain.model.VoiceOver
import com.itsluminous.clearmovie.domain.model.VoicePhrase
import com.itsluminous.clearmovie.domain.model.VoiceRecordingFiles
import com.itsluminous.clearmovie.domain.model.WordsSource
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.splitClip
import com.itsluminous.clearmovie.render.RenderHarness.deltaE
import com.itsluminous.clearmovie.render.RenderHarness.fixture
import com.itsluminous.clearmovie.render.RenderHarness.frameAt
import com.itsluminous.clearmovie.render.RenderHarness.report
import com.itsluminous.clearmovie.render.RenderHarness.rgb
import com.itsluminous.clearmovie.render.RenderHarness.savePng
import com.itsluminous.clearmovie.render.RenderHarness.toneDb
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10

/**
 * Split on items off MAIN, exported (cm-split-all-audio-video): the same
 * project exported whole and with a picture-in-picture video, a music item
 * and a voiced voice item each split in two plays the same across every cut,
 * with no gap, jump or doubled sound, and the same picture frame by frame; a
 * video split on MAIN too. The videos are intro.mp4 (a dark block that moves
 * every frame, so a dropped or repeated frame shows, and a 660 Hz tone); the
 * music is 1 kHz (frame.mp4's track); the voice's made voice is 300 Hz with a
 * 4 Hz tremolo (speech.m4a; its recording, clip_light.mp4 at 550 Hz, must not
 * be heard). Timeline: MAIN video 0-2 s cut at 1.0 s, then an 8 s photo;
 * picture-in-picture video 3-5 s cut at 4.0 s; music 0-9.5 s (fades of 1 s)
 * cut at 5.5 s; voice 6-9 s cut at 7.2 s.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class SplitRenderTest {
    private val voiceFile = VoiceRecordingFiles.nameFor("split0voice0made")

    private fun whole(): Project {
        // The voice made for the item, as a file in the project's folder (the fixture folder here).
        File(RenderHarness.fixtureDir, "speech.m4a").copyTo(File(RenderHarness.fixtureDir, voiceFile), overwrite = true)
        val ids = SequentialIds("w")
        return ProjectFactory
            .blank(ProjectId("split"), ids)
            .addToMain(
                listOf(
                    VideoClip(ClipId("mv"), fixture("intro.mp4"), sourceDurationMs = 2_000),
                    PhotoClip(ids.clipId(), fixture("photo_blue.png"), 8_000),
                ),
                ids = ids,
            ).addTimedClip(
                VideoClip(
                    ClipId("pv"),
                    fixture("intro.mp4"),
                    sourceDurationMs = 2_000,
                    startMs = 3_000,
                    pip = PipPlacement(Corner.TOP_RIGHT, 0.5),
                ),
                ids = ids,
            ).addTimedClip(
                AudioClip(
                    ClipId("m"),
                    fixture("frame.mp4"),
                    startMs = 0,
                    durationMs = 9_500,
                    sourceDurationMs = 12_000,
                    trimStartMs = 500,
                    trimEndMs = 10_000,
                    fadeInMs = 1_000,
                    fadeOutMs = 1_000,
                ),
                AudioRole.MUSIC,
                ids,
            ).addTimedClip(
                AudioClip(
                    ClipId("v"),
                    fixture("clip_light.mp4"),
                    startMs = 6_000,
                    durationMs = 3_000,
                    sourceDurationMs = 3_000,
                    voiceOver =
                        VoiceOver(
                            VoiceChoice.BRITISH_MALE,
                            SpokenLanguage.ENGLISH,
                            WordsSource.SPOKEN,
                            listOf(VoicePhrase(0, "Welcome"), VoicePhrase(2_000, "everyone")),
                            MediaRef.Copied(voiceFile),
                        ),
                ),
                AudioRole.VOICE,
                ids,
            )
    }

    private fun Project.splitAll(): Project =
        splitClip(ClipId("mv"), 1_000, ClipId("mv2"))
            .splitClip(ClipId("pv"), 1_000, ClipId("pv2"))
            .splitClip(ClipId("m"), 5_500, ClipId("m2"))
            .splitClip(ClipId("v"), 1_200, ClipId("v2"))

    @After
    fun tearDown() {
        File(RenderHarness.fixtureDir, voiceFile).delete()
    }

    @Test
    fun aSplitPictureInPictureVideoMusicAndVoicePlayTheSameAcrossEachCut() {
        val project = whole()
        val split = project.splitAll()
        val plan = RenderPlanBuilder(RenderHarness.preset)
        val before = RenderHarness.export(plan.build(project), "split-before")
        val after = RenderHarness.export(plan.build(split), "split-after")
        val a = RenderHarness.decodeAudio(before.file)
        val b = RenderHarness.decodeAudio(after.file)
        val failures = mutableListOf<String>()

        // Each tone, in 30 ms windows from 150 ms before its cut to 150 ms after: the split export within 1 dB
        // of the whole one (a gap would drop it, a doubled sound raise it by 6 dB, a jump in the file change it).
        val cuts =
            listOf(
                Triple("MAIN video 660 Hz", 660.0, 1.0),
                Triple("picture-in-picture video 660 Hz", 660.0, 4.0),
                Triple("music 1 kHz", 1000.0, 5.5),
                Triple("voice 300 Hz", 300.0, 7.2),
            )
        for ((name, freq, cut) in cuts) {
            var t = cut - 0.15
            while (t < cut + 0.15 - 1e-9) {
                val was = toneDb(a, freq, t, t + 0.03)
                val now = toneDb(b, freq, t, t + 0.03)
                report("split %s %.2f-%.2f s: whole %.2f dBFS, split %.2f dBFS".format(Locale.ROOT, name, t, t + 0.03, was, now))
                if (abs(now - was) > 1.0) failures += "$name at %.2f s: %.2f dB, whole %.2f dB".format(Locale.ROOT, t, now, was)
                t += 0.03
            }
            // The samples themselves, 100 ms either side of the cut: what differs, against the signal.
            val diff = differenceDb(a, b, cut - 0.1, cut + 0.1)
            report("split %s difference over %.2f-%.2f s: %.1f dB below the signal".format(Locale.ROOT, name, cut - 0.1, cut + 0.1, -diff))
            if (diff >
                -20.0
            ) {
                failures += "$name: split export differs from the whole one by %.1f dB around the cut".format(Locale.ROOT, diff)
            }
        }
        // The voice plays the voice made for it on both parts, never its recording.
        val recording = toneDb(b, 550.0, 6.2, 8.8)
        report("split voice recording 550 Hz on the split parts: %.2f dBFS".format(Locale.ROOT, recording))
        if (recording > -50.0) failures += "the voice's recording is heard (%.1f dBFS)".format(Locale.ROOT, recording)

        // Every frame from 100 ms before each video's cut to 100 ms after, against the whole export: the block moves
        // every frame, so a frame dropped, repeated or taken from elsewhere in the file differs.
        for ((name, cutMs) in listOf("MAIN video" to 1_000L, "picture-in-picture video" to 4_000L)) {
            // The check can see a one-frame shift: two frames in a row of the whole export differ.
            val step = largestDeltaE(frameAt(before.file, (cutMs - 17) * 1000), frameAt(before.file, (cutMs + 16) * 1000))
            report("split %s whole export, one frame to the next at the cut: largest deltaE %.1f".format(Locale.ROOT, name, step))
            if (step <= 6.0) failures += "$name: the picture does not move from frame to frame (deltaE %.1f)".format(Locale.ROOT, step)
            for (k in -3..3) {
                val ms = cutMs + k * 33L + 16L
                val f1 = frameAt(before.file, ms * 1000)
                val f2 = frameAt(after.file, ms * 1000)
                if (k == -1 || k == 0) {
                    savePng(f1, "split-before-$ms")
                    savePng(f2, "split-after-$ms")
                }
                val d = largestDeltaE(f1, f2)
                report("split %s frame at %d ms: largest deltaE over the picture %.1f".format(Locale.ROOT, name, ms, d))
                if (d > 6.0) failures += "$name frame at $ms ms differs (deltaE %.1f)".format(Locale.ROOT, d)
            }
        }
        val lengths = RenderHarness.durationUs(before.file) to RenderHarness.durationUs(after.file)
        report("split durations: whole ${lengths.first} us, split ${lengths.second} us")
        if (abs(lengths.first - lengths.second) > 50_000) failures += "lengths differ: $lengths"
        assertWithMessage(failures.joinToString("; ")).that(failures).isEmpty()
    }

    /** The largest colour difference between [a] and [b] over a 32 x 18 grid of patches. */
    private fun largestDeltaE(
        a: android.graphics.Bitmap,
        b: android.graphics.Bitmap,
    ): Double =
        (0 until 32).maxOf { i ->
            (0 until 18).maxOf { j -> deltaE(rgb(a, (i + 0.5) / 32, (j + 0.5) / 18, 2), rgb(b, (i + 0.5) / 32, (j + 0.5) / 18, 2)) }
        }

    /** The level of [b] - [a] between [fromS] and [toS], in dB against [a]'s level there. */
    private fun differenceDb(
        a: RenderHarness.Pcm,
        b: RenderHarness.Pcm,
        fromS: Double,
        toS: Double,
    ): Double {
        val from = (fromS * a.sampleRate).toInt()
        val to = minOf((toS * a.sampleRate).toInt(), a.mono.size, b.mono.size)
        var signal = 0.0
        var diff = 0.0
        for (i in from until to) {
            signal += a.mono[i].toDouble() * a.mono[i]
            val d = (b.mono[i] - a.mono[i]).toDouble()
            diff += d * d
        }
        if (signal <= 0.0) return 0.0
        return 10 * log10((diff / signal).coerceAtLeast(1e-12))
    }
}
