package io.github.u2894638479.kotlinmcuibackend.mixin;

import com.mojang.blaze3d.platform.Window;
import io.github.u2894638479.kotlinmcuibackend.Input;
import io.github.u2894638479.kotlinmcuibackend.Platform;
import io.github.u2894638479.kotlinmcuibackend.RootProvider;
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
        Input.INSTANCE.register(window.getWindow());
        // The main root is built from the first registered provider, so registering comes first:
        // publishing the platform can already build a root, because a preview asks for a page.
        DslRuntime.INSTANCE.registerProvider(RootProvider.INSTANCE);
        // The window exists and the client is constructed, which is the point the framework
        // waits for, so publish the platform. The lambda is lazy on purpose - forcing
        // Platform here would initialize it too early.
        DslRuntime.INSTANCE.platformReady(() -> Platform.INSTANCE);
        // A platform exists now, so this backend's root can be resolved: the process root when it
        // registered first, a root of its own otherwise.
        RootProvider.INSTANCE.acquireRoot();
    }
}
