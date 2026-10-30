package io.github.u2894638479.kotlinmcuibackend

/** Same-process comparison against the frozen scheduler; no graphics context or assertions. */
object DrawOrderBenchmark {
    @JvmStatic
    fun main(args: Array<String>) {
        val warmTypes = IntArray(128) { it%3 }
        val warmLeft = FloatArray(128) { (it%16)*2f }
        val warmTop = FloatArray(128) { (it/16)*2f }
        val warmRight = FloatArray(128) { warmLeft[it]+2.5f }
        val warmBottom = FloatArray(128) { warmTop[it]+2.5f }
        val warmNew = DrawOrder()
        val warmOld = ReferenceDrawOrder()
        repeat(10_000) {
            warmNew.sort(128,warmTypes,warmLeft,warmTop,warmRight,warmBottom,true)
            warmOld.sort(128,warmTypes,warmLeft,warmTop,warmRight,warmBottom,true)
        }
        for(n in listOf(300,1000,5000)) for(pattern in listOf("disjoint","overlap","rows")) {
            val types = IntArray(n) { if(pattern == "rows") if(it%65 == 0) 0 else 1 else it%3 }
            val left = FloatArray(n) { when(pattern) { "disjoint" -> it*2f; "rows" -> if(it%65 == 0) 0f else (it%65)*2f; else -> 0f } }
            val top = FloatArray(n) { if(pattern == "rows") it/65*10f else 0f }
            val right = FloatArray(n) { left[it] + if(pattern == "rows" && it%65 == 0) 256f else 1f }
            val bottom = FloatArray(n) { top[it]+if(pattern == "rows") 8f else 1f }
            for(window in listOf(0,128)) for(reference in listOf(true,false)) {
                val sorter = DrawOrder()
                val old = ReferenceDrawOrder()
                val warmedAt = System.nanoTime()
                var warmups = 0
                do {
                    if(reference) old.sort(n,types,left,top,right,bottom,true,window)
                    else sorter.sort(n,types,left,top,right,bottom,true,window)
                    warmups++
                } while(warmups < 20 || System.nanoTime()-warmedAt < 250_000_000)
                var batches = 0
                val samples = LongArray(31) {
                    val started = System.nanoTime()
                    val result = if(reference) old.sort(n,types,left,top,right,bottom,true,window)
                        else sorter.sort(n,types,left,top,right,bottom,true,window)
                    val elapsed = System.nanoTime()-started
                    batches = 1
                    for(i in 1 until n) if(types[result[i]] != types[result[i-1]]) batches++
                    elapsed
                }.sorted()
                println("SORTBENCH n=$n pattern=$pattern reference=$reference window=$window median_ns=${samples[15]} p95_ns=${samples[29]} batches=$batches")
            }
        }
    }
}
