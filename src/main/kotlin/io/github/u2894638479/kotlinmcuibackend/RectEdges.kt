package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.math.rect.Rect

/**
 * Reads a rectangle's four edges in the form the platform consumer needs.
 *
 * The edges are read once, before [block] runs, so a caller-supplied `MutRect` may be rewritten
 * inside the consumer without changing the values it received. If any edge is unmeasured or NaN,
 * all four values are zero, matching the converters the core used to expose.
 */
internal inline fun Rect.withIntEdges(block: (left: Int, top: Int, right: Int, bottom: Int) -> Unit) {
    val left = left
    val top = top
    val right = right
    val bottom = bottom
    if(!left.isNumber || !top.isNumber || !right.isNumber || !bottom.isNumber) {
        block(0,0,0,0)
        return
    }
    // Double.toInt() truncates toward zero, including negative fractions; out-of-range values keep
    // its saturation behavior.
    block(left.raw.toInt(),top.raw.toInt(),right.raw.toInt(),bottom.raw.toInt())
}

/** The `Double` counterpart of [withIntEdges], preserving the edges' fractional precision. */
internal inline fun Rect.withDoubleEdges(block: (left: Double, top: Double, right: Double, bottom: Double) -> Unit) {
    val left = left
    val top = top
    val right = right
    val bottom = bottom
    if(!left.isNumber || !top.isNumber || !right.isNumber || !bottom.isNumber) {
        block(0.0,0.0,0.0,0.0)
        return
    }
    block(left.raw,top.raw,right.raw,bottom.raw)
}
