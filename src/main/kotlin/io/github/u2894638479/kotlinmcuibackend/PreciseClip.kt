package io.github.u2894638479.kotlinmcuibackend

import com.mojang.blaze3d.platform.GlStateManager
import io.github.u2894638479.kotlinmcui.logger.dslLogger
import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL12
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL15
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL30
import java.nio.IntBuffer

/**
 * The destination framebuffer as precise clipping needs to see it.
 *
 * [colorInternal] and [depthInternal] are the driver's resolved internal formats; [depthInternal]
 * is zero when there is no depth attachment. [depthIsCombined] says the depth image also carries
 * stencil, which decides whether a depth blit is even legal.
 */
internal class FramebufferInfo(
    val width: Int,
    val height: Int,
    val colorInternal: Int,
    val depthInternal: Int,
    val depthIsCombined: Boolean,
    val depthTexture: Int,
    val colorTexture: Int,
    val hasColor: Boolean,
)

/** Queries attachment formats without changing the binding the renderer sees. */
internal object FramebufferQuery {
    private val scalars = BufferUtils.createIntBuffer(16)

    fun read(framebuffer: Int): FramebufferInfo? {
        if(framebuffer == 0) {
            // The default framebuffer exposes no reliable attachment formats in core OpenGL, so a
            // precise polygon clip cannot know whether copying depth to/from a temporary target
            // preserves the destination's depth semantics. Fail closed instead of silently
            // promising colour-only clipping. Minecraft's GUI target is an FBO.
            return null
        }
        val previousRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,framebuffer)
        try {
            val colorType = GL30.glGetFramebufferAttachmentParameteri(
                GL30.GL_READ_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT0,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE
            )
            if(colorType == GL11.GL_NONE) return null
            val colorName = GL30.glGetFramebufferAttachmentParameteri(
                GL30.GL_READ_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT0,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME
            )
            val color = attachment(colorType,colorName) ?: return null
            val depth = depthAttachment()
            if(depth == null) {
                return FramebufferInfo(
                    color.width,color.height,color.internal,0,false,0,
                    if(colorType == GL11.GL_TEXTURE) colorName else 0,true
                )
            }
            return FramebufferInfo(
                color.width,color.height,color.internal,depth.internal,depth.combined,
                if(depth.type == GL11.GL_TEXTURE) depth.name else 0,
                if(colorType == GL11.GL_TEXTURE) colorName else 0,true
            )
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,previousRead)
        }
    }

    private class Attachment(val width: Int, val height: Int, val internal: Int)
    private class DepthAttachment(val type: Int, val name: Int, val internal: Int, val combined: Boolean)

    private fun depthAttachment(): DepthAttachment? {
        var attachment = GL30.GL_DEPTH_ATTACHMENT
        var combined = false
        var type = GL30.glGetFramebufferAttachmentParameteri(
            GL30.GL_READ_FRAMEBUFFER,attachment,GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE
        )
        if(type == GL11.GL_NONE) {
            attachment = GL30.GL_DEPTH_STENCIL_ATTACHMENT
            combined = true
            type = GL30.glGetFramebufferAttachmentParameteri(
                GL30.GL_READ_FRAMEBUFFER,attachment,GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE
            )
            if(type == GL11.GL_NONE) return null
        }
        val name = GL30.glGetFramebufferAttachmentParameteri(
            GL30.GL_READ_FRAMEBUFFER,attachment,GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME
        )
        val info = attachment(type,name) ?: return null
        val combinedFormat = info.internal == DEPTH24_STENCIL8 || info.internal == DEPTH32F_STENCIL8
        return DepthAttachment(type,name,info.internal,combined || combinedFormat)
    }

    private fun attachment(type: Int, name: Int): Attachment? = when(type) {
        GL11.GL_TEXTURE -> {
            val previousActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
            GlStateManager._activeTexture(GL13.GL_TEXTURE0)
            val previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
            try {
                GlStateManager._bindTexture(name)
                scalars.clear()
                GL11.glGetTexLevelParameteriv(GL11.GL_TEXTURE_2D,0,GL11.GL_TEXTURE_WIDTH,scalars)
                val width = scalars.get(0)
                GL11.glGetTexLevelParameteriv(GL11.GL_TEXTURE_2D,0,GL11.GL_TEXTURE_HEIGHT,scalars)
                val height = scalars.get(0)
                GL11.glGetTexLevelParameteriv(GL11.GL_TEXTURE_2D,0,GL11.GL_TEXTURE_INTERNAL_FORMAT,scalars)
                Attachment(width,height,scalars.get(0))
            } finally {
                GlStateManager._bindTexture(previousTexture)
                GlStateManager._activeTexture(previousActive)
            }
        }
        GL30.GL_RENDERBUFFER -> {
            val previous = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING)
            try {
                GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER,name)
                scalars.clear()
                GL30.glGetRenderbufferParameteriv(GL30.GL_RENDERBUFFER,GL30.GL_RENDERBUFFER_WIDTH,scalars)
                val width = scalars.get(0)
                GL30.glGetRenderbufferParameteriv(GL30.GL_RENDERBUFFER,GL30.GL_RENDERBUFFER_HEIGHT,scalars)
                val height = scalars.get(0)
                GL30.glGetRenderbufferParameteriv(
                    GL30.GL_RENDERBUFFER,GL30.GL_RENDERBUFFER_INTERNAL_FORMAT,scalars
                )
                Attachment(width,height,scalars.get(0))
            } finally {
                GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER,previous)
            }
        }
        else -> null
    }

    /**
     * The bound draw framebuffer's real sample count; `GL_SAMPLE_BUFFERS > 0` yields at least two.
     *
     * `GL_MULTISAMPLE` is only an enable: it can be on while the bound images have no sample
     * buffer. `GL_SAMPLES`/`GL_SAMPLE_BUFFERS` describe the framebuffer itself, so they also cover
     * multisampled texture attachments, whose own target is not queryable as `GL_TEXTURE_2D`.
     * The caller reads this while the destination is already the draw framebuffer.
     */
    fun samples(): Int {
        val buffers = GL11.glGetInteger(GL_SAMPLE_BUFFERS)
        val samples = GL11.glGetInteger(GL_SAMPLES)
        return if(buffers > 0) maxOf(samples,2) else maxOf(samples,0)
    }

    private const val DEPTH24_STENCIL8 = 0x88F0
    private const val DEPTH32F_STENCIL8 = 0x8CAD
    private const val GL_SAMPLE_BUFFERS = 0x80A0
    private const val GL_SAMPLES = 0x80A9
}

/**
 * The raster state a framebuffer copy or a diagnostic replay is allowed to change.
 *
 * Blits, `gl_FragDepth` copies and depth clears all need depth/stencil tests, masks, culling,
 * scissor and viewport forced off or on. Snapshotting the complete set before the operation and
 * restoring it afterwards keeps both native draws and the clip mask's equal-one stencil test
 * effective when the helper returns.
 */
internal class RasterSnapshot private constructor(
    private val viewport: IntArray,
    private val scissorEnabled: Boolean,
    private val scissor: IntArray,
    private val stencilEnabled: Boolean,
    private val stencilFunc: Int,
    private val stencilRef: Int,
    private val stencilValueMask: Int,
    private val stencilFail: Int,
    private val stencilDepthFail: Int,
    private val stencilDepthPass: Int,
    private val stencilBackFunc: Int,
    private val stencilBackRef: Int,
    private val stencilBackValueMask: Int,
    private val stencilBackFail: Int,
    private val stencilBackDepthFail: Int,
    private val stencilBackDepthPass: Int,
    private val stencilWriteMask: Int,
    private val stencilBackWriteMask: Int,
    private val stencilClearValue: Int,
    private val depthEnabled: Boolean,
    private val depthFunc: Int,
    private val depthMask: Boolean,
    private val depthClearValue: Double,
    private val colorMask: BooleanArray,
    private val cullEnabled: Boolean,
) {
    fun restore() {
        GlStateManager._viewport(viewport[0],viewport[1],viewport[2],viewport[3])
        GlStateManager._scissorBox(scissor[0],scissor[1],scissor[2],scissor[3])
        if(scissorEnabled) GlStateManager._enableScissorTest() else GlStateManager._disableScissorTest()
        GL20.glStencilMaskSeparate(GL11.GL_FRONT,stencilWriteMask)
        GL20.glStencilMaskSeparate(GL11.GL_BACK,stencilBackWriteMask)
        GL20.glStencilFuncSeparate(GL11.GL_FRONT,stencilFunc,stencilRef,stencilValueMask)
        GL20.glStencilFuncSeparate(GL11.GL_BACK,stencilBackFunc,stencilBackRef,stencilBackValueMask)
        GL20.glStencilOpSeparate(GL11.GL_FRONT,stencilFail,stencilDepthFail,stencilDepthPass)
        GL20.glStencilOpSeparate(GL11.GL_BACK,stencilBackFail,stencilBackDepthFail,stencilBackDepthPass)
        GL11.glClearStencil(stencilClearValue)
        if(stencilEnabled) GL11.glEnable(GL11.GL_STENCIL_TEST) else GL11.glDisable(GL11.GL_STENCIL_TEST)
        if(depthEnabled) GlStateManager._enableDepthTest() else GlStateManager._disableDepthTest()
        GlStateManager._depthFunc(depthFunc)
        GlStateManager._depthMask(depthMask)
        GL11.glClearDepth(depthClearValue)
        GlStateManager._colorMask(colorMask[0],colorMask[1],colorMask[2],colorMask[3])
        if(cullEnabled) GlStateManager._enableCull() else GlStateManager._disableCull()
    }

    companion object {
        private val intScratch = BufferUtils.createIntBuffer(16)
        private val booleanScratch = BufferUtils.createByteBuffer(4)

        fun capture(): RasterSnapshot {
            intScratch.clear()
            GL11.glGetIntegerv(GL11.GL_VIEWPORT,intScratch)
            val viewport = IntArray(4) { intScratch.get(it) }
            intScratch.clear()
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX,intScratch)
            val scissor = IntArray(4) { intScratch.get(it) }
            booleanScratch.clear()
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK,booleanScratch)
            val colorMask = BooleanArray(4) { booleanScratch.get(it).toInt() != 0 }
            return RasterSnapshot(
                viewport,
                GL11.glIsEnabled(GL11.GL_SCISSOR_TEST),
                scissor,
                GL11.glIsEnabled(GL11.GL_STENCIL_TEST),
                GL11.glGetInteger(GL11.GL_STENCIL_FUNC),
                GL11.glGetInteger(GL11.GL_STENCIL_REF),
                GL11.glGetInteger(GL11.GL_STENCIL_VALUE_MASK),
                GL11.glGetInteger(GL11.GL_STENCIL_FAIL),
                GL11.glGetInteger(GL11.GL_STENCIL_PASS_DEPTH_FAIL),
                GL11.glGetInteger(GL11.GL_STENCIL_PASS_DEPTH_PASS),
                GL11.glGetInteger(GL20.GL_STENCIL_BACK_FUNC),
                GL11.glGetInteger(GL20.GL_STENCIL_BACK_REF),
                GL11.glGetInteger(GL20.GL_STENCIL_BACK_VALUE_MASK),
                GL11.glGetInteger(GL20.GL_STENCIL_BACK_FAIL),
                GL11.glGetInteger(GL20.GL_STENCIL_BACK_PASS_DEPTH_FAIL),
                GL11.glGetInteger(GL20.GL_STENCIL_BACK_PASS_DEPTH_PASS),
                GL11.glGetInteger(GL11.GL_STENCIL_WRITEMASK),
                GL11.glGetInteger(GL20.GL_STENCIL_BACK_WRITEMASK),
                GL11.glGetInteger(GL11.GL_STENCIL_CLEAR_VALUE),
                GL11.glIsEnabled(GL11.GL_DEPTH_TEST),
                GL11.glGetInteger(GL11.GL_DEPTH_FUNC),
                GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK),
                GL11.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE),
                colorMask,
                GL11.glIsEnabled(GL11.GL_CULL_FACE),
            )
        }
    }
}

/**
 * An owned framebuffer that adds a stencil attachment to a destination which has none.
 *
 * The colour and depth images are created with the source's own internal formats so a blit is
 * exact; when the depth formats cannot be identical (a combined depth-stencil target cannot be
 * blitted from a depth-only source) a full-viewport `gl_FragDepth` copy is used instead. The
 * framebuffer object itself is reused across scopes and recreated only when the destination's
 * size or attachments change.
 */
internal class ClipTarget private constructor(
    val width: Int,
    val height: Int,
    val framebuffer: Int,
    val colorTexture: Int,
    val colorInternal: Int,
    val depthTexture: Int,
    val stencilRenderbuffer: Int,
    val combined: Boolean,
    val resolvedDepthInternal: Int,
    val sourceDepthInternal: Int,
) {
    /**
     * Copies the destination's colour and depth into this target.
     *
     * [sourceFramebuffer] is bound only for the copy; on return this target is bound as both the
     * draw and read framebuffer. Any failed copy returns false; the caller treats that as a
     * complete failure rather than drawing against a partial seed.
     */
    fun seed(source: FramebufferInfo, sourceFramebuffer: Int): Boolean {
        val raster = RasterSnapshot.capture()
        try {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,framebuffer)
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,sourceFramebuffer)
            if(!copyColor(source,sourceFramebuffer)) return false
            if(source.depthInternal == 0) {
                // There is nothing to seed; an uninitialised depth image must not make native
                // depth tests read garbage.
                disableTests()
                GlStateManager._depthMask(true)
                GL11.glClearDepth(1.0)
                GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT)
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,framebuffer)
                return true
            }
            if(!copyDepthIn(source,sourceFramebuffer)) return false
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,framebuffer)
            return true
        } finally {
            raster.restore()
        }
    }

    /** Copies this target's colour and depth back to the destination. */
    fun copyBack(source: FramebufferInfo, sourceFramebuffer: Int): Boolean {
        val raster = RasterSnapshot.capture()
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,framebuffer)
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,sourceFramebuffer)
            return copyColorBack(source,sourceFramebuffer) && copyDepthOut(source,sourceFramebuffer)
        } finally {
            raster.restore()
        }
    }

    fun destroy() {
        if(stencilRenderbuffer != 0) GL30.glDeleteRenderbuffers(stencilRenderbuffer)
        if(depthTexture != 0) GL11.glDeleteTextures(depthTexture)
        if(colorTexture != 0) GL11.glDeleteTextures(colorTexture)
        if(framebuffer != 0) GL30.glDeleteFramebuffers(framebuffer)
    }

    private fun copyColor(source: FramebufferInfo, sourceFramebuffer: Int): Boolean {
        if(!source.hasColor) return false
        return blit(
            sourceFramebuffer,framebuffer,source.width,source.height,width,height,
            GL11.GL_COLOR_BUFFER_BIT
        )
    }

    private fun copyColorBack(source: FramebufferInfo, sourceFramebuffer: Int): Boolean {
        if(!source.hasColor) return false
        return blit(
            framebuffer,sourceFramebuffer,width,height,source.width,source.height,
            GL11.GL_COLOR_BUFFER_BIT
        )
    }

    private fun copyDepthIn(source: FramebufferInfo, sourceFramebuffer: Int): Boolean {
        if(depthBlitPossible(source)) {
            if(blit(
                    sourceFramebuffer,framebuffer,source.width,source.height,width,height,
                    GL11.GL_DEPTH_BUFFER_BIT
                )
            ) return true
        }
        return shaderDepth(framebuffer,source.depthTexture)
    }

    private fun copyDepthOut(source: FramebufferInfo, sourceFramebuffer: Int): Boolean {
        if(depthBlitPossible(source)) {
            if(blit(
                    framebuffer,sourceFramebuffer,width,height,source.width,source.height,
                    GL11.GL_DEPTH_BUFFER_BIT
                )
            ) return true
        }
        return shaderDepth(sourceFramebuffer,depthTexture)
    }

    private fun depthBlitPossible(source: FramebufferInfo) =
        source.depthInternal != 0 && source.depthInternal == resolvedDepthInternal &&
            source.depthIsCombined == combined

    private fun shaderDepth(drawFramebuffer: Int, texture: Int): Boolean {
        if(texture == 0) return false
        drainErrors()
        val raster = RasterSnapshot.capture()
        try {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,drawFramebuffer)
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,framebuffer)
            GL11.glViewport(0,0,width,height)
            disableTests()
            GlStateManager._enableDepthTest()
            GlStateManager._depthFunc(GL11.GL_ALWAYS)
            GlStateManager._depthMask(true)
            GlStateManager._colorMask(false,false,false,false)
            GlStateManager._disableCull()
            // The depth shader uses texelFetch, so filtering, wrap and compare mode on the source
            // texture cannot perturb the copy. Only the unit/binding around the draw are touched.
            ClipPipeline.drawDepth(texture)
            return GL11.glGetError() == GL11.GL_NO_ERROR
        } finally {
            raster.restore()
        }
    }

    private fun blit(
        read: Int,
        draw: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        destinationWidth: Int,
        destinationHeight: Int,
        mask: Int,
    ): Boolean {
        drainErrors()
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read)
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw)
        disableTests()
        GL30.glBlitFramebuffer(
            0,0,sourceWidth,sourceHeight,
            0,0,destinationWidth,destinationHeight,
            mask,GL11.GL_NEAREST
        )
        return GL11.glGetError() == GL11.GL_NO_ERROR
    }

    private fun disableTests() {
        GlStateManager._disableScissorTest()
        GL11.glDisable(GL11.GL_STENCIL_TEST)
        GlStateManager._disableDepthTest()
        GlStateManager._disableCull()
    }

    companion object {
        private val intScratch = BufferUtils.createIntBuffer(16)

        /**
         * Builds a target with a stencil attachment that matches [source].
         *
         * It first tries the source's own depth format plus a separate stencil renderbuffer. A 3.2
         * core profile may call that incomplete, so it then tries a combined depth-stencil format
         * with at least the source's depth precision. Only a complete framebuffer is accepted; the
         * previous draw and read bindings, texture unit and binding are restored either way.
         */
        fun create(source: FramebufferInfo): ClipTarget? {
            if(source.width <= 0 || source.height <= 0) return null
            drainErrors()
            val previousDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
            val previousRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING)
            val previousRenderbuffer = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING)
            var color = 0
            var depth = 0
            var stencil = 0
            var framebuffer = 0
            var success = false
            try {
                val (colorFormat,colorType) = colorFormat(source.colorInternal)
                color = texture(source.colorInternal,source.width,source.height,colorFormat,colorType)
                framebuffer = GL30.glGenFramebuffers()
                check(framebuffer != 0) { "glGenFramebuffers returned 0" }
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER,framebuffer)
                GL30.glFramebufferTexture2D(
                    GL30.GL_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT0,GL11.GL_TEXTURE_2D,color,0
                )
                GL20.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0)
                GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0)
                if(source.depthInternal != 0 && !source.depthIsCombined) {
                    depth = depthTexture(source.depthInternal,source.width,source.height)
                    GL30.glFramebufferTexture2D(
                        GL30.GL_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,GL11.GL_TEXTURE_2D,depth,0
                    )
                    stencil = GL30.glGenRenderbuffers()
                    GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER,stencil)
                    GL30.glRenderbufferStorage(
                        GL30.GL_RENDERBUFFER,GL30.GL_STENCIL_INDEX8,source.width,source.height
                    )
                    GL30.glFramebufferRenderbuffer(
                        GL30.GL_FRAMEBUFFER,GL30.GL_STENCIL_ATTACHMENT,GL30.GL_RENDERBUFFER,stencil
                    )
                    if(complete()) {
                        success = true
                        return ClipTarget(
                            source.width,source.height,framebuffer,color,source.colorInternal,
                            depth,stencil,false,depthInternalOf(depth),source.depthInternal
                        )
                    }
                    GL30.glFramebufferTexture2D(
                        GL30.GL_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,GL11.GL_TEXTURE_2D,0,0
                    )
                    GL30.glFramebufferRenderbuffer(
                        GL30.GL_FRAMEBUFFER,GL30.GL_STENCIL_ATTACHMENT,GL30.GL_RENDERBUFFER,0
                    )
                    GL11.glDeleteTextures(depth)
                    GL30.glDeleteRenderbuffers(stencil)
                    depth = 0
                    stencil = 0
                }
                val combinedInternal = combinedFormat(source.depthInternal)
                val (format,type) = combinedFormatAndType(combinedInternal)
                depth = texture(combinedInternal,source.width,source.height,format,type)
                GL30.glFramebufferTexture2D(
                    GL30.GL_FRAMEBUFFER,GL30.GL_DEPTH_STENCIL_ATTACHMENT,GL11.GL_TEXTURE_2D,depth,0
                )
                if(!complete()) return null
                success = true
                return ClipTarget(
                    source.width,source.height,framebuffer,color,source.colorInternal,
                    depth,0,true,depthInternalOf(depth),source.depthInternal
                )
            } catch(throwable: Throwable) {
                dslLogger.error("precise clip target could not be created: ${throwable.message}")
                return null
            } finally {
                if(!success) {
                    if(stencil != 0) GL30.glDeleteRenderbuffers(stencil)
                    if(depth != 0) GL11.glDeleteTextures(depth)
                    if(color != 0) GL11.glDeleteTextures(color)
                    if(framebuffer != 0) GL30.glDeleteFramebuffers(framebuffer)
                }
                GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER,previousRenderbuffer)
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,previousDraw)
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,previousRead)
            }
        }

        private fun texture(internal: Int, width: Int, height: Int, format: Int, type: Int): Int {
            var texture = 0
            val previousActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
            GlStateManager._activeTexture(GL13.GL_TEXTURE0)
            val previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
            try {
                texture = GL11.glGenTextures()
                check(texture != 0) { "glGenTextures returned 0" }
                GlStateManager._bindTexture(texture)
                GL11.glTexImage2D(
                    GL11.GL_TEXTURE_2D,0,internal,width,height,0,format,type,
                    null as java.nio.ByteBuffer?
                )
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST)
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST)
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S,GL12.GL_CLAMP_TO_EDGE)
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,GL12.GL_CLAMP_TO_EDGE)
                val error = GL11.glGetError()
                check(error == GL11.GL_NO_ERROR) { "texture allocation failed: OpenGL error $error" }
                return texture
            } catch(throwable: Throwable) {
                if(texture != 0) GL11.glDeleteTextures(texture)
                throw throwable
            } finally {
                GlStateManager._bindTexture(previousTexture)
                GlStateManager._activeTexture(previousActive)
            }
        }

        private fun depthTexture(internal: Int, width: Int, height: Int): Int =
            texture(internal,width,height,GL11.GL_DEPTH_COMPONENT,depthType(internal))

        private fun complete(): Boolean =
            GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE

        private fun depthInternalOf(texture: Int): Int {
            val previousActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
            GlStateManager._activeTexture(GL13.GL_TEXTURE0)
            val previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
            try {
                GlStateManager._bindTexture(texture)
                return GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D,0,GL11.GL_TEXTURE_INTERNAL_FORMAT)
            } finally {
                GlStateManager._bindTexture(previous)
                GlStateManager._activeTexture(previousActive)
            }
        }

        private fun colorFormat(internal: Int): Pair<Int,Int> = when(internal) {
            GL11.GL_RGBA8, SRGB8_ALPHA8, GL11.GL_RGBA -> GL11.GL_RGBA to GL11.GL_UNSIGNED_BYTE
            GL11.GL_RGB8, GL11.GL_RGB -> GL11.GL_RGB to GL11.GL_UNSIGNED_BYTE
            RGBA16F -> GL11.GL_RGBA to HALF_FLOAT
            RGBA32F -> GL11.GL_RGBA to GL11.GL_FLOAT
            else -> GL11.GL_RGBA to GL11.GL_UNSIGNED_BYTE
        }

        private fun depthType(internal: Int): Int = when(internal) {
            DEPTH_COMPONENT32F, DEPTH32F_STENCIL8 -> GL11.GL_FLOAT
            else -> GL11.GL_UNSIGNED_INT
        }

        private fun combinedFormat(internal: Int): Int = when(internal) {
            DEPTH_COMPONENT32F, DEPTH32F_STENCIL8 -> DEPTH32F_STENCIL8
            else -> DEPTH24_STENCIL8
        }

        private fun combinedFormatAndType(internal: Int): Pair<Int,Int> = when(internal) {
            DEPTH32F_STENCIL8 -> GL30.GL_DEPTH_STENCIL to FLOAT32_STENCIL8
            else -> GL30.GL_DEPTH_STENCIL to GL30.GL_UNSIGNED_INT_24_8
        }

        private fun drainErrors() {
            var guard = 0
            while(guard < 16) {
                if(GL11.glGetError() == GL11.GL_NO_ERROR) return
                guard++
            }
        }

        const val SRGB8_ALPHA8 = 0x8C43
        const val RGBA16F = 0x881A
        const val RGBA32F = 0x8814
        const val HALF_FLOAT = 0x140B
        const val DEPTH_COMPONENT32F = 0x8CAC
        const val DEPTH32F_STENCIL8 = 0x8CAD
        const val DEPTH24_STENCIL8 = 0x88F0
        const val FLOAT32_STENCIL8 = 0x8DAD
    }
}

/** The subset of raster state precise clipping changes and restores. */
private class RasterState(
    val depthEnabled: Boolean,
    val depthFunc: Int,
    val depthMask: Boolean,
    val colorMask: BooleanArray,
    val cullEnabled: Boolean,
    val scissorEnabled: Boolean,
    val scissor: IntArray,
)

/**
 * The precise clip engine.
 *
 * One CPU stack holds the cumulative clip of every active scope. An empty scope installs a
 * zero-size scissor so the block still runs exactly once but no native or recorded draw can reach
 * a pixel. An integral axis-aligned rectangle uses the hardware scissor directly. A fractional
 * axis-aligned rectangle keeps its exact floating-point geometry for later intersections and uses
 * the same hardware scissor whenever its pixel-centre set provably equals an integer box on the
 * live single-sample destination; otherwise, and for every rotated or sheared polygon, it uses an
 * owned stencil target shared by all nested scopes, seeded from and copied back to the real
 * destination. The stencil mask is the flattened intersection polygon, so nesting depth is bounded
 * by the CPU polygon, not by stencil bits.
 *
 * The logical [ClipShape] and the raster strategy are separate values. A fractional rectangle
 * whose scissor cannot be proven is still an [ClipShape.AxisRect]; only its install uses a mask.
 */
internal object PreciseClip {
    /** How the innermost cumulative clip is actually enforced on the live destination. */
    private enum class Raster { SCISSOR, STENCIL }

    private class Scope(
        val shape: ClipShape,
        val raster: Raster,
        /** The integer box installed for [Raster.SCISSOR]; null when the scope installs a mask. */
        val rasterScissor: ClipRect?,
        val scissorEnabled: Boolean,
        val scissor: IntArray,
    )

    private class OuterState(
        val drawFramebuffer: Int,
        val readFramebuffer: Int,
        val viewport: IntArray,
        val scissorEnabled: Boolean,
        val scissor: IntArray,
        val program: Int,
        val vertexArray: Int,
        val arrayBuffer: Int,
        val activeTexture: Int,
        val textureZero: Int,
        val stencilEnabled: Boolean,
        val stencilFunc: Int,
        val stencilRef: Int,
        val stencilValueMask: Int,
        val stencilFail: Int,
        val stencilDepthFail: Int,
        val stencilDepthPass: Int,
        val stencilBackFunc: Int,
        val stencilBackRef: Int,
        val stencilBackValueMask: Int,
        val stencilBackFail: Int,
        val stencilBackDepthFail: Int,
        val stencilBackDepthPass: Int,
        val stencilWriteMask: Int,
        val stencilBackWriteMask: Int,
        val stencilClearValue: Int,
        val depthClearValue: Double,
        val depthEnabled: Boolean,
        val depthFunc: Int,
        val depthMask: Boolean,
        val colorMask: BooleanArray,
        val cullEnabled: Boolean,
        val source: FramebufferInfo,
        val sourceFramebuffer: Int,
    )

    private val scopes = ArrayList<Scope>()
    private var target: ClipTarget? = null
    private var outer: OuterState? = null
    private var failure: String? = null
    private var failureReported = false

    private val intScratch: IntBuffer = BufferUtils.createIntBuffer(16)
    private val booleanScratch = BufferUtils.createByteBuffer(4)

    /** The number of scopes currently open; tests assert it returns to zero. */
    internal val depth get() = scopes.size

    /** The stencil target in use by a live outer scope, if any; tests assert its lifecycle. */
    internal val activeTarget get() = if(outer == null) null else target

    /** The most recent fail-closed reason, or null. */
    internal val lastFailure get() = failure

    /** The current destination's height in pixels, or zero when it cannot be read. */
    internal fun destinationHeight(): Int {
        val framebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
        return FramebufferQuery.read(framebuffer)?.height ?: 0
    }

    /** Reads the current GL viewport into [out] as `x, y, width, height`. */
    internal fun viewport(out: IntArray) {
        intScratch.clear()
        GL11.glGetIntegerv(GL11.GL_VIEWPORT,intScratch)
        for(index in out.indices) out[index] = intScratch.get(index)
    }

    /** Opens a scope whose cumulative clip is [quad] intersected with the parent. */
    fun begin(quad: ClipPolygon?): ClipShape {
        val parent = if(scopes.isEmpty()) externalShape() else scopes.last().shape
        var shape = ClipGeometry.intersect(parent,quad)
        var raster = Raster.SCISSOR
        var rasterScissor: ClipRect? = null
        var destinationHeight = -1
        if(shape is ClipShape.AxisRect) {
            // The raster choice belongs to this install, not to the shape: a later scope must
            // still intersect against the exact fractional edges.
            val destination = destinationInfo()
            val scissor = if(destination == null || FramebufferQuery.samples() > 1) {
                null
            } else {
                destinationHeight = destination.height
                ClipGeometry.axisRectScissor(
                    shape.rect,subpixelBits(),destination.width,destination.height
                )
            }
            if(scissor != null) {
                rasterScissor = scissor
            } else {
                raster = Raster.STENCIL
            }
        } else if(shape is ClipShape.Polygon) {
            raster = Raster.STENCIL
        }
        // `target` is retained storage; `outer` is the live target session. A new outermost mask
        // scope must seed and bind even when the storage was reused from an earlier scope, and a
        // scissor-only fractional entry must not create a target at all.
        if(raster == Raster.STENCIL && outer == null) {
            if(!ensureTarget()) {
                shape = ClipShape.Empty
                raster = Raster.SCISSOR
                rasterScissor = null
            }
        }
        val scissorEnabled = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)
        val scissor = IntArray(4)
        intScratch.clear()
        GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX,intScratch)
        for(index in 0..3) scissor[index] = intScratch.get(index)
        val scope = Scope(shape,raster,rasterScissor,scissorEnabled,scissor)
        scopes.add(scope)
        install(scope,destinationHeight)
        return shape
    }

    /** Closes the innermost scope and reinstalls the parent's clip. */
    fun end() {
        check(scopes.isNotEmpty()) { "the precise clip stack is empty" }
        val scope = scopes.removeAt(scopes.size - 1)
        if(scopes.isEmpty()) {
            try {
                if(outer != null) releaseTarget()
            } finally {
                // Target release restores the state captured during first activation, which may
                // include a parent scissor. The outer scope's entry box and enable state win last.
                restoreScissor(scope.scissorEnabled,scope.scissor)
            }
            return
        }
        restoreScissor(scope.scissorEnabled,scope.scissor)
        if(scope.raster != Raster.STENCIL) return
        // Only the nearest ancestor that owns a stencil mask describes the stencil image that must
        // be reinstalled. A nearer scissor-only ancestor keeps contributing through GL_SCISSOR_TEST,
        // which restoreScissor has just restored. Clearing the stencil here instead would also
        // erase an outer polygon's mask and let the rest of that scope draw unclipped.
        val maskAncestor = scopes.lastOrNull { it.raster == Raster.STENCIL }
        if(maskAncestor == null) {
            clearStencil()
        } else {
            installMask(maskPolygon(maskAncestor.shape))
        }
    }

    /** Releases the owned framebuffer and shader programs; called before the context dies. */
    fun close() {
        scopes.clear()
        target?.destroy()
        target = null
        outer = null
        ClipPipeline.close()
    }

    private fun ensureTarget(): Boolean {
        val sourceFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
        val source = FramebufferQuery.read(sourceFramebuffer)
            ?: return fail("the destination framebuffer has no readable colour attachment")
        val current = target
        val reusable = current != null &&
            current.width == source.width && current.height == source.height &&
            current.colorInternal == source.colorInternal &&
            current.sourceDepthInternal == source.depthInternal
        if(!reusable) {
            current?.destroy()
            target = ClipTarget.create(source)
            if(target == null) return fail("no complete stencil framebuffer for ${source.width}x${source.height}")
        }
        val created = target!!
        val state = captureOuter(sourceFramebuffer,source)
        outer = state
        if(!created.seed(source,sourceFramebuffer)) {
            reportFailure("seeding the clip framebuffer failed")
            restoreOuter(state)
            outer = null
            return false
        }
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,created.framebuffer)
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,created.framebuffer)
        GL11.glViewport(state.viewport[0],state.viewport[1],state.viewport[2],state.viewport[3])
        restoreRaster(stateDependentRaster(state))
        return true
    }

    private fun install(scope: Scope, destinationHeight: Int) {
        when(val shape = scope.shape) {
            is ClipShape.Empty -> setScissor(0,0,0,0,destinationHeight)
            is ClipShape.Scissor ->
                setScissor(shape.rect.left,shape.rect.top,shape.rect.width,shape.rect.height,destinationHeight)
            is ClipShape.AxisRect -> {
                if(scope.raster == Raster.SCISSOR) {
                    val rect = scope.rasterScissor
                        ?: error("a scissor raster without an integer box")
                    setScissor(rect.left,rect.top,rect.width,rect.height,destinationHeight)
                } else {
                    installMask(maskPolygon(shape))
                }
            }
            is ClipShape.Polygon -> installMask(shape.polygon)
        }
    }

    /** The stencil-mask outline of a shape that needs one. */
    private fun maskPolygon(shape: ClipShape): ClipPolygon {
        val polygon = when(shape) {
            is ClipShape.Polygon -> shape.polygon
            is ClipShape.AxisRect -> ClipPolygon().also {
                it.add(shape.rect.left,shape.rect.top)
                it.add(shape.rect.right,shape.rect.top)
                it.add(shape.rect.right,shape.rect.bottom)
                it.add(shape.rect.left,shape.rect.bottom)
            }
            is ClipShape.Scissor, is ClipShape.Empty -> ClipPolygon()
        }
        return polygon
    }

    /** The live destination's attachment formats and size, including its actual sample count. */
    private fun destinationInfo(): FramebufferInfo? {
        val framebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
        return FramebufferQuery.read(framebuffer)
    }

    /**
     * The device's vertex subpixel precision, floored at four bits.
     *
     * The value only widens the conservative scissor fallback; a driver that reports something
     * outside the supported range falls back to the four-bit guard, never to a narrower one.
     */
    private fun subpixelBits(): Int {
        val bits = GL11.glGetInteger(GL11.GL_SUBPIXEL_BITS)
        return if(bits in 4..16) bits else 4
    }

    /**
     * Draws [polygon] into the stencil buffer and leaves the equal-one test enabled.
     *
     * Colour writes are masked off, depth testing and culling are off, and the whole stencil image
     * is cleared first: content may draw anywhere, so a mask that only cleared its own bounding box
     * would leave stale passes outside it.
     */
    private fun installMask(polygon: ClipPolygon) {
        if(polygon.count < 3) return
        val created = target ?: return
        if(outer == null) return
        val raster = captureRaster()
        GlStateManager._disableScissorTest()
        GL11.glStencilMask(0xFF)
        GL11.glDisable(GL11.GL_STENCIL_TEST)
        GL11.glClearStencil(0)
        GL11.glClear(GL11.GL_STENCIL_BUFFER_BIT)
        GL11.glEnable(GL11.GL_STENCIL_TEST)
        GL11.glStencilFunc(GL11.GL_ALWAYS,1,0xFF)
        GL11.glStencilOp(GL11.GL_KEEP,GL11.GL_KEEP,GL11.GL_REPLACE)
        GL11.glStencilMask(0xFF)
        GlStateManager._colorMask(false,false,false,false)
        GlStateManager._disableDepthTest()
        GlStateManager._depthMask(false)
        GlStateManager._disableCull()
        try {
            val viewport = intScratch
            viewport.clear()
            GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewport)
            ClipPipeline.drawMask(polygon,IntArray(4) { viewport.get(it) },created.height)
        } finally {
            GL11.glStencilMask(0x00)
            GL11.glStencilFunc(GL11.GL_EQUAL,1,0xFF)
            GL11.glStencilOp(GL11.GL_KEEP,GL11.GL_KEEP,GL11.GL_KEEP)
            restoreRaster(raster)
        }
    }

    /** Removes the mask and disables the test, keeping the caller's raster state. */
    private fun clearStencil() {
        val raster = captureRaster()
        GlStateManager._disableScissorTest()
        GL11.glStencilMask(0xFF)
        GL11.glDisable(GL11.GL_STENCIL_TEST)
        GL11.glClearStencil(0)
        GL11.glClear(GL11.GL_STENCIL_BUFFER_BIT)
        GL11.glStencilMask(0x00)
        restoreRaster(raster)
    }

    private fun releaseTarget() {
        val created = target ?: return
        val state = outer
        if(state != null) {
            if(!created.copyBack(state.source,state.sourceFramebuffer)) {
                reportFailure("copying the clipped result back to the destination failed")
            }
            restoreOuter(state)
        }
        outer = null
    }

    private fun externalShape(): ClipShape? {
        if(!GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)) return null
        intScratch.clear()
        GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX,intScratch)
        val x = intScratch.get(0)
        val y = intScratch.get(1)
        val width = intScratch.get(2)
        val height = intScratch.get(3)
        if(width <= 0 || height <= 0) return ClipShape.Empty
        val destinationHeight = currentFramebufferHeight()
        if(destinationHeight <= 0) return ClipShape.Empty
        val top = destinationHeight - (y + height)
        return ClipShape.Scissor(ClipRect(x,top,x + width,top + height))
    }

    private fun currentFramebufferHeight(): Int {
        val framebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)
        return FramebufferQuery.read(framebuffer)?.height ?: 0
    }

    /**
     * Installs a top-left-origin integer clip as the hardware scissor.
     *
     * [knownHeight] is the destination height read for this same entry when the raster decision
     * already queried the destination, so the fractional path does not pay for the same attachment
     * query twice. A negative value asks for the live framebuffer height.
     */
    private fun setScissor(left: Int, top: Int, width: Int, height: Int, knownHeight: Int = -1) {
        // A retained target from an earlier scope is not the current destination. Query the live
        // framebuffer so an axis-only scope on a resized destination gets the right bottom edge.
        val destinationHeight = if(knownHeight > 0) knownHeight else currentFramebufferHeight()
        if(destinationHeight <= 0 || width <= 0 || height <= 0) {
            GlStateManager._enableScissorTest()
            GlStateManager._scissorBox(0,0,0,0)
            return
        }
        val bottom = destinationHeight - (top + height)
        GlStateManager._enableScissorTest()
        GlStateManager._scissorBox(left,bottom,width,height)
    }

    private fun restoreScissor(enabled: Boolean, box: IntArray) {
        // The box is state even while the test is disabled; restore it so a later enable sees the
        // caller's rectangle rather than whatever the clip last installed.
        GlStateManager._scissorBox(box[0],box[1],box[2],box[3])
        if(enabled) GlStateManager._enableScissorTest() else GlStateManager._disableScissorTest()
    }

    private fun captureRaster(): RasterState {
        booleanScratch.clear()
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK,booleanScratch)
        val colorMask = BooleanArray(4) { booleanScratch.get(it).toInt() != 0 }
        intScratch.clear()
        GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX,intScratch)
        return RasterState(
            GL11.glIsEnabled(GL11.GL_DEPTH_TEST),
            GL11.glGetInteger(GL11.GL_DEPTH_FUNC),
            GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK),
            colorMask,
            GL11.glIsEnabled(GL11.GL_CULL_FACE),
            GL11.glIsEnabled(GL11.GL_SCISSOR_TEST),
            IntArray(4) { intScratch.get(it) },
        )
    }

    private fun restoreRaster(state: RasterState) {
        if(state.depthEnabled) GlStateManager._enableDepthTest() else GlStateManager._disableDepthTest()
        GlStateManager._depthFunc(state.depthFunc)
        GlStateManager._depthMask(state.depthMask)
        GlStateManager._colorMask(state.colorMask[0],state.colorMask[1],state.colorMask[2],state.colorMask[3])
        if(state.cullEnabled) GlStateManager._enableCull() else GlStateManager._disableCull()
        restoreScissor(state.scissorEnabled,state.scissor)
    }

    private fun stateDependentRaster(state: OuterState) = RasterState(
        state.depthEnabled,state.depthFunc,state.depthMask,state.colorMask,state.cullEnabled,
        state.scissorEnabled,state.scissor
    )

    private fun captureOuter(sourceFramebuffer: Int, source: FramebufferInfo): OuterState {
        intScratch.clear()
        GL11.glGetIntegerv(GL11.GL_VIEWPORT,intScratch)
        val viewport = IntArray(4) { intScratch.get(it) }
        intScratch.clear()
        GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX,intScratch)
        val scissor = IntArray(4) { intScratch.get(it) }
        val activeTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
        GlStateManager._activeTexture(GL13.GL_TEXTURE0)
        val textureZero = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
        GlStateManager._activeTexture(activeTexture)
        val colorMask = BooleanArray(4)
        booleanScratch.clear()
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK,booleanScratch)
        for(index in 0..3) colorMask[index] = booleanScratch.get(index).toInt() != 0
        return OuterState(
            GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),
            GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING),
            viewport,
            GL11.glIsEnabled(GL11.GL_SCISSOR_TEST),
            scissor,
            GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM),
            GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING),
            GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING),
            activeTexture,
            textureZero,
            GL11.glIsEnabled(GL11.GL_STENCIL_TEST),
            GL11.glGetInteger(GL11.GL_STENCIL_FUNC),
            GL11.glGetInteger(GL11.GL_STENCIL_REF),
            GL11.glGetInteger(GL11.GL_STENCIL_VALUE_MASK),
            GL11.glGetInteger(GL11.GL_STENCIL_FAIL),
            GL11.glGetInteger(GL11.GL_STENCIL_PASS_DEPTH_FAIL),
            GL11.glGetInteger(GL11.GL_STENCIL_PASS_DEPTH_PASS),
            GL11.glGetInteger(GL20.GL_STENCIL_BACK_FUNC),
            GL11.glGetInteger(GL20.GL_STENCIL_BACK_REF),
            GL11.glGetInteger(GL20.GL_STENCIL_BACK_VALUE_MASK),
            GL11.glGetInteger(GL20.GL_STENCIL_BACK_FAIL),
            GL11.glGetInteger(GL20.GL_STENCIL_BACK_PASS_DEPTH_FAIL),
            GL11.glGetInteger(GL20.GL_STENCIL_BACK_PASS_DEPTH_PASS),
            GL11.glGetInteger(GL11.GL_STENCIL_WRITEMASK),
            GL11.glGetInteger(GL20.GL_STENCIL_BACK_WRITEMASK),
            GL11.glGetInteger(GL11.GL_STENCIL_CLEAR_VALUE),
            GL11.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE),
            GL11.glIsEnabled(GL11.GL_DEPTH_TEST),
            GL11.glGetInteger(GL11.GL_DEPTH_FUNC),
            GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK),
            colorMask,
            GL11.glIsEnabled(GL11.GL_CULL_FACE),
            source,
            sourceFramebuffer,
        )
    }

    private fun restoreOuter(state: OuterState) {
        GL20.glStencilMaskSeparate(GL11.GL_FRONT,state.stencilWriteMask)
        GL20.glStencilMaskSeparate(GL11.GL_BACK,state.stencilBackWriteMask)
        GL20.glStencilFuncSeparate(GL11.GL_FRONT,state.stencilFunc,state.stencilRef,state.stencilValueMask)
        GL20.glStencilFuncSeparate(GL11.GL_BACK,state.stencilBackFunc,state.stencilBackRef,state.stencilBackValueMask)
        GL20.glStencilOpSeparate(GL11.GL_FRONT,state.stencilFail,state.stencilDepthFail,state.stencilDepthPass)
        GL20.glStencilOpSeparate(
            GL11.GL_BACK,state.stencilBackFail,state.stencilBackDepthFail,state.stencilBackDepthPass
        )
        GL11.glClearStencil(state.stencilClearValue)
        if(state.stencilEnabled) GL11.glEnable(GL11.GL_STENCIL_TEST) else GL11.glDisable(GL11.GL_STENCIL_TEST)
        if(state.depthEnabled) GlStateManager._enableDepthTest() else GlStateManager._disableDepthTest()
        GlStateManager._depthFunc(state.depthFunc)
        GlStateManager._depthMask(state.depthMask)
        GL11.glClearDepth(state.depthClearValue)
        GlStateManager._colorMask(state.colorMask[0],state.colorMask[1],state.colorMask[2],state.colorMask[3])
        if(state.cullEnabled) GlStateManager._enableCull() else GlStateManager._disableCull()
        restoreScissor(state.scissorEnabled,state.scissor)
        GlStateManager._viewport(state.viewport[0],state.viewport[1],state.viewport[2],state.viewport[3])
        GL20.glUseProgram(state.program)
        GL30.glBindVertexArray(state.vertexArray)
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,state.arrayBuffer)
        GlStateManager._activeTexture(GL13.GL_TEXTURE0)
        GlStateManager._bindTexture(state.textureZero)
        GlStateManager._activeTexture(state.activeTexture)
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER,state.drawFramebuffer)
        if(state.readFramebuffer != state.drawFramebuffer) {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,state.readFramebuffer)
        }
    }

    private fun fail(reason: String): Boolean {
        reportFailure(reason)
        return false
    }

    private fun reportFailure(reason: String) {
        failure = reason
        if(failureReported) return
        failureReported = true
        dslLogger.error("precise clipping is unavailable, rendering is suppressed inside the scope: $reason")
    }
}

/**
 * Runs [block] exactly once under the clip [quad], between two flushes.
 *
 * [flush] is called before the clip changes and again before it is restored, so queued native
 * vertices and the recorded display list are submitted while the state they were recorded under
 * is still active. The second flush and the state restoration run in `finally`; an exception from
 * the block propagates unchanged and the next draw starts outside the scope.
 */
internal inline fun runClipped(quad: ClipPolygon?, crossinline flush: () -> Unit, block: () -> Unit) {
    flush()
    PreciseClip.begin(quad)
    var failure: Throwable? = null
    try {
        block()
    } catch(throwable: Throwable) {
        failure = throwable
    } finally {
        try {
            flush()
        } catch(throwable: Throwable) {
            val pending = failure
            if(pending == null) failure = throwable else pending.addSuppressed(throwable)
        }
        try {
            PreciseClip.end()
        } catch(throwable: Throwable) {
            // Restoration must still be attempted, but it must never replace the block's exception.
            // Attach the cleanup failure to the original so the first failure remains the cause.
            val pending = failure
            if(pending == null) failure = throwable else pending.addSuppressed(throwable)
        }
    }
    failure?.let { throw it }
}
