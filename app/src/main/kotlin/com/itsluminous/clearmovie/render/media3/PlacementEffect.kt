package com.itsluminous.clearmovie.render.media3

import android.content.Context
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.itsluminous.clearmovie.domain.model.PipShape
import com.itsluminous.clearmovie.render.plan.Placement

/**
 * Draws one picture onto a transparent canvas-sized frame (ARCHITECTURE
 * section 7, `Placement`): full frame, into the frame window by fit (cover
 * and crop, fit with bars, fit over a blurred copy), picture in picture with
 * a white border (cut to a circle or a cloud, with the border following it,
 * by a mask drawn once from [PipShapeMask], cm-pip-shapes), or stretched
 * into a caption box. Every layer of the
 * composition is canvas-sized, so the compositor only has to stack them.
 *
 * [fromBitmap] marks pictures Media3 loads as Android bitmaps (photos,
 * captions, cards, held frames, fills). Those reach GL with premultiplied
 * alpha, while the compositor blends straight alpha, so the shader divides
 * the colour by alpha again; otherwise a translucent caption box would be
 * darkened twice. Videos are already straight (and opaque).
 *
 * Equal effects compare equal, so Media3 keeps its shader programs between
 * consecutive items with the same placement instead of rebuilding them.
 *
 * Fit with blur (cm-timeline): the background is the picture's cover crop
 * blurred by a separable Gaussian at an eighth of the window's size, in two
 * passes of their own ([BlurPasses]) before the final one, which scales it
 * up (bilinear, so smoother still). The earlier single pass of 49 spaced
 * taps showed ghost copies of sharp edges.
 */
@UnstableApi
class PlacementEffect(
    private val placement: Placement,
    private val canvasWidth: Int,
    private val canvasHeight: Int,
    private val fromBitmap: Boolean = false,
) : GlEffect {
    init {
        require(canvasWidth > 0 && canvasHeight > 0) { "Canvas size must be positive" }
    }

    override fun equals(other: Any?): Boolean =
        other is PlacementEffect &&
            other.placement == placement &&
            other.canvasWidth == canvasWidth &&
            other.canvasHeight == canvasHeight &&
            other.fromBitmap == fromBitmap

    override fun hashCode(): Int = listOf(placement, canvasWidth, canvasHeight, fromBitmap).hashCode()

    override fun toGlShaderProgram(
        context: Context,
        useHdr: Boolean,
    ): GlShaderProgram = Program()

    private inner class Program : SinglePassShaderProgram(FRAGMENT) {
        private var blur: BlurPasses? = null
        private var geometry: PlacementGeometry? = null

        /** A shaped picture in picture's mask (cm-pip-shapes), made once: it depends on the placement alone. */
        private var maskTex = -1

        override fun outputSize(
            inputWidth: Int,
            inputHeight: Int,
        ): Size {
            val g = PlacementGeometry.of(placement, inputWidth, inputHeight, canvasWidth, canvasHeight)
            program.setFloatsUniform("uContent", g.content.toFloats())
            program.setFloatsUniform("uSource", g.source.toFloats())
            program.setFloatsUniform("uWindow", g.window.toFloats())
            program.setFloatsUniform("uBorder", floatArrayOf(g.borderX.toFloat(), g.borderY.toFloat()))
            program.setFloatUniform("uMode", g.mode.code.toFloat())
            program.setFloatUniform("uTurns", g.quarterTurns.toFloat())
            program.setFloatUniform("uUnpremultiply", if (fromBitmap) 1f else 0f)
            program.setFloatUniform("uShaped", if (g.shape == PipShape.RECTANGLE) 0f else 1f)
            if (g.shape != PipShape.RECTANGLE && maskTex < 0) {
                val mask = PipShapeMask.of(g.shape, g.window, canvasWidth, canvasHeight, g.borderX * canvasWidth)
                if (mask != null) {
                    maskTex =
                        androidx.media3.common.util.GlUtil
                            .createTexture(mask.bitmap)
                    mask.bitmap.recycle()
                    program.setFloatsUniform("uMaskRect", mask.rect.toFloats())
                }
            }
            if (maskTex < 0) program.setFloatsUniform("uMaskRect", floatArrayOf(0f, 0f, 0f, 0f))
            geometry = g
            if (g.mode == PlacementGeometry.Mode.BLUR) {
                val w = (g.window.w * canvasWidth).toInt()
                val h = (g.window.h * canvasHeight).toInt()
                blur?.release()
                blur = BlurPasses(BlurPasses.size(w), BlurPasses.size(h))
            }
            return Size(canvasWidth, canvasHeight)
        }

        override fun beforeDraw(
            inputTexId: Int,
            presentationTimeUs: Long,
        ) {
            val g = geometry ?: return
            val passes = blur ?: return
            passes.draw(inputTexId, g, fromBitmap)
        }

        override fun setUniforms(presentationTimeUs: Long) {
            // The blurred background, on texture unit 1 (a 1x1 stand-in when there is none).
            blur?.let { program.setSamplerTexIdUniform("uBlurTex", it.resultTexId, 1) }
                ?: program.setSamplerTexIdUniform("uBlurTex", placeholder(), 1)
            // The shape's mask on unit 2 (the stand-in for a rectangle, which reads none).
            program.setSamplerTexIdUniform("uMaskTex", if (maskTex >= 0) maskTex else placeholder(), 2)
        }

        private var placeholderTex = -1

        private fun placeholder(): Int {
            if (placeholderTex < 0) {
                placeholderTex =
                    androidx.media3.common.util.GlUtil
                        .createTexture(1, 1, false)
            }
            return placeholderTex
        }

        override fun releaseResources() {
            blur?.release()
            blur = null
            if (placeholderTex >= 0) {
                androidx.media3.common.util.GlUtil
                    .deleteTexture(placeholderTex)
            }
            placeholderTex = -1
            if (maskTex >= 0) {
                androidx.media3.common.util.GlUtil
                    .deleteTexture(maskTex)
            }
            maskTex = -1
        }
    }

    private companion object {
        fun com.itsluminous.clearmovie.domain.model.NormRect.toFloats() = floatArrayOf(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat())

        // p is canvas space, y down. Pictures are sampled in their own space,
        // y down, after the user's rotation (uTurns quarter turns clockwise).
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec4 uContent;
uniform vec4 uSource;
uniform vec4 uWindow;
uniform vec2 uBorder;
uniform sampler2D uBlurTex;
uniform float uMode;
uniform float uTurns;
uniform float uUnpremultiply;
uniform float uShaped;
uniform vec4 uMaskRect;
uniform sampler2D uMaskTex;
varying vec2 vUv;

bool inside(vec2 p, vec4 r) {
  return p.x >= r.x && p.y >= r.y && p.x < r.x + r.z && p.y < r.y + r.w;
}

vec4 samplePicture(vec2 q) {
  q = clamp(q, 0.0, 1.0);
  vec2 s = q;
  if (uTurns > 0.5 && uTurns < 1.5) {
    s = vec2(q.y, 1.0 - q.x);
  } else if (uTurns > 1.5 && uTurns < 2.5) {
    s = vec2(1.0 - q.x, 1.0 - q.y);
  } else if (uTurns > 2.5) {
    s = vec2(1.0 - q.y, q.x);
  }
  vec4 c = texture2D(uTexSampler, vec2(s.x, 1.0 - s.y));
  if (uUnpremultiply > 0.5 && c.a > 0.0) {
    c.rgb = c.rgb / c.a;
  }
  return c;
}

// What the box shows at p, before any shape cuts it: the picture, or the bars or blur of a fitted one.
vec4 boxColor(vec2 p) {
  if (inside(p, uContent)) {
    vec2 q = uSource.xy + (p - uContent.xy) / uContent.zw * uSource.zw;
    return samplePicture(q);
  }
  if (inside(p, uWindow)) {
    if (uMode > 1.5) {
      // The blurred cover crop, drawn by the passes before this one, laid over the window.
      vec2 w = (p - uWindow.xy) / uWindow.zw;
      vec4 c = texture2D(uBlurTex, vec2(w.x, 1.0 - w.y));
      return vec4(c.rgb * 0.8, 1.0);
    }
    if (uMode > 0.5) {
      return vec4(0.0, 0.0, 0.0, 1.0);
    }
  }
  return vec4(0.0);
}

void main() {
  vec2 p = vec2(vUv.x, 1.0 - vUv.y);
  if (uShaped > 0.5) {
    // A circle or a cloud (cm-pip-shapes): the mask's red is the shape, its alpha the shape and its border,
    // one mask pixel per canvas pixel, drawn top row first.
    vec4 m = vec4(0.0);
    if (inside(p, uMaskRect)) {
      m = texture2D(uMaskTex, (p - uMaskRect.xy) / uMaskRect.zw);
    }
    float shape = clamp(m.r, 0.0, 1.0);
    float ring = clamp(m.a - shape, 0.0, 1.0);
    vec4 c = boxColor(p);
    float a = c.a * shape + ring;
    if (a <= 0.0) {
      gl_FragColor = vec4(0.0);
      return;
    }
    gl_FragColor = vec4((c.rgb * c.a * shape + vec3(ring)) / a, a);
    return;
  }
  if (inside(p, uContent)) {
    gl_FragColor = boxColor(p);
    return;
  }
  // The PiP border, just outside its box (the window): around the bars or blur of a fitted picture.
  vec4 framed = vec4(uWindow.xy - uBorder, uWindow.zw + 2.0 * uBorder);
  if (uBorder.x > 0.0 && inside(p, framed) && !inside(p, uWindow)) {
    gl_FragColor = vec4(1.0);
    return;
  }
  gl_FragColor = boxColor(p);
}
"""
    }
}
