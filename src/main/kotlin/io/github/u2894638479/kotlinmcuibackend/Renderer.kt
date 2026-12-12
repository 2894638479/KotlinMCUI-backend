package io.github.u2894638479.kotlinmcuibackend

import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.vertex.VertexConsumer
import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.image.ImageSource
import io.github.u2894638479.kotlinmcui.backend.fillRect
import io.github.u2894638479.kotlinmcui.backend.renderImage
import io.github.u2894638479.kotlinmcui.context.DslScaleContext
import io.github.u2894638479.kotlinmcui.context.scaled
import io.github.u2894638479.kotlinmcui.image.ImageHolder
import io.github.u2894638479.kotlinmcui.image.ImageStrategy
import io.github.u2894638479.kotlinmcui.math.Color
import io.github.u2894638479.kotlinmcui.math.Measure
import io.github.u2894638479.kotlinmcui.math.px
import io.github.u2894638479.kotlinmcui.math.rect.*
import io.github.u2894638479.kotlinmcui.math.transform.Transform
import io.github.u2894638479.kotlinmcui.text.DslFont
import io.github.u2894638479.kotlinmcui.text.DslGlyph
import io.github.u2894638479.kotlinmcui.text.DslRenderableChar
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.font.glyphs.BakedGlyph
import net.minecraft.client.gui.navigation.ScreenRectangle
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.state.gui.GlyphRenderState
import net.minecraft.client.renderer.state.gui.GuiElementRenderState
import net.minecraft.core.component.DataComponentMap
import net.minecraft.core.component.DataComponents
import net.minecraft.core.component.PatchedDataComponentMap
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FontDescription
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import net.minecraft.resources.Identifier
import net.minecraft.util.RandomSource
import net.minecraft.world.item.ItemStack
import org.joml.Matrix3x2f
import kotlin.math.roundToInt

internal object Renderer: DslRootRenderer<GuiGraphics> {
    override val guiScale get() = Minecraft.getInstance().window.guiScale.toDouble()

    private fun ImageHolder.texture(): Identifier? =
        (source as? ImageSource.Resource)?.let { Identifier.tryParse(it.location) }
    // The widget textures and their source rectangles are constant, so they are built
    // once instead of on every frame of every button, slot and container.
    private val buttonImages = arrayOf(
        ImageHolder(ImageSource.Resource("minecraft:textures/gui/sprites/widget/slider.png"),200.px,20.px),
        ImageHolder(ImageSource.Resource("minecraft:textures/gui/sprites/widget/slider_highlighted.png"),200.px,20.px),
        ImageHolder(ImageSource.Resource("minecraft:textures/gui/sprites/widget/button.png"),200.px,20.px),
        ImageHolder(ImageSource.Resource("minecraft:textures/gui/sprites/widget/button_highlighted.png"),200.px,20.px),
    )
    private val buttonUv = Rect(0.px,0.px,200.px,20.px)
    private val buttonUvInner = buttonUv.expand(-3.px)

    context(renderParam:GuiGraphics, ctx: DslScaleContext)
    override fun renderButton(rect: Rect, highlighted: Boolean, active: Boolean, color: Color) {
        if(rect.isEmpty) return
        val index = (if(active) 2 else 0) + (if(highlighted) 1 else 0)
        ImageStrategy.nineSlice(buttonUv,buttonUvInner,ctx.scale).render(rect,buttonImages[index],color)
    }

    private fun VertexConsumer.color(color: Color) = setColor(color.rInt,color.gInt,color.bInt,color.aInt)

    private val trianglePipeline by lazy {
        RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.GUI_SNIPPET)
                .withPrimitiveTopology(com.mojang.blaze3d.PrimitiveTopology.TRIANGLES)
                .withCull(false)
                .withLocation("pipeline/kotlinmcui_triangles")
                .build()
        )
    }

    private val texturedTrianglePipeline by lazy {
        RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
                .withPrimitiveTopology(com.mojang.blaze3d.PrimitiveTopology.TRIANGLES)
                .withCull(false)
                .withLocation("pipeline/kotlinmcui_textured_triangles")
                .build()
        )
    }

    context(renderParam: GuiGraphics)
    override fun renderTriangles(vertices: FloatArray, colors: IntArray, image: ImageHolder?) {
        if (image?.isEmpty == true) return
        val img = image
        val stride = if (img == null) 2 else 4
        // A malformed list is a caller bug; drawing nothing beats drawing garbage.
        if (colors.size * stride != vertices.size || colors.size % 3 != 0) return
        val texture = img?.let {
            Minecraft.getInstance().textureManager.getTexture(it.texture() ?: return)
        }
        val imageW = if (img == null) 0f else img.width.pixelsOrElse<Float> { return }
        val imageH = if (img == null) 0f else img.height.pixelsOrElse<Float> { return }
        val textured = img != null
        val pose = Matrix3x2f(renderParam.pose())
        val scissor = renderParam.scissorStack.peek()
        // Deferred: the element is built at flush time, so the caller's arrays must be
        // copied here even though the interface lets the caller reuse them.
        val copy = vertices.copyOf()
        val packed = colors.copyOf()
        renderParam.guiRenderState.addGuiElement(object : GuiElementRenderState {
            override fun buildVertices(vertexConsumer: VertexConsumer) {
                var i = 0
                var c = 0
                while (i < copy.size) {
                    val vertex = vertexConsumer.addVertexWith2DPose(pose, copy[i], copy[i + 1])
                    if (textured) vertex.setUv(copy[i + 2] / imageW, copy[i + 3] / imageH)
                    vertex.color(Color(packed[c]))
                    i += stride
                    c++
                }
            }
            override fun pipeline() = if (textured) texturedTrianglePipeline else trianglePipeline
            override fun textureSetup() = if (texture == null) TextureSetup.noTexture()
                else TextureSetup.singleTexture(texture.textureView, texture.sampler)
            override fun scissorArea() = scissor
            override fun bounds() = scissor ?: ScreenRectangle(0, 0, Int.MAX_VALUE, Int.MAX_VALUE)
        })
    }

    context(renderParam: GuiGraphics)
    override fun renderQuad(
        rect: Rect, lt: Color, rt: Color, lb: Color, rb: Color, image: ImageHolder?, uv: Rect?
    ) {
        val l = rect.left.pixelsOrElse<Float> { return }
        val t = rect.top.pixelsOrElse<Float> { return }
        val r = rect.right.pixelsOrElse<Float> { return }
        val b = rect.bottom.pixelsOrElse<Float> { return }
        val pose = Matrix3x2f(renderParam.pose())
        val scissor = renderParam.scissorStack.peek()
        // Every vertex is kept in a field of the deferred element: the draw is only
        // built at flush time, so it cannot share a scratch buffer.
        if (image?.isEmpty == true) return
        if (image == null || uv == null) {
            renderParam.guiRenderState.addGuiElement(object : GuiElementRenderState {
                override fun buildVertices(vertexConsumer: VertexConsumer) {
                    vertexConsumer.addVertexWith2DPose(pose, l, t).color(lt)
                    vertexConsumer.addVertexWith2DPose(pose, r, t).color(rt)
                    vertexConsumer.addVertexWith2DPose(pose, l, b).color(lb)
                    vertexConsumer.addVertexWith2DPose(pose, r, t).color(rt)
                    vertexConsumer.addVertexWith2DPose(pose, r, b).color(rb)
                    vertexConsumer.addVertexWith2DPose(pose, l, b).color(lb)
                }
                override fun pipeline() = trianglePipeline
                override fun textureSetup() = TextureSetup.noTexture()
                override fun scissorArea() = scissor
                override fun bounds() = scissor ?: ScreenRectangle(0, 0, Int.MAX_VALUE, Int.MAX_VALUE)
            })
            return
        }
        val texture = Minecraft.getInstance().textureManager.getTexture(image.texture() ?: return)
        val imageW = image.width.pixelsOrElse<Float> { return }
        val imageH = image.height.pixelsOrElse<Float> { return }
        val ul = uv.left.pixelsOrElse<Float> { return } / imageW
        val ut = uv.top.pixelsOrElse<Float> { return } / imageH
        val ur = uv.right.pixelsOrElse<Float> { return } / imageW
        val ub = uv.bottom.pixelsOrElse<Float> { return } / imageH
        renderParam.guiRenderState.addGuiElement(object : GuiElementRenderState {
            override fun buildVertices(vertexConsumer: VertexConsumer) {
                vertexConsumer.addVertexWith2DPose(pose, l, t).setUv(ul, ut).color(lt)
                vertexConsumer.addVertexWith2DPose(pose, r, t).setUv(ur, ut).color(rt)
                vertexConsumer.addVertexWith2DPose(pose, l, b).setUv(ul, ub).color(lb)
                vertexConsumer.addVertexWith2DPose(pose, r, t).setUv(ur, ut).color(rt)
                vertexConsumer.addVertexWith2DPose(pose, r, b).setUv(ur, ub).color(rb)
                vertexConsumer.addVertexWith2DPose(pose, l, b).setUv(ul, ub).color(lb)
            }
            override fun pipeline() = texturedTrianglePipeline
            override fun textureSetup() = TextureSetup.singleTexture(texture.textureView, texture.sampler)
            override fun scissorArea() = scissor
            override fun bounds() = scissor ?: ScreenRectangle(0, 0, Int.MAX_VALUE, Int.MAX_VALUE)
        })
    }

    private val containerImage = ImageHolder(ImageSource.Resource("minecraft:textures/gui/container/blast_furnace.png"),256.px,256.px)
    private val containerUv = Rect(0.px,0.px,176.px,166.px)
    private val containerUvInner = Rect(3.px,3.px,173.px,163.px)
    private val containerTileUv = Rect(4.px,4.px,52.px,78.px)
    private val slotImage = ImageHolder(ImageSource.Resource("minecraft:textures/gui/container/inventory.png"),256.px,256.px)
    private val slotUv = Rect(7.px,141.px,25.px,159.px)
    private val slotUvInner = Rect(8.px,142.px,24.px,158.px)

    context(renderParam: GuiGraphics, ctx: DslScaleContext)
    override fun renderContainer(rect: Rect) {
        ImageStrategy.nineSlice(containerUv,containerUvInner,ctx.scale).render(rect,containerImage,Color.WHITE)
        ImageStrategy.repeatUV(containerTileUv,ctx.scale).render(rect.expand(-4.scaled),containerImage,Color.WHITE)
    }

    context(renderParam: GuiGraphics, ctx: DslScaleContext)
    override fun renderSlot(rect: Rect) = ImageStrategy.nineSlice(
        slotUv,slotUvInner,ctx.scale
    ).render(rect,slotImage,Color.WHITE)

    context(renderParam: GuiGraphics, ctx: DslScaleContext)
    override fun renderTooltip(rect: Rect) {
        stack {
            renderParam.pose().scale(ctx.scale.toFloat(),ctx.scale.toFloat())
            val rect = rect.div(ctx.scale).toInt().ifEmpty { return }
            TooltipRenderUtil.extractTooltipBackground(renderParam,rect.left,rect.top,rect.width,rect.height,null)
        }
    }

    context(renderParam: GuiGraphics, ctx: DslScaleContext)
    override fun renderItem(rect: Rect, item: String, count:Int, damage:Double?, enchanted: Boolean) {
        val id = Identifier.tryParse(item)
        val holder = id?.let { BuiltInRegistries.ITEM.get(it).orElse(null) }
        if (id == null || holder == null) {
            renderImage(ImageHolder(ImageSource.Resource("missing"), 16.px, 16.px), rect, Rect(0.px, 0.px, 16.px, 16.px), Color.WHITE)
            return
        }
        stack {
            val itemStack = if (holder.areComponentsBound()) {
                holder.value().defaultInstance.also {
                    it.count = count
                    if (damage != null) it.damageValue = (damage * it.maxDamage).roundToInt()
                }
            } else {
                // Before registry sync the default stack would read unbound components.
                // Supply the conventional model on this stack only; no durability is known yet.
                ItemStack(holder, count, PatchedDataComponentMap(DataComponentMap.EMPTY)).also {
                    it.set(DataComponents.ITEM_MODEL, id)
                }
            }
            if(enchanted) itemStack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true)

            val rect = rect.toFloat().ifEmpty { return@stack }
            renderParam.pose().translate(rect.left,rect.top)
            renderParam.pose().scale(rect.width / 16f,rect.height / 16f)
            renderParam.item(itemStack, 0, 0)
            renderParam.itemDecorations(Minecraft.getInstance().font,itemStack,0,0)
        }
    }

    context(renderParam: GuiGraphics)
    override fun withScissor(rect: Rect, block: () -> Unit) {
        renderParam.nextStratum()
        rect.toInt().run {
            renderParam.enableScissor(left,top,right,bottom)
        }
        try {
            if(renderParam.scissorStack.peek()?.run { width <= 0 || height <= 0 } == true) return
            block()
            renderParam.nextStratum()
        } finally {
            renderParam.disableScissor()
        }
    }

    context(renderParam: GuiGraphics)
    override fun withTransform(transform: Transform, block: () -> Unit) {
        renderParam.pose().pushMatrix()
        val next = transform.run {
            Matrix3x2f(m00, m10, m01, m11, m02, m12).also {
                (it as Matrix3x2fExt).`kotlinmcui$setRow3`(m20, m21, m22)
            }
        }
        (renderParam.pose() as Matrix3x2fExt).`kotlinmcui$mul3x3`(next)
        try {
            block()
        } finally {
            renderParam.pose().popMatrix()
        }
    }

    context(renderParam: GuiGraphics)
    private inline fun stack(block:()->Unit) {
        renderParam.pose().pushMatrix()
        try {
            block()
        } finally {
            renderParam.pose().popMatrix()
        }
    }

    // Created on first use: constructing a Screen during class initialization would
    // run before the client is ready to build screens.
    val sc by lazy { object: Screen(Component.literal("")){
        init { init(0,0) }
    } }
    context(ctx: DslScaleContext,renderParam: GuiGraphics)
    override fun renderDefaultBackground(rect: Rect) {
        sc.width = rect.width.pixelsOrElse { return }
        sc.height = rect.height.pixelsOrElse { return }
        try {
            sc.extractBackground(renderParam,0,0,
                ((System.nanoTime() % 50_000_000) / 50_000_000.0).toFloat())
        } catch (e: IllegalStateException) {
            if(e.message != "Can only blur once per frame") throw e
        }
    }

    override fun getFont(name: String?) = defaultFont

    val defaultFont = object : DslFont<GuiGraphics> {
        val font get() = Minecraft.getInstance().font
        val fontSet get() = font.getGlyphSource(FontDescription.DEFAULT)
        override val lineHeight get() = font.lineHeight.px
        override fun glyph(code: Int) = object : DslGlyph {
            val bakedGlyph = fontSet.getGlyph(code)
            val glyph get()= bakedGlyph.info()
            override val normalAdvance get() = glyph.advance.px
            override val boldOffset get() = glyph.boldOffset.px
            override val shadowOffset get() = glyph.shadowOffset.px
        }

        context(renderParam: GuiGraphics)
        private fun renderStrike(char: DslRenderableChar, dslGlyph: DslGlyph, x: Measure, y: Measure, color: Color) {
            if(!char.style.isStrikeThrough) return
            fillRect(
                Rect(
                    left = x - 1.px,
                    right = x + dslGlyph.advance(char.style),
                    top = y + 3.5.px,
                    bottom = y + 4.5.px
                ),color
            )
        }

        context(renderParam: GuiGraphics)
        private fun renderUnderline(char: DslRenderableChar, dslGlyph: DslGlyph, x: Measure, y: Measure, color: Color) {
            if(!char.style.isUnderlined) return
            fillRect(
                Rect(
                    left = x - 1.px,
                    right = x + dslGlyph.advance(char.style),
                    top = y + 8.px,
                    bottom = y + 9.px
                ),color
            )
        }

        context(renderParam: GuiGraphics)
        private fun renderCharOnly(char: DslRenderableChar, glyph: BakedGlyph, x: Measure, y: Measure, color: Color, boldOffset: Measure) {
            if (char.code == ' '.code) return
            val shadowColor = if(char.style.isShadowed) Color.BLACK else Color.TRANSPARENT_WHITE
            val style = Style(
                TextColor.fromRgb(color.argbInt),
                shadowColor.argbInt,
                char.style.isBold,
                char.style.isItalic,
                char.style.isUnderlined,
                char.style.isStrikeThrough,
                char.style.isObfuscated,
                null,null,null, FontDescription.DEFAULT
            )
            val renderableGlyph = glyph.createGlyph(
                0f,0f,
                color.argbInt,
                shadowColor.argbInt,
                style,
                glyph.info().boldOffset,
                glyph.info().shadowOffset
            ) ?: return
            renderParam.guiRenderState.addGlyphToCurrentLayer(
                GlyphRenderState(
                    Matrix3x2f(renderParam.pose()),
                    renderableGlyph,
                    renderParam.scissorStack.peek()
                )
            )
        }

        private val random = RandomSource.create(293487214L)
        context(renderParam: GuiGraphics)
        override fun renderChar(char: DslRenderableChar, x: Measure, y: Measure, effectLeft: Measure, effectRight: Measure) {
            stack {
                renderParam.pose()
                    .translate(x.pixelsOrElse { 0f },y.pixelsOrElse { 0f })
                    .scale((char.size / lineHeight).toFloat())
                val dslGlyph = glyph(char.code)
                renderCharOnly(char,
                    if(char.style.isObfuscated) fontSet.getRandomGlyph(random,dslGlyph.normalAdvance.pixelsOrElse { 0 }) else dslGlyph.bakedGlyph
                    ,0.px,0.px,char.color,if(char.style.isBold) dslGlyph.boldOffset else 0.px)
                if(char.style.isShadowed) {
                    renderStrike(char,dslGlyph, 1.px,1.px, Color.BLACK)
                    renderUnderline(char,dslGlyph, 1.px,1.px, Color.BLACK)
                }
                renderStrike(char,dslGlyph, 0.px,0.px, char.color)
                renderUnderline(char,dslGlyph, 0.px,0.px,char.color)
            }
        }
    }
}
