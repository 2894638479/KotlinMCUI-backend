package io.github.u2894638479.kotlinmcuibackend

import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The pure half of the fractional scissor fast path: converting an exact axis-aligned rectangle to
 * the integer pixel set its stencil mask would cover.
 *
 * The reference here is deliberately independent of the production conversion: a pixel is covered
 * when its centre, `(x + 0.5, y + 0.5)`, lies inside the rectangle with half-open right/bottom
 * edges. The tests then compare that set, pixel by pixel, with the integer box the hardware scissor
 * would install.
 */
class ClipRasterTest {
    private val width = 64
    private val height = 64

    @Test
    fun `provable rectangles cover exactly the pixel centres inside them`() {
        val fractions = floatArrayOf(0f,0.25f,0.75f,0.125f,0.375f,0.625f,0.875f,1f / 3f,2f / 3f)
        for(leftFraction in fractions) for(topFraction in fractions) {
            val left = 9f + leftFraction
            val top = 7f + topFraction
            val right = 49f + leftFraction
            val bottom = 39f + topFraction
            val rect = ClipRectF(left,top,right,bottom)
            val box = assertNotNull(
                ClipGeometry.axisRectScissor(rect,8,width,height),
                "a rectangle $left,$top..$right,$bottom away from a pixel centre must be provable"
            )
            assertMatchesCentres(rect,box,"$left,$top..$right,$bottom")
        }
    }

    @Test
    fun `the integer box is the ceil of the shifted edge`() {
        assertBox(box(10f,10f,50f,50f),10,10,50,50)
        assertBox(box(10.25f,10.25f,50.25f,50.25f),10,10,50,50)
        assertBox(box(10.4f,10.4f,50.4f,50.4f),10,10,50,50)
        assertBox(box(10.75f,10.75f,50.75f,50.75f),11,11,51,51)
        // A negative edge uses the same rule; the raster box is then clamped to the destination.
        assertBox(box(-10.25f,-10.25f,10.25f,10.25f),0,0,10,10)
        assertBox(box(-10.25f,-10.25f,-5.75f,-5.75f),0,0,0,0)
        // A rectangle whose top is above the destination keeps full width and a clipped bottom.
        assertBox(box(40.25f,-5.25f,60.25f,5.25f),40,0,60,5)
    }

    @Test
    fun `edges at or near a pixel centre are never proven`() {
        val ambiguous = floatArrayOf(10.49f,10.5f,10.51f,10.5f.nextUp(),10.5f.nextDown(),10.499f,10.501f)
        for(edge in ambiguous) {
            assertNull(
                ClipGeometry.axisRectScissor(ClipRectF(edge,10f,50f,50f),8,width,height),
                "left edge $edge is within the guard of pixel centre 10.5"
            )
            assertNull(
                ClipGeometry.axisRectScissor(ClipRectF(10f,10f,edge + 40f,50f),8,width,height),
                "right edge ${edge + 40f} is within the guard of a pixel centre"
            )
        }
        // Exactly half-integer corners and every nextUp/nextDown neighbour must also refuse.
        for(edge in floatArrayOf(10.5f,10.5f.nextUp(),10.5f.nextDown())) {
            assertNull(ClipGeometry.axisRectScissor(ClipRectF(edge,edge,50.5f,50.5f),4,width,height))
        }
    }

    @Test
    fun `a narrower subpixel precision widens the refused band`() {
        // 10.52 is 0.02 px from the centre. That clears the 8-bit guard but not the 4-bit one.
        val rect = ClipRectF(10.52f,10f,50f,50f)
        assertNotNull(ClipGeometry.axisRectScissor(rect,8,width,height),"eight bits keep 10.52")
        assertNull(ClipGeometry.axisRectScissor(rect,4,width,height),"four bits must refuse 10.52")
        // The 1/64 px floor makes the common .49/.51 cases refuse on every device.
        assertNull(ClipGeometry.axisRectScissor(ClipRectF(10.49f,10f,50f,50f),8,width,height))
        // An unknown subpixel count is treated as the four-bit floor, never as unbounded.
        assertNull(ClipGeometry.axisRectScissor(ClipRectF(10.52f,10f,50f,50f),32,width,height))
        assertNull(ClipGeometry.axisRectScissor(ClipRectF(10.52f,10f,50f,50f),0,width,height))
    }

    @Test
    fun `a large destination widens the guard for the float ndc viewport round trip`() {
        // .52 is 0.02 px from a pixel centre. The 1/64 px floor refuses it on an ordinary
        // destination, but at 16 subpixel bits this particular case used to be accepted on a
        // very large framebuffer where the float pixel -> NDC -> viewport round trip can move it.
        assertNull(ClipGeometry.axisRectScissor(ClipRectF(10.52f,10f,50f,50f),16,65536,65536))
        // The same edge and precision on a normal destination stays a provable scissor.
        assertNotNull(ClipGeometry.axisRectScissor(ClipRectF(10.52f,10f,50f,50f),16,128,128))
        // The common quarter/fraction cases remain far outside every guard at 4K.
        for(edge in floatArrayOf(10.25f,10.37f,10.41f,10.75f)) {
            assertNotNull(
                ClipGeometry.axisRectScissor(ClipRectF(edge,10.25f,50.25f,50.25f),8,3840,2160),
                "the common fractional edge $edge must stay on the scissor path"
            )
        }
    }

    @Test
    fun `a rectangle outside the destination has a proven empty pixel set`() {
        val above = assertNotNull(ClipGeometry.axisRectScissor(ClipRectF(10f,-20.25f,50f,-5.25f),8,width,height))
        assertEquals(0,above.height)
        val below = assertNotNull(
            ClipGeometry.axisRectScissor(ClipRectF(10f,64.25f,50f,80.25f),8,width,height)
        )
        assertEquals(0,below.height)
        // Edges huge enough to overflow an int still convert, because they clamp first.
        val huge = assertNotNull(
            ClipGeometry.axisRectScissor(ClipRectF(-3.0e38f,-3.0e38f,3.0e38f,3.0e38f),8,width,height)
        )
        assertBox(huge,0,0,width,height)
    }

    @Test
    fun `degenerate and nonfinite rectangles are never proven`() {
        assertNull(ClipGeometry.axisRectScissor(ClipRectF(10f,10f,10f,50f),8,width,height),"zero width")
        assertNull(ClipGeometry.axisRectScissor(ClipRectF(10f,10f,50f,10f),8,width,height),"zero height")
        assertNull(
            ClipGeometry.axisRectScissor(ClipRectF(Float.NaN,10f,50f,50f),8,width,height),
            "nonfinite edge"
        )
        assertNull(ClipGeometry.axisRectScissor(ClipRectF(10f,10f,50f,50f),8,0,height),"no destination")
    }

    // ---- independent reference --------------------------------------------------------------

    private fun box(left: Float, top: Float, right: Float, bottom: Float): ClipRect {
        val rect = ClipRectF(left,top,right,bottom)
        return assertNotNull(ClipGeometry.axisRectScissor(rect,8,width,height),"$rect must be provable")
    }

    private fun assertBox(box: ClipRect, left: Int, top: Int, right: Int, bottom: Int) {
        assertEquals(left,box.left,"left")
        assertEquals(top,box.top,"top")
        assertEquals(right,box.right,"right")
        assertEquals(bottom,box.bottom,"bottom")
    }

    private fun assertMatchesCentres(rect: ClipRectF, box: ClipRect, label: String) {
        for(y in 0 until height) for(x in 0 until width) {
            val centreX = x + 0.5
            val centreY = y + 0.5
            val covered = centreX >= rect.left.toDouble() && centreX < rect.right.toDouble() &&
                centreY >= rect.top.toDouble() && centreY < rect.bottom.toDouble()
            val scissored = x >= box.left && x < box.right && y >= box.top && y < box.bottom
            assertTrue(covered == scissored,"$label disagrees with the pixel-centre set at $x,$y")
        }
        assertTrue(box.width >= 0 && box.height >= 0)
    }
}
