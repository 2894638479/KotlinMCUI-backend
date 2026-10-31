package io.github.u2894638479.kotlinmcuibackend

import kotlin.math.roundToInt

/**
 * An independent CPU statement of the rendering contract, for the conformance tests.
 *
 * It is deliberately written from the contract rather than from the shader: straight encoded
 * RGBA in `0..1`, premultiply each corner, interpolate the premultiplied values, multiply the
 * premultiplied texture sample (or not), apply the modulator as a straight tint, then composite
 * with source-over on **all four** channels. The GPU test compares pixels rendered by the real
 * production program against these values.
 */
internal object GradientReference {
    /** Straight RGBA of an 8-bit colour, as the contract's `0..1` encoded components. */
    fun rgba(r: Int, g: Int, b: Int, a: Int): FloatArray =
        floatArrayOf(r / 255f, g / 255f, b / 255f, a / 255f)

    /** `rgb *= a` on a straight colour, leaving alpha in place. */
    fun premultiply(straight: FloatArray): FloatArray = floatArrayOf(
        straight[0] * straight[3], straight[1] * straight[3], straight[2] * straight[3], straight[3]
    )

    /** One bilinear field evaluation: the four corner colours are premultiplied before weighting. */
    fun bilinear(c0: FloatArray, c1: FloatArray, c2: FloatArray, c3: FloatArray, u: Float, v: Float): FloatArray {
        val w0 = (1f - u) * (1f - v)
        val w1 = u * (1f - v)
        val w2 = (1f - u) * v
        val w3 = u * v
        val p0 = premultiply(c0)
        val p1 = premultiply(c1)
        val p2 = premultiply(c2)
        val p3 = premultiply(c3)
        return FloatArray(4) { channel ->
            p0[channel] * w0 + p1[channel] * w1 + p2[channel] * w2 + p3[channel] * w3
        }
    }

    /** A premultiplied gradient multiplied by a straight texel: `rgb *= t.rgb * t.a, a *= t.a`. */
    fun textured(gradientPremultiplied: FloatArray, texel: FloatArray): FloatArray {
        val premultipliedTexel = premultiply(texel)
        return FloatArray(4) { gradientPremultiplied[it] * premultipliedTexel[it] }
    }

    /** The vanilla straight shader colour applied to a premultiplied source. */
    fun modulate(sourcePremultiplied: FloatArray, modulator: FloatArray): FloatArray {
        val factor = floatArrayOf(
            modulator[0] * modulator[3],
            modulator[1] * modulator[3],
            modulator[2] * modulator[3],
            modulator[3],
        )
        return FloatArray(4) { sourcePremultiplied[it] * factor[it] }
    }

    /** `src + dst * (1 - src.a)` on every channel, including destination alpha. */
    fun over(sourcePremultiplied: FloatArray, destination: FloatArray): FloatArray {
        val keep = 1f - sourcePremultiplied[3]
        return FloatArray(4) { sourcePremultiplied[it] + destination[it] * keep }
    }

    /** Rounds an encoded component to the 8-bit value a framebuffer read would return. */
    fun toByte(value: Float): Int = (value * 255f).roundToInt().coerceIn(0, 255)
}
