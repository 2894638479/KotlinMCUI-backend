package io.github.u2894638479.kotlinmcuibackend

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.Tesselator
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.blaze3d.vertex.VertexFormat
import io.github.u2894638479.kotlinmcui.backend.DslRootRenderer
import io.github.u2894638479.kotlinmcui.backend.fillRect
import io.github.u2894638479.kotlinmcui.backend.renderImage
import io.github.u2894638479.kotlinmcui.context.DslScaleContext
import io.github.u2894638479.kotlinmcui.image.ImageHolder
import io.github.u2894638479.kotlinmcui.image.ImageSource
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
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.font.glyphs.BakedGlyph
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.client.renderer.LightTexture
import net.minecraft.client.renderer.RenderType
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import org.joml.Matrix4f
import kotlin.math.roundToInt

internal object Renderer: DslRootRenderer<GuiGraphics> {
    /** `TooltipRenderUtil`'s own background colour, which it no longer applies by itself. */
    private const val TOOLTIP_BACKGROUND = -267386864

    override val guiScale get() = Minecraft.getInstance().window.guiScale
    context(renderParam: GuiGraphics)
    private fun flush() = renderParam.flush()
    context(renderParam:GuiGraphics, ctx: DslScaleContext)
    override fun renderButton(rect: Rect, highlighted: Boolean, active: Boolean, color: Color) = withColor(color){
        if(rect.isEmpty) return@withColor
        val imageId = "minecraft:textures/gui/sprites/widget/" +
                (if(active) "button" else "slider") +
                if(highlighted) "_highlighted.png" else ".png"
        val image = ImageHolder(ImageSource.Resource(imageId),200.px,20.px)
        val uvOuter = Rect(0.px,0.px,200.px,20.px)
        ImageStrategy.nineSlice(uvOuter,uvOuter.expand(-3.px),ctx.scale).render(rect,image,color)
    }

    private fun VertexConsumer.color(color: Color) = setColor(color.rInt,color.gInt,color.bInt,color.aInt)

    private fun ImageHolder.texture(): ResourceLocation? {
        val resource = source as? ImageSource.Resource ?: return null
        return ResourceLocation.tryParse(resource.location)
    }

    // Solid quads stay in GuiGraphics. Flush its batch before an immediate draw and use the
    // same pose as the batch, including the GUI scale correction made by GameRendererMixin.
    context(renderParam: GuiGraphics)
    private inline fun triangles(texture: ResourceLocation?, emit: (VertexConsumer, Matrix4f) -> Unit) {
        flush()
        val format = if (texture == null) {
            RenderSystem.setShader(GameRenderer::getPositionColorShader)
            DefaultVertexFormat.POSITION_COLOR
        } else {
            RenderSystem.setShaderTexture(0, texture)
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader)
            DefaultVertexFormat.POSITION_TEX_COLOR
        }
        val buffer = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLES, format)
        emit(buffer, renderParam.pose().last().pose())
        RenderSystem.enableBlend()
        RenderSystem.defaultBlendFunc()
        RenderSystem.disableCull()
        RenderSystem.disableDepthTest()
        try {
            BufferUploader.drawWithShader(buffer.buildOrThrow())
        } finally {
            RenderSystem.enableDepthTest()
            RenderSystem.enableCull()
            RenderSystem.disableBlend()
        }
    }

    context(renderParam: GuiGraphics)
    override fun renderQuad(rect: Rect, lt: Color, rt: Color, lb: Color, rb: Color, image: ImageHolder?, uv: Rect?) {
        val quad = rect.toFloat().ifEmpty { return }
        if (image != null) {
            val texture = image.texture() ?: return
            if (uv == null || image.width <= 0.px || image.height <= 0.px) return
            val u0 = (uv.left / image.width).toFloat()
            val u1 = (uv.right / image.width).toFloat()
            val v0 = (uv.top / image.height).toFloat()
            val v1 = (uv.bottom / image.height).toFloat()
            if (lt == rt && lt == lb && lt == rb) {
                flush()
                renderParam.innerBlit(
                    texture,
                    quad.left.roundToInt(),quad.right.roundToInt(),
                    quad.top.roundToInt(),quad.bottom.roundToInt(),0,
                    u0,u1,v0,v1,lt.rFloat,lt.gFloat,lt.bFloat,lt.aFloat
                )
            } else triangles(texture) { vertex, matrix ->
                vertex.addVertex(matrix,quad.left,quad.top,0f).setUv(u0,v0).color(lt)
                vertex.addVertex(matrix,quad.left,quad.bottom,0f).setUv(u0,v1).color(lb)
                vertex.addVertex(matrix,quad.right,quad.top,0f).setUv(u1,v0).color(rt)
                vertex.addVertex(matrix,quad.right,quad.top,0f).setUv(u1,v0).color(rt)
                vertex.addVertex(matrix,quad.left,quad.bottom,0f).setUv(u0,v1).color(lb)
                vertex.addVertex(matrix,quad.right,quad.bottom,0f).setUv(u1,v1).color(rb)
            }
            return
        }
        val vertex = renderParam.bufferSource.getBuffer(RenderType.gui())
        val matrix = renderParam.pose().last().pose()
        // MC splits QUADS along corners 0–2. Core's diagonal is bottom-left to top-right.
        vertex.addVertex(matrix,quad.left,quad.bottom,0f).color(lb)
        vertex.addVertex(matrix,quad.right,quad.bottom,0f).color(rb)
        vertex.addVertex(matrix,quad.right,quad.top,0f).color(rt)
        vertex.addVertex(matrix,quad.left,quad.top,0f).color(lt)
    }

    context(renderParam: GuiGraphics)
    override fun renderTriangles(vertices: FloatArray, colors: IntArray, image: ImageHolder?) {
        val stride = if (image == null) 2 else 4
        if (colors.isEmpty() || colors.size % 3 != 0 || vertices.size != stride * colors.size) return
        val texture = if (image == null) null else image.texture() ?: return
        val width = image?.width?.pixelsOrElse<Float> { return } ?: 1f
        val height = image?.height?.pixelsOrElse<Float> { return } ?: 1f
        if (width <= 0f || height <= 0f) return
        triangles(texture) { buffer, matrix ->
            for (i in colors.indices) {
                val at = i * stride
                buffer.addVertex(matrix,vertices[at],vertices[at+1],0f)
                if (texture != null) buffer.setUv(vertices[at+2] / width,vertices[at+3] / height)
                // Core packs RGBA, whereas VertexConsumer.setColor(Int) expects ARGB.
                buffer.color(Color(colors[i]))
            }
        }
    }

    context(renderParam: GuiGraphics, ctx: DslScaleContext)
    override fun renderContainer(rect: Rect) = ImageStrategy.nineSlice(
        Rect(0.px,0.px,248.px,166.px),Rect(3.px,3.px,245.px,163.px),ctx.scale
    ).render(rect,ImageHolder(ImageSource.Resource("minecraft:textures/gui/demo_background.png"),256.px,256.px),Color.WHITE)

    context(renderParam: GuiGraphics, ctx: DslScaleContext)
    override fun renderSlot(rect: Rect) = ImageStrategy.nineSlice(
        Rect(7.px,141.px,25.px,159.px),Rect(8.px,142.px,24.px,158.px),ctx.scale
    ).render(rect,ImageHolder(ImageSource.Resource("minecraft:textures/gui/container/inventory.png"),256.px,256.px),Color.WHITE)

    context(renderParam: GuiGraphics, ctx: DslScaleContext)
    override fun renderTooltip(rect: Rect) {
        stack {
            renderParam.pose().scale(ctx.scale.toFloat(),ctx.scale.toFloat(),1f)
            val rect = rect.div(ctx.scale).toInt().ifEmpty { return }
            // The game's own tooltip background colour: `renderTooltipBackground` takes it because
            // this version lets a caller gradient the background and the border.
            TooltipRenderUtil.renderTooltipBackground(renderParam,rect.left,rect.top,rect.width,rect.height,TOOLTIP_BACKGROUND)
        }
    }

    context(renderParam: GuiGraphics, ctx: DslScaleContext)
    override fun renderItem(rect: Rect, item: String, count:Int, damage:Double?, enchanted: Boolean) {
        val item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.tryParse(item))
        if(!item.isPresent) renderImage(ImageHolder(ImageSource.Resource("missing"), 16.px, 16.px),rect,Rect(0.px,0.px,16.px,16.px),Color.WHITE)
        else stack {
            RenderSystem.disableDepthTest()
            val itemStack = item.get().defaultInstance.also {
                it.count = count
                if(damage != null) it.damageValue = (damage * it.maxDamage).roundToInt()
                if(enchanted) it.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true)
            }
            val rect = rect.toDouble().ifEmpty { return@stack }
            renderParam.pose().translate(rect.left,rect.top,0.0)
            renderParam.pose().scale((rect.width / 16.0).toFloat(),(rect.height / 16.0).toFloat(),1f)
            renderParam.renderItem(itemStack, 0, 0)
            renderParam.renderItemDecorations(Minecraft.getInstance().font,itemStack,0,0)
            RenderSystem.enableDepthTest()
        }
    }

    context(renderParam: GuiGraphics)
    override fun withScissor(rect: Rect, block: () -> Unit) {
        flush()
        (rect / guiScale).toInt().run {
            renderParam.enableScissor(left,top,right,bottom)
        }
        try {
            block()
        } finally {
            flush()
            renderParam.disableScissor()
        }
    }

    context(renderParam: GuiGraphics)
    override fun withTransform(transform: Transform, block: () -> Unit) {
        renderParam.pose().pushPose()
        renderParam.pose().mulPose(
            transform.run {
                Matrix4f(
                    m00,m10,0f,m20,
                    m01,m11,0f,m21,
                    0f,0f,1f,0f,
                    m02,m12,0f,m22
                )
            }
        )
        try {
            block()
        } finally {
            renderParam.pose().popPose()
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

    context(renderParam: GuiGraphics)
    private var color: Color
        get() = RenderSystem.getShaderColor().let { Color(it[0], it[1], it[2], it[3]) }
        set(value) {
            flush()
            RenderSystem.setShaderColor(value.rFloat, value.gFloat, value.bFloat,value.aFloat)
        }

    context(renderParam: GuiGraphics)
    private inline fun withColor(color: Color, block:()->Unit) {
        if(color == Color.WHITE) return block()
        try {
            this.color = color
            block()
        } finally {
            this.color = Color.WHITE
        }
    }

    val sc = object: Screen(Component.literal("")){
        init { init(Minecraft.getInstance(),0,0) }
    }
    context(ctx: DslScaleContext,renderParam: GuiGraphics)
    override fun renderDefaultBackground(rect: Rect) {
        sc.width = rect.width.pixelsOrElse { return }
        sc.height = rect.height.pixelsOrElse { return }
        sc.renderBackground(renderParam,0,0,
            ((System.nanoTime() % 50_000_000) / 50_000_000.0).toFloat())
    }

    override fun getFont(name: String?) = defaultFont

    val defaultFont = object : DslFont<GuiGraphics> {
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
            glyph.render(
                char.style.isItalic,
                x.pixelsOrWarn { return },
                y.pixelsOrWarn { return },
                renderParam.pose().last().pose(),
                renderParam.bufferSource.getBuffer(glyph.renderType(Font.DisplayMode.NORMAL)),
                color.rFloat,
                color.gFloat,
                color.bFloat,
                color.aFloat,
                LightTexture.FULL_BRIGHT
            )
            if(boldOffset != 0.px) renderCharOnly(char,glyph,x + boldOffset,y,color,0.px)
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
