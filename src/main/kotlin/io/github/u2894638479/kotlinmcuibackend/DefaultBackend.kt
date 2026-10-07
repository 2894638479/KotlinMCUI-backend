package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.*
import io.github.u2894638479.kotlinmcui.container.DslChild
import io.github.u2894638479.kotlinmcui.container.DslDataStore
import io.github.u2894638479.kotlinmcui.container.TopComponent
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.math.px
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

/**
 * The concrete backend for this platform.
 *
 * Listing [DslBackendTriangles] among the delegated interfaces is what turns the optional
 * capability on: a component asks for it with `backend.triangles()` and draws nothing when the
 * backend does not have it.
 */
internal object DefaultBackend : DslBackend<GuiGraphics, Screen>,
    DslBackendRenderer<GuiGraphics> by Renderer,
    DslBackendTriangles<GuiGraphics> by Renderer,
    DslBackendMetadata by Metadata,
    DslBackendUtils by Utils,
    DslBackendInput by Input
{
    private inline val mc get() = Minecraft.getInstance()

    fun render(guiGraphics: GuiGraphics) {
        // The HUD draws through the game's own GUI rendering, and while the loading overlay is
        // up that state is not ready yet: drawing now submits against a pose the game has not
        // set up.
        if (mc.overlay != null) return
        context(guiGraphics, Input.mouse) {
            TopComponent.rect.apply {
                left = 0.px
                top = 0.px
                right = mc.window.screenWidth.px
                bottom = mc.window.screenHeight.px
            }
            TopComponent.render()
        }
    }

    private class WrappedScreen(title: String,dslFunction: DslFunction): Screen(Component.literal(title)) {
        val parent = mc.screen
        val dataStore = DslDataStore(
            DefaultBackend, title,
            { mc.execute { mc.setScreen(parent) } }, dslFunction
        )
        val dslScreen = dataStore.dslScreen
        var child: DslChild? = null
        override fun added() { child = TopComponent.children.collect(dslScreen) }
        override fun removed() { TopComponent.children.remove(child!!) }
        override fun onClose() { dslScreen.close() }
        override fun isPauseScreen() = dataStore.pauseGame
        // The framework paints its own background (the defaultBackground decorator), so the
        // vanilla dirt overlay must not end up underneath it.
        override fun renderBackground(guiGraphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {}
    }

    override fun create(title:String, dslFunction: DslFunction): DslBackendScreenHolder<Screen> = object: DslBackendScreenHolder<Screen> {
        override fun show() { mc.execute { mc.setScreen(screen) } }
        override val screen = WrappedScreen(title,dslFunction)
        override val dslScreen get() = screen.dslScreen
    }
}
