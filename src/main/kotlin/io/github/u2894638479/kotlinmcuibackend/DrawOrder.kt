package io.github.u2894638479.kotlinmcuibackend

import java.util.Arrays

/** Stable greedy scheduling with one watched predecessor per draw and pooled scratch. */
internal class DrawOrder {
    private var order = IntArray(64)
    private var done = BooleanArray(64)
    private var waiting = IntArray(64)
    private var next = IntArray(64)
    private var blockLeft = FloatArray(2)
    private var blockTop = FloatArray(2)
    private var blockRight = FloatArray(2)
    private var blockBottom = FloatArray(2)
    private var ready = LongArray(1)
    private var readyByType = LongArray(1)
    private var firstTypeWord = IntArray(1)
    private var words = 1
    private var firstWord = 0

    fun sort(
        count: Int, types: IntArray,
        left: FloatArray, top: FloatArray, right: FloatArray, bottom: FloatArray,
        reorder: Boolean, window: Int = 0,
    ): IntArray {
        require(window >= 0) { "the ordering window must be non-negative" }
        if(count > order.size) {
            val capacity = maxOf(count,order.size*2)
            order = IntArray(capacity)
            done = BooleanArray(capacity)
            waiting = IntArray(capacity)
            next = IntArray(capacity)
        }
        if(!reorder) {
            for(i in 0 until count) order[i] = i
            return order
        }
        buildBlocks(count,left,top,right,bottom)
        val size = if(window == 0) maxOf(1,count) else window
        var current = -1
        var first = 0
        while(first < count) {
            val end = minOf(count,first+size)
            var sameType = true
            var maxType = 0
            var commonLeft = Float.NEGATIVE_INFINITY
            var commonTop = Float.NEGATIVE_INFINITY
            var commonRight = Float.POSITIVE_INFINITY
            var commonBottom = Float.POSITIVE_INFINITY
            for(i in first until end) {
                order[i] = i
                if(types[i] != types[first]) sameType = false
                maxType = maxOf(maxType,types[i])
                commonLeft = maxOf(commonLeft,left[i])
                commonTop = maxOf(commonTop,top[i])
                commonRight = minOf(commonRight,right[i])
                commonBottom = minOf(commonBottom,bottom[i])
            }
            // Both cases produce the identity under the original greedy policy, regardless of current.
            if(!sameType && !(commonLeft < commonRight && commonTop < commonBottom)) {
                prepareReady(end-first,maxType+1)
                Arrays.fill(done,first,end,false)
                Arrays.fill(waiting,first,end,-1)
                for(draw in first until end) {
                    val blocker = findBlocker(first,draw,left,top,right,bottom)
                    if(blocker < 0) makeReady(draw-first,types[draw])
                    else {
                        next[draw] = waiting[blocker]
                        waiting[blocker] = draw
                    }
                }
                for(slot in first until end) {
                    var word = if(current in 0..maxType) firstTypeWord[current] else words
                    val pick = if(word < words) {
                        first + word*64 + java.lang.Long.numberOfTrailingZeros(readyByType[current*words+word])
                    } else {
                        word = firstWord
                        check(word < words) { "the declared order left no draw available" }
                        first + word*64 + java.lang.Long.numberOfTrailingZeros(ready[word])
                    }
                    current = types[pick]
                    removeReady(pick-first,current)
                    order[slot] = pick
                    done[pick] = true
                    var draw = waiting[pick]
                    while(draw >= 0) {
                        val following = next[draw]
                        // All earlier overlaps were either drawn or checked before this blocker.
                        val blocker = findBlocker(pick+1,draw,left,top,right,bottom)
                        if(blocker < 0) makeReady(draw-first,types[draw])
                        else {
                            next[draw] = waiting[blocker]
                            waiting[blocker] = draw
                        }
                        draw = following
                    }
                }
            }
            current = types[order[end-1]]
            first = end
        }
        return order
    }

    private fun prepareReady(count: Int, typeCount: Int) {
        words = (count+63) ushr 6
        if(ready.size < words) ready = LongArray(maxOf(words,ready.size*2))
        val typedWords = typeCount*words
        if(readyByType.size < typedWords) readyByType = LongArray(maxOf(typedWords,readyByType.size*2))
        if(firstTypeWord.size < typeCount) firstTypeWord = IntArray(maxOf(typeCount,firstTypeWord.size*2))
        Arrays.fill(ready,0,words,0L)
        Arrays.fill(readyByType,0,typedWords,0L)
        Arrays.fill(firstTypeWord,0,typeCount,words)
        firstWord = words
    }

    private fun makeReady(local: Int, type: Int) {
        val word = local ushr 6
        val bit = 1L shl (local and 63)
        ready[word] = ready[word] or bit
        val key = type*words+word
        readyByType[key] = readyByType[key] or bit
        firstWord = minOf(firstWord,word)
        firstTypeWord[type] = minOf(firstTypeWord[type],word)
    }

    private fun removeReady(local: Int, type: Int) {
        val word = local ushr 6
        val keep = (1L shl (local and 63)).inv()
        ready[word] = ready[word] and keep
        val key = type*words+word
        readyByType[key] = readyByType[key] and keep
        if(word == firstWord) while(firstWord < words && ready[firstWord] == 0L) firstWord++
        var nextWord = firstTypeWord[type]
        while(nextWord < words && readyByType[type*words+nextWord] == 0L) nextWord++
        firstTypeWord[type] = nextWord
    }

    private fun buildBlocks(count: Int, left: FloatArray, top: FloatArray, right: FloatArray, bottom: FloatArray) {
        val blocks = (count+31) ushr 5
        if(blockLeft.size < blocks) {
            val capacity = maxOf(blocks,blockLeft.size*2)
            blockLeft = FloatArray(capacity)
            blockTop = FloatArray(capacity)
            blockRight = FloatArray(capacity)
            blockBottom = FloatArray(capacity)
        }
        for(block in 0 until blocks) {
            var l = Float.POSITIVE_INFINITY
            var t = Float.POSITIVE_INFINITY
            var r = Float.NEGATIVE_INFINITY
            var b = Float.NEGATIVE_INFINITY
            for(i in block*32 until minOf(count,(block+1)*32)) {
                l = minOf(l,left[i])
                t = minOf(t,top[i])
                r = maxOf(r,right[i])
                b = maxOf(b,bottom[i])
            }
            // A NaN entry must not hide finite neighbours from the broad phase.
            val nan = l.isNaN() || t.isNaN() || r.isNaN() || b.isNaN()
            blockLeft[block] = if(nan) Float.NEGATIVE_INFINITY else l
            blockTop[block] = if(nan) Float.NEGATIVE_INFINITY else t
            blockRight[block] = if(nan) Float.POSITIVE_INFINITY else r
            blockBottom[block] = if(nan) Float.POSITIVE_INFINITY else b
        }
    }

    private fun findBlocker(start: Int, draw: Int, left: FloatArray, top: FloatArray, right: FloatArray, bottom: FloatArray): Int {
        val l = left[draw]
        val t = top[draw]
        val r = right[draw]
        val b = bottom[draw]
        var i = start
        while(i < draw) {
            val block = i ushr 5
            val end = minOf(draw,(block+1)*32)
            if(t < blockBottom[block] && blockTop[block] < b && l < blockRight[block] && blockLeft[block] < r) {
                while(i < end) {
                    if(!done[i] && t < bottom[i] && top[i] < b && l < right[i] && left[i] < r) return i
                    i++
                }
            } else i = end
        }
        return -1
    }
}
