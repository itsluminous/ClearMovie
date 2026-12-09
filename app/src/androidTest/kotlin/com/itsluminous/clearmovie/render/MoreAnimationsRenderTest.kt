package com.itsluminous.clearmovie.render

import android.graphics.Bitmap
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.itsluminous.clearmovie.domain.model.Anim
import com.itsluminous.clearmovie.domain.model.AnimKind
import com.itsluminous.clearmovie.domain.model.AnimRepeat
import com.itsluminous.clearmovie.domain.model.AnimSlot
import com.itsluminous.clearmovie.domain.model.ClipId
import com.itsluminous.clearmovie.domain.model.PhotoClip
import com.itsluminous.clearmovie.domain.model.ProjectFactory
import com.itsluminous.clearmovie.domain.model.ProjectId
import com.itsluminous.clearmovie.domain.model.SequentialIds
import com.itsluminous.clearmovie.domain.model.addToMain
import com.itsluminous.clearmovie.domain.model.setAnimation
import com.itsluminous.clearmovie.render.RenderHarness.fixture
import com.itsluminous.clearmovie.render.RenderHarness.frameAt
import com.itsluminous.clearmovie.render.RenderHarness.luma
import com.itsluminous.clearmovie.render.RenderHarness.report
import com.itsluminous.clearmovie.render.RenderHarness.rgb
import com.itsluminous.clearmovie.render.RenderHarness.savePng
import com.itsluminous.clearmovie.render.plan.LayerRole
import com.itsluminous.clearmovie.render.plan.MotionFrame
import com.itsluminous.clearmovie.render.plan.MotionMath
import com.itsluminous.clearmovie.render.plan.RenderPlanBuilder
import com.itsluminous.clearmovie.render.plan.VisualSegment
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import kotlin.math.abs

/**
 * cm-more-animations through the real export (Media3 Transformer and the GL
 * shader, on the emulator's GPU): Swivel, Fast slide, Punch in, Reveal,
 * Flip in and Flash on photo_target.png (a white box, a quarter of the
 * canvas each way in, on black) at known frames, each against what
 * [MotionMath] says, and a repeating Swivel at each part of its round.
 * Frames are saved to `render-tests/`.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class MoreAnimationsRenderTest {
    private val height = 360
    private val fps = 30
    private val aspect = 16.0 / 9.0

    private fun frameUs(k: Int) = k * 1_000_000L / fps

    private data class Case(
        val name: String,
        val anim: Anim,
        val clipMs: Long,
        val frames: List<Int>,
    )

    @Test
    fun everyNewAnimationAndARepeatFollowTheirCurvesInTheExport() {
        val cases =
            listOf(
                Case("swivel", Anim(AnimKind.SWIVEL, 600), 3000, listOf(3, 6, 9)),
                Case("flip_in", Anim(AnimKind.FLIP_IN, 600), 3000, listOf(3, 6, 9)),
                Case("fast_slide", Anim(AnimKind.FAST_SLIDE, 600), 3000, listOf(3, 9, 14)),
                Case("punch_in", Anim(AnimKind.PUNCH_IN, 600), 3000, listOf(3, 9, 14)),
                Case("reveal", Anim(AnimKind.REVEAL, 600), 3000, listOf(3, 9, 14)),
                Case("flash", Anim(AnimKind.FLASH, 600), 3000, listOf(6, 9, 15)),
                // 10.4 s, 2 s waits: in 0-0.6, wait to 3.467, out to 4.067, wait to 6.933, in to 7.533, wait to the end.
                Case(
                    "repeat_swivel",
                    Anim(AnimKind.SWIVEL, 600, repeat = AnimRepeat(2000)),
                    10_400,
                    listOf(9, 60, 113, 150, 220, 230, 300),
                ),
            )
        val ids = SequentialIds("ma")
        val items = cases.mapIndexed { i, c -> PhotoClip(ClipId("m$i"), fixture("photo_target.png"), c.clipMs) }
        var project = ProjectFactory.blank(ProjectId("more-anim"), ids).addToMain(items, ids = ids)
        cases.forEachIndexed { i, c -> project = project.setAnimation(items[i].id, AnimSlot.START, c.anim) }
        val plan = RenderPlanBuilder().build(project, shortSide = height)
        val pictures =
            plan.visual
                .single { it.role == LayerRole.MAIN }
                .segments
                .filterIsInstance<VisualSegment.Picture>()
        assertThat(pictures).hasSize(cases.size)
        val out = RenderHarness.export(plan, "more-anim-all")
        val failures = mutableListOf<String>()
        cases.forEachIndexed { i, c ->
            val picture = pictures[i]
            for (k in c.frames) {
                val t = frameUs(k)
                val f = frameAt(out.file, picture.startUs + t).also { savePng(it, "more-anim-${c.name}-f%03d".format(Locale.ROOT, k)) }
                val m = picture.motionAt(t, aspect)
                val line = StringBuilder("more-anim %s frame %d (t=%.3f s): %s".format(Locale.ROOT, c.name, k, t / 1e6, describe(m)))
                check(c.name, k, f, m, line, failures)
                report(line.toString())
            }
        }
        assertWithMessage(failures.joinToString("; ")).that(failures).isEmpty()
    }

    private fun describe(m: MotionFrame) =
        "scale %.4f dx %.4f alpha %.3f turnY %.2f turnX %.2f reveal %.3f flash %.3f".format(
            Locale.ROOT,
            m.scale,
            m.dx,
            m.alpha,
            m.turnY,
            m.turnX,
            m.reveal,
            m.flash,
        )

    /** Where the white box's edges should be on the canvas, and checks the frame against them. */
    private fun check(
        name: String,
        k: Int,
        f: Bitmap,
        m: MotionFrame,
        line: StringBuilder,
        failures: MutableList<String>,
    ) {
        val brightest = listOf(0.3, 0.5, 0.7).maxOf { y -> listOf(0.3, 0.5, 0.7).maxOf { x -> luma(rgb(f, x, y)) } }
        if (m.alpha < 0.05) {
            line.append(", nothing should show: brightest %.1f".format(Locale.ROOT, brightest))
            if (brightest > 20) failures += "$name@$k: something shows ($brightest)"
            return
        }
        // The box's corners turned in perspective about the canvas centre, then scaled and moved.
        val turn = MotionMath.turnMatrix(m.turnY, m.turnX, aspect, 1.0, m.hingeX)

        fun shown(
            x: Double,
            y: Double,
        ): Pair<Double, Double> {
            val (u, v) = MotionMath.apply(turn, (x - 0.5) * aspect, y - 0.5)!!
            return 0.5 + u / aspect * m.scale + m.dx to 0.5 + v * m.scale + m.dy
        }
        val left = shown(0.25, 0.5).first.coerceIn(0.0, 1.0)
        val right = shown(0.75, 0.5).first.coerceIn(0.0, 1.0).let { if (m.reveal < 1f) minOf(it, m.reveal.toDouble()) else it }
        val top = shown(0.5, 0.25).second.coerceIn(0.0, 1.0)
        val bottom = shown(0.5, 0.75).second.coerceIn(0.0, 1.0)
        // The box's own vertical centre line turns with it: at a hinge on the left, its middle moves left.
        if (m.flash > 0f) {
            // The black around the box turns white by the flash.
            val black = luma(rgb(f, 0.1, 0.1)) / 255.0
            line.append("; black corner %.3f (want %.3f)".format(Locale.ROOT, black, m.flash * m.alpha))
            if (abs(black - m.flash * m.alpha) > 0.07) failures += "$name@$k flash $black want ${m.flash}"
            if (m.flash > 0.5f) return
        }
        if (right - left < 0.01) {
            // A reveal that has not reached the box yet.
            line.append(", the box should not show yet: brightest %.1f".format(Locale.ROOT, brightest))
            if (brightest > 20) failures += "$name@$k: the box shows ($brightest)"
            return
        }
        val threshold = 255.0 * m.alpha * (1 + m.flash) / 2
        // Turned, the level line through the centre stays level and in place, and the upright one through the
        // middle of the turned box stays upright: the box is read along them.
        val midY = if (m.isTurned) 0.5 + m.dy else (top + bottom) / 2
        val midX = if (m.isTurned) shown(0.5, 0.5).first else (left + right) / 2
        val (ml, mr) = edges(f, vertical = false, at = midY, threshold = threshold)
        val (mt, mb) = edges(f, vertical = true, at = midX, threshold = threshold)
        line.append(
            "; box x %.4f..%.4f (want %.4f..%.4f) y %.4f..%.4f (want %.4f..%.4f)".format(
                Locale.ROOT,
                ml,
                mr,
                left,
                right,
                mt,
                mb,
                top,
                bottom,
            ),
        )
        if (m.flash > 0f) return
        if (abs(ml - left) > EDGE || abs(mr - right) > EDGE) failures += "$name@$k x $ml..$mr want $left..$right"
        if (abs(mt - top) > EDGE || abs(mb - bottom) > EDGE) failures += "$name@$k y $mt..$mb want $top..$bottom"
    }

    /** The first and last positions along a line where the luma is over [threshold]. */
    private fun edges(
        f: Bitmap,
        vertical: Boolean,
        at: Double,
        threshold: Double,
    ): Pair<Double, Double> {
        val size = if (vertical) f.height else f.width
        var first = -1
        var last = -1
        for (i in 0 until size) {
            val c = if (vertical) f.getPixel((at * f.width).toInt(), i) else f.getPixel(i, (at * f.height).toInt())
            val y = luma(intArrayOf(android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c)))
            if (y > threshold) {
                if (first < 0) first = i
                last = i
            }
        }
        if (first < 0) return Double.NaN to Double.NaN
        return first.toDouble() / size to (last + 1).toDouble() / size
    }

    private companion object {
        /** Within this of the canvas (about 6 pixels of 640): an encoded edge against a computed one. */
        const val EDGE = 0.01
    }
}
