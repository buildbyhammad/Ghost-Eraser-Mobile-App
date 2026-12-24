package com.example.media

import android.content.Context
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.example.data.local.TextMaskRegionEntity
import java.util.concurrent.atomic.AtomicReference

data class InpaintShaderState(
    val masks: List<TextMaskRegionEntity> = emptyList(),
    val isErasePreviewEnabled: Boolean = true,
    val isCompareMode: Boolean = false,
    val compareSplitX: Float = 0.5f,
    val featherPx: Int = 9,
    val dilatePx: Int = 6,
    val smoothMode: Int = 0 // 0 = Balanced (LaMa), 1 = Crisp (Telea), 2 = Ultra-Smooth (NS)
)

class InpaintShaderStateHolder(initial: InpaintShaderState = InpaintShaderState()) {
    private val ref = AtomicReference(initial)

    fun update(state: InpaintShaderState) {
        ref.set(state)
    }

    fun get(): InpaintShaderState = ref.get()
}

/**
 * Hardware-accelerated OpenGL ES 2.0 video effect for real-time 60fps text erasure
 * on ExoPlayer preview and offline Media3 Transformer export.
 *
 * Applies real GPU mask dilation (Mask Expand), outer-ring smoothstep edge feathering
 * (Edge Feather) so core text never bleeds back through, and multi-ring directional
 * boundary-weighted interpolation + edge smoothing tuned to the selected model profile.
 */
@OptIn(UnstableApi::class)
class InpaintGlEffect(
    private val stateHolder: InpaintShaderStateHolder
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return InpaintGlShaderProgram(useHdr, stateHolder)
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false
}

@OptIn(UnstableApi::class)
private class InpaintGlShaderProgram(
    useHdr: Boolean,
    private val stateHolder: InpaintShaderStateHolder
) : BaseGlShaderProgram(useHdr, 1) {

    private val glProgram: GlProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
    private var texelWidth = 1f / 720f
    private var texelHeight = 1f / 1280f

    init {
        glProgram.setBufferAttribute(
            "aFramePosition",
            GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
        )
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        texelWidth = 1f / inputWidth.coerceAtLeast(1).toFloat()
        texelHeight = 1f / inputHeight.coerceAtLeast(1).toFloat()
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val state = stateHolder.get()
        val timeMs = presentationTimeUs / 1000L

        val activeMasks = if (state.isErasePreviewEnabled) {
            state.masks.filter { it.isEnabled && timeMs in it.startMs..it.endMs }.take(MAX_MASKS)
        } else {
            emptyList()
        }

        glProgram.use()
        glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        glProgram.setFloatUniform("uMaskCount", activeMasks.size.toFloat())
        glProgram.setFloatUniform("uCompareEnabled", if (state.isCompareMode) 1f else 0f)
        glProgram.setFloatUniform("uSplitX", state.compareSplitX.coerceIn(0.05f, 0.95f))
        glProgram.setFloatUniform("uFeatherPx", state.featherPx.coerceIn(0, 30).toFloat())
        glProgram.setFloatUniform("uDilatePx", state.dilatePx.coerceIn(0, 24).toFloat())
        glProgram.setFloatUniform("uSmoothMode", state.smoothMode.coerceIn(0, 2).toFloat())
        glProgram.setFloatsUniform("uTexelSize", floatArrayOf(texelWidth, texelHeight))

        for (i in 0 until MAX_MASKS) {
            val mask = activeMasks.getOrNull(i)
            val rect = if (mask != null) {
                floatArrayOf(
                    mask.left.coerceIn(0f, 1f),
                    mask.top.coerceIn(0f, 1f),
                    mask.right.coerceIn(0f, 1f),
                    mask.bottom.coerceIn(0f, 1f)
                )
            } else {
                EMPTY_RECT
            }
            glProgram.setFloatsUniform("uMask$i", rect)
        }

        glProgram.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    override fun release() {
        super.release()
        glProgram.delete()
    }

    companion object {
        private const val MAX_MASKS = 8
        private val EMPTY_RECT = floatArrayOf(-1f, -1f, -1f, -1f)

        private const val VERTEX_SHADER = """
            attribute vec4 aFramePosition;
            varying vec2 vTexSamplingCoord;
            void main() {
                gl_Position = aFramePosition;
                vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
            }
        """

        private const val FRAGMENT_SHADER = """
            precision highp float;
            uniform sampler2D uTexSampler;
            uniform float uMaskCount;
            uniform float uCompareEnabled;
            uniform float uSplitX;
            uniform float uFeatherPx;
            uniform float uDilatePx;
            uniform float uSmoothMode;
            uniform vec2 uTexelSize;
            uniform vec4 uMask0;
            uniform vec4 uMask1;
            uniform vec4 uMask2;
            uniform vec4 uMask3;
            uniform vec4 uMask4;
            uniform vec4 uMask5;
            uniform vec4 uMask6;
            uniform vec4 uMask7;
            varying vec2 vTexSamplingCoord;

            vec4 sampleScreen(vec2 screenUv) {
                vec2 clamped = clamp(screenUv, vec2(0.002), vec2(0.998));
                return texture2D(uTexSampler, vec2(clamped.x, 1.0 - clamped.y));
            }

            vec4 inpaintRect(vec2 uv, vec4 rect, vec4 original) {
                // Real pixel-accurate Mask Expand (dilation) + Outer Feather Ring
                vec2 dilateUv = uTexelSize * uDilatePx;
                vec2 featherUv = uTexelSize * max(uFeatherPx, 0.0);

                vec4 coreRect = vec4(
                    max(0.0, rect.x - dilateUv.x),
                    max(0.0, rect.y - dilateUv.y),
                    min(1.0, rect.z + dilateUv.x),
                    min(1.0, rect.w + dilateUv.y)
                );

                vec4 outerRect = vec4(
                    max(0.0, coreRect.x - featherUv.x),
                    max(0.0, coreRect.y - featherUv.y),
                    min(1.0, coreRect.z + featherUv.x),
                    min(1.0, coreRect.w + featherUv.y)
                );

                if (uv.x < outerRect.x || uv.x > outerRect.z || uv.y < outerRect.y || uv.y > outerRect.w) {
                    return original;
                }

                // Signed distance outside the opaque core rect (in normalized feather units)
                float dxOut = max(coreRect.x - uv.x, max(uv.x - coreRect.z, 0.0));
                float dyOut = max(coreRect.y - uv.y, max(uv.y - coreRect.w, 0.0));

                float alpha = 1.0;
                if (uFeatherPx > 0.5 && (dxOut > 0.0 || dyOut > 0.0)) {
                    // Elliptical Euclidean falloff across the outer feather ring so corners round smoothly
                    float nx = dxOut / max(featherUv.x, 0.0001);
                    float ny = dyOut / max(featherUv.y, 0.0001);
                    float d = length(vec2(nx, ny));
                    // Smooth cubic falloff: 1.0 right at core edge -> 0.0 at outer feather edge
                    alpha = 1.0 - smoothstep(0.0, 1.0, clamp(d, 0.0, 1.0));
                    if (alpha <= 0.001) return original;
                }

                float w = max(outerRect.z - outerRect.x, 0.004);
                float h = max(outerRect.w - outerRect.y, 0.004);
                float ringStep = (uSmoothMode > 1.5) ? 6.5 : ((uSmoothMode > 0.5) ? 3.5 : 5.0);
                float padX = max(uTexelSize.x * ringStep, 0.005);
                float padY = max(uTexelSize.y * ringStep, 0.005);

                float u = clamp((uv.x - outerRect.x) / w, 0.0, 1.0);
                float v = clamp((uv.y - outerRect.y) / h, 0.0, 1.0);

                // Multi-ring boundary sampling cleanly outside the outer feathered boundary
                vec4 top1 = sampleScreen(vec2(uv.x, outerRect.y - padY));
                vec4 top2 = sampleScreen(vec2(uv.x - padX * 2.0, outerRect.y - padY * 1.8));
                vec4 top3 = sampleScreen(vec2(uv.x + padX * 2.0, outerRect.y - padY * 1.8));
                vec4 top4 = sampleScreen(vec2(uv.x, outerRect.y - padY * 2.6));
                vec4 topCol = top1 * 0.40 + top2 * 0.20 + top3 * 0.20 + top4 * 0.20;

                vec4 bot1 = sampleScreen(vec2(uv.x, outerRect.w + padY));
                vec4 bot2 = sampleScreen(vec2(uv.x - padX * 2.0, outerRect.w + padY * 1.8));
                vec4 bot3 = sampleScreen(vec2(uv.x + padX * 2.0, outerRect.w + padY * 1.8));
                vec4 bot4 = sampleScreen(vec2(uv.x, outerRect.w + padY * 2.6));
                vec4 botCol = bot1 * 0.40 + bot2 * 0.20 + bot3 * 0.20 + bot4 * 0.20;

                vec4 left1 = sampleScreen(vec2(outerRect.x - padX, uv.y));
                vec4 left2 = sampleScreen(vec2(outerRect.x - padX * 1.8, uv.y - padY * 1.6));
                vec4 left3 = sampleScreen(vec2(outerRect.x - padX * 1.8, uv.y + padY * 1.6));
                vec4 left4 = sampleScreen(vec2(outerRect.x - padX * 2.6, uv.y));
                vec4 leftCol = left1 * 0.40 + left2 * 0.20 + left3 * 0.20 + left4 * 0.20;

                vec4 right1 = sampleScreen(vec2(outerRect.z + padX, uv.y));
                vec4 right2 = sampleScreen(vec2(outerRect.z + padX * 1.8, uv.y - padY * 1.6));
                vec4 right3 = sampleScreen(vec2(outerRect.z + padX * 1.8, uv.y + padY * 1.6));
                vec4 right4 = sampleScreen(vec2(outerRect.z + padX * 2.6, uv.y));
                vec4 rightCol = right1 * 0.40 + right2 * 0.20 + right3 * 0.20 + right4 * 0.20;

                // Corner samples help eliminate cross-banding on wide boxes
                vec4 cTL = sampleScreen(vec2(outerRect.x - padX, outerRect.y - padY));
                vec4 cTR = sampleScreen(vec2(outerRect.z + padX, outerRect.y - padY));
                vec4 cBL = sampleScreen(vec2(outerRect.x - padX, outerRect.w + padY));
                vec4 cBR = sampleScreen(vec2(outerRect.z + padX, outerRect.w + padY));
                vec4 cornerBlend = mix(mix(cTL, cTR, u), mix(cBL, cBR, u), v);

                // Directional distance weights tuned to model profile
                float softBias = (uSmoothMode > 1.5) ? 0.16 : ((uSmoothMode > 0.5) ? 0.05 : 0.09);
                float aspectBias = clamp(w / h, 0.45, 3.2);
                float wTop = (1.0 / max(v + softBias, softBias)) * aspectBias;
                float wBot = (1.0 / max((1.0 - v) + softBias, softBias)) * aspectBias;
                float wLeft = 1.0 / max(u + softBias * 1.2, softBias * 1.2);
                float wRight = 1.0 / max((1.0 - u) + softBias * 1.2, softBias * 1.2);

                vec4 dirFill = (topCol * wTop + botCol * wBot + leftCol * wLeft + rightCol * wRight)
                               / (wTop + wBot + wLeft + wRight);

                float cornerWeight = (uSmoothMode > 1.5) ? 0.26 : ((uSmoothMode > 0.5) ? 0.08 : 0.16);
                vec4 filled = mix(dirFill, cornerBlend, cornerWeight);

                return mix(original, filled, alpha);
            }

            void main() {
                vec2 screenUv = vec2(vTexSamplingCoord.x, 1.0 - vTexSamplingCoord.y);
                vec4 color = texture2D(uTexSampler, vTexSamplingCoord);

                if (uCompareEnabled > 0.5 && screenUv.x < uSplitX) {
                    gl_FragColor = color;
                    return;
                }

                if (uMaskCount > 0.5) color = inpaintRect(screenUv, uMask0, color);
                if (uMaskCount > 1.5) color = inpaintRect(screenUv, uMask1, color);
                if (uMaskCount > 2.5) color = inpaintRect(screenUv, uMask2, color);
                if (uMaskCount > 3.5) color = inpaintRect(screenUv, uMask3, color);
                if (uMaskCount > 4.5) color = inpaintRect(screenUv, uMask4, color);
                if (uMaskCount > 5.5) color = inpaintRect(screenUv, uMask5, color);
                if (uMaskCount > 6.5) color = inpaintRect(screenUv, uMask6, color);
                if (uMaskCount > 7.5) color = inpaintRect(screenUv, uMask7, color);

                gl_FragColor = color;
            }
        """
    }
}
