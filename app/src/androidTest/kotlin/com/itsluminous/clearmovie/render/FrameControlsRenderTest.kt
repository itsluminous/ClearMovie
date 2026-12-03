package com.itsluminous.clearmovie.render

import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.OverlayClip
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.Speed
import com.itsluminous.clearmovie.domain.model.addTimedClip
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.rotate
import com.itsluminous.clearmovie.domain.model.setFrameSpeed
import com.itsluminous.clearmovie.domain.model.splitClip
import com.itsluminous.clearmovie.domain.model.trimFrame
import com.itsluminous.clearmovie.render.RenderHarness.fixture
import com.itsluminous.clearmovie.render.RenderHarness.report
import com.itsluminous.clearmovie.render.RenderHarness.toneDb
import com.itsluminous.clearmovie.render.plan.LoudnessTable
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import kotlin.math.sqrt

/**
 * A frame's video controls in the export (cm-frame-item-controls): picture and sound stay together through trim,
 * split, speed, Loop and rotate. The frame is frame_seconds.mp4, whose border colour and tone (400 + 100 x the second
 * Hz) both tell which second of its file plays. Two silent photos, 12 s; the frame over all of it, trimmed to 1..4 s
 * of its file at 1.5x (a 2 s pass, repeating), split at 5 s with the second part turned a half turn. So at video time
 * t it shows second floor((1000 + (1.5 t mod 3000)) / 1000), on both sides of the split.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class FrameControlsRenderTest {
    private val colours = listOf(0xE53935, 0xFB8C00, 0xFDD835, 0x43A047, 0x00ACC1, 0x1E88E5)

    private val measured = LoudnessTable { if (it == fixture("frame_seconds.mp4")) RenderPlanBuilder.MUSIC_LUFS else null }

    /** The second of the file whose colour is nearest [rgb]. */
    private fun secondOf(rgb: IntArray): Int =
        colours.indices.minBy { i ->
            val c = colours[i]
            val d = intArrayOf((c shr 16) and 255, (c shr 8) and 255, c and 255)
            sqrt(((rgb[0] - d[0]) * (rgb[0] - d[0]) + (rgb[1] - d[1]) * (rgb[1] - d[1]) + (rgb[2] - d[2]) * (rgb[2] - d[2])).toDouble())
        }

    @Test
    fun aTrimmedSpedUpSplitTurnedFramesPictureAndSoundStayTogether() {
        val ids = SequentialIds("fc")
        val fr = ClipId("fr")
        val project =
            ProjectFactory
                .blank(ProjectId("frame-controls"), ids)
                .addToMain(
                    listOf(
                        PhotoClip(ids.clipId(), fixture("photo_quadrants.png"), 6000),
                        PhotoClip(ids.clipId(), fixture("photo_blue.png"), 6000),
                    ),
                    ids = ids,
                ).addTimedClip(
                    OverlayClip(fr, fixture("frame_seconds.mp4"), 0, 12_000, 6000, key = RenderHarness.preset.frame!!.key),
                    ids = ids,
                ).trimFrame(fr, 1000, 4000)
                .setFrameSpeed(fr, Speed.X1_5)
                .splitClip(fr, 5000, ClipId("fr2"))
                .rotate(ClipId("fr2"))
                .rotate(ClipId("fr2"))
        val out = RenderHarness.export(RenderPlanBuilder(null, measured).build(project, shortSide = 720), "frame-controls")
        val pcm = RenderHarness.decodeAudio(out.file)
        // Windows clear of the file's second changes and of the repeat's joins (each 2 s); 4.75..5.2 crosses the split.
        val windows = listOf(0.1 to 0.55, 0.75 to 1.2, 1.45 to 1.9, 2.1 to 2.55, 4.75 to 5.2, 6.1 to 6.55, 10.75 to 11.2)
        val failures = mutableListOf<String>()
        for ((from, to) in windows) {
            val mid = (from + to) / 2
            val want = ((1000 + (1.5 * mid * 1000) % 3000) / 1000).toInt()
            val levels = (0..5).map { k -> toneDb(pcm, 400.0 + 100 * k, from, to) }
            val heard = levels.indices.maxBy { levels[it] }
            // The border, left of the window; turned a half turn, the right border shows there.
            val seen = secondOf(RenderHarness.rgb(RenderHarness.frameAt(out.file, (mid * 1_000_000).toLong()), 0.025, 0.92))
            report(
                "frame-controls %.2f-%.2f s: want second %d, picture %d, sound %d (%s)"
                    .format(Locale.ROOT, from, to, want, seen, heard, levels.joinToString { "%.1f".format(Locale.ROOT, it) }),
            )
            if (seen != want) failures += "picture at $mid s showed second $seen, want $want"
            if (heard != want) failures += "sound at $mid s played second $heard, want $want"
        }
        assertWithMessage(failures.joinToString("; ")).that(failures).isEmpty()
    }
}
