package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.math.px

/**
 * The one place this backend converts platform window facts into root output pixels.
 *
 * A root's rect, its pointer and untransformed primitive coordinates live in the same top-left,
 * Y-down coordinate space: the actual framebuffer target, not the game's GUI-scaled space and not
 * the window's screen-coordinate space. GLFW reports the cursor in window (screen) coordinates, so
 * the conversion uses the real framebuffer/window ratio on each axis; a nominal DPR or the GUI scale
 * would be wrong when the two axes have different ratios.
 */
internal object OutputGeometry {
    /**
     * Applies [framebufferWidth] x [framebufferHeight] and [guiScale] to [root].
     *
     * Returns false for a minimized/zero target or a scale that the root would reject, leaving the
     * root unchanged. In particular there is no fallback to `1.0`: an unusable output is an empty
     * frame, not a silently mis-scaled one.
     */
    fun configure(
        root: DslRoot,
        framebufferWidth: Int,
        framebufferHeight: Int,
        guiScale: Double,
    ): Boolean {
        if(framebufferWidth <= 0 || framebufferHeight <= 0) return false
        if(!guiScale.isFinite() || guiScale <= 0.0) return false
        root.scale = guiScale
        root.rect.apply {
            left = 0.px
            top = 0.px
            right = framebufferWidth.px
            bottom = framebufferHeight.px
        }
        return true
    }

    /**
     * Maps a raw GLFW cursor position to output pixels, or null while either range is empty.
     *
     * The division uses the actual output/display dimensions on each axis and preserves the
     * fractional result. A minimized window therefore suppresses pointer updates instead of
     * producing `NaN`, infinity or a fabricated origin.
     */
    fun mouse(
        windowX: Double,
        windowY: Double,
        windowWidth: Int,
        windowHeight: Int,
        framebufferWidth: Int,
        framebufferHeight: Int,
    ): Position? {
        if(windowWidth <= 0 || windowHeight <= 0) return null
        if(framebufferWidth <= 0 || framebufferHeight <= 0) return null
        val x = windowX * framebufferWidth.toDouble() / windowWidth
        val y = windowY * framebufferHeight.toDouble() / windowHeight
        if(!x.isFinite() || !y.isFinite()) return null
        return Position(x.px, y.px)
    }
}

/**
 * The last raw GLFW cursor sample and its output-pixel projection.
 *
 * The raw window coordinates are retained, not just the projected position: a framebuffer/window
 * ratio change moves a stationary cursor, and the next read must use the current ratio. An
 * unusable range (zero-sized window or target) neither fabricates the origin nor replaces the last
 * valid projected position.
 */
internal class OutputCursor {
    var rawX = 0.0
        private set
    var rawY = 0.0
        private set

    var mapped: Position = Position(0.px,0.px)
        private set

    /** Records a new raw sample; returns null when the current ranges cannot produce a position. */
    fun move(
        windowX: Double,
        windowY: Double,
        windowWidth: Int,
        windowHeight: Int,
        framebufferWidth: Int,
        framebufferHeight: Int,
    ): Position? {
        rawX = windowX
        rawY = windowY
        return resolve(windowWidth,windowHeight,framebufferWidth,framebufferHeight)
    }

    /**
     * Projects the retained raw sample through the current ranges.
     *
     * A valid result replaces [mapped]; an invalid one returns null and leaves it untouched.
     */
    fun resolve(
        windowWidth: Int,
        windowHeight: Int,
        framebufferWidth: Int,
        framebufferHeight: Int,
    ): Position? {
        val next = OutputGeometry.mouse(
            rawX,rawY,windowWidth,windowHeight,framebufferWidth,framebufferHeight
        ) ?: return null
        mapped = next
        return next
    }
}
