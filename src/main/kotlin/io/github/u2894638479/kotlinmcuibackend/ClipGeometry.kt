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
     * Whether this polygon is exactly an integer, axis-aligned rectangle.
     *
     * That is the only case the hardware scissor can replace the stencil: its half-open integer
     * test then covers exactly the pixel centres the polygon covers. Fractional or rotated edges
     * stay on the stencil path, so a scissor is never a bounding-box approximation.
     */
    fun asIntegerRect(): ClipRect? {
        if(count != 4) return null
        var minX = Long.MAX_VALUE
        var minY = Long.MAX_VALUE
        var maxX = Long.MIN_VALUE
        var maxY = Long.MIN_VALUE
        for(index in 0 until count) {
            val x = xs[index].toDouble()
            val y = ys[index].toDouble()
            if(!x.isFinite() || !y.isFinite()) return null
            val rx = Math.round(x)
            val ry = Math.round(y)
            if(abs(x - rx.toDouble()) > AXIS_EPSILON || abs(y - ry.toDouble()) > AXIS_EPSILON) return null
            // A scissor is an int rectangle; a projected polygon outside that range (a very large
            // finite clip, for example) must stay on the stencil path rather than wrap.
            if(rx < Int.MIN_VALUE.toLong() || rx > Int.MAX_VALUE.toLong()) return null
            if(ry < Int.MIN_VALUE.toLong() || ry > Int.MAX_VALUE.toLong()) return null
            if(rx < minX) minX = rx
            if(rx > maxX) maxX = rx
            if(ry < minY) minY = ry
            if(ry > maxY) maxY = ry
        }
        if(maxX <= minX || maxY <= minY) return null
        if(maxX - minX > Int.MAX_VALUE.toLong() || maxY - minY > Int.MAX_VALUE.toLong()) return null
        // A rectangle's four vertices are exactly the four bounding-box corners, once each.
        for(index in 0 until count) {
            val x = xs[index].toDouble()
            val y = ys[index].toDouble()
            val onVertical = abs(x - minX.toDouble()) <= AXIS_EPSILON || abs(x - maxX.toDouble()) <= AXIS_EPSILON
            val onHorizontal = abs(y - minY.toDouble()) <= AXIS_EPSILON || abs(y - maxY.toDouble()) <= AXIS_EPSILON
            if(!onVertical || !onHorizontal) return null
        }
        return ClipRect(minX.toInt(),minY.toInt(),maxX.toInt(),maxY.toInt())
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
        const val AXIS_EPSILON = 1e-3f
    }
}

/** An integer, top-left-origin rectangle, already validated to have positive extent. */
internal class ClipRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

/** The cumulative clip of a scope: empty, a hardware scissor, or a stencil polygon. */
internal sealed class ClipShape {
    object Empty : ClipShape()
    class Scissor(val rect: ClipRect) : ClipShape()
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
     * the polygons do not meet, a `Scissor` when the intersection is exactly an integer rectangle,
     * and the flattened convex polygon otherwise. No vertex-count cap or approximation is applied:
     * storage grows to the real number of edges in the half-plane intersection.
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
                painter.add(rect.left.toFloat(),rect.top.toFloat())
                painter.add(rect.right.toFloat(),rect.top.toFloat())
                painter.add(rect.right.toFloat(),rect.bottom.toFloat())
                painter.add(rect.left.toFloat(),rect.bottom.toFloat())
                if(!clip(subject,quad,painter)) return ClipShape.Empty
            }
            is ClipShape.Polygon -> {
                if(!clip(subject,quad,parent.polygon)) return ClipShape.Empty
            }
        }
        if(subject.isEmpty) return ClipShape.Empty
        val rect = subject.asIntegerRect()
        if(rect != null) return ClipShape.Scissor(rect)
        return ClipShape.Polygon(subject)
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
}
