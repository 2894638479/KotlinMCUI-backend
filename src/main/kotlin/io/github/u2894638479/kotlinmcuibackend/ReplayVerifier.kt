package io.github.u2894638479.kotlinmcuibackend

import org.lwjgl.opengl.GL11.*
import org.lwjgl.opengl.GL30.*
import org.lwjgl.system.MemoryUtil
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import javax.imageio.ImageIO

/**
 * Diagnostic only: replay one frozen display list twice from the same colour and depth buffers.
 *
 * It snapshots whatever framebuffer is bound at the call, not the game's main target, because a
 * precise clip scope routes drawing into an owned target. The snapshot is built with the same
 * attachment formats as the source, so copying depth back is legal even for a combined
 * depth-stencil target; the clip target's own stencil contents do not change during a replay.
 */
internal class ReplayVerifier {
    private var saved: ClipTarget? = null
    private var savedWidth = -1
    private var savedHeight = -1
    private var savedColor = -1
    private var savedDepth = -1
    private var expected = MemoryUtil.memAlloc(0)
    private var actual = MemoryUtil.memAlloc(0)
    private var expectedDepth = MemoryUtil.memAlloc(0)
    private var actualDepth = MemoryUtil.memAlloc(0)
    private var frame = 0L
    private var segments = 0
    private var comparedPixels = 0L

    fun beginFrame() {
        frame++
        segments = 0
        comparedPixels = 0
    }

    fun endFrame() {
        println("ORDERCHECK frame=$frame segments=$segments pixels=$comparedPixels diff=0 depth_diff=0")
    }

    /** Releases the diagnostic snapshot target and readback buffers. */
    fun close() {
        saved?.destroy()
        saved = null
        savedWidth = -1
        savedHeight = -1
        MemoryUtil.memFree(expected)
        MemoryUtil.memFree(actual)
        MemoryUtil.memFree(expectedDepth)
        MemoryUtil.memFree(actualDepth)
        expected = MemoryUtil.memAlloc(0)
        actual = MemoryUtil.memAlloc(0)
        expectedDepth = MemoryUtil.memAlloc(0)
        actualDepth = MemoryUtil.memAlloc(0)
    }

    fun compare(replay: (Boolean) -> Unit) {
        check(glGetError() == GL_NO_ERROR) { "cannot verify a frame with a pending OpenGL error" }
        val drawFbo = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING)
        val readFbo = glGetInteger(GL_READ_FRAMEBUFFER_BINDING)
        val info = FramebufferQuery.read(drawFbo)
            ?: error("order verification needs a readable colour attachment on the draw framebuffer")
        val width = info.width
        val height = info.height
        val hasDepth = info.depthInternal != 0
        val packKeys = intArrayOf(GL_PACK_ALIGNMENT,GL_PACK_ROW_LENGTH,GL_PACK_SKIP_PIXELS,GL_PACK_SKIP_ROWS)
        val packValues = packKeys.map { glGetInteger(it) }
        // The verifier runs inside an active clip for a precise-clip frame. Snapshot the complete
        // raster state: seeding/copying a depth attachment changes stencil/depth tests, masks,
        // culling and viewport, and rebinding the framebuffer alone cannot restore them.
        val raster = RasterSnapshot.capture()
        fun restoreTargets() {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER,drawFbo)
            glBindFramebuffer(GL_READ_FRAMEBUFFER,readFbo)
            raster.restore()
        }
        try {
            glDisable(GL_SCISSOR_TEST)
            if(saved == null || savedWidth != width || savedHeight != height ||
                savedColor != info.colorInternal || savedDepth != info.depthInternal
            ) {
                saved?.destroy()
                saved = ClipTarget.create(info)
                if(saved == null) error("order verification could not create a matching snapshot target")
                savedWidth = width
                savedHeight = height
                savedColor = info.colorInternal
                savedDepth = info.depthInternal
                for(buffer in arrayOf(expected,actual,expectedDepth,actualDepth)) MemoryUtil.memFree(buffer)
                expected = MemoryUtil.memAlloc(width*height*4)
                actual = MemoryUtil.memAlloc(width*height*4)
                expectedDepth = MemoryUtil.memAlloc(if(hasDepth) width*height*4 else 0)
                actualDepth = MemoryUtil.memAlloc(if(hasDepth) width*height*4 else 0)
            }
            val snapshot = saved!!
            fun copy(toSnapshot: Boolean): Boolean {
                glDisable(GL_SCISSOR_TEST)
                val copied = if(toSnapshot) snapshot.seed(info,drawFbo) else snapshot.copyBack(info,drawFbo)
                if(!copied) error("order verification could not copy the framebuffer")
                return copied
            }
            fun bindTarget() {
                restoreTargets()
            }
            fun read(color: ByteBuffer, depth: ByteBuffer) {
                glBindFramebuffer(GL_READ_FRAMEBUFFER,drawFbo)
                for(key in packKeys) glPixelStorei(key,if(key == GL_PACK_ALIGNMENT) 1 else 0)
                glReadPixels(0,0,width,height,GL_RGBA,GL_UNSIGNED_BYTE,color)
                if(hasDepth) glReadPixels(0,0,width,height,GL_DEPTH_COMPONENT,GL_FLOAT,depth)
                val error = glGetError()
                check(error == GL_NO_ERROR) { "order verification readback failed: OpenGL error $error" }
            }
            copy(true)
            bindTarget()
            replay(false)
            read(expected,expectedDepth)
            // Both replays must start from the exact same state. The first replay changes depth,
            // masks and program bindings, so restore before copying the reference image back.
            bindTarget()
            copy(false)
            bindTarget()
            replay(true)
            read(actual,actualDepth)
            var differences = 0
            var depthDifferences = 0
            for(i in 0 until width*height) {
                if(expected.getInt(i*4) != actual.getInt(i*4)) differences++
                if(hasDepth && expectedDepth.getInt(i*4) != actualDepth.getInt(i*4)) depthDifferences++
            }
            segments++
            comparedPixels += width.toLong()*height
            if(differences != 0 || depthDifferences != 0) {
                val directory = File("build/reports/draw-order").apply { mkdirs() }
                writeImage(expected,width,height,File(directory,"$frame-$segments-reference.png"))
                writeImage(actual,width,height,File(directory,"$frame-$segments-reordered.png"))
                error("order verification failed: frame=$frame segment=$segments diff=$differences depth_diff=$depthDifferences; images in $directory")
            }
        } finally {
            glBindFramebuffer(GL_READ_FRAMEBUFFER,readFbo)
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER,drawFbo)
            raster.restore()
            packKeys.forEachIndexed { i, key -> glPixelStorei(key,packValues[i]) }
        }
    }

    private fun writeImage(bytes: ByteBuffer, width: Int, height: Int, file: File) {
        val image = BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB)
        for(y in 0 until height) for(x in 0 until width) {
            val i = (y*width+x)*4
            val color = ((bytes.get(i+3).toInt() and 255) shl 24) or
                ((bytes.get(i).toInt() and 255) shl 16) or ((bytes.get(i+1).toInt() and 255) shl 8) or
                (bytes.get(i+2).toInt() and 255)
            image.setRGB(x,height-1-y,color)
        }
        ImageIO.write(image,"png",file)
    }
}
