package io.github.u2894638479.kotlinmcuibackend

/** Frozen predecessor-count implementation for differential tests and same-process benchmarks. */
internal class ReferenceDrawOrder {
    private var order = IntArray(64)
    private var predecessors = IntArray(64)
    private var done = BooleanArray(64)

    fun sort(
        count: Int, types: IntArray,
        left: FloatArray, top: FloatArray, right: FloatArray, bottom: FloatArray,
        reorder: Boolean, window: Int = 0,
    ): IntArray {
        require(window >= 0) { "the ordering window must be non-negative" }
        if(count > order.size) {
            val capacity = maxOf(count, order.size * 2)
            order = IntArray(capacity)
            predecessors = IntArray(capacity)
            done = BooleanArray(capacity)
        }
        if(!reorder) {
            for(i in 0 until count) order[i] = i
            return order
        }
        fun overlaps(a: Int, b: Int) =
            left[a] < right[b] && left[b] < right[a] && top[a] < bottom[b] && top[b] < bottom[a]

        val size = if(window == 0) maxOf(1,count) else window
        var current = -1
        // Never cross a contiguous window boundary, so constraints outside the window are automatic.
        var first = 0
        while(first < count) {
            val end = minOf(count,first+size)
            for(j in first until end) {
                var n = 0
                for(i in first until j) if(overlaps(i,j)) n++
                predecessors[j] = n
                done[j] = false
            }
            for(slot in first until end) {
                var pick = -1
                for(j in first until end) {
                    if(!done[j] && predecessors[j] == 0 && types[j] == current) { pick = j; break }
                }
                if(pick < 0) {
                    for(j in first until end) {
                        if(!done[j] && predecessors[j] == 0) { pick = j; break }
                    }
                    check(pick >= 0) { "the declared order left no draw available" }
                }
                order[slot] = pick
                done[pick] = true
                current = types[pick]
                for(j in pick + 1 until end) if(overlaps(pick,j)) predecessors[j]--
            }
            first = end
        }
        return order
    }
}
