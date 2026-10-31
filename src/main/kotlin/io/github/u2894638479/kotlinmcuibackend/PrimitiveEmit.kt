package io.github.u2894638479.kotlinmcuibackend

import com.mojang.blaze3d.vertex.VertexConsumer
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.ColorArray
import io.github.u2894638479.kotlinmcui.math.MeasureArray
import org.joml.Matrix4f

/**
 * The vertex writing shared by the renderer and its JVM conformance tests.
 *
 * The functions accept an already validated input; they do not read past the arrays, convert to
 * objects or allocate. Keeping them free of the render parameter is what lets the tests drive the
 * real recording loop without a GL context.
 */
internal object PrimitiveEmit {
    /** Per-vertex tint, packed the way the platform's `color(r,g,b,a)` expects it. */
    fun VertexConsumer.color(color: Color) = color(color.rInt,color.gInt,color.bInt,color.aInt)

    /**
     * Records a whole triangle list at the stride fixed by the caller.
     *
     * Untextured vertices use `(x, y)`; textured vertices use `(x, y, u, v)`, with `u`/`v` divided
     * by the nominal image size that was snapshotted before this call. The two formats are decided
     * by the overload, never by resource availability.
     */
    fun triangles(
        vc: VertexConsumer,
        matrix: Matrix4f,
        vertices: MeasureArray,
        colors: ColorArray,
        textured: Boolean,
        imageWidth: Float,
        imageHeight: Float,
    ) {
        val stride = if(textured) PrimitiveInput.XYUV_STRIDE else PrimitiveInput.XY_STRIDE
        var index = 0
        var color = 0
        while(index < vertices.size) {
            vc.vertex(matrix,vertices[index].raw.toFloat(),vertices[index + 1].raw.toFloat(),0f)
            if(textured) {
                vc.uv(
                    vertices[index + 2].raw.toFloat() / imageWidth,
                    vertices[index + 3].raw.toFloat() / imageHeight
                )
            }
            vc.color(colors[color]).endVertex()
            index += stride
            color++
        }
    }

    /** The two triangles the quad contract fixes, corners in `(lt, rt, lb, rb)` order. */
    fun quad(
        vc: VertexConsumer,
        matrix: Matrix4f,
        xs: FloatArray,
        ys: FloatArray,
        lt: Color,
        rt: Color,
        lb: Color,
        rb: Color,
    ) {
        vc.vertex(matrix,xs[0],ys[0],0f).color(lt).endVertex()
        vc.vertex(matrix,xs[1],ys[1],0f).color(rt).endVertex()
        vc.vertex(matrix,xs[2],ys[2],0f).color(lb).endVertex()
        vc.vertex(matrix,xs[1],ys[1],0f).color(rt).endVertex()
        vc.vertex(matrix,xs[3],ys[3],0f).color(rb).endVertex()
        vc.vertex(matrix,xs[2],ys[2],0f).color(lb).endVertex()
    }

    /** The same split, carrying one uv per corner. */
    fun texturedQuad(
        vc: VertexConsumer,
        matrix: Matrix4f,
        xs: FloatArray,
        ys: FloatArray,
        u0: Float,
        u1: Float,
        v0: Float,
        v1: Float,
        lt: Color,
        rt: Color,
        lb: Color,
        rb: Color,
    ) {
        vc.vertex(matrix,xs[0],ys[0],0f).uv(u0,v0).color(lt).endVertex()
        vc.vertex(matrix,xs[1],ys[1],0f).uv(u1,v0).color(rt).endVertex()
        vc.vertex(matrix,xs[2],ys[2],0f).uv(u0,v1).color(lb).endVertex()
        vc.vertex(matrix,xs[1],ys[1],0f).uv(u1,v0).color(rt).endVertex()
        vc.vertex(matrix,xs[3],ys[3],0f).uv(u1,v1).color(rb).endVertex()
        vc.vertex(matrix,xs[2],ys[2],0f).uv(u0,v1).color(lb).endVertex()
    }
}
