package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.ColorArray
import io.github.u2894638479.kotlinmcui.math.MeasureArray
import org.joml.Matrix4f

/**
 * Emits the contracted triangle splits into a [GradientVertexSink].
 *
 * These functions are free of OpenGL and of the render parameter, so the JVM tests drive the same
 * emission the renderer does. They assume validated input and never read past a vertex.
 */
internal object PrimitiveEmit {
    /**
     * The two triangles `(lt, rt, lb)` and `(rt, rb, lb)`.
     *
     * [gradientW] carries the original homogeneous weight of each corner: 1 for an affine pose, or
     * the projection's `w` when the corner was divided by it already. The rasterizer divides the
     * interpolated gradient coordinate by that same weight, which is exactly what makes a
     * perspective image of the local field sample the original coordinate.
     */
    fun quad(
        sink: GradientVertexSink,
        matrix: Matrix4f,
        xs: FloatArray,
        ys: FloatArray,
        gradientW: FloatArray,
        lt: Color,
        rt: Color,
        lb: Color,
        rb: Color,
    ) {
        vertex(sink,matrix,xs[0],ys[0],gradientW[0],0f,0f,lt,rt,lb,rb,0f,0f,GradientMode.QUAD)
        vertex(sink,matrix,xs[1],ys[1],gradientW[1],1f,0f,lt,rt,lb,rb,0f,0f,GradientMode.QUAD)
        vertex(sink,matrix,xs[2],ys[2],gradientW[2],0f,1f,lt,rt,lb,rb,0f,0f,GradientMode.QUAD)
        vertex(sink,matrix,xs[1],ys[1],gradientW[1],1f,0f,lt,rt,lb,rb,0f,0f,GradientMode.QUAD)
        vertex(sink,matrix,xs[3],ys[3],gradientW[3],1f,1f,lt,rt,lb,rb,0f,0f,GradientMode.QUAD)
        vertex(sink,matrix,xs[2],ys[2],gradientW[2],0f,1f,lt,rt,lb,rb,0f,0f,GradientMode.QUAD)
    }

    /** The same split with one texture coordinate per corner; the gradient coordinate stays local. */
    fun texturedQuad(
        sink: GradientVertexSink,
        matrix: Matrix4f,
        xs: FloatArray,
        ys: FloatArray,
        gradientW: FloatArray,
        u0: Float,
        u1: Float,
        v0: Float,
        v1: Float,
        lt: Color,
        rt: Color,
        lb: Color,
        rb: Color,
    ) {
        vertex(sink,matrix,xs[0],ys[0],gradientW[0],0f,0f,lt,rt,lb,rb,u0,v0,GradientMode.QUAD_TEXTURED)
        vertex(sink,matrix,xs[1],ys[1],gradientW[1],1f,0f,lt,rt,lb,rb,u1,v0,GradientMode.QUAD_TEXTURED)
        vertex(sink,matrix,xs[2],ys[2],gradientW[2],0f,1f,lt,rt,lb,rb,u0,v1,GradientMode.QUAD_TEXTURED)
        vertex(sink,matrix,xs[1],ys[1],gradientW[1],1f,0f,lt,rt,lb,rb,u1,v0,GradientMode.QUAD_TEXTURED)
        vertex(sink,matrix,xs[3],ys[3],gradientW[3],1f,1f,lt,rt,lb,rb,u1,v1,GradientMode.QUAD_TEXTURED)
        vertex(sink,matrix,xs[2],ys[2],gradientW[2],0f,1f,lt,rt,lb,rb,u0,v1,GradientMode.QUAD_TEXTURED)
    }

    private fun vertex(
        sink: GradientVertexSink,
        matrix: Matrix4f,
        x: Float,
        y: Float,
        w: Float,
        gu: Float,
        gv: Float,
        c0: Color,
        c1: Color,
        c2: Color,
        c3: Color,
        u: Float,
        v: Float,
        mode: Int,
    ) {
        sink.vertex(
            matrix.m00() * x + matrix.m10() * y + matrix.m30(),
            matrix.m01() * x + matrix.m11() * y + matrix.m31(),
            matrix.m02() * x + matrix.m12() * y + matrix.m32(),
            gu,gv,w,c0,c1,c2,c3,u,v,mode
        )
    }

    /**
     * Emits a whole triangle list, returning `false` when a vertex has no positive-w image.
     *
     * The validity pass runs before the first write, so an invalid projective vertex leaves the
     * sink untouched instead of recording a partial list.
     */
    fun triangles(
        sink: GradientVertexSink,
        matrix: Matrix4f,
        vertices: MeasureArray,
        colors: ColorArray,
        textured: Boolean,
        imageWidth: Float,
        imageHeight: Float,
        projection: ProjectiveTransform?,
    ): Boolean {
        val stride = if(textured) PrimitiveInput.XYUV_STRIDE else PrimitiveInput.XY_STRIDE
        val mode = if(textured) GradientMode.TRIANGLE_TEXTURED else GradientMode.TRIANGLE
        val point = PROJECTED
        if(projection != null) {
            var index = 0
            while(index < vertices.size) {
                if(!projection.project(vertices[index].raw.toFloat(),vertices[index + 1].raw.toFloat(),point)) return false
                index += stride
            }
        }
        var index = 0
        var color = 0
        while(index < vertices.size) {
            var x = vertices[index].raw.toFloat()
            var y = vertices[index + 1].raw.toFloat()
            var w = 1f
            if(projection != null) {
                projection.project(x,y,point)
                x = point[0]
                y = point[1]
                w = point[2]
            }
            val c = colors[color]
            sink.vertex(
                matrix.m00() * x + matrix.m10() * y + matrix.m30(),
                matrix.m01() * x + matrix.m11() * y + matrix.m31(),
                matrix.m02() * x + matrix.m12() * y + matrix.m32(),
                0f,0f,w,c,c,c,c,
                if(textured) vertices[index + 2].raw.toFloat() / imageWidth else 0f,
                if(textured) vertices[index + 3].raw.toFloat() / imageHeight else 0f,
                mode
            )
            index += stride
            color++
        }
        return true
    }

    /** One reusable projected point; emission is single-threaded and calls never nest. */
    private val PROJECTED = FloatArray(3)
}
