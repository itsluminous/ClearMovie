package com.itsluminous.clearmovie.render.media3

import android.content.Context
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.itsluminous.clearmovie.render.plan.Mask
import com.itsluminous.clearmovie.render.plan.MotionFrame
import com.itsluminous.clearmovie.render.plan.MotionMath
import com.itsluminous.clearmovie.render.plan.PictureMotion

/**
 * Transitions and animations in the export (ARCHITECTURE section 7.1,
 * cm-effects): draws a placed, canvas-sized picture as [MotionMath] says for
 * the frame's moment: kept from its left edge as far as a reveal has come,
 * turned in perspective (Swivel, Flip in), scaled about its motion rect's
 * centre and moved, flashed white, tinted (fade through black or white),
 * faded, and cut to a wipe edge or a circle.
 * It runs after [PlacementEffect], so its input is already on the canvas.
 *
 * The shader takes only numbers worked out here from the plan (each one
 * made finite and clamped to a sane range here, the rect and circle centre
 * included), never text, so a project file cannot change what the shader
 * does. It uses nothing beyond GLSL ES 1.0, so SwiftShader (the CI
 * emulators' GPU) draws it like a phone.
 *
 * Frame timestamps reach the effect in the item's sequence time;
 * [itemStartUs] is where the item starts in its sequence and [clipOffsetUs]
 * where it starts inside its clip, so `clip time = pts - itemStartUs +
 * clipOffsetUs`.
 */
@UnstableApi
class MotionEffect(
    private val motion: PictureMotion,
    private val itemStartUs: Long,
    private val clipOffsetUs: Long,
    private val canvasWidth: Int,
    private val canvasHeight: Int,
) : GlEffect {
    init {
        require(canvasWidth > 0 && canvasHeight > 0) { "Canvas size must be positive" }
    }

    override fun toGlShaderProgram(
        context: Context,
        useHdr: Boolean,
    ): GlShaderProgram = Program()

    /** What is drawn for the frame at [presentationTimeUs]. */
    fun frameAt(presentationTimeUs: Long): MotionFrame =
        MotionMath.frameAt(motion, presentationTimeUs - itemStartUs + clipOffsetUs, canvasWidth.toDouble() / canvasHeight)

    private inner class Program : SinglePassShaderProgram(FRAGMENT) {
        override fun outputSize(
            inputWidth: Int,
            inputHeight: Int,
        ) = Size(inputWidth, inputHeight)

        override fun setUniforms(presentationTimeUs: Long) {
            val f = frameAt(presentationTimeUs)
            val r = motion.rect
            // Edge-on, the turn cannot be undone: nothing is drawn.
            val turn = turnBack(f)
            program.setFloatsUniform(
                "uRect",
                floatArrayOf(r.x.unit(0f), r.y.unit(0f), r.w.unit(1f).coerceAtLeast(MIN_SCALE), r.h.unit(1f).coerceAtLeast(MIN_SCALE)),
            )
            program.setFloatUniform("uScale", f.scale.safe(1f).coerceIn(MIN_SCALE, MAX_SCALE))
            program.setFloatsUniform("uOffset", floatArrayOf(f.dx.safe(0f).coerceIn(-2f, 2f), f.dy.safe(0f).coerceIn(-2f, 2f)))
            program.setFloatUniform("uAlpha", if (turn == null) 0f else f.alpha.safe(1f).coerceIn(0f, 1f))
            val tint = f.tint.argb
            program.setFloatsUniform(
                "uTint",
                floatArrayOf(((tint shr 16) and 0xFF) / 255f, ((tint shr 8) and 0xFF) / 255f, (tint and 0xFF) / 255f),
            )
            program.setFloatUniform("uTintAmount", f.tintAmount.safe(0f).coerceIn(0f, 1f))
            program.setFloatUniform("uFlash", f.flash.safe(0f).coerceIn(0f, 1f))
            program.setFloatUniform("uReveal", f.reveal.safe(1f).coerceIn(0f, 1f))
            program.setFloatsUniform("uTurn", turn ?: IDENTITY_MAT3)
            program.setFloatUniform("uClip", if (f.clipRect != null) 1f else 0f)
            program.setFloatUniform("uAspect", canvasWidth.toFloat() / canvasHeight)
            program.setFloatsUniform("uPixel", floatArrayOf(1f / canvasWidth, 1f / canvasHeight))
            when (val m = f.mask) {
                Mask.None -> {
                    program.setFloatUniform("uMaskType", 0f)
                    program.setFloatsUniform("uMask", floatArrayOf(0f, 0f, 0f, 0f))
                }

                is Mask.Wipe -> {
                    program.setFloatUniform("uMaskType", 1f)
                    program.setFloatsUniform(
                        "uMask",
                        floatArrayOf(if (m.vertical) 1f else 0f, m.edge.safe(0f).coerceIn(-1f, 2f), if (m.keepAfter) 1f else 0f, 0f),
                    )
                }

                is Mask.Circle -> {
                    program.setFloatUniform("uMaskType", 2f)
                    program.setFloatsUniform(
                        "uMask",
                        floatArrayOf(
                            m.cx.safe(0.5f).coerceIn(-1f, 2f),
                            m.cy.safe(0.5f).coerceIn(-1f, 2f),
                            m.radius.safe(0f).coerceIn(0f, 4f),
                            if (m.inside) 1f else 0f,
                        ),
                    )
                }
            }
        }
    }

    /**
     * The turn undone ([MotionMath.turnBackOnCanvas]) as GL wants a mat3, column
     * by column, every entry finite: the identity unless the picture is turned,
     * and null when it cannot be undone (edge-on), where nothing is drawn.
     */
    internal fun turnBack(f: MotionFrame): FloatArray? {
        val m = MotionMath.turnBackOnCanvas(f, motion.rect, canvasWidth.toDouble() / canvasHeight) ?: return null
        if (m.any { !it.isFinite() }) return null
        return FloatArray(9) { i -> m[(i % 3) * 3 + i / 3].toFloat() }
    }

    private companion object {
        val IDENTITY_MAT3 = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        const val MIN_SCALE = 0.01f
        const val MAX_SCALE = 10f

        fun Float.safe(fallback: Float) = if (isFinite()) this else fallback

        /** A canvas fraction, finite and within 0..1. */
        fun Double.unit(fallback: Float) = toFloat().safe(fallback).coerceIn(0f, 1f)

        // p is the output point in canvas space, y down; q the input point it shows.
        const val FRAGMENT = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTexSampler;
uniform vec4 uRect;
uniform float uScale;
uniform vec2 uOffset;
uniform float uAlpha;
uniform vec3 uTint;
uniform float uTintAmount;
uniform float uFlash;
uniform float uReveal;
uniform mat3 uTurn;
uniform float uClip;
uniform float uMaskType;
uniform vec4 uMask;
uniform float uAspect;
uniform vec2 uPixel;
varying vec2 vUv;

void main() {
  vec2 p = vec2(vUv.x, 1.0 - vUv.y);
  vec2 c = uRect.xy + 0.5 * uRect.zw;
  vec2 q = c + (p - c - uOffset) / uScale;
  float keep = 1.0;
  // A turn in perspective, undone: the identity for a flat picture, so q is unchanged.
  vec3 h = uTurn * vec3(q, 1.0);
  if (h.z <= 0.0001) {
    keep = 0.0;
  }
  q = h.xy / max(h.z, 0.0001);
  if (uClip > 0.5 && (p.x < uRect.x || p.y < uRect.y || p.x >= uRect.x + uRect.z || p.y >= uRect.y + uRect.w)) {
    keep = 0.0;
  }
  if (q.x < 0.0 || q.y < 0.0 || q.x > 1.0 || q.y > 1.0) {
    keep = 0.0;
  }
  // A reveal keeps the picture from its own left edge as far as it has come.
  if (uReveal < 1.0) {
    float edge = uRect.x + uRect.z * uReveal;
    keep = keep * (1.0 - smoothstep(edge - uPixel.x, edge, q.x));
  }
  vec4 col = texture2D(uTexSampler, vec2(clamp(q.x, 0.0, 1.0), 1.0 - clamp(q.y, 0.0, 1.0)));
  if (uMaskType > 0.5 && uMaskType < 1.5) {
    float v = p.x;
    float px = uPixel.x;
    if (uMask.x > 0.5) {
      v = p.y;
      px = uPixel.y;
    }
    float after = smoothstep(uMask.y - 0.5 * px, uMask.y + 0.5 * px, v);
    if (uMask.z > 0.5) {
      keep = keep * after;
    } else {
      keep = keep * (1.0 - after);
    }
  } else if (uMaskType > 1.5) {
    float dist = length(vec2((p.x - uMask.x) * uAspect, p.y - uMask.y));
    float inside = 1.0 - smoothstep(uMask.z - 0.5 * uPixel.y, uMask.z + 0.5 * uPixel.y, dist);
    if (uMask.w > 0.5) {
      keep = keep * inside;
    } else {
      keep = keep * (1.0 - inside);
    }
  }
  col.rgb = mix(col.rgb, vec3(1.0), uFlash);
  col.rgb = mix(col.rgb, uTint, uTintAmount);
  gl_FragColor = vec4(col.rgb, col.a * uAlpha * keep);
}
"""
    }
}
