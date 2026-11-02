package io.github.u2894638479.kotlinmcuibackend.mixin;

import io.github.u2894638479.kotlinmcuibackend.Root;
import io.github.u2894638479.kotlinmcui.container.DslRoot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(GameRenderer.class)
public class GameRendererMixin {
    @Redirect(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphics;flush()V"))
    void kotlinmcuibackend$render(GuiGraphics instance) {
        // Auto-driving the game's own HUD is this backend's policy, decided once when the platform
        // was published; a backend that did not publish draws nothing here.
        if (!Root.isDriving()) { instance.flush(); return; }
        // The root is built right after the platform is published; the hook may run before that.
        DslRoot root = Root.orNull();
        if (root != null) {
            double guiScale = Minecraft.getInstance().getWindow().getGuiScale();
            // The inverse of the game's GUI scale turns the GUI pose space back into output
            // (framebuffer) pixels. A minimized/invalid output has no such transform; the root
            // frame itself also treats it as an empty frame.
            if (Double.isFinite(guiScale) && guiScale > 0) {
                instance.pose().pushPose();
                try {
                    float f = (float)(1.0 / guiScale);
                    instance.pose().scale(f,f,1f);
                    Root.frame(root, instance);
                } finally {
                    // A failed frame must not leave its inverse GUI scale on the game's pose stack.
                    instance.pose().popPose();
                }
            }
        }
        instance.flush();
    }
}
