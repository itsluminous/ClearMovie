package com.itsluminous.clearmovie.render.media3

import androidx.compose.ui.geometry.Offset
import androidx.media3.common.util.UnstableApi
import com.google.common.truth.Truth.assertThat
import com.itsluminous.clearmovie.domain.model.Anim
import com.itsluminous.clearmovie.domain.model.AnimKind
import com.itsluminous.clearmovie.domain.model.NormRect
import com.itsluminous.clearmovie.render.plan.MotionFrame
import com.itsluminous.clearmovie.render.plan.MotionMath
import com.itsluminous.clearmovie.render.plan.PictureMotion
import com.itsluminous.clearmovie.ui.editor.HIDDEN_ALPHA
import com.itsluminous.clearmovie.ui.editor.shownFrame
import com.itsluminous.clearmovie.ui.editor.toComposeMatrix
import org.junit.Test

/**
 * cm-more-animations: the turn's 3 x 3 matrix laid out for its two readers, GL's mat3 (column by
 * column, in [MotionEffect.turnBack]) and Compose's 4 x 4 Matrix (in the preview's drawTurned), each
 * checked by mapping points the way that reader does, so a transposed or misplaced entry fails here
 * rather than only on a device; and the preview's rule that a hidden video is still drawn faintly.
 */
@UnstableApi
class MotionTurnLayoutTest {
    private val rect = NormRect(0.1, 0.05, 0.8, 0.7)
    private val motion = PictureMotion(3_000_000, rect, true, start = Anim(AnimKind.SWIVEL, 600))
    private val effect = MotionEffect(motion, itemStartUs = 0, clipOffsetUs = 0, canvasWidth = 1920, canvasHeight = 1080)

    @Test
    fun `the shader's mat3 is the canvas undo, column by column`() {
        val f = effect.frameAt(150_000)
        assertThat(f.isTurned).isTrue()
        val gl = checkNotNull(effect.turnBack(f))
        val rows = checkNotNull(MotionMath.turnBackOnCanvas(f, rect, 1920.0 / 1080))
        for ((x, y) in listOf(0.2 to 0.3, 0.7 to 0.6, 0.5 to 0.4)) {
            // GLSL: h = uTurn * vec3(q, 1), with uTurn read column by column.
            val hx = gl[0] * x + gl[3] * y + gl[6]
            val hy = gl[1] * x + gl[4] * y + gl[7]
            val hz = gl[2] * x + gl[5] * y + gl[8]
            val (wx, wy) = MotionMath.apply(rows, x, y)!!
            assertThat((hx / hz).toDouble()).isWithin(1e-5).of(wx)
            assertThat((hy / hz).toDouble()).isWithin(1e-5).of(wy)
        }
        // Flat: the identity. Edge-on: nothing to draw.
        assertThat(effect.turnBack(MotionFrame.STILL)!!.toList()).containsExactly(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f).inOrder()
        assertThat(effect.turnBack(MotionFrame(turnY = 90f))).isNull()
    }

    @Test
    fun `the preview's Compose matrix maps a point as the turn does, perspective included`() {
        val f = MotionMath.frameAt(motion, 150_000, 16.0 / 9)
        val box = checkNotNull(MotionMath.turnOnBox(f, 400f, 225f))
        val m = box.toComposeMatrix()
        for ((x, y) in listOf(0f to 0f, 400f to 225f, 300f to 50f, 200f to 112.5f)) {
            val shown = m.map(Offset(x, y))
            val (wx, wy) = MotionMath.apply(box, x.toDouble(), y.toDouble())!!
            assertThat(shown.x.toDouble()).isWithin(1e-2).of(wx)
            assertThat(shown.y.toDouble()).isWithin(1e-2).of(wy)
        }
    }

    @Test
    fun `a video an animation hides is drawn at rest and faintly, a photo or a showing video as it is`() {
        val hidden = MotionFrame(alpha = 0f, turnY = 90f, clipRect = rect)
        assertThat(shownFrame(hidden, rect, isVideo = true)).isEqualTo(MotionFrame(alpha = HIDDEN_ALPHA, clipRect = rect))
        assertThat(shownFrame(hidden, rect, isVideo = false)).isEqualTo(hidden)
        val moving = MotionFrame(turnY = 30f, alpha = 1f, clipRect = rect)
        assertThat(shownFrame(moving, rect, isVideo = true)).isEqualTo(moving)
    }
}
