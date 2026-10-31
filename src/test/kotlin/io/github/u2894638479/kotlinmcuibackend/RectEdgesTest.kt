package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.math.Measure
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.MutRect
import io.github.u2894638479.kotlinmcui.math.rect.Rect
import io.github.u2894638479.kotlinmcui.math.rect.div
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Conformance for the platform-facing rectangle conversion that `Renderer` calls.
 *
 * The tests drive [withIntEdges] and [withDoubleEdges] directly, so they cover the exact
 * conversion used by the blit fallback, tooltip, item and scissor paths without a GL context.
 */
class RectEdgesTest {
    private fun intEdges(rect: Rect): IntArray {
        val edges = IntArray(4)
        rect.withIntEdges { left, top, right, bottom ->
            edges[0] = left
            edges[1] = top
            edges[2] = right
            edges[3] = bottom
        }
        return edges
    }

    private fun doubleEdges(rect: Rect): DoubleArray {
        val edges = DoubleArray(4)
        rect.withDoubleEdges { left, top, right, bottom ->
            edges[0] = left
            edges[1] = top
            edges[2] = right
            edges[3] = bottom
        }
        return edges
    }

    private fun rectWithEdge(index: Int, value: Measure): Rect {
        val rect = MutRect(1.px,2.px,3.px,4.px)
        when(index) {
            0 -> rect.left = value
            1 -> rect.top = value
            2 -> rect.right = value
            else -> rect.bottom = value
        }
        return rect
    }

    @Test
    fun `int edges truncate fractions toward zero for both signs`() {
        assertContentEquals(
            intArrayOf(1,-1,4,-4),
            intEdges(Rect(1.9.px,(-1.9).px,4.1.px,(-4.1).px))
        )
        assertContentEquals(
            intArrayOf(0,0,-2,-2),
            intEdges(Rect((-0.9).px,(-0.1).px,(-2.9).px,(-2.1).px))
        )
        assertContentEquals(intArrayOf(10,20,30,40),intEdges(Rect(10.px,20.px,30.px,40.px)))
    }

    @Test
    fun `double edges preserve fractional item placement`() {
        assertContentEquals(
            doubleArrayOf(0.1,(-0.25),10.000000000000002,20.75),
            doubleEdges(Rect(0.1.px,(-0.25).px,10.000000000000002.px,20.75.px))
        )
        // The same values as Float would not survive; this is the precision the item path consumes.
        assertContentEquals(
            doubleArrayOf(1.0/3.0,2.0/3.0,1.0000000000000002,3.141592653589793),
            doubleEdges(Rect((1.0/3.0).px,(2.0/3.0).px,1.0000000000000002.px,3.141592653589793.px))
        )
    }

    @Test
    fun `any NaN edge maps the whole rectangle to zeros`() {
        val sentinels = listOf(Measure.AUTO,Measure.AUTO_MIN,Double.NaN.px)
        for(sentinel in sentinels) for(index in 0..3) {
            val rect = rectWithEdge(index,sentinel)
            assertContentEquals(intArrayOf(0,0,0,0),intEdges(rect),"int edge $index with ${sentinel.bits}")
            assertContentEquals(
                doubleArrayOf(0.0,0.0,0.0,0.0),
                doubleEdges(rect),
                "double edge $index with ${sentinel.bits}"
            )
        }
    }

    @Test
    fun `empty and reversed edges are delivered to the caller unchanged`() {
        assertContentEquals(intArrayOf(10,20,10,40),intEdges(Rect(10.px,20.px,10.px,40.px)))
        assertContentEquals(intArrayOf(10,20,-5,40),intEdges(Rect(10.px,20.px,(-5).px,40.px)))
        assertContentEquals(
            doubleArrayOf(5.5,6.5,5.5,6.5),
            doubleEdges(Rect(5.5.px,6.5.px,5.5.px,6.5.px))
        )
        assertContentEquals(
            doubleArrayOf(5.5,6.5,4.5,6.5),
            doubleEdges(Rect(5.5.px,6.5.px,4.5.px,6.5.px))
        )
    }

    @Test
    fun `rewriting a MutRect inside the consumer does not change captured edges`() {
        val rect = MutRect(1.9.px,(-2.9).px,10.1.px,20.9.px)
        var captured = IntArray(4)
        rect.withIntEdges { left, top, right, bottom ->
            captured = intArrayOf(left,top,right,bottom)
            rect.left = 100.px
            rect.top = 200.px
            rect.right = 300.px
            rect.bottom = 400.px
        }
        rect.left = 500.px
        rect.top = 600.px
        rect.right = 700.px
        rect.bottom = 800.px
        assertContentEquals(intArrayOf(1,-2,10,20),captured)

        val doubles = MutRect(0.25.px,0.5.px,10.75.px,20.125.px)
        var capturedDoubles = DoubleArray(4)
        doubles.withDoubleEdges { left, top, right, bottom ->
            capturedDoubles = doubleArrayOf(left,top,right,bottom)
            doubles.left = 100.px
            doubles.top = 200.px
            doubles.right = 300.px
            doubles.bottom = 400.px
        }
        doubles.left = 500.px
        doubles.top = 600.px
        doubles.right = 700.px
        doubles.bottom = 800.px
        assertContentEquals(doubleArrayOf(0.25,0.5,10.75,20.125),capturedDoubles)
    }

    /**
     * The same shape as `withScissor`: conversion, enable, the block, then the finally submit.
     * It proves the call semantics only; it does not exercise Minecraft's scissor.
     */
    private fun scissor(rect: Rect, log: MutableList<String>, block: () -> Unit) {
        log += "submit-before"
        (rect / 2.0).withIntEdges { left, top, right, bottom ->
            log += "enable($left,$top,$right,$bottom)"
            try {
                block()
            } finally {
                log += "submit-after"
                log += "disable"
            }
        }
    }

    @Test
    fun `scissor-shaped consumer still runs its block for zero edges`() {
        val log = ArrayList<String>()
        scissor(Rect(Measure.AUTO,0.px,10.px,10.px),log) { log += "block" }
        assertEquals(
            listOf("submit-before","enable(0,0,0,0)","block","submit-after","disable"),
            log
        )
    }

    @Test
    fun `scissor-shaped consumer scales before conversion and restores after a throwing block`() {
        val log = ArrayList<String>()
        assertFailsWith<IllegalStateException> {
            scissor(Rect(1.9.px,2.1.px,11.9.px,13.1.px),log) {
                log += "block"
                error("boom")
            }
        }
        assertEquals(
            listOf("submit-before","enable(0,1,5,6)","block","submit-after","disable"),
            log
        )
    }
}
