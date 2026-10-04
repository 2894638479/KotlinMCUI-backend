package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.DslBackendRenderer
import io.github.u2894638479.kotlinmcui.backend.DslBackendTriangles
import io.github.u2894638479.kotlinmcui.backend.InternalBackend
import io.github.u2894638479.kotlinmcui.backend.fillPolygon
import io.github.u2894638479.kotlinmcui.backend.triangles
import io.github.u2894638479.kotlinmcui.component.DslComponent
import io.github.u2894638479.kotlinmcui.context.DslContext
import io.github.u2894638479.kotlinmcui.context.scaled
import io.github.u2894638479.kotlinmcui.dsl.decorator.move
import io.github.u2894638479.kotlinmcui.dsl.decorator.perspective
import io.github.u2894638479.kotlinmcui.dsl.decorator.rotate
import io.github.u2894638479.kotlinmcui.dsl.decorator.scale
import io.github.u2894638479.kotlinmcui.dsl.ui.ColorRect
import io.github.u2894638479.kotlinmcui.dsl.ui.Column
import io.github.u2894638479.kotlinmcui.dsl.ui.Row
import io.github.u2894638479.kotlinmcui.dsl.ui.Spacer
import io.github.u2894638479.kotlinmcui.dsl.ui.defaultBackground
import io.github.u2894638479.kotlinmcui.logger.dslLogger
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.Position
import io.github.u2894638479.kotlinmcui.modifier.Modifier
import io.github.u2894638479.kotlinmcui.modifier.padding
import io.github.u2894638479.kotlinmcui.modifier.size
import io.github.u2894638479.kotlinmcui.test.TestEntry
import io.github.u2894638479.kotlinmcui.test.TestTranslationPage
import io.github.u2894638479.kotlinmcui.widget.Simple
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * In-game smoke check for development.
 *
 * Enabled with `-Dkotlinmcui.verify=<page>`, which the `verifyClient` run
 * configuration sets. Once the game has a screen to show it opens a page on the
 * render thread, lets it render for a few seconds, writes a screenshot into
 * `run/screenshots` and quits, so "does the backend still work in game" is
 * something a machine can answer without a human at the window.
 *
 * `-Dkotlinmcui.verify=1` opens the framework's own test page; any other value
 * names a built-in page (`transform` for the transform demo, `translate` for the
 * translation page, `polygon` for the triangle-list capability, `debug` for the
 * framework's debug overlay).
 */
@InternalBackend
internal object Verify {
    private const val PROPERTY = "kotlinmcui.verify"
    private const val READY_TIMEOUT_MS = 240_000L
    private const val POLL_MS = 500L
    private const val SETTLE_MS = 3_000L
    private const val RENDER_MS = 8_000L

    fun init() {
        val spec = System.getProperty(PROPERTY) ?: return
        val mc = Minecraft.getInstance()
        val ready = AtomicBoolean(false)
        Thread({
            val deadline = System.currentTimeMillis() + READY_TIMEOUT_MS
            while (!ready.get() && System.currentTimeMillis() < deadline) {
                mc.execute { ready.set(mc.gui.screen() != null) }
                Thread.sleep(POLL_MS)
            }
            if (!ready.get()) {
                dslLogger.warn("verify: the game never reached a screen, giving up")
                mc.execute { mc.stop() }
                return@Thread
            }

            Thread.sleep(SETTLE_MS)
            mc.execute {
                try {
                    val holder = when (spec) {
                        "transform" -> DefaultBackend.create("DSL Entry") { transformDemo() }
                        "translate" -> DefaultBackend.create("DSL Entry") { TestTranslationPage() }
                        "polygon" -> DefaultBackend.create("DSL Entry") { polygonDemo() }
                        "debug" -> DefaultBackend.create("DSL Entry") { TestEntry.DebugOverlay.overlay() }
                        else -> DefaultBackend.create("DSL Entry") { TestEntry.TestPage.content() }
                    }
                    mc.gui.setScreen(holder.screen)
                    dslLogger.info("verify: opened page '$spec'")
                } catch (e: Throwable) {
                    dslLogger.error("verify: opening page '$spec' failed", e)
                }
            }

            Thread.sleep(RENDER_MS)
            mc.execute {
                Screenshot.grab(mc, false)
                dslLogger.info("verify: screenshot written")
            }

            Thread.sleep(SETTLE_MS)
            mc.execute { mc.stop() }
        }, "kotlinmcui-verify").apply { isDaemon = true }.start()
    }
}

/**
 * Exercises the transform pipeline, including the third row of the pose matrix
 * that only the perspective projection uses.
 *
 * The bands are given explicit sizes: a full-width band would sit far from the
 * projection centre, where perspective magnifies it by an order of magnitude.
 */
context(ctx: DslContext)
private fun transformDemo() {
    Column(Modifier.padding(10.scaled)) {
        Simple.Text { "rotate" }
        Row(Modifier.size(240.scaled, 30.scaled)) {
            ColorRect(Modifier.size(80.scaled, 30.scaled), Color.RED) {}
            ColorRect(Modifier.size(80.scaled, 30.scaled), Color.GREEN) {}
            ColorRect(Modifier.size(80.scaled, 30.scaled), Color.BLUE) {}
        }.rotate(0.35)

        Simple.Text { "perspective" }
        Row(Modifier.size(240.scaled, 30.scaled)) {
            ColorRect(Modifier.size(80.scaled, 30.scaled), Color.RED) {}
            ColorRect(Modifier.size(80.scaled, 30.scaled), Color.GREEN) {}
            ColorRect(Modifier.size(80.scaled, 30.scaled), Color.BLUE) {}
        }.perspective(0.002, 0.0008)

        Simple.Text { "scale + move" }
        Row(Modifier.size(240.scaled, 30.scaled)) {
            ColorRect(Modifier.size(80.scaled, 30.scaled), Color.RED) {}
            ColorRect(Modifier.size(80.scaled, 30.scaled), Color.GREEN) {}
            ColorRect(Modifier.size(80.scaled, 30.scaled), Color.BLUE) {}
        }.scale(1.4).move(30.scaled, 0.scaled)
    }.defaultBackground()
}

/**
 * Exercises the optional triangle-list capability ([DslBackendTriangles]), which no
 * framework component uses. The polygons below are drawn by a component that asks the
 * backend it was given for the capability, exactly the way user code would.
 */
context(ctx: DslContext)
private fun polygonDemo() {
    Column(Modifier.padding(10.scaled)) {
        Simple.Text { "polygon: hexagon" }
        Row(Modifier.size(240.scaled, 110.scaled)) {
            Polygon(Modifier.size(100.scaled, 100.scaled), "hexagon", 6)
        }
        Simple.Text { "polygon: triangle" }
        Row(Modifier.size(240.scaled, 70.scaled)) {
            Polygon(Modifier.size(60.scaled, 60.scaled), "triangle", 3)
        }
    }.defaultBackground()
}

private val polygonPalette = arrayOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE)

/**
 * A regular polygon painted through the backend's optional triangle capability. On a
 * backend without it the component draws nothing, which is what the capability promises.
 */
context(ctx: DslContext)
private fun Polygon(modifier: Modifier, id: Any, sides: Int) = Spacer(modifier, id).change {
    object : DslComponent by it {
        context(backend: DslBackendRenderer<RP>, renderParam: RP, mouse: Position)
        override fun <RP> render() {
            val triangles = backend.triangles() ?: return
            val rect = instance.rect
            val centerX = (rect.left + rect.right) / 2
            val centerY = (rect.top + rect.bottom) / 2
            val radius = minOf(rect.right - rect.left, rect.bottom - rect.top) / 2
            val points = (0 until sides).map { i ->
                val angle = i * 2.0 * PI / sides - PI / 2
                Position(centerX + radius * cos(angle), centerY + radius * sin(angle))
            }
            triangles.fillPolygon(points, points.indices.map { polygonPalette[it % polygonPalette.size] })
        }
    }
}
