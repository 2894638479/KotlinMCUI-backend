package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.ColorArray
import io.github.u2894638479.kotlinmcui.math.MeasureArray
import org.joml.Matrix4f

/**
 * The primitive shapes the gradient program draws, as a per-vertex mode.
 *
 * The low bit selects a texture multiply, the high bit selects a barycentric vertex colour
 * instead of the quad's bilinear corner field. The fragment shader decodes the same bits, and
 * because a batch may mix quads and triangle lists of one type key, the mode travels with the
 * vertex rather than with the draw.
 */
internal object GradientMode {
    const val TEXTURED = 1
    const val TRIANGLE = 2
    const val QUAD = 0
    const val QUAD_TEXTURED = TEXTURED
    const val TRIANGLE_TEXTURED = TRIANGLE or TEXTURED
}

/**
 * Receives one finished vertex: positions are already transformed to the space the gradient
 * program's model-view-projection matrix expects, and colours are straight (encoded RGBA).
 *
 * Colours are premultiplied where they are consumed, not here. For a quad all four corners are
 * carried by every vertex because the fragment shader evaluates the same bilinear field; for a
 * triangle [c0] is the vertex colour and the other three are ignored.
 */
internal interface GradientVertexSink {
    fun vertex(
        x: Float,
        y: Float,
        z: Float,
        gradientU: Float,
        gradientV: Float,
        gradientW: Float,
        c0: Color,
        c1: Color,
        c2: Color,
        c3: Color,
        textureU: Float,
        textureV: Float,
        mode: Int,
    )
}

/**
 * The interleaved float payload the gradient program uploads, and the shared code that writes a
 * quad or a triangle into it.
 *
 * One vertex is [FLOATS_PER_VERTEX] floats: position, the quad's local gradient coordinate and
 * homogeneous weight, four straight RGBA corners, the texture coordinate and the mode. Keeping
 * the four corner colours per vertex is what lets one batched run carry many independently tinted
 * quads; it is 100 bytes per vertex and is reused frame to frame.
 *
 * The buffer only grows by doubling and is cleared by [clear], so no draw allocates a vertex
 * object or a per-draw array.
 */
internal class GradientMesh : GradientVertexSink {
    var data = FloatArray(FLOATS_PER_VERTEX * 6)
        private set

    var vertexCount = 0
        private set

    fun clear() {
        vertexCount = 0
    }

    override fun vertex(
        x: Float,
        y: Float,
        z: Float,
        gradientU: Float,
        gradientV: Float,
        gradientW: Float,
        c0: Color,
        c1: Color,
        c2: Color,
        c3: Color,
        textureU: Float,
        textureV: Float,
        mode: Int,
    ) {
        vertexPacked(x,y,z,gradientU,gradientV,gradientW,c0.rgbaInt,c1.rgbaInt,c2.rgbaInt,c3.rgbaInt,textureU,textureV,mode)
    }

    /** The same append, with colours already packed as [Color.rgbaInt]; used by the renderer's replay. */
    fun vertexPacked(
        x: Float,
        y: Float,
        z: Float,
        gradientU: Float,
        gradientV: Float,
        gradientW: Float,
        c0: Int,
        c1: Int,
        c2: Int,
        c3: Int,
        textureU: Float,
        textureV: Float,
        mode: Int,
    ) {
        val base = vertexCount * FLOATS_PER_VERTEX
        ensureCapacity(base + FLOATS_PER_VERTEX)
        val out = data
        out[base + POSITION] = x
        out[base + POSITION + 1] = y
        out[base + POSITION + 2] = z
        out[base + GRADIENT] = gradientU
        out[base + GRADIENT + 1] = gradientV
        out[base + GRADIENT + 2] = gradientW
        writeColor(out,base + CORNER0,c0)
        writeColor(out,base + CORNER1,c1)
        writeColor(out,base + CORNER2,c2)
        writeColor(out,base + CORNER3,c3)
        out[base + TEX_COORD] = textureU
        out[base + TEX_COORD + 1] = textureV
        out[base + MODE] = mode.toFloat()
        vertexCount++
    }

    private fun ensureCapacity(floats: Int) {
        if(floats <= data.size) return
        var capacity = data.size
        while(capacity < floats) capacity *= 2
        data = data.copyOf(capacity)
    }

    private fun writeColor(out: FloatArray, at: Int, rgba: Int) {
        out[at] = (rgba ushr 24 and 255) / 255f
        out[at + 1] = (rgba ushr 16 and 255) / 255f
        out[at + 2] = (rgba ushr 8 and 255) / 255f
        out[at + 3] = (rgba and 255) / 255f
    }

    companion object {
        /** The number of floats one vertex occupies in [GradientMesh.data]. */
        const val FLOATS_PER_VERTEX = 25

        const val POSITION = 0
        const val GRADIENT = 3
        const val CORNER0 = 6
        const val CORNER1 = 10
        const val CORNER2 = 14
        const val CORNER3 = 18
        const val TEX_COORD = 22
        const val MODE = 24

        /** The attribute order the program binds: component counts, one entry per attribute. */
        val COMPONENTS = intArrayOf(3,3,4,4,4,4,2,1)
    }
}
