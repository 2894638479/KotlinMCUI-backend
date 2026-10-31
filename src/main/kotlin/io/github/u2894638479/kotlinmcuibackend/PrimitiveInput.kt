package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.image.ImageHolder
import io.github.u2894638479.kotlinmcui.image.ImageSource
import io.github.u2894638479.kotlinmcui.math.Measure
import io.github.u2894638479.kotlinmcui.math.MeasureArray
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite
import net.minecraft.resources.ResourceLocation

/**
 * The checks and value snapshots the renderer performs before it records a primitive.
 *
 * Everything here is deliberately free of OpenGL and of the render parameter, so the real input
 * path can be exercised by JVM tests without a client. The renderer holds one [PrimitiveSnapshot]
 * and reuses it; no call allocates a `FloatArray` or a per-vertex object.
 */
internal object PrimitiveInput {
    /** Untextured triangle vertices read two measures: `x, y`. */
    const val XY_STRIDE = 2

    /** Textured triangle vertices read four measures: `x, y, u, v`. */
    const val XYUV_STRIDE = 4

    /**
     * Rejects a triangle list whose structure cannot describe whole triangles.
     *
     * The length comparison is a quotient and a remainder, never `count * stride`, so the check
     * itself cannot overflow. The message is an argument error because the caller built the input.
     */
    fun requireTriangleStructure(vertexCount: Int, colorCount: Int, stride: Int) {
        require(colorCount % 3 == 0) {
            "a triangle list needs one colour per vertex and whole triangles, got $colorCount colours"
        }
        require(vertexCount % stride == 0 && vertexCount / stride == colorCount) {
            "expected $stride measures per vertex for $colorCount vertices, got $vertexCount measures"
        }
    }

    /** Whether a measure survives both the finite check and this backend's conversion to `Float`. */
    fun isDrawable(value: Measure): Boolean = value.isFinite && value.raw.toFloat().isFinite()

    /**
     * Whether every measure in [vertices] is usable, reading `stride` values per vertex.
     *
     * Used for both triangle formats; the caller passes the stride fixed by the overload. UV
     * values are checked exactly like positions, so a nonfinite UV skips the whole call.
     */
    fun measuresDrawable(vertices: MeasureArray, stride: Int): Boolean {
        if(vertices.size % stride != 0) return false
        var index = 0
        while(index < vertices.size) {
            var component = 0
            while(component < stride) {
                if(!isDrawable(vertices[index + component])) return false
                component++
            }
            index += stride
        }
        return true
    }

    /**
     * The textured triangle preflight: `x, y, u, v` per vertex, with `u`/`v` normalised by the
     * already validated nominal image size.
     *
     * A quotient that left the finite `Float` range is rejected just like a nonfinite input, so a
     * recorded vertex never carries an infinite texture coordinate. Negative and out-of-range UVs
     * remain legal.
     */
    fun texturedMeasuresDrawable(vertices: MeasureArray, imageWidth: Float, imageHeight: Float): Boolean {
        if(vertices.size % XYUV_STRIDE != 0) return false
        var index = 0
        while(index < vertices.size) {
            val x = vertices[index]
            val y = vertices[index + 1]
            val u = vertices[index + 2]
            val v = vertices[index + 3]
            if(!isDrawable(x) || !isDrawable(y) || !isDrawable(u) || !isDrawable(v)) return false
            if(!(u.raw.toFloat() / imageWidth).isFinite()) return false
            if(!(v.raw.toFloat() / imageHeight).isFinite()) return false
            index += XYUV_STRIDE
        }
        return true
    }

    /**
     * The texture location a textured primitive draws through, or `null` for "no image at all".
     *
     * A null source means the holder is empty or its pixels have not arrived: drawing nothing is the
     * contract. A source this backend cannot load, and a resource id that does not parse, are
     * confirmed failures: they map to the platform missing texture and keep the textured path.
     * `ResourceLocation.tryParse` answers null rather than throwing, so caller data never escapes as
     * an argument exception.
     */
    fun textureOf(source: ImageSource?): ResourceLocation? = when(source) {
        null -> null
        is ImageSource.Resource -> ResourceLocation.tryParse(source.location) ?: missingTexture()
        else -> missingTexture()
    }

    /** The platform's own missing-texture placeholder, still a texture rather than a colour fill. */
    fun missingTexture(): ResourceLocation = MissingTextureAtlasSprite.getLocation()
}

/**
 * Reusable storage for one primitive's numeric arguments.
 *
 * [readQuad], [readImage] and [readUv] validate and copy at the same time. After a successful call
 * the caller may rewrite its `MutRect` or holder; the recorded values live in the arrays here.
 */
internal class PrimitiveSnapshot {
    /** `left, top, right, bottom`, already converted to `Float`. */
    val quad = FloatArray(4)

    /** Normalised `u0, v0, u1, v1`, already divided by the nominal image size. */
    val uv = FloatArray(4)

    /** Nominal image `width, height`, already converted to `Float`. */
    val size = FloatArray(2)

    /**
     * Snapshots a destination rectangle.
     *
     * `false` means the call must draw nothing: an unmeasured, nonfinite or Float-overflowing edge,
     * or a width/height that is not finite and positive.
     */
    fun readQuad(rect: Rect): Boolean {
        val left = rect.left
        val top = rect.top
        val right = rect.right
        val bottom = rect.bottom
        if(!PrimitiveInput.isDrawable(left) || !PrimitiveInput.isDrawable(top) ||
            !PrimitiveInput.isDrawable(right) || !PrimitiveInput.isDrawable(bottom)) return false
        val l = left.raw.toFloat()
        val t = top.raw.toFloat()
        val r = right.raw.toFloat()
        val b = bottom.raw.toFloat()
        // Width and height themselves must stay finite: two finite edges can still differ by more
        // than Float.MAX_VALUE, which would be an infinite destination extent.
        val width = r - l
        val height = b - t
        if(!width.isFinite() || !height.isFinite() || !(width > 0f) || !(height > 0f)) return false
        quad[0] = l
        quad[1] = t
        quad[2] = r
        quad[3] = b
        return true
    }

    /**
     * Snapshots an image's nominal size.
     *
     * A nonpositive or nonfinite nominal width/height makes the textured call undrawable: the UV
     * division would be undefined, so the caller skips the whole call instead of dividing by zero.
     */
    fun readImage(image: ImageHolder): Boolean {
        val width = image.width
        val height = image.height
        if(!PrimitiveInput.isDrawable(width) || !PrimitiveInput.isDrawable(height)) return false
        val w = width.raw.toFloat()
        val h = height.raw.toFloat()
        if(!(w > 0f) || !(h > 0f)) return false
        size[0] = w
        size[1] = h
        return true
    }

    /**
     * Snapshots a UV rectangle and normalises it with the previously read [size].
     *
     * Negative and out-of-range UVs are legal and are not clamped. Only a nonfinite value, or a
     * quotient that left the finite range, rejects the call.
     */
    fun readUv(rect: Rect): Boolean {
        val left = rect.left
        val top = rect.top
        val right = rect.right
        val bottom = rect.bottom
        if(!PrimitiveInput.isDrawable(left) || !PrimitiveInput.isDrawable(top) ||
            !PrimitiveInput.isDrawable(right) || !PrimitiveInput.isDrawable(bottom)) return false
        val width = size[0]
        val height = size[1]
        val u0 = left.raw.toFloat() / width
        val v0 = top.raw.toFloat() / height
        val u1 = right.raw.toFloat() / width
        val v1 = bottom.raw.toFloat() / height
        if(!u0.isFinite() || !v0.isFinite() || !u1.isFinite() || !v1.isFinite()) return false
        uv[0] = u0
        uv[1] = v0
        uv[2] = u1
        uv[3] = v1
        return true
    }
}
