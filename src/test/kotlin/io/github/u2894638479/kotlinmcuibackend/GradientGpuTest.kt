package io.github.u2894638479.kotlinmcuibackend

import com.mojang.blaze3d.platform.GlStateManager
import com.mojang.blaze3d.systems.RenderSystem
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.ColorArray
import io.github.u2894638479.kotlinmcui.math.MeasureArray
import io.github.u2894638479.kotlinmcui.math.px
import org.joml.Matrix4f
import org.joml.Vector3f
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Tag
import org.lwjgl.BufferUtils
import org.lwjgl.glfw.GLFW
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL14
import org.lwjgl.opengl.GL15
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL30
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pixel conformance against a real OpenGL context.
 *
 * This is the part the JVM tests cannot prove: it creates a hidden GLFW window, compiles the
 * production [GradientPipeline] shader source, builds vertices through the same [PrimitiveEmit]
 * and [GradientMesh] the renderer uses, draws into an RGBA framebuffer, reads the pixels back and
 * compares them with [GradientReference], an independent statement of the contract. It never
 * launches Minecraft or a visible window.
 *
 * The task is `testGradientGpu`; `test` excludes the `gpu` tag. A failed or missing context is a
 * test failure with the driver error, never a skip.
 */
@Tag("gpu")
class GradientGpuTest {
    @Test
    fun `opaque non affine quad centre and edges`() {
        val gpu = harness()
        val rect = floatArrayOf(8f,8f,73f,73f)
        val corners = arrayOf(rgba(255,255,255,255),rgba(255,0,0,255),rgba(0,0,0,255),rgba(0,0,0,255))
        val pixels = gpu.render(transparent) {
            val mesh = quadMesh(gpu,rect,corners)
            gpu.draw(mesh)
        }
        val samples = arrayOf(40 to 40, 9 to 9, 71 to 71, 9 to 71, 71 to 9, 40 to 10, 10 to 40)
        for((x,y) in samples) assertQuadPixel(gpu,pixels,rect,corners,x,y,"opaque quad")
        val centre = gpu.pixel(pixels,40,40)
        assertBytes(centre,intArrayOf(128,64,64,255),"opaque centre",2)
        // The old two-affine-colour interpretation would leave green and blue at zero here.
        assertTrue(centre[1] > 32 && centre[2] > 32,"centre must carry both green and blue: ${centre.toList()}")

        // Transposing the corner colours must transpose the field.
        val transposed = arrayOf(rgba(255,255,255,255),rgba(0,0,0,255),rgba(255,0,0,255),rgba(0,0,0,255))
        val flipped = gpu.render(transparent) {
            gpu.draw(quadMesh(gpu,rect,transposed))
        }
        for((x,y) in arrayOf(20 to 50, 50 to 20, 40 to 40)) {
            val u = (x + 0.5f - rect[0]) / (rect[2] - rect[0])
            val v = (y + 0.5f - rect[1]) / (rect[3] - rect[1])
            val reference = GradientReference.bilinear(
                transposed[0],transposed[1],transposed[2],transposed[3],u,v
            )
            assertPixel(gpu.pixel(flipped,x,y),reference,"transposed quad at $x,$y")
        }
    }

    @Test
    fun `alpha zero corners hide their rgb`() {
        val gpu = harness()
        val rect = floatArrayOf(8f,8f,73f,73f)
        val corners = arrayOf(rgba(255,0,0,255),rgba(255,0,0,255),rgba(0,0,255,0),rgba(0,0,255,0))
        val onBlack = gpu.render(transparent) {
            gpu.draw(quadMesh(gpu,rect,corners))
        }
        // On a transparent target the buffer holds premultiplied values: blue at the bottom must
        // not appear even though its straight RGB is saturated.
        val bottom = gpu.pixel(onBlack,40,68)
        val bottomUv = local(rect,40,68)
        val expected = GradientReference.bilinear(corners[0],corners[1],corners[2],corners[3],bottomUv[0],bottomUv[1])
        assertPixel(bottom,expected,"hidden rgb",2)
        assertTrue(bottom[2] <= 4,"premultiplied blue leaked at the transparent corner: ${bottom.toList()}")

        val onWhite = gpu.render(clear(255,255,255,255)) {
            gpu.draw(quadMesh(gpu,rect,corners))
        }
        val composited = GradientReference.over(expected,rgba(255,255,255,255))
        assertPixel(gpu.pixel(onWhite,40,68),composited,"hidden rgb over white",2)
        assertEquals(255,gpu.pixel(onWhite,40,68)[3],"an opaque backdrop must stay alpha 1")
    }

    @Test
    fun `nonblack partial alpha backdrop is premultiplied before compositing`() {
        val gpu = harness()
        val backdrop = clear(200,100,50,128)
        val stored = gpu.render(backdrop) {}
        assertBytes(gpu.pixel(stored,10,10),intArrayOf(100,50,25,128),"premultiplied clear",1)

        val rect = floatArrayOf(8f,8f,73f,73f)
        val source = rgba(255,0,0,64)
        val pixels = gpu.render(backdrop) {
            gpu.draw(quadMesh(gpu,rect,arrayOf(source,source,source,source)))
        }
        val expected = GradientReference.over(
            GradientReference.premultiply(source),
            GradientReference.premultiply(rgba(200,100,50,128))
        )
        assertPixel(gpu.pixel(pixels,40,40),expected,"partial backdrop composite",2)
        // A fully transparent source must leave the premultiplied backdrop exactly as stored.
        val transparentSource = rgba(0,0,0,0)
        val untouched = gpu.render(backdrop) {
            gpu.draw(quadMesh(gpu,rect,arrayOf(transparentSource,transparentSource,transparentSource,transparentSource)))
        }
        assertBytes(gpu.pixel(untouched,40,40),intArrayOf(100,50,25,128),"transparent source",1)
    }

    @Test
    fun `overlapping triangle lists composite in declared order`() {
        val gpu = harness()
        val blue = rgba(0,0,255,255)
        val red = rgba(255,0,0,128)
        val vertices = MeasureArray(12)
        vertices[0] = 20.px; vertices[1] = 20.px
        vertices[2] = 90.px; vertices[3] = 20.px
        vertices[4] = 20.px; vertices[5] = 90.px
        vertices[6] = 40.px; vertices[7] = 40.px
        vertices[8] = 110.px; vertices[9] = 40.px
        vertices[10] = 40.px; vertices[11] = 110.px
        val colors = ColorArray(6)
        for(i in 0 until 3) colors[i] = Color(0,0,255,255)
        for(i in 3 until 6) colors[i] = Color(255,0,0,128)
        val mesh = GradientMesh()
        assertTrue(PrimitiveEmit.triangles(mesh,gpu.identity,vertices,colors,false,0f,0f,null))
        val pixels = gpu.render(transparent) { gpu.draw(mesh) }

        val composite = GradientReference.over(
            GradientReference.premultiply(red),
            GradientReference.premultiply(blue)
        )
        assertPixel(gpu.pixel(pixels,50,50),composite,"triangle overlap",2)
        assertPixel(gpu.pixel(pixels,30,30),GradientReference.premultiply(blue),"blue only",2)
        assertPixel(gpu.pixel(pixels,95,45),GradientReference.premultiply(red),"red only",2)
    }

    @Test
    fun `mixed quads and triangles share one draw and keep their own fields`() {
        val gpu = harness()
        val mesh = GradientMesh()
        val rect = floatArrayOf(8f,8f,73f,73f)
        PrimitiveEmit.quad(mesh,gpu.identity,cornerXs(rect),cornerYs(rect),ones,
            color(rgba(255,255,255,255)),color(rgba(255,0,0,255)),
            color(rgba(0,0,0,255)),color(rgba(0,0,255,0)))
        val vertices = MeasureArray(6)
        vertices[0] = 8.px; vertices[1] = 8.px
        vertices[2] = 72.px; vertices[3] = 8.px
        vertices[4] = 8.px; vertices[5] = 72.px
        val colors = ColorArray(3)
        colors[0] = Color(0,255,0,255)
        colors[1] = Color(255,255,0,255)
        colors[2] = Color(0,255,255,255)
        assertTrue(PrimitiveEmit.triangles(mesh,gpu.identity,vertices,colors,false,0f,0f,null))
        assertEquals(9,mesh.vertexCount,"one mesh must carry both shapes")
        val pixels = gpu.render(transparent) { gpu.draw(mesh) }

        // The quad's field is bilinear even though a triangle list follows it in the same mesh.
        val quadUv = local(rect,40,40)
        val quadExpected = GradientReference.bilinear(
            rgba(255,255,255,255),rgba(255,0,0,255),rgba(0,0,0,255),rgba(0,0,255,0),
            quadUv[0],quadUv[1]
        )
        assertPixel(gpu.pixel(pixels,40,40),quadExpected,"mixed quad",2)

        // The triangle list is barycentric with its own three colours.
        val weights = barycentric(floatArrayOf(8f,8f,72f,8f,8f,72f),25.5f,25.5f)
        val expected = FloatArray(4) { channel ->
            GradientReference.premultiply(rgba(0,255,0,255))[channel] * weights[0] +
                GradientReference.premultiply(rgba(255,255,0,255))[channel] * weights[1] +
                GradientReference.premultiply(rgba(0,255,255,255))[channel] * weights[2]
        }
        assertPixel(gpu.pixel(pixels,25,25),expected,"mixed triangles",2)
    }

    @Test
    fun `diagonal strip has no seam or doubled coverage`() {
        val gpu = harness()
        val rect = floatArrayOf(8f,8f,73f,73f)
        val corners = arrayOf(rgba(255,255,255,255),rgba(255,0,0,255),rgba(0,0,0,255),rgba(0,0,0,255))
        val pixels = gpu.render(transparent) {
            gpu.draw(quadMesh(gpu,rect,corners))
        }
        // x + y = 80 is exactly the shared edge in pixel centres for this rect.
        for(x in 8..72) {
            val y = 80 - x
            if(y !in 0 until gpu.height) continue
            val u = (x + 0.5f - rect[0]) / (rect[2] - rect[0])
            val v = (y + 0.5f - rect[1]) / (rect[3] - rect[1])
            val expected = GradientReference.bilinear(corners[0],corners[1],corners[2],corners[3],u,v)
            val actual = gpu.pixel(pixels,x,y)
            assertPixel(actual,expected,"diagonal $x,$y",2)
            assertEquals(255,actual[3],"a diagonal sample must be fully covered at $x,$y")
        }
    }

    @Test
    fun `half texture alpha times half tint alpha over blue and transparent`() {
        val gpu = harness()
        val texture = gpu.texture(1,arrayOf(intArrayOf(255,0,0,128)))
        try {
            val rect = floatArrayOf(8f,8f,73f,73f)
            val tint = rgba(255,0,0,128)
            fun drawOver(clear: IntArray): IntArray = gpu.render(clear) {
                gpu.draw(gpu.texturedQuad(rect,0f,1f,0f,1f,arrayOf(tint,tint,tint,tint)),texture)
            }

            val overBlue = drawOver(clear(0,0,255,255))
            val bluePixel = gpu.pixel(overBlue,40,40)
            assertBytes(bluePixel,intArrayOf(64,0,191,255),"half alpha over blue",2)
            assertEquals(255,bluePixel[3],"an opaque target must remain opaque")

            val overTransparent = drawOver(transparent)
            assertBytes(gpu.pixel(overTransparent,40,40),intArrayOf(64,0,0,64),"half alpha over transparent",2)
        } finally {
            gpu.deleteTexture(texture)
        }
    }

    @Test
    fun `nonwhite texture transparent texel and repeat uv keep the local gradient`() {
        val gpu = harness()
        val rect = floatArrayOf(8f,8f,73f,73f)
        val texels = arrayOf(
            intArrayOf(10,200,30,255), intArrayOf(0,0,0,0),
            intArrayOf(255,255,255,255), intArrayOf(40,50,60,128)
        )
        val texture = gpu.texture(2,texels)
        try {
            val tint = arrayOf(rgba(100,150,200,255),rgba(200,50,100,255),rgba(0,255,0,180),rgba(255,255,255,255))
            // uv 0..2 over a 2x2 texture repeats twice; the gradient still spans the rect once.
            val pixels = gpu.render(transparent) {
                gpu.draw(gpu.texturedQuad(rect,0f,2f,0f,2f,tint),texture)
            }
            // Sample away from texel boundaries (local 0.25, 0.75, ...): a coordinate exactly on
            // a repeat seam is implementation-defined for NEAREST filtering.
            for((x,y) in arrayOf(20 to 24, 28 to 20, 48 to 52, 56 to 44, 64 to 60, 30 to 60)) {
                val uv = local(rect,x,y)
                val gradient = GradientReference.bilinear(tint[0],tint[1],tint[2],tint[3],uv[0],uv[1])
                val texel = texel(texels,2,uv[0] * 2f,uv[1] * 2f,true)
                val expected = GradientReference.textured(gradient,texel)
                assertPixel(gpu.pixel(pixels,x,y),expected,"repeat texture at $x,$y",2)
            }
        } finally {
            gpu.deleteTexture(texture)
        }

        // A transparent texel leaves the backdrop alone even when its RGB is bright.
        val transparentTexel = gpu.texture(1,arrayOf(intArrayOf(255,0,255,0)))
        try {
            val white = rgba(255,255,255,255)
            val pixels = gpu.render(clear(0,255,0,255)) {
                gpu.draw(gpu.texturedQuad(rect,0f,1f,0f,1f,arrayOf(white,white,white,white)),transparentTexel)
            }
            assertBytes(gpu.pixel(pixels,40,40),intArrayOf(0,255,0,255),"transparent texel",2)
        } finally {
            gpu.deleteTexture(transparentTexel)
        }
    }

    @Test
    fun `triangles interpolate premultiplied barycentric colours`() {
        val gpu = harness()
        val vertices = MeasureArray(6)
        vertices[0] = 8.px; vertices[1] = 8.px
        vertices[2] = 72.px; vertices[3] = 8.px
        vertices[4] = 8.px; vertices[5] = 72.px
        val colors = ColorArray(3)
        colors[0] = Color(255,0,0,255)
        colors[1] = Color(0,0,255,0)
        colors[2] = Color(0,255,0,128)
        val mesh = GradientMesh()
        assertTrue(PrimitiveEmit.triangles(mesh,gpu.identity,vertices,colors,false,0f,0f,null))
        val pixels = gpu.render(transparent) { gpu.draw(mesh) }

        // Barycentric reference at a few interior points.
        val triangle = floatArrayOf(8f,8f,72f,8f,8f,72f)
        for((x,y) in arrayOf(20 to 20, 30 to 15, 15 to 30)) {
            val weights = barycentric(triangle,x + 0.5f,y + 0.5f)
            val expected = FloatArray(4) { channel ->
                GradientReference.premultiply(rgba(255,0,0,255))[channel] * weights[0] +
                    GradientReference.premultiply(rgba(0,0,255,0))[channel] * weights[1] +
                    GradientReference.premultiply(rgba(0,255,0,128))[channel] * weights[2]
            }
            assertPixel(gpu.pixel(pixels,x,y),expected,"triangle at $x,$y",2)
        }
    }

    @Test
    fun `textured triangle multiplies the texel once`() {
        val gpu = harness()
        val texels = arrayOf(intArrayOf(255,255,255,255))
        val texture = gpu.texture(1,texels)
        try {
            val vertices = MeasureArray(12)
            vertices[0] = 16.px; vertices[1] = 16.px; vertices[2] = 0.px; vertices[3] = 0.px
            vertices[4] = 80.px; vertices[5] = 16.px; vertices[6] = 1.px; vertices[7] = 0.px
            vertices[8] = 16.px; vertices[9] = 80.px; vertices[10] = 0.px; vertices[11] = 1.px
            val colors = ColorArray(3)
            colors[0] = Color(255,0,0,255)
            colors[1] = Color(0,255,0,255)
            colors[2] = Color(0,0,255,128)
            val mesh = GradientMesh()
            assertTrue(PrimitiveEmit.triangles(mesh,gpu.identity,vertices,colors,true,1f,1f,null))
            val pixels = gpu.render(clear(10,20,30,255)) {
                gpu.draw(mesh,texture)
            }
            val triangle = floatArrayOf(16f,16f,80f,16f,16f,80f)
            for((x,y) in arrayOf(30 to 30, 25 to 20, 20 to 25)) {
                val weights = barycentric(triangle,x + 0.5f,y + 0.5f)
                val gradient = FloatArray(4) { channel ->
                    GradientReference.premultiply(rgba(255,0,0,255))[channel] * weights[0] +
                        GradientReference.premultiply(rgba(0,255,0,255))[channel] * weights[1] +
                        GradientReference.premultiply(rgba(0,0,255,128))[channel] * weights[2]
                }
                val expected = GradientReference.over(
                    GradientReference.textured(gradient,rgba(255,255,255,255)),
                    rgba(10,20,30,255)
                )
                assertPixel(gpu.pixel(pixels,x,y),expected,"textured triangle at $x,$y",2)
            }
        } finally {
            gpu.deleteTexture(texture)
        }
    }

    @Test
    fun `positive w projection keeps the source local field`() {
        val gpu = harness()
        val rect = floatArrayOf(10f,10f,90f,90f)
        val projection = ProjectiveTransform(1f,0f,0f, 0f,1f,0f, 0.002f,0f,1f)
        val corners = arrayOf(rgba(255,255,255,255),rgba(255,0,0,255),rgba(0,0,0,255),rgba(0,0,0,255))
        val point = FloatArray(3)
        val xs = FloatArray(4)
        val ys = FloatArray(4)
        val ws = FloatArray(4)
        for(i in 0 until 4) {
            val x = if(i == 0 || i == 2) rect[0] else rect[2]
            val y = if(i < 2) rect[1] else rect[3]
            assertTrue(projection.project(x,y,point))
            xs[i] = point[0]
            ys[i] = point[1]
            ws[i] = point[2]
        }
        val pixels = gpu.render(transparent) {
            val mesh = GradientMesh()
            PrimitiveEmit.quad(mesh,gpu.identity,xs,ys,ws,
                color(corners[0]),color(corners[1]),color(corners[2]),color(corners[3]))
            gpu.draw(mesh)
        }

        var differsFromAffine = false
        for((x,y) in arrayOf(20 to 20, 40 to 40, 60 to 60, 30 to 60, 60 to 30)) {
            val px = x + 0.5f
            val py = y + 0.5f
            // Invert px = X / (1 + kX), py = Y / (1 + kX).
            val localX = px / (1f - 0.002f * px)
            val localY = py * (1f + 0.002f * localX)
            val u = (localX - rect[0]) / (rect[2] - rect[0])
            val v = (localY - rect[1]) / (rect[3] - rect[1])
            val expected = GradientReference.bilinear(corners[0],corners[1],corners[2],corners[3],u,v)
            assertPixel(gpu.pixel(pixels,x,y),expected,"projective $x,$y",2)

            val affineU = (px - xs[0]) / (xs[3] - xs[0])
            val affineV = (py - ys[0]) / (ys[2] - ys[0])
            val affine = GradientReference.bilinear(corners[0],corners[1],corners[2],corners[3],affineU,affineV)
            if(abs(GradientReference.toByte(affine[1]) - GradientReference.toByte(expected[1])) > 2) differsFromAffine = true
        }
        assertTrue(differsFromAffine,"the projective case must differ from affine interpolation")
    }

    @Test
    fun `outer projective then inner affine keeps quad and triangle local fields`() {
        val gpu = harness()
        val texture = gpu.texture(1,arrayOf(intArrayOf(255,255,255,255)))
        val stack = ProjectiveStack()
        try {
            assertFalse(stack.enter(nestedPerspective),"a projective transform must not go to the pose")
            assertFalse(stack.enter(nestedAffine),"an affine inside a projective must compose, not push")
            val perspective = stack.current!!
            val pose = Matrix4f()
            checkQuadLocal(gpu,perspective,pose,::inverseProjectiveThenAffine,null,"projective outer quad")
            checkQuadLocal(gpu,perspective,pose,::inverseProjectiveThenAffine,texture,"projective outer textured quad")
            checkTriangleLocal(gpu,perspective,pose,::inverseProjectiveThenAffine,false,0,"projective outer triangles")
            checkTriangleLocal(gpu,perspective,pose,::inverseProjectiveThenAffine,true,texture,"projective outer textured triangles")
        } finally {
            stack.exit()
            stack.exit()
            gpu.deleteTexture(texture)
        }
        assertNull(stack.current)
    }

    @Test
    fun `outer affine then inner projective keeps quad and triangle local fields`() {
        val gpu = harness()
        val texture = gpu.texture(1,arrayOf(intArrayOf(255,255,255,255)))
        val stack = ProjectiveStack()
        try {
            assertTrue(stack.enter(nestedAffine),"an affine outside a projective belongs in the pose")
            val pose = Matrix4f().mul(nestedAffine.toPoseMatrix())
            assertFalse(stack.enter(nestedPerspective),"a projective transform must not go to the pose")
            val perspective = stack.current!!
            checkQuadLocal(gpu,perspective,pose,::inverseAffineThenProjective,null,"affine outer quad")
            checkQuadLocal(gpu,perspective,pose,::inverseAffineThenProjective,texture,"affine outer textured quad")
            checkTriangleLocal(gpu,perspective,pose,::inverseAffineThenProjective,false,0,"affine outer triangles")
            checkTriangleLocal(gpu,perspective,pose,::inverseAffineThenProjective,true,texture,"affine outer textured triangles")
        } finally {
            stack.exit()
            stack.exit()
            gpu.deleteTexture(texture)
        }
        assertNull(stack.current)
    }

    @Test
    fun `rotation and shear keep the local field`() {
        val gpu = harness()
        val rect = floatArrayOf(12f,12f,76f,76f)
        val matrix = Matrix4f().translate(20f,20f,0f).rotateZ(0.45f).scale(1.15f,0.9f,1f)
        val corners = arrayOf(rgba(255,255,255,255),rgba(255,0,0,255),rgba(0,0,0,255),rgba(0,255,0,255))
        val pixels = gpu.render(transparent) {
            val mesh = GradientMesh()
            PrimitiveEmit.quad(mesh,matrix,cornerXs(rect),cornerYs(rect),ones,
                color(corners[0]),color(corners[1]),color(corners[2]),color(corners[3]))
            gpu.draw(mesh)
        }
        val inverse = Matrix4f(matrix).invert()
        val sample = Vector3f()
        var checked = 0
        // Pick screen pixels by transforming known interior local points, then evaluate the
        // reference at the actual pixel centre.
        for((localX,localY) in arrayOf(28f to 28f, 52f to 34f, 34f to 56f, 56f to 52f)) {
            matrix.transformPosition(localX,localY,0f,sample)
            val x = (sample.x - 0.5f).roundToInt().coerceIn(0,gpu.width - 1)
            val y = (sample.y - 0.5f).roundToInt().coerceIn(0,gpu.height - 1)
            inverse.transformPosition(x + 0.5f,y + 0.5f,0f,sample)
            val u = (sample.x - rect[0]) / (rect[2] - rect[0])
            val v = (sample.y - rect[1]) / (rect[3] - rect[1])
            if(u < 0f || u > 1f || v < 0f || v > 1f) continue
            checked++
            val expected = GradientReference.bilinear(corners[0],corners[1],corners[2],corners[3],u,v)
            assertPixel(gpu.pixel(pixels,x,y),expected,"rotated at $x,$y",2)
        }
        assertTrue(checked >= 3,"the rotation samples did not land inside the transformed quad")
    }

    @Test
    fun `overlapping gradients composite in declared order`() {
        val gpu = harness()
        val bottom = rgba(0,0,200,255)
        val top = rgba(255,0,0,128)
        val bottomRect = floatArrayOf(10f,10f,80f,80f)
        val topRect = floatArrayOf(30f,30f,100f,100f)

        val forward = gpu.render(transparent) {
            val mesh = GradientMesh()
            PrimitiveEmit.quad(mesh,gpu.identity,cornerXs(bottomRect),cornerYs(bottomRect),ones,
                color(bottom),color(bottom),color(bottom),color(bottom))
            PrimitiveEmit.quad(mesh,gpu.identity,cornerXs(topRect),cornerYs(topRect),ones,
                color(top),color(top),color(top),color(top))
            gpu.draw(mesh)
        }
        val x = 50
        val y = 50
        val composite = GradientReference.over(
            GradientReference.premultiply(top),
            GradientReference.premultiply(bottom)
        )
        assertPixel(gpu.pixel(forward,x,y),composite,"forward overlap",2)

        val reverse = gpu.render(transparent) {
            val mesh = GradientMesh()
            PrimitiveEmit.quad(mesh,gpu.identity,cornerXs(topRect),cornerYs(topRect),ones,
                color(top),color(top),color(top),color(top))
            PrimitiveEmit.quad(mesh,gpu.identity,cornerXs(bottomRect),cornerYs(bottomRect),ones,
                color(bottom),color(bottom),color(bottom),color(bottom))
            gpu.draw(mesh)
        }
        val reversedComposite = GradientReference.over(
            GradientReference.premultiply(bottom),
            GradientReference.premultiply(top)
        )
        assertPixel(gpu.pixel(reverse,x,y),reversedComposite,"reverse overlap",2)
        assertTrue(
            gpu.pixel(forward,x,y).zip(gpu.pixel(reverse,x,y)).any { (a,b) -> abs(a - b) > 8 },
            "draw order must change the overlap"
        )
    }

    @Test
    fun `scissor limits coverage but does not restart the gradient`() {
        val gpu = harness()
        val rect = floatArrayOf(8f,8f,73f,73f)
        val corners = arrayOf(rgba(255,255,255,255),rgba(255,0,0,255),rgba(0,0,0,255),rgba(0,0,0,255))
        val pixels = gpu.render(transparent) {
            GL11.glEnable(GL11.GL_SCISSOR_TEST)
            // Screen y is top-down; GL's scissor origin is bottom-left.
            GL11.glScissor(16,128 - 64,48,48)
            try {
                gpu.draw(quadMesh(gpu,rect,corners))
            } finally {
                GL11.glDisable(GL11.GL_SCISSOR_TEST)
            }
        }
        val inside = 40 to 40
        val uv = local(rect,inside.first,inside.second)
        val expected = GradientReference.bilinear(corners[0],corners[1],corners[2],corners[3],uv[0],uv[1])
        assertPixel(gpu.pixel(pixels,inside.first,inside.second),expected,"scissored gradient",2)
        assertBytes(gpu.pixel(pixels,8,8),intArrayOf(0,0,0,0),"outside scissor",0)
    }

    @Test
    fun `close releases native handles is idempotent and the pipeline recreates`() {
        val gpu = harness()
        val rect = floatArrayOf(8f,8f,73f,73f)
        val corners = arrayOf(rgba(255,255,255,255),rgba(255,0,0,255),rgba(0,0,0,255),rgba(0,0,0,255))
        gpu.render(transparent) { gpu.draw(quadMesh(gpu,rect,corners)) }
        val program = GradientPipeline.programHandle
        val array = GradientPipeline.vertexArrayHandle
        val buffer = GradientPipeline.vertexBufferHandle
        assertTrue(program != 0 && array != 0 && buffer != 0,"the first draw must initialise the pipeline")
        assertTrue(GL20.glIsProgram(program),"program is a live GL name")
        assertTrue(GL30.glIsVertexArray(array),"vertex array is a live GL name")
        assertTrue(GL15.glIsBuffer(buffer),"vertex buffer is a live GL name")

        GradientPipeline.close()
        assertEquals(0,GradientPipeline.programHandle)
        assertEquals(0,GradientPipeline.vertexArrayHandle)
        assertEquals(0,GradientPipeline.vertexBufferHandle)
        assertFalse(GL20.glIsProgram(program),"close must delete the program")
        assertFalse(GL30.glIsVertexArray(array),"close must delete the vertex array")
        assertFalse(GL15.glIsBuffer(buffer),"close must delete the vertex buffer")
        GradientPipeline.close() // idempotent: no second deletion or failure

        val pixels = gpu.render(transparent) { gpu.draw(quadMesh(gpu,rect,corners)) }
        val uv = local(rect,40,40)
        assertPixel(
            gpu.pixel(pixels,40,40),
            GradientReference.bilinear(corners[0],corners[1],corners[2],corners[3],uv[0],uv[1]),
            "recreated pipeline",2
        )
        assertTrue(GradientPipeline.programHandle != 0,"the next draw must rebuild the program")
    }

    @Test
    fun `failed initialization deletes partial resources and the next draw recovers`() {
        val gpu = harness()
        GradientPipeline.close()
        assertFailsWith<IllegalStateException>("a bad shader must fail") {
            GradientPipeline.initialize("#version 150\nvoid main(){}\n","not a shader")
        }
        assertEquals(0,GradientPipeline.programHandle,"compile failure must leave no program")
        assertEquals(0,GradientPipeline.vertexArrayHandle,"compile failure must leave no vertex array")
        assertEquals(0,GradientPipeline.vertexBufferHandle,"compile failure must leave no vertex buffer")

        assertFailsWith<IllegalStateException>("an interface mismatch must fail to link") {
            GradientPipeline.initialize(
                "#version 150\nout vec4 v;\nvoid main(){v=vec4(1.0);gl_Position=vec4(0.0);}\n",
                "#version 150\nin vec2 v;\nout vec4 c;\nvoid main(){c=vec4(v,0.0,1.0);}\n",
            )
        }
        assertEquals(0,GradientPipeline.programHandle,"link failure must delete the program")
        assertEquals(0,GradientPipeline.vertexArrayHandle)
        assertEquals(0,GradientPipeline.vertexBufferHandle)

        assertFailsWith<IllegalStateException>("missing uniforms must fail the check") {
            GradientPipeline.initialize(
                "#version 150\nin vec3 aPosition;\nvoid main(){gl_Position=vec4(aPosition,1.0);}\n",
                "#version 150\nout vec4 c;\nvoid main(){c=vec4(1.0);}\n",
            )
        }
        assertEquals(0,GradientPipeline.programHandle,"uniform failure must delete the program")
        assertEquals(0,GradientPipeline.vertexArrayHandle)
        assertEquals(0,GradientPipeline.vertexBufferHandle)

        val rect = floatArrayOf(8f,8f,73f,73f)
        val corners = arrayOf(rgba(255,255,255,255),rgba(255,0,0,255),rgba(0,0,0,255),rgba(0,0,0,255))
        val pixels = gpu.render(transparent) { gpu.draw(quadMesh(gpu,rect,corners)) }
        val uv = local(rect,40,40)
        assertPixel(
            gpu.pixel(pixels,40,40),
            GradientReference.bilinear(corners[0],corners[1],corners[2],corners[3],uv[0],uv[1]),
            "recovered after failed initialisation",2
        )
    }

    @Test
    fun `drawing restores program vao buffer texture and render state`() {
        val gpu = harness()
        val sentinelTexture = gpu.texture(1,arrayOf(intArrayOf(1,2,3,255)))
        val otherTexture = gpu.texture(1,arrayOf(intArrayOf(4,5,6,255)))
        val sentinelVao = GL30.glGenVertexArrays()
        val sentinelBuffer = GL15.glGenBuffers()
        val dummyProgram = gpu.dummyProgram()
        try {
            GL30.glBindVertexArray(sentinelVao)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,sentinelBuffer)
            GL20.glUseProgram(dummyProgram)
            GL13.glActiveTexture(GL13.GL_TEXTURE1)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,otherTexture)
            GL13.glActiveTexture(GL13.GL_TEXTURE0)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,sentinelTexture)
            GL11.glDisable(GL11.GL_BLEND)
            GL11.glEnable(GL11.GL_DEPTH_TEST)
            GL11.glEnable(GL11.GL_CULL_FACE)
            GL11.glEnable(GL30.GL_FRAMEBUFFER_SRGB)
            GL14.glBlendFuncSeparate(GL11.GL_SRC_ALPHA,GL11.GL_ONE_MINUS_SRC_ALPHA,GL11.GL_ONE,GL11.GL_ZERO)
            // Leave the active unit non-default: the draw activates unit 0 internally and must
            // restore the *previous* active unit, not assume it started at TEXTURE0.
            GL13.glActiveTexture(GL13.GL_TEXTURE1)

            gpu.render(transparent) {
                gpu.draw(gpu.texturedQuad(floatArrayOf(0f,0f,16f,16f),0f,1f,0f,1f,
                    arrayOf(rgba(255,255,255,255),rgba(255,255,255,255),rgba(255,255,255,255),rgba(255,255,255,255))),
                    sentinelTexture)
            }

            assertEquals(dummyProgram,GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM),"program")
            assertEquals(sentinelVao,GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING),"vao")
            assertEquals(sentinelBuffer,GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING),"array buffer")
            assertEquals(GL13.GL_TEXTURE1,GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE),"active texture")
            GL13.glActiveTexture(GL13.GL_TEXTURE0)
            assertEquals(sentinelTexture,GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D),"texture unit 0")
            GL13.glActiveTexture(GL13.GL_TEXTURE1)
            assertEquals(otherTexture,GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D),"texture unit 1")
            // Leave the context in its usual unit for the cleanup below.
            GL13.glActiveTexture(GL13.GL_TEXTURE0)
            assertTrue(!GL11.glIsEnabled(GL11.GL_BLEND),"blend")
            assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST),"depth")
            assertTrue(GL11.glIsEnabled(GL11.GL_CULL_FACE),"cull")
            assertTrue(GL11.glIsEnabled(GL30.GL_FRAMEBUFFER_SRGB),"sRGB")
            assertEquals(GL11.GL_SRC_ALPHA,GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB),"blend src rgb")
            assertEquals(GL11.GL_ONE,GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA),"blend src alpha")
            assertEquals(GL11.GL_ZERO,GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA),"blend dst alpha")
        } finally {
            GL13.glActiveTexture(GL13.GL_TEXTURE0)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,0)
            GL13.glActiveTexture(GL13.GL_TEXTURE1)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,0)
            GL13.glActiveTexture(GL13.GL_TEXTURE0)
            GL20.glUseProgram(0)
            GL30.glBindVertexArray(0)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,0)
            GL11.glEnable(GL11.GL_BLEND)
            GL11.glDisable(GL11.GL_DEPTH_TEST)
            GL11.glDisable(GL11.GL_CULL_FACE)
            GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB)
            GL14.glBlendFuncSeparate(GL11.GL_SRC_ALPHA,GL11.GL_ONE_MINUS_SRC_ALPHA,GL11.GL_ONE,GL11.GL_ZERO)
            GL30.glDeleteVertexArrays(sentinelVao)
            GL15.glDeleteBuffers(sentinelBuffer)
            GL20.glDeleteProgram(dummyProgram)
            gpu.deleteTexture(sentinelTexture)
            gpu.deleteTexture(otherTexture)
        }
    }

    @Test
    fun `color modulator applies as a straight tint`() {
        val gpu = harness()
        val rect = floatArrayOf(8f,8f,73f,73f)
        val red = rgba(255,0,0,255)
        val modulator = floatArrayOf(0.5f,0.5f,0.5f,0.5f)
        val pixels = gpu.render(transparent) {
            gpu.draw(quadMesh(gpu,rect,arrayOf(red,red,red,red)),modulator = modulator)
        }
        val expected = GradientReference.modulate(GradientReference.premultiply(red),modulator)
        assertPixel(gpu.pixel(pixels,40,40),expected,"modulated red",2)
        assertBytes(gpu.pixel(pixels,40,40),intArrayOf(64,0,0,128),"modulated red bytes",2)
    }

    @Test
    fun `precise clip target is complete and matches the destination depth format`() {
        val gpu = harness()
        gpu.resetManagedState()
        gpu.clearScene(transparent,0.7f)
        val source = gpu.sceneInfo()
        val quad = assertNotNull(gpu.clipQuad(20f,20f,100f,100f,rotated(64f,64f,0.5f)))
        var targetDepth = 0
        var targetColor = 0
        var complete = 0
        runClipped(quad, {}) {
            val target = assertNotNull(
                PreciseClip.activeTarget,
                "a rotated scope needs a stencil target: ${PreciseClip.lastFailure}"
            )
            targetDepth = target.resolvedDepthInternal
            targetColor = target.colorInternal
            complete = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)
            gpu.drawNativeQuad(0f,0f,128f,128f,f(255,0,0,255),writeDepth = true)
        }
        assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE,complete,"the owned stencil target must be complete")
        assertEquals(source.colorInternal,targetColor,"the colour format must match the destination")
        assertTrue(targetDepth != 0,"the target must have a depth image")
        assertNull(PreciseClip.lastFailure)
        assertEquals(0,PreciseClip.depth)
        gpu.finish()
        val pixels = gpu.readSceneColor()
        val depth = gpu.readSceneDepth()
        assertBytes(gpu.pixel(pixels,64,64),intArrayOf(255,0,0,255),"inside the clip",2)
        assertBytes(gpu.pixel(pixels,4,4),intArrayOf(0,0,0,0),"outside the clip",0)
        assertEquals(0.7f,depthAt(gpu,depth,4,4),1e-3f,"outside depth must be preserved")
        assertEquals(0.5f,depthAt(gpu,depth,64,64),1e-3f,"inside depth must be written")
        println(
            "CLIP FORMATS source_color=0x${Integer.toHexString(source.colorInternal)} " +
                "source_depth=0x${Integer.toHexString(source.depthInternal)} " +
                "target_depth=0x${Integer.toHexString(targetDepth)}"
        )
    }

    @Test
    fun `rotated clip is the diamond not its bounding box`() {
        val gpu = harness()
        gpu.resetManagedState()
        gpu.clearScene(transparent,1f)
        val red = f(255,0,0,255)
        val diamond = assertNotNull(gpu.clipQuad(20f,20f,100f,100f,rotated(60f,60f,Math.PI.toFloat() / 4f)))
        runClipped(diamond,{}) { gpu.drawNativeQuad(0f,0f,128f,128f,red) }
        gpu.finish()
        var pixels = gpu.readSceneColor()
        assertBytes(gpu.pixel(pixels,60,60),intArrayOf(255,0,0,255),"diamond centre",2)
        assertBytes(gpu.pixel(pixels,40,40),intArrayOf(255,0,0,255),"inside the diamond",2)
        assertBytes(gpu.pixel(pixels,30,30),intArrayOf(0,0,0,0),"inside the bbox but outside the diamond",0)
        assertBytes(gpu.pixel(pixels,4,4),intArrayOf(0,0,0,0),"bbox corner",0)

        // Negative control: the same quad clipped by its integer bounding box would paint (4,4).
        gpu.clearScene(transparent,1f)
        GL11.glEnable(GL11.GL_SCISSOR_TEST)
        GL11.glScissor(3,128 - 117,114,114)
        try {
            gpu.drawNativeQuad(0f,0f,128f,128f,red)
        } finally {
            GL11.glDisable(GL11.GL_SCISSOR_TEST)
        }
        gpu.resetManagedState()
        gpu.finish()
        pixels = gpu.readSceneColor()
        assertBytes(gpu.pixel(pixels,4,4),intArrayOf(255,0,0,255),"a bbox clip is observably wrong here",2)
        assertBytes(gpu.pixel(pixels,30,30),intArrayOf(255,0,0,255),"the bbox control also passes 30,30",2)
    }

    @Test
    fun `projective clip is the projected quad not its bounding box`() {
        val gpu = harness()
        gpu.resetManagedState()
        gpu.clearScene(transparent,1f)
        val projection = ProjectiveTransform(1f,0f,0f, 0f,1f,0f, 0.002f,0f,1f)
        val quad = assertNotNull(gpu.clipQuad(20f,20f,100f,100f,Matrix4f(),projection))
        runClipped(quad,{}) { gpu.drawNativeQuad(0f,0f,128f,128f,f(0,255,0,255)) }
        gpu.finish()
        val pixels = gpu.readSceneColor()
        assertBytes(gpu.pixel(pixels,50,50),intArrayOf(0,255,0,255),"inside the projected quad",2)
        // The projected quad's own bounding box has a corner above its slanted top edge.
        val bounds = FloatArray(4).also { quad.bounds(it) }
        val x = (bounds[0] + 1f).toInt()
        val y = (bounds[1] + 1f).toInt()
        assertBytes(gpu.pixel(pixels,x,y),intArrayOf(0,0,0,0),"inside the projected bbox but outside the quad",0)
        assertBytes(gpu.pixel(pixels,4,4),intArrayOf(0,0,0,0),"outside",0)
    }

    @Test
    fun `nested clips intersect and a child transform cannot move the frozen clip`() {
        val gpu = harness()
        gpu.resetManagedState()
        gpu.clearScene(transparent,1f)
        val outer = assertNotNull(gpu.clipQuad(20f,20f,100f,100f,rotated(64f,64f,0.6f)))
        val inner = assertNotNull(gpu.clipQuad(40f,40f,88f,88f))
        var sharedTarget = 0
        runClipped(outer,{}) {
            val first = assertNotNull(PreciseClip.activeTarget)
            sharedTarget = first.framebuffer
            runClipped(inner,{}) {
                assertEquals(sharedTarget,assertNotNull(PreciseClip.activeTarget).framebuffer,"nested scopes share one target")
                // The draw is translated 20px to the right; the clip must stay where it was frozen.
                gpu.drawNativeQuad(20f,0f,148f,128f,f(0,0,255,255))
                gpu.drawNativeQuad(20f,0f,148f,128f,f(0,0,255,255),reverseWinding = true)
            }
        }
        assertEquals(0,PreciseClip.depth)
        assertNull(PreciseClip.lastFailure)
        gpu.finish()
        val pixels = gpu.readSceneColor()
        assertBytes(gpu.pixel(pixels,50,50),intArrayOf(0,0,255,255),"inside both clips",2)
        assertBytes(gpu.pixel(pixels,86,86),intArrayOf(0,0,255,255),"inside both near the inner edge",2)
        assertBytes(gpu.pixel(pixels,30,60),intArrayOf(0,0,0,0),"inside the outer but outside the inner",0)
        assertBytes(gpu.pixel(pixels,90,60),intArrayOf(0,0,0,0),"outside the inner rect",0)
        assertBytes(gpu.pixel(pixels,10,60),intArrayOf(0,0,0,0),"outside the translated draw and the clip",0)
    }

    @Test
    fun `nested polygon target restores the outer scissor after normal and exceptional exits`() {
        val gpu = harness()
        val axis = assertNotNull(gpu.clipQuad(20f,20f,100f,100f))
        val polygon = assertNotNull(gpu.clipQuad(20f,20f,100f,100f,rotated(64f,64f,0.5f)))
        val entryBox = intArrayOf(7,9,11,13)
        val green = f(0,255,0,255)

        for(throwFromChild in listOf(false,true)) {
            gpu.resetManagedState()
            gpu.clearScene(transparent,1f)
            GL11.glScissor(entryBox[0],entryBox[1],entryBox[2],entryBox[3])
            val childFailure = IllegalStateException("child clip failed")
            val scenario = {
                runClipped(axis,{}) {
                    runClipped(polygon,{}) {
                        gpu.drawNativeQuad(0f,0f,128f,128f,f(255,0,0,255))
                        if(throwFromChild) throw childFailure
                    }
                }
            }
            if(throwFromChild) {
                assertEquals(childFailure,assertFailsWith<IllegalStateException>(block = scenario))
            } else {
                scenario()
            }

            assertFalse(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST),"scissor enable after throw=$throwFromChild")
            val scissorBuffer = BufferUtils.createIntBuffer(4)
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX,scissorBuffer)
            assertTrue(entryBox.contentEquals(IntArray(4) { scissorBuffer.get(it) }),"scissor box after throw=$throwFromChild")
            gpu.drawNativeQuad(0f,0f,128f,128f,green)
            gpu.finish()
            val pixels = gpu.readSceneColor()
            assertBytes(gpu.pixel(pixels,4,4),intArrayOf(0,255,0,255),"following draw outside both clips, throw=$throwFromChild",2)
            assertEquals(0,PreciseClip.depth)
        }
    }

    @Test
    fun `fractional axis clip is a hardware scissor and matches the pixel centres`() {
        val gpu = harness()
        val red = f(255,0,0,255)
        println(
            "CLIP SCISSOR subpixelBits=${GL11.glGetInteger(GL11.GL_SUBPIXEL_BITS)} guardFloorPixels=" +
                (1.0 / 64.0)
        )
        // Every edge sits at the same fractional offset. .0/.25/.75 are clear of the guard and
        // must take the scissor; .49/.5/.51 and the two neighbours of .5 are ambiguous and must
        // keep the exact stencil path on every device.
        val cases = listOf(
            0f to true,
            0.25f to true,
            0.49f to false,
            0.5f to false,
            0.5f.nextUp() to false,
            0.5f.nextDown() to false,
            0.51f to false,
            0.75f to true,
        )
        for((fraction,expectFast) in cases) {
            gpu.resetManagedState()
            gpu.clearScene(transparent,0.7f)
            val left = 20f + fraction
            val top = 20f + fraction
            val right = 100f + fraction
            val bottom = 100f + fraction
            val quad = assertNotNull(gpu.clipQuad(left,top,right,bottom),"projection at $fraction")
            var fast = false
            var scissorEnabled = false
            val box = IntArray(4)
            runClipped(quad,{}) {
                fast = PreciseClip.activeTarget == null
                scissorEnabled = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)
                val buffer = BufferUtils.createIntBuffer(4)
                GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX,buffer)
                buffer.get(box)
                gpu.drawNativeQuad(0f,0f,128f,128f,red,writeDepth = true)
            }
            assertEquals(expectFast,fast,"selection at fraction $fraction: ${PreciseClip.lastFailure}")
            assertNull(PreciseClip.lastFailure)
            assertEquals(0,PreciseClip.depth)
            gpu.finish()
            val pixels = gpu.readSceneColor()
            val depth = gpu.readSceneDepth()

            if(fast) {
                assertTrue(scissorEnabled,"a scissor-only scope must enable the scissor test")
                val l = floor(left.toDouble() + 0.5).toInt()
                val r = floor(right.toDouble() + 0.5).toInt()
                val t = floor(top.toDouble() + 0.5).toInt()
                val b = floor(bottom.toDouble() + 0.5).toInt()
                assertTrue(
                    box.contentEquals(intArrayOf(l,128 - b,r - l,b - t)),
                    "installed scissor at $fraction: ${box.toList()}"
                )
                // Every real pixel, including the edge rows and columns, must follow the
                // pixel-centre rule. Interior-only probes would miss an off-by-one edge.
                for(y in 0 until gpu.height) for(x in 0 until gpu.width) {
                    val covered = x + 0.5 >= left.toDouble() && x + 0.5 < right.toDouble() &&
                        y + 0.5 >= top.toDouble() && y + 0.5 < bottom.toDouble()
                    if(covered) {
                        assertBytes(gpu.pixel(pixels,x,y),intArrayOf(255,0,0,255),"covered $x,$y at $fraction",2)
                    } else {
                        assertBytes(gpu.pixel(pixels,x,y),intArrayOf(0,0,0,0),"uncovered $x,$y at $fraction",0)
                    }
                }
                assertEquals(0.5f,depthAt(gpu,depth,64,64),1e-3f,"inside depth at $fraction")
                assertEquals(0.7f,depthAt(gpu,depth,4,4),1e-3f,"outside depth at $fraction")
            } else {
                assertFalse(scissorEnabled,"an ambiguous edge must not fall back to a scissor")
                // A pixel centre exactly on an edge is the rasteriser's decision, so compare the
                // unambiguous pixels around it; the mask itself is compared directly elsewhere.
                for(y in 0 until gpu.height) for(x in 0 until gpu.width) {
                    val centreX = x + 0.5
                    val centreY = y + 0.5
                    val distance = minOf(
                        abs(centreX - left),abs(centreX - right),
                        abs(centreY - top),abs(centreY - bottom),
                    )
                    if(distance < 0.05) continue
                    val covered = centreX >= left.toDouble() && centreX < right.toDouble() &&
                        centreY >= top.toDouble() && centreY < bottom.toDouble()
                    if(covered) {
                        assertBytes(gpu.pixel(pixels,x,y),intArrayOf(255,0,0,255),"covered $x,$y at $fraction",2)
                    } else {
                        assertBytes(gpu.pixel(pixels,x,y),intArrayOf(0,0,0,0),"uncovered $x,$y at $fraction",0)
                    }
                }
            }
        }
        gpu.resetManagedState()
    }

    @Test
    fun `fractional scissor matches a directly installed stencil mask on edge pixels`() {
        val gpu = harness()
        val red = f(255,0,0,255)
        val left = 20.25f
        val top = 24.75f
        val right = 96.25f
        val bottom = 88.75f
        val quad = assertNotNull(gpu.clipQuad(left,top,right,bottom))

        gpu.resetManagedState()
        gpu.clearScene(transparent,0.7f)
        var fast = false
        runClipped(quad,{}) {
            fast = PreciseClip.activeTarget == null
            gpu.drawNativeQuad(0f,0f,128f,128f,red,writeDepth = true)
        }
        assertTrue(fast,"the .25/.75 edges must use the scissor: ${PreciseClip.lastFailure}")
        assertNull(PreciseClip.lastFailure)
        gpu.finish()
        val directColor = gpu.readSceneColor()
        val directDepth = gpu.readSceneDepth()

        // The independent reference: the same quad rasterised into a stencil mask and tested with
        // equal-one, without touching PreciseClip.
        val (referenceColor,referenceDepth) = renderUnderManualStencil(gpu,quad,0.7f) {
            gpu.drawNativeQuad(0f,0f,128f,128f,red,writeDepth = true)
        }
        for(index in directColor.indices) {
            assertEquals(referenceColor[index],directColor[index],"colour byte $index differs from the stencil mask")
        }
        for(index in directDepth.indices) {
            assertEquals(referenceDepth[index],directDepth[index],1e-6f,"depth $index differs from the stencil mask")
        }
        gpu.resetManagedState()
    }

    @Test
    fun `fractional scissor clips a translucent production payload`() {
        val gpu = harness()
        gpu.resetManagedState()
        val backdrop = clear(200,100,50,128)
        gpu.clearScene(backdrop,1f)
        val source = rgba(255,0,0,64)
        val quad = assertNotNull(gpu.clipQuad(20.25f,20.25f,100.75f,100.75f))
        var fast = false
        runClipped(quad,{}) {
            fast = PreciseClip.activeTarget == null
            val mesh = GradientMesh()
            PrimitiveEmit.quad(
                mesh,gpu.identity,
                floatArrayOf(0f,128f,0f,128f),
                floatArrayOf(0f,0f,128f,128f),
                ones,
                color(source),color(source),color(source),color(source)
            )
            gpu.draw(mesh)
        }
        assertTrue(fast,"the payload must run under the fractional scissor: ${PreciseClip.lastFailure}")
        assertNull(PreciseClip.lastFailure)
        gpu.finish()
        val pixels = gpu.readSceneColor()
        assertBytes(gpu.pixel(pixels,4,4),intArrayOf(100,50,25,128),"outside is the real backdrop",1)
        val expected = GradientReference.over(
            GradientReference.premultiply(source),
            GradientReference.premultiply(rgba(200,100,50,128))
        )
        assertPixel(gpu.pixel(pixels,60,60),expected,"inside composited over the real backdrop",2)
        // The edges are 20.25 and 100.75: the covered columns are 20..100 and rows 20..100.
        assertPixel(gpu.pixel(pixels,20,60),expected,"first covered column",2)
        assertBytes(gpu.pixel(pixels,19,60),intArrayOf(100,50,25,128),"last uncovered column",1)
        assertPixel(gpu.pixel(pixels,100,60),expected,"last covered column",2)
        assertBytes(gpu.pixel(pixels,101,60),intArrayOf(100,50,25,128),"first uncovered column on the right",1)
        assertPixel(gpu.pixel(pixels,60,20),expected,"first covered row",2)
        assertBytes(gpu.pixel(pixels,60,19),intArrayOf(100,50,25,128),"row above the top edge",1)
        assertPixel(gpu.pixel(pixels,60,100),expected,"last covered row",2)
        assertBytes(gpu.pixel(pixels,60,101),intArrayOf(100,50,25,128),"row below the bottom edge",1)
        gpu.resetManagedState()
    }

    @Test
    fun `a subpixel fractional clip runs once covers nothing and keeps its geometry`() {
        val gpu = harness()
        gpu.resetManagedState()
        gpu.clearScene(clear(10,20,30,255),0.6f)
        val tiny = assertNotNull(gpu.clipQuad(40.1f,40.1f,40.4f,40.4f))
        var runs = 0
        var targetActive = true
        runClipped(tiny,{}) {
            runs++
            targetActive = PreciseClip.activeTarget != null
            // The nested scope still intersects the exact 0.3 px geometry, which is empty in
            // sample coverage but valid geometry.
            runClipped(tiny,{}) {
                runs++
                gpu.drawNativeQuad(0f,0f,128f,128f,f(255,0,0,255),writeDepth = true)
            }
        }
        assertEquals(2,runs,"the block must run exactly once per scope")
        assertFalse(targetActive,"a proven-empty fractional scope must not allocate a stencil target")
        assertNull(PreciseClip.lastFailure)
        assertEquals(0,PreciseClip.depth)
        gpu.finish()
        val pixels = gpu.readSceneColor()
        val depth = gpu.readSceneDepth()
        for(y in 39..41) for(x in 39..41) {
            assertBytes(gpu.pixel(pixels,x,y),intArrayOf(10,20,30,255),"no pixel is covered at $x,$y",0)
            assertEquals(0.6f,depthAt(gpu,depth,x,y),1e-4f,"depth is untouched at $x,$y")
        }
        gpu.resetManagedState()
    }

    @Test
    fun `fractional clip uses destination coordinates with a nonzero viewport`() {
        val gpu = harness()
        gpu.resetManagedState()
        gpu.clearScene(transparent,0.7f)
        val viewport = intArrayOf(24,16,80,64)
        GL11.glViewport(viewport[0],viewport[1],viewport[2],viewport[3])
        val ortho = Matrix4f().setOrtho(0f,80f,64f,0f,-1f,1f)
        val quad = ClipPolygon()
        assertTrue(
            ClipGeometry.projectRect(
                -10.3f,8.3f,60.7f,50.4f,Matrix4f(),ortho,null,viewport,128,quad
            ),
            "the rect must project through the offset viewport"
        )
        var fast = false
        val box = IntArray(4)
        runClipped(quad,{}) {
            fast = PreciseClip.activeTarget == null
            val buffer = BufferUtils.createIntBuffer(4)
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX,buffer)
            buffer.get(box)
            gpu.drawNativeQuad(0f,0f,128f,128f,f(0,255,0,255))
        }
        assertTrue(fast,"the offset viewport must still prove the fractional scissor: ${PreciseClip.lastFailure}")
        assertNull(PreciseClip.lastFailure)
        // The quad is in framebuffer pixels, not viewport-local ones: x is 13.7..84.7, y 56.3..98.4.
        assertTrue(box.contentEquals(intArrayOf(14,30,71,42)),"destination-relative scissor: ${box.toList()}")
        gpu.finish()
        val pixels = gpu.readSceneColor()
        val depth = gpu.readSceneDepth()
        val projected = assertIs<ClipShape.AxisRect>(ClipGeometry.intersect(null,quad)).rect
        for(y in 0 until gpu.height) for(x in 0 until gpu.width) {
            val inViewport = x in 24 until 104 && y in 48 until 112
            val covered = inViewport &&
                x + 0.5 >= projected.left.toDouble() && x + 0.5 < projected.right.toDouble() &&
                y + 0.5 >= projected.top.toDouble() && y + 0.5 < projected.bottom.toDouble()
            if(covered) {
                assertBytes(gpu.pixel(pixels,x,y),intArrayOf(0,255,0,255),"covered $x,$y",2)
            } else {
                assertBytes(gpu.pixel(pixels,x,y),intArrayOf(0,0,0,0),"uncovered $x,$y",0)
            }
        }
        assertEquals(0.7f,depthAt(gpu,depth,50,70),1e-4f,"depth outside the clip is preserved")
        // The caller's viewport is part of the state the clip must restore.
        val viewportBuffer = BufferUtils.createIntBuffer(4)
        GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewportBuffer)
        assertTrue(
            IntArray(4) { viewportBuffer.get(it) }.contentEquals(viewport),
            "viewport restored after the scope"
        )
        assertFalse(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST))
        GL11.glViewport(0,0,128,128)
        gpu.resetManagedState()
    }

    @Test
    fun `fractional and masked scopes nest in both orders without leaking stencil`() {
        val gpu = harness()
        val red = f(255,0,0,255)
        val blue = f(0,0,255,255)

        // Fractional (scissor) outer with a rotated (stencil) child: the child seeds the session,
        // and after it closes the rest of the outer block is back on the fractional scissor.
        gpu.resetManagedState()
        gpu.clearScene(transparent,0.7f)
        val rect = assertNotNull(gpu.clipQuad(24.25f,20.25f,104.75f,100.75f))
        val diamond = assertNotNull(gpu.clipQuad(20f,20f,100f,100f,rotated(60f,60f,Math.PI.toFloat() / 4f)))
        runClipped(rect,{}) {
            assertNull(PreciseClip.activeTarget,"a fractional outer must not allocate a target")
            runClipped(diamond,{}) {
                assertNotNull(PreciseClip.activeTarget,"the rotated child needs the shared target")
                gpu.drawNativeQuad(0f,0f,128f,128f,red,writeDepth = true)
            }
            assertNotNull(PreciseClip.activeTarget,"the target session survives the child")
            // Only the right half, so this draw cannot overwrite the red diamond on the left.
            gpu.drawNativeQuad(60f,0f,128f,128f,blue)
        }
        assertNull(PreciseClip.activeTarget)
        assertNull(PreciseClip.lastFailure)
        assertEquals(0,PreciseClip.depth)
        gpu.finish()
        var pixels = gpu.readSceneColor()
        var depth = gpu.readSceneDepth()
        assertBytes(gpu.pixel(pixels,40,60),intArrayOf(255,0,0,255),"inside both clips",2)
        assertBytes(gpu.pixel(pixels,100,25),intArrayOf(0,0,255,255),"outer scissor only after the child",2)
        assertBytes(gpu.pixel(pixels,10,60),intArrayOf(0,0,0,0),"outside the fractional outer",0)
        assertEquals(0.5f,depthAt(gpu,depth,40,60),1e-3f,"inside depth from the child")
        assertEquals(0.7f,depthAt(gpu,depth,10,60),1e-3f,"outside depth after copy-back")

        // A fractional rectangle whose guard failed is installed as a mask. A rotated child inside
        // it must return to that mask, not merely to the entry scissor.
        gpu.clearScene(transparent,1f)
        val maskedParent = assertNotNull(gpu.clipQuad(20.5f,20.5f,100.5f,100.5f))
        val child = assertNotNull(gpu.clipQuad(40f,40f,80f,80f,rotated(60f,60f,0.3f)))
        runClipped(maskedParent,{}) {
            assertNotNull(PreciseClip.activeTarget,"a half-pixel parent cannot be proven and needs the mask")
            runClipped(child,{}) { gpu.drawNativeQuad(0f,0f,128f,128f,red) }
            gpu.drawNativeQuad(0f,0f,128f,128f,blue)
        }
        assertNull(PreciseClip.lastFailure)
        gpu.finish()
        pixels = gpu.readSceneColor()
        assertBytes(gpu.pixel(pixels,25,25),intArrayOf(0,0,255,255),"back inside the parent mask",2)
        assertBytes(gpu.pixel(pixels,60,60),intArrayOf(0,0,255,255),"the later draw replaced the child",2)
        assertBytes(gpu.pixel(pixels,10,10),intArrayOf(0,0,0,0),"the parent mask was not cleared",0)
        assertBytes(gpu.pixel(pixels,60,25),intArrayOf(0,0,255,255),"parent mask still clips",2)

        // Rotated outer, contained fractional child (scissor), rotated grandchild (stencil): the
        // target and its mask survive every level.
        gpu.clearScene(transparent,1f)
        val outer = assertNotNull(gpu.clipQuad(20f,20f,100f,100f,rotated(64f,64f,0.6f)))
        val inner = assertNotNull(gpu.clipQuad(40.25f,40.25f,80.75f,80.75f))
        val grand = assertNotNull(gpu.clipQuad(50f,50f,78f,78f,rotated(64f,64f,-0.4f)))
        runClipped(outer,{}) {
            val target = assertNotNull(PreciseClip.activeTarget)
            runClipped(inner,{}) {
                assertEquals(target.framebuffer,assertNotNull(PreciseClip.activeTarget).framebuffer)
                runClipped(grand,{}) {
                    assertEquals(target.framebuffer,assertNotNull(PreciseClip.activeTarget).framebuffer)
                }
                gpu.drawNativeQuad(0f,0f,128f,128f,red)
            }
        }
        assertNull(PreciseClip.lastFailure)
        gpu.finish()
        pixels = gpu.readSceneColor()
        assertBytes(gpu.pixel(pixels,64,64),intArrayOf(255,0,0,255),"inside the contained child",2)
        assertBytes(gpu.pixel(pixels,30,64),intArrayOf(0,0,0,0),"inside the outer but outside the child",0)

        // An exceptional child still restores the parent's scissor and the caller's state.
        gpu.clearScene(transparent,1f)
        val failure = IllegalStateException("fractional child failed")
        assertFailsWith<IllegalStateException> {
            runClipped(rect,{}) {
                runClipped(diamond,{}) { throw failure }
            }
        }
        assertEquals(0,PreciseClip.depth)
        assertNull(PreciseClip.activeTarget)
        assertFalse(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST),"scissor test after an exception")
        gpu.drawNativeQuad(0f,0f,128f,128f,f(0,255,0,255))
        gpu.finish()
        pixels = gpu.readSceneColor()
        assertBytes(gpu.pixel(pixels,4,4),intArrayOf(0,255,0,255),"following draw outside both clips",2)
        gpu.resetManagedState()
    }

    @Test
    fun `a multisampled destination never takes the fractional scissor fast path`() {
        val gpu = harness()
        // GL_MULTISAMPLE over a buffer with no sample buffer must not disable the fast path: the
        // decision reads the attachment's real sample count, not the enable.
        gpu.resetManagedState()
        gpu.clearScene(transparent,1f)
        GL11.glEnable(GL13.GL_MULTISAMPLE)
        try {
            val quad = assertNotNull(gpu.clipQuad(20.25f,20.25f,100.75f,100.75f))
            var fast = false
            runClipped(quad,{}) {
                fast = PreciseClip.activeTarget == null
                gpu.drawNativeQuad(0f,0f,128f,128f,f(255,0,0,255))
            }
            assertTrue(fast,"an enabled GL_MULTISAMPLE over a single-sample image keeps the scissor")
        } finally {
            GL11.glDisable(GL13.GL_MULTISAMPLE)
        }

        // The decision reads the live framebuffer's own sample state, not GL_MULTISAMPLE.
        gpu.bindScene()
        assertEquals(0,FramebufferQuery.samples(),"the single-sample scene must report no sample buffer")
        val maxSamples = GL11.glGetInteger(GL30.GL_MAX_SAMPLES)
        if(maxSamples < 2) {
            // The device cannot allocate a multisampled destination. The single-sample selection
            // case above is the covered fallback; no MSAA support is claimed.
            println("MSAA DESTINATION UNAVAILABLE maxSamples=$maxSamples")
            gpu.resetManagedState()
            return
        }
        val size = 64
        val samples = minOf(4,maxSamples)
        val color = GL30.glGenRenderbuffers()
        val framebuffer = GL30.glGenFramebuffers()
        val resolveTexture = GL11.glGenTextures()
        val resolveFramebuffer = GL30.glGenFramebuffers()
        try {
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER,color)
            GL30.glRenderbufferStorageMultisample(GL30.GL_RENDERBUFFER,samples,GL11.GL_RGBA8,size,size)
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,framebuffer)
            GL30.glFramebufferRenderbuffer(
                GL30.GL_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT0,GL30.GL_RENDERBUFFER,color
            )
            assertEquals(
                GL30.GL_FRAMEBUFFER_COMPLETE,
                GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER),
                "the multisample destination must be complete"
            )
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,resolveTexture)
            GL11.glTexImage2D(
                GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA8,size,size,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,
                null as ByteBuffer?
            )
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,0)
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,resolveFramebuffer)
            GL30.glFramebufferTexture2D(
                GL30.GL_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT0,GL11.GL_TEXTURE_2D,resolveTexture,0
            )
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE,GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER))
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,framebuffer)
            GL11.glViewport(0,0,size,size)
            GL11.glDisable(GL11.GL_SCISSOR_TEST)
            GL11.glClearColor(0f,0f,0f,0f)
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT)
            assertEquals(samples,FramebufferQuery.samples(),"the multisample destination sample count")

            val quad = assertNotNull(gpu.clipQuad(16.25f,16.25f,48.75f,48.75f,size=size))
            var fast = false
            var targetActive = false
            var failure: String? = null
            var runs = 0
            runClipped(quad,{}) {
                runs++
                fast = PreciseClip.activeTarget == null
                targetActive = PreciseClip.activeTarget != null
                failure = PreciseClip.lastFailure
                gpu.drawNativeQuad(0f,0f,64f,64f,f(0,255,0,255),mvp=gpu.orthoFor(64))
            }
            assertEquals(1,runs)
            assertFalse(fast,"a multisampled destination must not install a full-pixel scissor")
            assertTrue(targetActive || failure != null,"the exact path or fail-closed must be chosen")
            println(
                "MSAA DESTINATION samples=$samples maxSamples=$maxSamples stencilTarget=$targetActive failure=$failure"
            )

            // Resolve so the colour can be read; a multisampled read buffer is not readable directly.
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,framebuffer)
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,resolveFramebuffer)
            GL30.glBlitFramebuffer(0,0,size,size,0,0,size,size,GL11.GL_COLOR_BUFFER_BIT,GL11.GL_NEAREST)
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,resolveFramebuffer)
            val buffer = BufferUtils.createByteBuffer(size * size * 4)
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT,1)
            GL11.glReadPixels(0,0,size,size,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,buffer)
            val pixels = IntArray(size * size * 4) { buffer.get(it).toInt() and 255 }
            fun at(x: Int, y: Int): IntArray {
                val index = ((size - 1 - y) * size + x) * 4
                return intArrayOf(pixels[index],pixels[index + 1],pixels[index + 2],pixels[index + 3])
            }
            if(targetActive) {
                assertBytes(at(32,32),intArrayOf(0,255,0,255),"the exact path still clips the interior",2)
                assertBytes(at(4,4),intArrayOf(0,0,0,0),"the exact path leaves the outside",0)
            } else {
                // Fail-closed is the documented policy when the owned target cannot seed a
                // multisampled destination; no pixels may change.
                assertBytes(at(32,32),intArrayOf(0,0,0,0),"a fail-closed scope draws nothing",0)
            }
        } finally {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,0)
            GL11.glDeleteTextures(resolveTexture)
            GL30.glDeleteFramebuffers(resolveFramebuffer)
            GL30.glDeleteFramebuffers(framebuffer)
            GL30.glDeleteRenderbuffers(color)
            gpu.resetManagedState()
        }
    }

    /**
     * Renders [draw] under a stencil mask installed directly from [polygon].
     *
     * The reference shares no code with [PreciseClip]'s install path beyond [ClipPipeline.drawMask];
     * it is the hard-edged single-sample stencil behaviour the fractional scissor must equal.
     */
    private fun renderUnderManualStencil(
        gpu: GpuHarness,
        polygon: ClipPolygon,
        depth: Float,
        draw: () -> Unit,
    ): Pair<IntArray,FloatArray> {
        gpu.resetManagedState()
        gpu.clearScene(transparent,depth)
        gpu.bindScene()
        val info = gpu.sceneInfo()
        val target = assertNotNull(ClipTarget.create(info),"the reference stencil target must be created")
        try {
            assertTrue(target.seed(info,gpu.sceneFramebufferId),"the reference target must seed")
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,target.framebuffer)
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,target.framebuffer)
            GL11.glViewport(0,0,gpu.width,gpu.height)
            GlStateManager._disableScissorTest()
            GL11.glStencilMask(0xFF)
            GL11.glDisable(GL11.GL_STENCIL_TEST)
            GL11.glClearStencil(0)
            GL11.glClear(GL11.GL_STENCIL_BUFFER_BIT)
            GL11.glEnable(GL11.GL_STENCIL_TEST)
            GL11.glStencilFunc(GL11.GL_ALWAYS,1,0xFF)
            GL11.glStencilOp(GL11.GL_KEEP,GL11.GL_KEEP,GL11.GL_REPLACE)
            GlStateManager._colorMask(false,false,false,false)
            GlStateManager._disableDepthTest()
            GlStateManager._depthMask(false)
            GlStateManager._disableCull()
            ClipPipeline.drawMask(polygon,intArrayOf(0,0,gpu.width,gpu.height),gpu.height)
            GL11.glStencilMask(0x00)
            GL11.glStencilFunc(GL11.GL_EQUAL,1,0xFF)
            GL11.glStencilOp(GL11.GL_KEEP,GL11.GL_KEEP,GL11.GL_KEEP)
            GlStateManager._colorMask(true,true,true,true)
            draw()
            GL11.glFinish()
            assertTrue(target.copyBack(info,gpu.sceneFramebufferId),"the reference target must copy back")
        } finally {
            target.destroy()
        }
        GL11.glFinish()
        val color = gpu.readSceneColor()
        val depthValues = gpu.readSceneDepth()
        gpu.resetManagedState()
        return color to depthValues
    }

    @Test
    fun `partial alpha backdrop is preserved outside and composited inside`() {
        val gpu = harness()
        gpu.resetManagedState()
        val backdrop = clear(200,100,50,128)
        gpu.clearScene(backdrop,1f)
        val source = rgba(255,0,0,64)
        val diamond = assertNotNull(gpu.clipQuad(20f,20f,100f,100f,rotated(60f,60f,Math.PI.toFloat() / 4f)))
        runClipped(diamond,{}) {
            val mesh = GradientMesh()
            PrimitiveEmit.quad(
                mesh,gpu.identity,
                floatArrayOf(0f,128f,0f,128f),
                floatArrayOf(0f,0f,128f,128f),
                ones,
                color(source),color(source),color(source),color(source)
            )
            gpu.draw(mesh)
        }
        gpu.finish()
        val pixels = gpu.readSceneColor()
        assertBytes(gpu.pixel(pixels,4,4),intArrayOf(100,50,25,128),"outside is the real backdrop",1)
        val expected = GradientReference.over(
            GradientReference.premultiply(source),
            GradientReference.premultiply(rgba(200,100,50,128))
        )
        assertPixel(gpu.pixel(pixels,60,60),expected,"inside composited over the real backdrop",2)
    }

    @Test
    fun `first clip mask and depth use restore caller bindings`() {
        val gpu = harness()
        gpu.resetManagedState()
        gpu.clearScene(transparent,1f)
        gpu.bindScene()
        PreciseClip.close()
        val target = assertNotNull(ClipTarget.create(gpu.sceneInfo()),"the stencil target must exist")
        val sentinelVao = GL30.glGenVertexArrays()
        val sentinelBuffer = GL15.glGenBuffers()
        val dummyProgram = gpu.dummyProgram()
        val sentinelTexture = gpu.texture(1,arrayOf(intArrayOf(1,2,3,255)))
        try {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,target.framebuffer)
            GL30.glBindVertexArray(sentinelVao)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,sentinelBuffer)
            GL20.glUseProgram(dummyProgram)
            GlStateManager._activeTexture(GL13.GL_TEXTURE1)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,sentinelTexture)
            GlStateManager._activeTexture(GL13.GL_TEXTURE0)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,sentinelTexture)
            GlStateManager._activeTexture(GL13.GL_TEXTURE1)

            val polygon = assertNotNull(gpu.clipQuad(20f,20f,100f,100f,rotated(64f,64f,0.4f)))
            ClipPipeline.drawMask(polygon,intArrayOf(0,0,gpu.width,gpu.height),gpu.height)
            assertEquals(dummyProgram,GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM),"mask program")
            assertEquals(sentinelVao,GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING),"mask vao")
            assertEquals(sentinelBuffer,GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING),"mask buffer")
            assertEquals(GL13.GL_TEXTURE1,GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE),"mask active unit")
            GlStateManager._activeTexture(GL13.GL_TEXTURE0)

            // Do not sample the target's own depth attachment while drawing into it.
            gpu.bindScene()
            GlStateManager._activeTexture(GL13.GL_TEXTURE1)
            ClipPipeline.drawDepth(target.depthTexture)
            assertEquals(dummyProgram,GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM),"depth program")
            assertEquals(sentinelVao,GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING),"depth vao")
            assertEquals(sentinelBuffer,GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING),"depth buffer")
            assertEquals(GL13.GL_TEXTURE1,GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE),"depth active unit")
            GlStateManager._activeTexture(GL13.GL_TEXTURE0)
            assertEquals(sentinelTexture,GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D),"depth unit 0 texture")
        } finally {
            PreciseClip.close()
            target.destroy()
            GlStateManager._activeTexture(GL13.GL_TEXTURE0)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,0)
            GL20.glUseProgram(0)
            GL30.glBindVertexArray(0)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,0)
            GL30.glDeleteVertexArrays(sentinelVao)
            GL15.glDeleteBuffers(sentinelBuffer)
            GL20.glDeleteProgram(dummyProgram)
            gpu.deleteTexture(sentinelTexture)
            gpu.resetManagedState()
        }
    }

    @Test
    fun `clip target creation restores a bound renderbuffer`() {
        val gpu = harness()
        gpu.resetManagedState()
        gpu.clearScene(transparent,1f)
        gpu.bindScene()
        val sentinel = GL30.glGenRenderbuffers()
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER,sentinel)
        GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER,GL30.GL_STENCIL_INDEX8,8,8)
        try {
            val target = assertNotNull(ClipTarget.create(gpu.sceneInfo()))
            try {
                assertEquals(
                    sentinel,GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING),
                    "creating the stencil attachment must not leave its renderbuffer bound"
                )
            } finally {
                target.destroy()
            }
        } finally {
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER,0)
            GL30.glDeleteRenderbuffers(sentinel)
        }
    }

    @Test
    fun `a clip scope restores the complete raster and binding state`() {
        val gpu = harness()
        gpu.resetManagedState()
        val readScene = gpu.auxScene(64)
        gpu.bindScene()
        gpu.clearScene(transparent,0.6f)
        val sentinelVao = GL30.glGenVertexArrays()
        val sentinelBuffer = GL15.glGenBuffers()
        val dummyProgram = gpu.dummyProgram()
        val sentinelTexture = gpu.texture(1,arrayOf(intArrayOf(9,8,7,255)))
        val drawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,readScene.framebuffer)
            GlStateManager._viewport(2,3,120,110)
            GlStateManager._disableScissorTest()
            GlStateManager._scissorBox(5,6,7,8)
            GlStateManager._enableDepthTest()
            GlStateManager._depthFunc(GL11.GL_GEQUAL)
            GlStateManager._depthMask(false)
            GL11.glClearDepth(0.25)
            GlStateManager._colorMask(false,true,false,true)
            GlStateManager._enableCull()
            GL11.glEnable(GL11.GL_STENCIL_TEST)
            GL20.glStencilFuncSeparate(GL11.GL_FRONT,GL11.GL_GEQUAL,3,0x7F)
            GL20.glStencilFuncSeparate(GL11.GL_BACK,GL11.GL_LEQUAL,4,0x3F)
            GL20.glStencilOpSeparate(GL11.GL_FRONT,GL11.GL_INCR,GL11.GL_DECR,GL11.GL_INVERT)
            GL20.glStencilOpSeparate(GL11.GL_BACK,GL14.GL_INCR_WRAP,GL14.GL_DECR_WRAP,GL11.GL_ZERO)
            GL20.glStencilMaskSeparate(GL11.GL_FRONT,0x1F)
            GL20.glStencilMaskSeparate(GL11.GL_BACK,0x2F)
            GL11.glClearStencil(7)
            GL30.glBindVertexArray(sentinelVao)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,sentinelBuffer)
            GL20.glUseProgram(dummyProgram)
            GlStateManager._activeTexture(GL13.GL_TEXTURE1)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,sentinelTexture)
            GlStateManager._activeTexture(GL13.GL_TEXTURE0)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,sentinelTexture)
            GlStateManager._activeTexture(GL13.GL_TEXTURE1)

            val diamond = assertNotNull(gpu.clipQuad(20f,20f,100f,100f,rotated(64f,64f,0.5f)))
            runClipped(diamond,{}) { }

            assertEquals(dummyProgram,GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM),"program")
            assertEquals(sentinelVao,GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING),"vao")
            assertEquals(sentinelBuffer,GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING),"array buffer")
            assertEquals(sentinelBuffer,GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING),"array buffer")
            assertEquals(GL13.GL_TEXTURE1,GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE),"active texture")
            GlStateManager._activeTexture(GL13.GL_TEXTURE0)
            assertEquals(sentinelTexture,GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D),"texture unit 0")
            assertTrue(GL11.glIsEnabled(GL11.GL_STENCIL_TEST),"stencil test")
            assertEquals(GL11.GL_GEQUAL,GL11.glGetInteger(GL11.GL_STENCIL_FUNC),"front stencil func")
            assertEquals(3,GL11.glGetInteger(GL11.GL_STENCIL_REF),"front stencil ref")
            assertEquals(0x7F,GL11.glGetInteger(GL11.GL_STENCIL_VALUE_MASK),"front stencil value mask")
            assertEquals(GL11.GL_LEQUAL,GL11.glGetInteger(GL20.GL_STENCIL_BACK_FUNC),"back stencil func")
            assertEquals(4,GL11.glGetInteger(GL20.GL_STENCIL_BACK_REF),"back stencil ref")
            assertEquals(0x3F,GL11.glGetInteger(GL20.GL_STENCIL_BACK_VALUE_MASK),"back stencil value mask")
            assertEquals(GL11.GL_INCR,GL11.glGetInteger(GL11.GL_STENCIL_FAIL),"front fail op")
            assertEquals(GL11.GL_DECR,GL11.glGetInteger(GL11.GL_STENCIL_PASS_DEPTH_FAIL),"front depth fail op")
            assertEquals(GL11.GL_INVERT,GL11.glGetInteger(GL11.GL_STENCIL_PASS_DEPTH_PASS),"front pass op")
            assertEquals(GL14.GL_INCR_WRAP,GL11.glGetInteger(GL20.GL_STENCIL_BACK_FAIL),"back fail op")
            assertEquals(GL14.GL_DECR_WRAP,GL11.glGetInteger(GL20.GL_STENCIL_BACK_PASS_DEPTH_FAIL),"back depth fail op")
            assertEquals(GL11.GL_ZERO,GL11.glGetInteger(GL20.GL_STENCIL_BACK_PASS_DEPTH_PASS),"back pass op")
            assertEquals(0x1F,GL11.glGetInteger(GL11.GL_STENCIL_WRITEMASK),"front write mask")
            assertEquals(0x2F,GL11.glGetInteger(GL20.GL_STENCIL_BACK_WRITEMASK),"back write mask")
            assertEquals(7,GL11.glGetInteger(GL11.GL_STENCIL_CLEAR_VALUE),"stencil clear")
            assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST),"depth test")
            assertEquals(GL11.GL_GEQUAL,GL11.glGetInteger(GL11.GL_DEPTH_FUNC),"depth func")
            assertFalse(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK),"depth mask")
            assertEquals(0.25,GL11.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE),1e-9,"depth clear")
            assertFalse(GL11.glGetBoolean(GL11.GL_COLOR_WRITEMASK),"red color mask")
            assertTrue(GL11.glIsEnabled(GL11.GL_CULL_FACE),"cull")
            assertFalse(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST),"scissor test")
            val intBuffer = BufferUtils.createIntBuffer(4)
            val box = IntArray(4)
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX,intBuffer)
            intBuffer.get(box)
            assertTrue(box.contentEquals(intArrayOf(5,6,7,8)),"disabled scissor box: ${box.toList()}")
            intBuffer.clear()
            val viewport = IntArray(4)
            GL11.glGetIntegerv(GL11.GL_VIEWPORT,intBuffer)
            intBuffer.get(viewport)
            assertTrue(viewport.contentEquals(intArrayOf(2,3,120,110)),"viewport: ${viewport.toList()}")
            assertEquals(drawFbo,GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),"draw fbo")
            assertEquals(readScene.framebuffer,GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING),"read fbo")
        } finally {
            GL13.glActiveTexture(GL13.GL_TEXTURE0)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,0)
            GL20.glUseProgram(0)
            GL30.glBindVertexArray(0)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,0)
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,0)
            GL30.glDeleteVertexArrays(sentinelVao)
            GL15.glDeleteBuffers(sentinelBuffer)
            GL20.glDeleteProgram(dummyProgram)
            gpu.deleteTexture(sentinelTexture)
            gpu.resetManagedState()
        }
    }

    @Test
    fun `consecutive outer scopes and a different destination reuse or resize safely`() {
        val gpu = harness()
        gpu.resetManagedState()
        gpu.clearScene(transparent,1f)
        val first = assertNotNull(gpu.clipQuad(20f,20f,100f,100f,rotated(64f,64f,0.5f)))
        var firstTarget: ClipTarget? = null
        runClipped(first,{}) {
            firstTarget = assertNotNull(PreciseClip.activeTarget)
            gpu.drawNativeQuad(0f,0f,128f,128f,f(255,0,0,255))
        }
        assertNull(PreciseClip.activeTarget,"the retained target is not active between scopes")
        gpu.clearScene(transparent,1f)
        val second = assertNotNull(gpu.clipQuad(10f,10f,90f,90f,rotated(64f,64f,-0.4f)))
        runClipped(second,{}) {
            assertSame(firstTarget,assertNotNull(PreciseClip.activeTarget),"retain storage across outer scopes")
            gpu.drawNativeQuad(0f,0f,128f,128f,f(0,255,0,255))
        }
        gpu.finish()
        var pixels = gpu.readSceneColor()
        assertBytes(gpu.pixel(pixels,64,64),intArrayOf(0,255,0,255),"second consecutive scope",2)
        assertBytes(gpu.pixel(pixels,4,4),intArrayOf(0,0,0,0),"outside the second scope",0)

        val small = gpu.auxScene(64)
        gpu.clearAux(small,transparent,1f)
        val axis = assertNotNull(gpu.clipQuad(8f,8f,56f,56f,size=64))
        runClipped(axis,{}) {
            gpu.drawNativeQuad(0f,0f,64f,64f,f(0,0,255,255),mvp=gpu.orthoFor(64))
        }
        gpu.finish()
        pixels = gpu.readAuxColor(small)
        assertBytes(gpu.auxPixel(pixels,small,32,32),intArrayOf(0,0,255,255),"axis scope on 64px destination",2)
        assertBytes(gpu.auxPixel(pixels,small,4,4),intArrayOf(0,0,0,0),"outside the 64px scissor",0)
        assertBytes(gpu.auxPixel(pixels,small,32,60),intArrayOf(0,0,0,0),"bottom is scissored with the live height",0)

        gpu.clearAux(small,transparent,1f)
        val smallPolygon = assertNotNull(gpu.clipQuad(8f,8f,56f,56f,rotated(32f,32f,0.4f),size=64))
        runClipped(smallPolygon,{}) {
            assertEquals(64,assertNotNull(PreciseClip.activeTarget).width,"target recreated for the smaller destination")
            gpu.drawNativeQuad(0f,0f,64f,64f,f(255,0,0,255),mvp=gpu.orthoFor(64))
        }
        gpu.clearScene(transparent,1f)
        val largeAgain = assertNotNull(gpu.clipQuad(12f,12f,116f,116f,rotated(64f,64f,0.2f)))
        runClipped(largeAgain,{}) {
            assertEquals(128,assertNotNull(PreciseClip.activeTarget).width,"target recreated for the 128px destination")
            gpu.drawNativeQuad(0f,0f,128f,128f,f(255,255,0,255))
        }
        gpu.finish()
        pixels = gpu.readSceneColor()
        assertBytes(gpu.pixel(pixels,64,64),intArrayOf(255,255,0,255),"resized target works",2)
    }

    @Test
    fun `color and depth outside a clip survive every destination depth format`() {
        val gpu = harness()
        val formats = arrayOf(
            Triple("D24",0x81A6,GL11.GL_UNSIGNED_INT),
            Triple("D32F",0x8CAC,GL11.GL_FLOAT),
            Triple("unsized",GL11.GL_DEPTH_COMPONENT,GL11.GL_FLOAT),
        )
        val backdrop = clear(200,100,50,128)
        val red = f(255,0,0,255)
        val blue = f(0,0,255,255)
        for((name,internal,type) in formats) {
            gpu.resetManagedState()
            val scene = gpu.auxScene(96,internal,GL11.GL_DEPTH_COMPONENT,type)
            gpu.clearAux(scene,backdrop,0.7f)
            // Prior content, including depth, must be seeded into the temporary target and copied
            // back untouched where the clip does not draw.
            gpu.drawNativeQuad(70f,70f,92f,92f,blue,true,mvp=gpu.orthoFor(96))
            val diamond = assertNotNull(gpu.clipQuad(8f,8f,88f,88f,rotated(48f,48f,0.5f),size=96),name)
            runClipped(diamond,{}) {
                gpu.drawNativeQuad(0f,0f,96f,96f,red,true,mvp=gpu.orthoFor(96))
            }
            gpu.finish()
            val pixels = gpu.readAuxColor(scene)
            val depth = gpu.readAuxDepth(scene)
            assertBytes(gpu.auxPixel(pixels,scene,4,4),intArrayOf(100,50,25,128),"$name outside colour",1)
            assertEquals(0.7f,gpu.auxDepth(scene,depth,4,4),2e-3f,"$name outside depth")
            assertBytes(gpu.auxPixel(pixels,scene,48,48),intArrayOf(255,0,0,255),"$name inside colour",2)
            assertEquals(0.5f,gpu.auxDepth(scene,depth,48,48),2e-3f,"$name inside depth")
            assertBytes(gpu.auxPixel(pixels,scene,80,80),intArrayOf(0,0,255,255),"$name prior colour",2)
            assertEquals(0.5f,gpu.auxDepth(scene,depth,80,80),2e-3f,"$name prior depth")
            assertNull(PreciseClip.lastFailure,"$name must not fail closed: ${PreciseClip.lastFailure}")
        }
    }

    @Test
    fun `shader depth copy is exact and ignores a nondefault compare mode`() {
        val gpu = harness()
        gpu.resetManagedState()
        val source = gpu.auxScene(96)
        val destination = gpu.auxScene(96)
        gpu.clearAux(source,transparent,0.35f)
        gpu.clearAux(destination,clear(10,20,30,255),0.9f)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,source.depth)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_LINEAR)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S,GL11.GL_REPEAT)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,GL11.GL_REPEAT)
        GL14.glTexParameteri(GL11.GL_TEXTURE_2D,GL14.GL_TEXTURE_COMPARE_MODE,GL14.GL_COMPARE_R_TO_TEXTURE)
        GL14.glTexParameteri(GL11.GL_TEXTURE_2D,GL14.GL_TEXTURE_COMPARE_FUNC,GL11.GL_LEQUAL)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,0)
        try {
            gpu.bindAux(destination)
            GlStateManager._disableScissorTest()
            GlStateManager._disableDepthTest()
            GlStateManager._enableDepthTest()
            GlStateManager._depthFunc(GL11.GL_ALWAYS)
            GlStateManager._depthMask(true)
            GlStateManager._colorMask(false,false,false,false)
            GL11.glDisable(GL11.GL_STENCIL_TEST)
            GlStateManager._disableCull()
            ClipPipeline.drawDepth(source.depth)
            GL11.glFinish()
            val depth = gpu.readAuxDepth(destination)
            assertEquals(0.35f,gpu.auxDepth(destination,depth,10,10),2e-3f,"copied depth texel")
            assertEquals(0.35f,gpu.auxDepth(destination,depth,90,85),2e-3f,"copied depth texel 2")
            val color = gpu.readAuxColor(destination)
            assertBytes(gpu.auxPixel(color,destination,10,10),intArrayOf(10,20,30,255),"depth copy must not tint",1)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,source.depth)
            assertEquals(GL11.GL_LINEAR,GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER),"min filter preserved")
            assertEquals(GL11.GL_REPEAT,GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S),"wrap preserved")
            assertEquals(
                GL14.GL_COMPARE_R_TO_TEXTURE,
                GL14.glGetTexParameteri(GL11.GL_TEXTURE_2D,GL14.GL_TEXTURE_COMPARE_MODE),
                "compare mode preserved"
            )
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,0)
        } finally {
            glResetTextureDepthState(source.depth)
            gpu.resetManagedState()
        }
    }

    @Test
    fun `diagnostic replay preserves clip state and clips both replays`() {
        val gpu = harness()
        gpu.resetManagedState()
        gpu.clearScene(transparent,1f)
        val diamond = assertNotNull(gpu.clipQuad(20f,20f,100f,100f,rotated(64f,64f,0.5f)))
        val verifier = ReplayVerifier()
        try {
            runClipped(diamond,{}) {
                verifier.beginFrame()
                verifier.compare { gpu.drawNativeQuad(0f,0f,128f,128f,f(255,0,0,255)) }
                verifier.endFrame()
                // The verifier's copy-back changes depth/stencil/masks and culling. The mask must
                // still suppress pixels outside the polygon for the draw that follows it.
                gpu.drawNativeQuad(0f,0f,128f,128f,f(0,0,255,255))
            }
        } finally {
            verifier.close()
        }
        gpu.finish()
        val pixels = gpu.readSceneColor()
        assertBytes(gpu.pixel(pixels,64,64),intArrayOf(0,0,255,255),"draw after replay stays clipped",2)
        assertBytes(gpu.pixel(pixels,4,4),intArrayOf(0,0,0,0),"outside stays clipped after replay",0)
    }

    @Test
    fun `runClipped keeps the block exception when the exit flush also fails`() {
        val gpu = harness()
        gpu.resetManagedState()
        gpu.clearScene(transparent,1f)
        val diamond = assertNotNull(gpu.clipQuad(20f,20f,100f,100f,rotated(64f,64f,0.5f)))
        val blockError = IllegalStateException("block failed")
        val flushError = IllegalArgumentException("exit flush failed")
        var flushes = 0
        val thrown = assertFailsWith<IllegalStateException> {
            runClipped(diamond,{
                flushes++
                if(flushes == 2) throw flushError
            }) {
                throw blockError
            }
        }
        assertEquals(blockError,thrown,"the block exception must not be replaced")
        assertEquals(1,thrown.suppressed.size,"the cleanup failure is attached, not thrown instead")
        assertEquals(flushError,thrown.suppressed[0])
        assertEquals(0,PreciseClip.depth,"restoration still ran")
    }

    // ---- helpers -------------------------------------------------------------------------

    private fun glResetTextureDepthState(texture: Int) {
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,texture)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S,GL11.GL_CLAMP)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,GL11.GL_CLAMP)
        GL14.glTexParameteri(GL11.GL_TEXTURE_2D,GL14.GL_TEXTURE_COMPARE_MODE,GL11.GL_NONE)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,0)
    }

    private fun quadMesh(gpu: GpuHarness, rect: FloatArray, corners: Array<FloatArray>): GradientMesh {
        val mesh = GradientMesh()
        PrimitiveEmit.quad(
            mesh,gpu.identity,cornerXs(rect),cornerYs(rect),ones,
            color(corners[0]),color(corners[1]),color(corners[2]),color(corners[3])
        )
        return mesh
    }

    /**
     * Renders a quad whose corners went through the production [PrimitiveGeometry] projection
     * and checks the original-local bilinear field at interior pixel centres.
     */
    private fun checkQuadLocal(
        gpu: GpuHarness,
        perspective: ProjectiveTransform,
        pose: Matrix4f,
        inverse: (Float,Float) -> FloatArray,
        texture: Int?,
        label: String,
    ) {
        val rect = nestedRect
        val corners = nestedCorners
        val xs = FloatArray(4)
        val ys = FloatArray(4)
        val ws = FloatArray(4)
        assertTrue(
            PrimitiveGeometry.projectQuad(rect[0],rect[1],rect[2],rect[3],pose,perspective,xs,ys,ws),
            "$label: a positive-w quad must project"
        )
        val mesh = GradientMesh()
        if(texture == null) {
            PrimitiveEmit.quad(mesh,gpu.identity,xs,ys,ws,
                color(corners[0]),color(corners[1]),color(corners[2]),color(corners[3]))
        } else {
            PrimitiveEmit.texturedQuad(mesh,gpu.identity,xs,ys,ws,0f,1f,0f,1f,
                color(corners[0]),color(corners[1]),color(corners[2]),color(corners[3]))
        }
        val pixels = gpu.render(transparent) { gpu.draw(mesh,texture ?: 0) }
        var checked = 0
        for((localX,localY) in nestedQuadSamples) {
            val screen = projectScreen(perspective,pose,localX,localY)
            val x = (screen[0] - 0.5f).roundToInt().coerceIn(0,gpu.width - 1)
            val y = (screen[1] - 0.5f).roundToInt().coerceIn(0,gpu.height - 1)
            val local = inverse(x + 0.5f,y + 0.5f)
            val u = (local[0] - rect[0]) / (rect[2] - rect[0])
            val v = (local[1] - rect[1]) / (rect[3] - rect[1])
            if(u < 0f || u > 1f || v < 0f || v > 1f) continue
            checked++
            val expected = GradientReference.bilinear(corners[0],corners[1],corners[2],corners[3],u,v)
            assertPixel(gpu.pixel(pixels,x,y),expected,"$label at $x,$y",2)
        }
        assertTrue(checked >= 3,"$label: only $checked nested quad samples landed inside the surface")
    }

    /** The triangle counterpart of [checkQuadLocal], through the production triangle emitter. */
    private fun checkTriangleLocal(
        gpu: GpuHarness,
        perspective: ProjectiveTransform,
        pose: Matrix4f,
        inverse: (Float,Float) -> FloatArray,
        textured: Boolean,
        texture: Int,
        label: String,
    ) {
        val rect = nestedRect
        val localTriangle = floatArrayOf(rect[0],rect[1], rect[2],rect[1], rect[0],rect[3])
        val vertices = MeasureArray(if(textured) 12 else 6)
        for(i in 0 until 3) {
            val x = localTriangle[i * 2]
            val y = localTriangle[i * 2 + 1]
            vertices[i * (if(textured) 4 else 2)] = x.px
            vertices[i * (if(textured) 4 else 2) + 1] = y.px
            if(textured) {
                vertices[i * 4 + 2] = (i * 0.25f).px
                vertices[i * 4 + 3] = (0.75f - i * 0.25f).px
            }
        }
        val colors = ColorArray(3)
        colors[0] = Color(255,0,0,255)
        colors[1] = Color(0,255,0,255)
        colors[2] = Color(0,0,255,128)
        val mesh = GradientMesh()
        assertTrue(
            PrimitiveEmit.triangles(mesh,pose,vertices,colors,textured,1f,1f,perspective),
            "$label: a positive-w list must project"
        )
        val pixels = gpu.render(transparent) { gpu.draw(mesh,texture) }
        var checked = 0
        for((localX,localY) in nestedTriangleSamples) {
            val screen = projectScreen(perspective,pose,localX,localY)
            val x = (screen[0] - 0.5f).roundToInt().coerceIn(0,gpu.width - 1)
            val y = (screen[1] - 0.5f).roundToInt().coerceIn(0,gpu.height - 1)
            val local = inverse(x + 0.5f,y + 0.5f)
            val weights = barycentric(localTriangle,local[0],local[1])
            if(weights.any { it < -0.01f }) continue
            checked++
            val premultiplied = arrayOf(
                GradientReference.premultiply(rgba(255,0,0,255)),
                GradientReference.premultiply(rgba(0,255,0,255)),
                GradientReference.premultiply(rgba(0,0,255,128)),
            )
            var expected = FloatArray(4) { channel ->
                premultiplied[0][channel] * weights[0] +
                    premultiplied[1][channel] * weights[1] +
                    premultiplied[2][channel] * weights[2]
            }
            if(textured) expected = GradientReference.textured(expected,rgba(255,255,255,255))
            assertPixel(gpu.pixel(pixels,x,y),expected,"$label at $x,$y",2)
        }
        assertTrue(checked >= 3,"$label: only $checked nested triangle samples landed inside the surface")
    }

    private fun projectScreen(perspective: ProjectiveTransform, pose: Matrix4f, x: Float, y: Float): FloatArray {
        val point = FloatArray(3)
        assertTrue(perspective.project(x,y,point),"a nested sample must stay in front of the eye")
        return floatArrayOf(
            pose.m00() * point[0] + pose.m10() * point[1] + pose.m30(),
            pose.m01() * point[0] + pose.m11() * point[1] + pose.m31(),
        )
    }

    /** Inverse of `projective(affine(x))` for [nestedPerspective]/[nestedAffine]. */
    private fun inverseProjectiveThenAffine(x: Float, y: Float): FloatArray {
        val denominator = 1f - NESTED_PERSISTENCE * x
        return floatArrayOf(
            (x / denominator - NESTED_SHIFT_X) / NESTED_SCALE,
            (y / denominator - NESTED_SHIFT_Y) / NESTED_SCALE,
        )
    }

    /** Inverse of `affine(projective(x))` for [nestedPerspective]/[nestedAffine]. */
    private fun inverseAffineThenProjective(x: Float, y: Float): FloatArray {
        val px = (x - NESTED_SHIFT_X) / NESTED_SCALE
        val py = (y - NESTED_SHIFT_Y) / NESTED_SCALE
        val denominator = 1f - NESTED_PERSISTENCE * px
        return floatArrayOf(px / denominator, py / denominator)
    }

    private fun color(rgba: FloatArray): Color = Color(
        GradientReference.toByte(rgba[0]),
        GradientReference.toByte(rgba[1]),
        GradientReference.toByte(rgba[2]),
        GradientReference.toByte(rgba[3])
    )

    private fun cornerXs(rect: FloatArray) = floatArrayOf(rect[0],rect[2],rect[0],rect[2])

    private fun cornerYs(rect: FloatArray) = floatArrayOf(rect[1],rect[1],rect[3],rect[3])

    private fun local(rect: FloatArray, x: Int, y: Int): FloatArray = floatArrayOf(
        (x + 0.5f - rect[0]) / (rect[2] - rect[0]),
        (y + 0.5f - rect[1]) / (rect[3] - rect[1])
    )

    private fun rgba(r: Int, g: Int, b: Int, a: Int) = GradientReference.rgba(r,g,b,a)

    private fun clear(r: Int, g: Int, b: Int, a: Int) = intArrayOf(r,g,b,a)

    private fun f(r: Int, g: Int, b: Int, a: Int) =
        floatArrayOf(r / 255f,g / 255f,b / 255f,a / 255f)

    private fun rotated(centerX: Float, centerY: Float, angle: Float) =
        Matrix4f().translate(centerX,centerY,0f).rotateZ(angle).translate(-centerX,-centerY,0f)

    private fun depthAt(gpu: GpuHarness, depth: FloatArray, x: Int, y: Int): Float =
        depth[(gpu.height - 1 - y) * gpu.width + x]

    private fun assertQuadPixel(
        gpu: GpuHarness,
        pixels: IntArray,
        rect: FloatArray,
        corners: Array<FloatArray>,
        x: Int,
        y: Int,
        label: String,
    ) {
        val uv = local(rect,x,y)
        val expected = GradientReference.bilinear(corners[0],corners[1],corners[2],corners[3],uv[0],uv[1])
        assertPixel(gpu.pixel(pixels,x,y),expected,"$label at $x,$y")
    }

    private fun assertPixel(actual: IntArray, expected: FloatArray, label: String, tolerance: Int = 2) {
        val bytes = IntArray(4) { GradientReference.toByte(expected[it]) }
        assertBytes(actual,bytes,label,tolerance)
    }

    private fun assertBytes(actual: IntArray, expected: IntArray, label: String, tolerance: Int) {
        for(channel in 0..3) {
            assertTrue(
                abs(actual[channel] - expected[channel]) <= tolerance,
                "$label: channel $channel expected ${expected[channel]} but was ${actual[channel]} (${actual.toList()})"
            )
        }
    }

    private fun barycentric(triangle: FloatArray, x: Float, y: Float): FloatArray {
        val ax = triangle[0]; val ay = triangle[1]
        val bx = triangle[2]; val by = triangle[3]
        val cx = triangle[4]; val cy = triangle[5]
        val denominator = (by - cy) * (ax - cx) + (cx - bx) * (ay - cy)
        val wa = ((by - cy) * (x - cx) + (cx - bx) * (y - cy)) / denominator
        val wb = ((cy - ay) * (x - cx) + (ax - cx) * (y - cy)) / denominator
        return floatArrayOf(wa,wb,1f - wa - wb)
    }

    /** Nearest-neighbour texel lookup used by the independent reference. */
    private fun texel(texels: Array<IntArray>, size: Int, u: Float, v: Float, repeat: Boolean): FloatArray {
        var tx = floor(u * size).toInt()
        var ty = floor(v * size).toInt()
        tx = if(repeat) Math.floorMod(tx,size) else tx.coerceIn(0,size - 1)
        ty = if(repeat) Math.floorMod(ty,size) else ty.coerceIn(0,size - 1)
        val packed = texels[ty * size + tx]
        return rgba(packed[0],packed[1],packed[2],packed[3])
    }

    private companion object {
        val transparent = intArrayOf(0,0,0,0)
        val ones = floatArrayOf(1f,1f,1f,1f)

        /** `projective` is `px = x / (1 + 0.002 x)`; `affine` is scale 0.8 then shift (6, 4). */
        const val NESTED_PERSISTENCE = 0.002f
        const val NESTED_SCALE = 0.8f
        const val NESTED_SHIFT_X = 6f
        const val NESTED_SHIFT_Y = 4f
        val nestedPerspective = ProjectiveTransform(1f,0f,0f, 0f,1f,0f, NESTED_PERSISTENCE,0f,1f)
        val nestedAffine = ProjectiveTransform(
            NESTED_SCALE,0f,NESTED_SHIFT_X,
            0f,NESTED_SCALE,NESTED_SHIFT_Y,
            0f,0f,1f,
        )
        val nestedRect = floatArrayOf(20f,20f,100f,100f)
        val nestedCorners = arrayOf(
            GradientReference.rgba(255,255,255,255),
            GradientReference.rgba(255,0,0,255),
            GradientReference.rgba(0,0,0,255),
            GradientReference.rgba(0,0,255,0),
        )
        val nestedQuadSamples = arrayOf(35f to 35f, 60f to 45f, 45f to 65f, 70f to 60f, 30f to 70f)
        val nestedTriangleSamples = arrayOf(30f to 30f, 55f to 35f, 35f to 55f, 45f to 45f)
        var harness: GpuHarness? = null

        @JvmStatic
        @AfterAll
        fun closeContext() {
            harness?.close()
            harness = null
        }

        @Synchronized
        fun harness(): GpuHarness {
            harness?.let { return it }
            val created = GpuHarness()
            harness = created
            return created
        }
    }
}

/**
 * The hidden GLFW context and the offscreen framebuffer every GPU case draws into.
 *
 * GLFW is initialised with `GLFW_VISIBLE = GLFW_FALSE` before `glfwCreateWindow`, and the window
 * is never shown. Any failure to create the context is thrown with the driver's error text: a
 * missing context must fail the check, not skip it.
 */
private class GpuHarness {
    val width = 128
    val height = 128
    val identity = Matrix4f()
    private val window: Long
    private val framebuffer: Int
    private val color: Int
    private val ortho: Matrix4f
    private val readBuffer: ByteBuffer

    /** A destination shaped like the game's main target: RGBA8 plus a depth texture, no stencil. */
    private var sceneFramebuffer = 0
    private var sceneColor = 0
    private var sceneDepth = 0
    private var sceneColorBuffer: ByteBuffer? = null
    private var sceneDepthBuffer: FloatBuffer? = null

    /** An independent destination used to prove target reuse/resize and depth-format handling. */
    class AuxScene(val size: Int, val framebuffer: Int, val color: Int, val depth: Int)

    private val auxScenes = ArrayList<AuxScene>()

    /** An independent position/colour program, the shape of vanilla's GUI shader. */
    private var nativeProgram = 0
    private var nativeArray = 0
    private var nativeBuffer = 0
    private var nativeMvp = -1

    init {
        if(!GLFW.glfwInit()) throw AssertionError("GLFW could not initialise: ${glfwError()}")
        GLFW.glfwDefaultWindowHints()
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE,GLFW.GLFW_FALSE)
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR,3)
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR,2)
        GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE,GLFW.GLFW_OPENGL_CORE_PROFILE)
        GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_FORWARD_COMPAT,GLFW.GLFW_TRUE)
        val created = GLFW.glfwCreateWindow(16,16,"kotlinmcui gradient conformance",0L,0L)
        if(created == 0L) throw AssertionError("GLFW could not create a hidden window: ${glfwError()}")
        window = created
        GLFW.glfwMakeContextCurrent(window)
        GL.createCapabilities()
        if(!GL.getCapabilities().OpenGL32) throw AssertionError("OpenGL 3.2 is required: ${GL11.glGetString(GL11.GL_VERSION)}")
        // Precise clipping uses GlStateManager for raster state that native draws share with it;
        // its methods assert the render thread, which a bare GLFW context has not declared yet.
        if(!RenderSystem.isOnRenderThread()) RenderSystem.initRenderThread()
        println(
            "GRADIENT GPU CONTEXT vendor=${GL11.glGetString(GL11.GL_VENDOR)} " +
                "renderer=${GL11.glGetString(GL11.GL_RENDERER)} version=${GL11.glGetString(GL11.GL_VERSION)}"
        )

        color = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,color)
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA8,width,height,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,null as ByteBuffer?)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,0)

        framebuffer = GL30.glGenFramebuffers()
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,framebuffer)
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT0,GL11.GL_TEXTURE_2D,color,0)
        val status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)
        check(status == GL30.GL_FRAMEBUFFER_COMPLETE) { "the gradient framebuffer is incomplete: 0x${Integer.toHexString(status)}" }
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,0)

        ortho = Matrix4f().setOrtho(0f,width.toFloat(),height.toFloat(),0f,-1f,1f)
        readBuffer = BufferUtils.createByteBuffer(width * height * 4)
    }

    /**
     * Clears to [clear] (straight RGBA bytes) and returns a copy of the framebuffer contents.
     *
     * The copy matters: several cases compare two renders, and the read buffer is reused.
     */
    fun render(clear: IntArray, draw: () -> Unit): IntArray {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,framebuffer)
        GL11.glViewport(0,0,width,height)
        GL11.glDisable(GL11.GL_SCISSOR_TEST)
        // The framebuffer stores premultiplied values, so a straight backdrop with alpha < 1 has
        // to be premultiplied before glClearColor writes it: clearing with (200,100,50,128)
        // writes (100,50,25,128), not (200,100,50,128).
        val alpha = clear[3] / 255f
        GL11.glClearColor(clear[0] / 255f * alpha,clear[1] / 255f * alpha,clear[2] / 255f * alpha,alpha)
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT)
        draw()
        GL11.glFinish()
        readBuffer.clear()
        GL11.glReadPixels(0,0,width,height,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,readBuffer)
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,0)
        return IntArray(width * height * 4) { readBuffer.get(it).toInt() and 255 }
    }

    fun draw(mesh: GradientMesh, texture: Int = 0, modulator: FloatArray = whiteModulator) {
        GradientPipeline.draw(ortho,mesh,texture,modulator)
    }

    private val whiteModulator = floatArrayOf(1f,1f,1f,1f)

    fun texturedQuad(
        rect: FloatArray,
        u0: Float,
        u1: Float,
        v0: Float,
        v1: Float,
        corners: Array<FloatArray>,
    ): GradientMesh {
        val mesh = GradientMesh()
        PrimitiveEmit.texturedQuad(
            mesh,identity,
            floatArrayOf(rect[0],rect[2],rect[0],rect[2]),
            floatArrayOf(rect[1],rect[1],rect[3],rect[3]),
            floatArrayOf(1f,1f,1f,1f),
            u0,u1,v0,v1,
            Color(GradientReference.toByte(corners[0][0]),GradientReference.toByte(corners[0][1]),
                GradientReference.toByte(corners[0][2]),GradientReference.toByte(corners[0][3])),
            Color(GradientReference.toByte(corners[1][0]),GradientReference.toByte(corners[1][1]),
                GradientReference.toByte(corners[1][2]),GradientReference.toByte(corners[1][3])),
            Color(GradientReference.toByte(corners[2][0]),GradientReference.toByte(corners[2][1]),
                GradientReference.toByte(corners[2][2]),GradientReference.toByte(corners[2][3])),
            Color(GradientReference.toByte(corners[3][0]),GradientReference.toByte(corners[3][1]),
                GradientReference.toByte(corners[3][2]),GradientReference.toByte(corners[3][3])),
        )
        return mesh
    }

    /** Reads a pixel with a top-left screen origin. */
    fun pixel(buffer: IntArray, x: Int, y: Int): IntArray {
        val at = ((height - 1 - y) * width + x) * 4
        return intArrayOf(buffer[at],buffer[at + 1],buffer[at + 2],buffer[at + 3])
    }

    fun texture(size: Int, texels: Array<IntArray>): Int {
        check(texels.size == size * size) { "expected ${size * size} texels, got ${texels.size}" }
        val data = BufferUtils.createByteBuffer(size * size * 4)
        for(texel in texels) {
            data.put(texel[0].toByte())
            data.put(texel[1].toByte())
            data.put(texel[2].toByte())
            data.put(texel[3].toByte())
        }
        data.flip()
        val id = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,id)
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA8,size,size,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,data)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S,GL11.GL_REPEAT)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,GL11.GL_REPEAT)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,0)
        return id
    }

    fun deleteTexture(id: Int) {
        GL11.glDeleteTextures(id)
    }

    fun dummyProgram(): Int {
        val vertex = shader(GL20.GL_VERTEX_SHADER,"#version 150\nin vec3 p;\nvoid main(){gl_Position=vec4(p,1.0);}\n")
        val fragment = shader(GL20.GL_FRAGMENT_SHADER,"#version 150\nout vec4 c;\nvoid main(){c=vec4(1.0);}\n")
        val program = GL20.glCreateProgram()
        GL20.glAttachShader(program,vertex)
        GL20.glAttachShader(program,fragment)
        GL20.glLinkProgram(program)
        check(GL20.glGetProgrami(program,GL20.GL_LINK_STATUS) != 0) { GL20.glGetProgramInfoLog(program) }
        return program
    }

    private fun shader(type: Int, source: String): Int {
        val shader = GL20.glCreateShader(type)
        GL20.glShaderSource(shader,source)
        GL20.glCompileShader(shader)
        check(GL20.glGetShaderi(shader,GL20.GL_COMPILE_STATUS) != 0) { GL20.glGetShaderInfoLog(shader) }
        return shader
    }

    // ---- precise clip scene --------------------------------------------------------------

    /** Creates the seeded destination lazily; it is deliberately without a stencil attachment. */
    fun ensureScene() {
        if(sceneFramebuffer != 0) return
        sceneColor = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,sceneColor)
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA8,width,height,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,null as ByteBuffer?)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,0)
        sceneDepth = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,sceneDepth)
        // The same unsized depth request the game's RenderTarget uses; the driver resolves it.
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL11.GL_DEPTH_COMPONENT,width,height,0,GL11.GL_DEPTH_COMPONENT,GL11.GL_FLOAT,null as ByteBuffer?)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,0)
        sceneFramebuffer = GL30.glGenFramebuffers()
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,sceneFramebuffer)
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT0,GL11.GL_TEXTURE_2D,sceneColor,0)
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,GL11.GL_TEXTURE_2D,sceneDepth,0)
        val status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)
        check(status == GL30.GL_FRAMEBUFFER_COMPLETE) { "the clip scene framebuffer is incomplete: 0x${Integer.toHexString(status)}" }
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,0)
        sceneColorBuffer = BufferUtils.createByteBuffer(width*height*4)
        sceneDepthBuffer = BufferUtils.createFloatBuffer(width*height)
    }

    /** Binds the scene and clears it to a straight colour and a constant depth. */
    fun clearScene(clear: IntArray, depth: Float) {
        ensureScene()
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,sceneFramebuffer)
        GL11.glViewport(0,0,width,height)
        GlStateManager._disableScissorTest()
        GlStateManager._depthMask(true)
        val alpha = clear[3] / 255f
        GL11.glClearColor(clear[0] / 255f * alpha,clear[1] / 255f * alpha,clear[2] / 255f * alpha,alpha)
        GL11.glClearDepth(depth.toDouble())
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT or GL11.GL_DEPTH_BUFFER_BIT)
    }

    fun bindScene() {
        ensureScene()
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,sceneFramebuffer)
        GL11.glViewport(0,0,width,height)
    }

    fun readSceneColor(): IntArray {
        ensureScene()
        val buffer = sceneColorBuffer!!
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,sceneFramebuffer)
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT,1)
        GL11.glReadPixels(0,0,width,height,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,buffer)
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,0)
        return IntArray(width * height * 4) { buffer.get(it).toInt() and 255 }
    }

    fun readSceneDepth(): FloatArray {
        ensureScene()
        val buffer = sceneDepthBuffer!!
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,sceneFramebuffer)
        buffer.clear()
        GL11.glReadPixels(0,0,width,height,GL11.GL_DEPTH_COMPONENT,GL11.GL_FLOAT,buffer)
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,0)
        val result = FloatArray(width * height)
        buffer.clear()
        buffer.get(result)
        return result
    }

    /** The scene's resolved attachment formats, the same query the clip engine makes. */
    fun sceneInfo() = FramebufferQuery.read(sceneFramebuffer)!!

    val sceneFramebufferId get() = sceneFramebuffer

    /**
     * Creates an RGBA8 destination with a caller-chosen depth image and no stencil attachment.
     * The default is the unsized `DEPTH_COMPONENT`/`FLOAT` form Minecraft's target resolves.
     */
    fun auxScene(
        size: Int,
        depthInternal: Int = GL11.GL_DEPTH_COMPONENT,
        depthFormat: Int = GL11.GL_DEPTH_COMPONENT,
        depthType: Int = GL11.GL_FLOAT,
    ): AuxScene {
        val color = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,color)
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA8,size,size,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,null as ByteBuffer?)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST)
        val depth = GL11.glGenTextures()
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,depth)
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,depthInternal,size,size,0,depthFormat,depthType,null as ByteBuffer?)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST)
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST)
        GL11.glBindTexture(GL11.GL_TEXTURE_2D,0)
        val framebuffer = GL30.glGenFramebuffers()
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,framebuffer)
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT0,GL11.GL_TEXTURE_2D,color,0)
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,GL11.GL_TEXTURE_2D,depth,0)
        val status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER)
        check(status == GL30.GL_FRAMEBUFFER_COMPLETE) { "aux ${size}x$size framebuffer is incomplete: 0x${Integer.toHexString(status)}" }
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,0)
        val scene = AuxScene(size,framebuffer,color,depth)
        auxScenes += scene
        return scene
    }

    fun bindAux(scene: AuxScene) {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,scene.framebuffer)
        GL11.glViewport(0,0,scene.size,scene.size)
    }

    fun clearAux(scene: AuxScene, clear: IntArray, depth: Float) {
        bindAux(scene)
        GlStateManager._disableScissorTest()
        GlStateManager._depthMask(true)
        val alpha = clear[3] / 255f
        GL11.glClearColor(clear[0] / 255f * alpha,clear[1] / 255f * alpha,clear[2] / 255f * alpha,alpha)
        GL11.glClearDepth(depth.toDouble())
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT or GL11.GL_DEPTH_BUFFER_BIT)
    }

    fun readAuxColor(scene: AuxScene): IntArray {
        val buffer = BufferUtils.createByteBuffer(scene.size * scene.size * 4)
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,scene.framebuffer)
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT,1)
        GL11.glReadPixels(0,0,scene.size,scene.size,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,buffer)
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,0)
        return IntArray(scene.size * scene.size * 4) { buffer.get(it).toInt() and 255 }
    }

    fun readAuxDepth(scene: AuxScene): FloatArray {
        val buffer = BufferUtils.createFloatBuffer(scene.size * scene.size)
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,scene.framebuffer)
        GL11.glReadPixels(0,0,scene.size,scene.size,GL11.GL_DEPTH_COMPONENT,GL11.GL_FLOAT,buffer)
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,0)
        val result = FloatArray(scene.size * scene.size)
        buffer.clear()
        buffer.get(result)
        return result
    }

    fun auxPixel(buffer: IntArray, scene: AuxScene, x: Int, y: Int): IntArray {
        val at = ((scene.size - 1 - y) * scene.size + x) * 4
        return intArrayOf(buffer[at],buffer[at + 1],buffer[at + 2],buffer[at + 3])
    }

    fun auxDepth(scene: AuxScene, depth: FloatArray, x: Int, y: Int): Float =
        depth[(scene.size - 1 - y) * scene.size + x]

    fun orthoFor(size: Int): Matrix4f = Matrix4f().setOrtho(0f,size.toFloat(),size.toFloat(),0f,-1f,1f)

    /**
     * Projects a clip rect through the production helper, with the bare context's 1:1 ortho.
     *
     * The pose is the only knob a test needs: the viewport and ortho are 1:1, so a translated or
     * rotated pose is exactly the local-to-output transform a GUI scope would freeze.
     */
    fun clipQuad(
        left: Float, top: Float, right: Float, bottom: Float,
        pose: Matrix4f = identity,
        projective: ProjectiveTransform? = null,
        size: Int = width,
    ): ClipPolygon? {
        val viewport = intArrayOf(0,0,size,size)
        val quad = ClipPolygon()
        val projected = ClipGeometry.projectRect(
            left,top,right,bottom,pose,orthoFor(size),projective,viewport,size,quad
        )
        return if(projected) quad else null
    }

    /** Restores every state GlStateManager caches to the bare-context default. */
    fun resetManagedState() {
        GL11.glDisable(GL11.GL_SCISSOR_TEST)
        GlStateManager._enableScissorTest()
        GlStateManager._disableScissorTest()
        GlStateManager._enableDepthTest()
        GlStateManager._disableDepthTest()
        GlStateManager._enableCull()
        GlStateManager._disableCull()
        GlStateManager._enableBlend()
        GlStateManager._disableBlend()
        GlStateManager._depthFunc(GL11.GL_ALWAYS)
        GlStateManager._depthFunc(GL11.GL_LEQUAL)
        GlStateManager._depthMask(false)
        GlStateManager._depthMask(true)
        GlStateManager._colorMask(false,false,false,false)
        GlStateManager._colorMask(true,true,true,true)
        GL11.glDisable(GL11.GL_STENCIL_TEST)
        GL11.glStencilMask(0xFF)
        GL11.glStencilFunc(GL11.GL_ALWAYS,0,0xFF)
        GL11.glStencilOp(GL11.GL_KEEP,GL11.GL_KEEP,GL11.GL_KEEP)
        GL11.glClearStencil(0)
        GL20.glUseProgram(0)
        GL30.glBindVertexArray(0)
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,0)
        GlStateManager._activeTexture(GL13.GL_TEXTURE0)
        GlStateManager._bindTexture(0)
    }

    private fun ensureNative() {
        if(nativeProgram != 0) return
        val vertex = shader(
            GL20.GL_VERTEX_SHADER,
            "#version 150\n" +
                "in vec2 aPosition;\n" +
                "in vec4 aColor;\n" +
                "uniform mat4 uMvp;\n" +
                "out vec4 vColor;\n" +
                "void main(){ gl_Position = uMvp * vec4(aPosition, 0.0, 1.0); vColor = aColor; }\n"
        )
        val fragment = shader(
            GL20.GL_FRAGMENT_SHADER,
            "#version 150\n" +
                "in vec4 vColor;\n" +
                "out vec4 fragColor;\n" +
                "void main(){ fragColor = vColor; }\n"
        )
        nativeProgram = GL20.glCreateProgram()
        GL20.glAttachShader(nativeProgram,vertex)
        GL20.glAttachShader(nativeProgram,fragment)
        GL20.glBindAttribLocation(nativeProgram,0,"aPosition")
        GL20.glBindAttribLocation(nativeProgram,1,"aColor")
        GL20.glLinkProgram(nativeProgram)
        check(GL20.glGetProgrami(nativeProgram,GL20.GL_LINK_STATUS) != 0) { GL20.glGetProgramInfoLog(nativeProgram) }
        nativeMvp = GL20.glGetUniformLocation(nativeProgram,"uMvp")
        check(nativeMvp >= 0)
        nativeArray = GL30.glGenVertexArrays()
        nativeBuffer = GL15.glGenBuffers()
        GL30.glBindVertexArray(nativeArray)
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,nativeBuffer)
        GL20.glEnableVertexAttribArray(0)
        GL20.glVertexAttribPointer(0,2,GL11.GL_FLOAT,false,24,0L)
        GL20.glEnableVertexAttribArray(1)
        GL20.glVertexAttribPointer(1,4,GL11.GL_FLOAT,false,24,8L)
        GL30.glBindVertexArray(0)
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,0)
        GL20.glDeleteShader(vertex)
        GL20.glDeleteShader(fragment)
    }

    /**
     * Draws one axis-aligned quad through an independent position/colour program.
     *
     * It only touches depth/blend/program bindings; the stencil test an enclosing clip installed is
     * left alone, which is what makes the pixels prove the clip applies to native shaders.
     */
    fun drawNativeQuad(
        left: Float, top: Float, right: Float, bottom: Float,
        color: FloatArray,
        writeDepth: Boolean = false,
        mvp: Matrix4f = ortho,
        reverseWinding: Boolean = false,
    ) {
        ensureNative()
        if(!writeDepth) {
            GlStateManager._disableDepthTest()
            GlStateManager._depthMask(false)
        } else {
            GlStateManager._enableDepthTest()
            GlStateManager._depthFunc(GL11.GL_LEQUAL)
            GlStateManager._depthMask(true)
        }
        GlStateManager._disableBlend()
        GlStateManager._disableCull()
        GlStateManager._colorMask(true,true,true,true)
        GL20.glUseProgram(nativeProgram)
        GL30.glBindVertexArray(nativeArray)
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,nativeBuffer)
        val data = FloatArray(6 * 6)
        fun put(index: Int, x: Float, y: Float) {
            val at = index * 6
            data[at] = x; data[at + 1] = y
            data[at + 2] = color[0]; data[at + 3] = color[1]; data[at + 4] = color[2]; data[at + 5] = color[3]
        }
        put(0,left,top); put(1,right,top); put(2,left,bottom)
        put(3,right,top); put(4,right,bottom); put(5,left,bottom)
        if(reverseWinding) {
            put(0,left,top); put(1,left,bottom); put(2,right,top)
            put(3,right,top); put(4,left,bottom); put(5,right,bottom)
        }
        val buffer = BufferUtils.createFloatBuffer(36)
        buffer.put(data).flip()
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER,buffer,GL15.GL_STREAM_DRAW)
        val matrix = BufferUtils.createFloatBuffer(16)
        mvp.get(matrix)
        matrix.position(0).limit(16)
        GL20.glUniformMatrix4fv(nativeMvp,false,matrix)
        GL11.glDrawArrays(GL11.GL_TRIANGLES,0,6)
        GL20.glUseProgram(0)
        GL30.glBindVertexArray(0)
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,0)
        GlStateManager._depthMask(true)
        GlStateManager._disableDepthTest()
    }

    fun finish() {
        GL11.glFinish()
    }

    fun close() {
        // The pipelines keep static GL names; release them while this context is still current
        // and before the window (and with it the context) is destroyed.
        GradientPipeline.close()
        PreciseClip.close()
        for(scene in auxScenes) {
            GL30.glDeleteFramebuffers(scene.framebuffer)
            GL11.glDeleteTextures(scene.color)
            GL11.glDeleteTextures(scene.depth)
        }
        auxScenes.clear()
        if(sceneFramebuffer != 0) GL30.glDeleteFramebuffers(sceneFramebuffer)
        if(sceneColor != 0) GL11.glDeleteTextures(sceneColor)
        if(sceneDepth != 0) GL11.glDeleteTextures(sceneDepth)
        if(nativeProgram != 0) GL20.glDeleteProgram(nativeProgram)
        if(nativeArray != 0) GL30.glDeleteVertexArrays(nativeArray)
        if(nativeBuffer != 0) GL15.glDeleteBuffers(nativeBuffer)
        GL30.glDeleteFramebuffers(framebuffer)
        GL11.glDeleteTextures(color)
        GLFW.glfwDestroyWindow(window)
        GLFW.glfwTerminate()
    }

    private fun glfwError(): String = MemoryStack.stackPush().use { stack ->
        val description = stack.mallocPointer(1)
        val code = GLFW.glfwGetError(description)
        val text = if(description[0] == 0L) "no description" else MemoryUtil.memUTF8(description[0])
        "code $code: $text"
    }
}
