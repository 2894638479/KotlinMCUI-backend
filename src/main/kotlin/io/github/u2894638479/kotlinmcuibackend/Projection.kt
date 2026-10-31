package io.github.u2894638479.kotlinmcuibackend

import org.joml.Matrix4f

/**
 * The homogeneous part of a core `Transform`, enough to project a point and to nest transforms.
 *
 * The platform's GUI vertex path applies a pose matrix affinely and never divides by `w`, so a
 * projective transform has to be applied before recording. The renderer projects the primitive's
 * corners itself and keeps the corner's original `w` with the recorded vertex: the gradient
 * program multiplies the clip position by that `w` and lets the rasterizer divide it back out, so
 * the gradient coordinate, texture coordinate and colours are interpolated at the original
 * surface point while the positions are unchanged.
 */
internal class ProjectiveTransform(
    internal val m00: Float, internal val m01: Float, internal val m02: Float,
    internal val m10: Float, internal val m11: Float, internal val m12: Float,
    internal val m20: Float, internal val m21: Float, internal val m22: Float,
) {
    val isAffine get() = m20 == 0f && m21 == 0f && m22 == 1f

    /**
     * The projected point, into [out] as `x, y, w`, and `false` when there is no position in
     * front of the camera.
     *
     * A corner at or behind the eye (`w <= 0`) has no finite image, so a primitive that lands
     * there cannot be recorded with screen-space vertices; the caller keeps its existing safe
     * whole-primitive fallback instead of emitting part of it.
     */
    fun project(x: Float, y: Float, out: FloatArray): Boolean {
        val w = m20 * x + m21 * y + m22
        if(w <= 0f || !w.isFinite()) return false
        val px = (m00 * x + m01 * y + m02) / w
        val py = (m10 * x + m11 * y + m12) / w
        if(!px.isFinite() || !py.isFinite()) return false
        out[0] = px
        out[1] = py
        out[2] = w
        return true
    }

    /**
     * The affine pose matrix the platform path expects, with the homogeneous row dropped.
     *
     * JOML's parameters use row/column names while the platform's `Matrix4f` constructor takes
     * them column by column; the order below is the one the renderer already used for the pose.
     */
    fun toPoseMatrix(out: Matrix4f = Matrix4f()): Matrix4f = out.set(
        m00,m10,0f,m20,
        m01,m11,0f,m21,
        0f,0f,1f,0f,
        m02,m12,0f,m22,
    )

    /** The matrix that applies [other] first and then this one. */
    fun concat(other: ProjectiveTransform) = ProjectiveTransform(
        m00 * other.m00 + m01 * other.m10 + m02 * other.m20,
        m00 * other.m01 + m01 * other.m11 + m02 * other.m21,
        m00 * other.m02 + m01 * other.m12 + m02 * other.m22,
        m10 * other.m00 + m11 * other.m10 + m12 * other.m20,
        m10 * other.m01 + m11 * other.m11 + m12 * other.m21,
        m10 * other.m02 + m11 * other.m12 + m12 * other.m22,
        m20 * other.m00 + m21 * other.m10 + m22 * other.m20,
        m20 * other.m01 + m21 * other.m11 + m22 * other.m21,
        m20 * other.m02 + m21 * other.m12 + m22 * other.m22,
    )
}

/**
 * The transform stack the renderer uses for nested `withTransform` blocks.
 *
 * While a projective transform is active every nested transform - affine or projective - is
 * composed into it, because the platform pose is applied *after* the projection and pushing an
 * inner transform there would evaluate it as `pose * projection` instead of
 * `projection * inner`. Outside a projective block an affine transform still goes to the pose,
 * which is the platform's cheaper path.
 *
 * [enter] returns whether the caller must push the transform into the pose; [exit] restores the
 * previous [current]. The stack itself never touches the platform.
 */
internal class ProjectiveStack {
    private var depth = 0
    private var frames = arrayOfNulls<ProjectiveTransform>(8)

    var current: ProjectiveTransform? = null
        private set

    fun enter(next: ProjectiveTransform): Boolean {
        if(depth == frames.size) frames = frames.copyOf(depth * 2)
        frames[depth++] = current
        val outer = current
        if(outer == null) {
            if(next.isAffine) return true
            current = next
            return false
        }
        current = outer.concat(next)
        return false
    }

    fun exit() {
        check(depth > 0) { "the projective transform stack is empty" }
        current = frames[--depth]
        frames[depth] = null
    }
}

/**
 * The GL-free corner projection the primitive paths share.
 *
 * A projective transform is applied first (the platform pose cannot divide by `w`), then the
 * affine pose; the original `w` is returned per corner so the recorded vertex can carry it into
 * the rasterizer. A corner with no positive finite image returns `false` before any corner is
 * treated as drawable, which lets the caller keep its existing whole-primitive fallback.
 */
internal object PrimitiveGeometry {
    fun projectQuad(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        pose: Matrix4f,
        perspective: ProjectiveTransform?,
        xs: FloatArray,
        ys: FloatArray,
        ws: FloatArray,
    ): Boolean {
        for(i in 0 until 4) {
            val x = if(i == 0 || i == 2) left else right
            val y = if(i < 2) top else bottom
            var px = x
            var py = y
            var w = 1f
            if(perspective != null) {
                if(!perspective.project(x,y,POINT)) return false
                px = POINT[0]
                py = POINT[1]
                w = POINT[2]
            }
            xs[i] = pose.m00() * px + pose.m10() * py + pose.m30()
            ys[i] = pose.m01() * px + pose.m11() * py + pose.m31()
            ws[i] = w
        }
        return true
    }

    /** One reusable projected point; recording is single-threaded. */
    private val POINT = FloatArray(3)
}
