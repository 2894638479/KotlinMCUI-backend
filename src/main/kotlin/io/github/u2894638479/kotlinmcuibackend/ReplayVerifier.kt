package io.github.u2894638479.kotlinmcuibackend

import com.mojang.blaze3d.pipeline.TextureTarget
import net.minecraft.client.Minecraft
import org.lwjgl.opengl.GL11.*
import org.lwjgl.opengl.GL30.*
import org.lwjgl.system.MemoryUtil
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import javax.imageio.ImageIO

/** Diagnostic only: replay one frozen display list twice from the same colour and depth buffers. */
internal class ReplayVerifier {
    private var saved: TextureTarget? = null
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

    fun compare(replay: (Boolean) -> Unit) {
        check(glGetError() == GL_NO_ERROR) { "cannot verify a frame with a pending OpenGL error" }
        val target = Minecraft.getInstance().mainRenderTarget
        val drawFbo = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING)
        val readFbo = glGetInteger(GL_READ_FRAMEBUFFER_BINDING)
        check(drawFbo == target.frameBufferId) { "order verification requires the game's main render target" }
        val width = target.width
        val height = target.height
        val clipped = glIsEnabled(GL_SCISSOR_TEST)
        val viewport = IntArray(4)
        glGetIntegerv(GL_VIEWPORT,viewport)
        val packKeys = intArrayOf(GL_PACK_ALIGNMENT,GL_PACK_ROW_LENGTH,GL_PACK_SKIP_PIXELS,GL_PACK_SKIP_ROWS)
        val packValues = packKeys.map { glGetInteger(it) }
        try {
            glDisable(GL_SCISSOR_TEST)
            if(saved?.width != width || saved?.height != height) {
                saved?.destroyBuffers()
                saved = TextureTarget(width,height,target.useDepth,Minecraft.ON_OSX)
                for(buffer in arrayOf(expected,actual,expectedDepth,actualDepth)) MemoryUtil.memFree(buffer)
                expected = MemoryUtil.memAlloc(width*height*4)
                actual = MemoryUtil.memAlloc(width*height*4)
                expectedDepth = MemoryUtil.memAlloc(if(target.useDepth) width*height*4 else 0)
                actualDepth = MemoryUtil.memAlloc(if(target.useDepth) width*height*4 else 0)
            }
            val snapshot = saved!!
            val mask = GL_COLOR_BUFFER_BIT or if(target.useDepth) GL_DEPTH_BUFFER_BIT else 0
            fun copy(from: Int, to: Int) {
                glDisable(GL_SCISSOR_TEST)
                glBindFramebuffer(GL_READ_FRAMEBUFFER,from)
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER,to)
                glBlitFramebuffer(0,0,width,height,0,0,width,height,mask,GL_NEAREST)
            }
            fun bindTarget() {
                glBindFramebuffer(GL_FRAMEBUFFER,target.frameBufferId)
                glViewport(viewport[0],viewport[1],viewport[2],viewport[3])
                if(clipped) glEnable(GL_SCISSOR_TEST) else glDisable(GL_SCISSOR_TEST)
            }
            fun read(color: ByteBuffer, depth: ByteBuffer) {
                glBindFramebuffer(GL_READ_FRAMEBUFFER,target.frameBufferId)
                for(key in packKeys) glPixelStorei(key,if(key == GL_PACK_ALIGNMENT) 1 else 0)
                glReadPixels(0,0,width,height,GL_RGBA,GL_UNSIGNED_BYTE,color)
                if(target.useDepth) glReadPixels(0,0,width,height,GL_DEPTH_COMPONENT,GL_FLOAT,depth)
                val error = glGetError()
                check(error == GL_NO_ERROR) { "order verification readback failed: OpenGL error $error" }
            }
            copy(target.frameBufferId,snapshot.frameBufferId)
            bindTarget()
            replay(false)
            read(expected,expectedDepth)
            copy(snapshot.frameBufferId,target.frameBufferId)
            bindTarget()
            replay(true)
            read(actual,actualDepth)
            var differences = 0
            var depthDifferences = 0
            for(i in 0 until width*height) {
                if(expected.getInt(i*4) != actual.getInt(i*4)) differences++
                if(target.useDepth && expectedDepth.getInt(i*4) != actualDepth.getInt(i*4)) depthDifferences++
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
            glViewport(viewport[0],viewport[1],viewport[2],viewport[3])
            if(clipped) glEnable(GL_SCISSOR_TEST) else glDisable(GL_SCISSOR_TEST)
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
