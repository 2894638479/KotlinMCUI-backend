package io.github.u2894638479.kotlinmcuibackend.mixin;

import com.mojang.blaze3d.platform.GlStateManager;
import io.github.u2894638479.kotlinmcuibackend.RenderMetrics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GlStateManager.class, remap = false)
public class GlStateManagerMixin {
    @Inject(method = "_drawElements", at = @At("HEAD"))
    private static void kotlinmcuibackend$countDraw(int mode, int count, int type, long indices, CallbackInfo ci) {
        RenderMetrics.drawCall();
    }
}
