package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.*
import io.github.u2894638479.kotlinmcui.container.DslChild
import io.github.u2894638479.kotlinmcui.container.DslDataStore
import io.github.u2894638479.kotlinmcui.container.DslRoot
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.logger.dslLogger
import io.github.u2894638479.kotlinmcui.math.px
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

internal typealias GuiGraphics = GuiGraphicsExtractor

/** The Minecraft output is owned by this backend, not by the process runtime. */
internal object Root {
    @Volatile
    private var instance: DslRoot? = null
    @Volatile
    private var driving = false

    fun get(): DslRoot = checkNotNull(instance) { "Minecraft has not created its root" }
    fun active(): DslRoot? = instance?.takeIf { driving && !it.isClosed }

    @JvmStatic
    fun start(window: Long) {
        val published = DslRuntime.start { Utils }
        if (published) DslRuntime.launch()
        val root = DslRoot(Input, Renderer, ScreenFactory, Utils)
        instance = root
        driving = published
        if (!published) return
        Verify.start(root)
        Input.register(window)
    }

    @JvmStatic
    fun frame(graphics: GuiGraphics) {
        val root = active() ?: return
        Utils.sweepLocalImages()
        // Earlier shader lookup can permanently cache invalid Vulkan pipelines.
        // isGameLoadFinished becomes true before the loading overlay finishes fading.
        if (!mc.isGameLoadFinished || mc.gui.overlay() != null) return
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            val scale = 1f / mc.window.guiScale
            pose.scale(scale, scale)
            root.rect.apply {
                left = 0.px
                top = 0.px
                right = mc.window.screenWidth.px
                bottom = mc.window.screenHeight.px
            }
            context(Renderer, graphics, root.input.mouse) { root.component.render() }
        } finally {
            pose.popMatrix()
        }
        graphics.nextStratum()
    }
}

/** Creates the screens this root holds. */
internal object ScreenFactory : DslRootScreenFactory<Screen> {
    override fun create(title: String, dslFunction: DslFunction): DslScreenHolder<Screen> =
        object : DslScreenHolder<Screen> {
            override fun show() {
                mc.execute {
                    check(!Root.get().isClosed && !dslScreen.isClosed) { "page '$title' is closed and cannot be shown again" }
                    mc.gui.setScreen(screen)
                }
            }
            override val screen = WrappedScreen(title, dslFunction)
            override val dslScreen get() = screen.dslScreen
        }
}

private inline val mc get() = Minecraft.getInstance()

private class WrappedScreen(title: String, dslFunction: DslFunction) : Screen(Component.literal(title)) {
    private val parent = mc.gui.screen()
    private val dataStore = DslDataStore(
        Utils, Root.get(), title,
        { onClose() }, dslFunction
    )
    val dslScreen = dataStore.dslScreen
    private var child: DslChild? = null
    override fun added() { child = dataStore.root.children.collect(dslScreen) }

    private var ime = false
        set(value) {
            if (field != value) {
                field = value
                mc.onTextInputFocusChange(this, value)
            }
        }

    override fun extractRenderState(graphics: GuiGraphics, mouseX: Int, mouseY: Int, a: Float) {
        ime = dataStore.root.preeditUsing
    }

    // Minecraft also removes a screen when a child temporarily covers it.
    override fun removed() {
        val mounted = child ?: return
        dataStore.root.children.remove(mounted)
        child = null
        ime = false
    }

    override fun onClose() {
        mc.execute {
            if (mc.gui.screen() !== this) return@execute
            mc.gui.setScreen(parent)
            if (mc.gui.screen() === this || child != null) return@execute

            val wasClosed = dslScreen.isClosed
            try {
                dslScreen.close()
            } catch (failure: Exception) {
                if (wasClosed || !dslScreen.isClosed) throw failure
                dslLogger.error("minecraft: cleanup failed while closing page '${dataStore.title}'", failure)
            }
        }
    }
    override fun isPauseScreen() = dataStore.pauseGame
    // The DSL paints its own background.
    override fun extractBackground(graphics: GuiGraphics, mouseX: Int, mouseY: Int, a: Float) {}
}
