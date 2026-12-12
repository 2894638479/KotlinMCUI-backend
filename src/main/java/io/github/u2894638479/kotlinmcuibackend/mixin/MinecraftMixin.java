package io.github.u2894638479.kotlinmcuibackend.mixin;

import io.github.u2894638479.kotlinmcuibackend.Input;
import io.github.u2894638479.kotlinmcuibackend.Root;
import io.github.u2894638479.kotlinmcuibackend.Utils;
import io.github.u2894638479.kotlinmcui.backend.DslPreview;
import io.github.u2894638479.kotlinmcui.backend.DslRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.main.GameConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class MinecraftMixin {
    @Inject(method = "<init>", at = @At("RETURN"))
    void kotlinmcuibackend$registerEventCallbacks(GameConfig gameConfig, CallbackInfo ci) {
        if (DslRuntime.INSTANCE.start(() -> Utils.INSTANCE)) DslRuntime.INSTANCE.launch();
        // Forge always drives its own HUD and input, even if another host published process utils.
        Root.create();
        Root.setDriving(true);
        DslPreview.INSTANCE.start(Root.get());
        // The public getter is reobfuscated with the caller; a shadow needs separate field mappings.
        Input.INSTANCE.register(Minecraft.getInstance().getWindow().getWindow());
    }
}
