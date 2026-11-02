package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.DslRootInput
import io.github.u2894638479.kotlinmcui.backend.DslRootUtils
import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.input.Key
import io.github.u2894638479.kotlinmcui.input.MouseButton
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.joml.Matrix4f
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The platform boundary: window facts become one output-pixel space for the root, input and clip.
 *
 * These cases drive the production [OutputGeometry] helper and the production [ClipGeometry]
 * projection, not a reimplementation of their formulas. They need no GL context or Minecraft client.
 */
class OutputGeometryTest {
    @Test
    fun `root scale is explicit and a resize updates scale and target together`() {
        val root = newRoot()
        // There is deliberately no implicit unit scale, even for this renderer-less root.
        assertFailsWith<IllegalStateException> { root.scale }

        assertTrue(OutputGeometry.configure(root,1600,900,2.0))
        assertEquals(2.0,root.scale)
        assertRect(root,1600.0,900.0)

        // The first frame after a resize uses the new framebuffer and the new native GUI scale.
        assertTrue(OutputGeometry.configure(root,1280,720,1.5))
        assertEquals(1.5,root.scale)
        assertRect(root,1280.0,720.0)
    }

    @Test
    fun `zero minimized and invalid-scale outputs are empty frames with no fallback`() {
        val fresh = newRoot()
        assertTrue(!OutputGeometry.configure(fresh,0,720,2.0))
        assertTrue(!OutputGeometry.configure(fresh,1280,0,2.0))
        assertTrue(!OutputGeometry.configure(fresh,-1,720,2.0))
        assertTrue(!OutputGeometry.configure(fresh,1280,720,0.0))
        assertTrue(!OutputGeometry.configure(fresh,1280,720,-2.0))
        assertTrue(!OutputGeometry.configure(fresh,1280,720,Double.NaN))
        assertTrue(!OutputGeometry.configure(fresh,1280,720,Double.POSITIVE_INFINITY))
        // None of the rejected calls installed a fabricated scale.
        assertFailsWith<IllegalStateException> { fresh.scale }

        val root = newRoot()
        assertTrue(OutputGeometry.configure(root,1024,768,2.5))
        assertTrue(!OutputGeometry.configure(root,0,0,2.5))
        assertEquals(2.5,root.scale)
        assertRect(root,1024.0,768.0)
    }

    @Test
    fun `cursor maps through the actual target and window ratios per axis`() {
        // A nonuniform ratio: 1.5 horizontally and 1.25 vertically. A single DPR would move one axis.
        val position = assertNotNull(OutputGeometry.mouse(333.25,210.0,1000,800,1500,1000))
        assertEquals(499.875,position.x.raw,1e-12)
        assertEquals(262.5,position.y.raw,1e-12)

        // The same axis-independent rule with different dimensions and a fractional result.
        val other = assertNotNull(OutputGeometry.mouse(111.5,222.25,400,300,800,450))
        assertEquals(223.0,other.x.raw,1e-12)
        assertEquals(333.375,other.y.raw,1e-12)
    }

    @Test
    fun `minimized ranges suppress cursor updates instead of fabricating a position`() {
        assertNull(OutputGeometry.mouse(10.0,20.0,0,800,1000,1000))
        assertNull(OutputGeometry.mouse(10.0,20.0,1000,0,1000,1000))
        assertNull(OutputGeometry.mouse(10.0,20.0,1000,800,0,1000))
        assertNull(OutputGeometry.mouse(10.0,20.0,1000,800,1000,0))
        assertNull(OutputGeometry.mouse(Double.NaN,20.0,1000,800,1500,1000))
    }

    @Test
    fun `a stationary raw cursor follows a changed output ratio and never resets to the origin`() {
        val cursor = OutputCursor()
        val first = assertNotNull(cursor.move(300.5,400.25,1200,800,1536,900))
        assertEquals(384.64,first.x.raw,1e-12)
        assertEquals(450.28125,first.y.raw,1e-12)
        assertEquals(300.5,cursor.rawX,0.0)
        assertEquals(400.25,cursor.rawY,0.0)

        // No new cursor callback: the output ratio changed under the stationary pointer.
        val resized = assertNotNull(cursor.resolve(1200,800,1024,600))
        assertEquals(256.42666666666668,resized.x.raw,1e-12)
        assertEquals(300.1875,resized.y.raw,1e-12)
        assertEquals(300.5,cursor.rawX,0.0,"the raw window sample is retained")
        assertEquals(resized.x.raw,cursor.mapped.x.raw,0.0)

        // A zero-sized target must not look like a move to the origin or replace the last result.
        assertNull(cursor.resolve(0,800,1024,600))
        assertNull(cursor.move(1.0,2.0,1200,800,0,600))
        assertEquals(resized.x.raw,cursor.mapped.x.raw,0.0)
        assertEquals(resized.y.raw,cursor.mapped.y.raw,0.0)
        assertEquals(1.0,cursor.rawX,0.0,"the latest raw sample is still retained")
    }

    @Test
    fun `input draw and clip share the output pixel space with fraction coordinates`() {
        val framebufferWidth = 1536
        val framebufferHeight = 900
        val windowWidth = 1200
        val windowHeight = 800
        val guiScale = 2.0

        // A fractional cursor near the middle. The ratios differ per axis (1.28 x and 1.125 y).
        val mouse = assertNotNull(
            OutputGeometry.mouse(300.5,400.25,windowWidth,windowHeight,framebufferWidth,framebufferHeight)
        )
        // A draw rect built from that pointer in root/output pixels; the clip is the same rect.
        val left = mouse.x.raw - 30.75
        val top = mouse.y.raw - 20.5
        val right = mouse.x.raw + 29.75
        val bottom = mouse.y.raw + 19.5
        assertEquals(384.64,mouse.x.raw,1e-12)
        assertEquals(450.28125,mouse.y.raw,1e-12)

        // The actual native GUI composition after GameRendererMixin cancels the native GUI scale:
        // the projection covers framebuffer/guiScale and the pose applies its inverse. Together they
        // map root coordinates one-to-one onto framebuffer pixels.
        val pose = Matrix4f().scale((1.0 / guiScale).toFloat(),(1.0 / guiScale).toFloat(),1f)
        val projection = Matrix4f().setOrtho(
            0f,
            framebufferWidth.toFloat() / guiScale.toFloat(),
            framebufferHeight.toFloat() / guiScale.toFloat(),
            0f,
            -1000f,
            21000f,
        )
        val quad = ClipPolygon()
        assertTrue(
            ClipGeometry.projectRect(
                left.toFloat(),top.toFloat(),right.toFloat(),bottom.toFloat(),
                pose,projection,null,
                intArrayOf(0,0,framebufferWidth,framebufferHeight),
                framebufferHeight,
                quad,
            )
        )

        // lt, rt, rb, lb polygon order, all still in output pixels and still fractional.
        val expected = arrayOf(
            left to top,
            right to top,
            right to bottom,
            left to bottom,
        )
        for(index in expected.indices) {
            assertTrue(kotlin.math.abs(expected[index].first - quad.xs[index]) < 1e-3f,"corner $index x")
            assertTrue(kotlin.math.abs(expected[index].second - quad.ys[index]) < 1e-3f,"corner $index y")
        }
    }

    private fun assertRect(root: DslRoot, width: Double, height: Double) {
        assertEquals(0.0,root.rect.left.raw,0.0)
        assertEquals(0.0,root.rect.top.raw,0.0)
        assertEquals(width,root.rect.right.raw,0.0)
        assertEquals(height,root.rect.bottom.raw,0.0)
    }

    private fun newRoot() = DslRoot(TestInput,null,null,TestRootUtils)

    private object TestInput : DslRootInput {
        override var mouse = Position(0.px,0.px)
            private set

        override fun isKeyDown(key: Key) = false
        override fun isMouseDown(mouse: Int) = false
        override fun isMouseDown(button: MouseButton) = false
        override fun setPreeditArea(rect: Rect) {}
    }

    private object TestRootUtils : DslRootUtils {
        override var clipboard = ""
        override suspend fun capture(fileName: String): File? = null
        override fun narrate(string: String) {}
        override fun playButtonSound() {}
        override fun openUri(uri: String) {}
        override val sessionDispatcher: CoroutineDispatcher = Dispatchers.Unconfined
        override val isOnSessionThread = true
    }
}
