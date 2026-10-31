package io.github.u2894638479.kotlinmcuibackend

import com.mojang.blaze3d.platform.GlStateManager
import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL15
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL30
import java.nio.FloatBuffer

/**
 * The two tiny programs precise clipping needs.
 *
 * They are deliberately not [GradientPipeline]: the mask only writes the stencil buffer (colour
 * writes are masked off by the caller) and the depth copy only writes `gl_FragDepth`. Compiling
 * from constants keeps the packaged mod and the hidden test context on the same source, and the
 * objects live until [close], which the Minecraft close hook and the GPU harness call before the
 * context disappears.
 *
 * Every call snapshots the program, vertex-array, array-buffer and texture bindings it touches and
 * restores the actual values, so it can run between native draws without leaving the platform's
 * cached state describing something else.
 */
internal object ClipPipeline {
    private const val MASK_VERTEX = """
#version 150

in vec2 aPosition;

void main() {
    gl_Position = vec4(aPosition, 0.0, 1.0);
}
"""

    private const val MASK_FRAGMENT = """
#version 150

out vec4 fragColor;

void main() {
    fragColor = vec4(0.0);
}
"""

    private const val DEPTH_VERTEX = """
#version 150

out vec2 vTexCoord;

void main() {
    vec2 corner = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    vTexCoord = corner;
    gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
}
"""

    private const val DEPTH_FRAGMENT = """
#version 150

uniform sampler2D uDepth;
in vec2 vTexCoord;
out vec4 fragColor;

void main() {
    // Fetch the exact texel under this fragment. Filtering, wrap and a non-default compare mode
    // on the source depth texture must not alter a one-to-one depth copy.
    gl_FragDepth = texelFetch(uDepth, ivec2(gl_FragCoord.xy), 0).r;
    fragColor = vec4(0.0);
}
"""

    private var maskProgram = 0
    private var maskArray = 0
    private var maskBuffer = 0
    private var depthProgram = 0
    private var depthArray = 0
    private var depthTextureUniform = -1
    private var vertexData: FloatBuffer = BufferUtils.createFloatBuffer(64)

    /** Test/inspection views; production only uses [close]. */
    internal val maskProgramHandle get() = maskProgram
    internal val depthProgramHandle get() = depthProgram

    /**
     * Fills the stencil buffer with [polygon].
     *
     * The caller has already turned the colour mask off, disabled depth testing and culling, and
     * enabled the stencil test with an always-pass function and replace-on-pass. The polygon is in
     * framebuffer pixels; this converts it through the same viewport the content uses.
     */
    fun drawMask(polygon: ClipPolygon, viewport: IntArray, framebufferHeight: Int) {
        if(polygon.count < 3) return
        // Snapshot first: lazy shader/VAO/buffer creation binds its own objects, so taking the
        // previous state afterwards would restore those initialization bindings, not the caller's.
        val previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM)
        val previousArray = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING)
        val previousBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING)
        try {
            ensureMask()
            if(vertexData.capacity() < polygon.count * 2) {
                vertexData = BufferUtils.createFloatBuffer(polygon.count * 2)
            }
            vertexData.clear()
            val x = viewport[0].toFloat()
            val y = viewport[1].toFloat()
            val width = viewport[2].toFloat()
            val height = viewport[3].toFloat()
            for(index in 0 until polygon.count) {
                vertexData.put((polygon.xs[index] - x) / width * 2f - 1f)
                vertexData.put(1f - (polygon.ys[index] - (framebufferHeight - y - height)) / height * 2f)
            }
            vertexData.flip()
            GL20.glUseProgram(maskProgram)
            GL30.glBindVertexArray(maskArray)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,maskBuffer)
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER,vertexData,GL15.GL_STREAM_DRAW)
            GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN,0,polygon.count)
        } finally {
            GL20.glUseProgram(previousProgram)
            GL30.glBindVertexArray(previousArray)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,previousBuffer)
        }
    }

    /**
     * Copies one depth texture into the current draw framebuffer with `gl_FragDepth`.
     *
     * The caller supplies the full-viewport, depth-writing state. Sampling uses texture unit zero;
     * the active unit and its binding are restored.
     */
    fun drawDepth(depthTexture: Int) {
        // Snapshot before ensureDepth(): its lazy VAO creation binds the zero VAO in its finally.
        val previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM)
        val previousArray = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING)
        val previousActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
        GlStateManager._activeTexture(GL13.GL_TEXTURE0)
        val previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
        try {
            ensureDepth()
            GL20.glUseProgram(depthProgram)
            GL30.glBindVertexArray(depthArray)
            GlStateManager._activeTexture(GL13.GL_TEXTURE0)
            GlStateManager._bindTexture(depthTexture)
            GL20.glUniform1i(depthTextureUniform,0)
            GL11.glDrawArrays(GL11.GL_TRIANGLES,0,3)
        } finally {
            GlStateManager._activeTexture(GL13.GL_TEXTURE0)
            GlStateManager._bindTexture(previousTexture)
            GlStateManager._activeTexture(previousActiveTexture)
            GL20.glUseProgram(previousProgram)
            GL30.glBindVertexArray(previousArray)
        }
    }

    /** Releases both programs and their vertex arrays; idempotent. */
    fun close() {
        if(maskProgram != 0 && GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) == maskProgram) GL20.glUseProgram(0)
        if(depthProgram != 0 && GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) == depthProgram) GL20.glUseProgram(0)
        if(maskBuffer != 0) {
            if(GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING) == maskBuffer) GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,0)
            GL15.glDeleteBuffers(maskBuffer)
        }
        if(maskArray != 0) {
            if(GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING) == maskArray) GL30.glBindVertexArray(0)
            GL30.glDeleteVertexArrays(maskArray)
        }
        if(depthArray != 0) {
            if(GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING) == depthArray) GL30.glBindVertexArray(0)
            GL30.glDeleteVertexArrays(depthArray)
        }
        if(maskProgram != 0) GL20.glDeleteProgram(maskProgram)
        if(depthProgram != 0) GL20.glDeleteProgram(depthProgram)
        maskProgram = 0
        maskArray = 0
        maskBuffer = 0
        depthProgram = 0
        depthArray = 0
        depthTextureUniform = -1
    }

    private fun ensureMask() {
        if(maskProgram != 0) return
        var vertex = 0
        var fragment = 0
        var program = 0
        var array = 0
        var buffer = 0
        try {
            vertex = compile(GL20.GL_VERTEX_SHADER,MASK_VERTEX,"clip mask vertex")
            fragment = compile(GL20.GL_FRAGMENT_SHADER,MASK_FRAGMENT,"clip mask fragment")
            program = GL20.glCreateProgram()
            check(program != 0) { "glCreateProgram returned 0" }
            GL20.glAttachShader(program,vertex)
            GL20.glAttachShader(program,fragment)
            GL20.glBindAttribLocation(program,0,"aPosition")
            GL20.glLinkProgram(program)
            check(GL20.glGetProgrami(program,GL20.GL_LINK_STATUS) != 0) {
                "the clip mask program failed to link: ${GL20.glGetProgramInfoLog(program)}"
            }
            array = GL30.glGenVertexArrays()
            buffer = GL15.glGenBuffers()
            check(array != 0 && buffer != 0) { "glGenVertexArrays/glGenBuffers returned 0" }
            GL30.glBindVertexArray(array)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,buffer)
            GL20.glEnableVertexAttribArray(0)
            GL20.glVertexAttribPointer(0,2,GL11.GL_FLOAT,false,8,0L)
            maskProgram = program
            maskArray = array
            maskBuffer = buffer
        } catch(throwable: Throwable) {
            if(buffer != 0) GL15.glDeleteBuffers(buffer)
            if(array != 0) GL30.glDeleteVertexArrays(array)
            if(program != 0) GL20.glDeleteProgram(program)
            throw throwable
        } finally {
            if(vertex != 0) GL20.glDeleteShader(vertex)
            if(fragment != 0) GL20.glDeleteShader(fragment)
            GL30.glBindVertexArray(0)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,0)
        }
    }

    private fun ensureDepth() {
        if(depthProgram != 0) return
        var vertex = 0
        var fragment = 0
        var program = 0
        var array = 0
        try {
            vertex = compile(GL20.GL_VERTEX_SHADER,DEPTH_VERTEX,"clip depth vertex")
            fragment = compile(GL20.GL_FRAGMENT_SHADER,DEPTH_FRAGMENT,"clip depth fragment")
            program = GL20.glCreateProgram()
            check(program != 0) { "glCreateProgram returned 0" }
            GL20.glAttachShader(program,vertex)
            GL20.glAttachShader(program,fragment)
            GL20.glLinkProgram(program)
            check(GL20.glGetProgrami(program,GL20.GL_LINK_STATUS) != 0) {
                "the clip depth program failed to link: ${GL20.glGetProgramInfoLog(program)}"
            }
            val uniform = GL20.glGetUniformLocation(program,"uDepth")
            check(uniform >= 0) { "the clip depth program did not expose uDepth" }
            array = GL30.glGenVertexArrays()
            check(array != 0) { "glGenVertexArrays returned 0" }
            depthProgram = program
            depthArray = array
            depthTextureUniform = uniform
        } catch(throwable: Throwable) {
            if(array != 0) GL30.glDeleteVertexArrays(array)
            if(program != 0) GL20.glDeleteProgram(program)
            throw throwable
        } finally {
            if(vertex != 0) GL20.glDeleteShader(vertex)
            if(fragment != 0) GL20.glDeleteShader(fragment)
            GL30.glBindVertexArray(0)
        }
    }

    private fun compile(type: Int, source: String, name: String): Int {
        val shader = GL20.glCreateShader(type)
        check(shader != 0) { "glCreateShader returned 0 for the $name shader" }
        GL20.glShaderSource(shader,source)
        GL20.glCompileShader(shader)
        if(GL20.glGetShaderi(shader,GL20.GL_COMPILE_STATUS) == 0) {
            val log = GL20.glGetShaderInfoLog(shader)
            GL20.glDeleteShader(shader)
            error("the $name shader failed to compile: $log")
        }
        return shader
    }
}
