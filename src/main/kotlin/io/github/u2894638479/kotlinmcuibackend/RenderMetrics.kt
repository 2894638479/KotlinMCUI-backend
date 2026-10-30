package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.container.DslScreen
import net.minecraft.client.Minecraft
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL15.*
import org.lwjgl.opengl.GL33.*

/** Opt-in measurements of the root's CPU interval, actual indexed draws and asynchronous GPU time. */
internal object RenderMetrics {
    val enabled = System.getProperty("kotlinmcui.render.stats") == "true"
    private var active = false
    private var frame = 0L
    private var calls = 0
    private var currentQuery = -1
    private val queries = IntArray(16)
    private val queryFrames = LongArray(16)
    private val pending = BooleanArray(16)
    private var initialized = false
    private var supported = false
    var draws = 0
    var vertices = 0
    var batches = 0
    var sortNanos = 0L
    var assertNanos = 0L
    var replayNanos = 0L

    @JvmStatic
    fun drawCall() { if(active) calls++ }

    fun beginFrame() {
        if(!enabled) return
        if(!initialized) {
            val capabilities = GL.getCapabilities()
            supported = capabilities.OpenGL33 || capabilities.GL_ARB_timer_query
            if(supported) for(i in queries.indices) queries[i] = glGenQueries()
            println("RENDERCAPS timer_query=$supported")
            println("RENDERDEVICE renderer=${GL11.glGetString(GL11.GL_RENDERER)} " +
                "vendor=${GL11.glGetString(GL11.GL_VENDOR)} version=${GL11.glGetString(GL11.GL_VERSION)}")
            initialized = true
        }
        if(supported) for(i in queries.indices) {
            if(pending[i] && glGetQueryObjecti(queries[i],GL_QUERY_RESULT_AVAILABLE) != 0) {
                println("RENDERGPU frame=${queryFrames[i]} gpu_us=${glGetQueryObjectui64(queries[i],GL_QUERY_RESULT)/1000}")
                pending[i] = false
            }
        }
        frame++
        calls = 0
        draws = 0
        vertices = 0
        batches = 0
        sortNanos = 0
        assertNanos = 0
        replayNanos = 0
        currentQuery = -1
        // Other render instrumentation may already own the elapsed-time target.
        if(supported && glGetQueryi(GL_TIME_ELAPSED,GL_CURRENT_QUERY) == 0) {
            val slot = pending.indexOfFirst { !it }
            if(slot >= 0) {
                currentQuery = slot
                glBeginQuery(GL_TIME_ELAPSED,queries[slot])
            }
        }
        active = true
    }

    fun endFrame(root: DslRoot, started: Long, mode: String, verified: Boolean) {
        if(!enabled) return
        val cpuNanos = System.nanoTime()-started
        active = false
        if(currentQuery >= 0) {
            glEndQuery(GL_TIME_ELAPSED)
            pending[currentQuery] = true
            queryFrames[currentQuery] = frame
            currentQuery = -1
        }
        // Read existing screen build/layout timers after closing both measured intervals.
        var frontendNanos = 0L
        for(child in root.children) if(child is DslScreen && child.dataStore.frameBeginNano >= started) {
            frontendNanos += (child.dataStore.debugOverlay.dslRenderTimeMs*1e6).toLong()
        }
        val minecraft = Minecraft.getInstance()
        val target = minecraft.mainRenderTarget
        val window = minecraft.window
        println("RENDERFRAME frame=$frame mode=$mode verified=$verified " +
            "fb_width=${target.width} fb_height=${target.height} " +
            "screen_width=${window.screenWidth} screen_height=${window.screenHeight} gui_scale=${window.guiScale} " +
            "draws=$draws vertices=$vertices " +
            "batches=$batches gpu_calls=$calls sort_us=${sortNanos/1000} assert_us=${assertNanos/1000} " +
            "replay_us=${replayNanos/1000} frontend_us=${frontendNanos/1000} cpu_us=${cpuNanos/1000}")
    }
}
