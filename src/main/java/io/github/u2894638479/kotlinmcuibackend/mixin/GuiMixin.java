package io.github.u2894638479.kotlinmcuibackend.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import io.github.u2894638479.kotlinmcuibackend.Root;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
public class GuiMixin {
    @Inject(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;applyCursor(Lcom/mojang/blaze3d/platform/Window;)V"))
    private void kotlinmcuibackend$render(CallbackInfo ci, @Local GuiGraphicsExtractor graphics) {
        Root.frame(graphics);
    }
}
