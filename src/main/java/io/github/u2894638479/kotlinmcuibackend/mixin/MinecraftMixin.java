package io.github.u2894638479.kotlinmcuibackend.mixin;

import com.mojang.blaze3d.platform.Window;
import com.mojang.logging.LogUtils;
import io.github.u2894638479.kotlinmcuibackend.Input;
import io.github.u2894638479.kotlinmcuibackend.Platform;
import io.github.u2894638479.kotlinmcuibackend.Root;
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
        // The window exists and the client is constructed, which is the point the framework waits
        // for, so publish the platform. The lambda is lazy on purpose - forcing Platform here would
        // initialize it too early.
        boolean published = DslRuntime.INSTANCE.start(() -> Platform.INSTANCE);
        // Tells the report which hook published the platform; the framework's own preview log says
        // whether a page could actually be opened from there.
        LogUtils.getLogger().info("kotlinmcuibackend: platform published from Minecraft.<init> RETURN");
        // The root belongs to the backend that built it, so it is built whatever published the
        // platform.
        Root.INSTANCE.create();
        // This loader branch has no yield concept, and never had one: the declared policy here is
        // to drive the game's own HUD whenever this backend is installed.
        Root.setDriving(true);
        DslPreview.INSTANCE.start(Root.INSTANCE.get());
        Input.INSTANCE.register(window.getWindow());
    }
}
