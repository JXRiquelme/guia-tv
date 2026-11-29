package cl.jxr.aeriolite

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.exoplayer.ExoPlayer

/**
 * Interlaced channels (1080i / 576i / 480i) show combing ("rayas") on moving things, because
 * phone decoders hand over both fields woven together. This blends each line with its
 * neighbours (classic "linear blend" deinterlace): the combs disappear, still parts barely change.
 *
 * Mode (setting): 0 = automatic (live channels with interlaced-type heights), 1 = always, 2 = never.
 */
@UnstableApi
object Deinterlace {
    /** What is playing now: in automatic mode only live channels are smoothed (movies are progressive). */
    @Volatile var live = true

    fun attach(player: ExoPlayer, context: Context, mode: Int) {
        if (mode == 2) return
        try {
            player.setVideoEffects(listOf(BlendEffect(always = mode == 1)))
        } catch (_: Throwable) {
        }
    }

    private class BlendEffect(private val always: Boolean) : GlEffect {
        override fun toGlShaderProgram(context: Context, useHdr: Boolean) = BlendProgram(useHdr, always)
    }

    private class BlendProgram(useHdr: Boolean, private val always: Boolean) : BaseGlShaderProgram(useHdr, 1) {
        private val program = GlProgram(VERTEX, FRAGMENT).apply {
            setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }
        private var texelHeight = 0f
        private var interlacedSize = false

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            texelHeight = 1f / inputHeight.coerceAtLeast(1)
            // interlaced broadcast sizes; 720p is always progressive
            interlacedSize = inputHeight in 1070..1090 || inputHeight in 570..580 || inputHeight in 476..486
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setFloatUniform("uTexelHeight", texelHeight)
            program.setFloatUniform("uStrength", if (always || (interlacedSize && live)) 1f else 0f)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        }

        override fun release() {
            super.release()
            try { program.delete() } catch (_: Throwable) {}
        }
    }

    private const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = aFramePosition;
  vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
}
"""

    private const val FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform float uTexelHeight;
uniform float uStrength;
varying vec2 vTexSamplingCoord;
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  vec4 up = texture2D(uTexSampler, vTexSamplingCoord + vec2(0.0, uTexelHeight));
  vec4 down = texture2D(uTexSampler, vTexSamplingCoord - vec2(0.0, uTexelHeight));
  vec4 blended = c * 0.5 + up * 0.25 + down * 0.25;
  gl_FragColor = mix(c, blended, uStrength);
}
"""
}
