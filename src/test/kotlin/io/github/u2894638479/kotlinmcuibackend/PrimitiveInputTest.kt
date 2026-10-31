package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.image.ImageHolder
import io.github.u2894638479.kotlinmcui.image.ImageSource
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.ColorArray
import io.github.u2894638479.kotlinmcui.math.Measure
import io.github.u2894638479.kotlinmcui.math.MeasureArray
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.MutRect
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite
import net.minecraft.resources.ResourceLocation
import org.joml.Matrix4f
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Conformance for the primitive input path that the renderer actually calls.
 *
 * The tests drive [PrimitiveInput], [PrimitiveSnapshot] and [PrimitiveEmit] directly, so both the
 * validation order and the recorded vertex data are covered without a client or a GL context. What
 * they cannot cover here is rasterisation and texture binding: those need a live Minecraft client.
 */
class PrimitiveInputTest {
    private val identity = Matrix4f()

    @Test
    fun `triangle structure accepts both fixed strides and the empty no-op`() {
        PrimitiveInput.requireTriangleStructure(0,0,PrimitiveInput.XY_STRIDE)
        PrimitiveInput.requireTriangleStructure(0,0,PrimitiveInput.XYUV_STRIDE)
        PrimitiveInput.requireTriangleStructure(6,3,PrimitiveInput.XY_STRIDE)
        PrimitiveInput.requireTriangleStructure(12,3,PrimitiveInput.XYUV_STRIDE)
        // A large exact case: the quotient/remainder check must not multiply and overflow.
        PrimitiveInput.requireTriangleStructure(2_147_483_640,536_870_910,PrimitiveInput.XYUV_STRIDE)
    }

    @Test
    fun `malformed triangle structure is an argument error`() {
        // Trailing measure, missing measure, colours without vertices, and non-triangle counts.
        assertFailsWith<IllegalArgumentException> {
            PrimitiveInput.requireTriangleStructure(8,3,PrimitiveInput.XY_STRIDE)
        }
        assertFailsWith<IllegalArgumentException> {
            PrimitiveInput.requireTriangleStructure(4,3,PrimitiveInput.XY_STRIDE)
        }
        assertFailsWith<IllegalArgumentException> {
            PrimitiveInput.requireTriangleStructure(0,3,PrimitiveInput.XY_STRIDE)
        }
        assertFailsWith<IllegalArgumentException> {
            PrimitiveInput.requireTriangleStructure(6,4,PrimitiveInput.XY_STRIDE)
        }
        // The textured overload reads four measures, so the same colour count needs a longer array.
        assertFailsWith<IllegalArgumentException> {
            PrimitiveInput.requireTriangleStructure(6,3,PrimitiveInput.XYUV_STRIDE)
        }
        assertFailsWith<IllegalArgumentException> {
            PrimitiveInput.requireTriangleStructure(10,3,PrimitiveInput.XYUV_STRIDE)
        }
        assertFailsWith<IllegalArgumentException> {
            PrimitiveInput.requireTriangleStructure(12,2,PrimitiveInput.XYUV_STRIDE)
        }
    }

    @Test
    fun `empty image never bypasses structure checks and empty arrays stay a no-op`() {
        val empty = ImageHolder.empty
        assertNull(PrimitiveInput.textureOf(empty.source))
        assertFalse(PrimitiveSnapshot().readImage(empty))
        // Even though this image would draw nothing, the malformed list is still reported.
        assertFailsWith<IllegalArgumentException> {
            PrimitiveInput.requireTriangleStructure(8,3,PrimitiveInput.XYUV_STRIDE)
        }
        // Both arrays empty is the only legal empty triangle submission.
        PrimitiveInput.requireTriangleStructure(0,0,PrimitiveInput.XYUV_STRIDE)
        assertTrue(PrimitiveInput.measuresDrawable(MeasureArray(0),PrimitiveInput.XYUV_STRIDE))
    }

    @Test
    fun `triangle numeric preflight rejects the last vertex as well as the first`() {
        val vertices = MeasureArray(6) { (it * 10).toDouble().px }
        assertTrue(PrimitiveInput.measuresDrawable(vertices,PrimitiveInput.XY_STRIDE))
        vertices[5] = Measure.AUTO
        assertFalse(PrimitiveInput.measuresDrawable(vertices,PrimitiveInput.XY_STRIDE))
        vertices[5] = Double.NEGATIVE_INFINITY.px
        assertFalse(PrimitiveInput.measuresDrawable(vertices,PrimitiveInput.XY_STRIDE))
        vertices[5] = Double.NaN.px
        assertFalse(PrimitiveInput.measuresDrawable(vertices,PrimitiveInput.XY_STRIDE))
        vertices[5] = 1e300.px
        assertFalse(PrimitiveInput.measuresDrawable(vertices,PrimitiveInput.XY_STRIDE))
        vertices[5] = 5.px
        assertTrue(PrimitiveInput.measuresDrawable(vertices,PrimitiveInput.XY_STRIDE))

        val textured = MeasureArray(12) { (it * 2).toDouble().px }
        assertTrue(PrimitiveInput.texturedMeasuresDrawable(textured,16f,16f))
        textured[11] = Measure.AUTO
        assertFalse(PrimitiveInput.texturedMeasuresDrawable(textured,16f,16f))
        // A finite UV divided by a tiny positive nominal size must not record an infinite UV.
        val overflow = MeasureArray(4)
        overflow[2] = 1e38.px
        overflow[3] = 0.px
        assertFalse(PrimitiveInput.texturedMeasuresDrawable(overflow,1e-30f,16f))
    }

    @Test
    fun `quad snapshot survives MutRect reuse`() {
        val snapshot = PrimitiveSnapshot()
        val rect = MutRect(1.px,2.px,11.px,22.px)
        assertTrue(snapshot.readQuad(rect))
        rect.left = 100.px
        rect.top = 200.px
        rect.right = 300.px
        rect.bottom = 400.px
        assertContentEquals(floatArrayOf(1f,2f,11f,22f),snapshot.quad)
    }

    @Test
    fun `quad rejects nonpositive nonfinite and Float-overflowing edges`() {
        val snapshot = PrimitiveSnapshot()
        assertFalse(snapshot.readQuad(MutRect(0.px,0.px,0.px,10.px)))
        assertFalse(snapshot.readQuad(MutRect(0.px,0.px,-4.px,10.px)))
        assertFalse(snapshot.readQuad(MutRect(0.px,0.px,10.px,0.px)))
        assertFalse(snapshot.readQuad(MutRect(Measure.AUTO,0.px,10.px,10.px)))
        assertFalse(snapshot.readQuad(MutRect(Double.POSITIVE_INFINITY.px,0.px,10.px,10.px)))
        assertFalse(snapshot.readQuad(MutRect(0.px,0.px,1e300.px,10.px)))
        // Finite edges whose difference leaves the Float range still describe an infinite width.
        assertFalse(snapshot.readQuad(MutRect((-Float.MAX_VALUE).px,0.px,Float.MAX_VALUE.px,10.px)))
        assertTrue(snapshot.readQuad(MutRect(0.px,0.px,10.px,10.px)))
    }

    @Test
    fun `textured nominal dimensions must be finite and positive`() {
        val snapshot = PrimitiveSnapshot()
        val source = ImageSource.Resource("minecraft:textures/block/dirt.png")
        assertFalse(snapshot.readImage(ImageHolder(source,0.px,16.px)))
        assertFalse(snapshot.readImage(ImageHolder(source,16.px,-1.px)))
        assertFalse(snapshot.readImage(ImageHolder(source,Double.NaN.px,16.px)))
        assertFalse(snapshot.readImage(ImageHolder(source,Double.POSITIVE_INFINITY.px,16.px)))
        assertFalse(snapshot.readImage(ImageHolder(source,1e300.px,16.px)))
        assertTrue(snapshot.readImage(ImageHolder(source,16.px,32.px)))
        assertContentEquals(floatArrayOf(16f,32f),snapshot.size)
    }

    @Test
    fun `uv snapshot keeps legal out-of-range values unclamped and survives MutRect reuse`() {
        val snapshot = PrimitiveSnapshot()
        assertTrue(snapshot.readImage(ImageHolder(ImageSource.Resource("minecraft:textures/block/dirt.png"),10.px,20.px)))
        val uv = MutRect(-10.px,-20.px,30.px,60.px)
        assertTrue(snapshot.readUv(uv))
        assertContentEquals(floatArrayOf(-1f,-1f,3f,3f),snapshot.uv)
        uv.left = 0.px
        uv.top = 0.px
        uv.right = 10.px
        uv.bottom = 20.px
        assertContentEquals(floatArrayOf(-1f,-1f,3f,3f),snapshot.uv)
        uv.left = Measure.AUTO
        assertFalse(snapshot.readUv(uv))
    }

    @Test
    fun `rejected input leaves the previously snapshotted values untouched`() {
        val snapshot = PrimitiveSnapshot()
        assertTrue(snapshot.readQuad(MutRect(1.px,2.px,3.px,4.px)))
        assertFalse(snapshot.readQuad(MutRect(1.px,2.px,Double.NaN.px,4.px)))
        assertContentEquals(floatArrayOf(1f,2f,3f,4f),snapshot.quad)

        assertTrue(snapshot.readImage(ImageHolder(ImageSource.Resource("minecraft:textures/block/dirt.png"),8.px,8.px)))
        assertTrue(snapshot.readUv(MutRect(0.px,0.px,8.px,8.px)))
        assertFalse(snapshot.readUv(MutRect(0.px,0.px,Double.POSITIVE_INFINITY.px,8.px)))
        assertContentEquals(floatArrayOf(0f,0f,1f,1f),snapshot.uv)
    }

    @Test
    fun `resource resolution maps failures to the platform missing texture`() {
        val missing = MissingTextureAtlasSprite.getLocation()
        assertNull(PrimitiveInput.textureOf(null))
        assertNull(PrimitiveInput.textureOf(ImageHolder.empty.source))
        assertEquals(missing,PrimitiveInput.textureOf(ImageSource.Resource("not a location")))
        assertEquals(missing,PrimitiveInput.textureOf(ImageSource.Resource("minecraft:invalid path")))
        assertEquals(missing,PrimitiveInput.textureOf(ImageSource.Resource("Bad Namespace:path")))
        assertEquals(missing,PrimitiveInput.textureOf(ImageSource.LocalFile(File("image.png"))))
        assertEquals(missing,PrimitiveInput.textureOf(ImageSource.Remote("https://example.com/a.png")))
        assertEquals(missing,PrimitiveInput.textureOf(ImageSource.Resource(missing.toString())))
        assertEquals(
            ResourceLocation("minecraft","textures/gui/widgets.png"),
            PrimitiveInput.textureOf(ImageSource.Resource("minecraft:textures/gui/widgets.png"))
        )
    }

    @Test
    fun `untextured triangles record xy stride with one colour per vertex`() {
        val vertices = MeasureArray(6)
        vertices[0] = 10.px
        vertices[1] = 20.px
        vertices[2] = 30.px
        vertices[3] = 40.px
        vertices[4] = 50.px
        vertices[5] = 60.px
        val colors = ColorArray(3)
        colors[0] = Color.RED
        colors[1] = Color.GREEN
        colors[2] = Color.BLUE
        val out = Capture()
        assertTrue(PrimitiveEmit.triangles(out,identity,vertices,colors,false,0f,0f,null))
        assertEquals(3,out.vertices.size)
        assertContentEquals(floatArrayOf(10f,20f,30f,40f,50f,60f),out.vertices.flatMap { listOf(it.x,it.y) }.toFloatArray())
        assertEquals(listOf(Color.RED.rgbaInt,Color.GREEN.rgbaInt,Color.BLUE.rgbaInt),out.vertices.map { it.c0.rgbaInt })
        assertEquals(listOf(GradientMode.TRIANGLE),out.vertices.map { it.mode }.distinct())
        assertTrue(out.vertices.all { it.gradientU == 0f && it.gradientV == 0f && it.gradientW == 1f })
        assertTrue(out.vertices.all { it.textureU == 0f && it.textureV == 0f })
    }

    @Test
    fun `textured triangles record xyuv stride and survive caller reuse`() {
        val vertices = MeasureArray(12)
        vertices[0] = 1.px
        vertices[1] = 2.px
        vertices[2] = 0.px
        vertices[3] = 0.px
        vertices[4] = 3.px
        vertices[5] = 4.px
        vertices[6] = 8.px
        vertices[7] = 0.px
        vertices[8] = 5.px
        vertices[9] = 6.px
        vertices[10] = 16.px
        vertices[11] = 16.px
        val colors = ColorArray(3)
        colors[0] = Color.RED
        colors[1] = Color.GREEN
        colors[2] = Color.BLUE
        val out = Capture()
        assertTrue(PrimitiveEmit.triangles(out,identity,vertices,colors,true,16f,16f,null))
        assertEquals(3,out.vertices.size)
        assertContentEquals(floatArrayOf(1f,2f,3f,4f,5f,6f),out.vertices.flatMap { listOf(it.x,it.y) }.toFloatArray())
        assertContentEquals(floatArrayOf(0f,0f,0.5f,0f,1f,1f),out.vertices.flatMap { listOf(it.textureU,it.textureV) }.toFloatArray())
        assertEquals(listOf(Color.RED.rgbaInt,Color.GREEN.rgbaInt,Color.BLUE.rgbaInt),out.vertices.map { it.c0.rgbaInt })
        assertEquals(GradientMode.TRIANGLE_TEXTURED,out.vertices[0].mode)

        vertices[0] = 999.px
        vertices[2] = 999.px
        colors[0] = Color.WHITE
        assertEquals(1f,out.vertices[0].x)
        assertEquals(0f,out.vertices[0].textureU)
        assertEquals(Color.RED.rgbaInt,out.vertices[0].c0.rgbaInt)
    }

    @Test
    fun `quad overload records the contracted triangle split`() {
        val xs = floatArrayOf(0f,10f,0f,10f)
        val ys = floatArrayOf(0f,0f,10f,10f)
        val ws = floatArrayOf(1f,1f,1f,1f)
        val out = Capture()
        PrimitiveEmit.quad(out,identity,xs,ys,ws,Color.RED,Color.GREEN,Color.BLUE,Color.WHITE)
        assertEquals(6,out.vertices.size)
        assertContentEquals(floatArrayOf(0f,0f,10f,0f,0f,10f,10f,0f,10f,10f,0f,10f),
            out.vertices.flatMap { listOf(it.x,it.y) }.toFloatArray())
        // Every vertex carries the whole field, so the same corner list appears six times.
        assertEquals(List(6) { Color.RED.rgbaInt },out.vertices.map { it.c0.rgbaInt })
        assertEquals(List(6) { Color.GREEN.rgbaInt },out.vertices.map { it.c1.rgbaInt })
        assertEquals(List(6) { Color.BLUE.rgbaInt },out.vertices.map { it.c2.rgbaInt })
        assertEquals(List(6) { Color.WHITE.rgbaInt },out.vertices.map { it.c3.rgbaInt })
        // Every vertex repeats the same four-corner field and its own local coordinate.
        assertTrue(out.vertices.all {
            it.c0 == Color.RED && it.c1 == Color.GREEN && it.c2 == Color.BLUE && it.c3 == Color.WHITE
        })
        assertContentEquals(
            floatArrayOf(0f,0f, 1f,0f, 0f,1f, 1f,0f, 1f,1f, 0f,1f),
            out.vertices.flatMap { listOf(it.gradientU,it.gradientV) }.toFloatArray()
        )
        assertTrue(out.vertices.all { it.gradientW == 1f && it.mode == GradientMode.QUAD })
    }

    @Test
    fun `textured quad maps each uv corner and keeps the local gradient coordinate`() {
        val xs = floatArrayOf(0f,10f,0f,10f)
        val ys = floatArrayOf(0f,0f,10f,10f)
        val ws = floatArrayOf(1f,1f,1f,1f)
        val out = Capture()
        PrimitiveEmit.texturedQuad(
            out,identity,xs,ys,ws,0.25f,0.75f,0.1f,0.9f,
            Color.RED,Color.GREEN,Color.BLUE,Color.WHITE
        )
        assertEquals(6,out.vertices.size)
        assertContentEquals(floatArrayOf(0.25f,0.1f,0.75f,0.1f,0.25f,0.9f,0.75f,0.1f,0.75f,0.9f,0.25f,0.9f),
            out.vertices.flatMap { listOf(it.textureU,it.textureV) }.toFloatArray())
        assertContentEquals(
            floatArrayOf(0f,0f, 1f,0f, 0f,1f, 1f,0f, 1f,1f, 0f,1f),
            out.vertices.flatMap { listOf(it.gradientU,it.gradientV) }.toFloatArray()
        )
        assertEquals(GradientMode.QUAD_TEXTURED,out.vertices[0].mode)
    }

    /** The real emission interface: it captures exactly what the renderer would freeze. */
    private class Capture : GradientVertexSink {
        class Vertex(
            val x: Float,
            val y: Float,
            val gradientU: Float,
            val gradientV: Float,
            val gradientW: Float,
            val c0: Color,
            val c1: Color,
            val c2: Color,
            val c3: Color,
            val textureU: Float,
            val textureV: Float,
            val mode: Int,
        )

        val vertices = ArrayList<Vertex>()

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
            vertices += Vertex(x,y,gradientU,gradientV,gradientW,c0,c1,c2,c3,textureU,textureV,mode)
        }
    }
}
