package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.ColorArray
import io.github.u2894638479.kotlinmcui.math.MeasureArray
import io.github.u2894638479.kotlinmcui.math.px
import org.joml.Matrix4f
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * GL-free conformance for the gradient recording path.
 *
 * These tests drive the same [PrimitiveEmit] the renderer calls and inspect the exact payload the
 * program consumes, plus the independent [GradientReference] arithmetic. The rasterised result is
 * covered separately by the real-OpenGL `testGradientGpu` task; nothing here stands in for it.
 */
class GradientContractTest {
    private val identity = Matrix4f()

    private val white = Color(255,255,255,255)
    private val red = Color(255,0,0,255)
    private val black = Color(0,0,0,255)
    private val transparentBlue = Color(0,0,255,0)

    @Test
    fun `affine primitives retain the pose z coordinate`() {
        val pose = Matrix4f().translation(0f,0f,7f).m02(0.25f).m12(0.5f)
        val xs = floatArrayOf(2f,6f,2f,6f)
        val ys = floatArrayOf(4f,4f,8f,8f)
        val ws = floatArrayOf(1f,1f,1f,1f)
        val mesh = GradientMesh()
        PrimitiveEmit.quad(mesh,pose,xs,ys,ws,white,white,white,white)
        assertEquals(9.5f,mesh.value(0,GradientMesh.POSITION + 2))
        mesh.clear()
        PrimitiveEmit.texturedQuad(mesh,pose,xs,ys,ws,0f,1f,0f,1f,white,white,white,white)
        assertEquals(9.5f,mesh.value(0,GradientMesh.POSITION + 2))
        for(textured in listOf(false,true)) {
            mesh.clear()
            val values = if(textured) doubleArrayOf(2.0,4.0,0.0,0.0,6.0,4.0,1.0,0.0,2.0,8.0,0.0,1.0)
                else doubleArrayOf(2.0,4.0,6.0,4.0,2.0,8.0)
            PrimitiveEmit.triangles(mesh,pose,MeasureArray(values.size){values[it].px},ColorArray(3){white},textured,1f,1f,null)
            assertEquals(9.5f,mesh.value(0,GradientMesh.POSITION + 2))
        }
    }

    @Test
    fun `opaque non-affine quad centre is the bilinear value not the corner red`() {
        val centre = GradientReference.bilinear(
            GradientReference.rgba(255,255,255,255),
            GradientReference.rgba(255,0,0,255),
            GradientReference.rgba(0,0,0,255),
            GradientReference.rgba(0,0,0,255),
            0.5f,0.5f
        )
        assertEquals(128,GradientReference.toByte(centre[0]))
        assertEquals(64,GradientReference.toByte(centre[1]))
        assertEquals(64,GradientReference.toByte(centre[2]))
        assertEquals(255,GradientReference.toByte(centre[3]))
        // Two affine colour triangles (red on one, black on the other) would give 128,0,0.
        assertTrue(GradientReference.toByte(centre[1]) > 32)
    }

    @Test
    fun `quad payload freezes corners local coordinates and weights`() {
        val xs = floatArrayOf(10f,90f,10f,90f)
        val ys = floatArrayOf(10f,10f,90f,90f)
        val ws = floatArrayOf(1.02f,1.18f,1.02f,1.18f)
        val mesh = GradientMesh()
        PrimitiveEmit.quad(mesh,identity,xs,ys,ws,white,red,black,transparentBlue)
        assertEquals(6,mesh.vertexCount)

        // Rewriting the caller's arrays must not reach the recorded payload.
        xs[0] = -1f
        ys[1] = -1f
        ws[2] = 0f
        assertEquals(10f,mesh.value(0,GradientMesh.POSITION))
        assertEquals(10f,mesh.value(0,GradientMesh.POSITION + 1))
        assertEquals(1.02f,mesh.value(0,GradientMesh.GRADIENT + 2))

        // Every vertex of the quad carries the same four corner colours and its own local uv.
        val expectedUv = floatArrayOf(0f,0f, 1f,0f, 0f,1f, 1f,0f, 1f,1f, 0f,1f)
        val actualUv = FloatArray(12)
        for(vertex in 0 until 6) {
            actualUv[vertex * 2] = mesh.value(vertex,GradientMesh.GRADIENT)
            actualUv[vertex * 2 + 1] = mesh.value(vertex,GradientMesh.GRADIENT + 1)
            assertEquals(1f,mesh.value(vertex,GradientMesh.CORNER0 + 3))
            assertEquals(0f,mesh.value(vertex,GradientMesh.CORNER3 + 3))
            assertEquals(GradientMode.QUAD.toFloat(),mesh.value(vertex,GradientMesh.MODE))
        }
        assertContentEquals(expectedUv,actualUv)
    }

    @Test
    fun `texture coordinates do not move the gradient coordinate`() {
        val xs = floatArrayOf(0f,64f,0f,64f)
        val ys = floatArrayOf(0f,0f,64f,64f)
        val mesh = GradientMesh()
        PrimitiveEmit.texturedQuad(
            mesh,identity,xs,ys,floatArrayOf(1f,1f,1f,1f),
            0f,2f,0f,2f,white,white,white,white
        )
        assertEquals(0f,mesh.value(0,GradientMesh.TEX_COORD))
        assertEquals(0f,mesh.value(0,GradientMesh.TEX_COORD + 1))
        assertEquals(2f,mesh.value(1,GradientMesh.TEX_COORD))
        assertEquals(2f,mesh.value(2,GradientMesh.TEX_COORD + 1))
        assertEquals(0f,mesh.value(0,GradientMesh.GRADIENT))
        assertEquals(1f,mesh.value(1,GradientMesh.GRADIENT))
        assertEquals(GradientMode.QUAD_TEXTURED,mesh.value(0,GradientMesh.MODE).toInt())
    }

    @Test
    fun `triangles carry one straight vertex colour and interpolate after premultiplying`() {
        val vertices = MeasureArray(6)
        vertices[0] = 0.px; vertices[1] = 0.px
        vertices[2] = 64.px; vertices[3] = 0.px
        vertices[4] = 0.px; vertices[5] = 64.px
        val colors = ColorArray(3)
        colors[0] = red
        colors[1] = transparentBlue
        colors[2] = Color(0,0,0,128)
        val mesh = GradientMesh()
        assertTrue(PrimitiveEmit.triangles(mesh,identity,vertices,colors,false,0f,0f,null))

        // The recorded colour is straight; premultiplication is the shader's per-vertex step.
        assertEquals(red.rgbaInt,mesh.rgba(0,GradientMesh.CORNER0))
        assertEquals(transparentBlue.rgbaInt,mesh.rgba(1,GradientMesh.CORNER0))
        assertEquals(GradientMode.TRIANGLE,mesh.value(0,GradientMesh.MODE).toInt())

        // At the centroid the three premultiplied vertex colours average.
        val p0 = GradientReference.premultiply(GradientReference.rgba(255,0,0,255))
        val p1 = GradientReference.premultiply(GradientReference.rgba(0,0,255,0))
        val p2 = GradientReference.premultiply(GradientReference.rgba(0,0,0,128))
        val expected = FloatArray(4) { (p0[it] + p1[it] + p2[it]) / 3f }
        assertEquals(85,GradientReference.toByte(expected[0]))
        assertEquals(0,GradientReference.toByte(expected[1]))
        assertEquals(128,GradientReference.toByte(expected[3]))
    }

    @Test
    fun `positive-w projection keeps the local field and its weight`() {
        // px = x / (1 + 0.002 x), py = y / (1 + 0.002 x)
        val projection = ProjectiveTransform(1f,0f,0f, 0f,1f,0f, 0.002f,0f,1f)
        val point = FloatArray(3)
        assertTrue(projection.project(50f,50f,point))
        assertClose(50f / 1.1f,point[0])
        assertClose(50f / 1.1f,point[1])
        assertClose(1.1f,point[2])

        // Inverting the homography at that image recovers the original local coordinate.
        val recoveredX = point[0] / (1f - 0.002f * point[0])
        val recoveredY = point[1] * (1f + 0.002f * recoveredX)
        assertClose(50f,recoveredX)
        assertClose(50f,recoveredY)

        assertTrue(projection.project(0f,0f,point))
        assertClose(1f,point[2])
    }

    @Test
    fun `nested projective then affine composes as projective times affine`() {
        val outer = ProjectiveTransform(1f,0f,0f, 0f,1f,0f, 0.002f,0f,1f)
        val inner = ProjectiveTransform(0.8f,0f,6f, 0f,0.8f,4f, 0f,0f,1f)
        val stack = ProjectiveStack()
        assertFalse(stack.enter(outer),"the outer projective belongs in the stack")
        assertFalse(stack.enter(inner),"an inner affine must not become a pose while projective is active")
        val pose = Matrix4f()
        val xs = FloatArray(4)
        val ys = FloatArray(4)
        val ws = FloatArray(4)
        assertTrue(PrimitiveGeometry.projectQuad(50f,50f,50f,50f,pose,stack.current,xs,ys,ws))

        val innerPoint = FloatArray(3)
        val expected = FloatArray(3)
        assertTrue(inner.project(50f,50f,innerPoint))
        assertTrue(outer.project(innerPoint[0],innerPoint[1],expected))
        assertClose(expected[0],xs[0])
        assertClose(expected[1],ys[0])
        assertClose(expected[2],ws[0])

        stack.exit()
        stack.exit()
        assertTrue(stack.current == null,"both entries must be popped")
    }

    @Test
    fun `nested affine then projective keeps the projective independent of the pose`() {
        val affine = ProjectiveTransform(0.8f,0f,6f, 0f,0.8f,4f, 0f,0f,1f)
        val projective = ProjectiveTransform(1f,0f,0f, 0f,1f,0f, 0.002f,0f,1f)
        val stack = ProjectiveStack()
        assertTrue(stack.enter(affine),"an outer affine belongs in the pose")
        val pose = affine.toPoseMatrix()
        assertFalse(stack.enter(projective),"the inner projective belongs in the stack")
        val xs = FloatArray(4)
        val ys = FloatArray(4)
        val ws = FloatArray(4)
        assertTrue(PrimitiveGeometry.projectQuad(50f,50f,50f,50f,pose,stack.current,xs,ys,ws))

        val point = FloatArray(3)
        assertTrue(projective.project(50f,50f,point))
        val expected = floatArrayOf(
            pose.m00() * point[0] + pose.m10() * point[1] + pose.m30(),
            pose.m01() * point[0] + pose.m11() * point[1] + pose.m31(),
        )
        assertClose(expected[0],xs[0])
        assertClose(expected[1],ys[0])
        assertClose(point[2],ws[0])

        stack.exit()
        stack.exit()
        assertTrue(stack.current == null,"both entries must be popped")
    }

    /**
     * A failed projective preflight writes nothing, and production then emits the unprojected
     * whole list. This is the pre-existing eye-plane fallback, not a new partial-output rule.
     */
    @Test
    fun `a failed projective preflight emits no partial list and keeps the whole fallback`() {
        val vertices = MeasureArray(6)
        vertices[0] = 0.px; vertices[1] = 0.px
        vertices[2] = 10.px; vertices[3] = 0.px
        vertices[4] = 0.px; vertices[5] = 10.px
        val colors = ColorArray(3) { red }
        val crossing = ProjectiveTransform(1f,0f,0f, 0f,1f,0f, 1f,0f,0f)
        val mesh = GradientMesh()
        assertFalse(PrimitiveEmit.triangles(mesh,identity,vertices,colors,false,0f,0f,crossing))
        assertEquals(0,mesh.vertexCount,"the failed preflight must not write a partial list")

        // Production's fallback is the whole list with no projection, never the good prefix.
        val fallback = GradientMesh()
        assertTrue(PrimitiveEmit.triangles(fallback,identity,vertices,colors,false,0f,0f,null))
        assertEquals(3,fallback.vertexCount,"the whole list is the existing eye-plane fallback")
        assertEquals(1f,fallback.value(0,GradientMesh.GRADIENT + 2))

        val safe = ProjectiveTransform(1f,0f,0f, 0f,1f,0f, 0.001f,0f,1f)
        assertTrue(PrimitiveEmit.triangles(mesh,identity,vertices,colors,false,0f,0f,safe))
        assertEquals(3,mesh.vertexCount)
        assertTrue(mesh.value(0,GradientMesh.GRADIENT + 2) > 0f)
    }

    @Test
    fun `mesh layout is the interleaved format the program binds`() {
        val mesh = GradientMesh()
        mesh.vertex(1f,2f,3f, 0.25f,0.75f,1.5f, white,red,black,transparentBlue, 4f,5f, GradientMode.TRIANGLE_TEXTURED)
        val base = 0
        assertEquals(GradientMesh.FLOATS_PER_VERTEX,25)
        assertEquals(1f,mesh.value(0,GradientMesh.POSITION))
        assertEquals(2f,mesh.value(0,GradientMesh.POSITION + 1))
        assertEquals(3f,mesh.value(0,GradientMesh.POSITION + 2))
        assertEquals(0.25f,mesh.value(0,GradientMesh.GRADIENT))
        assertEquals(0.75f,mesh.value(0,GradientMesh.GRADIENT + 1))
        assertEquals(1.5f,mesh.value(0,GradientMesh.GRADIENT + 2))
        assertEquals(1f,mesh.value(0,GradientMesh.CORNER0))
        assertEquals(1f,mesh.value(0,GradientMesh.CORNER0 + 1))
        assertEquals(1f,mesh.value(0,GradientMesh.CORNER0 + 2))
        assertEquals(1f,mesh.value(0,GradientMesh.CORNER0 + 3))
        assertEquals(1f,mesh.value(0,GradientMesh.CORNER1))
        assertEquals(0f,mesh.value(0,GradientMesh.CORNER1 + 1))
        assertEquals(0f,mesh.value(0,GradientMesh.CORNER3 + 3))
        assertEquals(4f,mesh.value(0,GradientMesh.TEX_COORD))
        assertEquals(GradientMode.TRIANGLE_TEXTURED.toFloat(),mesh.value(0,GradientMesh.MODE))
    }

    /** Reads one float of one packed vertex. */
    private fun GradientMesh.value(vertex: Int, offset: Int): Float =
        data[vertex * GradientMesh.FLOATS_PER_VERTEX + offset]

    /** Reads a packed straight colour back out of the four normalised floats. */
    private fun GradientMesh.rgba(vertex: Int, offset: Int): Int {
        val at = vertex * GradientMesh.FLOATS_PER_VERTEX + offset
        val r = (data[at] * 255f + 0.5f).toInt()
        val g = (data[at + 1] * 255f + 0.5f).toInt()
        val b = (data[at + 2] * 255f + 0.5f).toInt()
        val a = (data[at + 3] * 255f + 0.5f).toInt()
        return Color(r,g,b,a).rgbaInt
    }

    private fun assertClose(expected: Float, actual: Float) {
        assertTrue(abs(expected - actual) <= 0.001f, "expected $expected but was $actual")
    }
}
