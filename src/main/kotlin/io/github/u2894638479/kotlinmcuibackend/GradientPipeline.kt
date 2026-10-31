package io.github.u2894638479.kotlinmcuibackend

import org.joml.Matrix4f
import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL14
import org.lwjgl.opengl.GL15
import org.lwjgl.opengl.GL20
import org.lwjgl.opengl.GL30
import java.nio.FloatBuffer

/**
 * The private OpenGL program that draws the primitive overloads.
 *
 * It is a small hand-written program rather than a `ShaderInstance`: the vertex payload is a
 * private 25-float format that carries a whole quad's corner colours, so it does not fit any
 * vanilla vertex format, and compiling it from a string constant means the packaged mod and the
 * development client load exactly the same shader with no resource-reload registration at all.
 *
 * The fragment shader evaluates one bilinear field per quad in the quad's original local
 * coordinate (0..1 across the untransformed rect), with the four corners premultiplied first and
 * interpolated in float. Triangles pass one premultiplied colour per vertex and the rasterizer
 * interpolates it barycentrically. A textured primitive multiplies that premultiplied gradient by
 * the premultiplied texel (`rgb * a, a`), so texture alpha and tint alpha each apply once.
 *
 * The output is premultiplied and the blend equation is source-over for **both** colour and
 * alpha: `ONE, ONE_MINUS_SRC_ALPHA` on every channel. Minecraft's `defaultBlendFunc` writes source
 * alpha instead of preserving destination alpha, which is not the same operation on a transparent
 * target, so this path sets its own factors.
 *
 * All touched GL state is sampled from the driver and restored in `finally`; the pipeline never
 * calls `RenderSystem` (so it is usable from a bare test GLFW context), and restoring the actual
 * values also keeps `GlStateManager`'s caches consistent because they describe the same state.
 * Framebuffer sRGB is disabled while drawing and restored afterwards: UI blending is defined on
 * the encoded sRGB values, as the original path did.
 */
internal object GradientPipeline {
    private const val VERTEX_SHADER = """
#version 150

in vec3 aPosition;
in vec3 aGradient;
in vec4 aCorner0;
in vec4 aCorner1;
in vec4 aCorner2;
in vec4 aCorner3;
in vec2 aTexCoord;
in float aMode;

uniform mat4 uModelViewProjection;

out vec2 vGradient;
out vec4 vVertexColor;
out vec4 vCorner0;
out vec4 vCorner1;
out vec4 vCorner2;
out vec4 vCorner3;
out vec2 vTexCoord;
flat out int vMode;

vec4 premultiplied(vec4 straight) {
    return vec4(straight.rgb * straight.a, straight.a);
}

void main() {
    vec4 clip = uModelViewProjection * vec4(aPosition, 1.0);
    // Multiplying the whole clip position by the original homogeneous w leaves the projected
    // position unchanged after the divide, while making every varying interpolate at the point
    // on the untransformed surface. With w = 1 this is the ordinary affine path.
    gl_Position = vec4(clip.xyz * aGradient.z, clip.w * aGradient.z);
    vGradient = aGradient.xy;
    vVertexColor = premultiplied(aCorner0);
    vCorner0 = premultiplied(aCorner0);
    vCorner1 = premultiplied(aCorner1);
    vCorner2 = premultiplied(aCorner2);
    vCorner3 = premultiplied(aCorner3);
    vTexCoord = aTexCoord;
    vMode = int(aMode + 0.5);
}
"""

    private const val FRAGMENT_SHADER = """
#version 150

uniform sampler2D uTexture;
uniform vec4 uColorModulator;

in vec2 vGradient;
in vec4 vVertexColor;
in vec4 vCorner0;
in vec4 vCorner1;
in vec4 vCorner2;
in vec4 vCorner3;
in vec2 vTexCoord;
flat in int vMode;

out vec4 fragColor;

void main() {
    vec4 source;
    if((vMode & 2) != 0) {
        source = vVertexColor;
    } else {
        float u = vGradient.x;
        float v = vGradient.y;
        source = vCorner0 * ((1.0 - u) * (1.0 - v))
               + vCorner1 * (u * (1.0 - v))
               + vCorner2 * ((1.0 - u) * v)
               + vCorner3 * (u * v);
    }
    if((vMode & 1) != 0) {
        vec4 texel = texture(uTexture, vTexCoord);
        source *= vec4(texel.rgb * texel.a, texel.a);
    }
    // The modulator is a straight vanilla shader colour. On a premultiplied source the
    // straight-space operation rgb *= m.rgb, a *= m.a becomes rgb *= m.rgb * m.a, a *= m.a.
    source *= vec4(uColorModulator.rgb * uColorModulator.a, uColorModulator.a);
    fragColor = source;
}
"""

    /** Attribute locations bound before linking; the mesh layout writes the same order. */
    private val ATTRIBUTES = arrayOf("aPosition","aGradient","aCorner0","aCorner1","aCorner2","aCorner3","aTexCoord","aMode")

    private var program = 0
    private var vertexArray = 0
    private var vertexBuffer = 0
    private var uniformMvp = -1
    private var uniformTexture = -1
    private var uniformModulator = -1
    private val matrixData: FloatBuffer = BufferUtils.createFloatBuffer(16)
    private var vertexData: FloatBuffer = BufferUtils.createFloatBuffer(GradientMesh.FLOATS_PER_VERTEX * 6)

    /** Test/inspection views of the native handles; production only uses them through [close]. */
    internal val programHandle get() = program
    internal val vertexArrayHandle get() = vertexArray
    internal val vertexBufferHandle get() = vertexBuffer

    /**
     * Releases the program and its vertex array and buffer on the current render thread.
     *
     * It is called from `Minecraft.close()` before the window and its GL context are destroyed,
     * and is idempotent. The shader is compiled from a constant, so a resource-pack reload never
     * invalidates it and the objects intentionally live until the context dies rather than being
     * recreated (and leaked) on every reload.
     */
    fun close() {
        val oldProgram = program
        val oldArray = vertexArray
        val oldBuffer = vertexBuffer
        if(oldProgram == 0 && oldArray == 0 && oldBuffer == 0) return
        if(oldProgram != 0) {
            if(GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) == oldProgram) GL20.glUseProgram(0)
            GL20.glDeleteProgram(oldProgram)
        }
        if(oldArray != 0) {
            if(GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING) == oldArray) GL30.glBindVertexArray(0)
            GL30.glDeleteVertexArrays(oldArray)
        }
        if(oldBuffer != 0) {
            if(GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING) == oldBuffer) GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,0)
            GL15.glDeleteBuffers(oldBuffer)
        }
        program = 0
        vertexArray = 0
        vertexBuffer = 0
        uniformMvp = -1
        uniformTexture = -1
        uniformModulator = -1
    }

    /** Draws [mesh] with [modelViewProjection] into whatever framebuffer is bound, blending over it. */
    fun draw(modelViewProjection: Matrix4f, mesh: GradientMesh, textureId: Int, colorModulator: FloatArray) {
        val floats = mesh.vertexCount * GradientMesh.FLOATS_PER_VERTEX
        if(floats == 0) return

        val previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM)
        val previousArray = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING)
        val previousBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING)
        val previousActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
        GL13.glActiveTexture(GL13.GL_TEXTURE0)
        val previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
        val blend = GL11.glIsEnabled(GL11.GL_BLEND)
        val depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST)
        val cull = GL11.glIsEnabled(GL11.GL_CULL_FACE)
        val srgb = GL11.glIsEnabled(GL30.GL_FRAMEBUFFER_SRGB)
        val sourceRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB)
        val destinationRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB)
        val sourceAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA)
        val destinationAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA)
        val equationRgb = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB)
        val equationAlpha = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_ALPHA)
        try {
            // Compile before touching anything else, but after the state above is captured: the
            // one-time setup binds its own VAO and buffer.
            ensureProgram()
            GL11.glDisable(GL11.GL_DEPTH_TEST)
            GL11.glDisable(GL11.GL_CULL_FACE)
            GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB)
            GL11.glEnable(GL11.GL_BLEND)
            GL20.glBlendEquationSeparate(GL14.GL_FUNC_ADD,GL14.GL_FUNC_ADD)
            GL14.glBlendFuncSeparate(
                GL11.GL_ONE,GL11.GL_ONE_MINUS_SRC_ALPHA,
                GL11.GL_ONE,GL11.GL_ONE_MINUS_SRC_ALPHA
            )

            GL20.glUseProgram(program)
            GL30.glBindVertexArray(vertexArray)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,vertexBuffer)
            upload(mesh,floats)

            matrixData.clear()
            // JOML writes at the current position without advancing it; the buffer is already
            // positioned at zero and limited to the sixteen floats glUniformMatrix4fv reads.
            modelViewProjection.get(matrixData)
            matrixData.position(0)
            matrixData.limit(16)
            GL20.glUniformMatrix4fv(uniformMvp,false,matrixData)
            GL20.glUniform1i(uniformTexture,0)
            GL20.glUniform4f(uniformModulator,colorModulator[0],colorModulator[1],colorModulator[2],colorModulator[3])
            GL13.glActiveTexture(GL13.GL_TEXTURE0)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,textureId)
            GL11.glDrawArrays(GL11.GL_TRIANGLES,0,mesh.vertexCount)
        } finally {
            GL13.glActiveTexture(GL13.GL_TEXTURE0)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,previousTexture)
            GL13.glActiveTexture(previousActiveTexture)
            GL20.glUseProgram(previousProgram)
            GL30.glBindVertexArray(previousArray)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,previousBuffer)
            GL20.glBlendEquationSeparate(equationRgb,equationAlpha)
            GL14.glBlendFuncSeparate(sourceRgb,destinationRgb,sourceAlpha,destinationAlpha)
            setEnabled(GL11.GL_BLEND,blend)
            setEnabled(GL11.GL_DEPTH_TEST,depth)
            setEnabled(GL11.GL_CULL_FACE,cull)
            setEnabled(GL30.GL_FRAMEBUFFER_SRGB,srgb)
        }
    }

    private fun upload(mesh: GradientMesh, floats: Int) {
        if(vertexData.capacity() < floats) {
            var capacity = vertexData.capacity()
            while(capacity < floats) capacity *= 2
            vertexData = BufferUtils.createFloatBuffer(capacity)
        }
        vertexData.clear()
        vertexData.put(mesh.data,0,floats)
        vertexData.flip()
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER,vertexData,GL15.GL_STATIC_DRAW)
    }

    private fun setEnabled(capability: Int, enabled: Boolean) {
        if(enabled) GL11.glEnable(capability) else GL11.glDisable(capability)
    }

    private fun ensureProgram() {
        if(program != 0) return
        initialize(VERTEX_SHADER,FRAGMENT_SHADER)
    }

    /**
     * Builds the program, vertex array and buffer from [vertexSource] and [fragmentSource].
     *
     * The sources are separate parameters so a test can force each failure stage (compile,
     * link, uniform lookup) and prove the partial objects are deleted. Production always calls
     * the constant sources above; no resource reload goes through here.
     *
     * Every failure path deletes whatever was created in this call and leaves the three handles
     * zero, so the next call starts clean instead of adopting a half-initialised program.
     */
    internal fun initialize(vertexSource: String, fragmentSource: String) {
        check(program == 0) { "the gradient program is already initialised" }
        var vertex = 0
        var fragment = 0
        var linked = 0
        var array = 0
        var buffer = 0
        try {
            vertex = compile(GL20.GL_VERTEX_SHADER,vertexSource,"vertex")
            fragment = compile(GL20.GL_FRAGMENT_SHADER,fragmentSource,"fragment")
            linked = GL20.glCreateProgram()
            check(linked != 0) { "glCreateProgram returned 0" }
            GL20.glAttachShader(linked,vertex)
            GL20.glAttachShader(linked,fragment)
            for(location in ATTRIBUTES.indices) GL20.glBindAttribLocation(linked,location,ATTRIBUTES[location])
            GL20.glLinkProgram(linked)
            check(GL20.glGetProgrami(linked,GL20.GL_LINK_STATUS) != 0) {
                "the gradient program failed to link: ${GL20.glGetProgramInfoLog(linked)}"
            }
            val mvp = GL20.glGetUniformLocation(linked,"uModelViewProjection")
            val texture = GL20.glGetUniformLocation(linked,"uTexture")
            val modulator = GL20.glGetUniformLocation(linked,"uColorModulator")
            check(mvp >= 0 && texture >= 0 && modulator >= 0) {
                "the gradient program did not expose its uniforms"
            }

            array = GL30.glGenVertexArrays()
            buffer = GL15.glGenBuffers()
            check(array != 0 && buffer != 0) { "glGenVertexArrays/glGenBuffers returned 0" }
            GL30.glBindVertexArray(array)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,buffer)
            var offset = 0L
            val stride = GradientMesh.FLOATS_PER_VERTEX * 4
            for(location in ATTRIBUTES.indices) {
                val components = GradientMesh.COMPONENTS[location]
                GL20.glEnableVertexAttribArray(location)
                GL20.glVertexAttribPointer(location,components,GL11.GL_FLOAT,false,stride,offset)
                offset += components * 4L
            }
            uniformMvp = mvp
            uniformTexture = texture
            uniformModulator = modulator
            program = linked
            vertexArray = array
            vertexBuffer = buffer
        } catch(throwable: Throwable) {
            if(buffer != 0) GL15.glDeleteBuffers(buffer)
            if(array != 0) GL30.glDeleteVertexArrays(array)
            if(linked != 0) GL20.glDeleteProgram(linked)
            uniformMvp = -1
            uniformTexture = -1
            uniformModulator = -1
            throw throwable
        } finally {
            if(vertex != 0) GL20.glDeleteShader(vertex)
            if(fragment != 0) GL20.glDeleteShader(fragment)
            GL30.glBindVertexArray(0)
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,0)
        }
    }

    private fun compile(type: Int, source: String, name: String): Int {
        val shader = GL20.glCreateShader(type)
        check(shader != 0) { "glCreateShader returned 0 for the gradient $name shader" }
        GL20.glShaderSource(shader,source)
        GL20.glCompileShader(shader)
        if(GL20.glGetShaderi(shader,GL20.GL_COMPILE_STATUS) == 0) {
            val log = GL20.glGetShaderInfoLog(shader)
            GL20.glDeleteShader(shader)
            error("the gradient $name shader failed to compile: $log")
        }
        return shader
    }
}
