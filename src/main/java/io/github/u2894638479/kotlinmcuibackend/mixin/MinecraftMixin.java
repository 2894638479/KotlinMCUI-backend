package io.github.u2894638479.kotlinmcuibackend.mixin;

import com.mojang.blaze3d.platform.Window;
import io.github.u2894638479.kotlinmcuibackend.GradientPipeline;
import io.github.u2894638479.kotlinmcuibackend.Input;
import io.github.u2894638479.kotlinmcuibackend.PreciseClip;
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

    @Inject(method = "close", at = @At("HEAD"))
    void kotlinmcuibackend$closeGradientPipeline(CallbackInfo ci) {
        // Minecraft.close() destroys the window and its GL context; delete our program, VAO and
        // buffer first, on the render thread, so a context teardown cannot strand these names.
        try {
            if (Root.orNull() != null) Root.get().close();
        } catch (Throwable failure) {
            org.slf4j.LoggerFactory.getLogger("kotlinmcuibackend").error("root cleanup failed during shutdown", failure);
        } finally {
            try { GradientPipeline.INSTANCE.close(); }
            finally { PreciseClip.INSTANCE.close(); }
        }
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    void kotlinmcuibackend$registerEventCallbacks(GameConfig gameConfig, CallbackInfo ci) {
        // The window exists now, so screens can be built: publish the platform's utils. The lambda is
        // lazy on purpose - forcing Utils here would initialize it too early.
        boolean published = DslRuntime.INSTANCE.start(() -> Utils.INSTANCE);
        // The launch hooks belong to whoever published the platform, and `start` deliberately does
        // not run them: a test or a standalone tool publishes a platform without a game to launch.
        if (published) DslRuntime.INSTANCE.launch();
        // The root belongs to the backend that built it, so it is built whatever published the
        // platform: another backend owning the platform no longer makes this one unable to work.
        Root.INSTANCE.create();
        // Driving the game's own HUD is a policy, and it needs this backend to have published the
        // platform. Two backends no longer compete for output - the platform is process-wide while
        // each backend draws into its own root - so publishing implies driving.
        Root.setDriving(published);
        if (!Root.isDriving()) return;
        // The preview is a tool rather than a process fact: it draws into the root it is handed and
        // reads no global. It starts only on the branch that drives - a preview on a root nobody
        // renders would wait for a frame that never comes - and does nothing unless the launch
        // properties asked for a page.
        DslPreview.INSTANCE.start(Root.INSTANCE.get());
        Input.INSTANCE.register(window.getWindow());
    }
}
