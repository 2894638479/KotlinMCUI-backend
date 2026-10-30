package io.github.u2894638479.kotlinmcuibackend

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DrawOrderTest {
    private data class Draw(val type: Int, val x: Int, val y: Int, val w: Int, val h: Int, val rgba: Int)

    private fun order(draws: List<Draw>, reorder: Boolean = true, sorter: DrawOrder = DrawOrder(), window: Int = 0): List<Int> {
        val types = draws.map { it.type }.toIntArray()
        val left = draws.map { it.x.toFloat() }.toFloatArray()
        val top = draws.map { it.y.toFloat() }.toFloatArray()
        val right = draws.map { (it.x+it.w).toFloat() }.toFloatArray()
        val bottom = draws.map { (it.y+it.h).toFloat() }.toFloatArray()
        val result = sorter.sort(draws.size,types,left,top,right,bottom,reorder,window).take(draws.size)
        val reference = ReferenceDrawOrder().sort(draws.size,types,left,top,right,bottom,reorder,window).take(draws.size)
        assertEquals(reference,result,"the stable greedy permutation changed")
        return result
    }

    private fun overlaps(a: Draw, b: Draw) =
        maxOf(a.x,b.x) < minOf(a.x+a.w,b.x+b.w) && maxOf(a.y,b.y) < minOf(a.y+a.h,b.y+b.h)

    private fun paint(draws: List<Draw>, order: List<Int>): IntArray {
        val pixels = IntArray(32*32)
        for(i in order) {
            val d = draws[i]
            val alpha = d.rgba ushr 24
            for(y in maxOf(0,d.y) until minOf(32,d.y+d.h)) for(x in maxOf(0,d.x) until minOf(32,d.x+d.w)) {
                val previous = pixels[y*32+x]
                var color = 0
                for(shift in intArrayOf(0,8,16)) {
                    val src = (d.rgba ushr shift) and 255
                    val dst = (previous ushr shift) and 255
                    color = color or (((src*alpha + dst*(255-alpha) + 127)/255) shl shift)
                }
                pixels[y*32+x] = color
            }
        }
        return pixels
    }

    @Test fun `disabled sorting keeps the declaration exactly`() {
        val draws = List(200) { Draw(it%3,it,0,1,1,-1) }
        assertEquals(draws.indices.toList(),order(draws,false))
    }

    @Test fun `disjoint draws of the same type become adjacent`() {
        val draws = List(12) { Draw(it%3,it*2,0,1,1,-1) }
        val sorted = order(draws)
        assertEquals(3,sorted.map { draws[it].type }.zipWithNext().count { it.first != it.second }+1)
    }

    @Test fun `overlapping translucent sheets retain their order`() {
        val draws = listOf(Draw(0,0,0,20,20,0x80ff0000.toInt()),Draw(1,0,0,20,20,0x800000ff.toInt()))
        assertEquals(listOf(0,1),order(draws))
        assertTrue(!paint(draws,listOf(0,1)).contentEquals(paint(draws,listOf(1,0))),"negative control must change pixels")
    }

    @Test fun `random streams preserve every overlapping pair and blended pixel`() {
        val random = Random(284731)
        repeat(300) {
            val draws = List(random.nextInt(1,100)) {
                Draw(random.nextInt(5),random.nextInt(-4,32),random.nextInt(-4,32),random.nextInt(1,14),random.nextInt(1,14),random.nextInt())
            }
            for(window in listOf(0,1,8,64,128)) {
                val sorted = order(draws,window=window)
                assertEquals(draws.indices.toSet(),sorted.toSet())
                val positions = IntArray(draws.size)
                sorted.forEachIndexed { pos, draw -> positions[draw] = pos }
                for(a in draws.indices) for(b in a+1 until draws.size) {
                    if(overlaps(draws[a],draws[b])) assertTrue(positions[a] < positions[b],"inverted $a and $b")
                }
                assertContentEquals(paint(draws,draws.indices.toList()),paint(draws,sorted))
            }
        }
    }

    @Test fun `window boundaries preserve cross-window order without unnecessary batch breaks`() {
        val draws = List(17) { Draw(it%3,it*2,0,1,1,-1) }
        val sorted = order(draws,window=8)
        for(slot in sorted.indices) assertEquals(slot/8,sorted[slot]/8)
        val sameType = draws.map { it.copy(type=0) }
        assertEquals(sameType.indices.toList(),order(sameType,window=8))
    }

    @Test fun `opaque cover over translucent content cannot move behind it`() {
        val draws = listOf(Draw(0,1,1,8,8,0x8040a0ff.toInt()),Draw(1,1,1,8,8,-1),Draw(0,1,1,8,8,0x8000ff00.toInt()))
        for(window in listOf(0,1,2,128)) assertEquals(listOf(0,1,2),order(draws,window=window))
    }

    @Test fun `barriers split independent display lists and scratch does not leak`() {
        val sorter = DrawOrder()
        val large = List(1000) { Draw(it%4,it,0,1,1,-1) }
        order(large,sorter=sorter)
        val a = listOf(Draw(1,0,0,4,4,-1),Draw(0,0,0,4,4,-1))
        assertEquals(listOf(0,1),order(a,sorter=sorter))
        assertEquals(emptyList(),order(emptyList(),sorter=sorter))
        assertEquals(listOf(0,1),order(a,false,sorter))
    }

    @Test fun `warmed ordering reuses its scratch without per-list allocation`() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        bean.isThreadAllocatedMemoryEnabled = true
        val thread = Thread.currentThread().id
        val types = IntArray(64) { it%3 }
        val left = FloatArray(64) { it*2f }
        val right = FloatArray(64) { left[it]+1f }
        val top = FloatArray(64)
        val bottom = FloatArray(64) { 1f }
        val sorter = DrawOrder()
        repeat(3000) { sorter.sort(64,types,left,top,right,bottom,true,16) }
        val started = bean.getThreadAllocatedBytes(thread)
        repeat(1000) { sorter.sort(64,types,left,top,right,bottom,true,16) }
        val bytes = bean.getThreadAllocatedBytes(thread)-started
        assertTrue(bytes < 8_000,"allocated ${bytes/1000.0} bytes per display list")
    }

    @Test fun `ready bitsets and partial blocks match the original scheduler`() {
        val random = Random(782351)
        val sorter = DrawOrder()
        for(count in listOf(1,31,32,33,63,64,65,127,128,129,257,513)) {
            val draws = List(count) {
                Draw(random.nextInt(67),random.nextInt(64),random.nextInt(64),random.nextInt(1,30),random.nextInt(1,30),-1)
            }
            for(window in listOf(0,8,33,65,128)) order(draws,sorter=sorter,window=window)
        }
    }

    @Test fun `a NaN bound cannot hide overlapping neighbours from block pruning`() {
        val n = 193
        val types = IntArray(n) { it%3 }
        val left = FloatArray(n) { (it%11).toFloat() }
        val top = FloatArray(n) { (it/11).toFloat() }
        val right = FloatArray(n) { left[it]+3f }
        val bottom = FloatArray(n) { top[it]+3f }
        left[31] = Float.NaN
        top[64] = Float.NaN
        for(window in listOf(0,33,65,128)) {
            assertContentEquals(
                ReferenceDrawOrder().sort(n,types,left,top,right,bottom,true,window).copyOf(n),
                DrawOrder().sort(n,types,left,top,right,bottom,true,window).copyOf(n),
            )
        }
    }
}
