package io.github.u2894638479.kotlinmcuibackend

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.VertexConsumer
import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.backend.fillRect
import io.github.u2894638479.kotlinmcui.context.DslScaleContext
import io.github.u2894638479.kotlinmcui.image.ImageHolder
import io.github.u2894638479.kotlinmcui.image.ImageSource
import io.github.u2894638479.kotlinmcui.image.ImageStrategy
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.ColorArray
import io.github.u2894638479.kotlinmcui.math.Measure
import io.github.u2894638479.kotlinmcui.math.MeasureArray
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.*
import io.github.u2894638479.kotlinmcui.math.transform.Transform
import io.github.u2894638479.kotlinmcui.text.DslFont
import io.github.u2894638479.kotlinmcui.text.DslGlyph
import io.github.u2894638479.kotlinmcui.text.DslRenderableChar
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.font.glyphs.BakedGlyph
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil
import net.minecraft.client.renderer.LightTexture
import net.minecraft.client.renderer.RenderType
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.item.enchantment.Enchantments
import org.joml.Matrix4f
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL13
import kotlin.math.roundToInt

/** The drawing kinds a batch boundary has to distinguish: mc gives each its own render type. */
private const val KIND_FILL = 0
private const val KIND_TEXTURE = 1
private const val KIND_TEXT = 2

internal object Renderer: DslRootRenderer<GuiGraphics> {
    override val guiScale get() = Minecraft.getInstance().window.guiScale

    /**
     * Measurement hooks, off unless a system property asks for them.
     *
     * `-Dkotlinmcui.flush.stats=true` counts replay batches and measures their CPU submission time.
     * Native item and tooltip draws are not included in that batch count.
     */
    private val flushStats = System.getProperty("kotlinmcui.flush.stats") != null
    private var flushCount = 0L
    private var flushNanos = 0L
    private var lastFrameCount = 0L
    private var lastFrameNanos = 0L
    private var alternations = 0L
    private var lastFrameAlternations = 0L

    /** Scissor boundaries, the one kind of submit reordering cannot merge away. */
    private var scissorSubmits = 0L
    private var lastFrameScissorSubmits = 0L

    internal fun takeFrameScissorSubmits(): Long {
        val delta = scissorSubmits - lastFrameScissorSubmits
        lastFrameScissorSubmits = scissorSubmits
        return delta
    }

    /**
     * Order analysis, off unless `-Dkotlinmcui.order.stats=true`.
     *
     * Every draw is reduced to the one thing a sorter can use: its kind and its rectangle. Consecutive
     * draws of one kind become one run, because that is the batch a reordering backend would emit.
     */
    private val orderStats = System.getProperty("kotlinmcui.order.stats") != null
    private var runCount = 0
    private var runKind = IntArray(256)
    private var runLeft = FloatArray(256)
    private var runTop = FloatArray(256)
    private var runRight = FloatArray(256)
    private var runBottom = FloatArray(256)

    /** Start a frame's draw record; the sorter works on one frame at a time. */
    internal fun beginFrameTrace() {
        verifier?.beginFrame()
        runCount = 0
        // A frame that threw while drawing must not leave its half-recorded list to the next one.
        drawCount = 0
        vertexCount = 0
        typeCount = 0
        lastRunType = -1
    }

    /** How many runs the frame's declared order produced. */
    internal val tracedRuns get() = runCount

    private fun recordOrder(kind: Int, left: Float, top: Float, right: Float, bottom: Float) {
        val last = runCount - 1
        if(last >= 0 && runKind[last] == kind) {
            if(left < runLeft[last]) runLeft[last] = left
            if(top < runTop[last]) runTop[last] = top
            if(right > runRight[last]) runRight[last] = right
            if(bottom > runBottom[last]) runBottom[last] = bottom
            return
        }
        if(runCount == runKind.size) {
            val capacity = runCount * 2
            runKind = runKind.copyOf(capacity)
            runLeft = runLeft.copyOf(capacity)
            runTop = runTop.copyOf(capacity)
            runRight = runRight.copyOf(capacity)
            runBottom = runBottom.copyOf(capacity)
        }
        runKind[runCount] = kind
        runLeft[runCount] = left
        runTop[runCount] = top
        runRight[runCount] = right
        runBottom[runCount] = bottom
        runCount++
    }

    private fun recordOrder(kind: Int, rect: Rect) {
        val left = rect.left.pixelsOrElse<Float> { return }
        val top = rect.top.pixelsOrElse<Float> { return }
        val right = rect.right.pixelsOrElse<Float> { return }
        val bottom = rect.bottom.pixelsOrElse<Float> { return }
        recordOrder(kind, left, top, right, bottom)
    }

    private fun overlaps(a: Int, b: Int) =
        runLeft[a] < runRight[b] && runLeft[b] < runRight[a] &&
            runTop[a] < runBottom[b] && runTop[b] < runBottom[a]

    /** Whether every earlier run that overlaps [j] has already been drawn. */
    private fun available(j: Int, done: BooleanArray): Boolean {
        for(i in 0 until j) {
            if(done[i] || !overlaps(i, j)) continue
            return false
        }
        return true
    }

    /**
     * A kind-only greedy estimate for the legacy diagnostic trace.
     *
     * Two draws that do not overlap can swap without changing a pixel, so only the overlapping pairs pin the
     * order; any order that keeps those pairs is the same picture. This walks such an order, sticking to the
     * current kind whenever one is available and switching only when the overlap constraints force it - the
     * number it returns is an upper bound on the optimum, so it is only an estimate of possible
     * batching. Actual batches also distinguish textures and glyph render types.
     */
    internal fun takeFrameOrderSwitches(): Int {
        if(!orderStats || runCount == 0) return 0
        val n = runCount
        val done = BooleanArray(n)
        var current = -1
        var switches = 0
        repeat(n) {
            var pick = -1
            for(j in 0 until n) {
                if(!done[j] && runKind[j] == current && available(j, done)) { pick = j; break }
            }
            if(pick < 0) {
                for(j in 0 until n) if(!done[j] && available(j, done)) { pick = j; break }
                if(pick < 0) return switches
                if(runKind[pick] != current) switches++
            }
            done[pick] = true
            current = runKind[pick]
        }
        return switches
    }

    /** The type switches since the previous call: the floor on how many submits a barrier costs. */
    internal fun takeFrameAlternations(): Long {
        val delta = alternations - lastFrameAlternations
        lastFrameAlternations = alternations
        return delta
    }

    /** The batch submits since the previous call: one number per frame. */
    internal fun takeFrameFlushes(): Long {
        val delta = flushCount - lastFrameCount
        lastFrameCount = flushCount
        return delta
    }

    /** The microseconds spent submitting since the previous call. */
    internal fun takeFrameFlushNanos(): Long {
        val delta = flushNanos - lastFrameNanos
        lastFrameNanos = flushNanos
        return delta
    }

    /** Whether the frame trace should be printed. */
    internal val tracingFlushes get() = flushStats

    /**
     * Reordering is on by default; `-Dkotlinmcui.order.reorder=false` replays the same vertices in
     * declaration order, merging only adjacent draws of the same type.
     *
     * Each draw appends its screen-space vertices to a display list. The optimized order keeps every
     * overlapping pair in declaration order and groups independent draws of equal render types.
     */
    private val reorder = System.getProperty("kotlinmcui.order.reorder") != "false"
    private val configuredWindow = System.getProperty("kotlinmcui.order.window")?.toInt()?.also {
        require(it >= 0) { "kotlinmcui.order.window must be non-negative" }
    }

    /**
     * The safety net under the sorter, on whenever [reorder] is on.
     *
     * After sorting, every pair that overlaps must still be in declared order; a violation throws
     * rather than draw a different picture. `-Dkotlinmcui.order.assert=false` turns it off, for
     * profiling or negative-control tests.
     */
    private val assertOrder = reorder && System.getProperty("kotlinmcui.order.assert") != "false"
    private val verifier = if(System.getProperty("kotlinmcui.order.verify") == "true") ReplayVerifier() else null
    init { require(verifier == null || reorder) { "order verification requires reordering to be enabled" } }
    private var referenceOrder = IntArray(64)
    internal val orderMode get() = when {
        !reorder -> "ordered"
        configuredWindow == null -> "adaptive"
        configuredWindow == 0 -> "global"
        else -> "window$configuredWindow"
    }
    internal val verifyingOrder get() = verifier != null

    /** One recorded draw: its kind, the batch it belongs to, the vertices it owns, and their box. */
    private var drawCount = 0
    private var drawKind = IntArray(64)
    private var drawType = IntArray(64)
    private var drawFirst = IntArray(64)
    private var drawVerts = IntArray(64)
    private var drawTexture = arrayOfNulls<ResourceLocation>(64)
    private var drawText = arrayOfNulls<RenderType>(64)
    private var drawLeft = FloatArray(64)
    private var drawTop = FloatArray(64)
    private var drawRight = FloatArray(64)
    private var drawBottom = FloatArray(64)

    /**
     * The frame's batch types, one row per distinct key, so a key stays the same across the barriers
     * that split a frame into several display lists.
     */
    private var typeCount = 0
    private var typeKind = IntArray(32)
    private var typeTexture = arrayOfNulls<ResourceLocation>(32)
    private var typeText = arrayOfNulls<RenderType>(32)

    /** The type of the last batch that went out this frame, for the alternation count. */
    private var lastRunType = -1

    /** The vertex pool: parallel arrays, so appending a vertex is a handful of stores and no object. */
    private var vertexCount = 0
    private var vx = FloatArray(512)
    private var vy = FloatArray(512)
    private var vz = FloatArray(512)
    private var vColor = IntArray(512)
    private var vu = FloatArray(512)
    private var vv = FloatArray(512)
    private var vLightU = IntArray(512)
    private var vLightV = IntArray(512)

    /**
     * The gradient payload of a vertex, frozen when the primitive call returns.
     *
     * `vGradU/V` are the quad's local coordinate and `vGradW` the corner's original homogeneous
     * weight (1 for an affine pose). `vC0..vC3` are the four straight corner colours of the quad,
     * or the single vertex colour of a triangle; `vMode` says which shape and whether it is
     * textured. Text vertices leave these at their defaults and never enter this pipeline.
     */
    private var vGradU = FloatArray(512)
    private var vGradV = FloatArray(512)
    private var vGradW = FloatArray(512)
    private var vC0 = IntArray(512)
    private var vC1 = IntArray(512)
    private var vC2 = IntArray(512)
    private var vC3 = IntArray(512)
    private var vMode = IntArray(512)

    /** The sort's output and whatever it needs to get there; all reused, so a frame allocates none. */
    private var orderIdx = IntArray(64)
    private val drawOrder = DrawOrder()
    private var positionAt = IntArray(64)
    private var checkLeft = FloatArray(64)
    private var checkTop = FloatArray(64)
    private var checkRight = FloatArray(64)
    private var checkBottom = FloatArray(64)

    /** The draw being recorded, if any. Draws do not nest, so one slot describes the whole list. */
    private var openKind = KIND_FILL
    private var openTexture: ResourceLocation? = null
    private var openText: RenderType? = null
    private var openFirst = 0
    private var openLeft = 0f
    private var openTop = 0f
    private var openRight = 0f
    private var openBottom = 0f

    /** A quad's four corners in `(lt, rt, lb, rb)` order, and one projected point. Both reused. */
    private val cornerX = FloatArray(4)
    private val cornerY = FloatArray(4)
    private val cornerW = FloatArray(4)
    private val affineW = floatArrayOf(1f,1f,1f,1f)

    /** The packed payload for one replay batch, a scratch for one immediate fallback, and one mvp. */
    private val batchMesh = GradientMesh()
    private val immediateMesh = GradientMesh()
    private val modelViewProjection = Matrix4f()

    /** Validated primitive arguments, reused so a call writes no temporary float array. */
    private val primitive = PrimitiveSnapshot()

    /** One projected clip polygon, its four frozen edges, the viewport and the entry MVP. */
    private val clipQuad = ClipPolygon()
    private val clipEdges = FloatArray(4)
    private val clipViewport = IntArray(4)
    private val clipMvp = Matrix4f()

    /** The frame is over: whatever the decorators left in the list is replayed now. */
    internal fun endFrame(renderParam: GuiGraphics) {
        commit(renderParam)
        renderParam.flush()
        verifier?.endFrame()
    }

    private fun appendVertex(x: Float, y: Float, z: Float, color: Int, u: Float, v: Float, lightU: Int, lightV: Int) {
        val i = reserveVertex()
        vx[i] = x
        vy[i] = y
        vz[i] = z
        vColor[i] = color
        vu[i] = u
        vv[i] = v
        vLightU[i] = lightU
        vLightV[i] = lightV
        noteBounds(x,y)
    }

    /**
     * Appends one gradient vertex.
     *
     * The values are copied now; the caller may rewrite its arrays and holders as soon as the
     * primitive call returns. [gradientW] is the corner's original homogeneous weight, and
     * [c0]..[c3] are straight encoded RGBA - the program premultiplies them where they are used.
     */
    private fun appendGradientVertex(
        x: Float,
        y: Float,
        z: Float,
        gradientU: Float,
        gradientV: Float,
        gradientW: Float,
        c0: Color,
        c1: Color,
        c2: Color,
        c3: Color,
        textureU: Float,
        textureV: Float,
        mode: Int,
    ) {
        val i = reserveVertex()
        vx[i] = x
        vy[i] = y
        vz[i] = z
        vGradU[i] = gradientU
        vGradV[i] = gradientV
        vGradW[i] = gradientW
        vC0[i] = c0.rgbaInt
        vC1[i] = c1.rgbaInt
        vC2[i] = c2.rgbaInt
        vC3[i] = c3.rgbaInt
        vu[i] = textureU
        vv[i] = textureV
        vMode[i] = mode
        noteBounds(x,y)
    }

    /** Widens the open draw's recorded box to include one finished vertex. */
    private fun noteBounds(x: Float, y: Float) {
        if(x < openLeft) openLeft = x
        if(x > openRight) openRight = x
        if(y < openTop) openTop = y
        if(y > openBottom) openBottom = y
    }

    /** Grows the pools if needed and returns the next free slot, updating the open draw's bounds. */
    private fun reserveVertex(): Int {
        if(vertexCount == vx.size) {
            val capacity = vx.size * 2
            vx = vx.copyOf(capacity)
            vy = vy.copyOf(capacity)
            vz = vz.copyOf(capacity)
            vColor = vColor.copyOf(capacity)
            vu = vu.copyOf(capacity)
            vv = vv.copyOf(capacity)
            vLightU = vLightU.copyOf(capacity)
            vLightV = vLightV.copyOf(capacity)
            vGradU = vGradU.copyOf(capacity)
            vGradV = vGradV.copyOf(capacity)
            vGradW = vGradW.copyOf(capacity)
            vC0 = vC0.copyOf(capacity)
            vC1 = vC1.copyOf(capacity)
            vC2 = vC2.copyOf(capacity)
            vC3 = vC3.copyOf(capacity)
            vMode = vMode.copyOf(capacity)
        }
        return vertexCount++
    }

    /**
     * The [VertexConsumer] that records instead of drawing.
     *
     * It is layout-agnostic on purpose - each call sets one field and [endVertex] appends the vertex -
     * because callers disagree about the order of `uv` and `color`. The transformation is the
     * platform's own: it is inherited from `VertexConsumer.vertex(Matrix4f,...)`, so the recorded
     * coordinates are the final ones and no matrix is kept with the draw.
     */
    private class Recorder(private val list: Renderer): VertexConsumer {
        private var px = 0f
        private var py = 0f
        private var pz = 0f
        private var color = 0
        private var u = 0f
        private var v = 0f
        private var lightU = 0
        private var lightV = 0

        override fun vertex(d: Double, e: Double, f: Double): VertexConsumer {
            px = d.toFloat()
            py = e.toFloat()
            pz = f.toFloat()
            return this
        }

        /** Packed back-to-front, so the four bytes survive the round trip through [vColor]. */
        override fun color(i: Int, j: Int, k: Int, l: Int): VertexConsumer {
            color = ((l and 255) shl 24) or ((i and 255) shl 16) or ((j and 255) shl 8) or (k and 255)
            return this
        }

        override fun uv(f: Float, g: Float): VertexConsumer {
            u = f
            v = g
            return this
        }

        override fun overlayCoords(i: Int, j: Int): VertexConsumer = this

        override fun uv2(i: Int, j: Int): VertexConsumer {
            lightU = i
            lightV = j
            return this
        }

        override fun normal(f: Float, g: Float, h: Float): VertexConsumer = this

        override fun defaultColor(i: Int, j: Int, k: Int, l: Int) {}

        override fun unsetDefaultColor() {}

        override fun endVertex() {
            list.appendVertex(px,py,pz,color,u,v,lightU,lightV)
        }
    }

    private val recorder = Recorder(this)

    /** The sink the shared primitive emission writes into; it appends to the frame's pools. */
    private val gradientSink = object : GradientVertexSink {
        override fun vertex(
            x: Float,
            y: Float,
            z: Float,
            gradientU: Float,
            gradientV: Float,
            gradientW: Float,
            c0: Color,
            c1: Color,
            c2: Color,
            c3: Color,
            textureU: Float,
            textureV: Float,
            mode: Int,
        ) = appendGradientVertex(x,y,z,gradientU,gradientV,gradientW,c0,c1,c2,c3,textureU,textureV,mode)
    }

    private fun beginDraw(kind: Int, texture: ResourceLocation?, text: RenderType?) {
        openKind = kind
        openTexture = texture
        openText = text
        openFirst = vertexCount
        openLeft = Float.MAX_VALUE
        openTop = Float.MAX_VALUE
        openRight = -Float.MAX_VALUE
        openBottom = -Float.MAX_VALUE
    }

    /**
     * Closes the open draw, giving it a type key.
     *
     * The key is what a batch is: equal keys may share one submit, different keys may not - a key
     * change is a draw call. A draw that emitted no vertices leaves nothing behind.
     */
    private fun endDraw() {
        if(vertexCount == openFirst) return
        if(drawCount == drawKind.size) {
            val capacity = drawKind.size * 2
            drawKind = drawKind.copyOf(capacity)
            drawType = drawType.copyOf(capacity)
            drawFirst = drawFirst.copyOf(capacity)
            drawVerts = drawVerts.copyOf(capacity)
            drawTexture = drawTexture.copyOf(capacity)
            drawText = drawText.copyOf(capacity)
            drawLeft = drawLeft.copyOf(capacity)
            drawTop = drawTop.copyOf(capacity)
            drawRight = drawRight.copyOf(capacity)
            drawBottom = drawBottom.copyOf(capacity)
            positionAt = positionAt.copyOf(capacity)
            checkLeft = FloatArray(capacity)
            checkTop = FloatArray(capacity)
            checkRight = FloatArray(capacity)
            checkBottom = FloatArray(capacity)
        }
        val key = typeKeyOf(openKind,openTexture,openText)
        val i = drawCount++
        if(RenderMetrics.enabled) RenderMetrics.draws++
        drawKind[i] = openKind
        drawType[i] = key
        drawFirst[i] = openFirst
        drawVerts[i] = vertexCount - openFirst
        drawTexture[i] = openTexture
        drawText[i] = openText
        drawLeft[i] = openLeft
        drawTop[i] = openTop
        drawRight[i] = openRight
        drawBottom[i] = openBottom
    }

    /**
     * The key of a batch type: equal keys may share one submit, different keys may not.
     *
     * It is assigned by first appearance in the frame, which costs a scan over the handful of types a
     * frame uses and no map. The table survives a barrier, so a type that appears on both sides of one
     * keeps its key and the alternation count can be taken across the whole frame.
     */
    private fun typeKeyOf(kind: Int, texture: ResourceLocation?, text: RenderType?): Int {
        for(i in 0 until typeCount) {
            if(typeKind[i] != kind) continue
            if(kind == KIND_TEXTURE && typeTexture[i] != texture) continue
            if(kind == KIND_TEXT && typeText[i] !== text) continue
            return i
        }
        if(typeCount == typeKind.size) {
            val capacity = typeKind.size * 2
            typeKind = typeKind.copyOf(capacity)
            typeTexture = typeTexture.copyOf(capacity)
            typeText = typeText.copyOf(capacity)
        }
        val key = typeCount++
        typeKind[key] = kind
        typeTexture[key] = texture
        typeText[key] = text
        return key
    }

    /** Opens a draw, lets [block] record into it, and closes it; a draw that emitted nothing is dropped. */
    private inline fun record(kind: Int, texture: ResourceLocation? = null, text: RenderType? = null, block: (VertexConsumer) -> Unit) {
        beginDraw(kind,texture,text)
        block(recorder)
        endDraw()
    }

    /** The same open/emit/close cycle for a gradient primitive. */
    private inline fun recordGradient(kind: Int, texture: ResourceLocation? = null, block: (GradientVertexSink) -> Unit) {
        beginDraw(kind,texture,null)
        block(gradientSink)
        endDraw()
    }

    /**
     * The assertion's own overlap: recomputed from the recorded vertices instead of the cached box.
     *
     * It means the same thing as the sorter's overlap test - two draws that share a pixel pin each other's order -
     * but it is a second implementation on purpose. A cached box that was never updated, or updated with
     * the wrong draw, blinds the sorter and is caught here; a slack pixel would instead have made the
     * assertion reject orders the sorter is allowed to produce.
     */
    private fun rebuildCheckBounds(count: Int) {
        for(draw in 0 until count) {
            var l = Float.MAX_VALUE
            var t = Float.MAX_VALUE
            var r = -Float.MAX_VALUE
            var b = -Float.MAX_VALUE
            for(i in drawFirst[draw] until drawFirst[draw]+drawVerts[draw]) {
                val x = vx[i]
                val y = vy[i]
                if(x < l) l = x
                if(x > r) r = x
                if(y < t) t = y
                if(y > b) b = y
            }
            checkLeft[draw] = l
            checkTop[draw] = t
            checkRight[draw] = r
            checkBottom[draw] = b
        }
    }

    private fun vertexOverlap(a: Int, b: Int) =
        checkLeft[a] < checkRight[b] && checkLeft[b] < checkRight[a] &&
            checkTop[a] < checkBottom[b] && checkTop[b] < checkBottom[a]

    /**
     * Puts the recorded draws in replay order.
     *
     * The declared order is a hard constraint only where two draws overlap: a pixel both can touch
     * must be painted in that order. Elsewhere the order is free, so the sorter takes any draw of the
     * current type whose overlapping predecessors are all out, and only switches type when the
     * constraints leave nothing else - a switch is a batch boundary, not a mistake.
     */
    private fun sortDraws() {
        val n = drawCount
        val started = if(RenderMetrics.enabled) System.nanoTime() else 0L
        val window = configuredWindow ?: if(n <= 512) 0 else 128
        val size = if(window == 0) n else window
        orderIdx = drawOrder.sort(n,drawType,drawLeft,drawTop,drawRight,drawBottom,reorder,window)
        val sortedAt = if(RenderMetrics.enabled) System.nanoTime() else 0L
        if(RenderMetrics.enabled) RenderMetrics.sortNanos += sortedAt-started
        // Recompute coverage from vertices independently of the sorter's cached boxes.
        if(assertOrder) {
            rebuildCheckBounds(n)
            java.util.Arrays.fill(positionAt,0,n,-1)
            for(slot in 0 until n) {
                val draw = orderIdx[slot]
                check(draw in 0 until n && positionAt[draw] == -1) { "draw order is not a permutation" }
                check(draw/size == slot/size) { "draw order crossed its window boundary" }
                positionAt[draw] = slot
            }
            var first = 0
            while(first < n) {
                val end = minOf(n,first+size)
                for(a in first until end) for(b in a+1 until end) {
                    if(positionAt[a] < positionAt[b] || !vertexOverlap(a,b)) continue
                    throw IllegalStateException(
                        "kotlinmcui reorder inverted an overlapping pair: ${describe(a)} declared before " +
                            "${describe(b)}, replayed at ${positionAt[a]} and ${positionAt[b]}"
                    )
                }
                first = end
            }
        }
        if(RenderMetrics.enabled) RenderMetrics.assertNanos += System.nanoTime()-sortedAt
    }

    private fun describe(index: Int) = "${when(drawKind[index]) {
        KIND_FILL -> "fill"
        KIND_TEXT -> "text"
        else -> "texture"
    }} ${drawTexture[index] ?: drawText[index]} rect=[" +
        "${drawLeft[index]},${drawTop[index]},${drawRight[index]},${drawBottom[index]}]"

    /**
     * Replays the list in the sorted order, one submit per run of equal type keys.
     *
     * A run is one batch: a text run goes into [GuiGraphics.getBuffer] (submitted by the next
     * flush), and a colour or textured run is one draw of the gradient program. Counted per run,
     * so `count` keeps meaning "batches that went out" in both modes.
     */
    private fun commit(renderParam: GuiGraphics) {
        if(drawCount == 0) return
        sortDraws()
        if(RenderMetrics.enabled) RenderMetrics.vertices += vertexCount
        val sorted = orderIdx
        val check = verifier
        if(check == null) replay(renderParam,true)
        else {
            renderParam.flush()
            if(referenceOrder.size < drawCount) referenceOrder = IntArray(drawCount)
            for(i in 0 until drawCount) referenceOrder[i] = i
            try {
                check.compare { optimized ->
                    orderIdx = if(optimized) sorted else referenceOrder
                    replay(renderParam,optimized)
                }
            } finally { orderIdx = sorted }
        }
        drawCount = 0
        vertexCount = 0
    }

    private fun replay(renderParam: GuiGraphics, measured: Boolean) {
        val started = if(RenderMetrics.enabled) System.nanoTime() else 0L
        var i = 0
        while(i < drawCount) {
            val key = drawType[orderIdx[i]]
            // Counted here rather than over the declared draws: this is the sequence that is submitted.
            if(measured) {
                if(lastRunType >= 0 && key != lastRunType) alternations++
                lastRunType = key
            }
            var j = i + 1
            while(j < drawCount && drawType[orderIdx[j]] == key) j++
            val start = if(flushStats && measured) System.nanoTime() else 0L
            // A text run leaves its batch in the buffer source, so the next run has to flush it.
            renderParam.flush()
            emitRun(renderParam,i,j)
            if(measured) {
                if(flushStats) flushNanos += System.nanoTime() - start
                flushCount++
                if(RenderMetrics.enabled) RenderMetrics.batches++
            }
            i = j
        }
        renderParam.flush()
        if(measured && RenderMetrics.enabled) RenderMetrics.replayNanos += System.nanoTime()-started
    }

    /** One batch: [from],[to) is a maximal run of one type key in [orderIdx]. */
    private fun emitRun(renderParam: GuiGraphics, from: Int, to: Int) {
        val first = orderIdx[from]
        when(drawKind[first]) {
            KIND_TEXT -> emitText(renderParam,first,from,to)
            KIND_TEXTURE -> emitGradientRun(from,to,drawTexture[first])
            else -> emitGradientRun(from,to,null)
        }
    }

    /**
     * Writes a run into the glyph buffer the framework already uses for text.
     *
     * Text cannot go through the gradient program: its shader samples the lightmap, and only the
     * text render type sets that up. The recorded vertices are already transformed, so the
     * identity matrix keeps the platform from applying the pose a second time.
     */
    private fun emitText(renderParam: GuiGraphics, first: Int, from: Int, to: Int) {
        val type = drawText[first] ?: return
        val buffer = renderParam.bufferSource.getBuffer(type)
        for(k in from until to) {
            val draw = orderIdx[k]
            val end = drawFirst[draw] + drawVerts[draw]
            for(v in drawFirst[draw] until end) {
                buffer.vertex(vx[v].toDouble(),vy[v].toDouble(),vz[v].toDouble())
                    .color(vColor[v])
                    .uv(vu[v],vv[v])
                    .uv2(vLightU[v],vLightV[v])
                    .endVertex()
            }
        }
    }

    /**
     * Packs one run of colour-only or textured primitives and draws it with the gradient program.
     *
     * The run may mix quads and triangle lists of the same type key: each vertex carries the shape
     * it belongs to and, for a quad, all four corners of its field. Nothing here changes the type
     * key, so differently tinted quads are still one batch.
     */
    private fun emitGradientRun(from: Int, to: Int, texture: ResourceLocation?) {
        val textureId = if(texture == null) 0 else resolveTexture(texture)
        batchMesh.clear()
        for(k in from until to) {
            val draw = orderIdx[k]
            val end = drawFirst[draw] + drawVerts[draw]
            for(v in drawFirst[draw] until end) {
                batchMesh.vertexPacked(
                    vx[v],vy[v],vz[v],
                    vGradU[v],vGradV[v],vGradW[v],
                    vC0[v],vC1[v],vC2[v],vC3[v],
                    vu[v],vv[v],vMode[v]
                )
            }
        }
        drawMesh(batchMesh,textureId)
    }

    /** A first load uploads and binds the image; restore through the platform's cached API. */
    private fun resolveTexture(texture: ResourceLocation): Int {
        val previousActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE)
        RenderSystem.activeTexture(GL13.GL_TEXTURE0)
        val previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
        return try {
            val manager = Minecraft.getInstance().textureManager
            // A failed first load may register the missing texture but return the unloaded original.
            manager.getTexture(texture)
            manager.getTexture(texture).id
        } finally {
            RenderSystem.bindTexture(previousTexture)
            RenderSystem.activeTexture(previousActive)
        }
    }

    /** Draws one packed mesh where the current pose and GUI projection put it. */
    private fun drawMesh(mesh: GradientMesh, textureId: Int) {
        modelViewProjection.set(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix())
        GradientPipeline.draw(modelViewProjection,mesh,textureId,RenderSystem.getShaderColor())
    }

    /** The whole-primitive fallback for a corner with no positive-w image: draw it unprojected. */
    private fun drawUnprojectedQuad(xs: FloatArray, ys: FloatArray, lt: Color, rt: Color, lb: Color, rb: Color) {
        immediateMesh.clear()
        PrimitiveEmit.quad(immediateMesh,identity,xs,ys,affineW,lt,rt,lb,rb)
        drawMesh(immediateMesh,0)
    }

    /** The corners of an axis-aligned rect in the order the quad contract emits them. */
    private fun corners(left: Float, top: Float, right: Float, bottom: Float) {
        cornerX[0] = left; cornerX[1] = right; cornerX[2] = left; cornerX[3] = right
        cornerY[0] = top; cornerY[1] = top; cornerY[2] = bottom; cornerY[3] = bottom
    }

    /** A draw the display list cannot place: the list is replayed first, then the draw happens. */
    private fun barrier(renderParam: GuiGraphics) {
        commit(renderParam)
    }

    init {
        if(flushStats) Runtime.getRuntime().addShutdownHook(Thread {
            val average = if(flushCount == 0L) 0L else flushNanos / 1000 / flushCount
            println("FLUSHSTATS count=$flushCount total_ms=${flushNanos / 1_000_000} avg_us=$average")
        })
    }


    /** A frame end or a scope change cannot wait for the next draw: get the queue out now. */
    private fun forceSubmit(renderParam: GuiGraphics) {
        scissorSubmits++
        // The scissors are raster state: what is inside them may be reordered, what is outside may not.
        commit(renderParam)
    }

    private fun note(kind: Int, rect: Rect) {
        if(!orderStats) return
        val left = rect.left.pixelsOrElse<Float> { return }
        val top = rect.top.pixelsOrElse<Float> { return }
        val right = rect.right.pixelsOrElse<Float> { return }
        val bottom = rect.bottom.pixelsOrElse<Float> { return }
        recordOrder(kind, left, top, right, bottom)
    }

    /** The same trace from values already validated and snapshotted for a primitive. */
    private fun note(kind: Int, bounds: FloatArray) {
        if(orderStats) recordOrder(kind, bounds[0], bounds[1], bounds[2], bounds[3])
    }

    /**
     * The triangle list's traced box, read at the stride fixed by its overload.
     *
     * A triangle list has no rectangle, so the sorter gets the closest one: the box it can touch.
     * Textured lists must skip `u, v`, otherwise UV values would be folded into the geometry.
     */
    private fun noteTriangles(kind: Int, vertices: MeasureArray, stride: Int) {
        if(!orderStats) return
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var index = 0
        while(index < vertices.size) {
            val x = vertices[index].raw.toFloat()
            val y = vertices[index + 1].raw.toFloat()
            if(x < minX) minX = x
            if(x > maxX) maxX = x
            if(y < minY) minY = y
            if(y > maxY) maxY = y
            index += stride
        }
        if(minX <= maxX) recordOrder(kind, minX, minY, maxX, maxY)
    }

    context(renderParam:GuiGraphics, ctx: DslScaleContext)
    override fun renderButton(rect: Rect, highlighted: Boolean, active: Boolean, color: Color) {
        if(rect.isEmpty) return
        note(KIND_TEXTURE, rect)
        var textureY = 0
        if(highlighted) textureY += 20
        if(active) textureY += 40
        val uvOuter = Rect(0.px,textureY.px,200.px,textureY.px + 20.px)
        val image = ImageHolder(ImageSource.Resource("minecraft:textures/gui/slider.png"),256.px,256.px)
        ImageStrategy.nineSlice(uvOuter,uvOuter.expand(-3.px),ctx.scale).render(rect,image,color)
    }

    /**
     * Draw one quad with one bilinear colour field.
     *
     * [lt], [rt], [lb] and [rb] are the four values of that field at the corners of the
     * **untransformed** rect; a vertex records its local `(u, v)` and all four straight corners.
     * The geometry is the contracted pair `(lt, rt, lb)` and `(rt, rb, lb)`, and the fragment
     * shader evaluates the same field on both sides of the diagonal, so a colour square that is
     * affine along neither axis is not split into two flat triangles.
     *
     * A projective transform is applied to the corners here and each corner's original `w` travels
     * with the vertex, which keeps the field's coordinate perspective-correct. A corner at or
     * behind the eye keeps the existing whole-primitive fallback.
     */
    context(renderParam: GuiGraphics)
    override fun renderQuad(rect: Rect, lt: Color, rt: Color, lb: Color, rb: Color) {
        val values = primitive.quad
        if(!primitive.readQuad(rect)) return
        val l = values[0]
        val t = values[1]
        val r = values[2]
        val b = values[3]
        note(KIND_FILL, values)
        val matrix = renderParam.pose().last().pose()
        if(perspective == null) {
            corners(l,t,r,b)
            recordGradient(KIND_FILL) { sink ->
                PrimitiveEmit.quad(sink,matrix,cornerX,cornerY,affineW,lt,rt,lb,rb)
            }
            return
        }
        if(!PrimitiveGeometry.projectQuad(l,t,r,b,matrix,perspective,cornerX,cornerY,cornerW)) {
            // A corner at or behind the eye has no screen position, so this draw cannot be
            // turned into vertices a sorter could place: it is a barrier, then the same
            // unprojected whole quad the previous path drew.
            barrier(renderParam)
            corners(l,t,r,b)
            drawUnprojectedQuad(cornerX,cornerY,lt,rt,lb,rb)
            return
        }
        // The corners already contain the pose, so the identity matrix keeps the platform from
        // applying it a second time.
        recordGradient(KIND_FILL) { sink ->
            PrimitiveEmit.quad(sink,identity,cornerX,cornerY,cornerW,lt,rt,lb,rb)
        }
    }

    /**
     * Draw one textured quad.
     *
     * The input is validated and snapshotted before any command is opened. An empty or pending
     * holder draws nothing; an invalid id or unsupported source keeps this textured path and binds
     * the platform missing texture, with the same geometry, normalised UVs and corner tints.
     *
     * The gradient coordinate is independent of the UV: repetition or cropping changes what the
     * texel contributes, never where the corner colours are sampled. The fragment shader
     * multiplies the premultiplied gradient by the premultiplied texel, so texture alpha and tint
     * alpha are each applied once.
     */
    context(renderParam: GuiGraphics)
    override fun renderQuad(
        rect: Rect, lt: Color, rt: Color, lb: Color, rb: Color, image: ImageHolder, uv: Rect
    ) {
        val values = primitive.quad
        if(!primitive.readQuad(rect)) return
        if(image.source == null) return
        if(!primitive.readImage(image)) return
        if(!primitive.readUv(uv)) return
        val texture = PrimitiveInput.textureOf(image.source) ?: return
        note(KIND_TEXTURE, values)
        val l = values[0]
        val t = values[1]
        val r = values[2]
        val b = values[3]
        val u0 = primitive.uv[0]
        val v0 = primitive.uv[1]
        val u1 = primitive.uv[2]
        val v1 = primitive.uv[3]
        val matrix = renderParam.pose().last().pose()
        if(perspective == null) {
            corners(l,t,r,b)
            recordGradient(KIND_TEXTURE, texture) { sink ->
                PrimitiveEmit.texturedQuad(sink,matrix,cornerX,cornerY,affineW,u0,u1,v0,v1,lt,rt,lb,rb)
            }
            return
        }
        if(PrimitiveGeometry.projectQuad(l,t,r,b,matrix,perspective,cornerX,cornerY,cornerW)) {
            recordGradient(KIND_TEXTURE, texture) { sink ->
                PrimitiveEmit.texturedQuad(sink,identity,cornerX,cornerY,cornerW,u0,u1,v0,v1,lt,rt,lb,rb)
            }
            return
        }
        // A corner with no positive-w image: record the whole quad at its declared rectangle,
        // which is what this overload did before it learned to project.
        corners(l,t,r,b)
        recordGradient(KIND_TEXTURE, texture) { sink ->
            PrimitiveEmit.texturedQuad(sink,matrix,cornerX,cornerY,affineW,u0,u1,v0,v1,lt,rt,lb,rb)
        }
    }

    context(renderParam: GuiGraphics)
    override fun renderTriangles(vertices: MeasureArray, colors: ColorArray) {
        PrimitiveInput.requireTriangleStructure(vertices.size,colors.size,PrimitiveInput.XY_STRIDE)
        // Both arrays empty is the contract's legal no-op; a nonempty list was validated above.
        if(colors.size == 0) return
        if(!PrimitiveInput.measuresDrawable(vertices,PrimitiveInput.XY_STRIDE)) return
        noteTriangles(KIND_FILL,vertices,PrimitiveInput.XY_STRIDE)
        val matrix = renderParam.pose().last().pose()
        val projected = perspective
        recordGradient(KIND_FILL) { sink ->
            // The projected preflight runs before the first vertex is written, so a failed
            // projection leaves the sink untouched and the unprojected list is the whole draw.
            if(projected == null || !PrimitiveEmit.triangles(sink,matrix,vertices,colors,false,0f,0f,projected)) {
                PrimitiveEmit.triangles(sink,matrix,vertices,colors,false,0f,0f,null)
            }
        }
    }

    context(renderParam: GuiGraphics)
    override fun renderTriangles(vertices: MeasureArray, colors: ColorArray, image: ImageHolder) {
        // The structure is reported first, before the image is examined; then values are checked,
        // and only after that is the texture resolved. A rejected call has opened no command.
        PrimitiveInput.requireTriangleStructure(vertices.size,colors.size,PrimitiveInput.XYUV_STRIDE)
        if(colors.size == 0) return
        if(image.source == null) return
        if(!primitive.readImage(image)) return
        if(!PrimitiveInput.texturedMeasuresDrawable(vertices,primitive.size[0],primitive.size[1])) return
        val texture = PrimitiveInput.textureOf(image.source) ?: return
        noteTriangles(KIND_TEXTURE,vertices,PrimitiveInput.XYUV_STRIDE)
        val width = primitive.size[0]
        val height = primitive.size[1]
        val matrix = renderParam.pose().last().pose()
        val projected = perspective
        recordGradient(KIND_TEXTURE, texture) { sink ->
            if(projected == null || !PrimitiveEmit.triangles(sink,matrix,vertices,colors,true,width,height,projected)) {
                PrimitiveEmit.triangles(sink,matrix,vertices,colors,true,width,height,null)
            }
        }
    }

    /** The legacy textured-quad draw, one tint for the whole quad and integer edges. */
    context(renderParam: GuiGraphics)
    private fun blitTexture(
        texture: ResourceLocation,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        u0: Float,
        u1: Float,
        v0: Float,
        v1: Float,
        color: Color,
    ) {
        if(right <= left || bottom <= top) return
        val matrix = renderParam.pose().last().pose()
        corners(left.toFloat(),top.toFloat(),right.toFloat(),bottom.toFloat())
        recordGradient(KIND_TEXTURE, texture) { sink ->
            PrimitiveEmit.texturedQuad(sink,matrix,cornerX,cornerY,affineW,u0,u1,v0,v1,color,color,color,color)
        }
    }

    /**
     * The fallback image path used outside the primitive overloads (an unknown item id).
     *
     * It resolves through the same missing-texture rule as the primitives, then snapshots the int
     * rectangle and normalised UV before recording.
     */
    context(renderParam: GuiGraphics)
    private fun blitImage(image: ImageHolder, rect: Rect, uv: Rect, color: Color) {
        val texture = PrimitiveInput.textureOf(image.source) ?: return
        if(!PrimitiveInput.isDrawable(image.width) || !PrimitiveInput.isDrawable(image.height)) return
        val width = image.width.raw.toFloat()
        val height = image.height.raw.toFloat()
        if(!(width > 0f) || !(height > 0f)) return
        rect.withIntEdges { left, top, right, bottom ->
            val width = right - left
            val height = bottom - top
            if(width <= 0 || height <= 0) return
            blitTexture(
                texture,left,top,right,bottom,
                (uv.left / image.width).toFloat(),(uv.right / image.width).toFloat(),
                (uv.top / image.height).toFloat(),(uv.bottom / image.height).toFloat(),
                color
            )
        }
    }

    context(renderParam: GuiGraphics, ctx: DslScaleContext)
    override fun renderContainer(rect: Rect) {
        note(KIND_TEXTURE, rect)
        ImageStrategy.nineSlice(
            Rect(0.px,0.px,248.px,166.px),Rect(3.px,3.px,245.px,163.px),ctx.scale
        ).render(rect,ImageHolder(ImageSource.Resource("minecraft:textures/gui/demo_background.png"),256.px,256.px),Color.WHITE)
    }

    context(renderParam: GuiGraphics, ctx: DslScaleContext)
    override fun renderSlot(rect: Rect) {
        note(KIND_TEXTURE, rect)
        ImageStrategy.nineSlice(
            Rect(7.px,141.px,25.px,159.px),Rect(8.px,142.px,24.px,158.px),ctx.scale
        ).render(rect,ImageHolder(ImageSource.Resource("minecraft:textures/gui/container/inventory.png"),256.px,256.px),Color.WHITE)
    }

    context(renderParam: GuiGraphics, ctx: DslScaleContext)
    override fun renderTooltip(rect: Rect) {
        // A tooltip is the platform's own drawing, not vertices this backend could replay out of
        // order: everything declared before it goes out first.
        barrier(renderParam)
        note(KIND_TEXTURE, rect)
        stack {
            renderParam.pose().scale(ctx.scale.toFloat(),ctx.scale.toFloat(),1f)
            rect.div(ctx.scale).withIntEdges { left, top, right, bottom ->
                val width = right - left
                val height = bottom - top
                if(width <= 0 || height <= 0) return
                TooltipRenderUtil.renderTooltipBackground(renderParam,left,top,width,height,0)
            }
        }
    }

    context(renderParam: GuiGraphics, ctx: DslScaleContext)
    override fun renderItem(rect: Rect, item: String, count:Int, damage:Double?, enchanted: Boolean) {
        // Item rendering goes through the item renderer and its own depth state, so it is a barrier:
        // the list is replayed, then the item is drawn where it was declared.
        barrier(renderParam)
        note(KIND_TEXTURE, rect)
        val item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.tryParse(item))
        if(!item.isPresent) blitImage(ImageHolder(ImageSource.Resource(PrimitiveInput.missingTexture().toString()), 16.px, 16.px),rect,Rect(0.px,0.px,16.px,16.px),Color.WHITE)
        else stack {
            RenderSystem.disableDepthTest()
            val itemStack = item.get().defaultInstance.also {
                it.count = count
                if(damage != null) it.damageValue = (damage * it.maxDamage).roundToInt()
                if(enchanted) it.enchant(Enchantments.SHARPNESS,1)
            }
            rect.withDoubleEdges { left, top, right, bottom ->
                val width = right - left
                val height = bottom - top
                if(width <= 0.0 || height <= 0.0) return@stack
                renderParam.pose().translate(left,top,0.0)
                renderParam.pose().scale((width / 16.0).toFloat(),(height / 16.0).toFloat(),1f)
                renderParam.renderItem(itemStack, 0, 0)
                renderParam.renderItemDecorations(Minecraft.getInstance().font,itemStack,0,0)
                RenderSystem.enableDepthTest()
            }
        }
    }

    context(renderParam: GuiGraphics)
    override fun withScissor(rect: Rect, block: () -> Unit) {
        // The four edges and the complete local-to-output transform are frozen before the block;
        // every scope transition submits whatever was recorded under the state it was recorded in.
        val quad = projectedClip(rect)
        runClipped(quad, {
            forceSubmit(renderParam)
            renderParam.flush()
        }, block)
    }

    /**
     * Projects a scope rectangle through the pose, the active projective and the draw's
     * projection/model-view pair.
     *
     * The viewport and destination height make the result framebuffer pixels, which is the space
     * the stencil mask is drawn in. A null answer means the rect or the transform is unusable and
     * the scope must fail closed.
     */
    context(renderParam: GuiGraphics)
    private fun projectedClip(rect: Rect): ClipPolygon? {
        if(!ClipGeometry.readRect(rect,clipEdges)) return null
        val height = PreciseClip.destinationHeight()
        if(height <= 0) return null
        PreciseClip.viewport(clipViewport)
        if(clipViewport[2] <= 0 || clipViewport[3] <= 0) return null
        clipMvp.set(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix())
        val projected = ClipGeometry.projectRect(
            clipEdges[0],clipEdges[1],clipEdges[2],clipEdges[3],
            renderParam.pose().last().pose(),clipMvp,perspective,clipViewport,height,clipQuad
        )
        return if(projected) clipQuad else null
    }

    /**
     * The projective transform currently in effect, or null when there is none.
     *
     * The platform's GUI vertex path applies a pose matrix affinely: it computes
     * `x' = m00*x + m10*y + m20*z + m30` and never divides by `w'`, so the third row of the matrix
     * is dropped and a perspective would look exactly like its affine part. While a perspective is
     * active this backend therefore keeps it here, projects the quad's corners itself and draws
     * them with the identity matrix. The stack composes a nested transform into the active
     * projective, so nested orders stay `outer * inner` instead of reversing when one is affine.
     */
    private val projective = ProjectiveStack()
    private val perspective get() = projective.current

    private val identity = Matrix4f()

    context(renderParam: GuiGraphics)
    override fun withTransform(transform: Transform, block: () -> Unit) {
        val next = transform.run { ProjectiveTransform(m00,m01,m02,m10,m11,m12,m20,m21,m22) }
        val pushPose = projective.enter(next)
        if(pushPose) {
            renderParam.pose().pushPose()
            renderParam.pose().mulPoseMatrix(next.toPoseMatrix())
        }
        try {
            block()
        } finally {
            projective.exit()
            if(pushPose) renderParam.pose().popPose()
        }
    }

    context(renderParam: GuiGraphics)
    private inline fun stack(block:()->Unit) {
        renderParam.pose().pushPose()
        try {
            block()
        } finally {
            renderParam.pose().popPose()
        }
    }

    context(ctx: DslScaleContext,renderParam: GuiGraphics)
    override fun renderDefaultBackground(rect: Rect) {
        note(KIND_TEXTURE, rect)
        ImageStrategy.repeat(scale = ctx.scale).render(
            rect,
            ImageHolder(ImageSource.Resource(Screen.BACKGROUND_LOCATION.toString()), 32.px, 32.px),
            Color(0.25,0.25,0.25)
        )
    }

    override fun getFont(name: String?) = defaultFont

    private val defaultFont = object : DslFont<GuiGraphics> {
        val font get() = Minecraft.getInstance().font
        val fontSet get() = font.getFontSet(Minecraft.DEFAULT_FONT)
        override val lineHeight get() = font.lineHeight.px
        override fun glyph(code: Int) = object : DslGlyph {
            val glyph = fontSet.getGlyphInfo(code,false)
            override val normalAdvance get() = glyph.advance.px
            override val boldOffset get() = glyph.boldOffset.px
            override val shadowOffset get() = glyph.shadowOffset.px
        }

        context(renderParam: GuiGraphics)
        private fun renderCharOnly(char: DslRenderableChar, glyph: BakedGlyph, x: Measure, y: Measure, color: Color, boldOffset: Measure) {
            if (char.code == ' '.code) return
            val left = x.pixelsOrWarn<Float> { return }
            val top = y.pixelsOrWarn<Float> { return }
            val type = glyph.renderType(Font.DisplayMode.NORMAL)
            val matrix = renderParam.pose().last().pose()
            // Bake the matrix once; both replay modes consume these exact vertices.
            record(KIND_TEXT, text = type) { vc ->
                renderGlyph(char,glyph,left,top,matrix,vc,color,LightTexture.FULL_BRIGHT)
            }
            if(boldOffset != 0.px) renderCharOnly(char,glyph,x + boldOffset,y,color,0.px)
        }

        private fun renderGlyph(
            char: DslRenderableChar, glyph: BakedGlyph, x: Float, y: Float, matrix: Matrix4f,
            consumer: VertexConsumer, color: Color, light: Int
        ) {
            glyph.render(
                char.style.isItalic,x,y,matrix,consumer,
                color.rFloat,color.gFloat,color.bFloat,color.aFloat,light
            )
        }

        context(renderParam: GuiGraphics)
        private fun renderStrike(char: DslRenderableChar, dslGlyph: DslGlyph, x: Measure, y: Measure, color: Color, scale: Double) {
            if(!char.style.isStrikeThrough) return
            fillRect(
                Rect(
                    left = x - 1.px * scale,
                    right = x + dslGlyph.advance(char.style) * scale,
                    top = y + 3.5.px * scale,
                    bottom = y + 4.5.px * scale
                ),color
            )
        }

        context(renderParam: GuiGraphics)
        private fun renderUnderline(char: DslRenderableChar, dslGlyph: DslGlyph, x: Measure, y: Measure, color: Color, scale: Double) {
            if(!char.style.isUnderlined) return
            fillRect(
                Rect(
                    left = x - 1.px * scale,
                    right = x + dslGlyph.advance(char.style) * scale,
                    top = y + 8.px * scale,
                    bottom = y + 9.px * scale
                ),color
            )
        }

        context(renderParam: GuiGraphics)
        override fun renderChar(char: DslRenderableChar, x: Measure, y: Measure, effectLeft: Measure, effectRight: Measure) {
            if(orderStats) {
                // One glyph is one quad; its box is the advance the layout already knows about.
                val left = x.pixelsOrElse<Float> { 0f }
                val top = y.pixelsOrElse<Float> { 0f }
                val height = char.size.pixelsOrElse<Float> { 0f }
                recordOrder(KIND_TEXT, left, top, left + height, top + height)
            }
            val dslGlyph = glyph(char.code)
            val glyph = if(char.style.isObfuscated) fontSet.getRandomGlyph(dslGlyph.glyph) else fontSet.getGlyph(char.code)
            val scale = char.size / lineHeight
            val right = glyph.right
            val down = glyph.down
            glyph.right = glyph.left + scale.toFloat() * (glyph.right - glyph.left)
            glyph.down = glyph.up + scale.toFloat() * (glyph.down - glyph.up)
            if(char.style.isShadowed) {
                val xShadow = x + dslGlyph.shadowOffset * scale
                val yShadow = y + dslGlyph.shadowOffset * scale
                val colorShadow = char.color.change(
                    r = char.color.rInt / 4,
                    g = char.color.gInt / 4,
                    b = char.color.bInt / 4
                )
                renderCharOnly(char,glyph,xShadow,yShadow,colorShadow,if(char.style.isBold) dslGlyph.boldOffset else 0.px)
                renderCharOnly(char,glyph,x,y,char.color,if(char.style.isBold) dslGlyph.boldOffset else 0.px)
                renderUnderline(char,dslGlyph,xShadow,yShadow,colorShadow,scale)
                renderUnderline(char,dslGlyph,x,y,char.color,scale)
                renderStrike(char,dslGlyph,xShadow,yShadow,colorShadow,scale)
                renderStrike(char,dslGlyph,x,y,char.color,scale)
            } else {
                renderCharOnly(char,glyph,x,y,char.color,if(char.style.isBold) dslGlyph.boldOffset else 0.px)
                renderUnderline(char,dslGlyph,x,y,char.color,scale)
                renderStrike(char,dslGlyph,x,y,char.color,scale)
            }
            glyph.right = right
            glyph.down = down
        }
    }
}
