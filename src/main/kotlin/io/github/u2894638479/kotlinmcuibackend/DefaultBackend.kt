package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.*
import io.github.u2894638479.kotlinmcui.container.DslChild
import io.github.u2894638479.kotlinmcui.container.DslDataStore
import io.github.u2894638479.kotlinmcui.container.TopComponent
import io.github.u2894638479.kotlinmcui.dsl.DslFunction
import io.github.u2894638479.kotlinmcui.math.px
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

typealias GuiGraphics = GuiGraphicsExtractor
@InternalBackend
object DefaultBackend : DslBackend<GuiGraphics, Screen>,
    DslBackendRenderer<GuiGraphics> by Renderer,
    DslBackendTriangles<GuiGraphics> by Renderer,
    DslBackendMetadata by Metadata,
    DslBackendUtils by Utils,
    DslBackendInput by Input
{
    private inline val mc get() = Minecraft.getInstance()

    fun render(guiGraphics: GuiGraphics) {
        // The framework draws text and textures through the game's own GUI pipelines, and
        // until the initial resource reload has applied, ShaderManager's cache has no
        // shader sources: asking for one now compiles a pipeline whose shaders are missing
        // and caches the invalid result for the rest of the session. Vulkan is strict about
        // that ("Pipeline is not valid") and crashes on the first real text draw, so the HUD
        // waits for the game to finish loading. Overlays only make sense once it is up.
        if (!mc.isGameLoadFinished) return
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
        val parent = mc.gui.screen()
        val dataStore = DslDataStore(
            DefaultBackend, title,
            { mc.execute { mc.gui.setScreen(parent) } }, dslFunction
        )
        val dslScreen = dataStore.dslScreen
        var child: DslChild? = null
        override fun added() {
            child = TopComponent.children.collect(dslScreen)
        }
        private var ime = false
            set(value) {
                if(field != value) {
                    field = value
                    mc.onTextInputFocusChange(this,value)
                }
            }

        override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
            ime = TopComponent.preeditUsing
        }

        override fun removed() {
            TopComponent.children.remove(child!!)
            ime = false
        }
        override fun onClose() { dslScreen.close() }
        override fun isPauseScreen() = dataStore.pauseGame
        override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {}
    }

    override fun create(title:String, dslFunction: DslFunction): DslBackendScreenHolder<Screen> = object: DslBackendScreenHolder<Screen> {
        override fun show() { mc.execute { mc.gui.setScreen(screen) } }
        override val screen = WrappedScreen(title, dslFunction)
        override val dslScreen = screen.dslScreen
    }
}
