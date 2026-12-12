package io.github.u2894638479.kotlinmcuibackend.mixin;

import com.mojang.blaze3d.platform.Window;
import io.github.u2894638479.kotlinmcuibackend.Input;
import io.github.u2894638479.kotlinmcuibackend.Root;
import io.github.u2894638479.kotlinmcuibackend.Utils;
import io.github.u2894638479.kotlinmcui.backend.DslPreview;
import io.github.u2894638479.kotlinmcui.backend.DslRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.main.GameConfig;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class MinecraftMixin {
    @Shadow
    @Final
    private Window window;

    @Inject(method = "<init>", at = @At("RETURN"))
    void kotlinmcuibackend$registerEventCallbacks(GameConfig gameConfig, CallbackInfo ci) {
        if (DslRuntime.INSTANCE.start(() -> Utils.INSTANCE)) DslRuntime.INSTANCE.launch();
        // Forge always drives its own HUD and input, even if another host published process utils.
        Root.create();
        Root.setDriving(true);
        DslPreview.INSTANCE.start(Root.get());
        Input.INSTANCE.register(window.getWindow());
    }
}
