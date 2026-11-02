package io.github.u2894638479.kotlinmcuibackend

import org.joml.Matrix4f
import kotlin.math.abs

/**
 * The CPU side of precise clipping.
 *
 * A clip is a convex polygon in framebuffer pixels. The projected quad of a `withScissor` rect is
 * computed once, at entry, from the complete local-to-output transform; every nested clip is the
 * exact intersection of that polygon with the parent's, so the stencil mask never has to fall back
 * to an axis-aligned bound. This file is free of OpenGL, so the ordinary JVM tests drive the same
 * projection and intersection the renderer uses.
 */

/**
 * One convex polygon in framebuffer pixels, top-left origin.
 *
 * The arrays are parallel and grow with the actual polygon complexity. A nested scope copies its
 * parent and clips in place, so storage on the active stack is reused rather than capped. The
 * vertex order is the polygon order (not the `lt, rt, lb, rb` order the quad emitter uses).
 */
internal class ClipPolygon {
    var xs = FloatArray(INITIAL_POINTS)
    var ys = FloatArray(INITIAL_POINTS)
    internal var count = 0

    val isEmpty get() = count < 3

    fun clear() {
        count = 0
    }

    fun add(x: Float, y: Float) {
        ensure(count + 1)
        xs[count] = x
        ys[count] = y
        count++
    }

    fun copyFrom(other: ClipPolygon) {
        ensure(other.count)
        count = other.count
        System.arraycopy(other.xs,0,xs,0,count)
        System.arraycopy(other.ys,0,ys,0,count)
    }

    /** The signed area in pixels^2; positive for the order [add] expects. */
    fun area(): Float = signedArea().toFloat()

    /** The signed area computed in double precision, for orientation and degenerate checks. */
    fun signedArea(): Double {
        if(count < 3) return 0.0
        var sum = 0.0
        var previous = count - 1
        for(index in 0 until count) {
            sum += xs[previous].toDouble() * ys[index] - xs[index].toDouble() * ys[previous]
            previous = index
        }
        return sum * 0.5
    }

    /** Reverses the vertex order, which flips the sign of [area] without moving the polygon. */
    fun reverse() {
        var left = 0
        var right = count - 1
        while(left < right) {
            val x = xs[left]; xs[left] = xs[right]; xs[right] = x
            val y = ys[left]; ys[left] = ys[right]; ys[right] = y
            left++
            right--
        }
    }

    /** Drops one vertex; the caller has checked the index. */
    fun removeAt(index: Int) {
        if(index < 0 || index >= count) return
        for(position in index until count - 1) {
            xs[position] = xs[position + 1]
            ys[position] = ys[position + 1]
        }
        count--
    }

    fun bounds(out: FloatArray) {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for(index in 0 until count) {
            if(xs[index] < minX) minX = xs[index]
            if(xs[index] > maxX) maxX = xs[index]
            if(ys[index] < minY) minY = ys[index]
            if(ys[index] > maxY) maxY = ys[index]
        }
        out[0] = minX
        out[1] = minY
        out[2] = maxX
        out[3] = maxY
    }

    /**
     * This polygon as an exact axis-aligned rectangle, or null.
     *
     * The polygon is recognised by its ordered edges, never by comparing its vertices with a
     * bounding box: consecutive vertices must share exactly one coordinate bit-for-bit, the four
     * edges must alternate horizontal and vertical, and the vertices must be the four distinct
     * combinations of two x and two y values. A bowtie, a repeated corner, a shear or any rotation
     * therefore fails even when its bounding box is identical, and no epsilon can turn a slightly
     * rotated square into a scissor.
     *
     * Unlike an integer rectangle this keeps the projected floating-point edges. A later scope
     * intersects against these exact values; only the raster install may turn them into an
     * integer scissor.
     */
    fun asAxisRect(): ClipRectF? {
        if(count != 4) return null
        for(index in 0 until 4) {
            if(!xs[index].isFinite() || !ys[index].isFinite()) return null
        }
        // Exactly two x values and two y values, each occurring twice. Two identical values (or a
        // repeated corner) leave a single distinct value and fail here.
        val firstX = xs[0]
        var secondX = Float.NaN
        for(index in 1 until 4) if(xs[index] != firstX) { secondX = xs[index]; break }
        if(secondX.isNaN()) return null
        if(xs.count { it == firstX } != 2 || xs.count { it == secondX } != 2) return null
        val firstY = ys[0]
        var secondY = Float.NaN
        for(index in 1 until 4) if(ys[index] != firstY) { secondY = ys[index]; break }
        if(secondY.isNaN()) return null
        if(ys.count { it == firstY } != 2 || ys.count { it == secondY } != 2) return null
        // The four vertices must be four distinct combinations, each exactly once.
        for(index in 0 until 4) for(other in index + 1 until 4) {
            if(xs[index] == xs[other] && ys[index] == ys[other]) return null
        }
        // Every edge is exactly horizontal or exactly vertical, and neighbouring edges alternate.
        // This is what rejects a bowtie traversal of the same four corners.
        val vertical = BooleanArray(4)
        for(index in 0 until 4) {
            val next = if(index == 3) 0 else index + 1
            val shareX = xs[index] == xs[next]
            val shareY = ys[index] == ys[next]
            if(shareX == shareY) return null
            vertical[index] = shareX
        }
        for(index in 0 until 4) if(vertical[index] == vertical[(index + 1) and 3]) return null
        return ClipRectF(
            minOf(firstX,secondX),minOf(firstY,secondY),maxOf(firstX,secondX),maxOf(firstY,secondY)
        )
    }

    private fun ensure(needed: Int) {
        if(needed <= xs.size) return
        var capacity = xs.size
        while(capacity < needed) capacity *= 2
        xs = xs.copyOf(capacity)
        ys = ys.copyOf(capacity)
    }

    private companion object {
        const val INITIAL_POINTS = 16
    }
}

/** An exact, floating-point rectangle in framebuffer pixels, top-left origin. */
internal class ClipRectF(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top

    /**
     * This rectangle as an integer scissor, only when every edge is exactly integral.
     *
     * A non-integral edge is deliberately not rounded: the rounded corner would become the logical
     * parent a later scope intersects against, which is the bounding-box approximation the stencil
     * path exists to avoid. [ClipGeometry.axisRectScissor] converts the raster pixel set instead
     * and leaves this geometry untouched.
     */
    fun asIntegerRect(): ClipRect? {
        if(!integral(left) || !integral(top) || !integral(right) || !integral(bottom)) return null
        // A scissor is an int rectangle; a projected rectangle outside that range (a very large
        // finite clip, for example) must stay an AxisRect rather than wrap. Its raster conversion
        // clamps to the destination, which is where the geometry is clipped anyway.
        if(right.toDouble() - left.toDouble() > Int.MAX_VALUE.toDouble()) return null
        if(bottom.toDouble() - top.toDouble() > Int.MAX_VALUE.toDouble()) return null
        return ClipRect(left.toInt(),top.toInt(),right.toInt(),bottom.toInt())
    }

    private fun integral(value: Float): Boolean {
        if(!value.isFinite()) return false
        val wide = value.toDouble()
        if(wide < Int.MIN_VALUE.toDouble() || wide > Int.MAX_VALUE.toDouble()) return false
        return wide == Math.floor(wide)
    }
}

/** An integer, top-left-origin rectangle, already validated to have non-negative extent. */
internal class ClipRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

/**
 * The cumulative clip of a scope: empty, a hardware scissor, an exact fractional axis rectangle,
 * or a stencil polygon.
 *
 * [AxisRect] is pure geometry. Whether it is installed as a scissor or as a stencil mask is a
 * separate raster decision made by [PreciseClip] against the live destination; deciding it here
 * would let a GL sample count leak into the value later scopes intersect against.
 */
internal sealed class ClipShape {
    object Empty : ClipShape()
    class Scissor(val rect: ClipRect) : ClipShape()
    class AxisRect(val rect: ClipRectF) : ClipShape()
    class Polygon(val polygon: ClipPolygon) : ClipShape()
}

/** The projection and intersection maths shared by production and the tests. */
internal object ClipGeometry {
    /** Whether the four edges are usable as a clip rectangle at all. */
    fun readRect(rect: io.github.u2894638479.kotlinmcui.math.rect.Rect, out: FloatArray): Boolean {
        val left = rect.left.raw
        val top = rect.top.raw
        val right = rect.right.raw
        val bottom = rect.bottom.raw
        if(!finite(left) || !finite(top) || !finite(right) || !finite(bottom)) return false
        val width = right - left
        val height = bottom - top
        if(!finite(width) || !finite(height) || width <= 0.0 || height <= 0.0) return false
        // The rectangle is handed to float code afterwards. A finite double extent can still
        // overflow float (for example -3e38..3e38), which would turn the projected edges or the
        // scissor extent into infinity; reject it here rather than clip against an infinite box.
        if(width > Float.MAX_VALUE.toDouble() || height > Float.MAX_VALUE.toDouble()) return false
        out[0] = left.toFloat()
        out[1] = top.toFloat()
        out[2] = right.toFloat()
        out[3] = bottom.toFloat()
        if(!out[0].isFinite() || !out[1].isFinite() || !out[2].isFinite() || !out[3].isFinite()) return false
        if(!(out[2] > out[0]) || !(out[3] > out[1])) return false
        return true
    }

    /**
     * Projects the four corners of `left,top,right,bottom` into framebuffer pixels.
     *
     * The complete entry transform is frozen here: the platform pose (including any local `z`
     * translation) is composed with the draw's projection/model-view pair, then restricted to the
     * scope plane `z = 0` and passed through the viewport and the active projective transform. All
     * intermediate matrix products and determinants use double precision, so a valid transform
     * that differs from the identity only by homogeneous scale is not rejected or overflowed.
     * Every corner must have a finite positive homogeneous weight and the whole transform must be
     * invertible; a failure returns `false` and the caller treats the scope as empty.
     *
     * @param pose the platform pose matrix, including the GUI scale the platform applied
     * @param modelViewProjection `projection * modelView`, exactly as the draw path composes it
     * @param projective the active projective transform, or null
     * @param viewport GL viewport as `x, y, width, height`
     * @param framebufferHeight the destination's height in pixels, for the top-down flip
     */
    fun projectRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        pose: Matrix4f,
        modelViewProjection: Matrix4f,
        projective: ProjectiveTransform?,
        viewport: IntArray,
        framebufferHeight: Int,
        out: ClipPolygon,
    ): Boolean {
        out.clear()
        if(viewport.size < 4 || viewport[2] <= 0 || viewport[3] <= 0 || framebufferHeight <= 0) return false
        if(!finite(left) || !finite(top) || !finite(right) || !finite(bottom)) return false
        if(!(right > left) || !(bottom > top)) return false
        val projective4 = if(projective == null) {
            IDENTITY_4
        } else {
            // Column-major 4x4 embedding of the 2D projective. The scope plane is local z = 0, so
            // the projective's output z is zero; the pose may still turn that point and its
            // homogeneous weight into x/y/z/w contributions before the MVP.
            doubleArrayOf(
                projective.m00.toDouble(),projective.m10.toDouble(),0.0,projective.m20.toDouble(),
                projective.m01.toDouble(),projective.m11.toDouble(),0.0,projective.m21.toDouble(),
                0.0,0.0,1.0,0.0,
                projective.m02.toDouble(),projective.m12.toDouble(),0.0,projective.m22.toDouble(),
            )
        }
        if(!isFinite(projective4)) return false

        val pose4 = DoubleArray(16)
        val mvp4 = DoubleArray(16)
        readMatrix(pose,pose4)
        readMatrix(modelViewProjection,mvp4)
        val poseProjective = DoubleArray(16)
        val full = DoubleArray(16)
        multiply4(pose4,projective4,poseProjective)
        multiply4(mvp4,poseProjective,full)
        if(!isFinite(full)) return false

        // Restrict (x, y, z, w) to the scope plane z = 0. Rows 0, 1 and 3 become 3-vectors in
        // (x, y, 1); row 2 is unnecessary before the viewport's perspective divide.
        val r0x = full[0]; val r0y = full[4]; val r0c = full[12]
        val r1x = full[1]; val r1y = full[5]; val r1c = full[13]
        val r3x = full[3]; val r3y = full[7]; val r3c = full[15]

        val halfWidth = viewport[2] * 0.5
        val halfHeight = viewport[3] * 0.5
        val offsetX = viewport[0] + halfWidth
        val offsetY = framebufferHeight - viewport[1] - halfHeight

        // The platform applies the active projective before the pose; the viewport is the final
        // output mapping. So the entry transform is viewport * mvp * pose * projective.
        // V * (mvp * pose * projective): the viewport's offset multiplies the complete
        // homogeneous row, not only its constant term, because the projective can put x/y into w.
        val combined = doubleArrayOf(
            halfWidth * r0x + offsetX * r3x, halfWidth * r0y + offsetX * r3y, halfWidth * r0c + offsetX * r3c,
            -halfHeight * r1x + offsetY * r3x, -halfHeight * r1y + offsetY * r3y, -halfHeight * r1c + offsetY * r3c,
            r3x, r3y, r3c,
        )
        if(!isFinite(combined) || !isInvertible(combined)) return false

        // lt, rt, rb, lb: the polygon order, not the quad emitter's lt, rt, lb, rb order.
        for(index in 0 until 4) {
            val x = if(index == 0 || index == 3) left.toDouble() else right.toDouble()
            val y = if(index < 2) top.toDouble() else bottom.toDouble()
            val clipX = combined[0] * x + combined[1] * y + combined[2]
            val clipY = combined[3] * x + combined[4] * y + combined[5]
            val clipW = combined[6] * x + combined[7] * y + combined[8]
            if(!clipX.isFinite() || !clipY.isFinite() || !clipW.isFinite()) return false
            if(!(clipW > 0.0)) return false
            val px = clipX / clipW
            val py = clipY / clipW
            if(!px.isFinite() || !py.isFinite()) return false
            val fx = px.toFloat()
            val fy = py.toFloat()
            if(!fx.isFinite() || !fy.isFinite()) return false
            out.add(fx,fy)
        }
        if(out.isEmpty) return false
        val area = out.signedArea()
        if(!area.isFinite() || area == 0.0) return false
        // A positive-area polygon is already the orientation the clipper expects; a reflection in
        // the transform can flip it, so normalise instead of rejecting a valid mirror.
        if(area < 0.0) out.reverse()
        return true
    }

    /**
     * The exact intersection of a parent clip and a new projected quad.
     *
     * A null parent means "no clip yet", which is the outermost scope. The result is `Empty` when
     * the polygons do not meet, a `Scissor` when the intersection is exactly an integral
     * axis-aligned rectangle, an `AxisRect` when it is an exactly axis-aligned but fractional
     * rectangle, and the flattened convex polygon otherwise. No vertex-count cap or approximation
     * is applied: storage grows to the real number of edges in the half-plane intersection.
     *
     * An `AxisRect` parent is intersected against its exact floating-point edges. Rounding it to
     * the raster scissor's integers first would let a rotated child intersect against a slightly
     * different region than the one the parent actually drew.
     */
    fun intersect(parent: ClipShape?, quad: ClipPolygon?): ClipShape {
        if(quad == null || quad.isEmpty) return ClipShape.Empty
        val subject = ClipPolygon()
        when(parent) {
            null -> {
                subject.copyFrom(quad)
            }
            is ClipShape.Empty -> return ClipShape.Empty
            is ClipShape.Scissor -> {
                val rect = parent.rect
                if(rect.width <= 0 || rect.height <= 0) return ClipShape.Empty
                val painter = ClipPolygon()
                addRect(painter,rect.left.toFloat(),rect.top.toFloat(),rect.right.toFloat(),rect.bottom.toFloat())
                if(!clip(subject,quad,painter)) return ClipShape.Empty
            }
            is ClipShape.AxisRect -> {
                val rect = parent.rect
                if(!(rect.right > rect.left) || !(rect.bottom > rect.top)) return ClipShape.Empty
                val painter = ClipPolygon()
                addRect(painter,rect.left,rect.top,rect.right,rect.bottom)
                if(!clip(subject,quad,painter)) return ClipShape.Empty
            }
            is ClipShape.Polygon -> {
                if(!clip(subject,quad,parent.polygon)) return ClipShape.Empty
            }
        }
        if(subject.isEmpty) return ClipShape.Empty
        val axis = subject.asAxisRect()
        if(axis != null) {
            val integral = axis.asIntegerRect()
            return if(integral != null) ClipShape.Scissor(integral) else ClipShape.AxisRect(axis)
        }
        return ClipShape.Polygon(subject)
    }

    /**
     * The integer pixel set [rect] covers on a single-sample, hard-clipped destination, or null
     * when that set cannot be proven equal to the hardware scissor.
     *
     * A single-sample stencil mask covers a pixel exactly when its centre is inside the rectangle,
     * with the left/top edges inclusive and the right/bottom edges exclusive. The integer index of
     * such an edge is therefore `ceil(edge - 0.5)`, which equals `round(edge)` away from a half.
     * Two ambiguities are rejected rather than guessed:
     *
     * - An edge exactly half-way through a pixel puts the centre on the boundary, where the
     *   rasteriser's fill rule decides. The guard rejects every edge within the guard distance of
     *   a pixel centre, so such shapes keep the stencil path.
     * - The GPU snaps vertices to its subpixel grid, which can move an edge by up to half a
     *   subpixel unit (queried from `GL_SUBPIXEL_BITS`, floored at four bits). Edges closer than
     *   that to a centre cannot be proven to land on the same side, so they also keep the stencil
     *   path. The guard additionally never drops below 1/64 px and includes a float-roundtrip term
     *   for the mask shader's removal of the viewport offset/scale and the GL viewport transform.
     *   That term grows with the destination extent: at 4K it is a few thousandths of a pixel and
     *   the 1/64 px floor dominates, while a very large framebuffer makes the near-centre band
     *   wider instead of trusting a float NDC round trip that cannot be proven.
     *
     * Edges outside the destination are clamped before the guard is evaluated: geometry is clipped
     * at the viewport, so an off-screen edge cannot change which destination pixels are covered,
     * and clamping keeps a huge finite coordinate from overflowing the `Int` conversion or
     * inflating the ulp term.
     *
     * This is a pure function so the ordinary JVM tests drive the same conversion. A null result
     * does not mean empty; the caller must install the exact stencil mask. A non-null result with
     * `left == right` or `top == bottom` is a proven-empty pixel set: the shape is still valid
     * geometry for later intersections, so the block still runs and nested scopes still intersect
     * against it.
     */
    fun axisRectScissor(rect: ClipRectF, subpixelBits: Int, width: Int, height: Int): ClipRect? {
        if(width <= 0 || height <= 0) return null
        val left = rect.left.toDouble()
        val top = rect.top.toDouble()
        val right = rect.right.toDouble()
        val bottom = rect.bottom.toDouble()
        if(!left.isFinite() || !top.isFinite() || !right.isFinite() || !bottom.isFinite()) return null
        if(!(right > left) || !(bottom > top)) return null
        val x0 = edgeIndex(left,width,subpixelBits) ?: return null
        val x1 = edgeIndex(right,width,subpixelBits) ?: return null
        val y0 = edgeIndex(top,height,subpixelBits) ?: return null
        val y1 = edgeIndex(bottom,height,subpixelBits) ?: return null
        return ClipRect(x0,y0,x1,y1)
    }

    private fun edgeIndex(edge: Double, limit: Int, subpixelBits: Int): Int? {
        val clamped = edge.coerceIn(-1.0,limit + 1.0)
        val shifted = clamped - 0.5
        val nearest = Math.rint(shifted)
        if(abs(shifted - nearest) <= guard(subpixelBits,clamped,limit)) return null
        return Math.ceil(shifted).coerceIn(0.0,limit.toDouble()).toInt()
    }

    /**
     * Half a subpixel unit (floored at four bits), at least 1/64 px, plus the float coordinate and
     * float-NDC/viewport round-trip slack for this destination extent.
     */
    private fun guard(subpixelBits: Int, coordinate: Double, extent: Int): Double {
        val bits = if(subpixelBits in MIN_SUBPIXEL_BITS..MAX_SUBPIXEL_BITS) subpixelBits else MIN_SUBPIXEL_BITS
        val snap = Math.scalb(1.0,-bits) * 0.5
        val ulp = Math.ulp(coordinate.toFloat()).toDouble()
        // drawMask converts framebuffer pixels to float NDC and the viewport maps them back. The
        // absolute error is bounded by a few float epsilons times the destination scale and the
        // represented coordinate; the factor below is deliberately larger than the two round trips
        // need and also covers a viewport offset of the same order.
        val roundTripScale = extent.toDouble() + abs(coordinate)
        val ndcRoundTrip = NDC_ROUNDTRIP_UNITS * roundTripScale * Math.ulp(1.0f).toDouble()
        return maxOf(snap,MIN_GUARD_PIXELS) + ULP_GUARD * ulp + ndcRoundTrip
    }

    private fun addRect(polygon: ClipPolygon, left: Float, top: Float, right: Float, bottom: Float) {
        polygon.add(left,top)
        polygon.add(right,top)
        polygon.add(right,bottom)
        polygon.add(left,bottom)
    }

    /** Sutherland-Hodgman against a convex, positively oriented clip polygon. */
    private fun clip(out: ClipPolygon, subject: ClipPolygon, clip: ClipPolygon): Boolean {
        if(subject.count < 3 || clip.count < 3) return false
        val input = ClipPolygon()
        input.copyFrom(subject)
        if(input.signedArea() < 0.0) input.reverse()
        var source = input
        var target = ClipPolygon()
        for(edge in 0 until clip.count) {
            val nextEdge = if(edge + 1 == clip.count) 0 else edge + 1
            val ax = clip.xs[edge].toDouble()
            val ay = clip.ys[edge].toDouble()
            val bx = clip.xs[nextEdge].toDouble()
            val by = clip.ys[nextEdge].toDouble()
            val edgeX = bx - ax
            val edgeY = by - ay
            // Convexity means a point is inside when every edge cross product has one sign. Compute
            // in double and keep every generated vertex; only exact consecutive duplicates collapse.
            val cross = DoubleArray(source.count)
            val inside = BooleanArray(source.count)
            for(index in 0 until source.count) {
                cross[index] = edgeX * (source.ys[index] - ay) - edgeY * (source.xs[index] - ax)
                inside[index] = cross[index] >= -INTERSECTION_EPSILON
            }
            target.clear()
            for(index in 0 until source.count) {
                val next = if(index + 1 == source.count) 0 else index + 1
                val currentInside = inside[index]
                val nextInside = inside[next]
                if(currentInside) addIfDistinct(target,source.xs[index],source.ys[index])
                if(currentInside != nextInside) {
                    val denominator = cross[index] - cross[next]
                    if(denominator != 0.0 && denominator.isFinite()) {
                        val raw = cross[index] / denominator
                        if(raw.isFinite()) {
                            val t = raw.coerceIn(0.0,1.0)
                            val x = source.xs[index] + (source.xs[next] - source.xs[index]) * t
                            val y = source.ys[index] + (source.ys[next] - source.ys[index]) * t
                            val fx = x.toFloat()
                            val fy = y.toFloat()
                            if(fx.isFinite() && fy.isFinite()) addIfDistinct(target,fx,fy)
                        }
                    }
                }
            }
            if(target.count < 3) return false
            val swap = source
            source = target
            target = swap
        }
        if(source.count < 3) return false
        if(source.signedArea() < 0.0) source.reverse()
        out.copyFrom(source)
        // A closing duplicate is not a polygon edge and would make the fan degenerate.
        if(out.count > 3) {
            val dx = out.xs[0] - out.xs[out.count - 1]
            val dy = out.ys[0] - out.ys[out.count - 1]
            if(dx * dx + dy * dy <= DUPLICATE_EPSILON * DUPLICATE_EPSILON) out.count--
        }
        return !out.isEmpty
    }

    private fun addIfDistinct(polygon: ClipPolygon, x: Float, y: Float) {
        if(polygon.count > 0) {
            val dx = x - polygon.xs[polygon.count - 1]
            val dy = y - polygon.ys[polygon.count - 1]
            if(dx * dx + dy * dy <= DUPLICATE_EPSILON * DUPLICATE_EPSILON) return
        }
        polygon.add(x,y)
    }

    private fun readMatrix(matrix: Matrix4f, out: DoubleArray) {
        // JOML names mCR (column, row); the backing order is column-major.
        out[0] = matrix.m00().toDouble(); out[1] = matrix.m01().toDouble()
        out[2] = matrix.m02().toDouble(); out[3] = matrix.m03().toDouble()
        out[4] = matrix.m10().toDouble(); out[5] = matrix.m11().toDouble()
        out[6] = matrix.m12().toDouble(); out[7] = matrix.m13().toDouble()
        out[8] = matrix.m20().toDouble(); out[9] = matrix.m21().toDouble()
        out[10] = matrix.m22().toDouble(); out[11] = matrix.m23().toDouble()
        out[12] = matrix.m30().toDouble(); out[13] = matrix.m31().toDouble()
        out[14] = matrix.m32().toDouble(); out[15] = matrix.m33().toDouble()
    }

    /** Column-major 4x4 multiplication, `out = a * b`. */
    private fun multiply4(a: DoubleArray, b: DoubleArray, out: DoubleArray) {
        for(column in 0 until 4) for(row in 0 until 4) {
            var sum = 0.0
            for(k in 0 until 4) sum += a[k * 4 + row] * b[column * 4 + k]
            out[column * 4 + row] = sum
        }
    }

    private fun finite(value: Double) = value.isFinite()
    private fun finite(value: Float) = value.isFinite()

    private fun isFinite(matrix: DoubleArray): Boolean {
        for(value in matrix) if(!value.isFinite()) return false
        return true
    }

    /**
     * A finite, non-zero determinant with no absolute size cutoff.
     *
     * Homogeneous scaling may put the raw determinant anywhere from 1e-60 to 1e60. Dividing the
     * matrix by its largest entry first keeps that value representable without changing whether it
     * is zero, so a small uniform transform is not mistaken for a singular one.
     */
    private fun isInvertible(matrix: DoubleArray): Boolean {
        var scale = 0.0
        for(value in matrix) {
            val absolute = abs(value)
            if(absolute > scale) scale = absolute
        }
        if(scale == 0.0 || !scale.isFinite()) return false
        val a = matrix[0] / scale
        val b = matrix[1] / scale
        val c = matrix[2] / scale
        val d = matrix[3] / scale
        val e = matrix[4] / scale
        val f = matrix[5] / scale
        val g = matrix[6] / scale
        val h = matrix[7] / scale
        val i = matrix[8] / scale
        val determinant = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        return determinant.isFinite() && determinant != 0.0
    }

    private val IDENTITY_4 = doubleArrayOf(
        1.0,0.0,0.0,0.0,
        0.0,1.0,0.0,0.0,
        0.0,0.0,1.0,0.0,
        0.0,0.0,0.0,1.0,
    )
    private const val INTERSECTION_EPSILON = 1e-6
    private const val DUPLICATE_EPSILON = 1e-6
    private const val MIN_SUBPIXEL_BITS = 4
    private const val MAX_SUBPIXEL_BITS = 16
    /** The smallest dead band around a pixel centre, in pixels, independent of the driver. */
    private const val MIN_GUARD_PIXELS = 1.0 / 64.0
    private const val ULP_GUARD = 8.0
    /** Conservative float-epsilon multiplier for a pixel -> float NDC -> GL viewport round trip. */
    private const val NDC_ROUNDTRIP_UNITS = 16.0
}
